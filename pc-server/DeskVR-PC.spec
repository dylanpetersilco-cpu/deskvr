# PyInstaller spec: one-file windowed DeskVR-PC.exe (run build_pc.bat).
# Bundles the vdd\ scripts and the icon; no runtime downloads except the optional,
# hash-checked virtual display driver you explicitly confirm.
a = Analysis(
    ["server.py"],
    pathex=["."],
    datas=[("vdd/install_vdd.ps1", "vdd"), ("vdd/uninstall_vdd.ps1", "vdd"),
           ("vdd/uninstall_vdd.bat", "vdd"), ("deskvr.ico", ".")],
    hiddenimports=["app", "capture", "h264", "vdd", "discovery", "deskvr_common",
                   "pystray._win32", "pynput.keyboard._win32", "pynput.mouse._win32",
                   "zeroconf._utils.ipaddress", "zeroconf._handlers.answers"],
    excludes=["numpy", "matplotlib", "pytest"],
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
