"""
Optional virtual monitors via the open-source Virtual Display Driver (IddCx).

Safety rules (from the DeskVR spec, enforced here):
  * Never installs silently. plan() returns exactly what will be installed: the file, its source URL,
    license and SHA-256. The GUI shows that text and needs ONE explicit "Install" click, then Windows
    shows its normal UAC prompt.
  * The download is verified against the pinned SHA-256 before anything runs; a mismatch stops.
  * Remove button + uninstall_vdd.ps1 / uninstall_vdd.bat remove the device, driver package and settings.
"""
from __future__ import annotations

import hashlib
import os
import subprocess
import sys
import tempfile
import urllib.request

# Pinned release. Verified in this build: size 189381 bytes, SHA-256 below (DeskVR PASS2_DECISIONS).
VDD = {
    "name": "Virtual Display Driver (driver only, x64)",
    "version": "26.12.3",
    "url": "https://github.com/VirtualDrivers/Virtual-Display-Driver/releases/download/26.12.3/"
           "VirtualDisplayDriver-x64.Driver.Only.zip",
    "sha256": "9238068c6288e05445381e7bfb111d71e1a554d44f5f9293d5156d181c83c066",
    "size": 189381,
    "license": "MIT License (Copyright (c) 2024 Virtual Display)",
    "license_url": "https://github.com/VirtualDrivers/Virtual-Display-Driver/blob/master/LICENSE",
    "project_url": "https://github.com/VirtualDrivers/Virtual-Display-Driver",
    "files": ["MttVDD.inf", "MttVDD.dll", "MttVDD.cat (Microsoft-signed catalog)", "vdd_settings.xml"],
    "hardware_id": "Root\\MttVDD",
    "settings_dir": "C:\\VirtualDisplayDriver",
}

HERE = os.path.dirname(os.path.abspath(__file__))


def script_dir() -> str:
    """Folder holding install_vdd.ps1 (next to the code, or inside the PyInstaller bundle)."""
    base = getattr(sys, "_MEIPASS", HERE)
    return os.path.join(base, "vdd")


def plan(count: int) -> str:
    """Exactly what 'Add virtual monitors' will do. Shown to you before anything happens."""
    files = "\n".join(f"      - {f}" for f in VDD["files"])
    return (
        f"DeskVR will install: {VDD['name']} version {VDD['version']}\n"
        f"  Source:   {VDD['url']}\n"
        f"  Project:  {VDD['project_url']}\n"
        f"  License:  {VDD['license']}  ({VDD['license_url']})\n"
        f"  SHA-256:  {VDD['sha256']}\n"
        f"  Size:     {VDD['size']} bytes (checked before install; any mismatch stops)\n"
        f"  Copy:     {'included in DeskVR-PC (nothing is downloaded)' if bundled_zip() else 'downloaded from the source above'}\n"
        f"  Files:\n{files}\n"
        f"  It adds a display adapter with hardware id {VDD['hardware_id']} and {count} virtual monitor(s),\n"
        f"  and writes settings to {VDD['settings_dir']}.\n"
        f"  Windows will ask for administrator permission (UAC).\n"
        f"  To undo: 'Remove virtual monitors' in DeskVR-PC, or run vdd\\uninstall_vdd.bat."
    )


def sha256_of(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def verify(path: str) -> bool:
    return os.path.getsize(path) == VDD["size"] and sha256_of(path) == VDD["sha256"]


def download(dest_dir: str | None = None) -> str:
    """Downloads the pinned zip and verifies it. Raises if the hash does not match."""
    dest_dir = dest_dir or tempfile.mkdtemp(prefix="deskvr-vdd-")
    path = os.path.join(dest_dir, "VirtualDisplayDriver-x64.Driver.Only.zip")
    req = urllib.request.Request(VDD["url"], headers={"User-Agent": "DeskVR-PC"})
    with urllib.request.urlopen(req, timeout=60) as r, open(path, "wb") as f:  # noqa: S310 - fixed https URL
        f.write(r.read(VDD["size"] + 1))
    if not verify(path):
        os.remove(path)
        raise RuntimeError("Downloaded file does not match the pinned SHA-256. Nothing was installed.")
    return path


def is_installed() -> bool:
    if sys.platform != "win32":
        return False
    try:
        out = subprocess.run(
            ["powershell", "-NoProfile", "-Command",
             "(Get-PnpDevice -ErrorAction SilentlyContinue | Where-Object { $_.HardwareID -contains 'Root\\MttVDD' })"
             " | Measure-Object | Select-Object -ExpandProperty Count"],
            capture_output=True, text=True, timeout=20, creationflags=_no_window())
        return out.stdout.strip() not in ("", "0")
    except Exception:  # noqa: BLE001
        return False


def _no_window() -> int:
    return 0x08000000 if sys.platform == "win32" else 0  # CREATE_NO_WINDOW


def _run_elevated(script: str, args: str) -> int:
    """Runs a PowerShell script with the normal UAC prompt and waits. Returns its exit code."""
    import ctypes
    from ctypes import wintypes

    class SHELLEXECUTEINFOW(ctypes.Structure):  # noqa: N801
        _fields_ = [("cbSize", wintypes.DWORD), ("fMask", ctypes.c_ulong), ("hwnd", wintypes.HWND),
                    ("lpVerb", wintypes.LPCWSTR), ("lpFile", wintypes.LPCWSTR),
                    ("lpParameters", wintypes.LPCWSTR), ("lpDirectory", wintypes.LPCWSTR),
                    ("nShow", ctypes.c_int), ("hInstApp", wintypes.HINSTANCE), ("lpIDList", ctypes.c_void_p),
                    ("lpClass", wintypes.LPCWSTR), ("hkeyClass", wintypes.HKEY), ("dwHotKey", wintypes.DWORD),
                    ("hIcon", wintypes.HANDLE), ("hProcess", wintypes.HANDLE)]

    sei = SHELLEXECUTEINFOW()
    sei.cbSize = ctypes.sizeof(sei)
    sei.fMask = 0x00000040  # SEE_MASK_NOCLOSEPROCESS
    sei.lpVerb = "runas"
    sei.lpFile = "powershell.exe"
    sei.lpParameters = f'-NoProfile -ExecutionPolicy Bypass -File "{script}" {args}'
    sei.nShow = 0
    if not ctypes.windll.shell32.ShellExecuteExW(ctypes.byref(sei)):
        return -1  # you said No to UAC
    ctypes.windll.kernel32.WaitForSingleObject(sei.hProcess, 180_000)
    code = wintypes.DWORD()
    ctypes.windll.kernel32.GetExitCodeProcess(sei.hProcess, ctypes.byref(code))
    ctypes.windll.kernel32.CloseHandle(sei.hProcess)
    return int(code.value)


BUNDLED_NAME = "VirtualDisplayDriver-x64.Driver.Only.zip"


def bundled_zip() -> str | None:
    """The pinned zip shipped inside DeskVR-PC.exe (fetched and hash-checked at BUILD time), if present."""
    path = os.path.join(script_dir(), BUNDLED_NAME)
    return path if os.path.isfile(path) and verify(path) else None


def fetch_for_build(dest_dir: str) -> str:
    """Build step (tools/fetch_vdd.py, CI): downloads the pinned zip next to the scripts and checks it."""
    return download(dest_dir)


def install(count: int, confirmed: bool) -> str:
    """Installs after your explicit confirmation. Returns a message for the window."""
    if not confirmed:
        raise PermissionError("Not confirmed: DeskVR never installs a driver without your OK.")
    if sys.platform != "win32":
        return "Virtual monitors need Windows 10 or 11."
    count = max(1, min(int(count), 8))
    # The exe carries the pinned, hash-checked zip, so normally nothing is downloaded at run time.
    # A source checkout without it downloads the same pinned file and checks the same SHA-256.
    zip_path = bundled_zip() or download()
    script = os.path.join(script_dir(), "install_vdd.ps1")
    code = _run_elevated(script, f'-Zip "{zip_path}" -Count {count} -Sha256 {VDD["sha256"]}')
    if code == -1:
        return "Cancelled at the Windows permission prompt. Nothing was installed."
    if code != 0:
        return "Install failed. Details: %TEMP%\\deskvr-vdd-install.log. Nothing else was changed."
    return f"Added {count} virtual monitor(s). They appear in Windows Display settings in a few seconds."


def uninstall() -> str:
    if sys.platform != "win32":
        return "Nothing to remove on this system."
    code = _run_elevated(os.path.join(script_dir(), "uninstall_vdd.ps1"), "")
    if code == -1:
        return "Cancelled at the Windows permission prompt."
    return "Virtual monitors removed." if code == 0 else "Remove finished with errors; run vdd\\uninstall_vdd.bat."


if __name__ == "__main__":
    # Build helper: `python vdd.py --fetch vdd` puts the pinned, hash-checked zip into vdd\ for PyInstaller.
    if len(sys.argv) == 3 and sys.argv[1] == "--fetch":
        print("Fetched and verified:", fetch_for_build(sys.argv[2]))
    else:
        print(plan(3))
