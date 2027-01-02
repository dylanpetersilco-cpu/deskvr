"""
Mirror: watch on this PC what the person in the headset sees (Dylan, 17 Dec 2026).

The phone draws its first-person view (the same single view "Record what you see" uses: from between
the eyes, no lens distortion, 16:9) into a hardware H.264 encoder and sends the encoded pictures over the
encrypted WebSocket /mirror on the control port, which already reaches this PC over the USB cable. This
PC decodes them with PyAV (FFmpeg) and the "Show VR view" window shows them. No sound.

The phone only encodes while someone watches: this PC tells it {"type": "watch", "on": true/false}, so
an open link with the window closed costs the phone nothing. Like casting from a standalone headset.
"""
from __future__ import annotations

import asyncio
import json
import threading
import time
from concurrent.futures import ThreadPoolExecutor

# What the PC asks the phone for. 720p30 at 5 Mbit/s is sharp on a laptop screen and easy over the cable
# and the phone's encoder, next to the headset's own drawing.
MIRROR_WIDTH = 1280
MIRROR_HEIGHT = 720
MIRROR_FPS = 30
MIRROR_KBPS = 5000
# Largest single message the phone may send (one encoded picture). A 720p key frame is ~50-200 KB.
MAX_MESSAGE = 1 << 20
# A new key frame is asked for at most this often after a picture fails to decode.
KEY_REQUEST_GAP_S = 1.0


class MirrorHub:
    """Shared between the WebSocket (asyncio thread), the decoder thread and the window (Tk thread)."""

    def __init__(self, decoder_factory=None):
        self._lock = threading.Lock()
        self._watchers = 0
        self._phones = 0
        self._frame = None  # newest picture: numpy array, height x width x 3, RGB
        self._seq = 0
        self._frame_times: list[float] = []
        self._connected_seq = 0  # goes up each time a headset connects (the window opens once per connection)
        self._decoder_factory = decoder_factory or _pyav_decoder
        self._decoder = None
        self._need_key = False
        self._last_key_request = 0.0
        self._executor = ThreadPoolExecutor(max_workers=1, thread_name_prefix="deskvr-mirror-decode")
        self.last_error = ""
        self._window_request: bool | None = None  # the headset asked to open (True) / close (False) the window

    # ------------------------------------------------------------------ window side

    def request_window(self, open_: bool) -> None:
        """The headset asked for the window ("Jarvis, show my view on the PC"). Any thread."""
        with self._lock:
            self._window_request = bool(open_)

    def take_window_request(self) -> bool | None:
        """The last open/close request from the headset, once (Tk thread); None when there is none."""
        with self._lock:
            r, self._window_request = self._window_request, None
            return r

    def watch(self, on: bool) -> None:
        """The window opened (True) or closed (False). The phone encodes while at least one watches."""
        with self._lock:
            self._watchers = max(0, self._watchers + (1 if on else -1))
            if not self.watching:
                self._frame = None

    @property
    def watching(self) -> bool:
        return self._watchers > 0

    @property
    def phone_connected(self) -> bool:
        return self._phones > 0

    @property
    def connection_number(self) -> int:
        return self._connected_seq

    def latest(self):
        """(sequence number, picture or None). The number changes whenever a new picture arrived."""
        with self._lock:
            return self._seq, self._frame

    def fps(self) -> float:
        now = time.monotonic()
        with self._lock:
            recent = [t for t in self._frame_times if now - t <= 2.0]
        return len(recent) / 2.0

    def seconds_since_picture(self) -> float | None:
        with self._lock:
            return (time.monotonic() - self._frame_times[-1]) if self._frame_times else None

    # ------------------------------------------------------------------ phone side

    def phone_joined(self) -> None:
        with self._lock:
            self._phones += 1
            self._connected_seq += 1
            self._decoder = None
            self._need_key = False

    def phone_left(self) -> None:
        with self._lock:
            self._phones = max(0, self._phones - 1)
            self._decoder = None
            self._frame = None

    def take_key_request(self) -> bool:
        """True once after a picture failed to decode (the phone should send a key frame)."""
        with self._lock:
            if self._need_key and time.monotonic() - self._last_key_request >= KEY_REQUEST_GAP_S:
                self._need_key = False
                self._last_key_request = time.monotonic()
                return True
            return False

    def reset_decoder(self) -> None:
        """A new encoder on the phone (it starts again with its settings and a key frame)."""
        with self._lock:
            self._decoder = None

    def feed(self, data: bytes) -> int:
        """Decodes one message of H.264 (Annex B). Runs on the decoder thread. Returns pictures decoded."""
        if not self.watching:
            return 0
        with self._lock:
            if self._decoder is None:
                self._decoder = self._decoder_factory()
            dec = self._decoder
        try:
            pictures = dec(data)
        except Exception as e:  # noqa: BLE001 - a broken picture: wait for the next key frame
            self.last_error = str(e)
            with self._lock:
                self._need_key = True
            return 0
        if not pictures:
            return 0
        now = time.monotonic()
        with self._lock:
            if self.watching:
                self._frame = pictures[-1]
                self._seq += 1
                self._frame_times = [t for t in self._frame_times if now - t <= 2.0] + [now] * len(pictures)
        return len(pictures)

    async def decode(self, data: bytes) -> int:
        """Decodes off the asyncio loop, in order (one decoder thread), so hand tracking isn't held up."""
        return await asyncio.get_running_loop().run_in_executor(self._executor, self.feed, data)


def _pyav_decoder():
    """H.264 decoder: bytes in (any split), RGB numpy pictures out."""
    import av

    codec = av.CodecContext.create("h264", "r")
    # Show each picture as soon as it is decoded (no frame reordering delay; the phone sends no B-frames).
    try:
        codec.flags |= getattr(av.codec.context.Flags, "low_delay", 0)
    except Exception:  # noqa: BLE001 - older PyAV: fine without it
        pass

    def decode(data: bytes):
        # Each message is one whole picture (or the encoder's SPS/PPS), so it goes straight in as a packet:
        # a parser would hold every picture back until the next one arrived (a frame of delay).
        return [frame.to_ndarray(format="rgb24") for frame in codec.decode(av.Packet(data))]

    return decode


def fit(src_w: int, src_h: int, box_w: int, box_h: int) -> tuple[int, int]:
    """Largest size of a src_w x src_h picture that fits the box without changing its shape."""
    if src_w <= 0 or src_h <= 0 or box_w <= 0 or box_h <= 0:
        return 0, 0
    scale = min(box_w / src_w, box_h / src_h)
    return max(1, int(src_w * scale)), max(1, int(src_h * scale))


def status_text(phone_connected: bool, has_picture: bool, fps: float, stale_s: float | None) -> str:
    """The line under the picture."""
    if not phone_connected:
        return "Waiting for the headset: start DeskVR on the phone (cable plugged in or paired)."
    if not has_picture:
        return "Headset connected. Waiting for its first picture…"
    if stale_s is not None and stale_s > 2.0:
        return "Picture paused: the headset is not drawing (screen off, or DeskVR in the background)."
    return f"Live from the headset · {fps:.0f} pictures a second · double-click for full screen"


HUB = MirrorHub()


def watch_message(on: bool) -> str:
    """What the PC tells the phone: start (with the picture it wants) or stop sending its view."""
    if not on:
        return json.dumps({"type": "watch", "on": False})
    return json.dumps({"type": "watch", "on": True, "width": MIRROR_WIDTH, "height": MIRROR_HEIGHT,
                       "fps": MIRROR_FPS, "kbps": MIRROR_KBPS})


def handle_text(text, hub: MirrorHub = HUB) -> None:
    """Text from the phone: {"type": "window", "open": true/false} asks for the window. Others need no answer."""
    try:
        o = json.loads(text)
    except (TypeError, ValueError):
        return
    if isinstance(o, dict) and o.get("type") == "window":
        hub.request_window(bool(o.get("open")))


async def serve_connection(ws, hub: MirrorHub = HUB, poll_s: float = 0.2) -> None:
    """One headset's /mirror link: tells it when to send, decodes what it sends."""
    hub.phone_joined()
    sent_state: bool | None = None

    async def tell_once():
        nonlocal sent_state
        want = hub.watching
        if want != sent_state:
            await ws.send(watch_message(want))
            if want:
                hub.reset_decoder()
            sent_state = want
        if want and hub.take_key_request():
            await ws.send(json.dumps({"type": "key"}))

    async def tell():
        while True:
            try:
                await tell_once()
            except Exception:  # noqa: BLE001 - the link closed; the reader below ends too
                return
            await asyncio.sleep(poll_s)

    teller = asyncio.ensure_future(tell())
    try:
        async for msg in ws:
            if isinstance(msg, (bytes, bytearray)):
                await hub.decode(bytes(msg))
            else:
                handle_text(msg, hub)
    finally:
        teller.cancel()
        hub.phone_left()
