# PyInstaller spec: one-file windowed DeskVR-PC.exe (run build_pc.bat).
# Bundles the vdd\ scripts, the icon and the pinned Virtual Display Driver zip (MIT; fetched and
# SHA-256-checked at build time by `python vdd.py --fetch vdd`), so the app downloads nothing at run time.
import os
_vdd_zip = [("vdd/VirtualDisplayDriver-x64.Driver.Only.zip", "vdd")] if os.path.isfile("vdd/VirtualDisplayDriver-x64.Driver.Only.zip") else []
a = Analysis(
    ["server.py"],
    pathex=["."],
    datas=[("vdd/install_vdd.ps1", "vdd"), ("vdd/uninstall_vdd.ps1", "vdd"),
           ("vdd/uninstall_vdd.bat", "vdd"), ("deskvr.ico", ".")] + _vdd_zip,
    hiddenimports=["app", "vdd", "deskvr_common", "deskvr_capture", "deskvr_displays", "deskvr_pairing",
                   "deskvr_usb", "deskvr_video", "deskvr_windows", "deskvr_apppage", "deskvr_tls", "dxcam", "av", "numpy",
                   "pystray._win32", "pynput.keyboard._win32", "pynput.mouse._win32",
                   ],
    excludes=["matplotlib", "pytest"],
    noarchive=False,
)
pyz = PYZ(a.pure)
exe = EXE(
    pyz, a.scripts, a.binaries, a.datas, [],
    name="DeskVR-PC",
    console=False,
    icon="deskvr.ico",
    upx=False,
    version="version_info.txt",
)
