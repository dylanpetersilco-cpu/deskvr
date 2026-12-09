"""
Screen capture for DeskVR: whole monitors (mss) and single windows (Win32 PrintWindow, no driver).

Window sharing works on any Windows 10/11 PC without installing anything. It uses PrintWindow with
PW_RENDERFULLCONTENT, which also captures most hardware-accelerated apps (browsers, Office). Some
apps (DRM video, a few games) render black; that is a Windows limitation, not a DeskVR bug.
"""
from __future__ import annotations

import ctypes
import sys
import threading

IS_WINDOWS = sys.platform == "win32"
PW_RENDERFULLCONTENT = 0x00000002


def list_monitors() -> list[dict]:
    """Physical and virtual monitors, in mss order (index 1 = first monitor)."""
    import mss
    with mss.mss() as sct:
        mons = [dict(m) for m in sct.monitors[1:]]
    names = _monitor_device_strings() if IS_WINDOWS else []
    for i, m in enumerate(mons):
        if i < len(names):
            m["virtual"] = "virtual" in names[i].lower() or "mttvdd" in names[i].lower()
    return mons


def _monitor_device_strings() -> list[str]:
    """Adapter description of each attached display (to tell virtual monitors apart)."""
    try:
        from ctypes import wintypes

        class DISPLAY_DEVICEW(ctypes.Structure):  # noqa: N801 (Win32 name)
            _fields_ = [("cb", wintypes.DWORD), ("DeviceName", wintypes.WCHAR * 32),
                        ("DeviceString", wintypes.WCHAR * 128), ("StateFlags", wintypes.DWORD),
                        ("DeviceID", wintypes.WCHAR * 128), ("DeviceKey", wintypes.WCHAR * 128)]

        out = []
        i = 0
        while True:
            dd = DISPLAY_DEVICEW()
            dd.cb = ctypes.sizeof(dd)
            if not ctypes.windll.user32.EnumDisplayDevicesW(None, i, ctypes.byref(dd), 0):
                break
            if dd.StateFlags & 0x1:  # DISPLAY_DEVICE_ATTACHED_TO_DESKTOP
                out.append(dd.DeviceString)
            i += 1
        return out
    except Exception:  # noqa: BLE001 - purely informational
        return []


# ---------------------------------------------------------------- windows

def windows_supported() -> bool:
    return IS_WINDOWS


def list_windows(min_size: int = 200) -> list[dict]:
    """Visible top-level app windows with a title, biggest first. Empty list on non-Windows."""
    if not IS_WINDOWS:
        return []
    from ctypes import wintypes
    user32 = ctypes.windll.user32
    dwm = ctypes.windll.dwmapi
    found: list[dict] = []
    own_pid = ctypes.windll.kernel32.GetCurrentProcessId()

    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def cb(hwnd, _):
        if not user32.IsWindowVisible(hwnd) or user32.IsIconic(hwnd):
            return True
        if user32.GetWindow(hwnd, 4):  # GW_OWNER: skip owned popups
            return True
        cloaked = ctypes.c_int(0)
        dwm.DwmGetWindowAttribute(hwnd, 14, ctypes.byref(cloaked), ctypes.sizeof(cloaked))  # DWMWA_CLOAKED
        if cloaked.value:
            return True
        n = user32.GetWindowTextLengthW(hwnd)
        if n == 0:
            return True
        pid = wintypes.DWORD()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
        if pid.value == own_pid:
            return True
        buf = ctypes.create_unicode_buffer(n + 1)
        user32.GetWindowTextW(hwnd, buf, n + 1)
        r = wintypes.RECT()
        user32.GetWindowRect(hwnd, ctypes.byref(r))
        w, h = r.right - r.left, r.bottom - r.top
        if w >= min_size and h >= min_size // 2 and buf.value not in ("Program Manager",):
            found.append({"hwnd": int(hwnd), "title": buf.value, "width": w, "height": h})
        return True

    user32.EnumWindows(cb, 0)
    found.sort(key=lambda d: d["width"] * d["height"], reverse=True)
    return found[:40]


def window_rect(hwnd: int) -> tuple[int, int, int, int] | None:
    """Screen rectangle (left, top, width, height) of a window, or None if it is gone."""
    if not IS_WINDOWS:
        return None
    from ctypes import wintypes
    user32 = ctypes.windll.user32
    if not user32.IsWindow(hwnd):
        return None
    r = wintypes.RECT()
    user32.GetWindowRect(hwnd, ctypes.byref(r))
    return (r.left, r.top, r.right - r.left, r.bottom - r.top)


class WindowGrabber:
    """Captures one window into a PIL image with PrintWindow. Reuses GDI objects between frames."""

    def __init__(self, hwnd: int):
        self.hwnd = int(hwnd)
        self._lock = threading.Lock()

    def grab(self):
        from ctypes import wintypes

        from PIL import Image
        user32, gdi32 = ctypes.windll.user32, ctypes.windll.gdi32
        rect = window_rect(self.hwnd)
        if rect is None:
            raise LookupError("window closed")
        _, _, w, h = rect
        if w <= 0 or h <= 0 or user32.IsIconic(self.hwnd):
            return Image.new("RGB", (max(w, 320), max(h, 180)), (24, 24, 28))
        with self._lock:
            hdc_win = user32.GetWindowDC(self.hwnd)
            hdc = gdi32.CreateCompatibleDC(hdc_win)
            bmp = gdi32.CreateCompatibleBitmap(hdc_win, w, h)
            old = gdi32.SelectObject(hdc, bmp)
            try:
                if not user32.PrintWindow(self.hwnd, hdc, PW_RENDERFULLCONTENT):
                    gdi32.BitBlt(hdc, 0, 0, w, h, hdc_win, 0, 0, 0x00CC0020)  # SRCCOPY fallback

                class BITMAPINFOHEADER(ctypes.Structure):
                    _fields_ = [("biSize", wintypes.DWORD), ("biWidth", wintypes.LONG),
                                ("biHeight", wintypes.LONG), ("biPlanes", wintypes.WORD),
                                ("biBitCount", wintypes.WORD), ("biCompression", wintypes.DWORD),
                                ("biSizeImage", wintypes.DWORD), ("biXPelsPerMeter", wintypes.LONG),
                                ("biYPelsPerMeter", wintypes.LONG), ("biClrUsed", wintypes.DWORD),
                                ("biClrImportant", wintypes.DWORD)]

                bi = BITMAPINFOHEADER()
                bi.biSize = ctypes.sizeof(bi)
                bi.biWidth, bi.biHeight, bi.biPlanes, bi.biBitCount = w, -h, 1, 32
                buf = ctypes.create_string_buffer(w * h * 4)
                gdi32.GetDIBits(hdc, bmp, 0, h, buf, ctypes.byref(bi), 0)
                return Image.frombuffer("RGB", (w, h), buf, "raw", "BGRX", 0, 1)
            finally:
                gdi32.SelectObject(hdc, old)
                gdi32.DeleteObject(bmp)
                gdi32.DeleteDC(hdc)
                user32.ReleaseDC(self.hwnd, hdc_win)


class MonitorGrabber:
    """Captures one monitor with mss (one mss instance per thread, as mss requires)."""

    def __init__(self, index: int):
        import mss
        self._sct = mss.mss()
        mons = self._sct.monitors
        self.index = index if 1 <= index < len(mons) else 1
        self.monitor = mons[self.index]

    def grab(self):
        from PIL import Image
        shot = self._sct.grab(self.monitor)
        return Image.frombytes("RGB", shot.size, shot.bgra, "raw", "BGRX")

    def close(self) -> None:
        self._sct.close()


def grabber_for(kind: str, value: int):
    """A grabber for a parsed source ('monitor', n) or ('window', hwnd)."""
    if kind == "window":
        if not IS_WINDOWS:
            raise LookupError("window sharing needs Windows")
        if window_rect(value) is None:
            raise LookupError("window closed")
        return WindowGrabber(value)
    return MonitorGrabber(value)
