"""End-to-end over real HTTP on 127.0.0.1 with a fake screen (no display needed in CI)."""
import json
import os
import sys
import threading
import types
import urllib.error
import urllib.parse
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


def test_display_changes_only_virtual_by_default(running, monkeypatch):
    base, _ = running
    import deskvr_modes as m
    mons = [{"left": 0, "top": 0, "width": 1920, "height": 1080, "device": r"\\.\DISPLAY1", "virtual": False},
            {"left": 1920, "top": 0, "width": 1920, "height": 1080, "device": r"\\.\DISPLAY2", "virtual": True}]
    monkeypatch.setattr(server, "list_monitors", lambda: mons)
    monkeypatch.setattr(server.modes, "current_mode", lambda d: (m.Mode(1920, 1080, 60), 0))
    monkeypatch.setattr(server.modes, "list_modes", lambda d: [m.Mode(1920, 1080, 60), m.Mode(2560, 1440, 60), m.Mode(3440, 1440, 60)])
    applied = []
    monkeypatch.setattr(server.modes, "set_mode", lambda d, mode: applied.append((d, mode)) or "ok")
    info = json.load(urllib.request.urlopen(f"{base}/display/modes?token=tok123&monitor=2"))
    assert info["changeable"] and info["current"]["width"] == 1920 and len(info["resolutions"]) == 3
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/display/set?token=tok123&monitor=1&next=1")
    assert e.value.code == 403 and not applied  # the real monitor is protected
    r = json.load(urllib.request.urlopen(f"{base}/display/set?token=tok123&monitor=2&next=1"))
    assert r["mode"] == {"width": 2560, "height": 1440, "hz": 60}
    r = json.load(urllib.request.urlopen(f"{base}/display/set?token=tok123&monitor=2&aspect=2.39"))
    assert r["mode"]["width"] == 3440
    # Count changes need the PC window to confirm; console mode refuses.
    server.Handler.count_request = None
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/display/count?token=tok123&n=4")
    assert e.value.code == 409
    asked = []
    server.Handler.count_request = asked.append
    try:
        assert json.load(urllib.request.urlopen(f"{base}/display/count?token=tok123&n=4"))["pending"]
    finally:
        server.Handler.count_request = None
    assert asked == [4]


def test_unshared_display_is_hidden_and_refused(running):
    base, _ = running
    server.Handler.cfg.disabled_monitors = [2]
    try:
        data = json.load(urllib.request.urlopen(f"{base}/monitors?token=tok123"))
        assert [mm["index"] for mm in data["monitors"]] == [1, 3]
        with pytest.raises(urllib.error.HTTPError) as e:
            urllib.request.urlopen(f"{base}/video?token=tok123&monitor=2")
        assert e.value.code == 403
    finally:
        server.Handler.cfg.disabled_monitors = []


def test_unshared_display_1_is_not_sent_for_a_missing_or_wrong_number(running):
    """A stream request without a usable display number falls back to display 1: also when that one is unticked."""
    base, _ = running
    server.Handler.cfg.disabled_monitors = [1]
    try:
        for query in ("", "&monitor=99", "&monitor=0", "&monitor=x"):
            for path in ("video", "stream"):
                with pytest.raises(urllib.error.HTTPError) as e:
                    urllib.request.urlopen(f"{base}/{path}?token=tok123{query}", timeout=5)
                assert e.value.code == 403, (path, query)
    finally:
        server.Handler.cfg.disabled_monitors = []


def test_find_my_pc_survives_a_headset_that_left(monkeypatch):
    """Windows raises ConnectionResetError on the receive after an answer that could not be delivered."""
    stop = threading.Event()
    sent = []

    class FakeSock:
        def __init__(self, *_a):
            self.steps = iter([ConnectionResetError(10054, "reset"), c.DISCOVERY_QUERY, c.DISCOVERY_QUERY])

        def setsockopt(self, *_a): pass
        def bind(self, _a): pass
        def settimeout(self, _t): pass

        def recvfrom(self, _n):
            step = next(self.steps, None)
            if step is None:
                stop.set()
                raise TimeoutError
            if isinstance(step, Exception):
                raise step
            return step, ("192.168.1.20", 5000)

        def sendto(self, data, _addr):
            sent.append(data)
            if len(sent) == 1:
                raise OSError("network unreachable")

    monkeypatch.setattr(server.socket, "socket", FakeSock)
    server.run_discovery(c.Config(), stop)
    assert len(sent) == 2


def test_windowed_exe_without_console_still_answers(tmp_path, monkeypatch):
    """DeskVR-PC.exe has no console, so sys.stdout/sys.stderr start as None. Request logging used
    sys.stderr.write and dropped every connection; the exe answered nothing. Reproduce that start-up
    state, apply the fix, and check a real request is answered and logged to the file."""
    monkeypatch.setattr(sys, "stdout", None)
    monkeypatch.setattr(sys, "stderr", None)
    log = tmp_path / "deskvr.log"
    server.ensure_std_streams(str(log))
    assert sys.stdout is not None and sys.stderr is not None
    server.Handler.cfg = c.Config(token="tok123")
    srv = ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
    srv.daemon_threads = True
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    try:
        r = urllib.request.urlopen(f"http://127.0.0.1:{srv.server_address[1]}/health", timeout=10)
        assert r.status == 200
    finally:
        srv.shutdown()
        srv.server_close()
        sys.stderr.flush()
    assert "/health" in log.read_text(encoding="utf-8")


def _first_gray_frame(base, idx=1):
    import struct

    import av
    r = urllib.request.urlopen(f"{base}/video?token=tok123&monitor={idx}&w=640&h=360&fps=30", timeout=10)
    buf = r.read(16)
    for _ in range(3):
        head = r.read(16)
        buf += head + r.read(struct.unpack(">I", head[:4])[0])
    r.close()
    _, frames = v.parse_stream(buf)
    dec = av.CodecContext.create("h264", "r")
    img = None
    for _, _, payload in frames:
        for pkt in dec.parse(payload):
            for fr in dec.decode(pkt):
                img = fr.to_ndarray(format="gray")
    return img


def test_mouse_pointer_is_drawn_into_the_video(running, monkeypatch):
    """Capture leaves the Windows pointer out; the PC draws it so keyboard-and-mouse users can see it."""
    pytest.importorskip("av")
    base, _ = running
    # The pointer sits at (200, 100) on display 1 (desktop coordinates of display 1 start at 0,0).
    monkeypatch.setattr(server.cursor, "cursor_position", lambda: (200, 100))
    img = _first_gray_frame(base, 1)
    assert img is not None
    # Inside the white arrow, just below-right of the tip, the picture is bright; elsewhere it is the grey 40.
    assert img[100 + 8, 200 + 3] > 180
    assert abs(float(img[300, 500]) - 40) < 15


def test_events_long_poll_delivers_pc_shortcuts(running):
    base, _ = running
    seq = json.load(urllib.request.urlopen(f"{base}/events?token=tok123&after=-1", timeout=30))["seq"]
    threading.Timer(0.3, lambda: server.EVENTS.post({"type": "command", "command": "bigger"})).start()
    data = json.load(urllib.request.urlopen(f"{base}/events?token=tok123&after={seq}", timeout=30))
    assert [e["command"] for e in data["events"]] == ["bigger"]
    assert data["seq"] == seq + 1


def test_open_accepts_only_web_addresses(running, monkeypatch):
    base, _ = running
    opened = []
    monkeypatch.setattr(server.headset, "open_on_display", lambda url, mon, w: opened.append(url) or "Opened on the PC")
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/open?token=tok123&monitor=1&url=file:///C:/Windows/System32/cmd.exe")
    assert e.value.code == 400 and not opened
    r = json.load(urllib.request.urlopen(f"{base}/open?token=tok123&monitor=1&url=https%3A%2F%2Fm.youtube.com%2F"))
    assert r["message"] == "Opened on the PC" and opened == ["https://m.youtube.com/"]
    # A display unticked in "What the phone can show" is not the headset's to open pages on.
    server.Handler.cfg.disabled_monitors = [1]
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/open?token=tok123&monitor=1&url=https%3A%2F%2Fm.youtube.com%2F")
    assert e.value.code == 403 and len(opened) == 1


def test_pointer_follows_gaze_moves_only_when_on_another_display(running, monkeypatch):
    base, _ = running
    mons = [{"left": 0, "top": 0, "width": 1920, "height": 1080}, {"left": 1920, "top": 0, "width": 1920, "height": 1080}]
    monkeypatch.setattr(server, "list_monitors", lambda: mons)
    moved_to = []
    monkeypatch.setattr(server.headset, "set_pointer", lambda x, y: moved_to.append((x, y)))
    monkeypatch.setattr(server.cursor, "cursor_position", lambda: (100, 100))
    # Moving the PC's mouse is control of the PC: refused until "Allow mouse and keyboard control" is on.
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/pointer/to?token=tok123&monitor=2")
    assert e.value.code == 403 and moved_to == []
    server.Handler.cfg.allow_control = True
    assert json.load(urllib.request.urlopen(f"{base}/pointer/to?token=tok123&monitor=1"))["moved"] is False
    assert json.load(urllib.request.urlopen(f"{base}/pointer/to?token=tok123&monitor=2"))["moved"] is True
    assert moved_to == [(1920 + 960, 540)]


def test_stats_reports_pc_cpu_and_memory(running):
    base, _ = running
    data = json.load(urllib.request.urlopen(f"{base}/stats?token=tok123", timeout=10))
    pc = data["pc"]
    assert 0 <= pc["cpu_pct"] <= 100
    assert pc["companion_mem_mb"] > 0
    assert "streams" in data


class FakeWindowGrabber:
    """A 400x300 app window painted mid grey; resizes to 500x300 after [resize_after] grabs."""

    def __init__(self, hwnd, resize_after=10**9):
        self.n, self.resize_after = 0, resize_after

    def grab(self):
        from PIL import Image
        self.n += 1
        size = (500, 300) if self.n > self.resize_after else (400, 300)
        return Image.new("RGB", size, (128, 128, 128))


def _window_setup(monkeypatch, grabber_cls):
    server.Handler.cfg.share_windows = True
    monkeypatch.setattr(server.capture_windows, "windows_supported", lambda: True)
    monkeypatch.setattr(server.capture_windows, "is_shareable", lambda hwnd: True)
    monkeypatch.setattr(server.capture_windows, "WindowGrabber", grabber_cls)


def test_an_app_window_streams_as_h264(running, monkeypatch):
    pytest.importorskip("av")
    import struct

    import av
    base, _ = running
    _window_setup(monkeypatch, FakeWindowGrabber)
    r = urllib.request.urlopen(f"{base}/video?token=tok123&source=window:4242&w=800&h=600&fps=30", timeout=10)
    assert r.headers["Content-Type"] == "application/x-deskvr-video"
    assert r.headers["X-DeskVR-Source"] == "window:4242"
    buf = r.read(16)
    for _ in range(3):
        head = r.read(16)
        buf += head + r.read(struct.unpack(">I", head[:4])[0])
    r.close()
    (_, w, h), frames = v.parse_stream(buf)
    assert (w, h) == (400, 300)  # the window's own size and shape, never stretched
    dec = av.CodecContext.create("h264", "r")
    img = None
    for _, _, payload in frames:
        for pkt in dec.parse(payload):
            for fr in dec.decode(pkt):
                img = fr.to_ndarray(format="gray")
    assert img is not None and abs(float(img.mean()) - 128) < 12


def test_an_app_window_stream_ends_when_the_window_resizes(running, monkeypatch):
    pytest.importorskip("av")
    base, _ = running
    _window_setup(monkeypatch, lambda hwnd: FakeWindowGrabber(hwnd, resize_after=5))
    r = urllib.request.urlopen(f"{base}/video?token=tok123&source=window:4242&w=800&h=600&fps=60", timeout=10)
    data = r.read()  # returns once the PC closes the stream
    assert len(data) > 16


def test_window_h264_refused_when_sharing_is_off(running):
    base, _ = running
    server.Handler.cfg.share_windows = False
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/video?token=tok123&source=window:4242", timeout=10)
    assert e.value.code == 403


def test_jarvis_plugin_door_sends_a_line_to_the_headset(running):
    base, _ = running
    seq = json.load(urllib.request.urlopen(f"{base}/events?token=tok123&after=-1", timeout=30))["seq"]
    text = urllib.parse.quote("open   youtube\n\x07")
    got = json.load(urllib.request.urlopen(f"{base}/jarvis?token=tok123&text={text}", timeout=10))
    assert got["queued"] is True
    data = json.load(urllib.request.urlopen(f"{base}/events?token=tok123&after={seq}", timeout=30))
    assert [e["command"] for e in data["events"]] == ["jarvis:open youtube"]


def test_jarvis_plugin_door_needs_token_and_text(running):
    base, _ = running
    for url in (f"{base}/jarvis?text=hello", f"{base}/jarvis?token=nope&text=hello", f"{base}/jarvis?token=tok123"):
        with pytest.raises(urllib.error.HTTPError) as e:
            urllib.request.urlopen(url, timeout=10)
        assert e.value.code in (400, 401)


def test_jarvis_text_is_one_short_printable_line():
    assert server.jarvis_text(" a\tb\n c ") == "a b c"
    assert server.jarvis_text("x" * 1000) == "x" * server.JARVIS_MAX_CHARS
    assert server.jarvis_text("hi\x00\x1bthere") == "hi there"


def test_launch_needs_control_and_a_shared_display(running, monkeypatch):
    base, _ = running
    asked = []
    monkeypatch.setattr(server.headset, "launch_on_display",
                        lambda name, mon, w: asked.append(name) or {"launched": True, "message": "Opened Steam on the PC"})
    # Starting programs is control of the PC: refused until "Allow mouse and keyboard control" is on.
    server.Handler.cfg.allow_control = False
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/launch?token=tok123&monitor=1&name=steam")
    assert e.value.code == 403 and not asked
    server.Handler.cfg.allow_control = True
    r = json.load(urllib.request.urlopen(f"{base}/launch?token=tok123&monitor=1&name=steam"))
    assert r["launched"] is True and asked == ["steam"]
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/launch?token=tok123&monitor=1&name=")
    assert e.value.code == 400
    server.Handler.cfg.disabled_monitors = [1]
    with pytest.raises(urllib.error.HTTPError) as e:
        urllib.request.urlopen(f"{base}/launch?token=tok123&monitor=1&name=steam")
    assert e.value.code == 403 and asked == ["steam"]
