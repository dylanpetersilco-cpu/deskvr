# PyInstaller spec: one-file windowed DeskVR-PC.exe (run build_pc.bat).
# Bundles the vdd\ scripts and the icon; no runtime downloads except the optional,
# hash-checked virtual display driver you explicitly confirm.
a = Analysis(
    ["server.py"],
    pathex=["."],
    datas=[("vdd/install_vdd.ps1", "vdd"), ("vdd/uninstall_vdd.ps1", "vdd"),
           ("vdd/uninstall_vdd.bat", "vdd"), ("deskvr.ico", ".")],
    hiddenimports=["app", "vdd", "deskvr_common", "deskvr_capture", "deskvr_displays", "deskvr_pairing",
                   "deskvr_usb", "deskvr_video", "deskvr_windows", "deskvr_apppage", "dxcam", "av", "numpy",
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
