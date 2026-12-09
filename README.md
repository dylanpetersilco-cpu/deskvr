# DeskVR

DeskVR turns a Samsung Galaxy S21, S22 or S23 in a plastic phone-VR case into a seated virtual desk **for your Windows PC**. The PC is the computer; the headset shows its displays as floating monitors. With the free Virtual Display Driver, Windows gets 3 (or more) extra monitors that exist only in the headset, each a separate desktop you can drag apps onto, streamed as H.264 over Wi-Fi or a USB cable. You can also open web pages (Browser, Claude, YouTube) as screens. You control them with your hands, which the phone's rear camera tracks, and you type with a Bluetooth keyboard, an in-VR keyboard or voice dictation.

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

---

## 1. Quickest route: download the ready-made APK (no build tools needed)

GitHub builds the app automatically every time code is pushed.

1. Open https://github.com/dylanpetersilco-cpu/deskvr/actions and sign in.
2. Click the newest run with a green tick.
3. Scroll to **Artifacts** and click **deskvr-debug-apk**. A zip file downloads.
4. Unzip it. Inside is `app-debug.apk`.
5. Install it on your phone with adb (section 3) or by copying it over (section 3, option B).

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

### Basic controls

| Do this | Result |
|---|---|
| Point, then pinch thumb and index finger | Click wherever the ray points |
| Pinch and hold the bar under a screen, then move | Move the screen (move your hand toward or away from you to change its distance) |
| Pinch a screen corner and drag | Resize |
| Pinch with both hands on one screen and spread them | Scale the screen |
| Pinch and drag on page content | Scroll |
| "Web" pose: thumb, index and pinky out, middle and ring curled, palm facing you, held ¼ second | Opens the quick menu (Browser, Claude, YouTube, PC Screen) beside that hand. Point and pinch with your **other** hand to pick. |
| Volume down | Recenter |
| Bluetooth keyboard | Types into the focused screen (the brighter one; other screens are slightly dimmed) |

The **dock** floats below your screens: Home (gather screens), Browser, Claude, YouTube, PC (a dot means it's open), then Layouts, Keyboard, Passthrough, Recenter, and a pill with the clock and battery. Pinch that pill for **quick settings** (volume, passthrough, eye distance, lens sliders, low power, 60/120 Hz, Settings, Exit VR). Dictation is the mic key on the in-VR keyboard.

To preview the whole interface without a headset, tap **UI gallery** at the bottom of the settings screen. Drag to look around; tap to cycle normal, high contrast, reduce motion and no blur. The look is described in `DESIGN_SYSTEM.md`.

## 5. Use your Windows PC as the computer (3 or more floating monitors)

Your PC does the work; the headset shows its displays as floating screens you can place and resize. Each floating screen is its own Windows display, so you can put different apps on each one.

**Warning:** while the companion runs, devices with its token can see your screens. Only use it on your home network, and close it when you're done. DRM-protected video (Netflix and similar) often shows black; DeskVR doesn't try to get around that.

### 5a. One-time setup on the PC

1. You need Python 3.11 or newer. If you don't have it, open PowerShell and run `winget install Python.Python.3.12`.
2. **Add virtual monitors (recommended, gives you 3 extra screens):** in File Explorer open `deskvr\pc-server`, right-click **setup_virtual_displays.ps1** and choose **Run with PowerShell**. Click **Yes** when Windows asks for administrator rights. It installs the free *Virtual Display Driver* and creates 3 virtual monitors. Check in **Settings > System > Display**: you should see extra numbered displays. Want a different number? Run it from PowerShell as `.\setup_virtual_displays.ps1 -Count 2`.
3. Double-click **run_server.bat** in the same folder. The first run installs what it needs (a minute or two).
4. **Windows Firewall prompt** (*"Windows Defender Firewall has blocked some features of Python"*): tick **Private networks**, leave **Public networks** unticked, click **Allow access**. Your Wi-Fi should be set to *Private* in **Settings > Network & internet > Wi-Fi > (your network)**.
5. The window shows a **PAIRING CODE** (6 digits), the PC address, which displays it found (virtual ones are marked), and which video encoder it will use.
6. To click and type on the PC from VR: close the window, open `pc-server\config.json` in Notepad, change `"allow_control": false` to `true`, save, and start **run_server.bat** again.

### 5b. Connect the headset (Wi-Fi)

1. Phone and PC on the same Wi-Fi.
2. In DeskVR's settings, under **Windows PC**, leave Connection on **Wi-Fi** and tap **Find my PC**. It fills in the address. (If nothing is found, tap **Advanced** and type the address the PC window shows.)
3. Type the 6-digit **pairing code** from the PC window and tap **Pair**.
4. Tap **Test connection**. It should say how many displays it found and "H.264 video".

### 5c. Or connect with a USB cable

The cable carries data, not video, so any USB-C cable that transfers data works. The phone can't take video *in* over USB-C; DeskVR doesn't need it to.

1. Turn on USB debugging on the phone (section 3), and install adb on the PC: `winget install Google.PlatformTools`.
2. Plug the phone into the PC and tap **Allow** on the phone's "Allow USB debugging?" prompt.
3. Start **run_server.bat**. Its window says `USB link: phone ... -> this PC port 8765` when the cable link is ready.
4. In DeskVR's settings choose Connection **USB cable**, pair with the code as above, and tap **Test connection**.

### 5d. In VR

1. Press the **PC** button in the dock. Every Windows display that isn't open yet appears as a floating screen, three in a row.
2. On a PC screen: point and **pinch thumb + index** to click; hold the pinch and move to drag. **Pinch thumb + middle finger** and let go for a **right-click**; pinch thumb + middle finger and move your hand to **scroll**.
3. A Bluetooth keyboard and mouse paired with the phone type and click on the PC screen you last pointed at (shortcuts like Ctrl+C work).
4. Move a screen by pinching its handle bar; resize by pinching a corner (shape stays locked; hold a pinch with your other hand for free resizing); two-hand pinch to scale. The size button steps through 6 to 50 inches.
5. Video quality: Settings > **Windows PC** > Video (Auto / H.264 / MJPEG), frame rate and bitrate. Turn on the performance overlay to see each PC screen's fps, bitrate and decode time.
6. Stop the companion by closing its window or pressing Ctrl+C.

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
