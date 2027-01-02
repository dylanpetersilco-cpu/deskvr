"""
"Show VR view" window: the headset's live view on this PC (see deskvr_mirror.py).

Opens from the DeskVR window's "Show VR view" button or the tray (or by itself when a headset connects,
if that box is ticked). Resizable; the picture keeps its 16:9 shape.
Double-click or F11 for full screen, Esc to leave it. Closing the window tells the phone to stop sending.
"""
from __future__ import annotations

import tkinter as tk

import deskvr_mirror as mirror

BG, FG, MUTED = "#000000", "#e9edf5", "#9aa3b2"
REFRESH_MS = 15


class MirrorWindow:
    def __init__(self, root: tk.Misc, hub: mirror.MirrorHub = mirror.HUB, on_close=None):
        self.hub = hub
        self.on_close = on_close
        self.win = tk.Toplevel(root)
        self.win.title("DeskVR: VR view")
        self.win.configure(bg=BG)
        self.win.geometry("1000x600")
        self.win.minsize(320, 200)
        self.win.protocol("WM_DELETE_WINDOW", self.close)
        self.picture = tk.Label(self.win, bg=BG, fg=MUTED, font=("Segoe UI", 12),
                                text="Waiting for the headset…")
        self.picture.pack(fill="both", expand=True)
        self.status = tk.Label(self.win, bg=BG, fg=MUTED, font=("Segoe UI", 9), anchor="w")
        self.status.pack(fill="x", padx=8, pady=(0, 4))
        for w in (self.win, self.picture):
            w.bind("<Double-Button-1>", lambda _e: self.toggle_full())
        self.win.bind("<F11>", lambda _e: self.toggle_full())
        self.win.bind("<Escape>", lambda _e: self.set_full(False))
        self._full = False
        self._shown_seq = -1
        self._photo = None
        self._ticks = 0
        self.open = True
        hub.watch(True)
        self._tick()

    def toggle_full(self):
        self.set_full(not self._full)

    def set_full(self, on: bool):
        self._full = on
        self.win.attributes("-fullscreen", on)
        if on:
            self.status.pack_forget()
        else:
            self.status.pack(fill="x", padx=8, pady=(0, 4))

    def lift(self):
        self.win.deiconify()
        self.win.lift()

    def close(self):
        if not self.open:
            return
        self.open = False
        self.hub.watch(False)
        try:
            self.win.destroy()
        finally:
            if self.on_close:
                self.on_close()

    def _tick(self):
        if not self.open:
            return
        seq, frame = self.hub.latest()
        if frame is not None and seq != self._shown_seq:
            self._shown_seq = seq
            self._show(frame)
        elif frame is None and self._photo is not None:
            self._photo = None
            self.picture.configure(image="", text="Waiting for the headset…")
        self._ticks += 1
        if self._ticks % 20 == 0 or self._shown_seq < 0:
            self.status.configure(text=mirror.status_text(self.hub.phone_connected, frame is not None, self.hub.fps(),
                                                   self.hub.seconds_since_picture()))
        self.win.after(REFRESH_MS, self._tick)

    def _show(self, frame):
        from PIL import Image, ImageTk

        h, w = frame.shape[:2]
        bw, bh = mirror.fit(w, h, self.picture.winfo_width(), self.picture.winfo_height())
        if bw < 2 or bh < 2:
            return
        img = Image.fromarray(frame)
        if (bw, bh) != (w, h):
            img = img.resize((bw, bh), Image.BILINEAR)
        self._photo = ImageTk.PhotoImage(img)
        self.picture.configure(image=self._photo, text="")
