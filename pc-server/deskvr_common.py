"""Pure helpers for the DeskVR PC companion (no screen capture here, so they are unit-testable)."""
from __future__ import annotations

import hmac
import ipaddress
import json
import os
import secrets
from dataclasses import asdict, dataclass, field

BOUNDARY = "deskvrframe"
VERSION = "0.2.0"
MAX_VIRTUAL_MONITORS = 8
MDNS_TYPE = "_deskvr._tcp.local."
# H.264 stream framing (one access unit per record): magic(4) len(4, big endian) pts_us(8) annexb[len]
H264_MAGIC = b"DVR1"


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
    max_width: int = 2560
    max_height: int = 1440
    jpeg_quality: int = 75
    token: str = field(default_factory=lambda: secrets.token_urlsafe(9))
    # Codec the PC offers: "auto" offers H.264 when an encoder works, plus MJPEG; "mjpeg" offers MJPEG only.
    codec: str = "auto"
    h264_bitrate_kbps: int = 8000
    # Advertise on the LAN with mDNS so the phone can find this PC without typing an address.
    mdns: bool = True
    # Which sources the phone may see. Empty list = all monitors; windows only when share_windows is true.
    disabled_monitors: list = field(default_factory=list)
    share_windows: bool = True
    # Start DeskVR when you sign in to Windows. OFF by default.
    start_with_windows: bool = False
    # Number of virtual monitors to ask the virtual display driver for (only if you installed it).
    virtual_monitors: int = 4


def load_config(path: str) -> Config:
    """Loads config.json, creating it (with a fresh random token) if it doesn't exist."""
    if not os.path.exists(path):
        cfg = Config()
        save_config(path, cfg)
        return cfg
    with open(path, "r", encoding="utf-8") as f:
        raw = json.load(f)
    known = {k: v for k, v in raw.items() if k in Config.__dataclass_fields__}
    try:
        cfg = Config(**known)
    except TypeError:
        cfg = Config()
    cfg.virtual_monitors = max(1, min(int(cfg.virtual_monitors or 4), MAX_VIRTUAL_MONITORS))
    if cfg.codec not in ("auto", "mjpeg", "h264"):
        cfg.codec = "auto"
    if not cfg.token:
        cfg.token = secrets.token_urlsafe(9)
        save_config(path, cfg)
    return cfg


def save_config(path: str, cfg: Config) -> None:
    with open(path, "w", encoding="utf-8") as f:
        json.dump(asdict(cfg), f, indent=2)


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


# ---------------------------------------------------------------- sources (monitors and windows)

def parse_source(text: str | None) -> tuple[str, int]:
    """'monitor:2' -> ('monitor', 2); 'window:1234' -> ('window', 1234). A bare number means a monitor."""
    if not text:
        return ("monitor", 1)
    text = text.strip()
    if text.isdigit():
        return ("monitor", max(1, int(text)))
    kind, _, num = text.partition(":")
    if kind not in ("monitor", "window") or not num.lstrip("-").isdigit():
        raise ValueError(f"bad source {text!r}")
    value = int(num)
    if kind == "monitor":
        value = max(1, value)
    return (kind, value)


def sources_json(monitors: list[dict], windows: list[dict], cfg: Config, codecs: list[str],
                 windows_supported: bool) -> str:
    """Everything the phone needs in one call: monitors, shareable windows, codecs and features."""
    mons = []
    for i, m in enumerate(monitors, start=1):
        if i in (cfg.disabled_monitors or []):
            continue
        mons.append({
            "index": i, "id": f"monitor:{i}", "left": m["left"], "top": m["top"],
            "width": m["width"], "height": m["height"],
            "primary": m["left"] == 0 and m["top"] == 0,
            "virtual": bool(m.get("virtual", False)),
        })
    wins = []
    if windows_supported and cfg.share_windows:
        for w in windows:
            wins.append({"id": f"window:{w['hwnd']}", "hwnd": w["hwnd"], "title": w["title"][:120],
                         "width": w["width"], "height": w["height"]})
    return json.dumps({
        "version": VERSION,
        "monitors": mons,
        "windows": wins,
        "windows_supported": bool(windows_supported and cfg.share_windows),
        "codecs": codecs,
        "control_enabled": bool(cfg.allow_control),
        "control_port": cfg.control_port,
    })


def offered_codecs(cfg: Config, h264_available: bool) -> list[str]:
    """Codecs offered to the phone, best first. MJPEG is always offered as the fallback."""
    if cfg.codec == "mjpeg" or not h264_available:
        return ["mjpeg"]
    return ["h264", "mjpeg"]


def negotiate_codec(offered: list[str], phone_wants: str | None) -> str:
    """The phone asks for a codec ('h264', 'mjpeg' or 'auto'); falls back to MJPEG when not offered."""
    want = (phone_wants or "auto").lower()
    if want == "auto":
        return offered[0] if offered else "mjpeg"
    return want if want in offered else "mjpeg"


def h264_record(annexb: bytes, pts_us: int) -> bytes:
    """One framed H.264 access unit for /h264 (see H264_MAGIC)."""
    return H264_MAGIC + len(annexb).to_bytes(4, "big") + int(pts_us).to_bytes(8, "big", signed=True) + annexb


def even(n: int) -> int:
    """Video encoders need even sizes."""
    return max(2, int(n) - (int(n) % 2))


# ---------------------------------------------------------------- pairing

def pairing_uri(host: str, port: int, token: str, name: str = "") -> str:
    """What the pairing QR code contains. The phone app reads it; nothing leaves your network."""
    from urllib.parse import quote
    q = f"host={quote(host)}&port={int(port)}&token={quote(token)}"
    if name:
        q += f"&name={quote(name)}"
    return f"deskvr://pair?{q}"


def parse_pairing_uri(uri: str) -> dict:
    """Inverse of pairing_uri (used by tests; the phone has its own Kotlin copy)."""
    from urllib.parse import parse_qs, urlparse
    u = urlparse(uri)
    if u.scheme != "deskvr" or u.netloc != "pair":
        raise ValueError("not a DeskVR pairing code")
    q = parse_qs(u.query)
    return {"host": q["host"][0], "port": int(q["port"][0]), "token": q["token"][0],
            "name": (q.get("name") or [""])[0]}
