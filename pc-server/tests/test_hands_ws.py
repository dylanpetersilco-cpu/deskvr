"""Hand tracking on the PC over the encrypted WebSocket (/hands), and /control staying off by default."""
import asyncio
import json
import os
import socket
import ssl
import sys
import threading

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_common as c  # noqa: E402
import deskvr_hands as hands  # noqa: E402
import deskvr_tls as tls  # noqa: E402
import server  # noqa: E402

websockets = pytest.importorskip("websockets")


class StubModel:
    def __init__(self):
        self.closed = False

    def detect(self, jpeg):
        return [{"label": "Right", "score": 0.97, "lm": [0.5] * 63}], 4.2

    def close(self):
        self.closed = True


class StubService:
    model_path = "stub.task"
    reason = ""

    def __init__(self, ok=True):
        self.ok = ok
        self.models = []
        if not ok:
            self.reason = "mediapipe not installed"

    def available(self):
        return self.ok

    def new_model(self):
        m = StubModel()
        self.models.append(m)
        return m

    def log(self, *a):
        pass


def start(tmp_path, service, allow_control=False):
    ident = tls.Identity(str(tmp_path))
    cfg = c.Config(token="tok123", allow_control=allow_control)
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        cfg.control_port = s.getsockname()[1]
    threading.Thread(target=server.run_ws_server, args=(cfg, "127.0.0.1", ident.server_context(), service),
                     daemon=True).start()
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE  # pinning is covered by test_tls.py
    return cfg, ctx


async def connect(url, ctx):
    for _ in range(50):
        try:
            return await websockets.connect(url, ssl=ctx)
        except OSError:
            await asyncio.sleep(0.1)
    raise AssertionError("server did not start")


def test_hands_answer_each_picture(tmp_path):
    svc = StubService()
    cfg, ctx = start(tmp_path, svc)

    async def run():
        ws = await connect(f"wss://127.0.0.1:{cfg.control_port}/hands?token=tok123", ctx)
        async with ws:
            hello = json.loads(await ws.recv())
            assert hello["type"] == "ready"
            await ws.send(hands.pack_frame(5, b"\xff\xd8fake"))
            msg = json.loads(await asyncio.wait_for(ws.recv(), 5))
            assert msg["type"] == "hands" and msg["id"] == 5 and len(msg["hands"][0]["lm"]) == 63

    asyncio.run(run())


def test_hands_say_why_when_the_pc_cannot(tmp_path):
    cfg, ctx = start(tmp_path, StubService(ok=False))

    async def run():
        ws = await connect(f"wss://127.0.0.1:{cfg.control_port}/hands?token=tok123", ctx)
        async with ws:
            msg = json.loads(await ws.recv())
            assert msg == {"type": "unavailable", "reason": "mediapipe not installed"}

    asyncio.run(run())


def test_wrong_token_and_control_off(tmp_path):
    cfg, ctx = start(tmp_path, StubService())

    async def run():
        ws = await connect(f"wss://127.0.0.1:{cfg.control_port}/hands?token=nope", ctx)
        with pytest.raises(websockets.exceptions.ConnectionClosed):
            await asyncio.wait_for(ws.recv(), 5)
        assert ws.close_code == 4001
        # The socket now always runs (for hands), but mouse/keyboard stays refused unless allowed.
        ws = await connect(f"wss://127.0.0.1:{cfg.control_port}/control?token=tok123", ctx)
        with pytest.raises(websockets.exceptions.ConnectionClosed):
            await asyncio.wait_for(ws.recv(), 5)
        assert ws.close_code == 4003

    asyncio.run(run())


def test_real_mediapipe_finds_a_hand(tmp_path):
    """Runs only where mediapipe, the model and a test photo are available (the Windows CI job)."""
    pytest.importorskip("mediapipe")
    photo = os.environ.get("DESKVR_HAND_PHOTO")
    if not photo or not os.path.isfile(photo) or not hands.find_model(str(tmp_path)):
        pytest.skip("set DESKVR_HAND_MODEL and DESKVR_HAND_PHOTO to run")
    svc = hands.HandService(str(tmp_path))
    assert svc.available(), svc.reason
    model = svc.new_model()
    try:
        from PIL import Image
        import io
        buf = io.BytesIO()
        Image.open(photo).convert("RGB").resize((320, 240)).save(buf, "JPEG", quality=75)
        found, ms = model.detect(buf.getvalue())
        found, ms = model.detect(buf.getvalue())  # second frame uses tracking
    finally:
        model.close()
    assert len(found) >= 1 and len(found[0]["lm"]) == 63
    assert all(-0.5 < v < 1.5 for v in found[0]["lm"][0::3])
    print(f"PC hand tracking: {len(found)} hand(s), {ms:.1f} ms on this machine")
