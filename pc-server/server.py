"""
DeskVR PC companion.

Streams each of your monitors as MJPEG over HTTP to the DeskVR phone app on your LAN.
WARNING: this shares what is on your screen with anyone on your network who has the token.
Only run it on a network you trust, and stop it (Ctrl+C) when you're done.

Endpoints (all need ?token=...):
  GET /monitors   -> JSON list of monitors
  GET /stream?monitor=1&w=1280&h=720&fps=30 -> multipart/x-mixed-replace MJPEG
  GET /health     -> "ok"
Optional mouse/keyboard control (OFF by default) on ws://<ip>:<control_port>/control?token=...
"""
from __future__ import annotations

import asyncio
import ctypes
import io
import json
import os
import socket
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import deskvr_common as common

HERE = os.path.dirname(os.path.abspath(__file__))
CONFIG_PATH = os.path.join(HERE, "config.json")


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
    import mss
    with mss.mss() as sct:
        return [dict(m) for m in sct.monitors[1:]]


class Handler(BaseHTTPRequestHandler):
    cfg: common.Config = common.Config()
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
        token = (q.get("token") or [self.headers.get("X-DeskVR-Token")])[0]
        if not common.token_ok(self.cfg.token, token):
            return self._deny(401, "bad token")
        if url.path == "/health":
            return self._deny(200, "ok")
        if url.path == "/monitors":
            body = common.monitors_json(list_monitors(), self.cfg).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if url.path == "/stream":
            return self._stream(q)
        return self._deny(404, "not found")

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
                while True:
                    t0 = time.perf_counter()
                    shot = sct.grab(mon)
                    img = Image.frombytes("RGB", shot.size, shot.bgra, "raw", "BGRX")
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
        except (ConnectionResetError, BrokenPipeError, ConnectionAbortedError):
            print(f"Viewer {self.client_address[0]} disconnected")


# ---------------------------------------------------------------- optional control

def run_control_server(cfg: common.Config, host: str) -> None:
    """Mouse/keyboard from VR. Only started when allow_control is true in config.json."""
    import websockets
    from pynput.keyboard import Controller as Keyboard, Key
    from pynput.mouse import Button, Controller as Mouse

    mouse, keyboard = Mouse(), Keyboard()
    monitors = list_monitors()
    keys = {
        "enter": Key.enter, "backspace": Key.backspace, "tab": Key.tab, "esc": Key.esc,
        "left": Key.left, "right": Key.right, "up": Key.up, "down": Key.down, "delete": Key.delete,
    }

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
                    idx = int(msg.get("monitor", 1))
                    mon = monitors[idx - 1] if 1 <= idx <= len(monitors) else monitors[0]
                    mouse.position = common.normalized_to_absolute(mon, msg.get("x", 0.5), msg.get("y", 0.5))
                    if t == "down":
                        mouse.press(Button.left)
                    elif t == "up":
                        mouse.release(Button.left)
                elif t == "click":
                    idx = int(msg.get("monitor", 1))
                    mon = monitors[idx - 1] if 1 <= idx <= len(monitors) else monitors[0]
                    mouse.position = common.normalized_to_absolute(mon, msg.get("x", 0.5), msg.get("y", 0.5))
                    mouse.click(Button.right if msg.get("button") == "right" else Button.left)
                elif t == "release":
                    mouse.release(Button.left)
                elif t == "scroll":
                    mouse.scroll(0, int(msg.get("dy", 0)))
                elif t == "key" and msg.get("key") in keys:
                    keyboard.tap(keys[msg["key"]])
                elif t == "text":
                    keyboard.type(str(msg.get("text", ""))[:500])
            except Exception as e:  # never crash on bad input
                print("control message ignored:", e)

    async def main():
        try:
            from websockets.asyncio.server import serve
        except ImportError:  # older websockets
            serve = websockets.serve
        async with serve(handler, host, cfg.control_port):
            await asyncio.Future()

    asyncio.run(main())


def main() -> None:
    enable_dpi_awareness()
    cfg = common.load_config(CONFIG_PATH)
    host = lan_ip() if cfg.bind == "auto" else cfg.bind
    Handler.cfg = cfg
    try:
        monitors = list_monitors()
    except Exception as e:
        print("Could not read monitors:", e)
        monitors = []

    print("=" * 64)
    print(" DeskVR PC companion")
    print("=" * 64)
    print(" WARNING: this shares your screen with devices on your network that know the token.")
    print("          Use it only on a network you trust. Press Ctrl+C to stop.")
    print(" Note: DRM-protected video (Netflix etc.) often shows black in screen capture.")
    print()
    print(f"  Phone settings ->  PC address: {host}")
    print(f"                     Port:       {cfg.port}")
    print(f"                     Token:      {cfg.token}")
    print()
    for i, m in enumerate(monitors, start=1):
        print(f"  Monitor {i}: {m['width']}x{m['height']} at ({m['left']},{m['top']})")
    ctl = "ON" if cfg.allow_control else "OFF (set allow_control to true in config.json)"
    print(f"  Mouse/keyboard control from VR: {ctl}")
    print("=" * 64)

    if cfg.allow_control:
        threading.Thread(target=run_control_server, args=(cfg, host), daemon=True).start()

    server = ThreadingHTTPServer((host, cfg.port), Handler)
    server.daemon_threads = True
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("Stopped.")


if __name__ == "__main__":
    main()
