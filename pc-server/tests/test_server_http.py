"""End-to-end over real HTTP on 127.0.0.1 with a fake screen (no display needed in CI)."""
import json
import os
import sys
import threading
import types
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_common as c  # noqa: E402
import deskvr_pairing as p  # noqa: E402
import deskvr_video as v  # noqa: E402
import server  # noqa: E402

MONS = [{"left": 0, "top": 0, "width": 640, "height": 360},
        {"left": 640, "top": 0, "width": 640, "height": 360},
        {"left": 1280, "top": 0, "width": 640, "height": 360}]


class FakeShot:
    def __init__(self, mon, n):
        self.width, self.height = mon["width"], mon["height"]
        # Each display gets its own colour so the test can tell the streams apart.
        shade = 40 + 60 * (mon["left"] // 640)
        row = bytes([shade, shade, shade, 255]) * self.width
        self.bgra = row * self.height


class FakeMss:
    def __init__(self):
        self.monitors = [{"left": 0, "top": 0, "width": 1920, "height": 360}] + MONS
        self.n = 0

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False

    def grab(self, mon):
        self.n += 1
        return FakeShot(mon, self.n)


@pytest.fixture()
def running(monkeypatch):
    fake = types.ModuleType("mss")
    fake.mss = FakeMss
    monkeypatch.setitem(sys.modules, "mss", fake)
    monkeypatch.setattr(server.displays, "windows_displays", lambda: [])
    cfg = c.Config(token="tok123", default_fps=30)
    server.Handler.cfg = cfg
    server.Handler.pair = p.Pairing()
    server.Handler.identity = None  # plain HTTP here; test_tls.py covers the encrypted path
    srv = ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
    srv.daemon_threads = True
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{srv.server_address[1]}", server.Handler.pair
    srv.shutdown()


def test_pairing_gives_token_only_with_code(running):
    base, pair = running
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/pair?code=bad&device=S23")
    assert e.value.code == 403
    data = json.load(urllib.request.urlopen(f"{base}/pair?code={pair.code}&device=S23"))
    assert data["token"] == "tok123"


def test_endpoints_need_token(running):
    base, _ = running
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/monitors")
    assert e.value.code == 401


def test_monitors_lists_three_independent_displays(running):
    base, _ = running
    data = json.load(urllib.request.urlopen(f"{base}/monitors?token=tok123"))
    assert [m["index"] for m in data["monitors"]] == [1, 2, 3]
    assert data["video"] is True and "vdd" in data


def test_three_video_streams_are_three_different_displays(running):
    pytest.importorskip("av")
    import av
    base, _ = running
    means = []
    for idx in (1, 2, 3):
        r = urllib.request.urlopen(f"{base}/video?token=tok123&monitor={idx}&w=640&h=360&fps=30", timeout=10)
        assert r.headers["Content-Type"] == "application/x-deskvr-video"
        import struct
        buf = r.read(16)
        for _ in range(3):  # three frames are enough to decode a picture
            head = r.read(16)
            buf += head + r.read(struct.unpack(">I", head[:4])[0])
        r.close()
        (_, w, h), frames = v.parse_stream(buf)
        assert (w, h) == (640, 360)
        assert frames[0][0] & v.FLAG_KEYFRAME
        dec = av.CodecContext.create("h264", "r")
        img = None
        for _, _, payload in frames:
            for pkt in dec.parse(payload):
                for fr in dec.decode(pkt):
                    img = fr.to_ndarray(format="gray")
        assert img is not None
        means.append(float(img.mean()))
    # Display 1, 2 and 3 were painted 40, 100 and 160: three distinct pictures, not one mirrored.
    assert means[0] < means[1] < means[2]
    assert means[1] - means[0] > 30 and means[2] - means[1] > 30
