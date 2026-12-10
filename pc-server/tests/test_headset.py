"""PC shortcuts for the headset, the mouse pointer overlay, hand-tracking wire format, USB tools."""
import os
import sys
import threading
import time
import zipfile

import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_cursor as cur  # noqa: E402
import deskvr_hands as hands  # noqa: E402
import deskvr_headset as hs  # noqa: E402
import deskvr_usb as usb  # noqa: E402


def test_shortcuts_need_ctrl_alt_shift_and_avoid_intel_rotation():
    assert hs.command_for(0x25, True, True, True) == "move_left"
    assert hs.command_for(0x21, True, True, True) == "nearer"
    assert hs.command_for(0xBB, True, True, True) == "bigger"
    assert hs.command_for(0x48, True, True, True) == "toggle_hands"
    # Ctrl+Alt+arrow alone rotates the screen on Intel graphics: never ours.
    assert hs.command_for(0x25, True, True, False) is None
    assert hs.command_for(0x25, True, True, True, win=True) is None
    assert hs.command_for(0x41, True, True, True) is None  # A is not a shortcut


def test_event_bus_long_poll_and_new_headset_gets_no_old_keys():
    bus = hs.EventBus()
    bus.post({"type": "command", "command": "menu"})
    seq, ev = bus.after(-1)
    assert seq == 1 and ev == []  # a headset connecting later must not replay old key presses
    threading.Timer(0.2, lambda: bus.post({"type": "command", "command": "select"})).start()
    t = time.monotonic()
    seq, ev = bus.after(1, timeout=5)
    assert [e["command"] for e in ev] == ["select"] and seq == 2 and time.monotonic() - t < 4
    seq, ev = bus.after(2, timeout=0.1)
    assert ev == []


def test_safe_web_url():
    assert hs.safe_web_url("https://claude.ai/") == "https://claude.ai/"
    for bad in ("file:///C:/x.exe", "javascript:alert(1)", "C:\\Windows\\notepad.exe", "https://a.b/\"&calc", "http://"):
        assert hs.safe_web_url(bad) is None


def test_pointer_to_display():
    mon = {"left": 1920, "top": 0, "width": 1280, "height": 720}
    moved = []
    assert hs.pointer_to_display(mon, (2000, 10), lambda x, y: moved.append((x, y))) is False
    assert hs.pointer_to_display(mon, (10, 10), lambda x, y: moved.append((x, y))) is True
    assert moved == [(1920 + 640, 360)]


def test_pointer_overlay_draws_a_copy_and_notices_moves():
    mon = {"left": 100, "top": 0, "width": 200, "height": 100}
    pos = [(150, 50)]
    ov = cur.PointerOverlay(mon, locate=lambda: pos[0])
    frame = np.full((100, 200, 4), 40, np.uint8)
    assert ov.poll() is True       # appeared on this display
    assert ov.poll() is False      # did not move
    out = ov.apply(frame)
    assert frame.max() == 40       # the captured frame itself is untouched
    assert out[50 + 6, 50 + 2, 0] == 255 and out[50, 50, 0] == 20  # white inside, dark edge at the tip
    pos[0] = (5000, 5000)          # moved to another display
    assert ov.poll() is True and ov.apply(frame) is frame
    # Scaled capture (display 200x100 sent as 100x50): the tip maps to half the coordinates.
    pos[0] = (150, 50)
    ov.poll()
    small = ov.apply(np.full((50, 100, 4), 40, np.uint8))
    assert small[25 + 6, 25 + 2, 0] == 255


def test_hand_frame_wire_format():
    data = hands.pack_frame(42, b"\xff\xd8jpeg")
    assert hands.parse_frame(data) == (42, b"\xff\xd8jpeg")
    for bad in (b"", b"12345678", b"x" * (hands.MAX_FRAME_BYTES + 100)):
        try:
            hands.parse_frame(bad)
            raise AssertionError("accepted a bad frame")
        except ValueError:
            pass
    msg = hands.result_message(7, 12.34, [{"label": "Left", "score": 0.9, "lm": [0.0] * 63}])
    assert msg["id"] == 7 and msg["ms"] == 12.3 and len(msg["hands"][0]["lm"]) == 63


def test_hand_service_reports_why_it_is_unavailable(tmp_path):
    s = hands.HandService(str(tmp_path), enabled=False)
    assert s.available() is False and "hands_on_pc" in s.reason


def test_platform_tools_zip_is_unpacked_safely(tmp_path):
    z = tmp_path / "pt.zip"
    with zipfile.ZipFile(z, "w") as f:
        f.writestr("platform-tools/adb.exe", b"MZ")
        f.writestr("platform-tools/adb" if os.name != "nt" else "platform-tools/AdbWinApi.dll", b"x")
        f.writestr("platform-tools/../../evil.txt", b"no")
        f.writestr("other/readme.txt", b"no")
    dest = tmp_path / "tools"
    if os.name == "nt":
        adb = usb.extract_platform_tools(str(z), str(dest))
        assert os.path.basename(adb) == "adb.exe"
    else:
        adb = usb.extract_platform_tools(str(z), str(dest))
        assert os.path.basename(adb) == "adb"
    assert not (tmp_path / "evil.txt").exists() and not (dest / "readme.txt").exists()


def test_headset_from_before_a_restart_starts_over_at_once():
    import time as _t
    bus = hs.EventBus()
    bus.post({"command": "select"})
    t0 = _t.monotonic()
    seq, events = bus.after(57, timeout=5.0)  # the headset remembers seq 57 from DeskVR's last run
    assert (seq, events) == (1, [])
    assert _t.monotonic() - t0 < 1.0
    bus.post({"command": "bigger"})
    seq, events = bus.after(seq, timeout=1.0)
    assert [e["command"] for e in events] == ["bigger"]
