"""
DeskVR PC companion: streams your monitors and app windows to the DeskVR phone app on your LAN.

WARNING: this shares what is on your screen with any device on your network that has the token.
Only run it on a network you trust.

Endpoints (LAN clients only; all but / and /DeskVR.apk need ?token=...):
  GET /health                     -> "ok"
  GET /info  (alias /monitors)    -> JSON: monitors, windows, codecs, features, version
  GET /stream?source=monitor:1&w=1280&h=720&fps=30   -> MJPEG (multipart/x-mixed-replace)
  GET /h264?source=window:1234&w=1280&h=720&fps=30&kbps=6000 -> framed H.264 (see deskvr_common.H264_MAGIC)
  GET /  and  /DeskVR.apk         -> "Get the phone app" page with a QR code, and the APK itself
Optional mouse/keyboard control (OFF by default): ws://<ip>:<control_port>/control?token=...

Run:  python server.py            (opens the DeskVR window with tray icon)
      python server.py --headless (console only, used by the smoke test)
"""
from __future__ import annotations

import argparse
import asyncio
import ctypes
import html
import io
import json
import os
import socket
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import capture
import deskvr_common as common

HERE = os.path.dirname(os.path.abspath(__file__))


def app_dir() -> str:
    """Folder of DeskVR-PC.exe when frozen, else this source folder. config.json lives here."""
    if getattr(sys, "frozen", False):
        return os.path.dirname(sys.executable)
    return HERE


def config_path() -> str:
    """config.json next to the exe; falls back to %APPDATA%\\DeskVR if that folder is read-only."""
    p = os.path.join(app_dir(), "config.json")
    try:
        with open(p, "a", encoding="utf-8"):
            pass
        return p
    except OSError:
        d = os.path.join(os.environ.get("APPDATA", os.path.expanduser("~")), "DeskVR")
        os.makedirs(d, exist_ok=True)
        return os.path.join(d, "config.json")


def enable_dpi_awareness() -> None:
    """Per-monitor DPI awareness so captures are full resolution on scaled (125%/150%) displays."""
    if sys.platform != "win32":
        return
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)  # PROCESS_PER_MONITOR_DPI_AWARE
    except (AttributeError, OSError):
        try:
            ctypes.windll.user32.SetProcessDPIAware()
        except (AttributeError, OSError):
            print("Could not enable DPI awareness; captures may be scaled.")


def lan_ip() -> str:
    """This PC's LAN address (no packets are sent)."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))
        return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        s.close()


class Status:
    """Live counters the window shows. Thread-safe enough for display purposes."""

    def __init__(self) -> None:
        self.viewers: dict[str, str] = {}
        self.lock = threading.Lock()
        self.encoder: str | None = None

    def add(self, key: str, what: str) -> None:
        with self.lock:
            self.viewers[key] = what

    def remove(self, key: str) -> None:
        with self.lock:
            self.viewers.pop(key, None)

    def snapshot(self) -> list[str]:
        with self.lock:
            return sorted(self.viewers.values())


STATUS = Status()


def _codecs(cfg: common.Config) -> list[str]:
    if cfg.codec == "mjpeg":
        return ["mjpeg"]
    import h264
    try:
        name = h264.probe()
    except ImportError:
        name = None
    STATUS.encoder = name
    return common.offered_codecs(cfg, name is not None)


class Handler(BaseHTTPRequestHandler):
    cfg: common.Config = common.Config()
    server_version = "DeskVR/" + common.VERSION
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # quieter logs
        sys.stderr.write(f"[{self.client_address[0]}] {fmt % args}\n")

    def _send(self, code: int, body: bytes, ctype: str = "text/plain; charset=utf-8") -> None:
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _deny(self, code: int, msg: str) -> None:
        self._send(code, msg.encode())

    def do_GET(self):
        if not common.is_private_client(self.client_address[0]):
            return self._deny(403, "LAN clients only")
        url = urlparse(self.path)
        q = parse_qs(url.query)
        # Public on the LAN: the app download page and the APK (no screen content, no token).
        if url.path in ("/", "/app"):
            return self._app_page()
        if url.path == "/DeskVR.apk":
            return self._apk()
        token = (q.get("token") or [self.headers.get("X-DeskVR-Token")])[0]
        if not common.token_ok(self.cfg.token, token):
            return self._deny(401, "bad token")
        if url.path == "/health":
            return self._deny(200, "ok")
        if url.path in ("/info", "/monitors"):
            try:
                mons = capture.list_monitors()
            except Exception as e:  # noqa: BLE001 - report instead of dropping the connection
                return self._deny(500, f"could not read monitors: {e}")
            wins = capture.list_windows() if capture.windows_supported() else []
            body = common.sources_json(mons, wins, self.cfg, _codecs(self.cfg), capture.windows_supported())
            return self._send(200, body.encode(), "application/json")
        if url.path == "/windows":
            return self._send(200, json.dumps(capture.list_windows()).encode(), "application/json")
        if url.path in ("/stream", "/h264"):
            return self._stream(q, h264_mode=url.path == "/h264")
        return self._deny(404, "not found")

    # ------------------------------------------------------------------ app download page

    def _apk_path(self) -> str | None:
        for d in (app_dir(), os.path.join(app_dir(), "dist"), os.path.dirname(app_dir())):
            p = os.path.join(d, "DeskVR.apk")
            if os.path.isfile(p):
                return p
        return None

    def _app_page(self) -> None:
        host = self.headers.get("Host") or f"{lan_ip()}:{self.cfg.port}"
        link = f"http://{host}/DeskVR.apk"
        has = self._apk_path() is not None
        body = APP_PAGE.format(
            link=html.escape(link), qr=qr_svg(link),
            missing="" if has else "<p class=warn>DeskVR.apk is not next to DeskVR-PC.exe yet.</p>",
        )
        self._send(200, body.encode(), "text/html; charset=utf-8")

    def _apk(self) -> None:
        p = self._apk_path()
        if not p:
            return self._deny(404, "DeskVR.apk not found next to DeskVR-PC.exe")
        size = os.path.getsize(p)
        self.send_response(200)
        self.send_header("Content-Type", "application/vnd.android.package-archive")
        self.send_header("Content-Disposition", 'attachment; filename="DeskVR.apk"')
        self.send_header("Content-Length", str(size))
        self.end_headers()
        with open(p, "rb") as f:
            while chunk := f.read(1 << 16):
                self.wfile.write(chunk)

    # ------------------------------------------------------------------ streaming

    def _stream(self, q, h264_mode: bool) -> None:
        def qi(name):
            v = (q.get(name) or [None])[0]
            try:
                return int(v) if v is not None else None
            except ValueError:
                return None

        try:
            src = (q.get("source") or [None])[0] or (q.get("monitor") or ["1"])[0]
            kind, value = common.parse_source(src)
        except ValueError as e:
            return self._deny(400, str(e))
        if kind == "monitor" and value in (self.cfg.disabled_monitors or []):
            return self._deny(403, "monitor not shared")
        if kind == "window" and not self.cfg.share_windows:
            return self._deny(403, "window sharing is off")
        w, h, fps = common.clamp_request(self.cfg, qi("w"), qi("h"), qi("fps"))
        try:
            grabber = capture.grabber_for(kind, value)
        except LookupError as e:
            return self._deny(404, str(e))
        encoder = None
        if h264_mode:
            import h264
            name = h264.probe()
            if not name or self.cfg.codec == "mjpeg":
                return self._deny(415, "h264 not available; use /stream")
            # Size is fixed per connection: the phone reconnects to change it.
            first = grabber.grab()
            tw, th = common.fit_size(first.width, first.height, w, h)
            kbps = max(500, min(qi("kbps") or self.cfg.h264_bitrate_kbps, 40000))
            try:
                encoder = h264.H264Encoder(name, common.even(tw), common.even(th), fps, kbps)
            except Exception as e:  # noqa: BLE001
                return self._deny(500, f"encoder failed: {e}")
        self.send_response(200)
        if h264_mode:
            self.send_header("Content-Type", "application/x-deskvr-h264")
        else:
            self.send_header("Content-Type", f"multipart/x-mixed-replace; boundary={common.BOUNDARY}")
        self.send_header("Cache-Control", "no-cache, no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        key = f"{self.client_address[0]}:{self.client_address[1]}"
        STATUS.add(key, f"{self.client_address[0]} <- {kind} {value if kind == 'monitor' else ''} "
                        f"{'H.264' if h264_mode else 'MJPEG'} {w}x{h}@{fps}".replace("  ", " "))
        frame_time = 1.0 / fps
        t_start = time.perf_counter()
        try:
            while True:
                t0 = time.perf_counter()
                try:
                    img = grabber.grab()
                except LookupError:
                    break  # window closed
                if encoder is not None:
                    pts = int((t0 - t_start) * 1_000_000)
                    for au in encoder.encode(img):
                        self.wfile.write(common.h264_record(au, pts))
                else:
                    tw, th = common.fit_size(img.width, img.height, w, h)
                    if (tw, th) != img.size:
                        img = img.resize((tw, th), 1)  # 1 = LANCZOS / ANTIALIAS
                    buf = io.BytesIO()
                    img.save(buf, format="JPEG", quality=self.cfg.jpeg_quality, optimize=False)
                    self.wfile.write(common.multipart_part(buf.getvalue()))
                self.wfile.flush()
                dt = time.perf_counter() - t0
                if dt < frame_time:
                    time.sleep(frame_time - dt)
        except (ConnectionResetError, BrokenPipeError, ConnectionAbortedError, OSError):
            pass
        finally:
            STATUS.remove(key)
            if encoder is not None:
                encoder.close()
            if hasattr(grabber, "close"):
                grabber.close()


def qr_svg(text: str, scale: int = 6) -> str:
    """QR code as inline SVG (qrcode package), or a plain link if it is missing."""
    try:
        import qrcode
        q = qrcode.QRCode(border=2, error_correction=qrcode.constants.ERROR_CORRECT_M)
        q.add_data(text)
        q.make(fit=True)
        m = q.get_matrix()
    except ImportError:
        return ""
    n = len(m)
    rects = "".join(f'<rect x="{x}" y="{y}" width="1" height="1"/>'
                    for y, row in enumerate(m) for x, v in enumerate(row) if v)
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {n} {n}" width="{n * scale}" '
            f'height="{n * scale}" shape-rendering="crispEdges"><rect width="{n}" height="{n}" fill="#fff"/>'
            f'<g fill="#000">{rects}</g></svg>')


APP_PAGE = """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width">
<title>Get the DeskVR phone app</title><style>
body{{font-family:system-ui,sans-serif;background:#0d0f14;color:#e9edf5;max-width:640px;margin:auto;padding:24px}}
a.btn{{display:inline-block;background:#4f8cff;color:#fff;padding:14px 22px;border-radius:14px;text-decoration:none;
font-size:18px}} .qr{{background:#fff;display:inline-block;padding:10px;border-radius:12px}}
.warn{{color:#ffb454}} li{{margin:6px 0}} small{{color:#9aa3b2}}</style></head><body>
<h1>Get the DeskVR phone app</h1>
<p>On your Galaxy phone, open the Camera and point it at this code, or tap the button on the phone.</p>
<div class=qr>{qr}</div>
<p><a class=btn href="{link}">Download DeskVR.apk</a></p>{missing}
<h2>If Android blocks it</h2><ul>
<li><b>"Install unknown apps"</b>: tap Settings in the message, turn on <i>Allow from this source</i>, go back.</li>
<li><b>Auto Blocker</b> (Samsung): Settings &gt; Security and privacy &gt; Auto Blocker &gt; turn it off while
you install, then turn it back on.</li>
<li><b>Play Protect</b> says "unsafe app": tap <i>More details</i> &gt; <i>Install anyway</i>. DeskVR is not on the
Play Store, so Google has not scanned it.</li>
<li><b>"App not installed"</b> or "conflicts with an existing package": uninstall the old DeskVR first
(only needed once if an old copy was signed with a different key), then install again.</li>
</ul><small>This page is only reachable on your home network, from this PC.</small></body></html>"""


# ---------------------------------------------------------------- optional control

def run_control_server(cfg: common.Config, host: str, stop: threading.Event) -> None:
    """Mouse/keyboard from VR. Only started when allow_control is true (OFF by default)."""
    import websockets
    from pynput.keyboard import Controller as Keyboard
    from pynput.keyboard import Key
    from pynput.mouse import Button
    from pynput.mouse import Controller as Mouse

    mouse, keyboard = Mouse(), Keyboard()
    keys = {
        "enter": Key.enter, "backspace": Key.backspace, "tab": Key.tab, "esc": Key.esc,
        "left": Key.left, "right": Key.right, "up": Key.up, "down": Key.down, "delete": Key.delete,
    }

    def target_point(msg: dict) -> tuple[int, int]:
        """Normalized x/y on the touched source (monitor or window) -> desktop pixels."""
        src = msg.get("source") or f"monitor:{int(msg.get('monitor', 1))}"
        kind, value = common.parse_source(str(src))
        if kind == "window":
            rect = capture.window_rect(value)
            if rect is not None:
                capture_focus(value)
                return common.normalized_to_absolute(
                    {"left": rect[0], "top": rect[1], "width": rect[2], "height": rect[3]},
                    msg.get("x", 0.5), msg.get("y", 0.5))
        mons = capture.list_monitors()
        mon = mons[value - 1] if 1 <= value <= len(mons) else mons[0]
        return common.normalized_to_absolute(mon, msg.get("x", 0.5), msg.get("y", 0.5))

    async def handler(ws):
        try:
            path = ws.request.path  # websockets >= 13
            addr = ws.remote_address[0]
        except AttributeError:
            path, addr = getattr(ws, "path", ""), ws.remote_address[0]
        q = parse_qs(urlparse(path).query)
        if not common.is_private_client(addr) or not common.token_ok(cfg.token, (q.get("token") or [None])[0]):
            await ws.close(code=4001, reason="unauthorized")
            return
        print(f"Control connected from {addr}")
        async for raw in ws:
            try:
                msg = json.loads(raw)
                t = msg.get("type")
                if t in ("move", "down", "up"):
                    mouse.position = target_point(msg)
                    if t == "down":
                        mouse.press(Button.left)
                    elif t == "up":
                        mouse.release(Button.left)
                elif t == "click":
                    mouse.position = target_point(msg)
                    mouse.click(Button.right if msg.get("button") == "right" else Button.left)
                elif t == "release":
                    mouse.release(Button.left)
                elif t == "scroll":
                    if "x" in msg:
                        mouse.position = target_point(msg)
                    mouse.scroll(0, int(msg.get("dy", 0)))
                elif t == "key" and msg.get("key") in keys:
                    keyboard.tap(keys[msg["key"]])
                elif t == "text":
                    keyboard.type(str(msg.get("text", ""))[:500])
            except Exception as e:  # noqa: BLE001 - never crash on bad input
                print("control message ignored:", e)

    async def main():
        try:
            from websockets.asyncio.server import serve
        except ImportError:  # older websockets
            serve = websockets.serve
        async with serve(handler, host, cfg.control_port):
            while not stop.is_set():
                await asyncio.sleep(0.5)

    asyncio.run(main())


def capture_focus(hwnd: int) -> None:
    """Brings the touched window to the front so typing goes to it."""
    if sys.platform == "win32":
        try:
            ctypes.windll.user32.SetForegroundWindow(hwnd)
        except OSError:
            pass


# ---------------------------------------------------------------- server object (GUI + headless)

class DeskVrServer:
    """Starts/stops the HTTP server, the optional control server and mDNS advertising."""

    def __init__(self, cfg: common.Config, cfg_path: str):
        self.cfg, self.cfg_path = cfg, cfg_path
        self.host = lan_ip() if cfg.bind == "auto" else cfg.bind
        self.httpd: ThreadingHTTPServer | None = None
        self._stop = threading.Event()
        self._mdns = None
        self.error: str | None = None

    @property
    def pairing_uri(self) -> str:
        return common.pairing_uri(self.host, self.cfg.port, self.cfg.token, socket.gethostname())

    def start(self) -> None:
        Handler.cfg = self.cfg
        try:
            self.httpd = ThreadingHTTPServer((self.host, self.cfg.port), Handler)
        except OSError as e:
            self.error = f"Port {self.cfg.port} is busy or blocked ({e}). Is DeskVR already running?"
            raise
        self.httpd.daemon_threads = True
        threading.Thread(target=self.httpd.serve_forever, name="http", daemon=True).start()
        if self.cfg.allow_control:
            threading.Thread(target=run_control_server, args=(self.cfg, self.host, self._stop),
                             name="control", daemon=True).start()
        if self.cfg.mdns and self.host not in ("127.0.0.1", "localhost"):
            try:
                import discovery
                self._mdns = discovery.Advertiser(self.host, self.cfg.port)
                self._mdns.start()
            except Exception as e:  # noqa: BLE001 - discovery is a convenience; QR/typing still works
                print("mDNS advertising unavailable:", e)
        threading.Thread(target=_codecs, args=(self.cfg,), name="probe", daemon=True).start()

    def stop(self) -> None:
        self._stop.set()
        if self._mdns is not None:
            self._mdns.stop()
        if self.httpd is not None:
            self.httpd.shutdown()
            self.httpd.server_close()

    def save(self) -> None:
        common.save_config(self.cfg_path, self.cfg)


def print_banner(srv: DeskVrServer) -> None:
    cfg = srv.cfg
    try:
        monitors = capture.list_monitors()
    except Exception as e:  # noqa: BLE001
        print("Could not read monitors:", e)
        monitors = []
    print("=" * 64)
    print(" DeskVR PC companion", common.VERSION)
    print("=" * 64)
    print(" WARNING: this shares your screen with devices on your network that know the token.")
    print("          Use it only on a network you trust. Press Ctrl+C to stop.")
    print()
    print(f"  PC address: {srv.host}   Port: {cfg.port}   Token: {cfg.token}")
    print(f"  Phone app download page: http://{srv.host}:{cfg.port}/")
    for i, m in enumerate(monitors, start=1):
        print(f"  Monitor {i}: {m['width']}x{m['height']} at ({m['left']},{m['top']})")
    ctl = "ON" if cfg.allow_control else "OFF (turn on in the DeskVR window or config.json)"
    print(f"  Mouse/keyboard control from VR: {ctl}")
    print("=" * 64)


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="DeskVR PC companion")
    ap.add_argument("--headless", action="store_true", help="console only, no window or tray icon")
    args = ap.parse_args(argv)
    enable_dpi_awareness()
    path = config_path()
    cfg = common.load_config(path)
    srv = DeskVrServer(cfg, path)
    if not args.headless and os.environ.get("DESKVR_HEADLESS") != "1":
        try:
            import app
        except ImportError as e:
            print("Window unavailable, running in the console:", e)
        else:
            return app.run(srv)
    try:
        srv.start()
    except OSError:
        print(srv.error)
        return 2
    print_banner(srv)
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        print("Stopped.")
    finally:
        srv.stop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
