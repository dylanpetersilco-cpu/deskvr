"""
DeskVR-PC window and tray icon (tkinter + pystray).

Shows: status, the pairing QR code, which monitors/windows are shared, mouse/keyboard control
(OFF by default), Add/Remove virtual monitors, Start with Windows (OFF by default), "Show VR view" (the
headset's live view in a window of its own) and Quit.
Closing the window hides it to the tray; Quit stops streaming.
"""
from __future__ import annotations

import os
import sys
import threading
import tkinter as tk
import webbrowser
from tkinter import messagebox, ttk

import deskvr_common as common
import deskvr_mirror as mirror
import deskvr_mirror_window as mirror_window
import server
import vdd

BG, CARD, FG, MUTED, ACCENT = "#0d0f14", "#171a22", "#e9edf5", "#9aa3b2", "#4f8cff"
RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"


def qr_image(text: str, box: int = 6):
    import qrcode
    q = qrcode.QRCode(border=2, box_size=box, error_correction=qrcode.constants.ERROR_CORRECT_M)
    q.add_data(text)
    q.make(fit=True)
    return q.make_image(fill_color="black", back_color="white").get_image().convert("RGB")


def set_start_with_windows(on: bool) -> None:
    """Adds/removes DeskVR-PC under HKCU\\...\\Run (only for your user, no admin)."""
    if sys.platform != "win32":
        return
    import winreg
    exe = sys.executable if getattr(sys, "frozen", False) else f'"{sys.executable}" "{os.path.abspath(__file__)}"'
    with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY, 0, winreg.KEY_SET_VALUE) as k:
        if on:
            winreg.SetValueEx(k, "DeskVR", 0, winreg.REG_SZ, f'"{exe}"' if getattr(sys, "frozen", False) else exe)
        else:
            try:
                winreg.DeleteValue(k, "DeskVR")
            except FileNotFoundError:
                pass


class App:
    def __init__(self, srv):
        self.srv = srv
        self.root = tk.Tk()
        self.root.title("DeskVR")
        self.root.configure(bg=BG)
        self.root.geometry("520x1040")
        self.root.protocol("WM_DELETE_WINDOW", self.hide)
        style = ttk.Style(self.root)
        style.theme_use("clam")
        style.configure(".", background=BG, foreground=FG, fieldbackground=CARD)
        style.configure("TCheckbutton", background=BG, foreground=FG)
        style.configure("TButton", background=CARD, foreground=FG, padding=8)
        style.map("TButton", background=[("active", ACCENT)])
        self.tray = None
        self.mirror_win = None
        # The headset connection the mirror window last opened for (it opens once per connection).
        self._mirror_opened_for = 0
        self._build()

    # ------------------------------------------------------------------ layout

    def _label(self, parent, text, size=11, color=FG, bold=False):
        return tk.Label(parent, text=text, bg=parent["bg"], fg=color, justify="left", anchor="w",
                        font=("Segoe UI", size, "bold" if bold else "normal"), wraplength=480)

    def _build(self):
        r = self.root
        self._label(r, "DeskVR", 18, bold=True).pack(fill="x", padx=16, pady=(14, 0))
        self.status = self._label(r, "Starting…", 10, MUTED)
        self.status.pack(fill="x", padx=16)

        card = tk.Frame(r, bg=CARD)
        card.pack(fill="x", padx=16, pady=10)
        self._label(card, "Pair your phone", 12, bold=True).pack(fill="x", padx=12, pady=(10, 0))
        self._label(card, "In DeskVR on the phone: Settings > Pair with PC > scan this code.", 10, MUTED).pack(
            fill="x", padx=12)
        self.qr = tk.Label(card, bg=CARD)
        self.qr.pack(pady=8)
        self.addr = self._label(card, "", 10, MUTED)
        self.addr.pack(fill="x", padx=12, pady=(0, 10))
        row0 = tk.Frame(card, bg=CARD)
        row0.pack(pady=(0, 10))
        ttk.Button(row0, text="New pairing code", command=self.new_code).pack(side="left", padx=4)
        ttk.Button(row0, text="Get the phone app (QR page)", command=self.open_app_page).pack(side="left", padx=4)

        cable = tk.Frame(r, bg=CARD)
        cable.pack(fill="x", padx=16, pady=(0, 10))
        self._label(cable, "USB-C cable (default connection)", 12, bold=True).pack(fill="x", padx=12, pady=(10, 0))
        self.usb_status = self._label(cable, "Checking…", 10, MUTED)
        self.usb_status.pack(fill="x", padx=12)
        self.usb_btn = ttk.Button(cable, text="Get USB tools (adb) from Google", command=self.get_usb_tools)
        self.usb_btn.pack(anchor="w", padx=12, pady=(4, 10))
        self.hands_status = self._label(cable, "", 10, MUTED)
        self.hands_status.pack(fill="x", padx=12, pady=(0, 10))

        watch = tk.Frame(r, bg=CARD)
        watch.pack(fill="x", padx=16, pady=(0, 10))
        self._label(watch, "VR view (what the headset sees)", 12, bold=True).pack(fill="x", padx=12, pady=(10, 0))
        self.mirror_status = self._label(watch, "", 10, MUTED)
        self.mirror_status.pack(fill="x", padx=12)
        wrow = tk.Frame(watch, bg=CARD)
        wrow.pack(fill="x", padx=12, pady=(4, 10))
        ttk.Button(wrow, text="Show VR view", command=self.open_mirror).pack(side="left")
        self.mirror_auto_var = tk.BooleanVar(value=self.srv.cfg.mirror_auto_open)
        ttk.Checkbutton(wrow, text="Open by itself when the headset connects", variable=self.mirror_auto_var,
                        command=self.save_mirror_auto).pack(side="left", padx=10)

        share = tk.Frame(r, bg=BG)
        share.pack(fill="x", padx=16)
        self._label(share, "What the phone can show", 12, bold=True).pack(fill="x")
        self.mon_frame = tk.Frame(share, bg=BG)
        self.mon_frame.pack(fill="x")
        self.win_var = tk.BooleanVar(value=self.srv.cfg.share_windows)
        ttk.Checkbutton(share, text="Single app windows (no driver needed)", variable=self.win_var,
                        command=self.save_sharing).pack(anchor="w")
        self.ctl_var = tk.BooleanVar(value=self.srv.cfg.allow_control)
        ttk.Checkbutton(share, text="Allow mouse and keyboard control from VR (off by default)",
                        variable=self.ctl_var, command=self.toggle_control).pack(anchor="w", pady=(6, 0))

        vm = tk.Frame(r, bg=BG)
        vm.pack(fill="x", padx=16, pady=10)
        self._label(vm, "Extra virtual monitors (optional)", 12, bold=True).pack(fill="x")
        row = tk.Frame(vm, bg=BG)
        row.pack(fill="x", pady=4)
        self._label(row, "How many:", 10).pack(side="left")
        self.vm_count = tk.Spinbox(row, from_=1, to=common.MAX_VIRTUAL_MONITORS, width=4,
                                   bg=CARD, fg=FG, buttonbackground=CARD)
        self.vm_count.delete(0, "end")
        self.vm_count.insert(0, str(self.srv.cfg.virtual_monitors))
        self.vm_count.pack(side="left", padx=6)
        ttk.Button(row, text="Add virtual monitors", command=self.add_virtual).pack(side="left", padx=6)
        ttk.Button(vm, text="Remove virtual monitors", command=self.remove_virtual).pack(anchor="w")

        bottom = tk.Frame(r, bg=BG)
        bottom.pack(fill="x", padx=16, pady=10)
        self.sw_var = tk.BooleanVar(value=self.srv.cfg.start_with_windows)
        ttk.Checkbutton(bottom, text="Start with Windows", variable=self.sw_var,
                        command=self.toggle_startup).pack(anchor="w")
        ttk.Button(bottom, text="Quit DeskVR", command=self.quit).pack(anchor="e", pady=8)
        self._label(r, "Only use DeskVR on a network you trust: anyone with the pairing code can see your "
                       "shared screens.", 9, MUTED).pack(fill="x", padx=16, pady=(0, 10))

    # ------------------------------------------------------------------ state

    def refresh_static(self):
        img = qr_image(self.srv.pairing_uri())
        from PIL import ImageTk
        self._qr_img = ImageTk.PhotoImage(img)
        self.qr.configure(image=self._qr_img)
        self.addr.configure(text=f"Or use Find my PC in the headset and type the code {self.srv.pair.code} "
                                 f"(valid 10 minutes). Address {self.srv.hosts[0]}  port {self.srv.cfg.port}.\n"
                                 + (f"Encrypted link. Security check code: {self.srv.identity.check_code} "
                                    "(the headset shows the same after pairing)." if self.srv.identity else
                                    f"Encryption unavailable: {self.srv.tls_error}"))
        for w in self.mon_frame.winfo_children():
            w.destroy()
        self.mon_vars = {}
        try:
            mons = server.list_monitors()
        except Exception:  # noqa: BLE001
            mons = []
        for i, m in enumerate(mons, start=1):
            v = tk.BooleanVar(value=i not in self.srv.cfg.disabled_monitors)
            self.mon_vars[i] = v
            tag = " (virtual)" if m.get("virtual") else ""
            ttk.Checkbutton(self.mon_frame, text=f"Monitor {i}: {m['width']}×{m['height']}{tag}", variable=v,
                            command=self.save_sharing).pack(anchor="w")

    def new_code(self):
        self.srv.new_pairing_code()
        self.refresh_static()

    def tick(self):
        streams = server.Stats.snapshot()
        if self.srv.error:
            text = self.srv.error
        else:
            paired = ", ".join(self.srv.pair.paired[-3:]) or "nothing yet"
            text = (f"Running on {self.srv.hosts[0]}:{self.srv.cfg.port} · paired: {paired} · "
                    f"{len(streams)} stream(s) open")
        self.status.configure(text=text)
        link = getattr(self.srv, "usb", None)
        if link is not None:
            self.usb_status.configure(text=link.status)
            if link.adb:
                self.usb_btn.pack_forget()
        self.tick_mirror()
        hs = getattr(self.srv, "hand_service", None)
        if hs is not None and hs._checked:
            self.hands_status.configure(text="Hand tracking runs on this PC." if hs.model_path else
                                        f"Hand tracking runs on the phone ({hs.reason}).")
        self.root.after(1000, self.tick)

    # ------------------------------------------------------------------ headset view (mirror)

    def tick_mirror(self):
        hub = mirror.HUB
        asked = hub.take_window_request()
        if asked is True:
            self.open_mirror()
        elif asked is False and self.mirror_win is not None:
            self.mirror_win.close()
        if hub.phone_connected:
            self.mirror_status.configure(text="Headset connected. " + (
                "Showing its view." if self.mirror_win is not None else "Press Show VR view to watch it."))
            # Once per connection, so closing the window keeps it closed until the headset connects again.
            if self.srv.cfg.mirror_auto_open and self.mirror_win is None \
                    and self._mirror_opened_for != hub.connection_number:
                self._mirror_opened_for = hub.connection_number
                self.open_mirror()
        else:
            self.mirror_status.configure(text="Shows the headset's view live when DeskVR runs on the phone.")

    def open_mirror(self):
        if self.mirror_win is not None:
            self.mirror_win.lift()
            return
        self._mirror_opened_for = mirror.HUB.connection_number
        self.mirror_win = mirror_window.MirrorWindow(self.root, on_close=self._mirror_closed)

    def _mirror_closed(self):
        self.mirror_win = None

    def save_mirror_auto(self):
        self.srv.cfg.mirror_auto_open = bool(self.mirror_auto_var.get())
        self.srv.save()

    def get_usb_tools(self):
        import deskvr_usb as usb
        if not messagebox.askyesno(
                "DeskVR", "Download Google's free Android platform-tools (adb, about 7 MB) so the headset can use "
                          "the USB-C cable?\n\nBy downloading you agree to Google's Android SDK terms:\n"
                          f"{usb.PLATFORM_TOOLS_TERMS}"):
            return
        self.usb_btn.configure(state="disabled", text="Downloading…")

        def work():
            try:
                adb = usb.download_platform_tools()
                if getattr(self.srv, "usb", None) is not None:
                    self.srv.usb.adb = adb
                msg = "USB tools installed. Plug the phone in and tap Allow on it."
            except Exception as e:  # noqa: BLE001
                msg = f"Could not download the USB tools: {e}"
            self.root.after(0, lambda: (messagebox.showinfo("DeskVR", msg),
                                        self.usb_btn.configure(state="normal", text="Get USB tools (adb) from Google")))

        threading.Thread(target=work, daemon=True).start()

    def save_sharing(self):
        cfg = self.srv.cfg
        # A display that is switched off right now keeps its tick, so it isn't shared by surprise when it returns.
        cfg.disabled_monitors = sorted([i for i in cfg.disabled_monitors if i not in self.mon_vars]
                                       + [i for i, v in self.mon_vars.items() if not v.get()])
        cfg.share_windows = bool(self.win_var.get())
        self.srv.save()

    def toggle_control(self):
        on = bool(self.ctl_var.get())
        if on and not messagebox.askyesno(
                "DeskVR", "Let the phone move your mouse and type on this PC?\n\n"
                          "Anyone with the pairing code could then control this PC."):
            self.ctl_var.set(False)
            return
        self.srv.cfg.allow_control = on
        self.srv.save()
        messagebox.showinfo("DeskVR", "Saved. It works straight away; pinch a screen in the headset to click.")

    def toggle_startup(self):
        on = bool(self.sw_var.get())
        try:
            set_start_with_windows(on)
            self.srv.cfg.start_with_windows = on
            self.srv.save()
        except OSError as e:
            self.sw_var.set(not on)
            messagebox.showerror("DeskVR", f"Could not change the startup setting: {e}")

    def add_virtual(self):
        try:
            n = max(1, min(int(self.vm_count.get()), common.MAX_VIRTUAL_MONITORS))
        except ValueError:
            n = 4
        # The ONE explicit confirmation required before any driver is installed.
        if not messagebox.askokcancel("Add virtual monitors - please read", vdd.plan(n) + "\n\nInstall now?",
                                      icon="warning", default="cancel"):
            return
        self.srv.cfg.virtual_monitors = n
        self.srv.save()
        self.status.configure(text="Checking the driver file and asking Windows for permission…")

        def work():
            try:
                msg = vdd.install(n, confirmed=True)
            except Exception as e:  # noqa: BLE001 - shown to the user
                msg = f"Not installed: {e}"
            self.root.after(0, lambda: (messagebox.showinfo("DeskVR", msg), self.refresh_static()))

        threading.Thread(target=work, daemon=True).start()

    def confirm_count_from_headset(self, n: int):
        """The headset asked for [n] virtual monitors. Same confirmation as the button, then Windows UAC."""
        self.show()
        if not messagebox.askokcancel("DeskVR: request from the headset",
                                      f"The headset asks for {n} virtual monitor(s).\n\n" + vdd.plan(n) + "\n\nApply now?",
                                      icon="warning", default="cancel"):
            return
        self.srv.cfg.virtual_monitors = n
        self.srv.save()

        def work():
            try:
                msg = vdd.install(n, confirmed=True)
            except Exception as e:  # noqa: BLE001 - shown to the user
                msg = f"Not changed: {e}"
            self.root.after(0, lambda: (self.status.configure(text=msg), self.refresh_static()))

        threading.Thread(target=work, daemon=True).start()

    def remove_virtual(self):
        if not messagebox.askokcancel("DeskVR", "Remove the virtual monitors and their driver?"):
            return

        def work():
            msg = vdd.uninstall()
            self.root.after(0, lambda: (messagebox.showinfo("DeskVR", msg), self.refresh_static()))

        threading.Thread(target=work, daemon=True).start()

    def open_app_page(self):
        webbrowser.open(f"http://{self.srv.hosts[0]}:{self.srv.cfg.port}/")

    # ------------------------------------------------------------------ tray

    def start_tray(self):
        try:
            import pystray
        except ImportError:
            return
        icon_img = qr_image("DeskVR", 2).resize((64, 64))
        try:
            from PIL import Image
            path = os.path.join(getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__))), "deskvr.ico")
            if os.path.exists(path):
                icon_img = Image.open(path)
        except OSError:
            pass
        menu = pystray.Menu(
            pystray.MenuItem("Show DeskVR", lambda *_: self.root.after(0, self.show), default=True),
            pystray.MenuItem("Show VR view", lambda *_: self.root.after(0, self.open_mirror)),
            pystray.MenuItem("Get the phone app", lambda *_: self.open_app_page()),
            pystray.MenuItem("Quit", lambda *_: self.root.after(0, self.quit)),
        )
        self.tray = pystray.Icon("DeskVR", icon_img, "DeskVR", menu)
        threading.Thread(target=self.tray.run, daemon=True).start()

    def hide(self):
        if self.tray is None:
            self.quit()
        else:
            self.root.withdraw()

    def show(self):
        self.root.deiconify()
        self.root.lift()

    def quit(self):
        try:
            self.srv.stop()
        finally:
            if self.tray is not None:
                self.tray.stop()
            self.root.destroy()


def run(srv) -> int:
    ui = App(srv)
    # The headset may ask for more or fewer virtual monitors; this window asks you first.
    server.Handler.count_request = lambda n: ui.root.after(0, lambda: ui.confirm_count_from_headset(n))
    if not srv.start():
        messagebox.showerror("DeskVR", srv.error or "Could not start.")
        return 2
    ui.refresh_static()
    ui.start_tray()
    ui.tick()
    ui.root.mainloop()
    return 0
