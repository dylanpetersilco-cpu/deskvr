"""PC -> headset: shortcuts on the PC keyboard that act in the headset, and helpers for
keyboard-and-mouse mode (move the pointer to the screen you look at, open a web page on a display).

Shortcuts (hold Ctrl + Alt + Shift). Ctrl+Alt+arrow alone is avoided on purpose: Intel graphics
drivers use it to rotate the screen.
  arrows          move the screen you look at (left/right/up/down)
  Page Up / Down  bring it nearer / push it further
  + / -           make it bigger / smaller
  Enter           select what you look at (a button, a menu item, a screen)
  R               recentre everything in front of you
  M               open or close the menu (dock)
  H               hand tracking on/off
  G               show/hide the ghost hands (tracking keeps working)

The headset fetches these with a long poll on GET /events (so they work over the USB cable too).
"""
from __future__ import annotations

import os
import subprocess
import sys
import threading
import time
from collections import deque

# Windows virtual-key codes -> command.
VK_COMMANDS = {
    0x25: "move_left", 0x27: "move_right", 0x26: "move_up", 0x28: "move_down",
    0x21: "nearer", 0x22: "further",
    0xBB: "bigger", 0x6B: "bigger",      # '=/+' key and numpad +
    0xBD: "smaller", 0x6D: "smaller",    # '-' key and numpad -
    0x0D: "select",
    0x52: "recenter",                    # R
    0x4D: "menu",                        # M
    0x48: "toggle_hands",                # H
    0x47: "toggle_ghost",                # G: show/hide the ghost hands (tracking keeps working)
}
COMMANDS = sorted(set(VK_COMMANDS.values()))


def command_for(vk: int | None, ctrl: bool, alt: bool, shift: bool, win: bool = False) -> str | None:
    """The headset command for a key press, or None. Only Ctrl+Alt+Shift (without Win) counts."""
    if vk is None or not (ctrl and alt and shift) or win:
        return None
    return VK_COMMANDS.get(vk)


class EventBus:
    """Numbered events for the headset. Keeps the last 64; a poll returns those after `after` that are
    at most MAX_AGE_S old (older presses are dropped, not replayed)."""

    MAX_AGE_S = 3.0

    def __init__(self, keep: int = 64):
        self._events: deque[tuple[int, dict]] = deque(maxlen=keep)
        self._seq = 0
        self._cond = threading.Condition()

    @property
    def seq(self) -> int:
        return self._seq

    def post(self, event: dict) -> int:
        with self._cond:
            self._seq += 1
            self._events.append((self._seq, dict(event, seq=self._seq, at=time.time())))
            self._cond.notify_all()
            return self._seq

    def after(self, after: int, timeout: float = 0.0) -> tuple[int, list[dict]]:
        """(latest seq, events newer than `after`), waiting up to `timeout` s for one to arrive.
        A headset that is new (after < 0) or far behind gets only the latest seq, never old keys."""
        deadline = time.monotonic() + timeout
        with self._cond:
            while True:
                if after < 0 or after > self._seq:
                    # New headset, or one that knew an earlier run of DeskVR (its numbers are from before
                    # a restart): answer at once with the current number so it starts over from here.
                    return self._seq, []
                # Shortcuts are for now: a headset that was away (cable out, PC asleep) must not replay
                # presses made in the meantime when it comes back.
                fresh_after = time.time() - self.MAX_AGE_S
                new = [e for s, e in self._events if s > after and e["at"] >= fresh_after]
                if new or timeout <= 0:
                    return self._seq, new
                left = deadline - time.monotonic()
                if left <= 0:
                    return self._seq, []
                self._cond.wait(left)


class ShortcutListener:
    """Watches this PC's keyboard for the Ctrl+Alt+Shift shortcuts (pynput, LGPL, already used for input)."""

    def __init__(self, bus: EventBus, log=print):
        self.bus, self.log = bus, log
        self._down: set[str] = set()
        self._listener = None

    def start(self) -> bool:
        try:
            from pynput import keyboard
        except Exception as e:  # noqa: BLE001
            self.log(f"Headset shortcuts unavailable: {e}")
            return False
        K = keyboard.Key
        mods = {K.ctrl: "ctrl", K.ctrl_l: "ctrl", K.ctrl_r: "ctrl", K.alt: "alt", K.alt_l: "alt", K.alt_r: "alt",
                K.alt_gr: "alt", K.shift: "shift", K.shift_l: "shift", K.shift_r: "shift",
                K.cmd: "win", K.cmd_l: "win", K.cmd_r: "win"}

        def vk_of(key):
            v = getattr(key, "vk", None)
            if v is None and getattr(key, "value", None) is not None:
                v = getattr(key.value, "vk", None)
            return v

        def on_press(key):
            m = mods.get(key)
            if m:
                self._down.add(m)
                return
            cmd = command_for(vk_of(key), "ctrl" in self._down, "alt" in self._down, "shift" in self._down,
                              "win" in self._down)
            if cmd:
                self.bus.post({"type": "command", "command": cmd})

        def on_release(key):
            m = mods.get(key)
            if m:
                self._down.discard(m)

        try:
            self._listener = keyboard.Listener(on_press=on_press, on_release=on_release)
            self._listener.daemon = True
            self._listener.start()
            return True
        except Exception as e:  # noqa: BLE001
            self.log(f"Headset shortcuts unavailable: {e}")
            return False


def display_center(mon: dict) -> tuple[int, int]:
    return mon["left"] + mon["width"] // 2, mon["top"] + mon["height"] // 2


def pointer_to_display(mon: dict, current: tuple[int, int] | None, move) -> bool:
    """Puts the mouse pointer in the middle of display `mon` unless it is already on it.
    `move(x, y)` sets the pointer. Returns True when it moved."""
    if current is not None:
        x, y = current
        if mon["left"] <= x < mon["left"] + mon["width"] and mon["top"] <= y < mon["top"] + mon["height"]:
            return False
    move(*display_center(mon))
    return True


def set_pointer(x: int, y: int) -> None:
    if sys.platform == "win32":
        import ctypes
        ctypes.windll.user32.SetCursorPos(int(x), int(y))


def safe_web_url(url: str) -> str | None:
    """Only plain web addresses may be opened from the headset (never files or programs)."""
    from urllib.parse import urlparse
    u = (url or "").strip()
    p = urlparse(u)
    if p.scheme not in ("http", "https") or not p.netloc or len(u) > 2000 or any(c in u for c in "\r\n\"'<>` "):
        return None
    return u


def open_on_display(url: str, mon: dict, windows_mod, wait_s: float = 6.0, log=print) -> str:
    """Opens `url` in the PC's default browser and moves the new browser window onto display `mon`,
    maximised there. Returns a short result for the headset."""
    before = windows_mod.foreground_window() if hasattr(windows_mod, "foreground_window") else None
    log(f"Open from headset: {url} -> display at x={mon.get('left')}, y={mon.get('top')}")
    allowed = BROWSER_EXES
    app = claude_app_command() if is_claude_url(url) else None
    if app:
        # Claude opens in the Claude desktop app, where Dylan is already signed in (16 Dec ask), not a browser tab.
        allowed = BROWSER_EXES | {"claude.exe"}
        subprocess.Popen(app)  # noqa: S603  (fixed program, no arguments from the headset)
    elif sys.platform == "win32":
        # A NEW browser window, so a browser you already have open (with your own tabs) stays where it is
        # (Dylan's Chrome window with his other tabs was moved onto the headset screen).
        cmd = new_window_command(default_browser_exe(), url)
        if cmd:
            subprocess.Popen(cmd)  # noqa: S603  (url checked by safe_web_url)
        else:
            os.startfile(url)  # noqa: S606  (default browser; url checked by safe_web_url)
    else:
        subprocess.Popen(["xdg-open", url])  # noqa: S603,S607  dev machines only
    deadline = time.monotonic() + wait_s
    fg = None
    while time.monotonic() < deadline:
        time.sleep(0.25)
        fg = windows_mod.foreground_window() if hasattr(windows_mod, "foreground_window") else None
        if fg and fg != before:
            # Only a browser window: a chat app or notification that takes the front meanwhile is not
            # moved and maximised in its place. (When the exe can't be read, trust the new window.)
            fg_exe = windows_mod.window_exe(fg) if hasattr(windows_mod, "window_exe") else ""
            if fg_exe and fg_exe not in allowed:
                continue
            time.sleep(0.4)  # let the browser finish creating its window
            if windows_mod.move_to_display(fg, mon):
                return "Opened on the PC"
            break
    # A browser that was already in front opens the page as a new tab in its own window, so the front
    # window never changes: move that window too, so the page never stays on the laptop's own screen.
    exe = windows_mod.window_exe(fg) if fg and hasattr(windows_mod, "window_exe") else ""
    if fg and fg == before and exe in allowed and windows_mod.move_to_display(fg, mon):
        return "Opened on the PC"
    return "Opened on the PC (move the browser window onto this screen if it opened elsewhere)"


# ---------------------------------------------------------------- "Jarvis, open <program>" (20 Dec)

_SKIP_APP_WORDS = ("uninstall", "uninstaller", "readme", "help", "documentation", "release notes", "website", "manual", "license")
_LEADING = {"up", "the", "my", "a", "an", "me"}
_TRAILING = {"app", "application", "program", "website", "site", "page", "please", "for", "me", "now"}


def _words(text: str) -> list[str]:
    import re
    t = re.sub(r"([a-z])([A-Z])", r"\1 \2", text or "").lower().replace("+", " plus ")
    return [w for w in re.sub(r"[^a-z0-9 ]", " ", t.replace("'", "")).split() if w]


def clean_app_name(name: str) -> list[str]:
    """The name as said, without "up / the / my" in front and "app / please" behind."""
    w = _words(name)
    while w and w[0] in _LEADING:
        w.pop(0)
    while w and w[-1] in _TRAILING:
        w.pop()
    return w


def find_start_app(name: str, apps: list[dict]) -> dict | None:
    """The Start-menu app (`{"Name", "AppID"}`) called `name`, strictly: every word said must be (the start of,
    for 4+ letters) a word of its name, so "word" finds Word but "slides" finds nothing without a Slides app.
    Same rule as the phone's core AppNameMatch."""
    q = clean_app_name(name)
    if not q:
        return None
    joined_q = "".join(q)
    best, best_score = None, None
    for app in apps:
        raw = str(app.get("Name") or "")
        n = _words(raw)
        if not n or not app.get("AppID"):
            continue
        if any(s in raw.lower() and s not in " ".join(q) for s in _SKIP_APP_WORDS):
            continue
        exact = n == q or "".join(n) == joined_q
        all_in = all(any(x == w or (len(w) >= 4 and x.startswith(w)) for x in n) for w in q)
        if not exact and not all_in:
            continue
        score = (0 if exact else 1000) + max(0, len(n) - len(q)) * 10 + min(len(raw), 9)
        if best_score is None or score < best_score:
            best, best_score = app, score
    return best


_start_apps: dict = {"at": 0.0, "apps": []}
_start_apps_lock = threading.Lock()


def start_app_by_id(app_id: str) -> dict | None:
    """One Start-menu entry by its id. The list already in memory will do, however old: a wall of icons asking one
    by one must not start PowerShell again."""
    if not app_id:
        return None
    from deskvr_os import app_by_id
    return app_by_id(app_id, _start_apps["apps"]) or app_by_id(app_id, start_apps())


def start_apps(run=subprocess.run, now=time.monotonic) -> list[dict]:
    """This PC's Start-menu apps (PowerShell Get-StartApps: desktop programs and Store apps), cached for 5 minutes."""
    with _start_apps_lock:  # several requests at once wait for one answer
        return _read_start_apps(run, now)


def _read_start_apps(run, now) -> list[dict]:
    if _start_apps["apps"] and now() - _start_apps["at"] < 300:
        return _start_apps["apps"]
    apps: list[dict] = []
    if sys.platform == "win32":
        try:
            import json
            out = run(["powershell", "-NoProfile", "-Command",
                       "Get-StartApps | Select-Object Name, AppID | ConvertTo-Json -Compress"],
                      capture_output=True, text=True, errors="replace", timeout=15, creationflags=0x08000000).stdout.strip()
            data = json.loads(out) if out else []
            apps = [data] if isinstance(data, dict) else [a for a in data if isinstance(a, dict)]
        except Exception:  # noqa: BLE001
            apps = []
    _start_apps.update(at=now(), apps=apps)
    return apps


def launch_on_display(name: str, mon: dict, windows_mod, apps: list[dict] | None = None, wait_s: float = 8.0, log=print) -> dict:
    """Starts the Start-menu program called `name` and moves its new window onto display `mon`.
    Returns {"launched": bool, "message": str}; not launched when this PC has no program by that name."""
    app = find_start_app(name, start_apps() if apps is None else apps)
    if app is None:
        return {"launched": False, "message": f"No program called {name} on the PC"}
    return launch_app(app, mon, windows_mod, wait_s, log)


def launch_app(app: dict, mon: dict, windows_mod, wait_s: float = 8.0, log=print) -> dict:
    """Starts one entry of start_apps() and moves its new window onto display `mon`."""
    app_id = str(app["AppID"])
    if any(c in app_id for c in "\r\n\"<>|&^%"):
        return {"launched": False, "message": "That program's id can't be started safely"}
    label = str(app.get("Name") or app_id)
    log(f"Launch from headset: {label} ({app_id}) -> display at x={mon.get('left')}, y={mon.get('top')}")

    def start():
        # The shell's own way to start any Start-menu entry, desktop program or Store app alike. The id comes
        # from this PC's own Start menu, never from the headset.
        subprocess.Popen(["explorer.exe", "shell:AppsFolder\\" + app_id])  # noqa: S603,S607
    if start_and_place(start, mon, windows_mod, wait_s):
        return {"launched": True, "message": f"Opened {label} on the PC"}
    return {"launched": True, "message": f"Started {label} on the PC (move its window onto this screen if it opened elsewhere)"}


def start_and_place(start, mon: dict, windows_mod, wait_s: float = 8.0) -> bool:
    """Runs `start`, waits for the window it opens to come to the front and moves that onto display `mon`."""
    has_fg = hasattr(windows_mod, "foreground_window")
    before = windows_mod.foreground_window() if has_fg else None
    if sys.platform == "win32":
        start()
    deadline = time.monotonic() + wait_s
    while time.monotonic() < deadline:
        time.sleep(0.3)
        fg = windows_mod.foreground_window() if has_fg else None
        if fg and fg != before:
            exe = windows_mod.window_exe(fg) if hasattr(windows_mod, "window_exe") else ""
            if exe in ("explorer.exe", "searchhost.exe", "shellexperiencehost.exe"):
                continue
            time.sleep(0.6)  # let the program finish laying out its window
            return bool(windows_mod.move_to_display(fg, mon))
    return False


def is_claude_url(url: str) -> bool:
    from urllib.parse import urlparse
    host = (urlparse(url).hostname or "").lower()
    return host == "claude.ai" or host.endswith(".claude.ai")


def claude_app_exe(env=None, isfile=os.path.isfile) -> str | None:
    """The Claude desktop app's program on this PC (Windows), or None when it isn't installed."""
    env = os.environ if env is None else env
    local = env.get("LOCALAPPDATA", "")
    progs = env.get("ProgramFiles", "")
    for path in (
        os.path.join(local, "AnthropicClaude", "claude.exe") if local else "",
        os.path.join(local, "Programs", "Claude", "Claude.exe") if local else "",
        os.path.join(progs, "Claude", "Claude.exe") if progs else "",
    ):
        if path and isfile(path):
            return path
    return None


_store_app_id: list[str | None] = []


def claude_store_app_id(run=subprocess.run) -> str | None:
    """App id of the Microsoft Store Claude app (e.g. "Claude_pzs8sxrjxfjjc!Claude"), or None. Looked up once."""
    if _store_app_id:
        return _store_app_id[0]
    found = None
    if sys.platform == "win32":
        try:
            out = run(["powershell", "-NoProfile", "-Command",
                       "Get-StartApps | Where-Object { $_.Name -eq 'Claude' } | Select-Object -First 1 -ExpandProperty AppID"],
                      capture_output=True, text=True, timeout=10, creationflags=0x08000000).stdout.strip()
            found = out if out and "!" in out and "\n" not in out else None
        except Exception:  # noqa: BLE001
            found = None
    _store_app_id.append(found)
    return found


def claude_app_command() -> list[str] | None:
    """How to start the Claude desktop app: its program (installer version) or its Store app id, else None."""
    exe = claude_app_exe()
    if exe:
        return [exe]
    app_id = claude_store_app_id()
    if app_id:
        return ["explorer.exe", "shell:AppsFolder\\" + app_id]
    return None


def default_browser_exe() -> str | None:
    """Full path of the default web browser's program (Windows), or None if it can't be read."""
    if sys.platform != "win32":
        return None
    try:
        import shlex
        import winreg
        key = r"Software\Microsoft\Windows\Shell\Associations\UrlAssociations\https\UserChoice"
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, key) as k:
            prog_id = winreg.QueryValueEx(k, "ProgId")[0]
        with winreg.OpenKey(winreg.HKEY_CLASSES_ROOT, prog_id + r"\shell\open\command") as k:
            command = winreg.QueryValueEx(k, "")[0]
        exe = shlex.split(command, posix=False)[0].strip('"')
        return exe if os.path.isfile(exe) else None
    except Exception:  # noqa: BLE001
        return None


def new_window_command(exe: str | None, url: str) -> list[str] | None:
    """Command that opens `url` in a new window of a known browser, or None (then the shell opens it)."""
    if not exe:
        return None
    name = exe.replace("/", "\\").rsplit("\\", 1)[-1].lower()
    if name in ("chrome.exe", "msedge.exe", "brave.exe", "vivaldi.exe", "opera.exe"):
        return [exe, "--new-window", url]
    if name == "firefox.exe":
        return [exe, "-new-window", url]
    return None


BROWSER_EXES = {"chrome.exe", "msedge.exe", "firefox.exe", "brave.exe", "opera.exe", "vivaldi.exe", "iexplore.exe"}
