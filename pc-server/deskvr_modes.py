"""Display modes: resolution, refresh rate and orientation of each Windows display, set from the headset.

Windows owns these (Display settings); DeskVR only asks for a mode the display driver lists, through
the documented ChangeDisplaySettingsExW API, after a CDS_TEST dry run. No administrator rights are
needed. By default only *virtual* displays (Virtual Display Driver) may be changed from the headset,
so a headset can't make your real monitor go blank; `display_changes` in config.json can be "all"
or "off".

The choice logic (which mode is "next", which fits a shape best) is pure and unit-tested; the ctypes
part only runs on Windows.
"""
from __future__ import annotations

import sys
from dataclasses import dataclass

# Refresh rates above this don't help: the companion streams at most 60 fps.
USEFUL_HZ = 60
# Largest mode offered: 4K. More pixels than that can't be streamed sharply to a phone anyway.
MAX_PIXELS = 3840 * 2160


@dataclass(frozen=True, order=True)
class Mode:
    width: int
    height: int
    hz: int

    @property
    def aspect(self) -> float:
        return self.width / self.height

    def as_dict(self) -> dict:
        return {"width": self.width, "height": self.height, "hz": self.hz}


def resolutions(modes: list[Mode]) -> list[tuple[int, int]]:
    """Distinct width x height pairs, smallest first, capped at MAX_PIXELS and at least 800x600-class."""
    seen = sorted({(m.width, m.height) for m in modes if m.width * m.height <= MAX_PIXELS and min(m.width, m.height) >= 600},
                  key=lambda wh: (wh[0] * wh[1], wh[0]))
    return seen


def best_hz(modes: list[Mode], width: int, height: int, prefer: int = USEFUL_HZ) -> int | None:
    """Refresh rate for a resolution: [prefer] if listed, else the highest below it, else the lowest above it."""
    rates = sorted({m.hz for m in modes if (m.width, m.height) == (width, height)})
    if not rates:
        return None
    if prefer in rates:
        return prefer
    below = [r for r in rates if r < prefer]
    return below[-1] if below else rates[0]


def next_mode(modes: list[Mode], current: Mode) -> Mode | None:
    """The next bigger resolution with the same orientation (wrapping to the smallest)."""
    portrait = current.height > current.width
    # Windows lists landscape sizes; a portrait display cycles through the same sizes turned.
    res = [wh for wh in resolutions(modes) if wh[0] >= wh[1]]
    if not res:
        return None
    cur = (current.height, current.width) if portrait else (current.width, current.height)
    idx = res.index(cur) if cur in res else -1
    w, h = res[(idx + 1) % len(res)]
    hz = best_hz(modes, w, h) or current.hz
    return Mode(h, w, hz) if portrait else Mode(w, h, hz)


def mode_for_aspect(modes: list[Mode], aspect: float, current: Mode) -> Mode | None:
    """The listed resolution whose shape is closest to [aspect] (a freeform-resized headset screen),
    preferring about as many pixels as now. Portrait shapes may need the display rotated (see orientation)."""
    if aspect <= 0:
        return None
    cand = resolutions(modes)
    # Rotating a landscape mode 90 degrees gives the portrait version of it.
    if aspect < 1:
        cand = cand + [(h, w) for (w, h) in cand if w > h]
    if not cand:
        return None
    px = current.width * current.height

    def score(wh):
        w, h = wh
        shape = abs((w / h) / aspect - 1.0)
        size = abs((w * h) / px - 1.0)
        return (round(shape, 2), size)

    w, h = min(cand, key=score)
    landscape = (w, h) if w >= h else (h, w)
    return Mode(w, h, best_hz(modes, *landscape) or current.hz)


def can_change(policy: str, virtual: bool) -> bool:
    return policy == "all" or (policy == "virtual" and virtual)


# ---------------------------------------------------------------- Windows (ctypes)

ENUM_CURRENT_SETTINGS = -1
DM_DISPLAYORIENTATION = 0x00000080
DM_PELSWIDTH = 0x00080000
DM_PELSHEIGHT = 0x00100000
DM_DISPLAYFREQUENCY = 0x00400000
CDS_UPDATEREGISTRY = 0x00000001
CDS_TEST = 0x00000002
DISP_CHANGE = {0: "ok", 1: "restart needed", -1: "failed", -2: "mode not supported", -3: "could not save",
               -4: "bad flags", -5: "bad parameters", -6: "bad dual view"}


def _devmode():
    import ctypes
    from ctypes import wintypes

    class DEVMODEW(ctypes.Structure):
        _fields_ = [("dmDeviceName", wintypes.WCHAR * 32), ("dmSpecVersion", wintypes.WORD),
                    ("dmDriverVersion", wintypes.WORD), ("dmSize", wintypes.WORD), ("dmDriverExtra", wintypes.WORD),
                    ("dmFields", wintypes.DWORD),
                    # display variant of the union: POINTL dmPosition, dmDisplayOrientation, dmDisplayFixedOutput
                    ("dmPositionX", wintypes.LONG), ("dmPositionY", wintypes.LONG),
                    ("dmDisplayOrientation", wintypes.DWORD), ("dmDisplayFixedOutput", wintypes.DWORD),
                    ("dmColor", ctypes.c_short), ("dmDuplex", ctypes.c_short), ("dmYResolution", ctypes.c_short),
                    ("dmTTOption", ctypes.c_short), ("dmCollate", ctypes.c_short), ("dmFormName", wintypes.WCHAR * 32),
                    ("dmLogPixels", wintypes.WORD), ("dmBitsPerPel", wintypes.DWORD), ("dmPelsWidth", wintypes.DWORD),
                    ("dmPelsHeight", wintypes.DWORD), ("dmDisplayFlags", wintypes.DWORD),
                    ("dmDisplayFrequency", wintypes.DWORD), ("dmICMMethod", wintypes.DWORD),
                    ("dmICMIntent", wintypes.DWORD), ("dmMediaType", wintypes.DWORD), ("dmDitherType", wintypes.DWORD),
                    ("dmReserved1", wintypes.DWORD), ("dmReserved2", wintypes.DWORD),
                    ("dmPanningWidth", wintypes.DWORD), ("dmPanningHeight", wintypes.DWORD)]

    dm = DEVMODEW()
    dm.dmSize = ctypes.sizeof(DEVMODEW)  # 220 bytes
    return dm


def current_mode(device: str) -> tuple[Mode, int] | None:
    """(mode as Windows shows it, orientation 0..3) for a display device such as \\\\.\\DISPLAY2."""
    if sys.platform != "win32":
        return None
    import ctypes
    dm = _devmode()
    if not ctypes.windll.user32.EnumDisplaySettingsW(device, ENUM_CURRENT_SETTINGS, ctypes.byref(dm)):
        return None
    return Mode(dm.dmPelsWidth, dm.dmPelsHeight, dm.dmDisplayFrequency), dm.dmDisplayOrientation


def list_modes(device: str) -> list[Mode]:
    """Every mode the driver lists for [device], in landscape terms (as EnumDisplaySettings reports them)."""
    if sys.platform != "win32":
        return []
    import ctypes
    out: set[Mode] = set()
    i = 0
    dm = _devmode()
    while ctypes.windll.user32.EnumDisplaySettingsW(device, i, ctypes.byref(dm)):
        if dm.dmBitsPerPel >= 24:
            out.add(Mode(dm.dmPelsWidth, dm.dmPelsHeight, dm.dmDisplayFrequency))
        i += 1
        if i > 5000:
            break
    return sorted(out)


def set_mode(device: str, mode: Mode, portrait: bool | None = None) -> str:
    """Applies [mode] (width x height as it should look; portrait = taller than wide) after a dry run.
    Returns "ok" or Windows' reason. Nothing changes when the dry run fails."""
    if sys.platform != "win32":
        return "only on Windows"
    import ctypes
    if current_mode(device) is None:
        return "display not found"
    rotated = (mode.height > mode.width) if portrait is None else portrait
    dm = _devmode()
    # Windows lists landscape modes; a portrait display is a landscape mode turned 90 degrees, and
    # with DMDO_90 the width/height fields hold the turned (tall) size.
    dm.dmPelsWidth, dm.dmPelsHeight = mode.width, mode.height
    dm.dmDisplayFrequency = mode.hz
    dm.dmDisplayOrientation = 1 if rotated else 0  # DMDO_90 / DMDO_DEFAULT
    dm.dmFields = DM_PELSWIDTH | DM_PELSHEIGHT | DM_DISPLAYFREQUENCY | DM_DISPLAYORIENTATION
    user32 = ctypes.windll.user32
    test = user32.ChangeDisplaySettingsExW(device, ctypes.byref(dm), None, CDS_TEST, None)
    if test != 0:
        return DISP_CHANGE.get(test, f"error {test}")
    res = user32.ChangeDisplaySettingsExW(device, ctypes.byref(dm), None, CDS_UPDATEREGISTRY, None)
    return DISP_CHANGE.get(res, f"error {res}")
