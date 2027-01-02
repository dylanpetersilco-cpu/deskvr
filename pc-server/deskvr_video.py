"""H.264 video for the DeskVR companion: one independent encoder per Windows display.

Each virtual monitor in the headset opens its own /video stream for its own Windows display
(a real monitor, or a Virtual Display Driver monitor), so three streams are three different
desktops, not one desktop cut up or mirrored.

Wire format (DeskVR video stream v1, mirrored by core/.../net/VideoStream.kt):
  stream header 16 bytes: b"DVRV" | version u8=1 | codec u8 (1=H.264) | width u16 | height u16 | 6 zero bytes
  frame: length u32 | flags u8 | 3 zero bytes | pts_us u64 | H.264 Annex-B access unit
Big-endian. flags: 1 = keyframe, 2 = carries SPS/PPS.
"""
from __future__ import annotations

import struct
import time
from dataclasses import dataclass, field

MAGIC = b"DVRV"
VERSION = 1
CODEC_H264 = 1
FLAG_KEYFRAME = 1
FLAG_CONFIG = 2

# Tried in order; the first one that opens wins. Hardware first (NVIDIA, Intel, AMD, then
# Windows Media Foundation), then libx264 in software. All ship in PyAV's wheels.
ENCODER_ORDER = ["h264_nvenc", "h264_qsv", "h264_amf", "h264_mf", "libx264"]

# Low-latency options per encoder: no B-frames, no lookahead, SPS/PPS repeated on every keyframe
# so a decoder can (re)start at any keyframe.
ENCODER_OPTIONS = {
    "h264_nvenc": {"preset": "p1", "tune": "ull", "zerolatency": "1", "rc": "cbr", "delay": "0",
                   "forced-idr": "1"},
    # forced_idr: without it QSV turns a requested keyframe into a non-IDR I-frame, which a
    # decoder cannot start from (found on an Intel Iris Xe laptop: the phone would never get a picture).
    "h264_qsv": {"preset": "veryfast", "look_ahead": "0", "async_depth": "1", "forced_idr": "1"},
    "h264_amf": {"usage": "ultralowlatency", "quality": "speed", "rc": "cbr"},
    "h264_mf": {"rate_control": "cbr", "scenario": "display_remoting", "hw_encoding": "1"},
    "libx264": {"preset": "ultrafast", "tune": "zerolatency", "x264-params": "repeat-headers=1:keyint=120:min-keyint=30"},
}


def stream_header(width: int, height: int, codec: int = CODEC_H264) -> bytes:
    return MAGIC + struct.pack(">BBHH6x", VERSION, codec, width & 0xFFFF, height & 0xFFFF)


def frame_bytes(payload: bytes, flags: int, pts_us: int) -> bytes:
    return struct.pack(">IB3xQ", len(payload), flags & 0xFF, pts_us & 0xFFFFFFFFFFFFFFFF) + payload


def parse_stream(data: bytes) -> tuple[tuple[int, int, int], list[tuple[int, int, bytes]]]:
    """Parses a complete stream (for tests): ((codec, w, h), [(flags, pts, payload), ...])."""
    if data[:4] != MAGIC:
        raise ValueError("not a DeskVR video stream")
    version, codec, w, h = struct.unpack(">BBHH", data[4:10])
    if version != VERSION:
        raise ValueError(f"version {version}")
    pos, frames = 16, []
    while pos + 16 <= len(data):
        n, flags, pts = struct.unpack(">IB3xQ", data[pos:pos + 16])
        frames.append((flags, pts, data[pos + 16:pos + 16 + n]))
        pos += 16 + n
    return (codec, w, h), frames


def nal_types(annexb: bytes) -> list[int]:
    """NAL unit types in an Annex-B buffer (7 = SPS, 8 = PPS, 5 = IDR slice)."""
    out, i, n = [], 0, len(annexb)
    while i + 3 < n:
        if annexb[i] == 0 and annexb[i + 1] == 0 and (annexb[i + 2] == 1 or (annexb[i + 2] == 0 and i + 3 < n and annexb[i + 3] == 1)):
            start = i + (3 if annexb[i + 2] == 1 else 4)
            if start < n:
                out.append(annexb[start] & 0x1F)
            i = start
        else:
            i += 1
    return out


def even_size(w: int, h: int) -> tuple[int, int]:
    """H.264 with 4:2:0 needs even dimensions."""
    return max(2, w - (w % 2)), max(2, h - (h % 2))


def default_bitrate_kbps(w: int, h: int, fps: int) -> int:
    """About 0.16 bits per pixel per frame: 1920x1080@30 -> ~10 Mbit/s. 0.1 (6 Mbit/s) left small text
    soft on the headset; four streams at this rate are still under 5 MB/s, far below the USB cable's limit."""
    return int(max(2500, min(40000, w * h * fps * 0.16 / 1000)))


@dataclass
class EncoderInfo:
    name: str
    hardware: bool
    errors: dict = field(default_factory=dict)


class H264Encoder:
    """Wraps PyAV. feed(bgra ndarray) -> list of (flags, annexb bytes)."""

    def __init__(self, width: int, height: int, fps: int, bitrate_kbps: int | None = None,
                 order: list[str] | None = None):
        import av  # noqa: F401  (imported here so the pure helpers above work without PyAV)

        self.width, self.height = even_size(width, height)
        self.fps = max(1, int(fps))
        self.bitrate = (bitrate_kbps or default_bitrate_kbps(self.width, self.height, self.fps)) * 1000
        self.ctx = None
        self.info = EncoderInfo("", False)
        self._pts = 0
        self._force_key = True
        for name in order or ENCODER_ORDER:
            try:
                self.ctx = self._open(name)
                self.info = EncoderInfo(name, name != "libx264", self.info.errors)
                break
            except Exception as e:  # encoder missing or no matching GPU
                self.info.errors[name] = str(e)[:160]
        if self.ctx is None:
            raise RuntimeError("No H.264 encoder could be opened: " + repr(self.info.errors))

    def _make(self, name: str):
        import av
        from fractions import Fraction

        ctx = av.CodecContext.create(name, "w")
        ctx.width, ctx.height = self.width, self.height
        ctx.time_base = Fraction(1, self.fps)
        ctx.framerate = Fraction(self.fps, 1)
        ctx.bit_rate = self.bitrate
        ctx.gop_size = self.fps * 4
        ctx.max_b_frames = 0
        fmts = []
        try:
            fmts = [f.name for f in (ctx.codec.video_formats or [])]
        except Exception:
            pass
        ctx.pix_fmt = "nv12" if "nv12" in fmts and name != "libx264" else "yuv420p"
        ctx.options = dict(ENCODER_OPTIONS.get(name, {}))
        ctx.open()
        return ctx

    def _open(self, name: str):
        """Proves the encoder works on this PC with a test frame on a THROWAWAY context, then opens the
        real one. The test frame used to go through the real encoder: hardware encoders (QSV) can hand
        its packet back with the first real frame, so every new stream started with a black keyframe
        (a black flash on the headset each time a stream opened)."""
        import av
        import numpy as np

        probe_ctx = self._make(name)
        try:
            probe = av.VideoFrame.from_ndarray(np.zeros((self.height, self.width, 4), dtype=np.uint8), format="bgra")
            probe = probe.reformat(format=probe_ctx.pix_fmt)
            probe.pts = 0
            probe_ctx.encode(probe)  # a missing GPU fails here
            for _ in probe_ctx.encode(None):
                pass
        finally:
            try:
                probe_ctx.close()
            except Exception:
                pass
        ctx = self._make(name)
        self._pts = 0
        self._force_key = True
        return ctx

    def request_keyframe(self) -> None:
        self._force_key = True

    def encode(self, bgra) -> list[tuple[int, bytes]]:
        import av

        frame = av.VideoFrame.from_ndarray(bgra, format="bgra")
        if frame.width != self.width or frame.height != self.height or frame.format.name != self.ctx.pix_fmt:
            frame = frame.reformat(width=self.width, height=self.height, format=self.ctx.pix_fmt,
                                   interpolation="AREA")
        frame.pts = self._pts
        self._pts += 1
        if self._force_key:
            try:
                frame.pict_type = av.video.frame.PictureType.I
            except Exception:
                try:
                    frame.pict_type = "I"
                except Exception:
                    pass
            self._force_key = False
        out = []
        for pkt in self.ctx.encode(frame):
            data = bytes(pkt)
            head = nal_types(data[:256])
            # Some hardware encoders leave the key flag off an IDR packet; an IDR slice (type 5) is a keyframe.
            flags = FLAG_KEYFRAME if (pkt.is_keyframe or 5 in head) else 0
            if 7 in head:
                flags |= FLAG_CONFIG
            out.append((flags, data))
        return out

    def close(self) -> None:
        """Flushes and frees the encoder now. A hardware encoder (Intel Quick Sync) holds a GPU session
        until it is freed; leaving that to garbage collection kept sessions open after streams closed,
        and the headset reopens streams often (size changes, screens coming back into view)."""
        ctx, self.ctx = self.ctx, None
        if ctx is None:
            return
        try:
            for _ in ctx.encode(None):
                pass
        except Exception:
            pass
        try:
            ctx.close()
        except Exception:
            pass


def now_us() -> int:
    return int(time.time() * 1_000_000)
