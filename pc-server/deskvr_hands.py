"""Hand tracking on the PC, so the phone stays a thin client.

The phone sends small camera pictures (JPEG, about 320 x 240) over the encrypted link; this PC runs
MediaPipe's hand landmarker (Apache-2.0) on them and answers with the 21 points of each hand, in the
picture's own 0..1 coordinates. The phone then does exactly what it does with its own results
(rotation, left/right, smoothing). If anything here is missing, the phone uses its own model.

Wire format on the WebSocket path /hands:
  PC -> phone, first:  {"type": "ready", "model": "..."} or {"type": "unavailable", "reason": "..."}
  phone -> PC (binary): 8-byte big-endian frame id, then the JPEG
  PC -> phone (text):   {"type": "hands", "id": N, "ms": inference ms,
                         "hands": [{"label": "Left"|"Right", "score": s, "lm": [x0, y0, z0, ... x20, y20, z20]}]}
"""
from __future__ import annotations

import io
import os
import struct
import sys
import threading
import time
import urllib.request

MODEL_NAME = "hand_landmarker.task"
MODEL_URL = "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/latest/hand_landmarker.task"
FRAME_HEADER = struct.Struct(">q")
# Largest picture accepted from the phone (bytes). 320x240 JPEGs are ~10-20 KB.
MAX_FRAME_BYTES = 400_000


def model_candidates(app_dir: str) -> list[str]:
    out = []
    if os.environ.get("DESKVR_HAND_MODEL"):
        out.append(os.environ["DESKVR_HAND_MODEL"])
    base = getattr(sys, "_MEIPASS", None)  # inside DeskVR-PC.exe
    if base:
        out.append(os.path.join(base, MODEL_NAME))
    out.append(os.path.join(app_dir, MODEL_NAME))
    out.append(os.path.join(os.environ.get("LOCALAPPDATA") or os.path.expanduser("~"), "DeskVR", MODEL_NAME))
    return out


def find_model(app_dir: str) -> str | None:
    for p in model_candidates(app_dir):
        if p and os.path.isfile(p) and os.path.getsize(p) > 1_000_000:
            return p
    return None


def download_model(app_dir: str, log=print) -> str | None:
    """Fetches the free hand model once (about 7.8 MB) into the per-user DeskVR folder."""
    dest = model_candidates(app_dir)[-1]
    try:
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        log("Hands: downloading the hand model (7.8 MB, once)…")
        tmp = dest + ".part"
        with urllib.request.urlopen(MODEL_URL, timeout=60) as r, open(tmp, "wb") as f:
            f.write(r.read())
        os.replace(tmp, dest)
        return dest
    except Exception as e:  # noqa: BLE001
        log(f"Hands: could not download the hand model: {e}")
        return None


def parse_frame(data: bytes) -> tuple[int, bytes]:
    if len(data) <= FRAME_HEADER.size or len(data) > MAX_FRAME_BYTES + FRAME_HEADER.size:
        raise ValueError("bad hand frame size")
    (fid,) = FRAME_HEADER.unpack_from(data)
    return fid, data[FRAME_HEADER.size:]


def pack_frame(fid: int, jpeg: bytes) -> bytes:
    return FRAME_HEADER.pack(fid) + jpeg


def result_message(fid: int, ms: float, hands: list[dict]) -> dict:
    return {"type": "hands", "id": fid, "ms": round(ms, 1), "hands": hands}


class HandModel:
    """One MediaPipe hand landmarker in VIDEO mode (tracks between frames, so most frames skip the
    palm detector). One per headset connection: VIDEO mode needs its own increasing timestamps."""

    def __init__(self, model_path: str):
        from mediapipe.tasks.python import BaseOptions, vision

        opts = vision.HandLandmarkerOptions(
            base_options=BaseOptions(model_asset_path=model_path),
            running_mode=vision.RunningMode.VIDEO,
            num_hands=2,
            min_hand_detection_confidence=0.5,
            min_hand_presence_confidence=0.5,
            min_tracking_confidence=0.5,
        )
        self._lm = vision.HandLandmarker.create_from_options(opts)
        self._last_ts = 0
        # detect() runs on a worker thread; closing the model while it runs can crash MediaPipe natively
        # (the phone disconnecting mid-picture). The lock makes close() wait for that picture.
        self._lock = threading.Lock()
        self._closed = False

    def detect(self, jpeg: bytes) -> tuple[list[dict], float]:
        import mediapipe as mp
        import numpy as np
        from PIL import Image

        t0 = time.perf_counter()
        img = np.ascontiguousarray(np.asarray(Image.open(io.BytesIO(jpeg)).convert("RGB")))
        with self._lock:
            if self._closed:
                return [], 0.0
            ts = max(int(time.monotonic() * 1000), self._last_ts + 1)
            self._last_ts = ts
            r = self._lm.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB, data=img), ts)
        hands = []
        for i, pts in enumerate(r.hand_landmarks):
            if len(pts) < 21:
                continue
            cat = r.handedness[i][0] if i < len(r.handedness) and r.handedness[i] else None
            lm = []
            for p in pts[:21]:
                lm += [round(float(p.x), 5), round(float(p.y), 5), round(float(p.z), 5)]
            hands.append({"label": cat.category_name if cat else "Right",
                          "score": round(float(cat.score), 3) if cat else 1.0, "lm": lm})
        return hands, (time.perf_counter() - t0) * 1000

    def close(self) -> None:
        with self._lock:
            if self._closed:
                return
            self._closed = True
            try:
                self._lm.close()
            except Exception:  # noqa: BLE001
                pass


class HandService:
    """Checks once whether this PC can track hands, and makes a model per connection."""

    def __init__(self, app_dir: str, enabled: bool = True, log=print):
        self.app_dir, self.enabled, self.log = app_dir, enabled, log
        self._checked = False
        self._check_lock = threading.Lock()
        self.model_path: str | None = None
        self.reason = ""

    def available(self) -> bool:
        # The check runs once at start-up on its own thread (it may download the model). A headset that
        # connects meanwhile waits for it here: it used to be told "unavailable" with no reason.
        with self._check_lock:
            return self._check()

    def _check(self) -> bool:
        if self._checked:
            return self.model_path is not None
        self._checked = True
        if not self.enabled:
            self.reason = "turned off in the PC's config.json (hands_on_pc)"
            return False
        try:
            import mediapipe  # noqa: F401
            from mediapipe.tasks.python import vision  # noqa: F401
        except Exception as e:  # noqa: BLE001
            self.reason = f"mediapipe not installed ({str(e)[:80]})"
            return False
        self.model_path = find_model(self.app_dir) or download_model(self.app_dir, self.log)
        if not self.model_path:
            self.reason = "hand model missing"
            return False
        return True

    def new_model(self) -> HandModel:
        assert self.model_path
        return HandModel(self.model_path)


async def serve_connection(ws, service: HandService) -> None:
    """Runs one /hands WebSocket: answers each picture with the hands found, newest picture first."""
    import asyncio
    import json

    if not await asyncio.get_running_loop().run_in_executor(None, service.available):
        await ws.send(json.dumps({"type": "unavailable", "reason": service.reason}))
        return
    loop = asyncio.get_running_loop()
    try:
        model = await loop.run_in_executor(None, service.new_model)
    except Exception as e:  # noqa: BLE001
        await ws.send(json.dumps({"type": "unavailable", "reason": f"model failed to start: {e}"}))
        return
    await ws.send(json.dumps({"type": "ready", "model": os.path.basename(service.model_path or "")}))
    latest: list[tuple[int, bytes] | None] = [None]
    wake = asyncio.Event()

    async def reader():
        async for raw in ws:
            if isinstance(raw, (bytes, bytearray)):
                try:
                    latest[0] = parse_frame(bytes(raw))  # an older unprocessed picture is simply replaced
                    wake.set()
                except ValueError:
                    pass

    async def worker():
        while True:
            await wake.wait()
            wake.clear()
            item, latest[0] = latest[0], None
            if item is None:
                continue
            fid, jpeg = item
            try:
                hands, ms = await loop.run_in_executor(None, model.detect, jpeg)
            except Exception as e:  # noqa: BLE001  a broken picture must not end tracking
                service.log(f"Hands: frame skipped: {e}")
                continue
            try:
                await ws.send(json.dumps(result_message(fid, ms, hands)))
            except Exception as e:  # noqa: BLE001  phone left while a result was on its way
                if type(e).__name__ in ("ConnectionClosedError", "ConnectionClosedOK", "ConnectionClosed"):
                    return
                raise

    rd = asyncio.ensure_future(reader())
    wk = asyncio.ensure_future(worker())
    try:
        await rd
    except Exception as e:  # noqa: BLE001  cable pulled, phone app closed: the link just ends
        if type(e).__name__ not in ("ConnectionClosedError", "ConnectionClosedOK", "ConnectionClosed"):
            raise
    finally:
        wk.cancel()
        # Collect the worker's end, so a real error in it is logged here (not lost as "Task exception was
        # never retrieved") and a cancelled or disconnected worker is quiet.
        try:
            await wk
        except asyncio.CancelledError:
            pass
        except Exception as e:  # noqa: BLE001
            service.log(f"Hands: worker stopped: {e}")
        # Off the event loop: close() waits for a picture still being looked at.
        await loop.run_in_executor(None, model.close)
