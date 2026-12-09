"""
H.264 encoding for DeskVR streams, using PyAV (FFmpeg).

Encoder order: NVIDIA NVENC, Intel Quick Sync, AMD AMF, then x264 in software. The first one that
actually opens on this PC wins (a listed encoder can still fail without the right GPU/driver).
Output is Annex-B with SPS/PPS repeated on every keyframe, low-latency settings, no B-frames.
If nothing works, the server offers MJPEG only and the phone uses that.
"""
from __future__ import annotations

import threading
from fractions import Fraction

HW_ENCODERS = ("h264_nvenc", "h264_qsv", "h264_amf")
SW_ENCODER = "libx264"

_probe_lock = threading.Lock()
_probe_result: str | None | bool = False  # False = not probed yet


def _options(name: str) -> dict:
    if name == "h264_nvenc":
        return {"preset": "p1", "tune": "ll", "zerolatency": "1", "rc": "cbr", "delay": "0"}
    if name == "h264_qsv":
        return {"preset": "veryfast", "async_depth": "1", "look_ahead": "0"}
    if name == "h264_amf":
        return {"usage": "ultralowlatency", "quality": "speed", "rc": "cbr"}
    return {"preset": "ultrafast", "tune": "zerolatency", "x264-params": "repeat-headers=1:keyint=60:bframes=0"}


class H264Encoder:
    """Encodes PIL RGB images to H.264 access units (Annex-B bytes)."""

    def __init__(self, name: str, width: int, height: int, fps: int, bitrate_kbps: int):
        import av
        self.name = name
        self.width, self.height, self.fps = width, height, fps
        self.ctx = av.CodecContext.create(name, "w")
        self.ctx.width, self.ctx.height = width, height
        self.ctx.pix_fmt = "nv12" if name in ("h264_qsv",) else "yuv420p"
        self.ctx.time_base = Fraction(1, fps)
        self.ctx.framerate = Fraction(fps, 1)
        self.ctx.bit_rate = int(bitrate_kbps) * 1000
        self.ctx.gop_size = fps * 2
        self.ctx.max_b_frames = 0
        self.ctx.options = _options(name)
        # Global headers off: SPS/PPS go in-band so a phone can join mid-stream.
        self.ctx.open()
        self.frames = 0
        self._force_key = True

    def request_keyframe(self) -> None:
        self._force_key = True

    def encode(self, img) -> list[bytes]:
        import av
        if img.size != (self.width, self.height):
            img = img.resize((self.width, self.height))
        frame = av.VideoFrame.from_image(img).reformat(format=self.ctx.pix_fmt)
        frame.pts = self.frames
        if self._force_key:
            frame.pict_type = av.video.frame.PictureType.I
            self._force_key = False
        self.frames += 1
        return [bytes(p) for p in self.ctx.encode(frame)]

    def close(self) -> None:
        try:
            for _ in self.ctx.encode(None):
                pass
        except Exception:  # noqa: BLE001 - flushing a broken encoder is not worth crashing for
            pass


def probe(force: bool = False) -> str | None:
    """Name of the first encoder that opens and encodes a test frame on this PC, or None."""
    global _probe_result
    with _probe_lock:
        if _probe_result is not False and not force:
            return _probe_result  # type: ignore[return-value]
        _probe_result = None
        try:
            from PIL import Image
            test = Image.new("RGB", (256, 144), (40, 80, 120))
        except Exception:  # noqa: BLE001
            return None
        for name in HW_ENCODERS + (SW_ENCODER,):
            try:
                enc = H264Encoder(name, 256, 144, 30, 1000)
                out = []
                for _ in range(3):
                    out += enc.encode(test)
                enc.close()
                if name == SW_ENCODER or out:
                    _probe_result = name
                    break
            except Exception:  # noqa: BLE001 - try the next encoder
                continue
        return _probe_result


def available() -> bool:
    return probe() is not None
