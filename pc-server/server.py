"""
DeskVR PC companion.

Your Windows PC is the computer; the phone in the headset is the screen. The companion streams
each Windows display (real monitors and Virtual Display Driver monitors) to the headset as its own
H.264 video, so every floating screen in VR is an independent Windows desktop.

WARNING: this shares what is on your screen with devices that have the token.
Only run it on a network you trust, and stop it (Ctrl+C) when you're done.

Endpoints (all need ?token=... except /pair and /health):
  GET /pair?code=123456&device=S23 -> {"token": ...} once, with the 6-digit code shown on the PC
  GET /monitors   -> JSON list of displays (name, virtual, size)
  GET /video?monitor=1&w=1920&h=1080&fps=30&kbps=8000 -> DeskVR video stream v1 (H.264)
  GET /stream?monitor=1&w=1280&h=720&fps=30 -> multipart/x-mixed-replace MJPEG (fallback)
  GET /stats      -> JSON encoder/capture timings per open stream
  GET /health     -> "ok"
UDP 47620: answers "DESKVR-FIND 1" so the headset can find this PC on Wi-Fi.
USB: run with adb installed and the phone plugged in; ports are forwarded with adb reverse.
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

import deskvr_capture as capture
import deskvr_common as common
import deskvr_displays as displays
import deskvr_pairing as pairing
import deskvr_usb as usb
import deskvr_video as video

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
    """Every Windows display, read fresh each time (displays can be added or removed while running)."""
    import mss
    with mss.mss() as sct:
        mons = [dict(m) for m in sct.monitors[1:]]
    try:
        return displays.match_names(mons, displays.windows_displays())
    except Exception:
        return mons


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


class Handler(BaseHTTPRequestHandler):
    cfg: common.Config = common.Config()
    pair: pairing.Pairing | None = None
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
        if url.path == "/health":
            return self._deny(200, "ok")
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
        if url.path == "/monitors":
            mons = list_monitors()
            data = json.loads(common.monitors_json(mons, self.cfg))
            for entry, m in zip(data["monitors"], mons):
                entry["name"] = m.get("name", "")
                entry["virtual"] = bool(m.get("virtual", False))
            data["video"] = True
            data["vdd"] = displays.vdd_status()
            return self._json(data)
        if url.path == "/stats":
            return self._json({"streams": Stats.snapshot()})
        if url.path == "/stream":
            return self._stream(q)
        if url.path == "/video":
            return self._video(q)
        return self._deny(404, "not found")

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
        index = qi("monitor") or 1
        kbps = qi("kbps")
        key = f"{self.client_address[0]}:{self.client_address[1]} monitor {index}"
        try:
            with mss.mss() as sct:
                monitors = sct.monitors
                if index < 1 or index >= len(monitors):
                    index = 1
                mon = monitors[index]
                tw, th = video.even_size(*common.fit_size(mon["width"], mon["height"], w, h))
                try:
                    enc = video.H264Encoder(tw, th, fps, kbps)
                except Exception as e:
                    return self._deny(503, f"no H.264 encoder: {e}")
                self.send_response(200)
                self.send_header("Content-Type", "application/x-deskvr-video")
                self.send_header("Cache-Control", "no-cache, no-store")
                self.send_header("Connection", "close")
                self.end_headers()
                self.wfile.write(video.stream_header(enc.width, enc.height))
                print(f"Video: display {index} -> {self.client_address[0]} {enc.width}x{enc.height}@{fps} "
                      f"with {enc.info.name} ({'hardware' if enc.info.hardware else 'software'})")
                cap, why = capture.open_capture(sct, mon, prefer_dxgi=self.cfg.capture != "gdi")
                if why:
                    print(f"  display {index}: {why}; using GDI capture")
                frame_time = 1.0 / fps
                n, cap_ms, enc_ms, sent, skipped = 0, 0.0, 0.0, 0, 0
                t_report = time.perf_counter()
                last_frame, last_sent = None, 0.0
                try:
                    while True:
                        t0 = time.perf_counter()
                        bgra = cap.grab()
                        t1 = time.perf_counter()
                        if bgra is None:
                            # DXGI: nothing changed on this display. Send nothing, except a repeat
                            # once a second so the headset knows the link is alive.
                            if last_frame is None or t1 - last_sent < 1.0:
                                skipped += 1
                                bgra = None
                            else:
                                bgra = last_frame
                        if bgra is not None:
                            last_frame = bgra
                            packets = enc.encode(bgra)
                            t2 = time.perf_counter()
                            pts = video.now_us()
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
                            Stats.update(key, display=index, encoder=enc.info.name, capture=cap.name,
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
                    enc.close()
        except (ConnectionResetError, BrokenPipeError, ConnectionAbortedError):
            print(f"Video viewer {self.client_address[0]} disconnected (display {index})")
        finally:
            Stats.remove(key)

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
    state = {"monitors": list_monitors(), "at": time.monotonic()}
    keys = {name: getattr(Key, attr) for name, attr in common.KEY_NAMES.items() if hasattr(Key, attr)}
    buttons = {"left": Button.left, "right": Button.right, "middle": Button.middle}
    mods = {"ctrl": Key.ctrl, "alt": Key.alt, "shift": Key.shift, "win": Key.cmd}

    def monitors():
        # Displays can change while running (Virtual Display Driver added/removed); refresh every 3 s.
        if time.monotonic() - state["at"] > 3.0:
            state["monitors"], state["at"] = list_monitors(), time.monotonic()
        return state["monitors"]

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
                    mons = monitors()
                    idx = int(msg.get("monitor", 1))
                    mon = mons[idx - 1] if 1 <= idx <= len(mons) else mons[0]
                    if "x" in msg and "y" in msg:
                        mouse.position = common.normalized_to_absolute(mon, msg["x"], msg["y"])
                    button = buttons.get(str(msg.get("button", "left")), Button.left)
                    if t == "down":
                        mouse.press(button)
                    elif t == "up":
                        mouse.release(button)
                elif t == "scroll":
                    dx = max(-20, min(20, int(msg.get("dx", 0))))
                    dy = max(-20, min(20, int(msg.get("dy", 0))))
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

    async def main():
        try:
            from websockets.asyncio.server import serve
        except ImportError:  # older websockets
            serve = websockets.serve
        hosts = host if isinstance(host, list) else [host]
        async with serve(handler, hosts, cfg.control_port):
            await asyncio.Future()

    asyncio.run(main())


def bind_hosts(cfg: common.Config) -> list[str]:
    """LAN address for Wi-Fi plus 127.0.0.1 for the USB cable (adb reverse arrives on loopback)."""
    if cfg.bind != "auto":
        return [cfg.bind]
    hosts = [lan_ip()]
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
        except OSError:
            break
        if not common.is_private_client(addr[0]):
            continue
        if data.strip() == common.DISCOVERY_QUERY:
            open_ = 1 if (Handler.pair is not None and Handler.pair.open) else 0
            sock.sendto(common.discovery_answer(cfg.port, open_, name), addr)


def main() -> None:
    enable_dpi_awareness()
    cfg = common.load_config(CONFIG_PATH)
    hosts = bind_hosts(cfg)
    Handler.cfg = cfg
    Handler.pair = pairing.Pairing()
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
    print(f"  PAIRING CODE:  {Handler.pair.code}   (type it in the headset, valid 10 minutes)")
    print()
    print(f"  Wi-Fi:  PC address {hosts[0]}  port {cfg.port}")
    print(f"  USB:    plug the phone in with USB debugging on; choose 'USB cable' in the headset")
    print(f"  Manual token (if you don't use the code): {cfg.token}")
    print()
    for i, m in enumerate(monitors, start=1):
        tag = "  [virtual]" if m.get("virtual") else ""
        print(f"  Display {i}: {m['width']}x{m['height']} at ({m['left']},{m['top']}) {m.get('name', '')}{tag}")
    vdd = displays.vdd_status()
    if not vdd["installed"]:
        print("  Virtual Display Driver not found: run setup_virtual_displays.ps1 to add 3 extra screens.")
    try:
        enc = video.H264Encoder(1280, 720, 30)
        print(f"  H.264 encoder: {enc.info.name} ({'hardware' if enc.info.hardware else 'software'})")
        enc.close()
    except Exception as e:
        print("  H.264 encoder unavailable, headset will use the slower MJPEG mode:", e)
    print(f"  Mouse/keyboard control from VR: {'ON' if cfg.allow_control else 'OFF (set allow_control to true in config.json)'}")
    print("=" * 64)

    stop = threading.Event()
    threading.Thread(target=run_discovery, args=(cfg, stop), daemon=True).start()
    usb.UsbLink([cfg.port, cfg.control_port]).start()
    if cfg.allow_control:
        threading.Thread(target=run_control_server, args=(cfg, hosts), daemon=True).start()

    servers = []
    for h in hosts:
        try:
            srv = ThreadingHTTPServer((h, cfg.port), Handler)
            srv.daemon_threads = True
            servers.append(srv)
        except OSError as e:
            print(f"Could not listen on {h}:{cfg.port}: {e}")
    if not servers:
        print("Nothing to listen on; is another copy already running?")
        return
    for srv in servers[1:]:
        threading.Thread(target=srv.serve_forever, daemon=True).start()
    try:
        servers[0].serve_forever()
    except KeyboardInterrupt:
        stop.set()
        print("Stopped.")


if __name__ == "__main__":
    main()
