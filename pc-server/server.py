"""
DeskVR PC companion.

Your Windows PC is the computer; the phone in the headset is the screen. The companion streams
each Windows display (real monitors and Virtual Display Driver monitors) to the headset as its own
H.264 video, so every floating screen in VR is an independent Windows desktop.

WARNING: this shares what is on your screen with devices that have the token.
Only run it on a network you trust, and stop it (Ctrl+C) when you're done.

Transport: HTTPS and WSS with this PC's own certificate (deskvr_tls.py); the headset pins its
fingerprint. Plain HTTP on the same port only serves /, /DeskVR.apk and /health.

Endpoints (all need the token, as X-DeskVR-Token or ?token=..., except /pair, /health, / and /DeskVR.apk):
  GET /  and /DeskVR.apk -> "Get the phone app" page with a QR code, and the APK next to the exe
  GET /stream?source=window:HWND -> MJPEG of one app window (no driver needed)
  GET /video?source=window:HWND&w=&h=&fps= -> H.264 of one app window (ends when it resizes; reopen)
  GET /pair?code=123456&device=S23 -> {"token": ...} once, with the 6-digit code shown on the PC
  GET /monitors   -> JSON list of displays (name, virtual, size)
  GET /video?monitor=1&w=1920&h=1080&fps=30&kbps=8000 -> DeskVR video stream v1 (H.264)
  GET /stream?monitor=1&w=1280&h=720&fps=30 -> multipart/x-mixed-replace MJPEG (fallback)
  GET /stats      -> JSON encoder/capture timings per open stream
  GET /time       -> {"now_us": PC wall clock}; the headset uses it to measure end-to-end video latency
  GET /display/modes?monitor=N -> current mode and the modes Windows lists for that display
  GET /display/set?monitor=N&next=1 | &aspect=1.78 | &w=..&h=..[&hz=..] -> change it (virtual displays by default)
  GET /display/count?n=4 -> ask for more/fewer virtual monitors; confirmed in the PC window (+ Windows UAC)
  GET /jarvis?text=open%20youtube -> the headset's Jarvis runs that line as if you said it (plugin door)
  GET /health     -> "ok"
UDP 47620: answers "DESKVR-FIND 1" so the headset can find this PC on Wi-Fi.
USB: run with adb installed and the phone plugged in; ports are forwarded with adb reverse.
Optional mouse/keyboard control (OFF by default) on wss://<ip>:<control_port>/control?token=...
"""
from __future__ import annotations

import asyncio
import ctypes
import html
import io
import json
import os
import socket
import ssl
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import numpy as np

import deskvr_apppage as apppage
import deskvr_capture as capture
import deskvr_common as common
import deskvr_cursor as cursor
import deskvr_displays as displays
import deskvr_hands as hands
import deskvr_mirror as mirror
import deskvr_headset as headset
import deskvr_modes as modes
import deskvr_os as pc_os
import deskvr_pairing as pairing
import deskvr_perf as perf
import deskvr_tls as tls
import deskvr_usb as usb
import deskvr_video as video
import deskvr_windows as capture_windows

# A viewer going away: plain sockets raise the first three; over TLS it is an SSL EOF.
DISCONNECTED = (ConnectionResetError, BrokenPipeError, ConnectionAbortedError, ssl.SSLEOFError, ssl.SSLZeroReturnError)

HERE = os.path.dirname(os.path.abspath(__file__))
# config.json lives next to DeskVR-PC.exe when frozen (not in the temporary unpack folder).
APP_DIR = os.path.dirname(sys.executable) if getattr(sys, "frozen", False) else HERE
CONFIG_PATH = os.path.join(APP_DIR, "config.json")


LOG_PATH = os.path.join(APP_DIR, "deskvr.log")


def ensure_std_streams(log_path: str = LOG_PATH) -> None:
    """DeskVR-PC.exe is a windowed app (no console), so Python starts with sys.stdout and
    sys.stderr set to None. Every HTTP request logs through sys.stderr.write, which then raised
    and dropped the connection: the exe never answered the headset at all (found on a real
    laptop). Send both streams to deskvr.log next to the exe instead (kept small)."""
    if sys.stdout is not None and sys.stderr is not None:
        return
    stream = None
    try:
        if os.path.exists(log_path) and os.path.getsize(log_path) > 2_000_000:
            os.replace(log_path, log_path + ".old")
        stream = open(log_path, "a", encoding="utf-8", buffering=1, errors="replace")
    except OSError:
        stream = open(os.devnull, "w", encoding="utf-8")
    if sys.stdout is None:
        sys.stdout = stream
    if sys.stderr is None:
        sys.stderr = stream


def enable_dpi_awareness() -> None:
    """Per-monitor DPI awareness so captures are full resolution on scaled (125%/150%) displays."""
    if sys.platform != "win32":
        return
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)  # PROCESS_PER_MONITOR_DPI_AWARE
    except Exception:
        try:
            ctypes.windll.user32.SetProcessDPIAware()
        except Exception:
            pass


def lan_ip() -> str:
    """This PC's LAN address (no packets are sent)."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


def list_monitors() -> list[dict]:
    """Every Windows display, read fresh each time (displays can be added or removed while running)."""
    import mss
    with mss.mss() as sct:
        mons = [dict(m) for m in sct.monitors[1:]]
    try:
        return displays.match_names(mons, displays.windows_displays())
    except Exception:
        return mons


# PC keyboard shortcuts waiting for the headset (GET /events).
EVENTS = headset.EventBus()

JARVIS_MAX_CHARS = 300


def jarvis_text(raw: str) -> str:
    """A line for the headset's Jarvis: one line, printable, at most JARVIS_MAX_CHARS."""
    printable = "".join(ch if ch.isprintable() else " " for ch in (raw or ""))
    return " ".join(printable.split())[:JARVIS_MAX_CHARS].strip()



class WindowGone(RuntimeError):
    """A shared app window closed or changed size: its H.264 stream ends and the headset reopens it."""


class WindowFrames:
    """Capture adapter for H.264 of one app window: PrintWindow frames as BGRA arrays of a fixed size."""

    name = "PrintWindow"

    def __init__(self, grabber, size: tuple[int, int]):
        self.grabber, self.size = grabber, size

    def grab(self):
        try:
            img = self.grabber.grab()
        except LookupError as e:
            raise WindowGone("window closed") from e
        if img.size != self.size:
            raise WindowGone(f"window resized to {img.size[0]}x{img.size[1]}")
        return np.asarray(img.convert("RGBA"))[:, :, [2, 1, 0, 3]].copy()

    def close(self) -> None:
        pass


class EncoderStalled(RuntimeError):
    """A hardware encoder that takes frames but gives nothing back."""


# Encoders that stalled this run (see EncoderStalled); skipped for new streams until the app restarts.
_STALLED_ENCODERS: set = set()
# A hardware encoder may hold a few frames; this many in a row with no output means it is dead.
STALL_FRAMES = 45
def _keep_awake(on: bool) -> None:
    """While a headset watches a display, keep Windows from sleeping or turning the display off (10 Dec: the
    laptop went into Modern Standby 4 minutes into a session and the streams never recovered). The request
    belongs to the calling thread, and each stream has its own thread, so it ends with that stream."""
    if sys.platform != "win32":
        return
    try:
        ES_CONTINUOUS, ES_SYSTEM_REQUIRED, ES_DISPLAY_REQUIRED = 0x80000000, 0x00000001, 0x00000002
        flags = ES_CONTINUOUS | ((ES_SYSTEM_REQUIRED | ES_DISPLAY_REQUIRED) if on else 0)
        ctypes.windll.kernel32.SetThreadExecutionState(flags)
    except Exception:
        pass

class Stats:
    """Per-stream timings for /stats and the headset's diagnostics panel."""
    lock = threading.Lock()
    streams: dict = {}

    @classmethod
    def update(cls, key: str, **values) -> None:
        with cls.lock:
            cls.streams.setdefault(key, {}).update(values)

    @classmethod
    def remove(cls, key: str) -> None:
        with cls.lock:
            cls.streams.pop(key, None)

    @classmethod
    def snapshot(cls) -> dict:
        with cls.lock:
            return {k: dict(v) for k, v in cls.streams.items()}


# Paths that plain HTTP may serve when TLS is on: none of them carries screen content or secrets.
PLAIN_PATHS = {"/", "/app", "/DeskVR.apk", "/health"}


def _open_encoder(tw: int, th: int, fps: int, kbps):
    """H.264 encoder for a tw x th stream: the first working one not disabled this run. Without a GPU
    encoder, anything above 1440p is sent at 1440p (libx264 can't keep 4K at 30 fps on a laptop CPU)."""
    order = [n for n in video.ENCODER_ORDER if n not in _STALLED_ENCODERS] or ["libx264"]
    enc = video.H264Encoder(tw, th, fps, kbps, order=order)
    if not enc.info.hardware and tw * th > common.SOFTWARE_MAX_SIZE[0] * common.SOFTWARE_MAX_SIZE[1]:
        enc.close()
        tw, th = video.even_size(*common.fit_size(tw, th, *common.SOFTWARE_MAX_SIZE))
        enc = video.H264Encoder(tw, th, fps, kbps, order=["libx264"])
    return enc


class Handler(BaseHTTPRequestHandler):
    cfg: common.Config = common.Config()
    pair: pairing.Pairing | None = None
    # This PC's certificate. None = TLS unavailable (then plain HTTP serves everything, as before).
    identity: tls.Identity | None = None
    # Set by the PC window: asks you to confirm a virtual monitor count requested from the headset.
    # None in console mode, where the request is refused (the driver is never changed unconfirmed).
    count_request = None
    server_version = "DeskVR/1.0"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # quieter logs
        sys.stderr.write("[%s] %s\n" % (self.client_address[0], fmt % args))

    def _deny(self, code: int, msg: str) -> None:
        body = msg.encode()
        self.send_response(code)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):  # noqa: N802
        if not common.is_private_client(self.client_address[0]):
            return self._deny(403, "LAN clients only")
        url = urlparse(self.path)
        q = parse_qs(url.query)
        secure = isinstance(self.connection, ssl.SSLSocket)
        if self.identity is not None and not secure and url.path not in PLAIN_PATHS:
            # Never send screens, tokens or accept pairing over plain HTTP once TLS is available.
            return self._deny(426, "use https (update the DeskVR phone app)")
        if url.path == "/health":
            return self._deny(200, "ok")
        # "Get the phone app" page and the APK: no screen content, LAN only, no token.
        if url.path in ("/", "/app"):
            return self._app_page()
        if url.path == "/DeskVR.apk":
            return self._apk()
        if url.path == "/pair":
            code = (q.get("code") or [None])[0]
            device = (q.get("device") or ["headset"])[0]
            if self.pair is not None and self.pair.try_pair(code, device):
                print(f"Paired with {device} ({self.client_address[0]})")
                return self._json({"token": self.cfg.token, "control_port": self.cfg.control_port})
            return self._deny(403, "wrong or expired pairing code")
        token = (q.get("token") or [self.headers.get("X-DeskVR-Token")])[0]
        if not common.token_ok(self.cfg.token, token):
            return self._deny(401, "bad token")
        if url.path in ("/video", "/stream") and self._unshared_display(q):
            return self._deny(403, "this display is not shared (ticked off in the DeskVR window)")
        if url.path == "/monitors":
            mons = list_monitors()
            data = json.loads(common.monitors_json(mons, self.cfg))
            for entry, m in zip(data["monitors"], mons, strict=True):
                entry["name"] = m.get("name", "")
                entry["virtual"] = bool(m.get("virtual", False))
            # Keep Windows numbering (the index), but leave out displays you chose not to share.
            data["monitors"] = [e for e in data["monitors"] if e["index"] not in self.cfg.disabled_monitors]
            data["display_changes"] = self.cfg.display_changes
            data["virtual_count"] = displays.vdd_status().get("count", 0)
            data["video"] = True
            data["vdd"] = displays.vdd_status()
            # Single app windows (PrintWindow, no driver). MJPEG only for now.
            data["windows_supported"] = capture_windows.windows_supported() and self.cfg.share_windows
            data["windows"] = ([{"id": f"window:{w['hwnd']}", "title": w["title"][:120], "width": w["width"],
                                 "height": w["height"]} for w in capture_windows.list_windows()]
                               if data["windows_supported"] else [])
            return self._json(data)
        if url.path == "/stats":
            return self._json({"streams": Stats.snapshot(), "pc": perf.LOAD.snapshot()})
        if url.path == "/time":
            return self._json({"now_us": video.now_us()})
        if url.path == "/events":
            # Long poll: PC keyboard shortcuts for the headset (works over the USB cable too).
            try:
                after = int((q.get("after") or ["-1"])[0])
            except ValueError:
                after = -1
            seq, events = EVENTS.after(after, timeout=20.0)
            return self._json({"seq": seq, "events": events})
        if url.path == "/jarvis":
            # Jarvis plugin door: another program (your own assistant, a script, a Stream Deck) sends the
            # headset's Jarvis a line, as if typed: GET /jarvis?text=open%20youtube&token=...
            text = jarvis_text((q.get("text") or [""])[0])
            if not text:
                return self._deny(400, "need text")
            return self._json({"queued": True, "seq": EVENTS.post({"command": "jarvis:" + text})})
        if url.path == "/pointer/to":
            # Keyboard-and-mouse mode: you looked at another screen, so the mouse pointer goes there
            # (unless it is already on it) and that display's top window takes the keyboard.
            if not self.cfg.allow_control:
                # Moving this PC's mouse is control of the PC: same opt-in as /control.
                return self._deny(403, "mouse and keyboard control is off on the PC")
            mon = self._monitor(q)
            if mon is None or int(q["monitor"][0]) in self.cfg.disabled_monitors:
                return self._deny(404, "no such display")
            moved = headset.pointer_to_display(mon, cursor.cursor_position(), headset.set_pointer)
            if moved:
                hwnd = capture_windows.top_window_at(*headset.display_center(mon))
                if hwnd:
                    capture_windows.focus(hwnd)
            return self._json({"moved": moved})
        if url.path == "/open":
            # A web page the headset asked for opens in this PC's browser, on that display: the PC does the work.
            mon = self._monitor(q)
            target = headset.safe_web_url((q.get("url") or [""])[0])
            if mon is None or target is None:
                return self._deny(400, "need a display and an http(s) address")
            if int(q["monitor"][0]) in self.cfg.disabled_monitors:
                return self._deny(403, "that display isn't shared with the headset")
            return self._json({"message": headset.open_on_display(target, mon, capture_windows)})
        if url.path == "/launch":
            # "Jarvis, open steam": a program from this PC's Start menu, on that display. Starting programs is
            # control of the PC, so it needs "Allow mouse and keyboard control"; without it the headset opens
            # the website instead.
            if not self.cfg.allow_control:
                return self._deny(403, "mouse and keyboard control is off on the PC")
            mon = self._monitor(q)
            name = (q.get("name") or [""])[0].strip()
            app_id = (q.get("id") or [""])[0]
            if mon is None or not (name or app_id) or len(name) > 80:
                return self._deny(400, "need a display and a program name")
            if int(q["monitor"][0]) in self.cfg.disabled_monitors:
                return self._deny(403, "that display isn't shared with the headset")
            if app_id:
                # An icon pinched in the headset's Home: only an id from this PC's own Start menu starts anything.
                app = pc_os.app_by_id(app_id, headset.start_apps())
                if app is None:
                    return self._deny(404, "that program isn't on this PC any more")
                return self._json(headset.launch_app(app, mon, capture_windows))
            return self._json(headset.launch_on_display(name, mon, capture_windows))
        if url.path in ("/apps", "/apps/icon", "/files", "/files/thumb", "/files/open", "/media", "/media/do"):
            return self._home(url.path, q)
        if url.path == "/display/modes":
            return self._display_modes(q)
        if url.path == "/display/set":
            return self._display_set(q)
        if url.path == "/display/count":
            return self._display_count(q)
        if url.path == "/stream":
            return self._stream(q)
        if url.path == "/video":
            return self._video(q)
        return self._deny(404, "not found")

    # ------------------------------------------------------------ Home in the headset: programs, files, media

    def _home(self, path: str, q):
        # Your programs, your files and your music: the same opt-in as moving this PC's mouse.
        if not self.cfg.allow_control:
            return self._deny(403, "tick \"Allow mouse and keyboard control\" in the DeskVR window on the PC")

        def arg(name):
            return (q.get(name) or [""])[0]
        if path == "/apps":
            return self._json({"apps": pc_os.app_list(headset.start_apps())})
        if path == "/apps/icon":
            app = pc_os.app_by_id(arg("id"), headset.start_apps())
            return self._png(pc_os.app_icon(str(app["AppID"])) if app else None)
        if path == "/media":
            return self._json({"playing": pc_os.now_playing()})
        if path == "/media/do":
            if arg("action") not in pc_os.MEDIA_ACTIONS:
                return self._deny(400, "action must be " + ", ".join(pc_os.MEDIA_ACTIONS))
            return self._json({"done": pc_os.media_action(arg("action"))})
        folders = pc_os.known_folders()
        if path == "/files":
            files = pc_os.list_files(arg("path"), folders)
            return self._deny(404, "no such folder") if files is None else self._json({"files": files})
        if path == "/files/thumb":
            return self._png(pc_os.thumbnail(arg("path"), folders))
        # /files/open: opens in this PC's own program for it, on the display the headset names.
        mon = self._monitor(q)
        full = pc_os.openable(arg("path"), folders)
        if mon is None or full is None:
            return self._deny(404, "no such file, or a kind that doesn't open from the headset")
        if int(q["monitor"][0]) in self.cfg.disabled_monitors:
            return self._deny(403, "that display isn't shared with the headset")
        name = os.path.basename(full)
        print(f"Open file from headset: {name}")
        placed = headset.start_and_place(lambda: os.startfile(full), mon, capture_windows)
        return self._json({"message": f"Opened {name} on the PC" if placed else f"Opened {name} on the PC (it may be on another display)"})

    def _png(self, data: bytes | None) -> None:
        if data is None:
            return self._deny(404, "no picture")
        self.send_response(200)
        self.send_header("Content-Type", "image/png")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    # ------------------------------------------------------------ display management from the headset

    def _unshared_display(self, q) -> bool:
        """True when this stream request would show a display you unticked in the DeskVR window. A request
        without a usable display number is answered with display 1, so that one is checked then."""
        if not self.cfg.disabled_monitors or common.parse_window_source((q.get("source") or [None])[0]) is not None:
            return False
        try:
            index = int((q.get("monitor") or ["1"])[0])
        except ValueError:
            index = 1
        return index in self.cfg.disabled_monitors or (
            1 in self.cfg.disabled_monitors and not 1 <= index <= len(list_monitors()))

    def _monitor(self, q) -> dict | None:
        try:
            idx = int((q.get("monitor") or ["0"])[0])
        except ValueError:
            return None
        mons = list_monitors()
        return mons[idx - 1] if 1 <= idx <= len(mons) else None

    def _display_modes(self, q):
        mon = self._monitor(q)
        if mon is None:
            return self._deny(404, "no such display")
        device = mon.get("device", "")
        cur = modes.current_mode(device) if device else None
        listed = modes.list_modes(device) if device else []
        return self._json({
            "device": device, "virtual": bool(mon.get("virtual")),
            "changeable": modes.can_change(self.cfg.display_changes, bool(mon.get("virtual"))) and bool(device),
            "current": cur[0].as_dict() | {"orientation": cur[1]} if cur else None,
            "resolutions": [{"width": w, "height": h, "hz": modes.best_hz(listed, w, h)} for (w, h) in modes.resolutions(listed)],
        })

    def _display_set(self, q):
        mon = self._monitor(q)
        if mon is None:
            return self._deny(404, "no such display")
        if not modes.can_change(self.cfg.display_changes, bool(mon.get("virtual"))):
            return self._deny(403, "changing this display from the headset is off (display_changes in config.json)")
        device = mon.get("device", "")
        cur = modes.current_mode(device) if device else None
        if cur is None:
            return self._deny(503, "Windows did not report this display's mode")
        listed = modes.list_modes(device)

        def num(name, kind=float):
            v = (q.get(name) or [None])[0]
            try:
                return kind(v) if v is not None else None
            except ValueError:
                return None
        if q.get("next"):
            target = modes.next_mode(listed, cur[0])
        elif num("aspect"):
            target = modes.mode_for_aspect(listed, num("aspect"), cur[0])
        elif num("w", int) and num("h", int):
            w, h = num("w", int), num("h", int)
            land = (w, h) if w >= h else (h, w)
            target = modes.Mode(w, h, num("hz", int) or modes.best_hz(listed, *land) or cur[0].hz)
        else:
            return self._deny(400, "say next=1, aspect=..., or w=..&h=..")
        if target is None:
            return self._deny(404, "no matching mode")
        result = modes.set_mode(device, target)
        print(f"Display {device}: {target.width}x{target.height}@{target.hz} requested from the headset -> {result}")
        if result != "ok":
            return self._deny(409, f"Windows refused {target.width}x{target.height}: {result}")
        return self._json({"ok": True, "mode": target.as_dict()})

    def _display_count(self, q):
        try:
            n = int((q.get("n") or ["0"])[0])
        except ValueError:
            n = 0
        if not 1 <= n <= common.MAX_VIRTUAL_MONITORS:
            return self._deny(400, f"n must be 1..{common.MAX_VIRTUAL_MONITORS}")
        ask = type(self).count_request
        if ask is None:
            return self._deny(409, "open the DeskVR window on the PC to change the number of virtual monitors")
        ask(n)
        return self._json({"pending": True, "count": n,
                           "message": "Confirm on your PC: DeskVR asks first, then Windows asks for permission."})

    def _json(self, obj) -> None:
        body = json.dumps(obj).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _video(self, q):
        """One H.264 stream for one Windows display. Each headset screen opens its own."""
        import mss

        def qi(name):
            v = (q.get(name) or [None])[0]
            try:
                return int(v) if v is not None else None
            except ValueError:
                return None

        w, h, fps = common.clamp_request(self.cfg, qi("w"), qi("h"), qi("fps"))
        kbps = qi("kbps")
        hwnd = common.parse_window_source((q.get("source") or [None])[0])
        if hwnd is not None:
            return self._video_window(hwnd, w, h, fps, kbps)
        index = qi("monitor") or 1
        key = f"{self.client_address[0]}:{self.client_address[1]} monitor {index}"
        try:
            with mss.mss() as sct:
                monitors = sct.monitors
                if index < 1 or index >= len(monitors):
                    index = 1
                mon = monitors[index]
                tw, th = video.even_size(*common.fit_size(mon["width"], mon["height"], w, h))
                try:
                    enc = _open_encoder(tw, th, fps, kbps)
                except Exception as e:
                    return self._deny(503, f"no H.264 encoder: {e}")
                _keep_awake(True)
                try:
                    self._send_video(enc, sct, mon, index, fps, key)
                except EncoderStalled as e:
                    # After the laptop slept (Modern Standby) the Quick Sync session can come back dead: no
                    # error, just no output, so every viewer timed out and retried for ever (10 Dec log: 255
                    # reconnects). Use the next encoder for the rest of this run.
                    _STALLED_ENCODERS.add(enc.info.name)
                    print(f"Video: {e}; {enc.info.name} disabled until DeskVR-PC restarts")
                finally:
                    _keep_awake(False)
                    enc.close()
        except DISCONNECTED:
            print(f"Video viewer {self.client_address[0]} disconnected (display {index})")
        finally:
            Stats.remove(key)

    def _video_window(self, hwnd: int, w: int, h: int, fps: int, kbps: int | None) -> None:
        """H.264 of one shared app window (sharper than MJPEG). Ends when the window closes or resizes."""
        if not self.cfg.share_windows or not capture_windows.windows_supported():
            return self._deny(403, "window sharing is off")
        if not capture_windows.is_shareable(hwnd):
            return self._deny(404, "window closed")
        grabber = capture_windows.WindowGrabber(hwnd)
        try:
            first = grabber.grab()
        except LookupError:
            return self._deny(404, "window closed")
        tw, th = video.even_size(*common.fit_size(first.width, first.height, w, h))
        key = f"{self.client_address[0]}:{self.client_address[1]} window {hwnd}"
        try:
            # Same software-encoder size cap as displays: a maximised window on a 4K monitor is 4K too.
            enc = _open_encoder(tw, th, fps, kbps)
        except Exception as e:
            return self._deny(503, f"no H.264 encoder: {e}")
        mon = {"left": 0, "top": 0, "width": first.width, "height": first.height}
        try:
            self._send_video(enc, None, mon, 0, fps, key, cap=WindowFrames(grabber, first.size),
                             pointer=cursor.PointerOverlay(mon, enabled=False), source=f"window:{hwnd}")
        except WindowGone as e:
            print(f"Video: window {hwnd}: {e}; the headset reopens it")
        except EncoderStalled as e:
            _STALLED_ENCODERS.add(enc.info.name)
            print(f"Video: {e}; {enc.info.name} disabled until DeskVR-PC restarts")
        except DISCONNECTED:
            print(f"Video viewer {self.client_address[0]} disconnected (window {hwnd})")
        finally:
            enc.close()
            Stats.remove(key)

    def _send_video(self, enc, sct, mon, index, fps, key, cap=None, pointer=None, source=None):
        """Sends one display (or, with [cap], one window) as H.264 until the headset goes away.

        The caller frees the encoder."""
        self.send_response(200)
        self.send_header("Content-Type", "application/x-deskvr-video")
        if source:
            # The headset checks this: a PC from before window H.264 would ignore ?source= and send display 1.
            self.send_header("X-DeskVR-Source", source)
        self.send_header("Cache-Control", "no-cache, no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(video.stream_header(enc.width, enc.height))
        print(f"Video: {key.split(' ', 1)[1]} -> {self.client_address[0]} {enc.width}x{enc.height}@{fps} "
              f"with {enc.info.name} ({'hardware' if enc.info.hardware else 'software'})")
        if cap is None:
            cap, why = capture.open_capture(sct, mon, prefer_dxgi=self.cfg.capture != "gdi")
            if why:
                print(f"  display {index}: {why}; using GDI capture")
        frame_time = 1.0 / fps
        if pointer is None:
            pointer = cursor.PointerOverlay(mon, enabled=self.cfg.draw_pointer)
        n, cap_ms, enc_ms, sent, skipped = 0, 0.0, 0.0, 0, 0
        t_report = time.perf_counter()
        last_frame, last_sent, last_captured_us = None, 0.0, 0
        silent = 0
        try:
            while True:
                t0 = time.perf_counter()
                captured_us = video.now_us()  # stamped at capture: the headset measures glass-to-glass from it
                bgra = cap.grab()
                moved = pointer.poll()
                t1 = time.perf_counter()
                if bgra is None and moved and last_frame is not None:
                    # Only the mouse pointer moved (Windows draws it outside the captured image).
                    bgra = last_frame
                elif bgra is None:
                    # DXGI: nothing changed on this display. Send nothing, except a repeat
                    # once a second so the headset knows the link is alive.
                    if last_frame is None or t1 - last_sent < 1.0:
                        skipped += 1
                        bgra = None
                    else:
                        bgra = last_frame
                        captured_us = last_captured_us
                if bgra is not None:
                    last_frame, last_captured_us = bgra, captured_us
                    packets = enc.encode(pointer.apply(bgra))
                    silent = 0 if packets else silent + 1
                    if silent >= STALL_FRAMES and enc.info.name != "libx264":
                        raise EncoderStalled(f"{enc.info.name} returned nothing for {silent} frames")
                    t2 = time.perf_counter()
                    pts = captured_us
                    for flags, data in packets:
                        self.wfile.write(video.frame_bytes(data, flags, pts))
                        sent += len(data) + 16
                    self.wfile.flush()
                    last_sent = t2
                    n += 1
                    cap_ms += (t1 - t0) * 1000
                    enc_ms += (t2 - t1) * 1000
                t2 = time.perf_counter()
                if t2 - t_report >= 2.0:
                    secs = t2 - t_report
                    Stats.update(key, **({"display": index} if index > 0 else {}), encoder=enc.info.name, capture=cap.name,
                                 width=enc.width, height=enc.height, fps=round(n / secs, 1),
                                 unchanged_frames_skipped=skipped,
                                 capture_ms=round(cap_ms / max(n, 1), 1),
                                 encode_ms=round(enc_ms / max(n, 1), 1),
                                 mbit_s=round(sent * 8 / secs / 1e6, 2))
                    n, cap_ms, enc_ms, sent, skipped, t_report = 0, 0.0, 0.0, 0, 0, t2
                dt = time.perf_counter() - t0
                if dt < frame_time:
                    time.sleep(frame_time - dt)
        finally:
            cap.close()

    def _stream(self, q):
        import mss
        from PIL import Image

        def qi(name):
            v = (q.get(name) or [None])[0]
            try:
                return int(v) if v is not None else None
            except ValueError:
                return None

        w, h, fps = common.clamp_request(self.cfg, qi("w"), qi("h"), qi("fps"))
        hwnd = common.parse_window_source((q.get("source") or [None])[0])
        if hwnd is not None:
            return self._stream_window(hwnd, w, h, fps)
        index = qi("monitor") or 1
        self.send_response(200)
        self.send_header("Content-Type", f"multipart/x-mixed-replace; boundary={common.BOUNDARY}")
        self.send_header("Cache-Control", "no-cache, no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        frame_time = 1.0 / fps
        print(f"Streaming monitor {index} to {self.client_address[0]} at up to {w}x{h} @ {fps} fps")
        try:
            with mss.mss() as sct:
                monitors = sct.monitors
                if index < 1 or index >= len(monitors):
                    index = 1
                mon = monitors[index]
                pointer = cursor.PointerOverlay(mon, enabled=self.cfg.draw_pointer)
                while True:
                    t0 = time.perf_counter()
                    shot = sct.grab(mon)
                    pointer.poll()
                    frame = pointer.apply(np.frombuffer(shot.bgra, dtype=np.uint8).reshape(shot.height, shot.width, 4))
                    img = Image.frombytes("RGB", shot.size, frame.tobytes(), "raw", "BGRX")
                    tw, th = common.fit_size(img.width, img.height, w, h)
                    if (tw, th) != img.size:
                        img = img.resize((tw, th), Image.LANCZOS)
                    buf = io.BytesIO()
                    img.save(buf, format="JPEG", quality=self.cfg.jpeg_quality, optimize=False)
                    self.wfile.write(common.multipart_part(buf.getvalue()))
                    self.wfile.flush()
                    dt = time.perf_counter() - t0
                    if dt < frame_time:
                        time.sleep(frame_time - dt)
        except DISCONNECTED:
            print(f"Viewer {self.client_address[0]} disconnected")


    def _stream_window(self, hwnd: int, w: int, h: int, fps: int) -> None:
        """MJPEG of one app window (no virtual display driver needed)."""
        if not self.cfg.share_windows or not capture_windows.windows_supported():
            return self._deny(403, "window sharing is off")
        if not capture_windows.is_shareable(hwnd):
            return self._deny(404, "window closed")  # also: not a window DeskVR offers
        try:
            grabber = capture_windows.WindowGrabber(hwnd)
            grabber.grab()
        except LookupError:
            return self._deny(404, "window closed")
        self.send_response(200)
        self.send_header("Content-Type", f"multipart/x-mixed-replace; boundary={common.BOUNDARY}")
        self.send_header("Cache-Control", "no-cache, no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        frame_time = 1.0 / fps
        try:
            while True:
                t0 = time.perf_counter()
                try:
                    img = grabber.grab()
                except LookupError:
                    break
                tw, th = common.fit_size(img.width, img.height, w, h)
                if (tw, th) != img.size:
                    img = img.resize((tw, th), 1)
                buf = io.BytesIO()
                img.save(buf, format="JPEG", quality=self.cfg.jpeg_quality, optimize=False)
                self.wfile.write(common.multipart_part(buf.getvalue()))
                self.wfile.flush()
                dt = time.perf_counter() - t0
                if dt < frame_time:
                    time.sleep(frame_time - dt)
        except DISCONNECTED:
            pass

    # ------------------------------------------------------------ "Get the phone app" page

    def _apk_path(self) -> str | None:
        base = os.path.dirname(sys.executable) if getattr(sys, "frozen", False) else HERE
        for d in (base, os.path.join(base, "dist"), os.path.dirname(base), os.path.join(os.path.dirname(base), "dist")):
            p = os.path.join(d, "DeskVR.apk")
            if os.path.isfile(p):
                return p
        return None

    def _app_page(self) -> None:
        host = self.headers.get("Host") or f"{lan_ip()}:{self.cfg.port}"
        link = f"http://{host}/DeskVR.apk"
        body = apppage.PAGE.format(link=html.escape(link), qr=apppage.qr_svg(link),
                                   missing="" if self._apk_path() else apppage.MISSING).encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _apk(self) -> None:
        p = self._apk_path()
        if not p:
            return self._deny(404, "DeskVR.apk not found next to DeskVR-PC.exe")
        self.send_response(200)
        self.send_header("Content-Type", "application/vnd.android.package-archive")
        self.send_header("Content-Disposition", 'attachment; filename="DeskVR.apk"')
        self.send_header("Content-Length", str(os.path.getsize(p)))
        self.end_headers()
        with open(p, "rb") as f:
            while chunk := f.read(1 << 16):
                self.wfile.write(chunk)


class DeskVrHTTPServer(ThreadingHTTPServer):
    """HTTP and HTTPS on one port: peeks at the first byte of each connection (0x16 = TLS handshake)."""

    daemon_threads = True
    ssl_context: ssl.SSLContext | None = None
    # On Windows SO_REUSEADDR lets a second program bind a port that is already in use, and then
    # either one may get the headset's connections. Claim the port exclusively there instead.
    allow_reuse_address = os.name != "nt"

    def server_bind(self):
        exclusive_bind(self.socket)
        super().server_bind()

    def handle_error(self, request, client_address):
        # A headset that goes away mid-answer (cable pulled, app closed) is normal: no traceback for it.
        exc = sys.exc_info()[1]
        if isinstance(exc, (ConnectionError, ssl.SSLError, socket.timeout, BrokenPipeError)):
            return
        super().handle_error(request, client_address)

    def finish_request(self, request, client_address):  # runs in the connection's own thread
        conn = request
        if self.ssl_context is not None:
            try:
                request.settimeout(10.0)
                first = request.recv(1, socket.MSG_PEEK)
                if first and first[0] == tls.TLS_HANDSHAKE:
                    conn = self.ssl_context.wrap_socket(request, server_side=True)
                conn.settimeout(None)
            except (OSError, ssl.SSLError) as e:
                if not isinstance(e, (socket.timeout, ConnectionResetError)):
                    print(f"TLS handshake with {client_address[0]} failed: {e}")
                try:
                    conn.close()
                except OSError:
                    pass
                return
        try:
            self.RequestHandlerClass(conn, client_address, self)
        finally:
            if conn is not request:
                try:
                    conn.close()
                except OSError:
                    pass


# ---------------------------------------------------------------- optional control

def run_ws_server(cfg: common.Config, host, ssl_context: ssl.SSLContext | None = None,
                  hand_service: hands.HandService | None = None) -> None:
    """WebSocket server on control_port, always running:
    /hands   hand tracking on this PC (pictures in, hand points out),
    /mirror  the headset's own view, shown in the PC's "What the headset sees" window,
    /control mouse/keyboard from VR, refused unless allow_control is true in config.json."""
    import websockets

    # Made on the first /control connection after "Allow mouse and keyboard control" is ticked, so the
    # tick works straight away (it used to need a restart, and until then every pinch was refused).
    control = {"handler": None}

    async def handler(ws):
        try:
            path = ws.request.path  # websockets >= 13
            addr = ws.remote_address[0]
        except AttributeError:
            path, addr = getattr(ws, "path", ""), ws.remote_address[0]
        url = urlparse(path)
        q = parse_qs(url.query)
        if not common.is_private_client(addr) or not common.token_ok(cfg.token, (q.get("token") or [None])[0]):
            await ws.close(code=4001, reason="unauthorized")
            return
        if url.path == "/hands":
            if hand_service is None:
                await ws.close(code=4004, reason="hand tracking not on this PC")
                return
            print(f"Hand tracking for {addr}: started")
            try:
                await hands.serve_connection(ws, hand_service)
            finally:
                print(f"Hand tracking for {addr}: stopped")
            return
        if url.path == "/mirror":
            print(f"Headset view link from {addr}: open")
            try:
                await mirror.serve_connection(ws)
            except Exception as e:  # link dropped (cable pulled, app closed)
                if "ConnectionClosed" not in type(e).__name__:
                    raise
            finally:
                print(f"Headset view link from {addr}: closed")
            return
        if not cfg.allow_control:
            await ws.close(code=4003, reason="mouse and keyboard control is off on this PC")
            return
        if control["handler"] is None:
            control["handler"] = make_control_handler(cfg)
        await control["handler"](ws, addr)

    async def main():
        try:
            from websockets.asyncio.server import serve
        except ImportError:  # older websockets
            serve = websockets.serve
        hosts = host if isinstance(host, list) else [host]
        # Hand pictures are small (about 15 KB); 1 MB leaves room without letting anyone flood memory.
        async with serve(handler, hosts, cfg.control_port, ssl=ssl_context, max_size=1 << 20):
            await asyncio.Future()

    asyncio.run(main())


def make_control_handler(cfg: common.Config):
    """Mouse/keyboard from VR (only when allow_control is true in config.json)."""
    from pynput.keyboard import Controller as Keyboard, Key
    from pynput.mouse import Button, Controller as Mouse

    mouse, keyboard = Mouse(), Keyboard()
    state = {"monitors": list_monitors(), "at": time.monotonic()}
    keys = {name: getattr(Key, attr) for name, attr in common.KEY_NAMES.items() if hasattr(Key, attr)}
    buttons = {"left": Button.left, "right": Button.right, "middle": Button.middle}
    mods = {"ctrl": Key.ctrl, "alt": Key.alt, "shift": Key.shift, "win": Key.cmd}

    def monitors():
        # Displays can change while running (Virtual Display Driver added/removed); refresh every 3 s.
        if time.monotonic() - state["at"] > 3.0:
            state["monitors"], state["at"] = list_monitors(), time.monotonic()
        return state["monitors"]

    async def handler(ws, addr):
        print(f"Control connected from {addr}")
        held_buttons = set()
        try:
            await serve_messages(ws, held_buttons)
        except Exception as e:  # link dropped mid-message (cable pulled, app closed)
            if "ConnectionClosed" not in type(e).__name__:
                raise
        finally:
            # A link that drops while a pinch is held must not leave the PC's mouse button stuck down.
            for b in list(held_buttons):
                try:
                    mouse.release(b)
                except Exception:
                    pass
            print(f"Control from {addr} ended")

    async def serve_messages(ws, held_buttons):
        async for raw in ws:
            try:
                msg = json.loads(raw)
                t = msg.get("type")
                if t in ("move", "down", "up"):
                    win = msg.get("window")
                    ok = bool(win) and cfg.share_windows and capture_windows.is_shareable(int(win))
                    rect = capture_windows.window_rect(int(win)) if ok else None
                    if win and not rect:
                        # Aimed at a window that is gone or not shared: never click elsewhere, but do
                        # let go of a held button so a drag can't leave it stuck down.
                        if t == "up":
                            b = buttons.get(str(msg.get("button", "left")), Button.left)
                            mouse.release(b)
                            held_buttons.discard(b)
                        continue
                    if rect:  # input for a shared app window: map onto that window, wherever it is now
                        mon = {"left": rect[0], "top": rect[1], "width": rect[2], "height": rect[3]}
                        if t == "down":
                            capture_windows.focus(int(win))
                    else:
                        mons = monitors()
                        idx = int(msg.get("monitor", 1))
                        mon = mons[idx - 1] if 1 <= idx <= len(mons) else mons[0]
                    if "x" in msg and "y" in msg:
                        mouse.position = common.normalized_to_absolute(mon, msg["x"], msg["y"])
                    button = buttons.get(str(msg.get("button", "left")), Button.left)
                    if t in ("down", "up"):
                        # One line per press/release, so a test log proves whether clicks reach Windows.
                        print(f"Mouse {t} {getattr(button, 'name', button)} at {getattr(mouse, 'position', '?')}")
                    if t == "down":
                        mouse.press(button)
                        held_buttons.add(button)
                    elif t == "up":
                        mouse.release(button)
                        held_buttons.discard(button)
                elif t == "focus":
                    # Headset focus moved to this display: bring its top window forward so a keyboard
                    # plugged into the PC (or the headset's) types there.
                    mons = monitors()
                    idx = int(msg.get("monitor", 1))
                    if 1 <= idx <= len(mons):
                        m = mons[idx - 1]
                        cx, cy = common.normalized_to_absolute(m, 0.5, 0.5)
                        hwnd = capture_windows.top_window_at(cx, cy)
                        if hwnd:
                            capture_windows.focus(hwnd)
                elif t == "scroll":
                    dx = max(-20, min(20, int(msg.get("dx", 0))))
                    dy = max(-20, min(20, int(msg.get("dy", 0))))
                    # Scroll what the hand points at (Windows scrolls the window under the pointer). Before,
                    # it scrolled wherever the pointer was last left, often another window or display.
                    if "x" in msg and "y" in msg and not held_buttons and not msg.get("window"):
                        mons = monitors()
                        idx = int(msg.get("monitor", 1))
                        smon = mons[idx - 1] if 1 <= idx <= len(mons) else mons[0]
                        mouse.position = common.normalized_to_absolute(smon, msg["x"], msg["y"])
                    mouse.scroll(dx, dy)
                elif t == "key":
                    name = str(msg.get("key", "")).lower()
                    target = keys.get(name) or (name if len(name) == 1 else None)
                    if target is not None:
                        held = [mods[m] for m in ("ctrl", "alt", "shift", "win") if msg.get(m)]
                        for k in held:
                            keyboard.press(k)
                        try:
                            keyboard.tap(target)
                        finally:
                            for k in reversed(held):
                                keyboard.release(k)
                elif t == "text":
                    keyboard.type(str(msg.get("text", ""))[:500])
            except Exception as e:  # never crash on bad input
                print("control message ignored:", e)

    return handler


def private_ipv4_addresses() -> list[str]:
    """Every private IPv4 address of this PC: Wi-Fi/Ethernet, and the USB-tethering adapter that
    Windows adds when the phone shares its connection over the cable (no adb needed for that)."""
    found: list[str] = []
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = info[4][0]
            if ip not in found and common.is_private_client(ip) and not ip.startswith("127."):
                found.append(ip)
    except OSError:
        pass
    return found


def exclusive_bind(sock: socket.socket) -> None:
    """Windows only: refuse to share the port with another program (see DeskVrHTTPServer)."""
    flag = getattr(socket, "SO_EXCLUSIVEADDRUSE", None)
    if os.name == "nt" and flag is not None:
        try:
            sock.setsockopt(socket.SOL_SOCKET, flag, 1)
        except OSError:
            pass


def port_free(host: str, port: int) -> bool:
    """True if nothing else is listening on host:port (checked with an exclusive bind)."""
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    try:
        # Probe exactly as the real server binds (DeskVrHTTPServer): exclusive on Windows, address reuse
        # elsewhere, so leftover TIME_WAIT connections from the last run don't count as "busy" there.
        if os.name == "nt":
            exclusive_bind(s)
        else:
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind((host, port))
        return True
    except OSError:
        return False
    finally:
        s.close()


def choose_ports(cfg: common.Config, hosts: list[str], free=port_free, tries: int = 10) -> tuple[int, int] | None:
    """The (port, control_port) to use. Keeps the configured pair when it is free on 127.0.0.1 (the USB
    cable) and on every other address; otherwise steps up by 10 (8765/8766, 8775/8776, ...), because
    another program on the PC may already own 8765. The headset learns the port from the QR code and
    the control port from /info, so a moved pair still works after scanning."""
    gap = cfg.control_port - cfg.port
    if gap == 0:
        gap = 1
    for i in range(tries):
        port = cfg.port + 10 * i
        ctl = port + gap
        if 0 < port < 65536 and 0 < ctl < 65536 and all(free(h, port) and free(h, ctl) for h in hosts):
            return port, ctl
    return None


def bind_hosts(cfg: common.Config) -> list[str]:
    """LAN address first (shown to the user), every other private address (USB tethering), then
    127.0.0.1 for the USB cable with adb reverse. Public addresses are never bound."""
    if cfg.bind != "auto":
        return [cfg.bind]
    hosts = [lan_ip()]
    for ip in private_ipv4_addresses():
        if ip not in hosts:
            hosts.append(ip)
    if "127.0.0.1" not in hosts:
        hosts.append("127.0.0.1")
    return hosts


def run_discovery(cfg: common.Config, stop: threading.Event) -> None:
    """Answers the headset's 'Find my PC' broadcast on UDP 47620. Never sends the token."""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind(("0.0.0.0", common.DISCOVERY_PORT))
    except OSError as e:
        print("Find my PC is off (UDP port busy):", e)
        return
    sock.settimeout(1.0)
    name = (socket.gethostname() or "Windows PC")[:40]
    while not stop.is_set():
        try:
            data, addr = sock.recvfrom(256)
        except socket.timeout:
            continue
        except ConnectionResetError:
            # Windows reports "the last answer could not be delivered" (a headset that already closed its
            # socket) here, on the next receive. That used to end Find my PC until DeskVR was restarted.
            continue
        except OSError:
            break
        if not common.is_private_client(addr[0]):
            continue
        if data.strip() == common.DISCOVERY_QUERY:
            open_ = 1 if (Handler.pair is not None and Handler.pair.open) else 0
            try:
                sock.sendto(common.discovery_answer(cfg.port, open_, name), addr)
            except OSError as e:  # that network just went away: keep answering the others
                print("Find my PC: could not answer:", e)


class Services:
    """Everything the companion runs: HTTP servers (Wi-Fi + USB loopback), Find my PC, USB link, control."""

    def __init__(self, cfg: common.Config):
        self.cfg = cfg
        self.hosts = bind_hosts(cfg)
        self.stop_event = threading.Event()
        self.servers: list[ThreadingHTTPServer] = []
        self.usb: usb.UsbLink | None = None
        self.hand_service: hands.HandService | None = None
        self.error: str | None = None
        Handler.cfg = cfg
        Handler.pair = pairing.Pairing()
        identity, why = tls.try_identity(APP_DIR, f"DeskVR {socket.gethostname()}")
        if identity is None:
            # Fall back to a per-user folder (the exe may sit in a read-only place).
            alt = os.path.join(os.environ.get("LOCALAPPDATA") or os.path.expanduser("~"), "DeskVR")
            try:
                os.makedirs(alt, exist_ok=True)
                identity, why = tls.try_identity(alt, f"DeskVR {socket.gethostname()}")
            except OSError as e:
                why = str(e)
        Handler.identity = identity
        self.tls_error = None if identity else why

    @property
    def pair(self) -> pairing.Pairing:
        return Handler.pair  # type: ignore[return-value]

    def new_pairing_code(self) -> str:
        self.pair.reopen()
        return self.pair.code

    def save(self) -> None:
        common.save_config(CONFIG_PATH, self.cfg)

    @property
    def identity(self) -> tls.Identity | None:
        return Handler.identity

    def pairing_uri(self) -> str:
        fp = Handler.identity.fingerprint if Handler.identity else ""
        return common.pairing_uri(self.hosts[0], self.cfg.port, self.pair.code, socket.gethostname(), fp)

    def start(self) -> bool:
        cfg = self.cfg
        ports = choose_ports(cfg, self.hosts)
        if ports is None:
            self.error = (f"Port {cfg.port} (and the next ones DeskVR tries) is busy. Is DeskVR already "
                          "running, or is another program using it?")
            return False
        if ports != (cfg.port, cfg.control_port):
            print(f"Port {cfg.port} or {cfg.control_port} is used by another program on this PC; "
                  f"DeskVR uses {ports[0]} and {ports[1]} instead. Scan the new QR code on the headset.")
            cfg.port, cfg.control_port = ports
            try:
                self.save()
            except OSError:
                pass
        ctx = Handler.identity.server_context() if Handler.identity else None
        # Claim the web port first: if that fails, nothing else (USB link, hand service) is left running.
        for h in self.hosts:
            try:
                srv = DeskVrHTTPServer((h, cfg.port), Handler)
                srv.ssl_context = ctx
                self.servers.append(srv)
            except OSError as e:
                print(f"Could not listen on {h}:{cfg.port}: {e}")
                if h == "127.0.0.1":
                    # Without loopback the USB cable would reach whatever else owns this port.
                    self.error = f"Port {cfg.port} on 127.0.0.1 is busy, so the USB cable can't reach DeskVR."
                    for srv in self.servers:
                        srv.server_close()
                    self.servers = []
                    return False
        if not self.servers:
            self.error = f"Port {cfg.port} is busy. Is DeskVR already running?"
            return False
        # Only the addresses that worked: one that failed would stop hand tracking and mouse control on all of them.
        listening = [srv.server_address[0] for srv in self.servers]
        threading.Thread(target=run_discovery, args=(cfg, self.stop_event), daemon=True).start()
        self.usb = usb.UsbLink([cfg.port, cfg.control_port])
        self.usb.start()
        self.hand_service = hands.HandService(APP_DIR, enabled=cfg.hands_on_pc)
        # Check (and fetch the model) early, so the first headset doesn't wait for it.
        threading.Thread(target=self.hand_service.available, daemon=True).start()
        threading.Thread(target=run_ws_server, args=(cfg, listening, ctx, self.hand_service), daemon=True).start()
        if cfg.headset_shortcuts:
            headset.ShortcutListener(EVENTS).start()
        for srv in self.servers:
            threading.Thread(target=srv.serve_forever, daemon=True).start()
        return True

    def stop(self) -> None:
        self.stop_event.set()
        if self.usb is not None:
            self.usb.running = False
        for srv in self.servers:
            srv.shutdown()
            srv.server_close()


def print_banner(svc: Services) -> None:
    cfg, hosts = svc.cfg, svc.hosts
    try:
        monitors = list_monitors()
    except Exception as e:
        print("Could not read monitors:", e)
        monitors = []
    print("=" * 64)
    print(" DeskVR PC companion  (Windows = computer, headset = screens)")
    print("=" * 64)
    print(" WARNING: this shares your screen with devices that have the token.")
    print("          Use it only on a network you trust. Press Ctrl+C to stop.")
    print(" Note: DRM-protected video (Netflix etc.) often shows black in screen capture.")
    print()
    print(f"  PAIRING CODE:  {svc.pair.code}   (type it in the headset, valid 10 minutes)")
    print()
    print(f"  Wi-Fi:  PC address {hosts[0]}  port {cfg.port}")
    print(f"  Phone app download page:  http://{hosts[0]}:{cfg.port}/")
    print("  USB:    plug the phone in with USB debugging on; choose 'USB cable' in the headset")
    print(f"  Manual token (if you don't use the code): {cfg.token}")
    if svc.identity:
        print(f"  Encrypted (TLS). Security check code: {svc.identity.check_code}  (the headset shows the same)")
    else:
        print(f"  WARNING: encryption unavailable ({svc.tls_error}); everything is sent as plain HTTP.")
    if len(hosts) > 2:
        print(f"  Also listening on {', '.join(hosts[1:-1])} (other network adapters, e.g. USB tethering)")
    print()
    for i, m in enumerate(monitors, start=1):
        tag = "  [virtual]" if m.get("virtual") else ""
        print(f"  Display {i}: {m['width']}x{m['height']} at ({m['left']},{m['top']}) {m.get('name', '')}{tag}")
    vdd = displays.vdd_status()
    if not vdd["installed"]:
        print("  Virtual Display Driver not found: use 'Add virtual monitors' in the DeskVR window.")
    try:
        enc = video.H264Encoder(1280, 720, 30)
        print(f"  H.264 encoder: {enc.info.name} ({'hardware' if enc.info.hardware else 'software'})")
        enc.close()
    except Exception as e:
        print("  H.264 encoder unavailable, headset will use the slower MJPEG mode:", e)
    ctl = "ON" if cfg.allow_control else "OFF (turn on in the DeskVR window or config.json)"
    print(f"  Mouse/keyboard control from VR: {ctl}")
    print("=" * 64)


def main(argv: list[str] | None = None) -> int:
    import argparse
    ap = argparse.ArgumentParser(description="DeskVR PC companion")
    ap.add_argument("--headless", action="store_true", help="console only, no window or tray icon")
    ensure_std_streams()
    args = ap.parse_args(argv)
    enable_dpi_awareness()
    cfg = common.load_config(CONFIG_PATH)
    svc = Services(cfg)
    if not args.headless and os.environ.get("DESKVR_HEADLESS") != "1":
        try:
            import app
        except ImportError as e:
            print("Window unavailable, running in the console:", e)
        else:
            return app.run(svc)
    if not svc.start():
        print(svc.error)
        return 2
    print_banner(svc)
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        print("Stopped.")
    finally:
        svc.stop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
