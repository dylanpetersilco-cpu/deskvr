import os
import struct
import sys
import time

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_common as c  # noqa: E402
import deskvr_displays as d  # noqa: E402
import deskvr_pairing as p  # noqa: E402
import deskvr_usb as u  # noqa: E402
import deskvr_video as v  # noqa: E402


# ------------------------------------------------------------ stream framing (must match VideoStream.kt)

def test_stream_header_layout_matches_headset_parser():
    h = v.stream_header(1920, 1080)
    assert len(h) == 16
    assert h[:4] == b"DVRV" and h[4] == 1 and h[5] == 1
    assert struct.unpack(">HH", h[6:10]) == (1920, 1080)
    assert h[10:] == b"\x00" * 6


def test_frame_layout_and_roundtrip():
    payload = b"\x00\x00\x00\x01\x67abc"
    f = v.frame_bytes(payload, v.FLAG_KEYFRAME | v.FLAG_CONFIG, 123456789)
    assert len(f) == 16 + len(payload)
    assert struct.unpack(">I", f[:4])[0] == len(payload)
    assert f[4] == 3 and f[5:8] == b"\x00\x00\x00"
    assert struct.unpack(">Q", f[8:16])[0] == 123456789
    (codec, w, hh), frames = v.parse_stream(v.stream_header(640, 360) + f + v.frame_bytes(b"xy", 0, 5))
    assert (codec, w, hh) == (1, 640, 360)
    assert frames == [(3, 123456789, payload), (0, 5, b"xy")]


def test_nal_types_finds_sps_pps_idr():
    buf = b"\x00\x00\x00\x01\x67aa\x00\x00\x00\x01\x68bb\x00\x00\x01\x65cc"
    assert v.nal_types(buf) == [7, 8, 5]


def test_even_size_and_bitrate():
    assert v.even_size(1921, 1081) == (1920, 1080)
    assert 9000 <= v.default_bitrate_kbps(1920, 1080, 30) <= 11000
    assert v.default_bitrate_kbps(160, 90, 1) == 2500


# ------------------------------------------------------------ real encoder (needs PyAV)

def _desktop_like(w, h, t):
    import numpy as np
    img = np.full((h, w, 4), 235, dtype=np.uint8)
    img[: h // 12] = (60, 40, 30, 255)  # title bar
    for row in range(h // 8, h - 20, 18):  # lines of "text"
        img[row: row + 8, 40: 40 + ((row * 7 + t * 13) % (w - 80))] = 20
    return img


def test_h264_encode_decode_roundtrip_and_timing():
    av = pytest.importorskip("av")
    w, h, fps = 1280, 720, 30
    enc = v.H264Encoder(w, h, fps, order=["libx264"])
    assert enc.info.name == "libx264"
    stream = bytearray(v.stream_header(enc.width, enc.height))
    times = []
    for t in range(30):
        frame = _desktop_like(w, h, t)
        t0 = time.perf_counter()
        for flags, data in enc.encode(frame):
            stream += v.frame_bytes(data, flags, t * 33333)
        times.append((time.perf_counter() - t0) * 1000)
    (_, ww, hh), frames = v.parse_stream(bytes(stream))
    assert (ww, hh) == (1280, 720)
    assert frames, "encoder produced no frames"
    # First frame must be a keyframe with SPS/PPS so the headset can start decoding immediately.
    assert frames[0][0] & v.FLAG_KEYFRAME and frames[0][0] & v.FLAG_CONFIG
    assert 7 in v.nal_types(frames[0][2]) and 5 in v.nal_types(frames[0][2])
    # Zero-latency: one packet out per frame in, no B-frame reordering delay.
    assert len(frames) >= 29
    dec = av.CodecContext.create("h264", "r")
    decoded = 0
    for _, _, payload in frames:
        for pkt in dec.parse(payload):
            decoded += len(dec.decode(pkt))
    assert decoded >= 28
    times.sort()
    print(f"\nlibx264 1280x720 encode median {times[len(times)//2]:.1f} ms, max {times[-1]:.1f} ms")


def test_keyframe_on_request():
    pytest.importorskip("av")
    enc = v.H264Encoder(320, 240, 30, order=["libx264"])
    for t in range(5):
        enc.encode(_desktop_like(320, 240, t))
    enc.request_keyframe()
    out = enc.encode(_desktop_like(320, 240, 9))
    assert out and out[0][0] & v.FLAG_KEYFRAME


def test_encoder_falls_back_when_hardware_is_missing():
    pytest.importorskip("av")
    enc = v.H264Encoder(320, 240, 30, order=["h264_nvenc", "libx264"])
    assert enc.info.name in ("h264_nvenc", "libx264")
    if enc.info.name == "libx264":
        assert "h264_nvenc" in enc.info.errors


# ------------------------------------------------------------ pairing

def test_pairing_code_once_and_lockout():
    now = [0.0]
    pr = p.Pairing(window_s=60, max_failures=3, clock=lambda: now[0])
    assert len(pr.code) == 6 and pr.code.isdigit()
    wrong = "000000" if pr.code != "000000" else "111111"
    assert not pr.try_pair(wrong, "x")
    assert pr.try_pair(pr.code, "S23")
    assert pr.paired == ["S23"]
    assert not pr.try_pair(wrong, "x") and not pr.try_pair(wrong, "x")
    assert not pr.open  # 3 failures
    assert not pr.try_pair(pr.code, "S23")


def test_pairing_expires():
    now = [0.0]
    pr = p.Pairing(window_s=10, clock=lambda: now[0])
    now[0] = 11
    assert not pr.try_pair(pr.code, "S23")
    pr.reopen(10)
    assert pr.try_pair(pr.code, "S23")


# ------------------------------------------------------------ discovery (must match PcDiscovery.parseAnswer)

def test_discovery_answer_format():
    a = c.discovery_answer(8765, 1, "DYLAN-PC\n")
    assert a == b"DESKVR-HERE 1 8765 1 DYLAN-PC"
    assert c.DISCOVERY_QUERY == b"DESKVR-FIND 1"


# ------------------------------------------------------------ virtual displays

VDD_XML = """<?xml version='1.0' encoding='utf-8'?>
<vdd_settings>
    <monitors>
        <count>1</count>
    </monitors>
    <gpu><friendlyname>default</friendlyname></gpu>
</vdd_settings>"""


def test_vdd_count_read_and_write():
    assert d.read_vdd_count(VDD_XML) == 1
    out = d.set_vdd_count(VDD_XML, 3)
    assert d.read_vdd_count(out) == 3
    assert "<gpu>" in out
    assert d.read_vdd_count(d.set_vdd_count(VDD_XML, 99)) == 8
    with pytest.raises(ValueError):
        d.set_vdd_count("<vdd_settings/>", 2)


def test_virtual_display_names_and_matching():
    assert d.looks_virtual("Virtual Display Driver")
    assert d.looks_virtual("", "MttVDD")
    assert not d.looks_virtual("DELL U2720Q", "NVIDIA GeForce RTX 3060")
    mons = [{"left": 0, "top": 0, "width": 1920, "height": 1080},
            {"left": 1920, "top": 0, "width": 1920, "height": 1080}]
    win = [{"left": 1920, "top": 0, "width": 1920, "height": 1080, "name": "Generic Monitor", "adapter": "Virtual Display Driver"},
           {"left": 0, "top": 0, "width": 1920, "height": 1080, "name": "DELL U2720Q", "adapter": "NVIDIA"}]
    out = d.match_names(mons, win)
    assert [m["virtual"] for m in out] == [False, True]
    assert out[0]["name"] == "DELL U2720Q"


def test_vdd_status_missing(tmp_path):
    assert d.vdd_status(str(tmp_path / "none.xml"))["installed"] is False
    f = tmp_path / "vdd_settings.xml"
    f.write_text(VDD_XML)
    assert d.vdd_status(str(f)) == {"installed": True, "count": 1, "settings": str(f)}


# ------------------------------------------------------------ USB link parsing

def test_adb_output_parsing():
    out = "List of devices attached\nR5CW123ABC\tdevice\nemulator-5554\toffline\nXYZ\tunauthorized\n"
    assert u.parse_devices(out) == ["R5CW123ABC"]
    rev = "R5CW123ABC tcp:8765 tcp:8765\nR5CW123ABC tcp:8766 tcp:8766\n"
    assert u.parse_reverse_list(rev) == {("R5CW123ABC", 8765), ("R5CW123ABC", 8766)}
    # A Galaxy S23 over USB names the link "UsbFfs", not its serial: the ports must still count.
    assert u.reverse_ports("UsbFfs tcp:8765 tcp:8765\nUsbFfs tcp:8766 tcp:8766\n") == {8765, 8766}


def test_key_names_cover_navigation_and_function_keys():
    for k in ("enter", "esc", "pageup", "f5", "f12", "home", "space"):
        assert k in c.KEY_NAMES


def test_capture_falls_back_to_gdi_off_windows():
    import deskvr_capture as cap

    class S:
        def grab(self, mon):
            class Shot:
                width, height = 4, 2
                bgra = bytes(range(32))
            return Shot()

    c, why = cap.open_capture(S(), {"left": 0, "top": 0, "width": 4, "height": 2})
    assert c.name == "gdi"
    assert c.grab().shape == (2, 4, 4)


def test_dxgi_capture_returns_first_frame_then_only_changes(monkeypatch):
    import sys
    import types

    import numpy as np

    import deskvr_capture as cap

    class Rect:
        left, top, right, bottom = 0, 0, 4, 2

    class Out:
        class desc:
            DesktopCoordinates = Rect

    class Cam:
        def __init__(self):
            self.calls = 0
            self.released = False

        def grab(self, new_frame_only=True):
            self.calls += 1
            return np.zeros((2, 4, 4), np.uint8) if (not new_frame_only or self.calls == 3) else None

        def release(self):
            self.released = True

    fake = types.ModuleType("dxcam")
    fake.__dict__["__factory"] = types.SimpleNamespace(outputs=[[Out()]])
    fake.create = lambda **kw: Cam()
    monkeypatch.setitem(sys.modules, "dxcam", fake)
    c = cap.DxgiCapture({"left": 0, "top": 0, "width": 4, "height": 2})
    assert c.grab() is not None      # first frame for a new viewer
    assert c.grab() is None          # nothing changed
    assert c.grab() is not None      # changed
    c2 = cap.DxgiCapture({"left": 0, "top": 0, "width": 4, "height": 2})
    assert c2.cam is c.cam           # two viewers of one display share the camera
    c.close()
    assert cap._shared               # still held by the second viewer
    c2.close()
    assert not cap._shared
