# DeskVR

DeskVR turns a Samsung Galaxy S21, S22 or S23 in a plastic phone-VR case into a seated virtual desk **for your Windows PC**. The PC is the computer; the headset shows its displays as floating monitors. With the free Virtual Display Driver, Windows gets 3 (or more) extra monitors that exist only in the headset, each a separate desktop you can drag apps onto, streamed as H.264 over Wi-Fi or a USB cable. You can also open web pages as screens. You control them with your hands, which the phone's rear camera tracks, and you type with a Bluetooth keyboard, an in-VR keyboard or voice dictation.

> **Honesty note.** The app was written and compiled in the cloud. Its logic has unit tests, and the PC companion's capture and H.264 encoding ran on a GitHub-hosted Windows machine, but **nothing has run on a real phone, headset or your own Windows PC yet.** Expect to tune settings, and expect some bugs on the first run. [BUILD_REPORT.md](BUILD_REPORT.md) lists the most likely problem spots. `tools/check_windows_env.ps1` was also **not run on a real Windows machine**.

What's in this repo:

| Folder | What it is |
|---|---|
| `app/` | The Android app (Kotlin, OpenGL ES 3, CameraX, MediaPipe, GeckoView) |
| `core/` | Pure logic (math, gestures, screen layout) with unit tests |
| `pc-server/` | The Windows companion: virtual monitors, one H.264 stream per display, pairing, USB link, mouse/keyboard bridge (Python) |
| `tools/check_windows_env.ps1` | Checks your PC for the tools needed to build, and can install them |
| `ARCHITECTURE.md` | How the PC, companion and headset fit together |
| `AUDIT.md` | The projects and tools compared, with licences |
| `DECISIONS.md` | Every design choice and the reason for it |
| `BUILD_REPORT.md` | Status of every feature, known risks and shortcuts |
| `dist/` | `INSTALL.md` (10 steps) and `QUICKSTART.md`; CI adds `DeskVR.apk` and `DeskVR-PC.exe` |
| `PASS2_DECISIONS.md`, `HAND_REPORT.md`, `FIXES_REPORT.md`, `KNOWN_ISSUES.md` | Pass 2 decisions and reports |
| `THIRD_PARTY.md` | Every library, its version and licence (read the H.264/GPL note) |

---

## 1. Quickest route: the ready-made PC app and phone app (no build tools)

GitHub builds both apps every time code is pushed.

1. Open https://github.com/dylanpetersilco-cpu/deskvr/actions and sign in.
2. Click the newest run with a green tick.
3. Scroll to **Artifacts** and click **DeskVR-dist**. A zip downloads with `DeskVR.apk`,
   `DeskVR-PC.exe`, `INSTALL.md` and `QUICKSTART.md`.
4. Follow **`INSTALL.md`** (10 steps, written for Samsung phones). You never need Python, adb or
   Android Studio for this route.

(`deskvr-debug-apk` is still there for developers.)

## 2. Get the code onto your Windows PC

1. Install Git if you don't have it: open **PowerShell** and run `winget install --id Git.Git -e`. Close PowerShell and open it again afterwards.
2. Choose a folder, for example your Documents: `cd $HOME\Documents`
3. Clone the repo (it's private, so a GitHub sign-in window will pop up the first time):
   `git clone https://github.com/dylanpetersilco-cpu/deskvr.git`
4. Go into the folder: `cd deskvr`
5. Get updates later with: `git pull`

### Check your PC and install the build tools

From inside the `deskvr` folder:

1. Check what you have:
   `powershell -ExecutionPolicy Bypass -File tools\check_windows_env.ps1`
2. If anything shows `[MISSING]`, run it again with `-Install`:
   `powershell -ExecutionPolicy Bypass -File tools\check_windows_env.ps1 -Install`
   This uses winget to install Java 21, Android Studio, Android platform-tools (adb), Python 3.12 and Git. Windows may ask for admin approval for each one.
3. If Android Studio was just installed, open it once from the Start menu and click **Next** through its setup wizard. That downloads the Android SDK.
4. Close PowerShell, open a new one, `cd` back into `deskvr`, and run the check again without `-Install`. Repeat until everything says `[OK]`.

If the script won't run, do the same by hand: install **Android Studio** (https://developer.android.com/studio), open it, finish the wizard, then in **Settings > Languages & Frameworks > Android SDK** tick **Android API 37** (including its 37.2 update; tick *Show Package Details* to see it) under *SDK Platforms*, and tick **Android SDK Command-line Tools** under *SDK Tools*.

### Build the APK yourself

```
.\gradlew.bat assembleDebug
.\gradlew.bat test
```

The first build downloads Gradle, the libraries and the hand-tracking model (about 7.5 MB), so it takes several minutes. The APK ends up at:
`app\build\outputs\apk\debug\app-debug.apk`

You can also open the `deskvr` folder in Android Studio and press the green ▶ Run button.

## 3. Prepare your phone (one-time)

### Turn on Developer options and USB debugging

1. On the phone, open **Settings > About phone > Software information**.
2. Tap **Build number** 7 times. Enter your PIN if asked. You'll see "Developer mode has been turned on".
3. Go back to **Settings**. Scroll to the bottom and open **Developer options**.
4. Turn on **USB debugging**.
5. Connect the phone to the PC with a USB cable that carries data (some cables only charge).
6. A box on the phone asks **"Allow USB debugging?"** Tick **Always allow from this computer** and tap **Allow**.
7. On the PC, run `adb devices`. You should see one line ending in `device`. If it says `unauthorized`, look at the phone for the prompt. If nothing shows up, install the Samsung USB driver (https://developer.samsung.com/android-usb-driver) and reconnect.

### Option A: install with adb (recommended)

```
adb install -r app\build\outputs\apk\debug\app-debug.apk
```
(Or use the path where you unzipped the downloaded APK.) `-r` lets you reinstall over an older version without losing settings.

### Option B: install without a cable

1. Copy `app-debug.apk` to the phone (Google Drive, email to yourself, or USB file transfer).
2. Open it in the **My Files** app.
3. Allow "Install unknown apps" for My Files when asked, then tap **Install**.

### Optional: wireless debugging (no cable)

1. Phone and PC on the same Wi-Fi.
2. **Developer options > Wireless debugging** > turn on > **Pair device with pairing code**.
3. On the PC: `adb pair <IP>:<pairing port>` (the numbers on the phone screen), then type the 6-digit code.
4. Then `adb connect <IP>:<port>` using the IP and port shown on the main Wireless debugging screen (this port is different from the pairing port).

### Watch the logs (useful when reporting a bug)

```
adb logcat | findstr DeskVR
```

## 4. First run on the phone

1. Open **DeskVR**. The settings screen appears. It logs your phone model so you can see which S21–S23 variant was detected.
2. Tap **Debug view** first, outside the headset. Allow the camera (and microphone, used only for dictation). Hold your hand in front of the rear camera. You should see dots and lines on your fingers, a label saying which hand it is, and a pinch value. If this doesn't work, VR mode won't either.
3. Back in settings, tap **Start VR**, put the phone in the case (screen facing the lenses, rear camera uncovered), and put the headset on.
4. Look straight ahead and press **volume down** to recenter. Holding an open palm toward the camera for 1.5 s also recenters.

### Gesture guide (no controllers, no pointer)

You touch things where you see your hands. The rear camera sees your hand where it appears in the
passthrough, so reach toward a screen as if it were in front of you.

| Do this | Result |
|---|---|
| Open hand near a screen | The screen glows softly and lifts a little: it is the one you'll act on |
| Pinch thumb + index on something and let go (however long you held it) | Click / tap there |
| Pinch and drag | Scroll (drag up to scroll down, like a phone) |
| Pinch-drag to scroll and let go while still moving | The page keeps gliding and slows down (PC screens; web and phone apps already did); pinch again to stop it |
| Long press, then drag | Drag with the button held (select text, move a window on the PC) |
| Make a **fist** over a screen and move | Move the screen; push your hand forward or pull it back to change its distance |
| Fist on a **corner** and pull | Resize, shape kept |
| One fist on each side of a screen, spread or close your hands | Scale it |
| "Web" pose: thumb, index and little finger out, middle and ring curled, held ¼ s | Opens **Home** around you (do it again to close it) |
| Open palm facing the camera, held until the ring fills | Recenter (or press volume-down) |
| **Both** open palms facing you for half a second | Quick recenter |
| Bluetooth keyboard | Types into the focused screen |

Holding a pinch still is still a click when you let go (there is no right-click by holding).
Hands are drawn as your **real hands** cut out from the camera (Settings > Hands > Hand look:
Real, Virtual, Both or Off). Settings > Hands > **Calibrate reach** (15 s) tunes touch to your arm.

The **dock** floats below your screens: Home, Browser, Claude, YouTube, PC (a dot means it's open), then Layouts, Keyboard, Passthrough, Recenter, and a pill with the clock and battery. Pinch that pill for **quick settings** (volume, passthrough, eye distance, lens sliders, low power, 60/120 Hz, Settings, Exit VR). Dictation is the mic key on the in-VR keyboard.

To preview the whole interface without a headset, tap **UI gallery** at the bottom of the settings screen. Drag to look around; tap to cycle normal, high contrast, reduce motion and no blur. The look is described in `DESIGN_SYSTEM.md`.

## 5. Use your Windows PC as the computer (3 or more floating monitors)

Your PC does the work; the headset shows its displays as floating screens you can place and resize. Each floating screen is its own Windows display, so you can put different apps on each one.

**Warning:** while the companion runs, devices with its token can see your screens. Only use it on your home network, and close it when you're done. DRM-protected video (Netflix and similar) often shows black; DeskVR doesn't try to get around that.

### 5a. One-time setup on the PC

1. Start **DeskVR-PC.exe** (from the `DeskVR-dist` download, section 1). SmartScreen: **More info**
   > **Run anyway**. Firewall: tick **Private networks** > **Allow access**.
   (From source instead: double-click `pc-server\run_server.bat`; build the exe with `pc-server\build_pc.bat`.)
2. The DeskVR window shows a pairing **QR code**, the 6-digit code, and what the phone may show:
   each monitor, and optionally **Single app windows (no driver needed)**.
3. **More monitors (recommended):** set **How many** and click **Add virtual monitors**. A box shows
   exactly what will be installed (Virtual Display Driver 26.12.3, its source, MIT licence and
   SHA-256). Click **OK**, then **Yes** at the Windows prompt. **Remove virtual monitors** undoes it
   (or run `vdd\uninstall_vdd.bat`). Nothing is ever installed without that box and the Windows prompt.
4. **Mouse and keyboard from VR is off** until you tick **Allow mouse and keyboard control from VR**.
5. Optional: **Start with Windows**. Closing the window keeps DeskVR in the tray; **Quit DeskVR** stops it.

### 5b. Pair the headset

1. Phone and PC on the same Wi-Fi.
2. On the phone: Settings > **Pair with PC (scan QR code)** and point it at the QR code. Or tap
   **Find my PC**, then type the 6-digit code and tap **Pair**.
3. **Test connection** says how many displays and windows it found, and whether video is H.264.

### 5c. Or connect with a USB cable

The cable carries data, not video, so any USB-C cable that transfers data works.

1. Turn on USB debugging on the phone (section 3) and install adb on the PC: `winget install Google.PlatformTools`.
2. Plug in the phone and tap **Allow** on "Allow USB debugging?".
3. The PC app sets up the link by itself. In DeskVR's settings choose Connection **USB cable**, pair, and test.

### 5d. In VR

1. Dock > **PC** opens the PC picker: one tile per monitor and per shared app window, plus
   **Add all monitors** and the desk layout (arc or 2x3 grid). Up to 10 PC screens.
2. Each screen is its own stream. Screens you aren't looking at drop to a few frames per second,
   then pause after about 8 s; sizes follow how big each screen looks; the total stays within the
   phone's decode budget (lower in Low power mode).
3. Touch PC screens with the gestures above. Input goes to the display or window you touch.
4. Video: Settings > **Windows PC** > Video (Auto / H.264 / MJPEG), frame rate and bitrate. App
   windows always use MJPEG.
5. Something wrong? Settings > **Check my setup**, then **Copy debug report**.
6. **Record a video of what you see** (for YouTube): pinch **Record what you see** on the dock (the
   circle button next to Recenter). A red dot shows top-left while it runs; pinch the same button
   (now a square, "Stop recording") to finish. The video is a normal 1080p 16:9 MP4 with your
   microphone, one view (not the two lens views), in the phone's Gallery under **Movies/DeskVR**.
7. **Watch the VR view on the PC**: in the DeskVR window on the PC, press **Show VR view** (also in
   the tray menu). A window opens with what the person in the headset sees, live: one view, not the
   two lens views, no sound. Drag its edges to resize; double-click or F11 for full screen, Esc to
   leave it. Works whenever the headset is connected to the PC (USB cable or Wi-Fi pairing). The phone
   only sends its view while this window is open, and says "Your view is showing on the PC" in VR.
   Tick **Open by itself when the headset connects** if you want it to pop up every time.
8. The programs in the PC's Start menu, its files and what is playing on it show up in Home (section 5e).

## 5e. Home: everything you have, in one place

There is no laptop or DeX choice at the start any more. **Start VR** opens one system in which your phone's apps,
your PC's programs and websites live together.

**Open Home** with the "web" pose (thumb, index and little finger out), the dock's **Home** button, or "Jarvis, go
home". App icons float in a curved wall around you. Pinch one to open it; pinch and flick the wall sideways to move
through more. The same pose, or **Close Home** on the dock, puts it away and your screens come back.
Home has its own soft blue and purple background. To see your real room behind it, double-tap your goggles or pinch
the eye on the dock; the same again goes back.

The bar under the wall:

- **Favorites**: the nine that used to be the hand menu, to start with. Pinch the star, then any app, to add it or
  take it out.
- **All apps**, **Phone**, **PC** and **Web**: everything you can open, together or by kind. PC programs are greyed out while the PC isn't reachable.
- **Open now**: a live card for each open screen. Pinch a card to go to it, or its X to close it.
- **Files**: photos, videos and music on the phone, and the PC's Desktop, Documents, Downloads, Pictures, Videos and
  Music. Phone photos and videos open on their own floating screen. PC files open on the PC. Other phone files open
  in the phone's own Files app.
- **Settings**: every setting in the app, changed live, without taking the headset off.
- **Search**: pinch it, or just start typing on a Bluetooth keyboard. Enter opens the first result.
- **What's playing** on the phone or PC, with previous, pause and next.

**What each part needs:**

- PC programs, files and playing controls: DeskVR running on the PC, connected, with **Allow mouse and keyboard
  control** ticked there.
- Phone photos, videos and music: Android asks once, before VR starts.
- The phone's own apps in VR, and what is playing on the phone: **Shizuku** (below).

If the PC isn't reachable when you start, Home opens instead, and your PC screens appear when the PC answers.

### Phone apps: one-time setup (about 5 minutes)

The phone's apps run on screens DeskVR makes itself (virtual displays), not in Samsung's own DeX. That needs
**Shizuku**, a free, open-source app that lets DeskVR's helper use the phone's own "shell" rights (no PC, no root).

1. In DeskVR's settings, under **Phone apps**, tap **Get Shizuku** and install it.
2. Connect to any Wi-Fi (nothing leaves the phone; it talks to itself), tap **Open Shizuku** and
   choose **Start via Wireless debugging**. The first time it asks you to pair once through a
   notification; Shizuku shows each step.
3. Back in DeskVR tap **Allow DeskVR** and choose **Allow**. The card says **Status: ready**.
4. After every phone restart, open Shizuku and start it again (step 2, no pairing).

Without Shizuku everything else works; only the phone's own apps can't open in VR. Up to four phone app screens
can be open at once. In them a pinch is a tap, pinch-and-hold a long press, pinch-and-drag scrolls, and the arrow on
the top bar is Android's **Back**. **Exit VR closes the apps on these screens.**

## 5f. Jarvis (voice) and scenes

Say "Jarvis" and a command: "Jarvis, pull up Instagram", "Jarvis, run the scroll command", "Jarvis, switch to
Film". Jarvis runs on the phone with no internet. Its screen is on the dock (microphone icon). Scenes save your
whole setup (screens and place): dock > Layouts and scenes, or swipe an open palm sideways to switch. Every
command, and how other programs can talk to Jarvis: [JARVIS.md](JARVIS.md). The dock's Dictate button uses
Wispr Flow on your PC to type into PC screens (and Jarvis's own dictation elsewhere).

## 6. Calibration guide (the lenses in your case are unknown, so tune these)

Do these in order, inside the headset, using **quick settings** (the clock and battery pill on the dock, live sliders) or the full settings screen.

1. **IPD (lens spacing, default 63 mm).** Open **Layouts > Test pattern** on the dock. Close one eye, then the other. If the image jumps sideways a lot or you see double, adjust IPD until both eyes fuse into one comfortable image.
2. **Distortion k1 / k2.** Look at the test pattern's grid. If straight lines near the edges bow **outward** (barrel), lower k1. If they bow **inward** (pincushion), raise k1. Use k2 only for the outer edges. Lines should look straight.
3. **FOV (default 90°).** If objects seem to "swim" or move against your head turns, adjust FOV until the world stays still as you look around.
4. **Render scale.** 0.8 is a good start. Raise it for sharper text, lower it if the phone gets hot or the frame rate drops.
5. **Refresh rate.** 120 Hz is smoothest; 60 Hz saves battery and heat.
6. **Passthrough.** Toggle it from the dock; set opacity and brightness in Settings.
7. **Hands.** If pinches fire by accident, lower *Pinch close below* (default 0.25). If pinches are hard to trigger, raise it. *Pinch open above* (0.40) must stay above it. If the pointer ray is offset, adjust *Pointer shoulder offset* and *Camera position offset*. Set *Your palm width* to your real palm width for better distance estimates.
8. **Text sharpness.** Under *Screens*, *When resizing* = **Reflow** gives a bigger screen more pixels (more content, sharp text); **Zoom** keeps the pixels and makes everything bigger. Low-power mode lowers screen resolution.

## 7. Troubleshooting

| Problem | Try this |
|---|---|
| Phone gets hot or says it's throttling | Turn on **Low-power mode** (60 Hz, lower resolution, hand tracking at 15 fps). Close web screens you aren't using (max 4). Remove the phone case if possible. DeskVR also offers low power itself when the phone reports heat. |
| Hands not detected | Use more light; MediaPipe struggles in dim rooms. Keep your hands 30–60 cm from the camera and inside its view. Try the ultrawide camera setting if your model has one. |
| Hand is detected as the wrong hand / ray on the wrong side | Report it with the log output (section 3, "Watch the logs"). Handedness is flipped in code because the rear camera isn't mirrored, and this is unverified on hardware. |
| Screens drift sideways over time | Press volume down to recenter. Some drift is normal with rotation-only sensors. |
| The world swims when I turn my head | Adjust FOV and IPD (calibration steps 1 and 3). |
| Bluetooth headphones: video sound is late | Bluetooth adds about 150–250 ms of delay. Use low-latency earbuds (Galaxy Buds with Samsung's codec), or the phone speaker. |
| Camera image upside down or rotated in passthrough | Report it with logs. Rotation comes from CameraX and hasn't been verified on S21–S23. |
| PC Screen says "cannot reach PC" | Is the server window open? Are the phone and PC on the same Wi-Fi? Is the Wi-Fi set to *Private* on Windows? Did you allow the firewall prompt? Check the address matches the server window. |
| PC Screen says "wrong token" | Copy the token from the server window again. It's stored in `pc-server\config.json`. |
| Google sign-in refuses (Claude, YouTube) | The built-in browser is Firefox's engine (GeckoView), so sign-in usually works. If Google still blocks it, sign in with email and password instead of "Continue with Google". |
| Black screen in VR | Exit and start again. If it repeats, send the log output (section 3, "Watch the logs"). |

## 8. Privacy

- Camera frames are processed on the phone for hand tracking and passthrough, then thrown away. Nothing is saved or uploaded.
- There's no analytics or tracking code.
- Dictation uses Android's speech recognizer. Depending on your phone settings, Samsung or Google may process that audio.
- The PC link sends your screen only to a phone that has the token, and only over your local network. The app refuses plain (unencrypted) connections to anything except the PC address you configured on a private network.
