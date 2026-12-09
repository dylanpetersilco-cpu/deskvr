"""Windows smoke test: lists displays the way the companion does, captures the real desktop and
encodes it to H.264, printing timings. Runs in CI on windows-latest; you can also run it yourself:
    .venv\\Scripts\\python.exe tools\\smoke_windows.py
"""
import os
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))

import numpy as np  # noqa: E402

import deskvr_displays as displays  # noqa: E402
import deskvr_video as video  # noqa: E402
import server  # noqa: E402

server.enable_dpi_awareness()
mons = server.list_monitors()
print("Displays:", [(m["width"], m["height"], m.get("name", ""), m.get("virtual")) for m in mons])
print("Windows display info:", displays.windows_displays())
print("Virtual Display Driver:", displays.vdd_status())

import mss  # noqa: E402

with mss.mss() as sct:
    mon = sct.monitors[1]
    w, h = video.even_size(min(mon["width"], 1920), min(mon["height"], 1080))
    enc = video.H264Encoder(w, h, 30)
    print(f"Encoder: {enc.info.name} hardware={enc.info.hardware} tried={list(enc.info.errors)}")
    cap, encs, nbytes = [], [], 0
    for _ in range(60):
        t0 = time.perf_counter()
        shot = sct.grab(mon)
        frame = np.frombuffer(shot.bgra, dtype=np.uint8).reshape(shot.height, shot.width, 4)
        t1 = time.perf_counter()
        for _flags, data in enc.encode(frame):
            nbytes += len(data)
        t2 = time.perf_counter()
        cap.append((t1 - t0) * 1000)
        encs.append((t2 - t1) * 1000)
    cap.sort(), encs.sort()
    print(f"Capture {mon['width']}x{mon['height']}: median {cap[30]:.1f} ms; "
          f"encode to {w}x{h}: median {encs[30]:.1f} ms; {nbytes / 60 / 1024:.1f} KiB/frame")
    assert nbytes > 0, "encoder produced nothing"
import deskvr_capture  # noqa: E402

with mss.mss() as sct:
    cap, why = deskvr_capture.open_capture(sct, sct.monitors[1])
    print(f"Best capture method: {cap.name} {why}")
    t = []
    for _ in range(30):
        t0 = time.perf_counter()
        cap.grab()
        t.append((time.perf_counter() - t0) * 1000)
        time.sleep(0.02)
    cap.close()
    t.sort()
    print(f"{cap.name} capture median {t[15]:.1f} ms")
print("SMOKE OK")
