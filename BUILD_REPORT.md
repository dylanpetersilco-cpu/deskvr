# DeskVR – build report

**Start with the Windows-first section below; the older table further down describes the original phone-first build and is kept for reference.**

**Bottom line (original build):** the Android app, including the DeskVR Glass restyle (see `UI_REPORT.md`), compiles to an APK, and every unit test passes (83 core-logic tests including 19 for the glass UI, the app's unit tests, and 8 PC-companion tests). All of this ran on GitHub Actions (`.github/workflows/build.yml`, first fully green run: 47467321986; latest green run with the restyle: 47489508013). The debug APK is about 120 MB, mostly GeckoView's browser engine. **None of it has run on a real Galaxy phone, a VR case or a Windows PC.** Everything that touches the camera, sensors, GPU, display, network or Windows needs checking on hardware.

Status key:
- **Compiles**: the code builds; no test covers it.
- **Unit-tested**: the logic behind it has automated tests that pass.
- **Needs hardware**: it can only be confirmed on a phone, headset or PC. Every feature here needs this.

## Brief audit (10 December 2026): every requirement, item by item

Checked against `main` plus PR 7 (pass 4) and the pass 5 branch. Plain words:
- **Verified on hardware**: Dylan has seen it work on his S23 or PC.
- **Verified in CI**: an automated test ran the real thing on GitHub's machines (Windows VMs without a GPU,
  Linux, an Android emulator). Not a phone, not your PC.
- **Done, not hardware-tested**: the code is complete and its logic is unit-tested, but nobody has used it on
  the S23 or your PC yet.
- **Partly done** / **Not possible** (with the reason).

**Seen working on hardware (10 December 2026, Dylan's laptop and S23 over USB-C, phone held in the hand, no
goggles yet):** ghost hands; gesture recognition after recalibration; the app menu appearing and its buttons
pressing; moving a screen with one hand; fist grab (better, not yet proven reliable); sharper 1080p screens;
the screen-flashing fix. **Not yet seen on hardware:** two-hand resize, apps launching visibly from the menu,
clicking and typing inside a Windows app, screens staying anchored while the head moves (fix built), and every
other row marked "not hardware-tested" below. The rows below keep their CI or code verdicts; this list is the
only hardware evidence.

| # | Requirement (brief) | Verdict | Notes |
|---|---|---|---|
| 1 | PC is the computer, S23 is the headset; modular companion and client | Done | Kept throughout; the two talk only over the documented protocol |
| 2 | Windows companion builds and launches | Verified in CI | `dist` builds DeskVR-PC.exe; the window is built and filled on a Windows VM; the tray icon is not checked |
| 3 | Find, pair with and connect to the S23 (QR, code, Find my PC, cable) | Done, not hardware-tested | Pairing and discovery messages tested on both sides |
| 4 | Secure connection (pairing, token, TLS, pinned key, local only) | Verified in CI | Tests over real TLS sockets; plain requests refused |
| 5 | 3+ genuinely independent Windows virtual displays | Verified in CI | Virtual Display Driver, 3 displays on a Windows VM, up to 8 supported |
| 6 | Different content on each display, streamed separately | Verified in CI | Red/green/blue displays gave 3 different H.264 streams |
| 7 | Create/remove displays from the headset | Done, not hardware-tested | Needs Windows' admin prompt, so not run in CI |
| 8 | Capture (DXGI, GDI fallback) and H.264 encoding | Verified in CI (software encoder) | NVIDIA/Intel/AMD hardware encoders are tried first but no CI machine has a GPU |
| 9 | Resolution, refresh rate, portrait of a Windows display | Resolution and portrait verified in CI | Refresh rate is set with the mode; not on your PC |
| 10 | Connection quality, error messages, reconnect | Done, not hardware-tested | Back-off reconnect, live overlay, PC window status |
| 11 | USB-C investigated honestly; Wi-Fi alternative; Bluetooth not for video | Done, not hardware-tested | Cable = data (adb or tethering), default; S23 can't take video in. Comparison table: ARCHITECTURE.md |
| 12 | Samsung DeX evaluated | Done | Not used for the PC mode; reasons in DECISIONS 88. Phone-only DeX mode built: row 38 |
| 13 | Android app builds | Verified in CI | Debug + release APK, lint as error |
| 14 | Android app launches | Phone screen verified once on an emulator in CI; opened by Dylan on his S23 | One emulator run (x86_64, ARM translation, software GPU, fake camera) showed the phone screen running without a crash. The VR view started and set up the camera, then the emulator's ARM translation aborted inside MediaPipe (an emulator limit). The fixed check (VR with hands off) never completed: on GitHub's 2-core machines the emulator didn't finish booting. The check is now **manual only** (Run workflow), not run on every push, so launch is proven by that one run, not by each build |
| 15 | Stereo VR rendering for the headset's lenses | Done, not hardware-tested | Lens fill fixed after Dylan's report |
| 16 | H.264 decoding on the phone | Done, not hardware-tested | MediaCodec to texture; MJPEG fallback |
| 17 | Floating monitors: select, move, closer/farther, arrange, orient | Done, not hardware-tested | Maths unit-tested |
| 18 | Minimize, maximize, close, rearrange; switch and remember layouts | Done, not hardware-tested | 3 named workspaces + auto-save |
| 19 | Resize phone-size to ~45 in (5-55 in), aspect lock or free, corners/edges, UI buttons, no accidental resize | Done, not hardware-tested | Pass 4 fixed the corner jump and sideways shrink |
| 20 | Physical size separate from resolution, in real units | Done | Inches/metres; never implies more pixels |
| 21 | Camera passthrough, usable with the monitors | Done, not hardware-tested | Flat picture, both eyes; not depth-correct (one camera) |
| 22 | Camera shared by passthrough and hands, no conflicts | Done | One camera session (CameraX, or ARCore when position tracking is on) |
| 23 | Hand tracking, both hands, pinch select/grab/release, resize, pointer, feedback | Done, not hardware-tested | MediaPipe on the PC or phone; ghost hands; gesture logic unit-tested |
| 24 | Hand tracking designed around the camera in the case | Done | Field of view and visibility limits in HAND_REPORT.md; calibration in VR |
| 25 | Head tracking, stable, no drift | Done, not hardware-tested | Rotation sensor, predicted a frame ahead |
| 26 | 6DoF where technically possible | Done as an option, not hardware-tested (pass 5) | ARCore position + sensor rotation; off by default (DECISIONS 78) |
| 27 | Windows mouse: move, click, right-click, scroll, drag, drag between displays | Done, not hardware-tested | CI VMs have no interactive input |
| 28 | Windows keyboard, text, focus per monitor | Done, not hardware-tested | Focus follows the screen you use |
| 29 | Physical keyboard and mouse; virtual keyboard; dictation | Done, not hardware-tested | Keyboard-and-mouse mode with gaze focus |
| 30 | Polished interface, settings for quality and tracking | Done, not hardware-tested | "Feels finished" is Dylan's call |
| 31 | Android apps alongside Windows | Partly done | PC mode: web pages as screens. Arbitrary Android apps now run in phone-only DeX mode (row 38) through the Shizuku helper; mixing them into PC mode is not done |
| 32 | Research of all 16 resources, licences | Done | AUDIT.md |
| 33 | Automated tests and regression testing | Verified in CI | Every push: core, app, PC tests, Windows smoke tests. The emulator launch check is manual only |
| 34 | Performance measured | Done, not hardware-tested | PC capture/encode measured on VMs. The phone now records a measured report of every VR session, covering every stage-6 item: fps and CPU frame time; camera picture age; hand tracking capture-to-result latency and inference time; head sensor rate and sample age; per display PC capture time, PC encode time, PC-to-decoded latency, decode time, fps and bandwidth; network round trip; phone CPU use, phone GPU busy (only where the phone lets apps read it), memory; PC CPU, GPU 3D use (Windows performance counters), memory and the companion's own CPU and memory (psutil, BSD-3); thermal status, battery temperature and drain per hour. Each with median, 95th percentile, min and max. It is saved when VR closes and included in the debug report. No numbers from the S23 exist yet: they appear the first time a session is run on it |
| 35 | Thermal control | Done, not hardware-tested | Thermal status, low-power offer, auto-throttle |
| 36 | Free tools only | Done | ARCore and Play Services for AR are free |
| 37 | Docs, decisions, continuation point | Done | This file, DECISIONS.md, KNOWN_ISSUES.md, QUICKSTART.md |
| 38 | Samsung DeX mode, phone only (Dylan's request, 9 Dec): choice on the start screen; no PC, no dock; one desktop plus floating app windows; Android apps | Built, not hardware-tested (12 Dec) | Start screen asks "My laptop / PC" or "Samsung DeX mode (phone only)". A Shizuku-started helper makes trusted phone displays that draw straight into the headset, opens apps on them, injects touch/keys/text (DECISIONS DX1-DX9). Core logic unit-tested (16 tests); app compiles and lints in CI. Nothing of it has run on a phone yet: needs the S23 with Shizuku started |

**Error sweep (11 December 2026).** A full review of the code found and fixed 13 real bugs, each with a test
where the logic is testable off the phone: corner resize measured from the wrong point once the head had moved;
hand frames dropped newest-first when the queue filled; a stale second-hand timer after a hand vanished; the
event poller could run twice after a quick pause and resume; the ghost-hands shortcut forgot the chosen hand
look; the PC hand link kept its start-up grace on every reconnect; video stayed smeared forever if a keyframe
never came; Wi-Fi pairing tried USB first; the PC let `/pointer/to` move the mouse with control turned off and
let `/open` and the pointer reach a disabled display; old headset shortcut presses replayed after a reconnect;
opening an app could move a chat window that jumped to the front; the PC's port check disagreed with its real
bind; the hand worker could leak on disconnect. Two review findings were left on purpose (DECISIONS 73 settings
reset; Windows port-reuse behaviour that can't be checked off Windows).
Process slip: while merging the testing branch's latest hand fixes, commit 2b5dd22 was pushed with unresolved
merge-conflict markers in four files. It never built; 229f099 resolved them minutes later (all core tests pass,
Android build green). No build from 2b5dd22 reached the phone.

**Brief re-check (12 December 2026), closed without hardware:** (1) every stage-6 measurement is now
recorded, including PC CPU, GPU and memory (the GPU counter read 7.6% on the Windows CI machine, run
48910183782) and phone CPU and GPU use; (2) shared app windows stream as H.264 instead of MJPEG, with an
automatic MJPEG fallback for older PC builds; (3) PC screens show the real pointer shape (on the Windows CI
machine Windows painted the arrow and the text cursor, hot spots 0,0 and 8,9). All verified in CI only,
not on Dylan's PC or S23. DECISIONS 106-108.

**Not possible with this hardware (and what DeskVR does instead):** video into the S23 over USB-C (the cable
carries the stream as data); arbitrary Android apps as screens (web screens and Windows apps instead);
depth-correct passthrough (one camera; a flat picture); claims of 120 fps camera or 4K passthrough (not made).

**Only Dylan can do:** add the two signing secrets; merge PR 7 and the pass 5 PR; run the hardware test pass
(KNOWN_ISSUES.md "Not yet verified"); approve Windows' prompts (driver install, changing the display count).

## Pass 3 status (9 December 2026): mission acceptance criteria

**Still true first: nothing in DeskVR has run on a Galaxy phone, in a headset, or on Dylan's PC.** Every
"verified" below means an automated test on GitHub's machines (Linux, and Windows Server VMs without a GPU)
or in the cloud sandbox. Pass 3 added: encrypted link with certificate pinning, USB tethering, measured
latency, per-screen orientation, freeform resize with letterboxing, maximize/minimize, named workspaces,
drag-and-drop across Windows displays, resolution/orientation/count of Windows displays from the headset,
keyboard focus that follows the headset, and fixed a crash of the PC window (DECISIONS 57-69).

Local results for pass 3: 161 core tests and 53 PC-companion tests pass, ruff clean. CI: see the PR.

The brief's four categories, for every acceptance criterion:

| Acceptance criterion | Status | Evidence / what's missing |
|---|---|---|
| Windows companion builds | **Verified (CI)** | `dist` job builds DeskVR-PC.exe with PyInstaller on a Windows VM |
| Windows companion launches | **Verified (CI), not on your PC** | exe runs 10 s headless; the window is built and filled in by `smoke_app_window.py` on a Windows VM |
| Android app builds | **Verified (CI)** | debug + release APK, lint as error |
| Android app launches | **Phone screen verified once on an emulator (pass 5; check now manual)** | see the audit above, row 14 |
| Device connection (pairing, Wi-Fi) | **Implemented, not hardware-verified** | pairing, HTTPS, pinning, WSS input tested over real sockets on loopback; Find my PC not tried on a real network |
| Three independently managed Windows virtual displays | **Verified on a Windows VM** | Virtual Display Driver installed with 3 monitors; Windows listed them as separate displays |
| Different content on each display | **Verified on a Windows VM** | 3 displays painted red/green/blue, 3 H.264 streams decoded to 3 different pictures |
| Monitor positioning | **Implemented, not hardware-verified** | grab/move maths unit-tested; feel needs the headset |
| Monitor orientation (tilt/turn, portrait) | **Implemented, not hardware-verified** | orientation maths unit-tested (normal faces the head etc.) |
| Monitor resizing, freeform and aspect-locked | **Implemented, not hardware-verified** | corner resize, tilted resize, letterbox mapping unit-tested |
| Sizes phone (5 in) to ~45 in and beyond (55 in max) | **Implemented, not hardware-verified** | limits and presets unit-tested; physical size kept separate from resolution |
| Saved layouts | **Implemented, not hardware-verified** | auto-save + 3 named workspaces; codec v2/v1 unit-tested |
| Camera passthrough | **Implemented, not hardware-verified** | flat camera image, not depth-correct |
| Head tracking | **Implemented, not hardware-verified** | rotation (3DoF) by default; position (6DoF) with ARCore as an option since pass 5 (DECISIONS 78) |
| Hand tracking and gestures | **Implemented, not hardware-verified** | MediaPipe; gesture classifier, grab and touch state machines unit-tested |
| Windows mouse input forwarding | **Implemented, not hardware-verified** | messages tested both sides; pynput not driven in CI (VM has no interactive input) |
| Windows keyboard forwarding + focus | **Implemented, not hardware-verified** | key mapping tested; focus-follows-headset added; nothing typed into a real app in CI |
| Drag and drop between displays | **Implemented, not hardware-verified** | Windows itself carries the drag once the cursor moves display with the button held |
| Text input | **Implemented, not hardware-verified** | in-VR keyboard, dictation, phone Bluetooth keyboard, PC keyboard |
| Stable video streaming | **Partially verified** | 3 concurrent streams on a no-GPU VM at 10-17 fps each (CPU-bound software x264); a GPU PC should be far faster, unmeasured |
| USB connection | **Implemented, not hardware-verified** | `adb reverse` and USB tethering; S23 USB-C can't take video **in**, so the cable carries data only |
| Wi-Fi connection | **Implemented, not hardware-verified** | |
| Encrypted link | **Verified (tests over real TLS sockets)** | HTTPS, pinning, 426 for plain requests, WSS control |
| Performance measurements | **Implemented but not hardware-verified** | PC side measured on VMs. The phone records a full session performance report (see row 34) into the debug report; it has never run on the S23, so there are no phone numbers to quote |
| Display resolution / count from the headset | **Resolution: verified on the CI Windows VM. Count: implemented, not verified** | on a real virtual display the CI runner changed 1920x1080 to the next size, then to portrait 1440x2560, and Windows reported the new mode back ("DISPLAY MODE CHANGE OK", "PORTRAIT OK"); never tried from a phone or on Dylan's PC; changing the count needs UAC, so it isn't run in CI |
| Regression testing | **Verified (CI)** | every push runs all Android, core and PC tests plus Windows smoke tests |
| Arbitrary Android apps as screens | **Blocked (platform)** | Android only lets system apps host other apps' windows (DECISIONS 55) |

**What you need to do to get real results:** see QUICKSTART.md; the first things to check on your PC and S23
are in KNOWN_ISSUES.md "Not yet verified".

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
