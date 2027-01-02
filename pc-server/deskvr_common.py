"""Pure helpers for the DeskVR PC companion (no screen capture here, so they are unit-testable)."""
from __future__ import annotations

import hmac
import ipaddress
import json
import os
import secrets
from dataclasses import asdict, dataclass, field

BOUNDARY = "deskvrframe"
# Most virtual monitors DeskVR asks the Virtual Display Driver for (its settings allow 1..8).
MAX_VIRTUAL_MONITORS = 8


@dataclass
class Config:
    port: int = 8765
    control_port: int = 8766
    # Mouse/keyboard control from VR. OFF by default; set to true in config.json to enable.
    allow_control: bool = False
    # "auto" binds to this PC's LAN address only. You can also put an exact IP here.
    bind: str = "auto"
    default_fps: int = 30
    default_width: int = 1280
    default_height: int = 720
    # Largest stream the headset may ask for: 4K. The PC never upscales, so a display only streams at 4K
    # when Windows runs it at 4K, and the headset only asks when that screen fills most of the view.
    max_width: int = 3840
    max_height: int = 2160
    jpeg_quality: int = 75
    # "auto" uses DXGI Desktop Duplication when it works and GDI otherwise; "gdi" forces GDI.
    capture: str = "auto"
    # Single app windows may be shown in VR (PrintWindow, no driver).
    share_windows: bool = True
    # Start DeskVR when you sign in to Windows. OFF by default.
    start_with_windows: bool = False
    # How many virtual monitors "Add virtual monitors" asks the driver for.
    virtual_monitors: int = 3
    # Which displays the headset may change resolution/orientation of: "virtual" (default: only
    # Virtual Display Driver monitors, never your real screen), "all", or "off".
    display_changes: str = "virtual"
    # Draw the Windows mouse pointer into the pictures sent to the headset (capture leaves it out).
    draw_pointer: bool = True
    # Find hands on this PC from the phone's small camera pictures (the phone falls back to its own
    # model when this PC can't). Needs the mediapipe package and the hand model (bundled in the exe).
    hands_on_pc: bool = True
    # Ctrl+Alt+Shift shortcuts on this PC's keyboard that move/resize the screen you look at in the headset.
    headset_shortcuts: bool = True
    # Open the VR view window by itself each time a headset connects. Off by default: the "Show VR view"
    # button opens it (Dylan left the details to us on 17 Dec); it works whenever the headset is connected.
    mirror_auto_open: bool = False
    # Displays (1-based, Windows order) the PC window's "What the phone can show" has unticked.
    disabled_monitors: list[int] = field(default_factory=list)
    token: str = field(default_factory=lambda: secrets.token_urlsafe(9))


# Default stream cap before 4K support (saved into every config.json of that time).
LEGACY_MAX_SIZE = (2560, 1440)
# Software H.264 (libx264) can't encode 4K at 30 fps on a laptop CPU: it is held to this size.
SOFTWARE_MAX_SIZE = (2560, 1440)


def load_config(path: str) -> Config:
    """Loads config.json, creating it (with a fresh random token) if it doesn't exist."""
    if not os.path.exists(path):
        cfg = Config()
        save_config(path, cfg)
        return cfg
    try:
        with open(path, "r", encoding="utf-8-sig") as f:  # -sig: Notepad may add a byte order mark
            raw = json.load(f)
        if not isinstance(raw, dict):
            raise ValueError("not a settings object")
    except ValueError as e:
        # Half-written (power cut) or mistyped by hand: start with fresh settings instead of not starting at
        # all, and keep the old file to look at. The phone has to be paired again.
        print(f"config.json could not be read ({e}); starting with fresh settings, old file kept as config.json.bad")
        os.replace(path, path + ".bad")
        cfg = Config()
        save_config(path, cfg)
        return cfg
    known = {k: v for k, v in raw.items() if k in Config.__dataclass_fields__}
    cfg = Config(**known)
    if (cfg.max_width, cfg.max_height) == LEGACY_MAX_SIZE:
        # Every config.json written before 4K support saved the old 2560x1440 cap; lift it once.
        cfg.max_width, cfg.max_height = Config.max_width, Config.max_height
        save_config(path, cfg)
    if not cfg.token:
        cfg.token = secrets.token_urlsafe(9)
        save_config(path, cfg)
    return cfg


def save_config(path: str, cfg: Config) -> None:
    # Written next to it and swapped in, so a crash or power cut mid-write can't leave half a file.
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(asdict(cfg), f, indent=2)
    os.replace(tmp, path)


def token_ok(expected: str, given: str | None) -> bool:
    """Constant-time token comparison."""
    if not given:
        return False
    return hmac.compare_digest(expected.encode(), given.encode())


def is_private_client(ip: str) -> bool:
    """Only LAN (private / link-local / loopback) clients are allowed."""
    try:
        a = ipaddress.ip_address(ip.split("%")[0])
    except ValueError:
        return False
    if isinstance(a, ipaddress.IPv6Address) and a.ipv4_mapped:
        a = a.ipv4_mapped
    return a.is_private or a.is_link_local or a.is_loopback


def fit_size(src_w: int, src_h: int, max_w: int, max_h: int) -> tuple[int, int]:
    """Largest size with the source aspect ratio that fits in max_w x max_h (never upscales)."""
    if src_w <= 0 or src_h <= 0:
        return (max(1, max_w), max(1, max_h))
    scale = min(max_w / src_w, max_h / src_h, 1.0)
    return (max(2, int(round(src_w * scale))), max(2, int(round(src_h * scale))))


def clamp_request(cfg: Config, w: int | None, h: int | None, fps: int | None) -> tuple[int, int, int]:
    w = cfg.default_width if not w else max(160, min(int(w), cfg.max_width))
    h = cfg.default_height if not h else max(90, min(int(h), cfg.max_height))
    fps = cfg.default_fps if not fps else max(1, min(int(fps), 60))
    return w, h, fps


def normalized_to_absolute(monitor: dict, x: float, y: float) -> tuple[int, int]:
    """Maps 0..1 coordinates on a monitor (mss dict with left/top/width/height) to desktop pixels."""
    x = min(max(float(x), 0.0), 1.0)
    y = min(max(float(y), 0.0), 1.0)
    ax = monitor["left"] + int(round(x * (monitor["width"] - 1)))
    ay = monitor["top"] + int(round(y * (monitor["height"] - 1)))
    return ax, ay


def multipart_part(jpeg: bytes) -> bytes:
    """One part of a multipart/x-mixed-replace MJPEG stream, with Content-Length."""
    header = (
        f"--{BOUNDARY}\r\n"
        f"Content-Type: image/jpeg\r\n"
        f"Content-Length: {len(jpeg)}\r\n\r\n"
    ).encode("ascii")
    return header + jpeg + b"\r\n"


def monitors_json(monitors: list[dict], cfg: Config) -> str:
    """mss monitors[1:] -> JSON for the phone. Index 1 is the first physical monitor (mss numbering)."""
    out = []
    for i, m in enumerate(monitors, start=1):
        out.append({
            "index": i,
            "left": m["left"],
            "top": m["top"],
            "width": m["width"],
            "height": m["height"],
            "primary": m["left"] == 0 and m["top"] == 0,
        })
    return json.dumps({
        "monitors": out,
        "control_enabled": bool(cfg.allow_control),
        "control_port": cfg.control_port,
    })


# ---------------------------------------------------------------- discovery and keys

DISCOVERY_PORT = 47620
DISCOVERY_QUERY = b"DESKVR-FIND 1"


def discovery_answer(http_port: int, pairing_open: int, name: str) -> bytes:
    """Mirrors core/.../net/VideoStream.kt PcDiscovery: 'DESKVR-HERE 1 <port> <0|1> <name>'."""
    clean = "".join(ch for ch in name if ch.isprintable())[:40] or "PC"
    return f"DESKVR-HERE 1 {int(http_port)} {1 if pairing_open else 0} {clean}".encode("utf-8")


# Key names the headset sends -> pynput Key attribute names.
KEY_NAMES = {
    "enter": "enter", "backspace": "backspace", "tab": "tab", "esc": "esc", "escape": "esc",
    "left": "left", "right": "right", "up": "up", "down": "down", "delete": "delete",
    "home": "home", "end": "end", "pageup": "page_up", "pagedown": "page_down", "space": "space",
    "insert": "insert", "capslock": "caps_lock", "printscreen": "print_screen",
    # Media keys (Jarvis: "pause the video", "louder"): Windows sends them to whatever is playing.
    "playpause": "media_play_pause", "volumeup": "media_volume_up", "volumedown": "media_volume_down",
    "volumemute": "media_volume_mute",
    **{f"f{i}": f"f{i}" for i in range(1, 13)},
}


# ---------------------------------------------------------------- QR pairing and window sources (pass 2)

def pairing_uri(host: str, port: int, code: str, name: str = "", fingerprint: str = "") -> str:
    """Text of the pairing QR code: the headset scans it, then calls /pair with the code (never the token).
    [fingerprint] is the SHA-256 of the PC's TLS certificate, which the headset pins."""
    from urllib.parse import quote
    q = f"host={quote(host)}&port={int(port)}&code={quote(code)}"
    if name:
        q += f"&name={quote(name)}"
    if fingerprint:
        q += f"&fp={fingerprint.lower()}"
    return f"deskvr://pair?{q}"


def parse_pairing_uri(uri: str) -> dict:
    """Inverse of pairing_uri (the phone has its own Kotlin copy)."""
    from urllib.parse import parse_qs, urlparse
    u = urlparse(uri)
    if u.scheme != "deskvr" or u.netloc != "pair":
        raise ValueError("not a DeskVR pairing code")
    q = parse_qs(u.query)
    return {"host": q["host"][0], "port": int(q["port"][0]), "code": q["code"][0], "name": (q.get("name") or [""])[0],
            "fp": (q.get("fp") or [""])[0]}


def parse_window_source(text: str | None) -> int | None:
    """'window:1234' -> 1234; anything else -> None (a monitor)."""
    if not text or not text.startswith("window:"):
        return None
    num = text.partition(":")[2]
    return int(num) if num.isdigit() else None
