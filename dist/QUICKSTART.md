# DeskVR quick start

**Every day**
1. Start `DeskVR-PC.exe` on the PC (or tick **Start with Windows** once). It sits in the tray
   (the DeskVR icon near the clock). Closing its window only hides it; use **Quit DeskVR** to stop.
2. Plug the phone into the PC with a USB-C cable (the default connection; it works on school Wi-Fi).
3. Open DeskVR on the phone and put it in the headset. Your screens come back where you left them.

**No PC: Samsung DeX mode (phone only)**
1. Open DeskVR on the phone and tap **Samsung DeX mode (phone only)** instead of **My laptop / PC**.
2. First time only: follow the **Samsung DeX mode** card on the same screen (install the free
   Shizuku app, start it via Wireless debugging, tap **Allow DeskVR**). After a phone restart, open
   Shizuku and start it again.
3. In the headset: **Apps** (menu or dock) lists your phone's apps. Pinch one to open it on the
   desktop, or choose **Own window** first for a floating screen of its own. Exit VR closes them.

**USB-C cable, once**
1. In the DeskVR window on the PC, press **Get USB tools (adb) from Google** (about 7 MB, free).
2. On the phone: Settings > About phone > Software information > tap **Build number** 7 times, then
   Settings > Developer options > turn on **USB debugging**.
3. Plug in the cable. On the phone tap **Allow** (tick "Always allow from this computer").
   The DeskVR window then says "Phone connected by cable".
4. Pair: DeskVR on the phone > Settings > **Pair with PC** > scan the QR code. The cable is tried first.

**Your hands** look like white, see-through "ghost" hands with a bright outline. The hand-tracking
model runs on the PC; if the PC can't, the phone takes over by itself. Settings > Hands changes the look
(Ghost, Real, Skeleton, Off) and where tracking runs.

**Hands (no controllers)**
| To do this | Do this |
|---|---|
| Click / tap | Pinch thumb and index finger on the spot, release quickly |
| Right-click (PC) | Pinch and hold still for about half a second |
| Scroll | Pinch and drag up or down (like a touchscreen) |
| Select text / drag on the PC | Pinch, hold, then move |
| Move a screen | Make a fist over it and move your hand; push or pull to change distance |
| Resize a screen | Fist on a corner and pull, or a fist on each side and spread your hands |
| Drag a window to another PC screen | Pinch, hold, move onto the other PC screen, release |
| Open the menu | "Web" hand: thumb, index and little finger out, middle and ring curled, held briefly |
| Recenter | Hold your open palm facing the camera until the ring fills (or press volume-down) |

**Keyboard and mouse only (hand tracking off)**
- Settings > Hands > turn **Hand tracking** off, or press **Ctrl + Alt + Shift + H** on the PC.
- Use the PC's own keyboard and mouse. The mouse pointer is drawn on the screens in the headset.
- Look at a screen for half a second to make it the active one; the mouse pointer jumps onto it.
- PC shortcuts, all with **Ctrl + Alt + Shift** held:

| Key | Does |
|---|---|
| Arrows | Move the screen you look at |
| Page Up / Page Down | Bring it nearer / push it away |
| + / - | Bigger / smaller |
| Enter | Press the button you are looking at (the small ring in the middle of your view) |
| M | Open or close the menu |
| R | Recenter |
| H | Hand tracking on / off |
| G | Show / hide the ghost hands (hands keep working) |

**Browser, Claude and YouTube** from the menu open in the PC's browser, on a PC screen, so the PC does
the work (Settings can turn this off).

**PC screens**
- Dock > **PC** shows every display and app window the PC shares. **Add all monitors** opens all
  displays and lays them out as a desk (arc or 2x3 grid, in the same panel).
- Up to 10 PC screens. Screens you are not looking at slow down, then pause, to keep things smooth.
- Mouse and keyboard from VR only work after you tick **Allow mouse and keyboard control from
  VR** in the PC app. A Bluetooth keyboard paired to the phone types into the focused screen.

**Buttons above each screen** (look at a screen and they appear)
- **Lock**: corners keep the shape (on) or change width and height freely (off). A PC picture is never
  stretched; bars fill the rest.
- **Display** (PC displays only): makes that Windows display match the screen's shape, or steps to the
  next resolution. Only virtual displays, unless you allow all in the PC's config.json.
- **Orient**: upright, facing you, leaned back, turned left, turned right.
- **Minimize** hides a screen (Home brings it back); **Maximize** makes it big in front of you, again to undo.
- Dock > **Layouts**: **Save 1-3** keeps the whole arrangement; **Open 1-3** brings it back.

**Wi-Fi instead of the cable (optional, at home)**
- Settings > PC > Connection > **Wi-Fi**, then **Find my PC**. School and office Wi-Fi often block it.
- *USB tethering* also works without developer options: plug in, turn on **USB tethering** on the phone,
  choose Wi-Fi in DeskVR, then **Find my PC**. Turn mobile data off if you don't want the PC to use it.

**Security**: the link to your PC is encrypted. After pairing the phone shows a short security code;
the PC window shows the same one.

**If something is wrong**
- Phone: **Settings** > **Check my setup** tests the camera, hand tracking, the PC connection and video.
- **Copy debug report** copies a text report (no uploads) that you can paste to Claude.
- PC shows a new pairing code with **New pairing code** if you need to pair again.
