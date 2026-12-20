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


class _FakeWindows:
    def __init__(self, fg, exe):
        self.fg, self.exe, self.moved = fg, exe, []

    def foreground_window(self):
        return self.fg

    def window_exe(self, hwnd):
        return self.exe

    def move_to_display(self, hwnd, mon):
        self.moved.append((hwnd, mon["left"]))
        return True


def test_page_opened_in_a_browser_already_in_front_still_moves_to_the_headset_display(monkeypatch):
    monkeypatch.setattr(hs.subprocess, "Popen", lambda *a, **k: None)
    monkeypatch.setattr(hs.sys, "platform", "linux")
    w = _FakeWindows(fg=42, exe="chrome.exe")
    msg = hs.open_on_display("https://www.youtube.com/", {"left": 1920, "top": 0, "width": 1920, "height": 1080}, w, wait_s=0.3)
    assert msg == "Opened on the PC" and w.moved == [(42, 1920)]


def test_a_non_browser_window_in_front_is_never_moved(monkeypatch):
    monkeypatch.setattr(hs.subprocess, "Popen", lambda *a, **k: None)
    monkeypatch.setattr(hs.sys, "platform", "linux")
    w = _FakeWindows(fg=42, exe="notepad.exe")
    hs.open_on_display("https://www.youtube.com/", {"left": 1920, "top": 0, "width": 1920, "height": 1080}, w, wait_s=0.3)
    assert w.moved == []


def test_known_browsers_open_a_new_window_so_existing_tabs_stay_put():
    assert hs.new_window_command(r"C:\Program Files\Google\Chrome\Application\chrome.exe", "https://youtube.com/") == [
        r"C:\Program Files\Google\Chrome\Application\chrome.exe", "--new-window", "https://youtube.com/"]
    assert hs.new_window_command(r"C:\x\firefox.exe", "https://a.b/")[1] == "-new-window"
    assert hs.new_window_command(r"C:\x\unknown.exe", "https://a.b/") is None
    assert hs.new_window_command(None, "https://a.b/") is None


def test_presses_made_while_the_headset_was_away_are_not_replayed():
    from deskvr_headset import EventBus

    bus = EventBus()
    seq = bus.post({"cmd": "left"})
    # Pretend the headset lost the link and these presses happened long ago.
    for _ in range(3):
        bus.post({"cmd": "left"})
    for _, e in bus._events:
        e["at"] -= 60
    latest, new = bus.after(seq)
    assert latest == seq + 3 and new == []
    bus.post({"cmd": "right"})
    latest, new = bus.after(latest)
    assert [e["cmd"] for e in new] == ["right"]


def test_a_chat_app_jumping_to_the_front_is_not_moved_but_the_new_browser_window_is(monkeypatch):
    monkeypatch.setattr(hs.subprocess, "Popen", lambda *a, **k: None)
    monkeypatch.setattr(hs.sys, "platform", "linux")
    monkeypatch.setattr(hs.time, "sleep", lambda s: None)

    class Seq(_FakeWindows):
        def __init__(self):
            super().__init__(fg=1, exe="")
            self.fronts = iter([1, 7, 7, 9])  # before, chat app, chat app, the new browser window

        def foreground_window(self):
            self.fg = next(self.fronts, 9)
            return self.fg

        def window_exe(self, hwnd):
            return {7: "slack.exe", 9: "chrome.exe"}.get(hwnd, "")

    w = Seq()
    msg = hs.open_on_display("https://www.youtube.com/", {"left": 1920, "top": 0, "width": 1920, "height": 1080}, w, wait_s=5)
    assert msg == "Opened on the PC" and w.moved == [(9, 1920)]


def test_claude_opens_in_the_claude_app_when_it_is_installed(monkeypatch):
    started = []
    monkeypatch.setattr(hs.subprocess, "Popen", lambda cmd, **k: started.append(cmd))
    monkeypatch.setattr(hs, "claude_app_command", lambda: [r"C:\Users\d\AppData\Local\AnthropicClaude\claude.exe"])
    monkeypatch.setattr(hs.time, "sleep", lambda s: None)

    class Seq(_FakeWindows):
        def __init__(self):
            super().__init__(fg=1, exe="")
            self.fronts = iter([1, 5])

        def foreground_window(self):
            self.fg = next(self.fronts, 5)
            return self.fg

        def window_exe(self, hwnd):
            return {5: "claude.exe"}.get(hwnd, "")

    w = Seq()
    msg = hs.open_on_display("https://claude.ai/", {"left": 1920, "top": 0, "width": 1920, "height": 1080}, w, wait_s=5)
    assert started == [[r"C:\Users\d\AppData\Local\AnthropicClaude\claude.exe"]]
    assert msg == "Opened on the PC" and w.moved == [(5, 1920)]


def test_claude_app_is_found_only_where_it_is_installed():
    env = {"LOCALAPPDATA": r"C:\L", "ProgramFiles": r"C:\P"}
    assert hs.claude_app_exe(env, isfile=lambda p: p.endswith("AnthropicClaude" + hs.os.sep + "claude.exe"))
    assert hs.claude_app_exe(env, isfile=lambda p: False) is None
    assert hs.is_claude_url("https://claude.ai/new") and not hs.is_claude_url("https://youtube.com/")


def test_store_claude_app_starts_by_its_app_id(monkeypatch):
    monkeypatch.setattr(hs, "claude_app_exe", lambda: None)
    monkeypatch.setattr(hs, "claude_store_app_id", lambda: "Claude_pzs8sxrjxfjjc!Claude")
    assert hs.claude_app_command() == ["explorer.exe", "shell:AppsFolder\\Claude_pzs8sxrjxfjjc!Claude"]
    monkeypatch.setattr(hs, "claude_store_app_id", lambda: None)
    assert hs.claude_app_command() is None


# ---------------------------------------------------------------- "Jarvis, open <program>" (20 Dec)

_APPS = [{"Name": n, "AppID": f"id.{i}"} for i, n in enumerate(
    ["Word", "WordPad", "Uninstall Steam", "Steam", "Google Chrome", "Minecraft Launcher", "Sticky Notes",
     "Visual Studio Code", "OBS Studio", "Spotify", "Google Slides", "Steam Help"])]


def _pick(q):
    app = hs.find_start_app(q, _APPS)
    return app["Name"] if app else None


def test_programs_are_found_by_name_strictly():
    assert _pick("word") == "Word"
    assert _pick("steam") == "Steam"
    assert _pick("chrome") == "Google Chrome"
    assert _pick("minecraft") == "Minecraft Launcher"
    assert _pick("Visual Studio Code") == "Visual Studio Code"
    assert _pick("obs") == "OBS Studio"
    assert _pick("up the google slides app") == "Google Slides"
    assert _pick("wordpad") == "WordPad"
    assert _pick("excel") is None
    assert _pick("slides show") is None
    assert _pick("") is None


def test_launch_starts_the_program_and_moves_its_window(monkeypatch):
    started = []
    monkeypatch.setattr(hs.subprocess, "Popen", lambda cmd, *a, **k: started.append(cmd))
    monkeypatch.setattr(hs.sys, "platform", "win32")
    w = _FakeWindows(fg=7, exe="steam.exe")
    w.foreground_window = iter([1, 7, 7, 7, 7]).__next__  # before, then the new window
    r = hs.launch_on_display("steam", {"left": 1920, "top": 0, "width": 1920, "height": 1080}, w, apps=_APPS, wait_s=3)
    assert r == {"launched": True, "message": "Opened Steam on the PC"}
    assert started == [["explorer.exe", "shell:AppsFolder\\id.3"]] and w.moved == [(7, 1920)]


def test_launch_of_an_unknown_name_starts_nothing(monkeypatch):
    started = []
    monkeypatch.setattr(hs.subprocess, "Popen", lambda cmd, *a, **k: started.append(cmd))
    r = hs.launch_on_display("google sheets", {"left": 0, "top": 0}, _FakeWindows(fg=1, exe="x.exe"), apps=_APPS, wait_s=0.1)
    assert r["launched"] is False and started == []
