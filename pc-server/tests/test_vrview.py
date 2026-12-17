""""Show VR view": the headset's live view reaches a window on the PC (deskvr_vrview.py, /vrview)."""
import asyncio
import json
import os
import socket
import ssl
import sys
import threading
import time
from fractions import Fraction

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_common as c  # noqa: E402
import deskvr_tls as tls  # noqa: E402
import deskvr_vrview as vrview  # noqa: E402
import server  # noqa: E402

av = pytest.importorskip("av")
websockets = pytest.importorskip("websockets")
np = pytest.importorskip("numpy")


def encoded_frames(n=12, w=320, h=180):
    """H.264 access units the way the phone sends them: Annex B, SPS/PPS in front of the key frame."""
    enc = av.CodecContext.create("libx264", "w")
    enc.width, enc.height, enc.pix_fmt = w, h, "yuv420p"
    enc.time_base = Fraction(1, 30)
    enc.options = {"tune": "zerolatency", "preset": "ultrafast", "x264-params": "repeat-headers=1:annexb=1"}
    out = []
    for i in range(n):
        img = np.zeros((h, w, 3), np.uint8)
        img[:, : (i * 20) % w] = (200, 40, 40)
        f = av.VideoFrame.from_ndarray(img, format="rgb24").reformat(format="yuv420p")
        f.pts = i
        out += [bytes(p) for p in enc.encode(f)]
    out += [bytes(p) for p in enc.encode(None)]
    return out


def wait_for(cond, s=5.0):
    end = time.time() + s
    while time.time() < end:
        if cond():
            return True
        time.sleep(0.02)
    return False


def test_nothing_is_wanted_until_a_window_opens():
    hub = vrview.VrViewHub(decode=False)
    assert not hub.want
    hub.push(b"\x00\x00\x00\x01\x65")  # ignored: nobody is watching
    hub.open_viewer()
    assert hub.want
    assert hub.take_key_request(), "a new window asks for a key frame so it starts straight away"
    assert not hub.take_key_request()
    hub.close_viewer()
    assert not hub.want


def test_pictures_decode_for_the_window():
    hub = vrview.VrViewHub()
    hub.open_viewer()
    hub.link_opened()
    for au in encoded_frames():
        hub.push(au)
    assert wait_for(lambda: hub.latest()[1] is not None)
    assert hub.latest()[1].size == (320, 180)
    assert wait_for(lambda: hub.latest()[0] >= 10), hub.latest()[0]
    assert "Live from the headset" in hub.status()


def test_falling_behind_drops_and_asks_for_a_key_frame():
    hub = vrview.VrViewHub(decode=False)
    hub.open_viewer()
    hub.take_key_request()
    for _ in range(vrview.MAX_QUEUE + 1):
        hub.push(b"x")
    assert hub.take_key_request()


def test_headset_link_over_the_encrypted_websocket(tmp_path):
    ident = tls.Identity(str(tmp_path))
    cfg = c.Config(token="tok123")
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        cfg.control_port = s.getsockname()[1]
    hub = vrview.VrViewHub()
    threading.Thread(target=server.run_ws_server, args=(cfg, "127.0.0.1", ident.server_context(), None, hub),
                     daemon=True).start()
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    frames = encoded_frames()

    async def phone():
        for _ in range(50):
            try:
                ws = await websockets.connect(f"wss://127.0.0.1:{cfg.control_port}/vrview?token=tok123", ssl=ctx)
                break
            except OSError:
                await asyncio.sleep(0.1)
        await ws.send(json.dumps({"type": "hello", "w": 320, "h": 180}))
        first = json.loads(await asyncio.wait_for(ws.recv(), 3))
        assert first == {"type": "want", "on": False}
        hub.open_viewer()  # the window opens on the PC
        got = [json.loads(await asyncio.wait_for(ws.recv(), 3)) for _ in range(2)]
        assert {"type": "want", "on": True} in got and {"type": "key"} in got
        for au in frames:
            await ws.send(au)
        assert await asyncio.to_thread(wait_for, lambda: hub.latest()[0] >= 10)
        hub.close_viewer()
        assert json.loads(await asyncio.wait_for(ws.recv(), 3)) == {"type": "want", "on": False}
        await ws.close()

    asyncio.run(phone())
    assert wait_for(lambda: not hub.headset_connected)


def test_wrong_token_is_refused(tmp_path):
    ident = tls.Identity(str(tmp_path))
    cfg = c.Config(token="tok123")
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        cfg.control_port = s.getsockname()[1]
    hub = vrview.VrViewHub(decode=False)
    threading.Thread(target=server.run_ws_server, args=(cfg, "127.0.0.1", ident.server_context(), None, hub),
                     daemon=True).start()
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE

    async def phone():
        for _ in range(50):
            try:
                ws = await websockets.connect(f"wss://127.0.0.1:{cfg.control_port}/vrview?token=nope", ssl=ctx)
                break
            except OSError:
                await asyncio.sleep(0.1)
        with pytest.raises(websockets.ConnectionClosed):
            await asyncio.wait_for(ws.recv(), 3)

    asyncio.run(phone())
    assert not hub.headset_connected
