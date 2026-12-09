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


def find_adb() -> str | None:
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

    def run(self) -> None:
        if not self.adb:
            self.log("USB link: adb not found (install Android platform-tools); Wi-Fi still works.")
            return
        flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        while self.running:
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
