"""Draws the Windows mouse pointer into captured frames.

Desktop Duplication (DXGI) and GDI capture both leave the pointer out: Windows draws it as a separate
hardware overlay. Without this, someone using the PC's own mouse on a screen in the headset could
not see where the pointer is. On Windows the pointer's real current shape is drawn (text I-beam, resize
arrows, hand, busy...): Windows' own DrawIconEx paints it once on black and once on white, which gives its
colours and transparency (also for the inverting text cursor). Elsewhere, or if that fails, a plain arrow
is drawn.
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


def sprite_from_black_white(on_black: np.ndarray, on_white: np.ndarray) -> np.ndarray:
    """A straight-alpha BGRA sprite from the same cursor drawn on black and on white (BGR or BGRA).

    Alpha is 255 minus how much the background shows through; an inverting pixel (the classic text
    cursor) comes out as opaque black or white, whichever it showed on white, so it stays visible."""
    b = on_black[..., :3].astype(np.int32)
    w = on_white[..., :3].astype(np.int32)
    alpha = np.clip(255 - (w - b).max(axis=2), 0, 255)
    inverting = (b.max(axis=2) > 200) & (w.min(axis=2) < 55)  # white on black, black on white
    colour = np.where(alpha[..., None] > 0, np.clip(b * 255 // np.maximum(alpha, 1)[..., None], 0, 255), 0)
    out = np.zeros(on_black.shape[:2] + (4,), dtype=np.uint8)
    out[..., :3] = colour
    out[..., 3] = alpha
    out[inverting, :3] = 20
    out[inverting, 3] = 255
    return out


def blend_sprite(frame: np.ndarray, sprite: np.ndarray, x: int, y: int) -> bool:
    """Alpha-blends a BGRA sprite with its top-left at (x, y) into a BGR/BGRA frame (in place)."""
    fh, fw = frame.shape[:2]
    sh, sw = sprite.shape[:2]
    x0, y0, x1, y1 = max(0, x), max(0, y), min(fw, x + sw), min(fh, y + sh)
    if x0 >= x1 or y0 >= y1:
        return False
    spr = sprite[y0 - y:y1 - y, x0 - x:x1 - x]
    a = spr[..., 3:4].astype(np.uint16)
    region = frame[y0:y1, x0:x1, :3]
    region[...] = ((spr[..., :3] * a + region.astype(np.uint16) * (255 - a)) // 255).astype(np.uint8)
    return True


def scale_sprite(sprite: np.ndarray, factor: float) -> np.ndarray:
    """Nearest-neighbour resize of a sprite (keeps the cursor crisp)."""
    if abs(factor - 1.0) < 0.01:
        return sprite
    h, w = sprite.shape[:2]
    nh, nw = max(1, round(h * factor)), max(1, round(w * factor))
    ys = np.minimum((np.arange(nh) / factor).astype(int), h - 1)
    xs = np.minimum((np.arange(nw) / factor).astype(int), w - 1)
    return sprite[ys][:, xs]


_SHAPES: dict[int, tuple[np.ndarray, int, int] | None] = {}


def cursor_shape(handle: int | None) -> tuple[np.ndarray, int, int] | None:
    """(BGRA sprite, hot spot x, hot spot y) of a Windows cursor handle, cached; None if unreadable."""
    if not handle or sys.platform != "win32":
        return None
    if handle in _SHAPES:
        return _SHAPES[handle]
    shape = None
    try:
        shape = _render_cursor(handle)
    except Exception:  # noqa: BLE001  (any failure: the plain arrow is drawn instead)
        shape = None
    if len(_SHAPES) > 64:
        _SHAPES.clear()
    _SHAPES[handle] = shape
    return shape


class _ICONINFO(ctypes.Structure):
    _fields_ = [("fIcon", ctypes.c_int), ("xHotspot", ctypes.c_uint32), ("yHotspot", ctypes.c_uint32),
                ("hbmMask", ctypes.c_void_p), ("hbmColor", ctypes.c_void_p)]


def _render_cursor(handle: int) -> tuple[np.ndarray, int, int] | None:
    user32, gdi32 = ctypes.windll.user32, ctypes.windll.gdi32
    user32.GetIconInfo.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
    user32.DrawIconEx.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_int, ctypes.c_void_p, ctypes.c_int,
                                  ctypes.c_int, ctypes.c_uint, ctypes.c_void_p, ctypes.c_uint]
    gdi32.DeleteObject.argtypes = [ctypes.c_void_p]
    info = _ICONINFO()
    if not user32.GetIconInfo(ctypes.c_void_p(handle), ctypes.byref(info)):
        return None
    for bm in (info.hbmMask, info.hbmColor):
        if bm:
            gdi32.DeleteObject(ctypes.c_void_p(bm))
    size = max(32, user32.GetSystemMetrics(13))  # SM_CXCURSOR (larger with Windows' pointer-size setting)
    pictures = []
    for bg in (0x000000, 0xFFFFFF):
        pictures.append(_draw_on(handle, size, bg))
    if any(p is None for p in pictures):
        return None
    sprite = sprite_from_black_white(*pictures)
    alpha_rows = np.nonzero(sprite[..., 3].any(axis=1))[0]
    alpha_cols = np.nonzero(sprite[..., 3].any(axis=0))[0]
    if len(alpha_rows) == 0:
        return None
    # Crop to what is drawn (cursors sit in a large mostly-empty square); keep the hot spot in step.
    r1, c1 = int(alpha_rows[-1]) + 1, int(alpha_cols[-1]) + 1
    return sprite[:r1, :c1].copy(), int(info.xHotspot), int(info.yHotspot)


def _draw_on(handle: int, size: int, bg: int) -> np.ndarray | None:
    from ctypes import wintypes
    user32, gdi32 = ctypes.windll.user32, ctypes.windll.gdi32
    for fn in (gdi32.CreateCompatibleDC, gdi32.CreateCompatibleBitmap, gdi32.SelectObject, gdi32.CreateSolidBrush):
        fn.restype = ctypes.c_void_p
    gdi32.CreateCompatibleBitmap.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_int]
    gdi32.SelectObject.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
    gdi32.DeleteDC.argtypes = [ctypes.c_void_p]
    gdi32.GetDIBits.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint, ctypes.c_uint, ctypes.c_void_p,
                                ctypes.c_void_p, ctypes.c_uint]
    user32.GetDC.restype = ctypes.c_void_p
    user32.ReleaseDC.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
    user32.FillRect.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_void_p]
    screen = user32.GetDC(None)
    dc = gdi32.CreateCompatibleDC(screen)
    bmp = gdi32.CreateCompatibleBitmap(screen, size, size)
    old = gdi32.SelectObject(dc, bmp)
    brush = gdi32.CreateSolidBrush(bg)
    try:
        rect = wintypes.RECT(0, 0, size, size)
        user32.FillRect(dc, ctypes.byref(rect), brush)
        if not user32.DrawIconEx(dc, 0, 0, ctypes.c_void_p(handle), 0, 0, 0, None, 3):  # DI_NORMAL
            return None

        class BITMAPINFOHEADER(ctypes.Structure):
            _fields_ = [("biSize", wintypes.DWORD), ("biWidth", wintypes.LONG), ("biHeight", wintypes.LONG),
                        ("biPlanes", wintypes.WORD), ("biBitCount", wintypes.WORD),
                        ("biCompression", wintypes.DWORD), ("biSizeImage", wintypes.DWORD),
                        ("biXPelsPerMeter", wintypes.LONG), ("biYPelsPerMeter", wintypes.LONG),
                        ("biClrUsed", wintypes.DWORD), ("biClrImportant", wintypes.DWORD)]

        bi = BITMAPINFOHEADER()
        bi.biSize = ctypes.sizeof(bi)
        bi.biWidth, bi.biHeight, bi.biPlanes, bi.biBitCount = size, -size, 1, 32
        buf = ctypes.create_string_buffer(size * size * 4)
        gdi32.SelectObject(dc, old)  # GetDIBits needs the bitmap out of the DC
        old = None
        if not gdi32.GetDIBits(dc, bmp, 0, size, buf, ctypes.byref(bi), 0):
            return None
        return np.frombuffer(buf, dtype=np.uint8).reshape(size, size, 4).copy()
    finally:
        if old is not None:
            gdi32.SelectObject(dc, old)
        gdi32.DeleteObject(ctypes.c_void_p(brush))
        gdi32.DeleteObject(ctypes.c_void_p(bmp))
        gdi32.DeleteDC(dc)
        user32.ReleaseDC(None, screen)


def cursor_handle() -> int | None:
    """The handle of the pointer's current shape, or None (hidden, or not on Windows)."""
    if sys.platform != "win32":
        return None
    info = _CURSORINFO()
    info.cbSize = ctypes.sizeof(_CURSORINFO)
    try:
        if not ctypes.windll.user32.GetCursorInfo(ctypes.byref(info)) or not (info.flags & 1):
            return None
    except Exception:  # noqa: BLE001
        return None
    return info.hCursor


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

    def __init__(self, mon: dict, enabled: bool = True, locate=None, shape=None):
        self.mon, self.enabled = mon, enabled
        # Looked up at call time (not bound here) so tests can stand in for the real pointer.
        self.locate = locate or (lambda: cursor_position())
        # The pointer's current shape handle (I-beam, resize arrows...); a change re-sends the frame too.
        self.shape = shape or (lambda: cursor_handle())
        self.last: tuple[int, int] | None = None
        self.last_shape: int | None = None
        self.scale = pointer_scale(mon["height"])

    def poll(self) -> bool:
        """Reads the pointer. True when it moved on/off/within this display since the last poll."""
        if not self.enabled:
            return False
        now = on_monitor(self.locate(), self.mon)
        handle = self.shape() if now is not None else None
        moved = now != self.last or (now is not None and handle != self.last_shape)
        self.last, self.last_shape = now, handle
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
        shape = cursor_shape(self.last_shape)
        if shape is not None:
            sprite, hx, hy = shape
            # Windows already sized the cursor for this PC; only scale it if the capture is scaled.
            f = fh / self.mon["height"]
            sprite = scale_sprite(sprite, f)
            blend_sprite(out, sprite, x - round(hx * f), y - round(hy * f))
        else:
            draw_pointer(out, x, y, max(1, round(self.scale * fh / self.mon["height"])))
        return out
