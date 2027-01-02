# PyInstaller spec: one-file windowed DeskVR-PC.exe (run build_pc.bat).
# Bundles the vdd\ scripts, the icon and the pinned Virtual Display Driver zip (MIT; fetched and
# SHA-256-checked at build time by `python vdd.py --fetch vdd`), so the app downloads nothing at run time.
import os
from PyInstaller.utils.hooks import collect_all
_vdd_zip = [("vdd/VirtualDisplayDriver-x64.Driver.Only.zip", "vdd")] if os.path.isfile("vdd/VirtualDisplayDriver-x64.Driver.Only.zip") else []
# Hand tracking on the PC: MediaPipe's native library and data, plus the hand model (fetched by CI).
_mp_datas, _mp_bins, _mp_hidden = collect_all("mediapipe")
_hand_model = [("hand_landmarker.task", ".")] if os.path.isfile("hand_landmarker.task") else []
a = Analysis(
    ["server.py"],
    pathex=["."],
    datas=[("vdd/install_vdd.ps1", "vdd"), ("vdd/uninstall_vdd.ps1", "vdd"),
           ("vdd/uninstall_vdd.bat", "vdd"), ("deskvr.ico", ".")] + _vdd_zip + _hand_model + _mp_datas,
    binaries=_mp_bins,
    hiddenimports=["app", "vdd", "deskvr_common", "deskvr_capture", "deskvr_displays", "deskvr_pairing",
                   "deskvr_usb", "deskvr_video", "deskvr_windows", "deskvr_apppage", "deskvr_tls", "dxcam", "av", "numpy",
                   "deskvr_cursor", "deskvr_hands", "deskvr_mirror", "deskvr_mirror_window", "deskvr_headset", "deskvr_modes", "deskvr_perf", "deskvr_os", "psutil",
                   "winrt.windows.media.control",
                   "pystray._win32", "pynput.keyboard._win32", "pynput.mouse._win32",
                   ] + _mp_hidden,
    excludes=["pytest"],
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
