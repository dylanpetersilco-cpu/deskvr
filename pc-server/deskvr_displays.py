"""Windows displays: names, which ones are virtual, and the Virtual Display Driver's settings.

Virtual Display Driver (MIT, https://github.com/VirtualDrivers/Virtual-Display-Driver) adds real
Windows monitors without cables. Windows treats each one as its own display: you drag apps onto
it, it has its own resolution, and the companion captures and streams it like any monitor. That is
what makes three headset screens three independent desktops.
"""
from __future__ import annotations

import os
import re
import sys

VDD_SETTINGS = r"C:\VirtualDisplayDriver\vdd_settings.xml"
# Strings Windows reports for virtual display adapters/monitors (VDD, SudoVDA/Apollo, Parsec, others).
VIRTUAL_HINTS = ("virtual display", "vdd", "mttvdd", "idd", "sudovda", "parsec", "indirect")


def looks_virtual(*names: str) -> bool:
    text = " ".join(n for n in names if n).lower()
    return any(h in text for h in VIRTUAL_HINTS)


def read_vdd_count(xml_text: str) -> int | None:
    m = re.search(r"<monitors>\s*<count>\s*(\d+)\s*</count>", xml_text)
    return int(m.group(1)) if m else None


def set_vdd_count(xml_text: str, count: int) -> str:
    """Returns the settings XML with <monitors><count> set to count (1..8)."""
    count = max(1, min(int(count), 8))
    new, n = re.subn(r"(<monitors>\s*<count>\s*)\d+(\s*</count>)", rf"\g<1>{count}\g<2>", xml_text, count=1)
    if n == 0:
        raise ValueError("vdd_settings.xml has no <monitors><count> element")
    return new


def vdd_status(path: str = VDD_SETTINGS) -> dict:
    if not os.path.exists(path):
        return {"installed": False, "count": 0, "settings": path}
    try:
        with open(path, "r", encoding="utf-8") as f:
            return {"installed": True, "count": read_vdd_count(f.read()) or 0, "settings": path}
    except OSError as e:
        return {"installed": True, "count": 0, "settings": path, "error": str(e)}


def match_names(monitors: list[dict], win_displays: list[dict]) -> list[dict]:
    """Adds name/virtual to mss monitors by matching their desktop rectangles to Windows displays."""
    out = []
    for m in monitors:
        info = next((d for d in win_displays if d["left"] == m["left"] and d["top"] == m["top"]
                     and d["width"] == m["width"] and d["height"] == m["height"]), None)
        mm = dict(m)
        mm["name"] = (info or {}).get("name") or ""
        mm["device"] = (info or {}).get("device") or ""
        mm["virtual"] = bool(info and looks_virtual(info.get("name", ""), info.get("adapter", "")))
        out.append(mm)
    return out


def windows_displays() -> list[dict]:
    """Every active display with its rectangle, monitor name and adapter name (Windows only)."""
    if sys.platform != "win32":
        return []
    import ctypes
    from ctypes import wintypes

    user32 = ctypes.windll.user32

    class MONITORINFOEXW(ctypes.Structure):
        _fields_ = [("cbSize", wintypes.DWORD), ("rcMonitor", wintypes.RECT), ("rcWork", wintypes.RECT),
                    ("dwFlags", wintypes.DWORD), ("szDevice", wintypes.WCHAR * 32)]

    class DISPLAY_DEVICEW(ctypes.Structure):
        _fields_ = [("cb", wintypes.DWORD), ("DeviceName", wintypes.WCHAR * 32), ("DeviceString", wintypes.WCHAR * 128),
                    ("StateFlags", wintypes.DWORD), ("DeviceID", wintypes.WCHAR * 128), ("DeviceKey", wintypes.WCHAR * 128)]

    result = []
    MonitorEnumProc = ctypes.WINFUNCTYPE(ctypes.c_int, wintypes.HMONITOR, wintypes.HDC, ctypes.POINTER(wintypes.RECT), wintypes.LPARAM)

    def cb(hmon, _hdc, _rect, _data):
        mi = MONITORINFOEXW()
        mi.cbSize = ctypes.sizeof(MONITORINFOEXW)
        if user32.GetMonitorInfoW(hmon, ctypes.byref(mi)):
            r = mi.rcMonitor
            adapter = DISPLAY_DEVICEW(); adapter.cb = ctypes.sizeof(DISPLAY_DEVICEW)
            monitor = DISPLAY_DEVICEW(); monitor.cb = ctypes.sizeof(DISPLAY_DEVICEW)
            a_name = m_name = ""
            if user32.EnumDisplayDevicesW(None, 0, ctypes.byref(adapter), 0):
                pass
            # The adapter that owns this display, then the monitor attached to it.
            i = 0
            while user32.EnumDisplayDevicesW(None, i, ctypes.byref(adapter), 0):
                if adapter.DeviceName == mi.szDevice:
                    a_name = adapter.DeviceString
                    if user32.EnumDisplayDevicesW(mi.szDevice, 0, ctypes.byref(monitor), 0):
                        m_name = monitor.DeviceString
                    break
                i += 1
            result.append({"left": r.left, "top": r.top, "width": r.right - r.left, "height": r.bottom - r.top,
                           "device": mi.szDevice, "adapter": a_name, "name": m_name or a_name,
                           "primary": bool(mi.dwFlags & 1)})
        return 1

    user32.EnumDisplayMonitors(None, None, MonitorEnumProc(cb), 0)
    return result
