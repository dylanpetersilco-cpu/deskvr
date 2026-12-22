"""The headset's view shown on the PC (/mirror): watch on/off, H.264 decoding, key frame requests."""
import asyncio
import json
import os
import sys
import time
from fractions import Fraction

import numpy as np
import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_mirror as mirror  # noqa: E402

av = pytest.importorskip("av")
websockets = pytest.importorskip("websockets")

from test_hands_ws import StubService, connect, start  # noqa: E402


def h264_stream(n=10, w=320, h=180):
    """Annex-B H.264 pictures as the phone's encoder sends them (one message per picture), no B-frames."""
    enc = av.CodecContext.create("libx264", "w")
    enc.width, enc.height, enc.pix_fmt = w, h, "yuv420p"
    enc.time_base = Fraction(1, 30)
    enc.options = {"tune": "zerolatency", "bf": "0", "g": "30"}
    out = []
    for i in range(n):
        img = np.zeros((h, w, 3), dtype=np.uint8)
        img[:, : (i + 1) * w // n] = (200, 40, 40)
        frame = av.VideoFrame.from_ndarray(img, format="rgb24").reformat(format="yuv420p")
        frame.pts = i
        out += [bytes(p) for p in enc.encode(frame)]
    out += [bytes(p) for p in enc.encode(None)]
    return out


def test_pictures_decode_only_while_watched():
    hub = mirror.MirrorHub()
    msgs = h264_stream()
    hub.phone_joined()
    assert hub.feed(msgs[0]) == 0  # nobody watching: nothing decoded
    hub.watch(True)
    got = sum(hub.feed(m) for m in msgs)
    assert got == len(msgs)
    seq, frame = hub.latest()
    assert seq == got and frame.shape == (180, 320, 3)
    # Last picture is all red: the colour survived encoding.
    assert frame[90, 300, 0] > 150 and frame[90, 300, 1] < 100
    hub.watch(False)
    assert hub.latest()[1] is None


def test_broken_picture_asks_for_a_key_frame():
    hub = mirror.MirrorHub(decoder_factory=lambda: (lambda data: (_ for _ in ()).throw(ValueError("bad"))))
    hub.phone_joined()
    hub.watch(True)
    assert hub.feed(b"\x00\x00\x00\x01junk") == 0
    assert hub.take_key_request() is True
    assert hub.take_key_request() is False  # once, not every frame


def test_window_helpers():
    assert mirror.fit(1280, 720, 1000, 1000) == (1000, 562)
    assert mirror.fit(1280, 720, 400, 100) == (177, 100)
    assert mirror.fit(0, 0, 10, 10) == (0, 0)
    assert "Waiting for the headset" in mirror.status_text(False, False, 0, None)
    assert "first picture" in mirror.status_text(True, False, 0, None)
    assert "30 pictures" in mirror.status_text(True, True, 30, 0.1)
    assert "paused" in mirror.status_text(True, True, 0, 5.0)


def test_mirror_link_end_to_end(tmp_path):
    """Over the real encrypted WebSocket: PC says watch, phone sends H.264, PC has the picture; close = stop."""
    hub = mirror.HUB
    cfg, ctx = start(tmp_path, StubService())
    msgs = h264_stream()

    async def run():
        ws = await connect(f"wss://127.0.0.1:{cfg.control_port}/mirror?token=tok123", ctx)
        first = json.loads(await asyncio.wait_for(ws.recv(), 3))
        assert first == {"type": "watch", "on": False}
        for _ in range(50):
            if hub.phone_connected:
                break
            await asyncio.sleep(0.05)
        assert hub.phone_connected
        hub.watch(True)  # the window opened
        on = json.loads(await asyncio.wait_for(ws.recv(), 3))
        assert on["on"] is True and on["width"] == 1280 and on["height"] == 720
        for m in msgs:
            await ws.send(m)
        for _ in range(100):
            if hub.latest()[1] is not None and hub.fps() > 0:
                break
            await asyncio.sleep(0.05)
        assert hub.latest()[1].shape == (180, 320, 3)
        hub.watch(False)  # the window closed
        off = json.loads(await asyncio.wait_for(ws.recv(), 3))
        assert off["on"] is False
        await ws.close()
        for _ in range(50):
            if not hub.phone_connected:
                break
            await asyncio.sleep(0.05)
        assert not hub.phone_connected

    asyncio.run(run())


def test_mirror_needs_the_token(tmp_path):
    cfg, ctx = start(tmp_path, StubService())

    async def run():
        ws = await connect(f"wss://127.0.0.1:{cfg.control_port}/mirror?token=wrong", ctx)
        with pytest.raises(websockets.exceptions.ConnectionClosed) as e:
            await asyncio.wait_for(ws.recv(), 3)
        assert e.value.rcvd.code == 4001

    asyncio.run(run())
    time.sleep(0.05)


def test_encoder_settings_sent_on_their_own():
    """Android's encoder sends SPS/PPS as a separate 'codec config' buffer before the first key frame."""
    msgs = h264_stream()
    first = msgs[0]
    idr = first.find(b"\x00\x00\x01\x65")
    assert idr > 0
    cut = idr - 1 if first[idr - 1] == 0 else idr
    hub = mirror.MirrorHub()
    hub.phone_joined()
    hub.watch(True)
    assert hub.feed(first[:cut]) == 0
    assert sum(hub.feed(m) for m in [first[cut:]] + msgs[1:]) == len(msgs)


def test_headset_can_ask_for_the_window():
    hub = mirror.MirrorHub(decoder_factory=lambda: None)
    assert hub.take_window_request() is None
    mirror.handle_text(json.dumps({"type": "window", "open": True}), hub)
    assert hub.take_window_request() is True
    assert hub.take_window_request() is None  # once
    mirror.handle_text(json.dumps({"type": "window", "open": False}), hub)
    assert hub.take_window_request() is False
    for junk in ("not json", "[]", json.dumps({"type": "hello", "version": 3}), None):
        mirror.handle_text(junk, hub)
    assert hub.take_window_request() is None
