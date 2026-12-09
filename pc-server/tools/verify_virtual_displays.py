"""CI only: with Virtual Display Driver installed, checks that the companion sees the virtual
displays, then paints each one a different colour and streams all of them at once over real HTTP
(H.264), checking every stream shows ITS display's colour: independent desktops, not a mirror.
"""
import json
import os
import struct
import sys
import threading
import time
import urllib.request
from http.server import ThreadingHTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))

import av  # noqa: E402

import deskvr_common as common  # noqa: E402
import deskvr_pairing as pairing  # noqa: E402
import server  # noqa: E402

server.enable_dpi_awareness()
mons = server.list_monitors()
for i, m in enumerate(mons, 1):
    print(f"Display {i}: {m['width']}x{m['height']} at ({m['left']},{m['top']}) name={m.get('name')!r} virtual={m.get('virtual')}")
virtual = [i for i, m in enumerate(mons, 1) if m.get("virtual")]
print("Virtual displays:", virtual)
assert len(virtual) >= 3, f"expected 3 virtual displays, found {len(virtual)}"

# Paint each virtual display a solid, different colour with a borderless window.
COLOURS = ["#ff0000", "#00c000", "#0000ff", "#ffff00", "#ff00ff", "#00ffff"]
ready = threading.Event()


labels = []


def painter():
    import tkinter as tk
    root = tk.Tk()
    root.withdraw()
    for k, idx in enumerate(virtual[:3]):
        m = mons[idx - 1]
        w = tk.Toplevel(root)
        w.overrideredirect(True)
        w.geometry(f"{m['width']}x{m['height']}+{m['left']}+{m['top']}")
        w.configure(bg=COLOURS[k])
        w.attributes("-topmost", True)
        # A small ticking counter so the display keeps changing (DXGI only sends changed frames).
        lbl = tk.Label(w, text="0", bg=COLOURS[k], fg="#808080", font=("Arial", 20))
        lbl.place(x=10, y=10)
        labels.append(lbl)

    def tick(n=[0]):  # noqa: B006 - deliberate persistent counter
        n[0] += 1
        for lbl in labels:
            lbl.configure(text=str(n[0]))
        root.after(30, tick)

    tick()
    root.after(1500, ready.set)
    root.mainloop()


threading.Thread(target=painter, daemon=True).start()
ready.wait(15)
time.sleep(1.0)

server.Handler.cfg = common.Config(token="ci-token")
server.Handler.pair = pairing.Pairing()
server.Handler.identity = None  # plain HTTP on loopback for this check
srv = ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
srv.daemon_threads = True
threading.Thread(target=srv.serve_forever, daemon=True).start()
base = f"http://127.0.0.1:{srv.server_address[1]}"
info = json.load(urllib.request.urlopen(f"{base}/monitors?token=ci-token"))
print("Companion /monitors:", json.dumps(info["monitors"]))

results = {}


def watch(idx):
    r = urllib.request.urlopen(f"{base}/video?token=ci-token&monitor={idx}&w=960&h=540&fps=30", timeout=30)
    r.read(16)
    dec = av.CodecContext.create("h264", "r")
    rgb, frames, t0 = None, 0, time.perf_counter()
    while frames < 10:
        head = r.read(16)
        n = struct.unpack(">I", head[:4])[0]
        payload = r.read(n)
        for pkt in dec.parse(payload):
            for fr in dec.decode(pkt):
                rgb = fr.to_ndarray(format="rgb24")
                frames += 1
    r.close()
    results[idx] = (rgb.reshape(-1, 3).mean(axis=0), frames / (time.perf_counter() - t0))


threads = [threading.Thread(target=watch, args=(i,)) for i in virtual[:3]]
for t in threads:
    t.start()
for t in threads:
    t.join(60)

ok = True
for k, idx in enumerate(virtual[:3]):
    mean, fps = results[idx]
    want = [int(COLOURS[k][i:i + 2], 16) for i in (1, 3, 5)]
    match = all(abs(mean[c] - want[c]) < 60 for c in range(3))
    ok &= match
    print(f"Display {idx}: stream mean RGB {mean.round(0).tolist()} expected {want} -> {'OK' if match else 'MISMATCH'}; {fps:.1f} fps while 3 streams ran")
import deskvr_capture  # noqa: E402
import mss  # noqa: E402
with mss.mss() as sct:
    cap, why = deskvr_capture.open_capture(sct, sct.monitors[virtual[0]])
    print(f"Capture method for virtual displays: {cap.name} {why}")
    times = []
    for _ in range(30):
        t0 = time.perf_counter()
        cap.grab()
        times.append((time.perf_counter() - t0) * 1000)
        time.sleep(0.033)
    cap.close()
    times.sort()
    print(f"Capture 1920x1080 median {times[15]:.1f} ms")
assert ok, "a stream did not show its own display"
print("VIRTUAL DISPLAYS OK: 3 independent Windows displays streamed at once")

# Change a virtual display's mode the way the headset's "display" button does, then read it back.
# Safe here: this is a throwaway runner, and only a virtual display is touched.
import urllib.error  # noqa: E402

server.Handler.cfg.display_changes = "virtual"
vidx = virtual[0]
before = json.load(urllib.request.urlopen(f"{base}/display/modes?token=ci-token&monitor={vidx}"))
print(f"Display {vidx} modes before: current {before['current']}, {len(before['resolutions'])} sizes, changeable={before['changeable']}")
try:
    r = json.load(urllib.request.urlopen(f"{base}/display/set?token=ci-token&monitor={vidx}&next=1"))
    time.sleep(2.0)
    after = json.load(urllib.request.urlopen(f"{base}/display/modes?token=ci-token&monitor={vidx}"))
    print(f"Display {vidx}: asked for {r['mode']}, Windows now reports {after['current']}")
    changed = (after["current"]["width"], after["current"]["height"]) == (r["mode"]["width"], r["mode"]["height"])
    print("DISPLAY MODE CHANGE " + ("OK" if changed else "NOT APPLIED"))
    # Portrait: turn the same display 90 degrees, as the headset does for a portrait screen.
    r2 = json.load(urllib.request.urlopen(f"{base}/display/set?token=ci-token&monitor={vidx}&aspect=0.5625"))
    time.sleep(2.0)
    after2 = json.load(urllib.request.urlopen(f"{base}/display/modes?token=ci-token&monitor={vidx}"))
    print(f"Display {vidx}: asked for portrait {r2['mode']}, Windows now reports {after2['current']}")
    print("PORTRAIT " + ("OK" if after2["current"]["height"] > after2["current"]["width"] else "NOT APPLIED"))
except urllib.error.HTTPError as e:
    print(f"Display mode change refused: {e.code} {e.read().decode(errors='replace')}")
