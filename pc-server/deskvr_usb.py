"""USB cable link: forwards the headset's localhost ports to this PC through adb.

The Galaxy S23's USB-C port cannot take video IN (DisplayPort alt mode is output only), so the
cable is used as a data link instead, the same way scrcpy and FOLD do it: `adb reverse` makes
127.0.0.1:<port> on the phone reach this PC's <port>. In the headset choose Connection: USB cable.
Needs USB debugging on the phone and adb (Android platform-tools) on the PC.
"""
from __future__ import annotations

import os
import shutil
import subprocess
import threading
import time


PLATFORM_TOOLS_URL = "https://dl.google.com/android/repository/platform-tools-latest-windows.zip"
PLATFORM_TOOLS_TERMS = "https://developer.android.com/studio/releases/platform-tools"


def deskvr_tools_dir() -> str:
    """Where "Get USB tools" puts Google's platform-tools (per user, no admin)."""
    return os.path.join(os.environ.get("LOCALAPPDATA") or os.path.expanduser("~"), "DeskVR", "platform-tools")


def find_adb() -> str | None:
    own = os.path.join(deskvr_tools_dir(), "adb.exe" if os.name == "nt" else "adb")
    if os.path.isfile(own):
        return own
    found = shutil.which("adb")
    if found:
        return found
    for base in (os.environ.get("LOCALAPPDATA", ""), os.environ.get("ANDROID_HOME", ""), os.environ.get("ANDROID_SDK_ROOT", "")):
        for cand in (os.path.join(base, "Android", "Sdk", "platform-tools", "adb.exe"),
                     os.path.join(base, "platform-tools", "adb.exe")):
            if base and os.path.exists(cand):
                return cand
    return None


def parse_devices(output: str) -> list[str]:
    """Serials of authorised devices from `adb devices` output."""
    out = []
    for line in output.splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            out.append(parts[0])
    return out


def parse_reverse_list(output: str) -> set[tuple[str, int]]:
    """{(serial, remote port)} from `adb reverse --list` lines like 'SERIAL tcp:8765 tcp:8765'."""
    found = set()
    for line in output.splitlines():
        parts = line.split()
        if len(parts) >= 3 and parts[1].startswith("tcp:"):
            try:
                found.add((parts[0], int(parts[1][4:])))
            except ValueError:
                pass
    return found


def reverse_ports(output: str) -> set[int]:
    """Phone ports already forwarded, from `adb -s SERIAL reverse --list`. The first column is not
    always the serial (a Galaxy S23 over USB reports 'UsbFfs'), so it is ignored here."""
    return {port for _, port in parse_reverse_list(output)}


def extract_platform_tools(zip_path: str, dest_dir: str) -> str:
    """Unpacks Google's platform-tools zip so adb.exe ends up directly in dest_dir. Returns adb's path.
    Only regular files under platform-tools/ are written (no paths outside dest_dir)."""
    import zipfile

    os.makedirs(dest_dir, exist_ok=True)
    real_dest = os.path.realpath(dest_dir)
    with zipfile.ZipFile(zip_path) as z:
        for info in z.infolist():
            name = info.filename.replace("\\", "/")
            if info.is_dir() or not name.startswith("platform-tools/"):
                continue
            rel = name[len("platform-tools/"):]
            target = os.path.realpath(os.path.join(dest_dir, rel))
            if not target.startswith(real_dest + os.sep):
                continue
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with z.open(info) as src, open(target, "wb") as out:
                out.write(src.read())
    adb = os.path.join(dest_dir, "adb.exe" if os.name == "nt" else "adb")
    if not os.path.isfile(adb):
        raise RuntimeError("the download did not contain adb")
    return adb


def download_platform_tools(dest_dir: str | None = None, url: str = PLATFORM_TOOLS_URL, log=print) -> str:
    """Downloads Google's free Android platform-tools (adb, about 7 MB) for the USB cable link.
    Only called when you press "Get USB tools" in the DeskVR window. Returns adb's path."""
    import tempfile
    import urllib.request

    dest_dir = dest_dir or deskvr_tools_dir()
    log("USB link: downloading Android platform-tools from Google…")
    fd, tmp = tempfile.mkstemp(suffix=".zip")
    os.close(fd)
    try:
        with urllib.request.urlopen(url, timeout=120) as r, open(tmp, "wb") as f:
            f.write(r.read())
        adb = extract_platform_tools(tmp, dest_dir)
    finally:
        try:
            os.remove(tmp)
        except OSError:
            pass
    log(f"USB link: adb ready at {adb}")
    return adb


class UsbLink(threading.Thread):
    """Keeps `adb reverse` set up for every connected phone, re-adding it after replugging."""

    def __init__(self, ports: list[int], interval_s: float = 3.0, log=print):
        super().__init__(daemon=True, name="deskvr-usb")
        self.ports = ports
        self.interval = interval_s
        self.log = log
        self.adb = find_adb()
        self.devices: list[str] = []
        self.running = True

    @property
    def status(self) -> str:
        """One line for the DeskVR window."""
        if not self.adb:
            return "USB tools (adb) not installed yet: press Get USB tools."
        if not self.devices:
            return ("No phone on the cable yet. Plug it in with a data USB-C cable, turn on USB debugging, "
                    "and tap Allow on the phone.")
        return f"Phone connected by cable ({', '.join(self.devices)}): the headset uses the cable."

    def run(self) -> None:
        flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        warned = False
        while self.running:
            if not self.adb:
                # "Get USB tools" may install adb while DeskVR runs: look again every few seconds.
                self.adb = find_adb()
                if not self.adb:
                    if not warned:
                        self.log("USB link: adb not found. Press Get USB tools in the DeskVR window.")
                        warned = True
                    time.sleep(self.interval)
                    continue
            try:
                devs = parse_devices(subprocess.run([self.adb, "devices"], capture_output=True, text=True,
                                                    timeout=10, creationflags=flags).stdout)
                if devs != self.devices:
                    self.log("USB link: phones connected: " + (", ".join(devs) if devs else "none"))
                    self.devices = devs
                for serial in devs:
                    have = reverse_ports(subprocess.run([self.adb, "-s", serial, "reverse", "--list"],
                                                        capture_output=True, text=True, timeout=10,
                                                        creationflags=flags).stdout)
                    for port in self.ports:
                        if port not in have:
                            r = subprocess.run([self.adb, "-s", serial, "reverse", f"tcp:{port}", f"tcp:{port}"],
                                               capture_output=True, text=True, timeout=10, creationflags=flags)
                            if r.returncode == 0:
                                self.log(f"USB link: phone {serial} -> this PC port {port}")
            except Exception as e:  # adb hiccups must never stop the companion
                self.log(f"USB link: {e}")
            time.sleep(self.interval)
