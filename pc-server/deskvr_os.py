"""What Home in the headset shows of this PC: its programs with their icons, its files, and what is playing.

Every request here needs the pairing token, and "Allow mouse and keyboard control" must be ticked: starting
programs, opening files and pressing play are control of the PC. Files are limited to your own folders below.
"""
from __future__ import annotations

import ctypes
import io
import os
import sys
import threading

# ---------------------------------------------------------------- programs

_icons: dict[tuple[str, int], bytes | None] = {}
_icons_lock = threading.Lock()
ICON_PX = 160
THUMB_PX = 320


def app_list(apps: list[dict]) -> list[dict]:
    """Start-menu programs as the headset lists them: id, name. Entries that open a web page or a document
    (an uninstaller's help link) are left out."""
    out, seen = [], set()
    for a in apps:
        app_id, name = str(a.get("AppID") or ""), str(a.get("Name") or "").strip()
        if not app_id or not name or app_id in seen or "://" in app_id:
            continue
        if app_id.lower().endswith((".txt", ".htm", ".html", ".url", ".pdf", ".chm", ".rtf")):
            continue
        seen.add(app_id)
        out.append({"id": app_id, "name": name[:80]})
    return sorted(out, key=lambda a: a["name"].lower())


def app_by_id(app_id: str, apps: list[dict]) -> dict | None:
    """The PC's own entry for an id the headset sent back: an id that isn't in the Start menu is never used."""
    return next((a for a in apps if str(a.get("AppID") or "") == app_id), None) if app_id else None


def app_icon(app_id: str) -> bytes | None:
    """The program's own icon as PNG, or None. Remembered while DeskVR runs."""
    return _shell_png("shell:AppsFolder\\" + app_id, ICON_PX, icon=True)


def _shell_png(name: str, px: int, icon: bool) -> bytes | None:
    key = (name, px)
    with _icons_lock:
        if key in _icons:
            return _icons[key]
    try:
        png = _shell_image(name, px, icon)
    except Exception:  # noqa: BLE001
        png = None
    if icon:
        with _icons_lock:
            if len(_icons) > 600:
                _icons.clear()
            _icons[key] = png
    return png


class _GUID(ctypes.Structure):
    _fields_ = [("a", ctypes.c_uint32), ("b", ctypes.c_uint16), ("c", ctypes.c_uint16), ("d", ctypes.c_ubyte * 8)]


class _SIZE(ctypes.Structure):
    _fields_ = [("cx", ctypes.c_long), ("cy", ctypes.c_long)]


class _BITMAPINFOHEADER(ctypes.Structure):
    _fields_ = [("size", ctypes.c_uint32), ("w", ctypes.c_int32), ("h", ctypes.c_int32), ("planes", ctypes.c_uint16),
                ("bits", ctypes.c_uint16), ("compression", ctypes.c_uint32), ("image", ctypes.c_uint32),
                ("xppm", ctypes.c_int32), ("yppm", ctypes.c_int32), ("used", ctypes.c_uint32), ("important", ctypes.c_uint32)]


class _BITMAP(ctypes.Structure):
    _fields_ = [("type", ctypes.c_long), ("w", ctypes.c_long), ("h", ctypes.c_long), ("stride", ctypes.c_long),
                ("planes", ctypes.c_ushort), ("bpp", ctypes.c_ushort), ("bits", ctypes.c_void_p)]


# IShellItemImageFactory {bcc18b79-ba16-442f-80c4-8a59c30c463b}
_IID_IMAGE_FACTORY = _GUID(0xBCC18B79, 0xBA16, 0x442F, (ctypes.c_ubyte * 8)(0x80, 0xC4, 0x8A, 0x59, 0xC3, 0x0C, 0x46, 0x3B))
_SIIGBF_BIGGERSIZEOK = 0x1
_SIIGBF_ICONONLY = 0x4


def _shell_image(name: str, px: int, icon: bool) -> bytes | None:
    """The picture Explorer shows for a shell item (a Start-menu program or a file), as PNG with see-through corners."""
    if sys.platform != "win32":
        return None
    from PIL import Image

    ole32, shell32, gdi32, user32 = ctypes.windll.ole32, ctypes.windll.shell32, ctypes.windll.gdi32, ctypes.windll.user32
    com = ole32.CoInitializeEx(None, 0x2)  # this thread, apartment-threaded; undone below
    factory, bitmap = ctypes.c_void_p(), ctypes.c_void_p()
    try:
        make = shell32.SHCreateItemFromParsingName
        make.argtypes = [ctypes.c_wchar_p, ctypes.c_void_p, ctypes.POINTER(_GUID), ctypes.POINTER(ctypes.c_void_p)]
        make.restype = ctypes.c_long
        if make(name, None, ctypes.byref(_IID_IMAGE_FACTORY), ctypes.byref(factory)) < 0 or not factory:
            return None
        vtable = ctypes.cast(factory, ctypes.POINTER(ctypes.POINTER(ctypes.c_void_p))).contents
        get_image = ctypes.WINFUNCTYPE(ctypes.c_long, ctypes.c_void_p, _SIZE, ctypes.c_int, ctypes.POINTER(ctypes.c_void_p))(vtable[3])
        flags = _SIIGBF_BIGGERSIZEOK | (_SIIGBF_ICONONLY if icon else 0)
        if get_image(factory, _SIZE(px, px), flags, ctypes.byref(bitmap)) < 0 or not bitmap:
            return None
        gdi32.GetObjectW.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p]
        info = _BITMAP()
        if not gdi32.GetObjectW(bitmap, ctypes.sizeof(info), ctypes.byref(info)) or not 0 < info.w <= 4096 or not 0 < abs(info.h) <= 4096:
            return None
        w, h = info.w, abs(info.h)
        head = _BITMAPINFOHEADER(ctypes.sizeof(_BITMAPINFOHEADER), w, -h, 1, 32, 0, 0, 0, 0, 0, 0)
        raw = ctypes.create_string_buffer(w * h * 4)
        user32.GetDC.restype = ctypes.c_void_p
        user32.GetDC.argtypes = [ctypes.c_void_p]
        user32.ReleaseDC.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
        gdi32.GetDIBits.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint, ctypes.c_uint, ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint]
        dc = user32.GetDC(None)
        try:
            if gdi32.GetDIBits(dc, bitmap, 0, h, raw, ctypes.byref(head), 0) != h:
                return None
        finally:
            user32.ReleaseDC(None, dc)
        return bgra_png(raw.raw, w, h, px, Image)
    finally:
        if bitmap:
            gdi32.DeleteObject.argtypes = [ctypes.c_void_p]
            gdi32.DeleteObject(bitmap)
        if factory:
            vtable = ctypes.cast(factory, ctypes.POINTER(ctypes.POINTER(ctypes.c_void_p))).contents
            ctypes.WINFUNCTYPE(ctypes.c_ulong, ctypes.c_void_p)(vtable[2])(factory)  # Release
        if com >= 0:
            ole32.CoUninitialize()


def bgra_png(raw: bytes, w: int, h: int, px: int, image_mod=None) -> bytes:
    """Windows' picture (blue-green-red-alpha, colours already multiplied by alpha) as a PNG at most `px` wide or high."""
    if image_mod is None:
        from PIL import Image as image_mod
    import numpy as np

    a = np.frombuffer(raw, dtype=np.uint8).reshape(h, w, 4)
    alpha = a[:, :, 3]
    rgba = np.empty_like(a)
    if not alpha.any():
        # Pictures without transparency (photo thumbnails) come with alpha 0 everywhere: they are solid.
        rgba[:, :, :3], rgba[:, :, 3] = a[:, :, 2::-1], 255
    else:
        scale = np.maximum(alpha, 1).astype(np.uint16)[:, :, None]
        rgba[:, :, :3] = np.minimum(a[:, :, 2::-1].astype(np.uint16) * 255 // scale, 255)
        rgba[:, :, 3] = alpha
    img = image_mod.fromarray(rgba, "RGBA")
    img.thumbnail((px, px))
    out = io.BytesIO()
    img.save(out, "PNG")
    return out.getvalue()


# ---------------------------------------------------------------- files

FOLDERS = ("Desktop", "Documents", "Downloads", "Pictures", "Videos", "Music")
_FOLDER_IDS = {  # Windows' own ids: a folder moved to OneDrive or another drive is still found
    "Desktop": "B4BFCC3A-DB2C-424C-B029-7FE99A87C641", "Documents": "FDD39AD0-238F-46AF-ADB4-6C85480369C7",
    "Downloads": "374DE290-123F-4565-9164-39C4925E467B", "Pictures": "33E28130-4E1E-4676-835A-98395C3BC3BB",
    "Videos": "18989B1D-99B5-455B-841C-AB7C74E4DDFC", "Music": "4BD8D571-6D19-48D3-BE97-422220080E43",
}
MAX_ENTRIES = 2000
# Only these kinds of file open from the headset. Anything that runs (programs, scripts, shortcuts, installers) isn't
# here, so a headset request can never start one.
OPENABLE = frozenset("""
jpg jpeg png webp heic heif gif bmp tif tiff mp4 m4v mkv webm mov avi 3gp wmv mp3 m4a flac wav ogg aac opus wma
pdf txt md csv rtf doc docx xls xlsx ppt pptx odt ods odp epub
""".split())


def known_folders() -> dict[str, str]:
    """Your own folders on this PC, by name."""
    found = {}
    for name in FOLDERS:
        path = _known_folder(_FOLDER_IDS[name]) or os.path.join(os.path.expanduser("~"), name)
        if os.path.isdir(path):
            found[name] = os.path.realpath(path)
    return found


def _known_folder(guid: str) -> str | None:
    if sys.platform != "win32":
        return None
    try:
        import uuid
        g = _GUID.from_buffer_copy(uuid.UUID(guid).bytes_le)
        out = ctypes.c_wchar_p()
        get = ctypes.windll.shell32.SHGetKnownFolderPath
        get.argtypes = [ctypes.POINTER(_GUID), ctypes.c_uint32, ctypes.c_void_p, ctypes.POINTER(ctypes.c_wchar_p)]
        if get(ctypes.byref(g), 0, None, ctypes.byref(out)) != 0:
            return None
        path = out.value
        ctypes.windll.ole32.CoTaskMemFree(out)
        return path
    except Exception:  # noqa: BLE001
        return None


def resolve(path: str, folders: dict[str, str]) -> str | None:
    """"Pictures/Trip/a.jpg" as a real path, or None when it isn't inside one of your folders. Links and ".." are
    followed first, so nothing can point outside them; hidden parts (starting with a dot) are refused."""
    parts = [p for p in path.replace("\\", "/").split("/") if p]
    if not parts or parts[0] not in folders or "\0" in path or any(p.startswith(".") or ":" in p for p in parts):
        return None
    root = folders[parts[0]]
    full = os.path.realpath(os.path.join(root, *parts[1:]))
    try:
        inside = os.path.commonpath([os.path.normcase(full), os.path.normcase(root)]) == os.path.normcase(root)
    except ValueError:  # another drive
        return None
    return full if inside else None


def _hidden(entry: os.DirEntry) -> bool:
    if entry.name.startswith((".", "~$")) or entry.name.lower() in ("desktop.ini", "thumbs.db"):
        return True
    try:
        return bool(getattr(entry.stat(follow_symlinks=False), "st_file_attributes", 0) & 0x6)  # hidden, system
    except OSError:
        return True


def list_files(path: str, folders: dict[str, str]) -> list[dict] | None:
    """What is in a folder ("" = your folders themselves), or None when there is no such folder."""
    if not path.strip("/\\"):
        return [{"name": n, "path": n, "folder": True} for n in FOLDERS if n in folders]
    full = resolve(path, folders)
    if full is None or not os.path.isdir(full):
        return None
    base = path.replace("\\", "/").strip("/")
    out = []
    try:
        with os.scandir(full) as entries:
            for e in entries:
                if _hidden(e):
                    continue
                folder = e.is_dir()
                if not folder and extension(e.name) not in OPENABLE:
                    continue
                out.append({"name": e.name, "path": f"{base}/{e.name}", "folder": folder})
                if len(out) >= MAX_ENTRIES:
                    break
    except OSError:
        return None
    return out


def extension(name: str) -> str:
    return os.path.splitext(name)[1].lstrip(".").lower()


def thumbnail(path: str, folders: dict[str, str]) -> bytes | None:
    """The small picture Explorer shows for a file, as PNG."""
    full = resolve(path, folders)
    if full is None or not os.path.isfile(full) or extension(full) not in OPENABLE:
        return None
    return _shell_png(full, THUMB_PX, icon=False)


def openable(path: str, folders: dict[str, str]) -> str | None:
    """The real path of a file the headset may open, or None."""
    full = resolve(path, folders)
    return full if full and os.path.isfile(full) and extension(full) in OPENABLE else None


# ---------------------------------------------------------------- now playing

MEDIA_ACTIONS = ("toggle", "next", "previous")


def _run_async(make):
    import asyncio
    return asyncio.run(asyncio.wait_for(make(), 3.0))


def now_playing() -> dict | None:
    """What Windows shows in its media controls (Spotify, a YouTube tab, ...), or None when nothing is playing."""
    if sys.platform != "win32":
        return None
    try:
        return _run_async(_now_playing)
    except Exception:  # noqa: BLE001
        return None


async def _session():
    from winrt.windows.media.control import GlobalSystemMediaTransportControlsSessionManager as Manager
    return (await Manager.request_async()).get_current_session()


async def _now_playing() -> dict | None:
    from winrt.windows.media.control import GlobalSystemMediaTransportControlsSessionPlaybackStatus as Status
    s = await _session()
    if s is None:
        return None
    props = await s.try_get_media_properties_async()
    if not props.title:
        return None
    return {"title": props.title[:120], "artist": (props.artist or "")[:120], "app": app_label(s.source_app_user_model_id or ""),
            "playing": s.get_playback_info().playback_status == Status.PLAYING}


def media_action(action: str) -> bool:
    """Play/pause, next or previous on whatever Windows' media controls show."""
    if action not in MEDIA_ACTIONS or sys.platform != "win32":
        return False

    async def act():
        s = await _session()
        if s is None:
            return False
        if action == "toggle":
            return await s.try_toggle_play_pause_async()
        return await (s.try_skip_next_async() if action == "next" else s.try_skip_previous_async())
    try:
        return bool(_run_async(act))
    except Exception:  # noqa: BLE001
        return False


def app_label(app_id: str) -> str:
    """"Spotify.exe" or "SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify" as "Spotify"."""
    name = app_id.rsplit("!", 1)[-1] if "!" in app_id else app_id.replace("\\", "/").rsplit("/", 1)[-1]
    if name.lower().endswith(".exe"):
        name = name[:-4]
    return name[:1].upper() + name[1:40]
