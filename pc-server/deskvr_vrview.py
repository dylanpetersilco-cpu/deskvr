"""
"Show VR view": what the person in the headset sees, live, in a window on this PC (Dylan, 17 Dec).

The phone draws the same first-person view it records ("Record what you see": one eye's worth, flat
16:9, no lens warp), encodes it as H.264 and sends it over the existing encrypted WebSocket
(wss://<pc>:<control_port>/vrview?token=...). Over the USB cable that is the adb-reversed loopback link.

The phone only encodes while a viewer window is open here: this side tells it {"type": "want", "on": true}
when the first window opens and false when the last one closes, so an unwatched headset costs nothing.

Messages from the phone:
  text   {"type": "hello", "w": 1280, "h": 720}
  binary one H.264 access unit (Annex B). Key frames carry SPS/PPS in front, so a window opened late
         (or after dropped data) starts at the next key frame.
Messages to the phone:
  {"type": "want", "on": bool}  start / stop sending
  {"type": "key"}               send a key frame soon (the decoder lost its place)
"""
from __future__ import annotations

import asyncio
import json
import queue
import threading
import time

# Frames waiting to be decoded. More than this means the PC can't keep up: drop and ask for a key frame.
MAX_QUEUE = 20


class VrViewHub:
    """Shared between the WebSocket thread (phone) and the PC window (Tk thread)."""

    def __init__(self, decode: bool = True):
        self._lock = threading.Lock()
        self._viewers = 0
        self._links = 0
        self._want_key = False
        self._queue: queue.Queue[bytes] = queue.Queue(maxsize=MAX_QUEUE)
        self._image = None
        self._seq = 0
        self._frame_times: list[float] = []
        self.size = (0, 0)
        self.last_frame_at = 0.0
        self.errors = 0
        if decode:
            threading.Thread(target=self._decode_loop, name="deskvr-vrview-decode", daemon=True).start()

    # ------------------------------------------------------------------ viewers (PC window)

    def open_viewer(self) -> None:
        with self._lock:
            self._viewers += 1
            self._want_key = True

    def close_viewer(self) -> None:
        with self._lock:
            self._viewers = max(0, self._viewers - 1)

    @property
    def want(self) -> bool:
        with self._lock:
            return self._viewers > 0

    @property
    def headset_connected(self) -> bool:
        with self._lock:
            return self._links > 0

    def latest(self):
        """(sequence number, PIL image or None). The number changes whenever a new picture arrives."""
        with self._lock:
            return self._seq, self._image

    def fps(self) -> float:
        now = time.monotonic()
        with self._lock:
            self._frame_times = [t for t in self._frame_times if now - t < 2.0]
            return len(self._frame_times) / 2.0

    def status(self) -> str:
        if not self.headset_connected:
            return "Waiting for the headset: plug the phone in and start VR in DeskVR."
        if self.last_frame_at == 0.0 or time.monotonic() - self.last_frame_at > 3.0:
            return "Headset connected. Waiting for its picture…"
        w, h = self.size
        return f"Live from the headset · {w}×{h} · {self.fps():.0f} fps"

    # ------------------------------------------------------------------ phone link (WebSocket thread)

    def link_opened(self) -> None:
        with self._lock:
            self._links += 1

    def link_closed(self) -> None:
        with self._lock:
            self._links = max(0, self._links - 1)

    def take_key_request(self) -> bool:
        with self._lock:
            k, self._want_key = self._want_key, False
            return k

    def request_key(self) -> None:
        with self._lock:
            self._want_key = True

    def push(self, data: bytes) -> None:
        """One encoded picture from the phone. Dropped (and a key frame asked for) when the PC falls behind."""
        if not self.want:
            return
        try:
            self._queue.put_nowait(data)
        except queue.Full:
            self._drain()
            self.request_key()

    def _drain(self) -> None:
        try:
            while True:
                self._queue.get_nowait()
        except queue.Empty:
            pass

    # ------------------------------------------------------------------ decoding (own thread)

    def _decode_loop(self) -> None:
        import av
        codec = av.CodecContext.create("h264", "r")
        while True:
            data = self._queue.get()
            try:
                for frame in self.decode(codec, data):
                    self._set_image(frame.to_image())
            except Exception:  # noqa: BLE001 - corrupt data: start again at the next key frame
                self.errors += 1
                codec = av.CodecContext.create("h264", "r")
                self.request_key()

    @staticmethod
    def decode(codec, data: bytes):
        frames = []
        for packet in codec.parse(data):
            frames.extend(codec.decode(packet))
        # The parser holds the last access unit back until the next one starts; flush it so the picture
        # shows now, not one frame late.
        for packet in codec.parse(b""):
            frames.extend(codec.decode(packet))
        return frames

    def _set_image(self, img) -> None:
        now = time.monotonic()
        with self._lock:
            self._image = img
            self._seq += 1
            self.size = img.size
            self.last_frame_at = now
            self._frame_times.append(now)
            if len(self._frame_times) > 240:
                del self._frame_times[:120]


async def serve_connection(ws, hub: VrViewHub, poll_s: float = 0.2) -> None:
    """One headset on /vrview: tell it when someone is watching, take its pictures."""
    hub.link_opened()
    sent = None

    async def tell():
        nonlocal sent
        while True:
            want = hub.want
            if want != sent:
                await ws.send(json.dumps({"type": "want", "on": want}))
                sent = want
            if want and hub.take_key_request():
                await ws.send(json.dumps({"type": "key"}))
            await asyncio.sleep(poll_s)

    task = asyncio.create_task(tell())
    try:
        async for msg in ws:
            if isinstance(msg, (bytes, bytearray)):
                hub.push(bytes(msg))
            else:
                try:
                    o = json.loads(msg)
                except ValueError:
                    continue
                if o.get("type") == "hello":
                    print(f"VR view: headset sends {o.get('w')}x{o.get('h')}")
    finally:
        task.cancel()
        hub.link_closed()
