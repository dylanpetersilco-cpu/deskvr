"""Screen capture for one Windows display.

DXGI Desktop Duplication (through dxcam, MIT) is used when available: the GPU copies only when the
display changed, so an idle desktop costs almost nothing and a busy one is much cheaper than GDI.
mss (GDI BitBlt) is the fallback and works everywhere, including in tests with a fake screen.
"""
from __future__ import annotations

import sys
import threading
import time

import numpy as np


class MssCapture:
    name = "gdi"

    def __init__(self, sct, monitor: dict):
        self.sct, self.mon = sct, monitor

    def grab(self):
        """Always returns a BGRA frame (H, W, 4)."""
        shot = self.sct.grab(self.mon)
        return np.frombuffer(shot.bgra, dtype=np.uint8).reshape(shot.height, shot.width, 4)

    def close(self):
        pass


# dxcam keeps one camera per display. Two viewers of the same display share it, so it is
# reference-counted here and released only when the last viewer leaves.
_shared: dict = {}
_shared_lock = threading.Lock()
# Every dxcam call goes through this one lock. Cameras on the same graphics adapter share one D3D11
# device and its immediate context, which is not thread-safe: on Dylan's laptop (Intel graphics) four
# displays opened at once crashed DeskVR-PC with heap corruption (0xc0000374) and left the GPU in
# DXGI_ERROR_DEVICE_REMOVED. Grabs are cheap (the GPU copies only changed displays), so serialising
# them costs little.
_dxgi_lock = threading.RLock()


class DxgiCapture:
    name = "dxgi"

    def __init__(self, monitor: dict):
        import dxcam

        with _dxgi_lock:
            self._open(dxcam, monitor)

    def _open(self, dxcam, monitor: dict):
        factory = dxcam.__dict__["__factory"]
        found = None
        for d, outputs in enumerate(factory.outputs):
            for o, out in enumerate(outputs):
                r = out.desc.DesktopCoordinates
                if (r.left, r.top, r.right - r.left, r.bottom - r.top) == (
                        monitor["left"], monitor["top"], monitor["width"], monitor["height"]):
                    found = (d, o)
        if found is None:
            raise RuntimeError("no DXGI output matches this display")
        self.key = found
        with _shared_lock:
            entry = _shared.get(found)
            if entry is None:
                cam = dxcam.create(device_idx=found[0], output_idx=found[1], output_color="BGRA",
                                   processor_backend="numpy")
                entry = _shared[found] = {"cam": cam, "users": 0, "lock": threading.Lock()}
            entry["users"] += 1
        self.cam, self._lock = entry["cam"], _dxgi_lock
        self.last = None
        # The first grab can return None until the display changes; force a frame.
        for _ in range(20):
            with self._lock:
                self.last = self.cam.grab(new_frame_only=False)
            if self.last is not None:
                break
            time.sleep(0.05)
        if self.last is None:
            self.close()
            raise RuntimeError("DXGI returned no frame")
        self.failed = False
        self._first = True

    def grab(self):
        """Returns a new BGRA frame, or None when the display hasn't changed since the last one.
        The very first call always returns a frame so a new viewer gets a picture straight away."""
        if self._first:
            self._first = False
            return self.last
        with self._lock:
            frame = self.cam.grab()
        if frame is None:
            return None
        self.last = frame
        return frame

    def close(self):
        with _dxgi_lock, _shared_lock:
            entry = _shared.get(self.key)
            if entry is None:
                return
            entry["users"] -= 1
            if entry["users"] > 0:
                return
            del _shared[self.key]
            try:
                entry["cam"].release()
            except Exception:
                pass


class FallbackCapture:
    """DXGI with a safety net: if a grab fails mid-stream (graphics driver reset, display mode change,
    DXGI_ERROR_DEVICE_REMOVED), the stream carries on with GDI instead of ending."""

    def __init__(self, primary, fallback_factory, log=print):
        self.cur, self._fallback_factory, self.log = primary, fallback_factory, log

    @property
    def name(self):
        return self.cur.name

    def grab(self):
        try:
            return self.cur.grab()
        except Exception as e:
            if self.cur.name == "gdi":
                raise
            self.log(f"  DXGI capture failed ({str(e)[:80]}); switching this display to GDI capture")
            try:
                self.cur.close()
            except Exception:
                pass
            self.cur = self._fallback_factory()
            return self.cur.grab()

    def close(self):
        self.cur.close()


def open_capture(sct, monitor: dict, prefer_dxgi: bool = True):
    """Best capture for this display. Returns (capture, reason the faster one wasn't used or '')."""
    if prefer_dxgi and sys.platform == "win32":
        try:
            return FallbackCapture(DxgiCapture(monitor), lambda: MssCapture(sct, monitor)), ""
        except Exception as e:  # dxcam missing, no GPU path, display not found
            return MssCapture(sct, monitor), f"DXGI unavailable ({str(e)[:80]})"
    return MssCapture(sct, monitor), ""
