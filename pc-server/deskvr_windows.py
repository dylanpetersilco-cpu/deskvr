"""
Single app windows for DeskVR (Win32 PrintWindow, no driver needed).

Works on any Windows 10/11 PC without installing anything. PrintWindow with PW_RENDERFULLCONTENT also
captures most hardware-accelerated apps (browsers, Office). DRM video and some games render black;
that is a Windows limitation.
"""
from __future__ import annotations

import ctypes
import sys
import threading

IS_WINDOWS = sys.platform == "win32"
PW_RENDERFULLCONTENT = 0x00000002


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


_share_cache: dict = {"at": -1e9, "hwnds": frozenset()}


def is_shareable(hwnd: int, max_age_s: float = 2.0) -> bool:
    """True only for windows that list_windows() offers (visible app windows, not DeskVR's own).

    Stops a client from asking for, or clicking into, hidden or system windows by guessing a handle.
    The list is cached for [max_age_s] so input messages stay cheap.
    """
    import time
    now = time.monotonic()
    if now - _share_cache["at"] > max_age_s:
        _share_cache["hwnds"] = frozenset(w["hwnd"] for w in list_windows())
        _share_cache["at"] = now
    return hwnd in _share_cache["hwnds"]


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


def focus(hwnd: int) -> bool:
    """Brings a shared window to the front so clicks and keys from the headset go to it."""
    if not IS_WINDOWS:
        return False
    user32 = ctypes.windll.user32
    if not user32.IsWindow(hwnd):
        return False
    if user32.IsIconic(hwnd):
        user32.ShowWindow(hwnd, 9)  # SW_RESTORE
    if user32.SetForegroundWindow(hwnd):
        return True
    # Windows only lets the process with the latest input take the foreground. A synthetic Alt tap
    # (the documented foreground-lock rule's usual remedy) makes this process that one.
    user32.keybd_event(0x12, 0, 0, 0)
    user32.keybd_event(0x12, 0, 2, 0)  # KEYEVENTF_KEYUP
    return bool(user32.SetForegroundWindow(hwnd))


def foreground_window() -> int | None:
    if not IS_WINDOWS:
        return None
    h = ctypes.windll.user32.GetForegroundWindow()
    return int(h) if h else None


def window_exe(hwnd: int) -> str:
    """Lower-case program file name of a window's process ("chrome.exe"), or "" if unknown."""
    if not IS_WINDOWS:
        return ""
    from ctypes import wintypes
    pid = wintypes.DWORD()
    ctypes.windll.user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
    h = ctypes.windll.kernel32.OpenProcess(0x1000, False, pid.value)  # PROCESS_QUERY_LIMITED_INFORMATION
    if not h:
        return ""
    try:
        buf = ctypes.create_unicode_buffer(1024)
        size = wintypes.DWORD(len(buf))
        if ctypes.windll.kernel32.QueryFullProcessImageNameW(h, 0, buf, ctypes.byref(size)):
            return buf.value.replace("/", "\\").rsplit("\\", 1)[-1].lower()
        return ""
    finally:
        ctypes.windll.kernel32.CloseHandle(h)


def move_to_display(hwnd: int, mon: dict) -> bool:
    """Moves a window onto display `mon` and maximises it there (used to open a web page on a headset screen)."""
    if not IS_WINDOWS:
        return False
    user32 = ctypes.windll.user32
    if not user32.IsWindow(hwnd):
        return False
    user32.ShowWindow(hwnd, 9)  # SW_RESTORE: a maximised window can't be moved to another display
    ok = user32.SetWindowPos(hwnd, 0, int(mon["left"]) + 40, int(mon["top"]) + 40,
                             max(400, int(mon["width"]) - 80), max(300, int(mon["height"]) - 80), 0x0004 | 0x0040)
    user32.ShowWindow(hwnd, 3)  # SW_MAXIMIZE on its new display
    return bool(ok)


def top_window_at(x: int, y: int) -> int | None:
    """The top-level app window you'd see at desktop point (x, y), or None for the desktop/taskbar."""
    if not IS_WINDOWS:
        return None
    from ctypes import wintypes
    user32 = ctypes.windll.user32
    user32.WindowFromPoint.restype = wintypes.HWND
    user32.WindowFromPoint.argtypes = [wintypes.POINT]
    user32.GetAncestor.restype = wintypes.HWND
    hwnd = user32.WindowFromPoint(wintypes.POINT(int(x), int(y)))
    if not hwnd:
        return None
    root = user32.GetAncestor(hwnd, 2)  # GA_ROOT
    buf = ctypes.create_unicode_buffer(64)
    user32.GetClassNameW(root, buf, 64)
    if buf.value in ("Progman", "WorkerW", "Shell_TrayWnd", "Shell_SecondaryTrayWnd"):
        return None
    return int(root)


_gdi_api = None


def _window_gdi():
    """(user32, gdi32) with full 64-bit handle types, private to WindowGrabber. Without them a handle whose
    top bit is set doesn't fit the default 32-bit int ("int too long to convert"), and on the shared
    ctypes.windll objects the pointer drawing (deskvr_cursor) changes some of these types too."""
    global _gdi_api
    if _gdi_api is None:
        from ctypes import wintypes as w
        u, g = ctypes.WinDLL("user32"), ctypes.WinDLL("gdi32")
        ptr = ctypes.c_void_p
        for fn, res, args in (
            (u.GetWindowDC, ptr, [w.HWND]),
            (u.ReleaseDC, ctypes.c_int, [w.HWND, ptr]),
            (u.PrintWindow, w.BOOL, [w.HWND, ptr, w.UINT]),
            (u.IsIconic, w.BOOL, [w.HWND]),
            (g.CreateCompatibleDC, ptr, [ptr]),
            (g.CreateCompatibleBitmap, ptr, [ptr, ctypes.c_int, ctypes.c_int]),
            (g.SelectObject, ptr, [ptr, ptr]),
            (g.BitBlt, w.BOOL, [ptr, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, ptr,
                                ctypes.c_int, ctypes.c_int, w.DWORD]),
            (g.GetDIBits, ctypes.c_int, [ptr, ptr, w.UINT, w.UINT, ptr, ptr, w.UINT]),
            (g.DeleteObject, w.BOOL, [ptr]),
            (g.DeleteDC, w.BOOL, [ptr]),
        ):
            fn.restype, fn.argtypes = res, args
        _gdi_api = u, g
    return _gdi_api


class WindowGrabber:
    """Captures one window into a PIL image with PrintWindow. Reuses GDI objects between frames."""

    def __init__(self, hwnd: int):
        self.hwnd = int(hwnd)
        self._lock = threading.Lock()

    def grab(self):
        from ctypes import wintypes

        from PIL import Image
        user32, gdi32 = _window_gdi()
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
