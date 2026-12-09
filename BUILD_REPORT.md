# DeskVR – build report

**Start with the Windows-first section below; the older table further down describes the original phone-first build and is kept for reference.**

**Bottom line (original build):** the Android app, including the DeskVR Glass restyle (see `UI_REPORT.md`), compiles to an APK, and every unit test passes (83 core-logic tests including 19 for the glass UI, the app's unit tests, and 8 PC-companion tests). All of this ran on GitHub Actions (`.github/workflows/build.yml`, first fully green run: 47467321986; latest green run with the restyle: 47489508013). The debug APK is about 120 MB, mostly GeckoView's browser engine. **None of it has run on a real Galaxy phone, a VR case or a Windows PC.** Everything that touches the camera, sensors, GPU, display, network or Windows needs checking on hardware.

Status key:
- **Compiles**: the code builds; no test covers it.
- **Unit-tested**: the logic behind it has automated tests that pass.
- **Needs hardware**: it can only be confirmed on a phone, headset or PC. Every feature here needs this.

## Pass 2 status (9 December 2026)

**CI run 48329127847 on branch `pass2` is green** (all 5 jobs): Android debug + release build, Android
unit tests and lint (`abortOnError`), PC tests + ruff on Linux, PC capture/encode smoke test on a
Windows VM, Virtual Display Driver install with 3 virtual monitors on a Windows VM, and the `dist`
job, which built `DeskVR-PC.exe` (60.6 MB), checked it runs for 10 s, and packed the **DeskVR-dist**
artifact with exactly `DeskVR.apk`, `DeskVR-PC.exe`, `INSTALL.md`, `QUICKSTART.md`.

Locally in the cloud sandbox: 143 core tests pass, 40 PC tests pass, ruff clean.

Still true: **nothing ran on a Galaxy phone, in a headset, or on your PC.** `DeskVR.apk` in that run
is the debug-signed build because the signing secrets are not set yet (see KNOWN_ISSUES.md).
Pass 2 details: PASS2_DECISIONS.md, HAND_REPORT.md, FIXES_REPORT.md, KNOWN_ISSUES.md.

## Windows-first rebuild: status (December 2026)

**What is verified and how.** "CI" means GitHub Actions on this branch: the Android app compiles and its tests pass on Linux; the companion's tests pass on Linux and on a GitHub-hosted **Windows Server VM with no GPU**; a separate job installs Virtual Display Driver on that Windows VM and streams its virtual monitors. **Nothing below has run on a Galaxy S23, in a headset, or on your PC.** Earlier "pass 2" work mentioned in planning was not in git; this rebuild started from the last committed state (1a1b95f).

Status categories (as the brief asked):
- **Fully implemented and verified**: works end to end in an automated test that exercises the real thing.
- **Implemented but not hardware-verified**: complete code, compiles, logic tested, but needs the phone/headset/your PC to confirm.
- **Partially implemented**: some of the feature exists; the gap is named.
- **Blocked**: can't be done in this design without a decision or hardware.

| Feature | Status | Evidence / what's missing |
|---|---|---|
| 3+ independent Windows virtual displays | **Fully implemented and verified** (on a Windows VM) | CI installed Virtual Display Driver with 3 monitors; Windows listed 4 displays (1 real + 3 virtual 1920×1080); the companion flagged the 3 as virtual |
| Each display streamed separately (not mirrored/split) | **Fully implemented and verified** (on a Windows VM) | CI painted the 3 virtual displays red, green and blue and pulled 3 H.264 streams at the same time; each decoded stream showed its own colour |
| H.264 encode per display, hardware encoder selection | **Implemented; software path verified** | x264 verified in CI (Linux and Windows). NVENC/QSV/AMF/Media Foundation are tried first but the CI VM has no GPU, so they're unverified |
| DXGI fast capture, GDI fallback | **Fully implemented and verified** (on a Windows VM) | DXGI used for both the VM's real display and the virtual displays: 0.1–0.2 ms (1024×768, unchanged) and 4.8 ms (1080p) vs GDI 26 ms (1024×768). Unchanged displays send nothing but a 1 s keep-alive |
| Headset H.264 decoding (MediaCodec → texture) | **Implemented but not hardware-verified** | Compiles; stream parser and SPS/PPS splitter unit-tested |
| MJPEG fallback | **Implemented but not hardware-verified** | Automatic switch when /video is missing |
| Floating PC monitors, open all displays, row-of-3 layout | **Implemented but not hardware-verified** | Layout math unit-tested |
| Resize 5–55 in (phone to ~45 in+), aspect lock default, freeform with second hand, corner/edge handles, size button, persistence | **Implemented but not hardware-verified** | Size limits, presets and resize math unit-tested; physical size separate from resolution (720 px minimum short side) |
| Wi-Fi connection, Find my PC (UDP) | **Implemented but not hardware-verified** | Message format tested both sides; broadcast not tried on a real network |
| USB cable via `adb reverse` | **Implemented but not hardware-verified** | adb output parsing tested; needs a phone and cable. USB-C video **input** is not possible on the S23 and isn't used |
| Secure pairing (6-digit code → token), token on every request, LAN/loopback only | **Fully implemented and verified** (over real HTTP in tests) | Wrong code refused, lockout after 5, expiry tested |
| Reconnection | **Implemented but not hardware-verified** | Back-off reconnect in both video paths |
| Mouse: move, left click, drag, right click, scroll | **Implemented but not hardware-verified** | Message building tested on both sides; pynput not exercised in CI (no input on the VM). Opt-in on the PC |
| Keyboard: keys, text, Ctrl/Alt/Shift/Win shortcuts from a Bluetooth keyboard | **Implemented but not hardware-verified** | Key-name mapping tested |
| Hand tracking + pinch select/grab/release | **Implemented but not hardware-verified** | Detector, thresholds (0.40/0.80), gate and prediction unit-tested |
| Middle-finger pinch = right-click / scroll | **Implemented but not hardware-verified** | Needs feel-testing; thresholds adjustable in Settings |
| Head tracking | **Partially implemented** | Rotation only (3DoF). **Not 6DoF**: ARCore would take the camera that passthrough and hands use (DECISIONS 54) |
| Passthrough | **Implemented but not hardware-verified** | Flat camera image, not depth-correct |
| UI: connect, pair, test, create/remove displays, layouts, quality settings | **Implemented but not hardware-verified** | Settings: Wi-Fi/USB, Find my PC, Pair, Test, Video/fps/bitrate |
| Diagnostics | **Implemented but not hardware-verified** | Performance overlay shows each PC screen's fps, Mbit/s, decode time and decoder; companion has `/stats` |
| Performance measured | **Partially implemented** | Measured on the CI VM only (below). Phone-side latency and decode times need the S23 |
| Arbitrary Android apps as screens | **Blocked** | Android doesn't allow it for non-system apps (DECISIONS 55) |

### Measured on the GitHub Windows VM (no GPU, 4 vCPUs)

| What | Result |
|---|---|
| GDI capture, 1024×768 | median 26 ms |
| DXGI capture, 1024×768 | median 0.2 ms |
| x264 encode, 1024×768 | median 5.4 ms, ~8 KiB/frame for a desktop |
| x264 encode, 1280×720 (Linux CI) | median 4–6 ms |
| DXGI capture of a 1920×1080 virtual display | median 4.8 ms |
| 3 virtual 1080p displays streamed at once, 960×540 each, x264 | 10–17 fps per stream across runs. On this 4-core VM the CPU is shared by 3 software encoders, the scaling, and the test's own window animation, so this is a floor, not a target |

A real PC with a GPU uses its hardware encoder and DXGI capture, so it should do far better than the VM; that's the first thing to measure on your PC (`pc-server\tools\smoke_windows.py`, and the `/stats` page while streaming).

## (a) Features and status

| Area | Feature | Status |
|---|---|---|
| Build | Gradle KTS + version catalog, minSdk 29, compileSdk 37.2, targetSdk 37, arm64 | Compiles (CI green) |
| Build | Hand model auto-download (official Google URL, mirror fallback) | Compiles; download verified in CI (7.8 MB) |
| Build | `assembleDebug`, `test` on GitHub Actions; APK uploaded as an artifact | Verified in CI |
| Settings | Compose settings screen, every field, DataStore persistence, reset | Compiles; clamping/low-power logic unit-tested |
| Settings | Logs `Build.MODEL`, shows phone model | Compiles; needs hardware |
| VR render | Custom GL ES 3.0 stereo renderer, per-eye FBOs | Compiles; needs hardware |
| VR render | Barrel distortion k1/k2, IPD lens centres, FOV, render scale 0.6–1.0 | Math unit-tested; shader needs hardware |
| VR render | 120/60 Hz via display mode + `Surface.setFrameRate`, sustained performance | Compiles; needs hardware |
| Passthrough | CameraX Preview → SurfaceTexture/OES, rotation from TransformationInfo, opacity/brightness | Compiles; needs hardware |
| Passthrough | Ultrawide via shortest focal length / physical camera ID | Compiles; needs hardware |
| Head | GAME_ROTATION_VECTOR @ FASTEST, display-rotation remap, ~1 frame prediction, yaw recenter | Math unit-tested; sensor axes need hardware |
| Hands | MediaPipe HandLandmarker LIVE_STREAM, 2 hands, GPU→CPU fallback, ~640×480 keep-latest | Compiles; needs hardware |
| Hands | One Euro filter | Unit-tested |
| Hands | Handedness swap for unmirrored rear camera | Unit-tested logic; correctness needs hardware |
| Hands | 3D position from palm width + camera intrinsics | Unit-tested |
| Hands | Ray from estimated shoulder, ray freeze during pinch | Unit-tested (projection); feel needs hardware |
| Hands | Pinch 0.40/0.80 hysteresis + debounce (was 0.25/0.40) | Unit-tested |
| Hands | Hand drawing (off / fingertips / skeleton), ring cursor, fading rays | Compiles; needs hardware |
| Hands | Recenter by open palm 1.5 s (progress ring) or volume-down | Hold timer unit-tested; needs hardware |
| Hands | Async tracking with interpolation to display rate | Compiles; needs hardware |
| Web menu | Web-pose classifier, 250/150/400 ms arm/drop/re-arm | Unit-tested |
| Web menu | Placement 12 cm toward midline, follow then lock, pick with other hand, 8 s idle close, close conditions | Unit-tested (controller); needs hardware |
| Web menu | Vibration + synthesized chime | Compiles; needs hardware |
| Web menu | Configurable items list (Browser, Claude, YouTube, PC Screen) | Unit-tested |
| Screens | Inch-based sizes 10–50", presets, aspects, rotate | Unit-tested |
| Screens | Content resolution from size, Reflow vs Zoom | Unit-tested |
| Screens | Mipmaps + anisotropic filtering, OES→2D copy | Compiles; needs hardware |
| Screens | Test pattern screen | Compiles; needs hardware |
| Screens | Cap of 4 web screens (6 PC) with message | Unit-tested |
| Screens | Off-view screens update at 10 fps | Throttle unit-tested; needs hardware |
| Screens | Move handle (incl. depth), corner resize, two-hand scale | Unit-tested (manipulator math) |
| Screens | Glass window chrome: grab bar + close below, hover corner handles and top pill (back, reload, address, rotate, size, curve), rounded corners, focus dim, spawn animation | Chrome layout unit-tested; needs hardware |
| Screens | Snap layouts (row of 3, 2×2, centre + sides), gather | Unit-tested |
| Screens | Layout autosave/restore | Codec unit-tested; DataStore needs hardware |
| Content | Browser / Claude / YouTube in GeckoView, rendered to a texture | Compiles; needs hardware |
| Content | Touch, scroll, text input into Gecko | Compiles; needs hardware |
| Content | URL bar (URL or search words) | Unit-tested (`UrlInput`) |
| Content | PC mirror: MJPEG client, back-off reconnect, bitmap pool | Parser unit-tested; needs hardware |
| Content | PC mouse/keyboard control (opt-in) | Compiles; needs hardware |
| Typing | Bluetooth keyboard → focused screen | Compiles; needs hardware |
| Typing | In-VR keyboard | Layout/hit-test unit-tested; needs hardware |
| Typing | Voice dictation (SpeechRecognizer) | Compiles; needs hardware |
| Glass UI | Token pipeline (JSON → Kotlin, CSS, sounds, icons) | Unit-tested (generated values match JSON) |
| Glass UI | Batched SDF renderer, Inter + Lucide atlas, passthrough blur, void background | Compiles; needs hardware |
| Glass UI | Dock (apps, tools, running dots, status pill, tooltips) | Layout unit-tested; needs hardware |
| Glass UI | Quick settings (tiles, sliders, thermal, 60/120 Hz, Settings, Exit with confirm) | Compiles; needs hardware |
| Glass UI | Keyboard with suggestions and mic key, toasts, dialog, glass HUD, glass web-pose menu | Suggestions and lazy follow unit-tested; needs hardware |
| Glass UI | UI size, reduce motion, high contrast, blur, UI sound volume, vibration, hand style settings | Clamping unit-tested; needs hardware |
| Glass UI | UI Gallery (flat preview of every component and state) | Compiles; needs hardware |
| Debug | Debug activity: camera preview, landmarks, handedness, pinch value, stats (glass card style) | Compiles; needs hardware |
| Debug | Performance HUD (fps, hand fps, thermal) | Compiles; needs hardware |
| Thermal | Thermal status listener, low-power offer, auto-throttle | Policy unit-tested; needs hardware |
| Network | Cleartext only to configured PC on a private LAN | Unit-tested (`isPrivateLan`) |
| PC server | Token check, private-client check, monitor list, size clamping, multipart framing | Unit-tested (pytest) |
| PC server | Screen capture (mss), JPEG (Pillow), DPI awareness, banner | Syntax-checked; needs a Windows PC |
| Windows | `tools/check_windows_env.ps1` | Written, **not run on Windows** |

## (b) The 10 places most likely to break on a real phone

1. **GeckoView rendering into the SurfaceTexture.** Gecko's compositor has to paint into a Surface it doesn't own and then get copied out of an OES texture on the GL thread. Wrong surface size, a missing `onFrameAvailable`, or a context mix-up gives a black or frozen screen. This is the highest-risk part.
2. **Touch, scroll and keyboard into Gecko.** Synthetic MotionEvents and an InputConnection that isn't attached to a visible View are unusual. Text input especially may need tuning (some sites ignore synthetic key events).
3. **Handedness and coordinate flips.** The rear-camera handedness swap, the 90/180/270° upright mapping and the camera mounting offset all chain together. One wrong sign puts the ray on the wrong side or mirrors movement.
4. **Head-tracking axes in landscape.** The rotation-vector remap for display rotation is the classic source of "looking left turns the world up". It's unit-tested against the maths, not against a real sensor.
5. **Passthrough orientation and scale.** Rotation comes from CameraX, and the quad size comes from estimated camera FOV. On some S2x firmware the preview may appear rotated, mirrored or too zoomed.
6. **Camera intrinsics and depth.** If `LENS_INTRINSIC_CALIBRATION` is missing or wrong, the focal-length fallback is used. Hand distance (palm-width based) may be off by 20–30%, which affects ray aim and depth dragging.
7. **Pinch thresholds and jitter.** 0.25/0.40 are reasonable starting points, but with a phone at head height looking down at hands, foreshortening changes the ratio. Expect missed or accidental clicks until tuned.
8. **Performance and heat at 120 Hz.** Two eyes, a distortion pass, up to 4 Gecko pages, camera preview and MediaPipe together will likely throttle an S21 within minutes. The low-power path exists but its thresholds are guesses.
9. **MediaPipe GPU delegate.** Starting it can fail or be slow on some Mali/Adreno drivers. The CPU fallback works but costs more battery. The timestamp-ordering rules of LIVE_STREAM mode can also throw if frames arrive out of order.
10. **Pause/resume and EGL context loss.** `preserveEGLContextOnPause` isn't guaranteed. If the context is lost, every texture (screens, panels, Gecko surfaces) has to be rebuilt. Taking the phone out of the headset and back in is the most likely way to get a black screen.

Honourable mentions: the ultrawide camera may not be exposed to third-party apps on some models; Google sign-in may still be blocked in GeckoView on some flows; and Windows DPI scaling may misplace mouse clicks on mixed-DPI monitor setups.

## (c) Shortcuts and simplifications

- **3DoF only**: no positional tracking, as specified. Leaning sideways won't move the view.
- **Hand depth is estimated** from palm size; there's no stereo or depth sensor.
- **Shoulder position is a fixed offset** from the head, not tracked.
- **Distortion model is radial k1/k2 only.** There's no chromatic-aberration correction (colour fringes at the edges are likely with cheap lenses).
- **PC mirror uses MJPEG**, not H.264. It's simpler and robust but uses more Wi-Fi bandwidth and some extra latency. It has no audio (PC audio stays on the PC).
- **Mouse/keyboard control** covers move, click, scroll and typed text. Shortcuts like Win+key and drag-and-drop between monitors are limited.
- **The in-VR keyboard is English (US) only.** Long-press accents aren't supported.
- **Dictation depends on the phone's built-in speech service.** If none is installed, the button shows a message.
- **Gecko frame copy happens every new frame** (an extra GPU copy per screen) so mipmaps work.
- **Layout is stored in DataStore**, not a file you can edit by hand.
- **Settings in VR** cover IPD, k1, k2 and passthrough opacity; everything else is on the phone settings screen before entering VR.
- **No release signing:** the APK is a debug build, signed with the debug key.
- **Builds weren't run locally** (see DECISIONS.md #1). GitHub Actions is the build of record.

## (d) Exact commands

On Windows, in PowerShell, from the `deskvr` folder (see README for setup):

```powershell
# Check / install tools
powershell -ExecutionPolicy Bypass -File tools\check_windows_env.ps1
powershell -ExecutionPolicy Bypass -File tools\check_windows_env.ps1 -Install

# Build and test
.\gradlew.bat assembleDebug
.\gradlew.bat test

# Install on the phone (USB debugging on, phone connected)
adb devices
adb install -r app\build\outputs\apk\debug\app-debug.apk

# Start it from the PC (or just tap the DeskVR icon)
adb shell am start -n com.deskvr/.MainActivity

# Watch logs
adb logcat | findstr DeskVR

# PC companion (or double-click pc-server\run_server.bat)
cd pc-server
.\run_server.bat
```

APK path: `app/build/outputs/apk/debug/app-debug.apk`. You can also download it from GitHub: Actions → latest green run → Artifacts → **deskvr-debug-apk**.

On macOS/Linux, use `./gradlew` instead of `.\gradlew.bat`. The core logic alone can be tested with `./gradlew -PcoreOnly :core:test`.
