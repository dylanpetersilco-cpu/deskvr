"""Draws the Windows mouse pointer into captured frames.

Desktop Duplication (DXGI) and GDI capture both leave the pointer out: Windows draws it as a separate
hardware overlay. Without this, someone using the PC's own mouse on a screen in the headset could
not see where the pointer is. The pointer is drawn as a plain arrow (white with a dark edge) at the
real position; the shape is fixed, not the app's own cursor (text I-beam, resize arrows...).
"""
from __future__ import annotations

import ctypes
import sys

import numpy as np

# 1 = dark edge, 2 = white fill, 0 = transparent. Hot spot is the top-left pixel.
_ARROW = [
    "1",
    "11",
    "121",
    "1221",
    "12221",
    "122221",
    "1222221",
    "12222221",
    "122222221",
    "1222222221",
    "12222222221",
    "122222211111",
    "1222122 1",
    "122 1221",
    "12  1221",
    "1    1221",
    "     1221",
    "      11",
]


def _sprite() -> np.ndarray:
    h, w = len(_ARROW), max(len(r) for r in _ARROW)
    out = np.zeros((h, w), dtype=np.uint8)
    for y, row in enumerate(_ARROW):
        for x, ch in enumerate(row):
            out[y, x] = {"1": 1, "2": 2}.get(ch, 0)
    return out


ARROW = _sprite()


def scaled_sprite(scale: int) -> np.ndarray:
    s = max(1, int(scale))
    return np.kron(ARROW, np.ones((s, s), dtype=np.uint8))


def draw_pointer(frame: np.ndarray, x: int, y: int, scale: int = 1) -> bool:
    """Draws the arrow with its tip at (x, y) into a BGRA/BGR frame (in place). Returns False when
    the point is outside the frame (nothing drawn)."""
    h, w = frame.shape[:2]
    if not (0 <= x < w and 0 <= y < h):
        return False
    spr = scaled_sprite(scale)
    sh, sw = spr.shape
    x1, y1 = min(w, x + sw), min(h, y + sh)
    s = spr[: y1 - y, : x1 - x]
    region = frame[y:y1, x:x1]
    region[s == 1, :3] = 20
    region[s == 2, :3] = 255
    return True


def pointer_scale(display_height: int) -> int:
    """Arrow size for a display: about the size Windows uses (1x at 1080p, 2x at 4K)."""
    return max(1, round(display_height / 1200))


class _POINT(ctypes.Structure):
    _fields_ = [("x", ctypes.c_long), ("y", ctypes.c_long)]


class _CURSORINFO(ctypes.Structure):
    _fields_ = [("cbSize", ctypes.c_uint), ("flags", ctypes.c_uint), ("hCursor", ctypes.c_void_p),
                ("ptScreenPos", _POINT)]


def cursor_position() -> tuple[int, int] | None:
    """Pointer position on the virtual desktop, or None when hidden (or not on Windows)."""
    if sys.platform != "win32":
        return None
    info = _CURSORINFO()
    info.cbSize = ctypes.sizeof(_CURSORINFO)
    try:
        if not ctypes.windll.user32.GetCursorInfo(ctypes.byref(info)):
            return None
    except Exception:  # noqa: BLE001
        return None
    if not (info.flags & 1):  # CURSOR_SHOWING
        return None
    return info.ptScreenPos.x, info.ptScreenPos.y


def on_monitor(pos: tuple[int, int] | None, mon: dict) -> tuple[int, int] | None:
    """Pointer position inside this display (display pixels), or None when it is on another one."""
    if pos is None:
        return None
    x, y = pos[0] - mon["left"], pos[1] - mon["top"]
    if 0 <= x < mon["width"] and 0 <= y < mon["height"]:
        return x, y
    return None


class PointerOverlay:
    """Per stream: decides when the frame must be re-sent because only the pointer moved, and draws it."""

    def __init__(self, mon: dict, enabled: bool = True, locate=None):
        self.mon, self.enabled = mon, enabled
        # Looked up at call time (not bound here) so tests can stand in for the real pointer.
        self.locate = locate or (lambda: cursor_position())
        self.last: tuple[int, int] | None = None
        self.scale = pointer_scale(mon["height"])

    def poll(self) -> bool:
        """Reads the pointer. True when it moved on/off/within this display since the last poll."""
        if not self.enabled:
            return False
        now = on_monitor(self.locate(), self.mon)
        moved = now != self.last
        self.last = now
        return moved

    def apply(self, frame: np.ndarray) -> np.ndarray:
        """The frame with the pointer drawn (a copy; the captured frame is never changed)."""
        if not self.enabled or self.last is None:
            return frame
        out = np.array(frame, copy=True)
        fh, fw = out.shape[:2]
        # The capture can be smaller than the display (scaled GDI path): map the position.
        x = int(self.last[0] * fw / self.mon["width"])
        y = int(self.last[1] * fh / self.mon["height"])
        draw_pointer(out, x, y, max(1, round(self.scale * fh / self.mon["height"])))
        return out
