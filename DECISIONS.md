# DeskVR – decisions log

Each entry has the choice, why it was made, and what it costs. I made these on my own because the brief said not to ask questions.

## Platform and build

1. **Builds run on GitHub Actions, not in the authoring sandbox.** The cloud sandbox couldn't reach Google's Maven repository (dl.google.com) or Mozilla's (maven.mozilla.org), so the Android Gradle Plugin, AndroidX, CameraX and GeckoView couldn't be downloaded there. The pure-Kotlin `core` module builds and tests locally (`./gradlew -PcoreOnly :core:test`). The full app (`assembleDebug`, `test`) builds in `.github/workflows/build.yml`, which also uploads the APK as a downloadable artifact. Cost: each compile check took a push-and-wait cycle.
2. **Versions** (checked against Maven Central, Google Maven listings and PyPI in December 2026, not guessed): AGP 9.5.3, Kotlin 2.4.21, Gradle 9.9.3, Compose BOM 2026.12.00, CameraX 1.7.0, MediaPipe tasks-vision 0.10.33, GeckoView 161, OkHttp 5.5.1, compileSdk 37.2 (API 37 with minor level 2, required by GeckoView 161 and Compose 1.13), targetSdk 37, minSdk 29.
3. **AGP is on the root buildscript classpath**, not applied through `plugins {}` with a version. AGP 9's built-in Kotlin needs AGP and KGP to be loaded by the same classloader; without that, the first CI build failed with `NoClassDefFoundError: BaseVariant`.
4. **Pure logic lives in a separate `core` JVM module.** That keeps gesture, geometry, layout and parser logic testable without a phone or emulator, and let me run its 64 tests locally.
5. **arm64-v8a only.** S21–S23 are all 64-bit ARM. Leaving out other ABIs cuts the APK size roughly in half (GeckoView and MediaPipe ship big native libraries).
6. **The hand model is downloaded by a Gradle task** (`downloadHandModel`, run before every build if the file is missing) from Google's official MediaPipe model bucket, `storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/latest/hand_landmarker.task`, which is the URL in Google's MediaPipe docs. A Hugging Face mirror of the same model is the fallback. The file isn't committed to git.

## Web engine

7. **GeckoView, not Android WebView.**
   - Google blocks sign-in inside embedded WebViews ("This browser or app may not be secure"). That would break Claude and YouTube sign-in, and the brief forbids spoofing the user agent, so the usual workaround is out.
   - GeckoView is a full Firefox engine. Google treats it as a real browser, and it uses its own unmodified user agent.
   - GeckoView renders straight into an Android `Surface`. That maps cleanly onto a `SurfaceTexture`/OES texture for GL. WebView has no supported way to render into a GL texture; drawing a View into a Canvas would be slow and would lose video.
   - Cost: about 60–80 MB added to the APK, and a separate runtime that uses more RAM.
8. **YouTube opens at m.youtube.com** because the mobile site works better at small virtual-screen resolutions. Users can still go to the desktop site from the address bar.
9. **Browser home page is DuckDuckGo.** It works without an account or consent pop-ups, and the address bar accepts URLs or search words.
10. **At most 4 web screens and 6 PC screens.** Each Gecko session uses roughly 100–200 MB of RAM plus GPU memory. Screens outside your view update at 10 fps to save power.

## Rendering and optics

11. **FOV setting is the vertical FOV per eye**, and the aspect ratio comes from the eye viewport. Phone-VR cases are usually described by vertical/diagonal FOV, and vertical is the more stable choice when the viewport aspect changes.
12. **Distortion is a post-process barrel warp per eye** (`r' = r(1 + k1 r² + k2 r⁴)`), with radius measured in eye-viewport half-widths, and the lens centre offset from the IPD setting (`u = 1 − ipd/W`). That's the standard Cardboard-style model, and k1/k2 are adjustable because the lenses are unknown.
13. **Text sharpness:** web and PC content renders into textures sized from the screen's physical size (68.8 px per inch, capped at 2560×1440), then the textures get full mipmaps, trilinear filtering and up to 8× anisotropic filtering. Gecko's external OES texture is copied into a mipmapped 2D texture each new frame, because OES textures can't have mipmaps.
14. **Passthrough is head-locked**, drawn as a large textured quad 20 m out, sized to the camera's measured FOV. Rotation comes from CameraX's `TransformationInfo`, not hard-coded, so it follows the actual sensor orientation.
15. **Ultrawide camera:** it's chosen via CameraX's camera info (shortest focal length among back cameras) or, if the setting names a physical camera ID, through Camera2Interop. If the device doesn't expose the ultrawide to third-party apps, it falls back to the main camera.
16. **120 Hz** is requested with both `preferredDisplayModeId` and `Surface.setFrameRate`. Sustained performance mode is requested when available.

## Tracking and gestures

17. **Head tracking uses `TYPE_GAME_ROTATION_VECTOR`** (no magnetometer, so no compass jumps indoors) at SENSOR_DELAY_FASTEST on its own thread. It predicts one display frame ahead (capped at 50 ms) using angular velocity. Recenter only resets yaw, so up stays up.
18. **Handedness is swapped** for the rear camera. MediaPipe assumes a mirrored selfie image; the rear camera isn't mirrored, so "Left" from MediaPipe is the user's right hand. This is unverified on hardware.
19. **Hand depth comes from apparent palm size** (wrist-to-index-MCP-to-pinky-MCP width, or wrist-to-middle-MCP length, whichever is more reliable at that angle) compared to a configurable real palm width (8.5 cm default). Camera intrinsics come from `LENS_INTRINSIC_CALIBRATION` when the phone provides it, otherwise from focal length and sensor size.
20. **Pinch uses the thumb-to-index distance divided by palm size**, with hysteresis (closes below 0.25, opens above 0.40) plus 35/60 ms debounce. Normalizing by palm size makes the threshold work at any distance from the camera.
21. **When a pinch starts or ends, the pointer ray uses its direction from 100 ms earlier and holds it for 150 ms.** Pinching moves the index tip and would otherwise make the ray jump off the button you're aiming at.
22. **The ray goes from an estimated shoulder** (configurable offset from the head) through the hand, which feels steadier than a ray along the finger direction.
23. **Recenter by palm:** an open palm facing the camera, held 1.5 s, with a progress ring. Volume-down recenters instantly. The brief allowed either; both are in.
24. **Hand tracking runs at 30 fps** (15 in low-power mode) and is interpolated to the display rate. MediaPipe runs in LIVE_STREAM mode with the GPU delegate, falling back to CPU if the GPU delegate fails to start.
25. **One Euro filter** on every landmark (min cutoff 1.5, beta 0.02, d-cutoff 1.0). It's adjustable in settings.

## Screens and UI

26. **Corner resize is centre-anchored.** The screen grows in both directions from its centre, so it doesn't drift sideways off where you placed it.
27. **"Add Screen" reuses the web-pose menu**, opened in front of you instead of beside your hand, so there's one menu to learn.
28. **The layout is saved in DataStore** as a small versioned text format (`deskvr-layout-v1`) every 3 seconds when it changes, and on exit. It's restored on start.
29. **Snap layouts:** a row of 3, a 2×2 grid, and a centre screen with two angled side screens. "Gather" pulls every screen back in front of you.
30. **Curved screens** are an option per screen (cylinder-shaped, centred on your head). Hit-testing uses the cylinder too.
31. **The in-VR keyboard is drawn with a Canvas into a texture**, using the same pinch-to-click as everything else. Bluetooth keyboard keys go to the focused screen through Gecko's input connection, falling back to key events.
32. **Dictation uses Android's `SpeechRecognizer`**, not a bundled model, to keep the APK smaller. Its privacy behaviour depends on the phone's speech service, which the README states.

## PC companion

33. **It's a Python server (mss + Pillow) streaming MJPEG over HTTP.** MJPEG is simple, robust and decodes with Android's built-in `BitmapFactory`, with no codec negotiation. Cost: more bandwidth than H.264 (roughly 10–30 Mbit/s at 1280×720 30 fps). That's fine on home Wi-Fi 5/6.
34. **The parser reads frames by Content-Length**, and falls back to scanning JPEG start/end markers if a server omits that header.
35. **It's protected by a random token** (compared in constant time) and only answers private-LAN clients.
36. **Mouse/keyboard control is OFF by default.** It uses pynput over a separate WebSocket port and is enabled with `allow_control` in `config.json`. Remote control of a PC is risky, so it's opt-in.
37. **Cleartext HTTP is limited to the PC.** Android's network security config can't express "only the IP the user typed at runtime", so the base config allows cleartext and an OkHttp interceptor (`LanOnlyCleartextInterceptor`) refuses any `http://` request that isn't to the configured PC host on a private address. GeckoView has its own network stack and isn't affected; its normal HTTPS rules apply.
38. **DRM content isn't worked around.** Protected video often captures as black, and the server banner says so.

## Windows-first rebuild (December 2026)

The brief changed: the Windows PC is the computer, the phone is the display client, and the companion manages displays, streaming and input. The audit behind these choices is in `AUDIT.md`; the design is in `ARCHITECTURE.md`. Entries 33 and 39 above are superseded where they conflict.

42. **Independent monitors come from Virtual Display Driver (MIT), not from cutting up one desktop.** Windows sees each virtual monitor as a real display, so apps can live on it and the headset shows it as its own screen. `setup_virtual_displays.ps1` installs it with winget and sets the count (default 3). Cost: the user installs a signed driver once, with an administrator prompt.
43. **One H.264 stream per display, from our own companion, not Sunshine/Apollo.** Pocket XR proved one-encoder-per-display works but runs several GPL game servers. Our companion opens an encoder per `/video` request in one Python process with PyAV, trying NVIDIA NVENC, Intel QSV, AMD AMF, Windows Media Foundation, then x264 (ultrafast, zerolatency). Settings: no B-frames, 4-second keyframe interval, SPS/PPS on every keyframe, about 0.1 bit per pixel per frame (≈6 Mbit/s for 1080p30). Measured on a GitHub Windows runner without a GPU: x264 encodes 1024×768 in a median 5.5 ms; capture with mss took 26 ms (see 49).
44. **Hardware decoding on the phone into the existing texture path.** MediaCodec renders straight to a SurfaceTexture; the GL thread copies it into a mipmapped texture with the same `TextureCopier` the web screens use, so text sharpness at a distance is unchanged. The decoder is configured from the first keyframe's SPS/PPS with `KEY_LOW_LATENCY` and real-time priority. Out-of-view screens keep decoding (H.264 frames depend on each other) but skip the copy.
45. **MJPEG stays as an automatic fallback.** If the companion has no `/video` or no encoder (old companion, broken FFmpeg), the screen switches itself to MJPEG. The user can also force either in Settings.
46. **USB means `adb reverse`, not video over the cable.** The S23's USB-C port outputs DisplayPort but can't take video in, so the cable is a data link: the companion keeps `adb reverse tcp:8765` and `tcp:8766` set up for every authorised phone, and the headset connects to 127.0.0.1. The companion now listens on the LAN address and on loopback. Not verified with a real phone and cable.
47. **Pairing with a 6-digit code instead of typing a token.** The PC prints a code that changes each start; the headset sends it once to `/pair` and gets the token. Pairing closes after 10 minutes or 5 wrong codes. The token is still required for everything else.
48. **"Find my PC" by UDP broadcast on port 47620.** The answer has the port, whether pairing is open and the PC name; never the token. Manual address entry stays under *Advanced*.
49. **Screen capture stays on mss (GDI) for now.** It is simple and works on every Windows version, but 26 ms per 1024×768 frame on the CI runner is too slow for 3 × 1080p60. A DXGI Desktop Duplication or Windows Graphics Capture path is the next optimisation (DXGI also fixes some virtual-display capture issues). Recorded as a known limit, not hidden.
50. **Right-click and scroll by middle-finger pinch.** Thumb to middle finger, released without moving, is a right-click at that point; moved more than 2% of the screen, it becomes the scroll wheel (one notch per 4% of screen height, dragging up scrolls down like a touchscreen). It only counts while the index finger is clearly open, so a closing fist isn't read as two pinches.
51. **Hand tuning from CardboardXR's measurements (Apache-2.0, ideas only).** Pinch close/open thresholds 0.40/0.80 (was 0.25/0.40, which sat right on the measured pinched value of ~0.23 and missed pinches); stored old values are dropped once by a settings version. The drawn hand and ray now use the latest result moved on by palm velocity (gain 0.8, ≤150 ms) instead of interpolating between the last two results, which removed about one result interval (~33 ms at 30 Hz) of lag. A hand must appear in 2 results in a row, and a new hand farther than 0.8 m is ignored (stray detections). The ray aims through the index knuckle, which doesn't jump when the fingers pinch.
52. **Screen sizes from 5 to 55 inches diagonal** (phone to large TV; each side 2–50 in). Physical size and source resolution stay separate: a small screen still gets at least 720 px on its short side so text stays readable, and PC screens use the Windows display's own aspect ratio.
53. **The dock's PC button opens every Windows display not already open** and lines up three in a row. Pressing it again says they're all open.
54. **Position tracking (6DoF) is still not shipped.** ARCore would need the camera that passthrough and hand tracking use, and CardboardXR measured a 60 Hz display cap in its 6DoF mode. DeskVR stays rotation-only (3DoF) and says so; this is a product decision for Dylan if 6DoF becomes a must.
55. **Arbitrary Android apps can't be embedded as screens.** Android only lets system apps host other apps' windows; MediaProjection mirrors the whole phone screen. Windows apps on virtual displays cover the "many apps, many screens" need instead.
56. **No GPL/AGPL code was copied** (Sunshine, Moonlight, Apollo, Pocket XR, Deskreen), so DeskVR's own licence stays open. PyAV is installed by pip on the user's PC and not redistributed by DeskVR.

## Pass 3 (December 2026): encrypted link, USB tethering, latency

57. **TLS with a pinned self-made certificate, not plain HTTP.** Screens, the token and every key typed into
    Windows (passwords included) crossed the Wi-Fi in the clear. A certificate authority is useless for a PC on
    a home network with no domain name, so the companion makes one EC P-256 certificate (20 years, `cryptography`,
    Apache-2.0/BSD) and the headset pins its SHA-256. The QR code carries the fingerprint, so QR pairing is safe
    from a fake PC from the first byte. Pairing by typed code is trust-on-first-use, made checkable by a short
    security code shown on both screens (a 6-digit code can't authenticate a key on its own: it can be brute-forced
    offline, so it is not used for that). Phones paired before this change learn the key on their next
    connection. One port serves both: the server peeks at the first byte (0x16 = TLS handshake) so the
    browser download page keeps working over plain HTTP, and nothing else does (HTTP 426).
58. **No cleartext at all on the phone** (`cleartextTrafficPermitted="false"`); the LAN-only interceptor stays as
    a second guard.
59. **USB tethering is a second wired option, alongside `adb reverse`.** Researched facts: the S23's USB-C port is
    USB 3.2 Gen 1 with DisplayPort **output** only, so it can't be a monitor input; but it can be a network
    adapter. With *USB tethering* on, Windows sees an RNDIS/NCM network adapter (driver built in) and the
    companion now listens on every private IPv4 address of the PC, not just the Wi-Fi one, while the phone's
    *Find my PC* broadcasts on every interface. This needs no developer mode or adb, which is simpler for a
    beginner than USB debugging. Cost: while tethering is on, Windows may send its own internet traffic
    through the phone (mobile data); turning mobile data off on the phone avoids that. `adb reverse` stays
    the recommended wired mode because it doesn't touch Windows' routing. Neither has been tried with a real
    phone and cable; throughput and latency over the cable are unmeasured.
60. **End-to-end latency is measured, not guessed.** Each video frame's timestamp is now the PC's capture
    time. The headset learns the PC clock offset from `/time` round trips (shortest round trip wins; error
    ≤ half of it, shown) and reports capture-to-decoded latency per screen in the diagnostics overlay.
    Keep-alive repeats of an unchanged screen carry the old timestamp and are skipped. Display scan-out
    (one more frame, 8-17 ms) is not included.

## Pass 3: workspace control

61. **Per-screen orientation** (the new *orient* button in each screen's top pill cycles Upright, Facing you,
    Leaned back 20°, Turned left 25°, Turned right 25°). Screens already turn to face the head left-right;
    these add tilt about the screen's own horizontal axis and turn about its vertical axis, like a monitor
    arm. "Facing you" follows the screen when it is moved up or down. A tilted or turned screen is drawn
    flat (curving uses a vertical cylinder around the head, which doesn't combine with a lean).
62. **Aspect lock per screen** (lock button, on by default). Unlocked, a corner fist changes width and height
    independently. A Windows display or window has a fixed picture shape, so on a freeform panel it is
    **letterboxed, never stretched**, and touches are mapped onto the picture (a pinch on the bars does
    nothing). Physical size and source resolution stay separate: freeform resizing does not create pixels.
63. **Maximize / minimize.** Maximize puts the screen straight ahead at 45 in diagonal, 1.1 m away
    (upright); pressing it again restores the previous place and size (kept in memory, not saved).
    Minimize hides the screen and counts it as out of view, so the performance manager slows then pauses
    its PC stream. Home (gather) and Layouts > *Show all* bring minimized screens back.
64. **Named workspaces**: three save slots in the Layouts popover (*Save 1-3* / *Open 1-3*, each showing
    what it holds, e.g. "3 PC + 1 web"). A workspace is the full arrangement in the auto-save format;
    opening one closes the current screens and opens the saved ones. The format is now
    `deskvr-layout-v2` (adds tilt, turn, aspect lock, minimized); v1 text still loads.
65. **Drag and drop between Windows displays.** A long-press drag on a PC screen holds the left button; if the
    hand moves onto *another* PC display's screen, the cursor is sent to that display (button still down)
    and the release lands there, so Windows itself carries the window, file or text across. Works for
    whole displays, not single shared app windows.

## Pass 3: display management from the headset

66. **Resolution, refresh rate and portrait orientation of a Windows display are set from the headset**
    (the *display* button on a PC display's top pill). If the screen's shape no longer matches the picture
    (freeform-resized or rotated to portrait), it asks Windows for the listed mode closest to that shape,
    turning the display 90° for portrait; otherwise it steps to the next bigger listed resolution. Refresh
    prefers 60 Hz (the stream never exceeds 60 fps). The companion uses the documented
    `ChangeDisplaySettingsExW` with a `CDS_TEST` dry run first, only modes the driver lists, sizes capped at
    4K. No admin rights needed. **Only virtual displays by default** (`display_changes` in config.json:
    `virtual`/`all`/`off`) so the headset can never blank your real monitor. Verified in CI only as far as
    reading modes on a GitHub Windows VM; actually changing a mode was not run there.
67. **Virtual monitor count from the headset** (PC picker: *Fewer virtual* / *More virtual*). The headset only
    *asks*: the PC window shows the same install plan as its own button and needs your OK, then Windows asks
    for administrator permission. Console mode refuses. Honest limit: UAC appears on Windows' secure desktop,
    which screen capture cannot see, so you have to lift the headset to answer it.
68. **Unticked monitors are now really unshared.** The PC window's "What the phone can show" checkboxes were
    saved but not enforced, and the window crashed on start (`MAX_VIRTUAL_MONITORS` and `disabled_monitors`
    were referenced but never defined; CI only started the exe headless). Both fixed; `/monitors` hides and
    `/video`/`/stream` refuse an unticked display, and CI now builds the PC window on a Windows VM.

69. **Windows keyboard focus follows the headset's focus.** When you touch or grab a PC display's screen, the
    companion brings the window you see in the middle of that display to the front (`WindowFromPoint` +
    `SetForegroundWindow`, with the standard Alt-tap when Windows' foreground lock refuses). So a keyboard
    plugged into the PC, or the phone's Bluetooth keyboard, types into the screen you're working on. Needs
    mouse/keyboard control turned on in the PC app, like all input.

## Pass 4 (December 2026): ghost hands, thin client, cable first, keyboard-and-mouse mode

70. **Ghost hands are the default look.** White, see-through hands with a brighter outline and faint lines
    where fingers lie over each other or the palm (so a fist still reads as fingers), the look of headset
    "passthrough hands". Built from the same 21 tracked points as the camera cut-out, so it needs no camera
    picture and shows with passthrough off too. One shader branch; the formula lives in core
    (`HandMaskShape.ghostAlpha`) and is unit-tested. A held window makes the hand a little more solid.
    Real / Skeleton / Both / Off stay in Settings. No Meta assets or code are used: it is drawn from scratch.
71. **The hand model runs on the PC (thin client).** The phone sends each 640 x 480 camera picture as a JPEG
    (about 35 KB) over the same encrypted link to `wss://PC:8766/hands`; the PC runs MediaPipe's hand
    landmarker (Apache-2.0, `mediapipe==1.3.0`, model bundled in the exe) in VIDEO mode and answers with the
    21 points per hand. The phone then does exactly what it did with its own results. At most 2 pictures are
    in flight; a newer one replaces an unprocessed older one on the PC. If the PC can't (old PC app, no
    model, PC stops answering for 1 s) the phone loads its own model and carries on; it tries the PC again
    later. While first connecting the phone waits up to 3 s rather than loading its model for nothing.
    This changes the brief's split (it put MediaPipe on the phone); Dylan asked on 9 Dec 2026 that the PC
    do the heavy work. Rendering, video decode, head tracking and passthrough must stay on the phone: they
    are what a headset display has to do locally.
72. **Browser, Claude and YouTube open on the PC.** Picking them from the menu opens the page in the PC's
    default browser, moves that window onto the PC display you are using (or the first shared one, which is
    then opened in the headset) and maximises it there. Only http(s) addresses are accepted. The phone's
    own web engine is still there (Settings > "apps on PC" off) and is used if the PC can't be reached.
73. **The USB-C cable is the default connection.** New settings key (`pc_connection_v2`), so existing phones
    switch too. Pairing tries the cable (127.0.0.1 through `adb reverse`) first and Wi-Fi only if no cable
    answers. The PC window has a "USB-C cable" card with live status and a **Get USB tools** button that
    downloads Google's free platform-tools (adb) into `%LOCALAPPDATA%\DeskVR\platform-tools` after you agree
    to Google's terms; the zip is unpacked defensively (only `platform-tools/` files, no paths outside).
    adb is not bundled because Google's SDK licence restricts redistribution.
74. **Keyboard-and-mouse mode.** Hand tracking can be turned off (Settings, or Ctrl+Alt+Shift+H on the PC);
    the camera then only shows passthrough. The PC's own keyboard and mouse drive the screens. Three things
    make that usable: (a) the PC now **draws the mouse pointer into the video** (Desktop Duplication and
    GDI leave it out, so it was invisible in the headset; a pointer move alone now sends a frame); (b) the
    screen you look at steadily for 450 ms becomes active, and the PC moves its mouse pointer onto that
    display and brings its top window forward (`/pointer/to`), so you don't have to know how Windows
    arranged the virtual displays; (c) **PC keyboard shortcuts** for the headset, delivered by a long poll
    (`GET /events`) so they work over the cable: Ctrl+Alt+Shift + arrows (move), Page Up/Down (distance),
    +/- (size), Enter (press what the centre ring is on), M (menu), R (recenter), H (hands). Ctrl+Alt+arrow
    alone was avoided because Intel graphics drivers rotate the screen with it. A headset that connects
    later never replays old key presses.
75. **One WebSocket server, always on.** Port 8766 now always runs (for `/hands`); `/control` (mouse and
    keyboard injected from the headset) is still refused with 4003 unless "Allow mouse and keyboard
    control" is ticked. Pointer-to-display and opening a web page need only the pairing token, like viewing.
76. **Resize tool fixes.** (a) A corner grab is now measured from where the fist closed, so the screen no
    longer jumps to the hand's position when the grab starts a few centimetres inside the corner (the hover
    target is forgiving by design). (b) With the aspect lock on, the old maths took the larger of the width
    and height changes, so moving the hand only sideways (or only up/down) inward could never make a screen
    smaller; the change is now measured along the corner's diagonal. (c) Free (unlocked) resize follows width
    and height separately from the same anchor. Unit tests cover all three.
77. **Steadier camera for tracking.** The camera is held at 30 fps when it offers a fixed 30 fps range (in a
    dim room auto-exposure otherwise drops to ~15 fps with long, blurry exposures), and digital video
    stabilisation is forced off (it shifts the picture, which would misplace hands).

## Hardware test on Dylan's laptop + Galaxy S23 (10 Dec 2026)

78. **Two-hand resize is the main way to resize (Dylan's call).** A fist from each hand on the same screen,
    then pull apart or together: the sideways gap between the hands sets the width and the up-down gap sets
    the height, so a screen can be reshaped wider or taller. With the shape lock on, both sides scale
    together. An axis the hands started almost level on (under ~6 degrees apart) is left alone. One-hand
    corner resize stays as a second way.
79. **Ports are never shared.** The PC app binds exclusively on Windows and moves to the next free pair
    (8775/8776, ...) when another program owns 8765, because Dylan's laptop had one on 127.0.0.1:8765 and
    SO_REUSEADDR would have let both listen.
80. **Android 17 local network permission.** targetSdk 37 blocks LAN broadcasts with EPERM until
    `ACCESS_LOCAL_NETWORK` is granted; it is now declared and asked for. Cable pairing never needed it.
81. **Hand pose logging.** Each change of the raw pose is logged with its finger measurements, because
    the web (menu) pose failed on hardware with nothing in the log to say why.

82. **Gesture thresholds from real hands.** The first thresholds (fist below 1.00, finger out above 1.35)
    were never measured on hardware. Logged on Dylan's S23 with PC hand tracking: fists read 0.13-0.56,
    stretched fingers 0.95-1.35, so every hand was a "fist" and the web pose could never fire. Now: fist
    below 0.62 (release above 0.80), finger out above 0.80 (pinky 0.72), web-pose curl below 0.65, pinch
    needs the index above 0.55. The saved grab-sensitivity key moved to v2 so old saved values are dropped.
    RealHandThresholdsTest replays the logged numbers.
83. **First start opens the PC's monitors**, not a phone-side web page, and Google is the default search.
84. **Clicks forgive a natural pinch.** Click time limit 450 ms (was 300), long press 700 ms (was 550),
    drag slop 2.5 degrees (was 1.2). On real hardware many ordinary pinches lasted 300-450 ms or moved
    more than 1.2 degrees while the fingers closed and opened, so they were dropped or became tiny
    scrolls. Not yet re-tested on hardware. Settings version 5 resets saved click timings to these.
85. **Mouse buttons never stay stuck.** The PC lets go of any held button when the headset's control link
    drops, and a cancelled drag lets go where the pointer was, not at the screen's centre.

## Pass 5 (December 2026): brief audit, position tracking, launch check, DeX

86. **Position tracking (6DoF) is now an option, with ARCore as the only camera owner.** This replaces the
    "not shipped" in 54. The old blocker was a camera conflict: ARCore, CameraX passthrough and hand
    tracking each wanted the camera. Now, with *Settings > Passthrough > Position tracking* on, ARCore
    opens the rear camera alone and everything else uses its pictures: its GPU picture (up to 1920 wide,
    same shape as the CPU picture) is the passthrough, its CPU picture (about 640 x 480, 30 fps) goes to
    hand tracking on the phone or the PC exactly as before, and its camera pose gives the head position.
    Head **rotation** still comes from the rotation sensor (several hundred Hz, predicted one frame ahead),
    because ARCore's 30 Hz poses would make turning your head feel late. `PositionFusion` (core, unit-tested)
    turns ARCore's movement by the measured heading difference between the two, eases the 30 Hz steps,
    holds the position when ARCore loses tracking and continues without a jump when it comes back, ignores
    relocalisation jumps and clamps to 1.5 m (seated use). Off by default: it costs battery and heat, ARCore
    needs texture in view (a blank wall stops it), it always uses the main camera (no ultrawide), and the
    first use may ask to install Google Play Services for AR (free). If ARCore is missing, refused or fails,
    DeskVR says so in the headset and carries on with rotation only. **Not tried on a phone.**
87. **The phone app is launched on an Android emulator in CI** (`android-launch` job,
    `tools/emulator_launch_check.sh`): x86_64 Android 11 with ARM translation, software GPU and a fake
    camera. It installs the debug APK, opens the phone screen, then the VR view (a debug-only intent extra),
    and fails if DeskVR crashes or isn't the running activity. Screenshots and the log are kept. This proves
    the app starts; it says nothing about speed, the real camera, sensors or the lenses. The VR view runs
    with hand tracking off there: the first run showed the emulator's ARM translation aborting inside
    MediaPipe's inference (`Arm64WriteToFpcr`, a CPU register it can't emulate). That is the emulator, not
    DeskVR; a real S23 runs the arm64 code natively. Later runs never finished booting the emulator on
    GitHub's 2-core machines (private repos get 2 cores), so the job now runs only when started by hand
    (Actions > Build and test > Run workflow) instead of on every push.
88. **Samsung DeX stays out of the Windows-first design** (brief section 5 asked for the reasons). What DeX
    is on the S23 today: a desktop for an **external** screen, over a USB-C to HDMI/DisplayPort cable or
    wirelessly to a Miracast TV/monitor; the phone itself becomes a touchpad. "DeX for PC" (DeX in a window on
    Windows) was dropped from One UI 7, and One UI 8 rebuilt DeX on Android 16's desktop mode. Advantages:
    real Android apps in resizable windows, keyboard and mouse support. Limits for this project: DeX runs
    Android apps, not Windows; it needs a second display, which a phone in a VR case doesn't have; it gives
    one desktop, not several independent monitors; and it can't be a substitute for Windows virtual displays,
    which the brief rules out. So it adds nothing to the PC mode. A separate, PC-free DeX mode is Dylan's
    next request and gets its own investigation (whether an app can show the DeX desktop inside its own VR
    view is the first question; Android normally puts DeX only on a physical or Miracast display).

89. **Position tracking is on by default (Dylan's choice, 10 Dec 2026).** On his S23 the screens shifted
    whenever the phone moved sideways or forwards, because only rotation was tracked. PR 8's ARCore
    position tracking (86) is merged into PR 7 and turned on (new settings key, so his saved "off" doesn't
    stick). Rotation-only stays available in Settings and is the automatic fallback. Not yet tried on his phone.

90. **Sharper screens.** Streaming screens are sent at least 1080 px tall (a 1080p virtual monitor at its
    full size) instead of following their apparent size down to 540-720 px, and the default bitrate is
    0.16 bits per pixel (about 10 Mbit/s for 1080p30, was 6). Fewer size steps also means fewer stream
    reopens. The decode budget still shrinks streams when many are open. Not yet seen on Dylan's phone.

91. **Hands in front of screens (Dylan, 10 Dec).** Reverses the earlier "hands behind screens": the hand is
    drawn after the screens, always in front. The default ghost hand is see-through (30%), so the screen
    stays readable through it and nothing cuts a hole in the picture.
92. **Flashing PC screens fixed at the cause.** Letterbox bars and the picture were drawn on the same curved
    surface with depth writes on, so the picture lost the depth test in patches (seen frame by frame in a
    screen recording on Dylan's S23). The bars no longer write depth. Not yet confirmed on his phone.

93. **Hands dropping out with position tracking on (10 Dec log).** In 13 minutes the phone saw a hand only
    16 times; its busiest thread was converting ARCore's camera picture for hand tracking, with 200 MB of
    memory left. The picture is now subsampled to ~640 px while converting (the hand model and the PC use
    640 px anyway) into reused buffers. Hands now count as lost after 2.5 result gaps (200-600 ms) instead
    of a fixed 200 ms, so a slow tracker no longer hides the ghost hand and drops grabs between results.
    Fists vote over the last three results (two fists start one; a held fist needs two non-fist results in a
    row to end), because his fists came through as FIST, OPEN, FIST. The log now records grab start/end and,
    every 5 s, hand results per second and the share with a hand. Not yet confirmed on his phone.

94. **Your real hand in front of the screens; PC hand tracking only when it is faster (10 Dec, 673fe07 test).**
    Hands were drawn after the screens with depth testing off, but only as a pale 30% ghost: against a white
    web page it all but vanished, and the camera picture of the real hand sat behind the screen, so the hand
    still looked behind the monitor. Now, with a camera picture, the real hand is drawn over the screens at
    85% plus a light outline (the ghost shape alone is kept for passthrough off). The 673fe07 log showed grabs
    starting but all ending "LOST": tracking had moved to the busy laptop (100 ms to 5 s an answer) while the
    phone managed 30 a second at ~33 ms. A PC slower than 90 ms an answer is now skipped for a minute, and a
    held window waits 600 ms (was 300) for a lost hand to come back. After his 673fe07/acaa73a recording the
    hand is drawn last of all (the app menu had covered it), and a slow PC is retried only every 10 minutes
    and never mid-grab (the 1-minute retry dropped a grab). His phone had hand look "Real" saved from an
    earlier test; the setting key moved to hand_look_v3 so everyone starts on the in-front hand, both looks
    draw the outline, and the log reports every 5 s whether the hand pass ran and with how many hand shapes.
    Not yet confirmed on his phone.

95. **Easier clicks (hand-controls sweep, 10 Dec).** Closing a pinch moves the fingertip itself, and a 2.5
    degree drag slop turned many clicks into tiny drags (no click on a video or text box). The slop is now 4
    degrees, doubled in a pinch's first 200 ms. A pinch that turns into a fist within 150 ms is a fist forming
    and is cancelled; a longer one whose release reads as a fist for a moment still clicks (it used to be
    cancelled, losing the click). A hand that blurs out for a moment while closing into a fist keeps
    its hover memory, so the fist still grabs. Not yet confirmed on his phone.

96. **Hand cursor, twist to tilt, screens overhead (Dylan, 10 Dec: "it should be like the MetaQuest").**
    Like a headset's hand tracking, a cursor ring now shows on the surface where a pinch will click, shrinking
    into a dot as the fingers close; it is drawn over everything, the hand included. Hands are drawn after
    the screens and the menu (hands in front is a hard rule: without it he can't see where he clicks).
    Twisting a held fist like a knob tilts the window (clockwise: top away; anticlockwise: top toward you),
    after a 12 degree dead zone so ordinary moves never tilt, up to flat either way. Screens can now be moved
    up to 85 degrees above or below you (was 69), so one can lie flat on the ceiling. Not yet confirmed on
    his phone.

97. **Recenter tidies the screens (10 Dec).** The Home button was only on the dock, not the hand menu, and
    Dylan's screens were scattered, tilted and odd sizes. Like a headset's recenter, holding an open palm
    toward the camera for 1.5 s now also brings every screen back in front of you: PC screens in the desk
    preset, upright, others on a row below. Not yet confirmed on his phone.

98. **Forgiving grabs, face-you tilt, scroll where you point (ff1c792 log, 10 Dec).** 23 of his 29 grabs
    ended "LOST" after 0.5-5 s, six of them with the hand a steady fist. Cause: after a single missed result
    the stray-hand gate treated the hand as new, and a fist (narrower palm) reads over 0.8 m away, so it was
    refused again and again. A hand seen in the last second, or holding something, now passes at once. Like a
    headset, a grab now lasts until the hand opens: relaxed or pinch readings keep the window moving (a hand
    relaxed for 500 ms lets go), and a hand gone from view holds the window for 1.5 s (was 0.6 s). Twisting
    to tilt was hard, so a moved window now turns to face you by itself (overhead: flat on the ceiling); the
    twist only adds extra lean (8 degree dead zone, x1.5). Scrolling now moves the PC pointer to where the hand
    points first (it scrolled wherever the pointer was last left), and a notch takes 3% of the screen (was 4%).
    Not yet confirmed on his phone.

99. **Screens no longer swing with head turns (position tracking).** The heading difference between the
    rotation sensor and ARCore was followed at 2/s all the time, but the sensor runs 50-100 ms ahead of the
    camera, so during every head turn the difference swung and the whole room turned a little with it. It is
    now followed only while the head is nearly still (under 0.2 rad/s), at 0.5/s, which still absorbs the
    sensor's slow drift. Not yet confirmed on his phone. ARCore also lost tracking 54 times in his last test
    (few features); the position is held during those, so the screens pause rather than slide.

100. **Hand in front, made solid (Dylan's top priority, 10 Dec).** His ff1c792 screenshot showed the hand
    over the YouTube window as a pale, see-through shape with soft edges, and he said it "works kind of, but
    not really well". The camera hand is now fully opaque over the screens, carried by a roomier shape (1.45x)
    than the outline: the hand result is a few frames older than the picture, so a snug shape cut fingertips
    and edges off a moving hand and let the screen show through. A thin band of real room around the hand is
    better than a chopped hand. The click cursor is bigger and high-contrast (white ring, dark edge, solid dot
    when pinched). Not yet confirmed on his phone.

101. **Streams survive the laptop sleeping (ff1c792 log).** Four minutes into his test the laptop locked and
    went into Modern Standby for 13 minutes; afterwards no stream ever decoded again (255 reconnects, the
    encoder started each time but the phone timed out). The PC app now asks Windows to stay awake with the
    display on while a headset watches (SetThreadExecutionState, per stream thread), and a hardware encoder
    that takes 45 frames in a row without producing anything is treated as dead: the stream ends and later
    streams use the next encoder (software x264 at worst) until the app restarts. Untested on his laptop.

102. **The phone stops hammering a slow PC (11 Dec install check).** With VR running, the PC app sat at
    90-100% of a core and took 4-28 s to answer; every video stream timed out (8 s) before it started, so
    no PC picture arrived. The phone's PC hand-tracking link failed ("Read timed out") and was re-opened
    every 8-10 s, and each re-open made the PC load its hand model again. After two failed links in a row
    (or answers slower than 90 ms) the phone now uses its own model and leaves the PC link closed for 10
    minutes. The video read timeout is 20 s (was 8 s). The saved hand look on his phone was "Real"; both
    looks draw the solid hand in front with the outline, so that is fine. Untested until the next build.

103. **Forgiving pinch-to-click and one-hand resize (Dylan, 11 Dec: "fix the pinching to click", "the screen
    resizing does not work").** A still pinch released after the 450 ms click window used to be thrown away
    (no click, no right-click): now any pinch that didn't move or reach the long press is a click. The long
    press (right-click) waits 900 ms (was 700) so a slow pinch isn't a right-click, and a held pinch now ends
    only above 0.65 palm widths (was 0.60), so it doesn't break mid-click. (Loosening the curled-pinch close
    threshold to 0.36 was tried and rejected: his logged fists read 0.34 and became pinches.) Gesture settings
    version 6 so these defaults replace the saved ones. One-hand resize no longer needs the small corner
    handle that only appears after a hover: a fist in the outer fifth of a window in both directions (a
    corner region) resizes. Two fists on one window still resize too. Untested on his phone.
104. **Two-hand resize survives tracking flicker (Dylan, 11 Dec: two-hand resize "does not work").** The
    stretch maths only ran on frames where the LEFT hand was a tracked fist, so whenever that hand flickered
    out of tracking the window froze, and when it came back the stretch restarted from the wrong size (a
    jump). Now it runs whenever both hands hold the window, using a briefly lost hand's last position, and a
    returning hand restarts the stretch from where both hands and the window are now. Test:
    twoHandResizeKeepsWorkingThroughATrackingGap. The phone log now says SCALE when the second fist joins.
    Untested on his phone.
105. **Four fixes from Dylan's 11 Dec test ("monitors move once I've already dropped them", "clicking does
    not work properly", "you can barely control the tilting", recenter "does not work").** No phone log was
    available (laptop offline), so each was traced in the code. (a) Screens moving after a drop: with
    position tracking the room's heading kept slowly following the rotation sensor, which drifts, so the
    whole room turned a few degrees while he sat still. The heading difference now settles for one second
    of stillness after start or recenter and is then locked; the view follows ARCore's room-anchored camera.
    Also, opening the hand shifts the palm for a few frames before "open" is recognised, and a relaxed hand
    drifts for up to 0.5 s; the window followed both. On release it now goes back to where it was 150 ms
    before the hand opened (or the last firm-fist frame). (b) Clicking: the pinch is recognised a few frames
    after the fingers start closing, by which time the aim has slid, and a closing hand that reads as a fist
    for one frame lost its hover so the pinch hit nothing. A pinch now uses the aim from about 120 ms
    earlier (PrePinchAim; the pinch-drift idea from the MIT-licensed Mixed Reality Toolkit, no code copied).
    (c) Tilt: the twist is smoothed and moves the window in 15-degree steps with hysteresis (gain 1.0, was a
    jittery continuous 1.5x). (d) Recenter: the 1.5 s palm hold restarted on any single flickering frame, so
    it almost never completed; gaps under 0.4 s now pause it instead, an open hand with its palm to the
    camera counts even with the thumb tucked, and the hand menu has a Recenter button as a sure fallback.
    Tests: screensStayPutWhileTheSensorDrifts, aDroppedWindowStaysWhereItWasWhenTheHandOpened,
    aRelaxedReleaseDoesNotDriftEither, twistingAHeldFistTiltsTheWindowInSteps, aPinchClicksWhereYouPointedJustBefore,
    recenterPalmHoldSurvivesFlicker. Untested on his phone.
106. **Every stage-6 measurement is recorded (12 Dec, brief re-check).** The phone's session report (see the
    error sweep in BUILD_REPORT) now also holds phone CPU use (/proc/self/stat), phone GPU busy (Adreno's
    kgsl file, only where the phone lets apps read it, never estimated), head sample age, per-display
    bandwidth, network round trip, and the PC's own numbers from `/stats`: CPU and memory via psutil 7.2.2
    (BSD-3, reused rather than written), GPU 3D use via Windows' built-in "GPU Engine" counters (typeperf;
    no free Python library reads GPU load across NVIDIA, AMD and Intel), and per-display capture and encode
    times.
107. **App windows stream as H.264 (12 Dec).** Shared app windows were MJPEG only, visibly softer than
    displays. `/video?source=window:HWND` now encodes the PrintWindow picture with the same encoder chain at
    the window's own shape. The encoder has a fixed size, so when the window changes size the PC ends the
    stream and the headset reopens it at the new shape (a short pause rather than a stretched picture). The PC
    marks these streams with an `X-DeskVR-Source` header; a PC without it (older build) would ignore
    `?source=` and send display 1, so the headset then falls back to MJPEG. Tests: three in
    test_server_http.py. Not tried on a real PC window.
108. **The real mouse pointer shape (12 Dec).** Screens showed a fixed arrow even over text, so you couldn't
    tell where a click would land in a text box. The PC now reads the pointer's current shape handle and has
    Windows itself paint it (DrawIconEx) once on black and once on white; the difference gives colour and
    transparency, including the inverting text cursor, which is drawn dark so it shows on white pages. Shapes
    are cached per handle, a shape change re-sends the frame, and the old arrow remains the fallback. Pure
    maths tested everywhere; drawing the real arrow and text cursor is tested on the Windows CI machine.

109. **Goggles test, 12 Dec: no tilt, pinch hysteresis, PC-offline notice.** Dylan decided screens are never
    tilted or rotated ("The monitor should always be just straight ... No rotating them at all"): the twist
    tilt, the orientation and portrait-rotate buttons are gone, saved tilts are ignored when drawing, and
    since an upright screen overhead can't be read, screens go up or down at most 1.0 rad (was 1.48). His
    log showed no PC connection at all (the laptop app wasn't running), so PC clicks could not have worked;
    the headset now says "Can't reach your PC" at start. It also showed every pinch reading tight
    (0.28-0.39) for only one or two samples and then 0.43+ with the fingers still together, so no pinch ever
    passed the debounce: the classifier now keeps a starting pinch until the fingers clearly open (the same
    0.65 release threshold as a held pinch). Test: aPinchThatReadsLooseAfterItsFirstSampleStillPinches.
## Phone-only Samsung DeX mode (12 December 2026)

Dylan asked (9 Dec) for a mode that drops the Windows PC and runs everything from the S23 alone,
chosen on the menu before starting. He accepted one real desktop plus floating DeskVR windows (not
three independent monitors) and Android apps instead of Windows apps. Numbered DX so they can't
collide with the hardware-testing thread's numbers.

110. **Clicking, found from the goggles log (12 Dec).** The phone saw the pinches and aimed them at the screens,
    but Dylan holds each pinch 1-8 s (0.95 to 8.4 s in the log, none under 0.9 s). A held pinch became a
    right-click (long press at 0.9 s) or, as the hand drifted past the 4 degree slop over those seconds, a
    scroll; on web and DeX screens the finger went down on pinch-down, so a held pinch was an Android long
    press. Never a left click, while scrolling worked. Now, like a headset: a pinch that didn't deliberately
    move is a left click when released, however long it was held (no right-click by holding); the drag
    reference follows slow drift (0.8 s) and the slop is 6 degrees, measured from the head so head movement
    with goggles on doesn't count; web and DeX screens get a quick tap on release instead of a long touch.
    8 of his 21 screen pinches landed on the grab bar or a corner handle just outside the picture (mostly
    video controls at the bottom): a pinch there now clicks the nearest edge of the picture. The phone logs
    each touch outcome ("Touch PC_MONITOR 3: Click") and the PC logs each mouse press and release, so the
    next test proves where clicks go. Gesture settings version 7. Test: HeldPinchClickTest.

111. **A pinch that curls into a fist doesn't grab the window (12 Dec YouTube test).** Two of Dylan's pinches on
    YouTube tightened into a fist 0.5-1 s later; the fist then started a window grab, so instead of a click
    the window moved. A pinch-click that ends as a fist now still clicks, and no grab can start while
    pinching or for 0.7 s after a pinch-click; to move a window, open the hand first, then make a fist (as
    before). (That test ran on the older build, where a held pinch was also a long touch on the web page;
    decision 110 already fixed that.)

112. **Largest screen size doubled (Dylan, 12 Dec: "the max size should be double the size that it is right
    now").** Resizing now goes up to 100 in per side and 110 in diagonal (was 50 and 55), with 70 and 90 in
    added to the size button's steps; the smallest size (phone, 5 in diagonal) is unchanged. This replaces the
    brief's ~45 in top end at his request. The Maximize button still makes a 45 in screen in front of you.

113. **Picture quality raised toward the phone's real limit (Dylan, 16 Dec: "my phone can do 4K, so it should
    be possible for everything to be 4K").** The S23 records 4K, but its *screen* is 2340 x 1080, so in a
    headset each eye gets 1170 x 1080 pixels. Nothing shown in the headset can be sharper than that; 4K
    *recording* and 4K *display* are different things. What was actually losing detail, and what changed:
    - **Eye pictures are now supersampled (default 1.5x, up to 2x).** The lens pre-distortion stretches the
      middle of each eye picture by about 1.9x with the default lens values (Optics.fill = 0.53), so a 1:1
      eye buffer was upscaled exactly where you read: ~620 real pixels across the centre. At 1.5x the centre
      is drawn from ~930. Standalone headsets do the same (render above panel resolution, scale down when
      busy). `DynamicResolution` steps it down 0.1 at a time (never below 1.0) when the frame rate falls
      under 90 % of the screen's refresh or the GPU is over 90 % busy for 2 s, and caps it when Android
      reports the phone getting hot (MODERATE: one step down, SEVERE: 1.0). New settings key
      `render_scale_v2`, because every phone that ever saved settings held 1.0 under the old key.
    - **Camera passthrough 1920 x 1440 (was 1280 x 960); ARCore takes its largest texture (was capped at
      1920 wide).** The camera picture spans ~70 of the eye's 90 degrees, ~1370 px of a 1.5x eye buffer,
      so 1280 was being stretched. Not 4000 x 3000: an external camera texture can't have mipmaps, so a
      3x shrink shimmers, and the extra detail can't reach a 1080-pixel-tall screen; it would only add heat.
      Setting "Sharp camera view" goes back to 1280 x 960. The single camera's focus and its distance from
      the eyes limit sharpness too; pixel count does not fix those.
    - **PC screens can stream at 1440p and 4K.** Steps now go to 2160; the headset asks for 4K only when a
      screen is so big in view that 1440p would be stretched (taller than about the whole eye picture),
      and the PC never upscales, so 4K needs the Windows display itself set to 4K (Display settings or the
      headset's resolution button). Companion cap 3840 x 2160 (old config.json files with the old
      2560 x 1440 cap are lifted once); with no GPU encoder it stays at 1440p because libx264 can't do 4K30
      on a laptop CPU. Bitrate stays 0.16 bit/pixel: 4K30 is ~40 Mbit/s, fine over the USB cable.
    - **Decode budget comes from the phone's decoder, not a fixed number.** The old fixed 110 Mpix/s shrank
      three 1080p monitors to 900p. Now it is three quarters of what the hardware H.264 decoder reports
      (maker-measured achievable frame rates, else certified performance points; `DecoderCapability`),
      falling back to 4 x 1080p30. Logged in the session performance report with the eye-buffer size,
      render scale and camera width, so the first headset session gives the real numbers.
    Nothing was pulled in from other projects for this: it uses Android's own MediaCodec, CameraX and
    ARCore APIs, and the dynamic-resolution rule is a few lines. **None of it is tried on the S23 yet.**

113. **Web taps look like a real finger.** A pinch-click on a web screen now holds the finger down for about
    60 ms (DOWN and UP used to be sent back to back with no gap) and marks the touch as a finger with
    pressure, as a phone's touchscreen does; each web DOWN/UP is logged (DeskVR-Web) so a test shows whether
    taps reach the page. Idea from how Wolvic (MPL-2.0) feeds GeckoView touches; no code copied.

114. **Pinch rules moved into core and tested end to end.** When a pinch starts, ends, is cancelled as a forming
    fist, or blocks a grab now lives in PinchLifecycle (core), used by the headset. PinchScenariosTest drives
    Dylan's logged finger measurements through the classifier, PinchLifecycle and PinchTouch at 30 results a
    second: a quick pinch, an 8 s shaky hold, a pinch that reads loose after its first sample, a pinch curling
    into a fist (clicks, no grab), a forming fist (no click), a swipe (scroll), two clicks in a row. Not
    provable without the phone: the camera tracking itself, and what YouTube, Windows or a phone app does
    with the tap.

DX1. **Samsung's own DeX can't be the picture; DeskVR builds the same thing.** DeX (One UI 8 rebuilt
     it on Android 16's desktop mode) starts only on a physical HDMI/USB-C or Miracast display; no app
     can host it in its own view (see 88). So DeX mode makes its own phone desktop: a virtual display
     with Android apps in resizable windows, drawn into the headset. The label says "Samsung DeX mode"
     because that is what Dylan asked for by name; README 5e says plainly what it is.
DX2. **Shizuku (API: MIT; app: Apache-2.0, free) gives the needed rights without a PC or root.** An
     ordinary app may only make private virtual displays, and Android refuses to open other apps on
     them (only apps marked "allowEmbedded" may). A trusted display needs the shell user's rights.
     Shizuku starts once per phone restart through Wireless debugging on the phone itself, then runs
     DeskVR's helper (`DexUserService`) as the shell user. Alternatives rejected: root (not on his
     phone), a PC with adb (the mode is PC-free), writing our own wireless-adb pairing (Shizuku is the
     maintained, solved version of exactly that; Dylan asked to reuse rather than rebuild).
DX3. **Display and input code follows scrcpy (Apache-2.0).** Flags per Android version as in scrcpy's
     `--new-display` (public, presentation, own content only, trusted, own focus, always unlocked,
     destroy content on removal; the desktop also gets system decorations), a context that names the
     shell package, `injectInputEvent` with `setDisplayId`, and the IME placed inside the display
     (`setDisplayImePolicy` LOCAL) so a text box's keyboard shows in the headset, not over the VR view.
     Credited in THIRD_PARTY.md. scrcpy's own server isn't used: it encodes video for a PC, while here
     the display draws straight into a DeskVR SurfaceTexture (passed over the binder): no encoding,
     no copy beyond the usual mipmapped texture copy.
DX4. **One desktop plus up to three app windows (4 phone displays at most).** Apps open on the
     desktop in freeform windows when the phone supports them (Samsung does), otherwise full-screen;
     "Own window" gives an app its own floating screen. Every display costs phone GPU time, so 4 is the
     cap. Desktop: 1600x900 at 220 dpi ("Bigger text", default, readable in a headset) or 1920x1080 at
     180 dpi ("More space"); app windows 1280x800. The picture keeps its shape (letterboxed) when a
     screen is resized, like PC displays.
DX5. **Input is touch, not mouse.** A pinch is a finger on that display: tap, long press and
     pinch-drag scrolling are each app's own touch handling, so they behave like on the phone. Back is
     a button on the screen's top bar (Android's Back for that display). Keys from a Bluetooth
     keyboard, DeskVR's keyboard and dictation go to the focused phone display.
DX6. **Same hands, same rules.** DeX screens are ordinary DeskVR screens, so hands are drawn in front
     of them, and moving (fist), two-handed resize, tilt, minimize and layouts all work unchanged. Hand
     tracking always runs on the phone in DeX mode (there is no PC). Everything in the Apps panel is
     reachable with one hand (Dylan tests holding the phone in the other).
DX7. **Menu and dock: "Apps" replaces "PC Screen" in DeX mode.** Browser, Claude and YouTube open in
     the phone's browser on the DeX desktop (as PC mode opens them on a PC screen); without the helper
     they open as DeskVR web screens. Generic icons only: no app logos are drawn.
DX8. **Nothing is left running.** Leaving VR stops the helper; its displays and the apps on them
     close (the same lesson as the PC's virtual displays left on). If DeskVR crashes the helper notices
     (binder death) and does the same. When VR is only paused, the displays stay and reconnect to the
     new GL context, so apps keep their state. DeX mode keeps its own saved layout, separate from the
     PC layout; workspaces skip screens of the other mode.
DX9. **Without Shizuku DeX mode still starts**, with DeskVR's web screens only, and the start screen
     shows the setup steps (Get Shizuku, Open Shizuku, Allow DeskVR), re-checked every 2 s.
     **Not tried on a phone:** the trusted display, app launching, injection and the keyboard
     placement all depend on Samsung's Android build, and only the S23 can prove them.

## Recording what you see, and two more apps (16 December 2026)

R1. **Record = one first-person view, not the two lens views.** Dylan (13 Dec) wants videos of what he
sees for YouTube. The headset draws the scene a third time, from between the eyes (no eye offset, no lens
distortion), at 1920x1080 16:9, 30 fps, straight into the H.264 encoder's input surface on the same GL
context (the GLSurfaceView now asks for an EGL_RECORDABLE_ANDROID config). Same textures, same hands in
front, same passthrough: the video shows exactly the room, screens and hands he sees. H.264 ~16 Mbit/s +
AAC mono in an MP4, saved to the gallery (Movies/DeskVR) through MediaStore, so no storage permission.
A phone whose encoder refuses 1080p records 720p.
R2. **Sound = the microphone** (Dylan chose it on 16 Dec over silent or clean PC sound): his narration
plus whatever the phone speaker plays. Without the microphone permission it records silently and says so.
Clean PC/app audio would need the PC app to send its sound; not built.
R3. **Field of view follows the camera picture.** With passthrough on, the video is as wide as the camera
picture still fills (about the camera's own ~70 deg on the S23), so the dark void beyond the camera never
shows at the edges. With passthrough off, 90 deg.
R4. **Started and stopped from the dock** ("Record what you see" / "Stop recording"), like a headset's
camera button in its quick menu. A small pulsing red dot sits top-left in your view while recording; it is
not in the video. Leaving VR (home, call, screen off) stops and saves the recording. Toasts say when it
starts and where it was saved.
R5. **Disney+ and Instagram in the Spider-Man menu** (Dylan, 13 Dec). Browser-screen pages: on the PC's
own browser when paired (so Disney+'s copy protection works), on a phone browser screen otherwise. In DeX
mode the phone's own Disney+ / Instagram app opens on the phone desktop when installed. Original glyphs
(Lucide "tv-minimal-play" and "camera"), no logos. With seven buttons the menu is two rows (5 or fewer
stay one arc), no wider than the old five-button arc.

## Review sweep and two new hand controls (16 December 2026)

115. **Sweep of the newest work (recording, two-row menu, picture quality, DeX mode).** Found and fixed,
with tests where the code is plain Kotlin/Python. None of these touch pinch-to-click.
- *Recording lost the whole video when the microphone failed early.* The file only started once both the
  video and the sound tracks existed; if the microphone was taken (voice typing, a call) before the sound
  encoder produced its first output, the video waited for a sound track that never came and nothing was
  saved. Now the file starts with video only. A microphone read error mid-recording ends the sound track
  instead of spinning on empty buffers; the rest of the video is silent.
- *Disney+/Instagram in DeX mode could freeze the view.* The first press loaded the label of every app on
  the phone on the render thread (hundreds of ms). It now asks Android about that one app only.
- *Quick menu placed wrong with position tracking on.* The menu was placed "toward the midline" and turned
  to face the world origin, not the head; once you had moved, it could open on the wrong side of your hand
  and face away. It now measures from the head position.
- *DeX screens stayed black forever after the helper restarted.* When the Shizuku helper process died, its
  displays died with it, but each screen kept the dead display number and "reconnected" to nothing. Screens
  now notice, make a new display on the same surface (up to 3 times in a row) and say what is happening.
- *A stuck `am start` froze every later DeX call.* The 10 s limit never applied (the output was read to the
  end before waiting). Now it waits first.
- *A maximised app window on a 4K monitor was encoded at 4K in software.* The 1440p cap for PCs without a
  GPU encoder applied to displays only; it now covers shared windows too (one shared helper).
116. **Two new hand controls, picked from what gave trouble in testing, Quest-style, no pinch changes.**
- *Flick to keep scrolling (PC screens).* Scrolling "works but is still a bit hard": long pages needed many
  drags. Like a headset browser or a phone, letting go of a pinch-drag while the hand is still moving keeps
  the page gliding, slowing down on its own (exponential decay, 0.45 s time constant, at most 6 screen
  heights a second); any new pinch stops it. Release speed is a least-squares fit over the last 120 ms of
  hand samples (one step is too noisy at ~30 results a second); slower than 0.6 screen heights a second, or
  a hand that stopped before letting go, doesn't glide. Web screens and DeX apps already fling by
  themselves because they get real finger timing. Core: `KineticScroll`; wired into `PcScreenContent`'s
  scroll drag only (after the pinch has already been judged a drag, so clicks are untouched).
- *Both palms for half a second = quick recenter.* Recentering "didn't work" on 11 Dec and the one-palm
  hold takes 1.5 s, which tracking flicker often broke. Two open palms toward your face at once almost
  never happens by accident, so it can be three times quicker. Both palm rings fill together. The one-palm
  hold and the menu's Recenter button stay. Core: `TwoPalmRecenter` (same 0.4 s flicker grace as the palm
  hold).
- Considered and not built now: Quest's palm-up pinch-and-hold recenter (it is a pinch, so it would
  compete with clicking, and Dylan holds pinches for seconds); thumb-swipe "microgestures" (the relaxed
  curled hand they need reads as a fist here, which grabs windows); open-hand swipes (too easy to trigger
  while reaching).
117. **Not tested on hardware.** Everything in 115-116 is proven by unit tests and the CI build only.
## Virtual environments and screens pinned to the room (16 December 2026)

Dylan approved both on 16 Dec ("Numbers 2 and 3 are absolutely amazing"). His standing default applies
where he said nothing: behave like a Quest (behaviour only, no Meta/Horizon names).

E1. **Three places plus your room**: Mountaintop (summit above a sea of clouds, sunrise), Space (high
orbit, the Earth below and ahead: North America, Great Lakes, Hudson Bay), Cinema (dark auditorium,
red seats stepping down to a big unlit screen, warm wall lights). Chosen from a new dock button,
"Environment", which opens a popover of four cards (Your room / Mountaintop / Space / Cinema). The
choice is remembered (settings key `environment`). Default stays Your room, so nothing changes until he
picks one.
E2. **Procedural, baked once.** Each place is a GLSL program (`assets/env/env_*.glsl`). Running it per
pixel per frame would cost far too much, so on choosing it is rendered once into a 1024-per-face cube map,
one 64-row strip per frame (about a second, no frame held up), then drawn with one texture lookup per
pixel: cheaper than the passthrough it replaces. Cube map + mipmaps ~32 MB of GPU memory, freed when
going back to the room. Previews were checked by rendering the same GLSL in a desktop browser (WebGL2 =
the same GLSL ES 3.00); never seen on the phone yet.
E3. **Smooth cross-fade, never a cut** (core `RoomFade`): the room fades out over 0.7 s and back in over
0.35 s (faster in, because fading in is the "someone is talking to me" case), cosine-eased. The place
only starts fading in once it is baked.
E4. **Double-tap the goggles to see your room** (Quest-style), and again to go back. Detected from the
accelerometer (core `DoubleTapDetector`): two sharp jolts 90-450 ms apart after calm, each under 60 ms;
long bumps, head nods and fast head turns (gyroscope) never count. Only does something while a place is
chosen. While peeking, the camera picture is shown fully solid even if passthrough is off. Threshold
untuned on real goggles: every tap is logged as "Tap: N m/s2" (tag DeskVR-Taps). Settings switch
"Double-tap the goggles to see your room" turns it off. No hand gesture was added (the bug-sweep thread
owns new hand gestures; the double-tap can't collide with any of them).
E5. **Hands stay in front.** Hands are drawn after the place and the screens exactly as before, from the
camera picture, so in a place you see your real hands over everything (a headset's "passthrough
hands"). Nothing in the pinch/touch/click path changed.
E6. Recording follows what you see: in a place the video is 90 deg wide like passthrough-off.
E7. **Five more places (16 Dec, Dylan: "add five more... make some of them really crazy")**: Northern
Lights (frozen mirror-ice lake under green/violet aurora curtains), Deep Ocean (Snell's window overhead,
light shafts, caustics on sand, glowing jellyfish), Neon Grid (synthwave grid floor, striped sun, neon
wireframe mountains), Black Hole (rays bent step by step around a Schwarzschild hole: lensed accretion disk
with Doppler brightening, star field smeared into arcs) and Alien World (violet plain with glowing veins,
crystal spires, two suns, a ringed gas giant). Same method as E2: each is one GLSL file baked once into the
cube map, no downloads, all DeskVR's own code (noise is still webgl-noise, MIT). Icons are Lucide (ISC):
sparkles, fish, sunset, aperture, orbit. The Black Hole and Northern Lights bakes are the heaviest per strip
(about as heavy as Cinema); a bake stalls one frame per strip at most, then costs nothing.
E8. **Picker with nine places**: two rows of five cards (1000 dp wide, cards 124 dp tall), the short last
row centred, blurbs shortened to fit. Still a popover from the dock's Environment button; nothing else on
the dock changed.
E9. **A place you are in, not a picture (16 Dec, Dylan: "a full scene that I'm literally in, not just a
photo")**. Every place already covered the whole sphere, above and below. What a baked cube map can't give
is depth and movement, so two things are added on top of it. (a) The ground is looked up where each eye's
ray really meets it (core `Environment.floorY`, the shader's ground height; Mountaintop only within its
3.2 m summit), so the two eyes see it at its true distance and it slides correctly under you when you lean
or walk; sky, mountains and space stay at infinity, which is right for things that far away. (b) Things
floating around you in real 3D (`EnvParticles`, one GL_POINTS draw, all motion in the vertex shader): falling
snow on the frozen lake and blowing snow on the mountaintop, rising bubbles and specks in the ocean, sparks
over the grid, embers orbiting the black hole in its disk (hidden behind its shadow), spores on the alien
world, dust in the cinema. None closer than 1.3 m, so they never sit among your screens or hands. Space has
none: nothing near you in orbit.
E10. **Moving parts (Dylan: "have a couple of them moving... like actual snow falling")**. Besides the
particles, four places draw a live layer every frame (`env_<name>_live.glsl`, the bake leaves those parts
out with `DESKVR_BAKED`): the neon grid scrolls toward you and pulses with rolling light waves, the aurora
curtains ripple, the light patterns on the sea floor move and the shafts sway, and pulses of light run along
the alien veins. All loops are seamless and cost a few noise lookups per pixel; if a live layer fails to
compile on the phone, the place still shows, without movement. Not movable: the black hole's lensed disk
itself (the orbiting embers carry its motion), Space and the Cinema backdrop.

E11. **Five more places, chosen as a surprise (18 Dec, Dylan: "surprise me by adding a random 5 that you think
would be awesome")**: Volcano (a basalt ledge on a caldera rim 40 m above a lava lake; lava falls down black
cliffs lit from below; the lava's cracks flow and the glow breathes live; embers rise past you), Thunderstorm
(night prairie under a spiralling storm cloud, rain curtains, a far town's lights, wet grass and puddles;
lightning forks down somewhere around you every ~4.7 s, flickers with re-strikes and lights the clouds and
ground; rain falls around you), Warp Speed (the glass bow of a ship in hyperspace: blinding core ahead, violet
and blue tunnel, red glow behind; star streaks stream out of the core and specks rush past you in 3D), Crystal
Cave (a geode: hexagonal crystal clusters with three-faced shading jut from the shore and roof, mirrored in a
still lake; light waves roll through the crystals, the lake ripples, motes drift up), Cherry Blossoms (golden
hour meadow by a lake, ringed by blossom trees, mountains beyond; branch shadows sway over the grass, the lake
glitters toward the sun, petals tumble down). Chosen to differ from the first nine: fire, weather, speed,
underground, and one bright, calm daytime place (most of the others are night). Every one has ground at true
per-eye depth (Volcano only on its 4 m ledge, Warp only on its deck), a live layer and particles. All DeskVR's
own GLSL on the shared webgl-noise (MIT); icons are Lucide (ISC): flame, cloud-lightning, rocket, gem, flower-2.
Live layers are compiled on their own (without the place's bake file), so constants and helpers they share
with the bake sit in an `ENV_<NAME>_SHARED` block copied into both files. Picker: three rows of five.
E12. **The change between room and place is a wave, not a cross-fade (18 Dec, "make the fade-in better")**.
A ragged, glowing front opens straight ahead of you like a portal, grows, sweeps past your sides and closes
behind your head; behind it is the new world. The front glows in the place's own colour with sparkles, the new
world arrives a little over-bright and settles, and your room dims just ahead of the front. Particles appear
only once the front has passed them. Timing by reason (core `RoomFade`): into a place 2.4 s, back to your room
1.4 s, double-tap peek 0.45 s in / 0.9 s back, place to place = 0.65 s wave out, the next place is prepared,
then the full wave in. Turning back half way runs the front back the way it came. Going back to "Your room"
used to cut the place away in one frame (the environment switched before the fade); now the place is drawn
until the wave has taken it. A soft whoosh with a chord plays as the wave starts (synthesised by
tools/gen_ui_sounds.py, no recorded audio; UI sound volume setting applies). Cost: two noise lookups per
pixel, only while a wave is running.

P1. **Pin a screen to the room**: a pin button on every screen's top bar. A pinned screen hangs on an
ARCore anchor, so walking across the room leaves it where it is. The walking limit was raised from 1.5 m
to 8 m (core `PositionFusion.maxRadiusM`). Moving a pinned screen with a fist pins it again where it is
dropped. Recenter, Gather and layouts leave pinned screens where they are. Needs position tracking (on by
default); without it the pin button says so.
P2. **Coming back later** (goggles off, app closed): ARCore's own anchors do not survive a session, and
Cloud Anchors would send pictures of his room to Google and need a Google Cloud key, so neither is used.
Instead, when he pins, DeskVR saves a small grey picture of what he is looking at (the wall behind the
screen) as a room landmark (ARCore Augmented Images, built in, no extra library). Next session, when ARCore
recognises a landmark, every pinned screen glides back to its exact spot. The pin positions are saved
in the layout (format v3) relative to that room frame (core `RoomFrame`).
P3. **Degrades, never dumps screens on the floor.** Until a landmark is recognised, pinned screens sit
where they were relative to where he sits (close if he sits at the same desk). Tracking lost: everything
holds still. A recognition that would put any screen more than 1.6 m below or 2.5 m above his eyes or
more than 8 m away is ignored. After 60 s of tracking without recognising the room, DeskVR learns the
room afresh where he is (pins stay where they are now). A landmark ARCore refuses (plain wall) gives a
tip: a poster or shelf behind the screen helps.
P4. **Honest limits.** The S23 has one camera for tracking: ARCore's position drifts a few cm per metre
walked and re-recognising a picture depends on light and how flat/detailed the spot is. Expect pinned
screens to come back within a few cm when the landmark is seen, and only seat-relative (tens of cm) when
it isn't. None of this has been tried on the phone yet.

## Show the VR view on the PC (17 December 2026)

Dylan (17 Dec) asked to see on his laptop what the person in VR sees whenever the phone is connected,
and left the details to us.

MV1. **One view, the recording's view.** The phone draws the same single first-person view as "Record
what you see" (R1, R3: from between the eyes, no lens distortion, 16:9, as wide as the camera picture
fills), with screens, hands in front, panels, environments and the floating camera, straight into a
hardware H.264 encoder's input surface on the headset's own GL context. 1280x720 at 30 a second,
5 Mbit/s, no B-frames, low-latency mode (960x540 if the encoder refuses 720p). No sound.
MV2. **Rides the existing encrypted link.** A new WebSocket path /mirror on the control port, behind the
same token and pinned TLS as /hands and /control, so it reaches the PC over the USB cable (adb reverse
already covers that port) or Wi-Fi. One message per encoded picture; the PC decodes each with PyAV
(FFmpeg, already shipped for screen streaming) as a whole packet, so no picture waits for the next.
MV3. **The phone only works while someone watches.** The link stays open whenever the PC is paired;
the PC sends {"type":"watch","on":true} only while its window is open and "on":false when it closes, and
the phone creates or frees the encoder to match. A picture that fails to decode makes the PC ask for a
key frame (at most once a second). When the link is backed up (>256 KB waiting), the phone skips drawing
pictures rather than falling behind. In VR a toast says when your view starts and stops showing on the
PC, like casting on a standalone headset.
MV4. **"Show VR view" button in the DeskVR PC window and tray.** A separate, resizable window
("DeskVR: VR view") keeps the picture's 16:9 shape at any size; double-click or F11 for full screen, Esc
to leave. A status line says whether the headset is connected, waiting, live (pictures a second), or
paused (phone screen off). Opening by itself when a headset connects is a tick box, off by default
(config mirror_auto_open); when on it opens once per connection, so closing it sticks.
MV5. **Not in DeX mode** (no PC there). Older PC apps refuse /mirror; the phone retries every 8 s and
nothing else changes. Untested on the S23 and on his laptop: the encoder settings, the extra GPU cost of
a third view at 30 a second, and the window's frame rate on his laptop.

## Things deliberately left out

39. **Position tracking (6DoF)**: on by default since 10 Dec (Dylan's choice); room pinning needs it (P1).
40. **No user-agent spoofing**, per the brief.
41. **No analytics, crash reporting or frame saving.** Frames stay in memory and are dropped after use;
    the only exception is a recording you start yourself with Record (R1), saved on the phone only.

## 118. A pinch's drag is measured from where the ray came to rest, on a steady palm ray (16 Dec)
The 12 Dec goggles log (build aa05e68) had 23 pinches on screens and 0 clicks: 19 turned into drags 170-220 ms after
the press, exactly when the 200 ms settle window ended and the slop fell from 12 to 6 degrees, because the touch ray
had already moved more than 6 degrees while the fingers closed; a few jumped more than 12 degrees in one frame from
the predicted landmarks. Now (a) the drag reference is reset to the ray's position when the settle window ends,
(b) inside the window only a 15 degree sweep counts as a drag, and (c) press and move measure on a ray through the
palm built from the un-predicted landmarks, which closing the fingers barely moves. The click spot is unchanged
(the pre-pinch aim). Test: GestureRegressionTest.rayMovingWhileTheFingersCloseStillClicks.

## 119. VR starts with the PC's screens only; Claude opens in the Claude app, pages on the PC (16 Dec)
Dylan: on start Claude and YouTube were already open, signed out; he wants the blank PC screens to fill himself, Claude
in its app and YouTube signed in. Those two screens were phone web pages saved from an earlier session (the menu
opened pages on the phone while the PC screens were still connecting). Now in PC mode (a) saved phone web pages are
not restored at start and every PC display is opened; (b) the menu opens pages on the PC (his signed-in Chrome)
unless the PC can't be reached; (c) Claude opens in the Claude desktop app when it is installed on the PC
(%LOCALAPPDATA%\AnthropicClaude\claude.exe), moved onto the chosen headset display. Phone web pages keep their
cookies between runs (GeckoView non-private profile), but Google sign-in may refuse an embedded browser.

## 120. Both new features are switches on the dock (16 Dec)
Dylan wants environments and room pins on the bar where passthrough is, easy to turn on and off. The dock's
Environment button opens the picker (Your room, Mountaintop, Space, Cinema: "Your room" is off). New dock button
"Pin screens to room": on pins every open screen where it is; off unpins them all. The goggles double-tap and the
per-screen pin button remain as extras.

## 121. The phone picks its upright landscape itself (16 Dec)
Dylan saw every screen "sideways". The phone's screenshot at VR start showed the camera picture upside down:
the saved "power and volume buttons facing down" setting forced reverse landscape, which no longer matched how
the phone sat in his goggles, and the start-up code even forced 270 degrees before Android had applied it. Now
the VR view uses sensor landscape (gravity decides; no setting, as on a headset), and a later turn updates the
ARCore camera picture rotation and the hand-tracking rotation, not only the head tracker.

## 122. Dock and panel buttons act when the pinch closes (16 Dec)
"Pinching the Environment button does nothing." Panel buttons acted on release, and only if the hand was still
over the button or hadn't dragged; Dylan holds pinches 0.5-2 s (today's log: drags at 567 and 726 ms), so opening
the fingers moved the aim off a small dock button and the press was dropped. They now act on the pinch closing,
as the app menu icons already did (that fixed the same complaint there), and each press is logged
("Panel button: Dock environment").

## 123. Animated hands: a rendered 3D hand, never camera pixels in an environment (17 Dec)

Dylan, 17 Dec, in the goggles: "when I see my hand in front of things, I see a slight cutout of the real world,
and I don't want that at all ... in the environments I should see my hand and nothing else", and asked for an
animated hand "like in the Meta Quest 3", kept as a choice next to Ghost, Real and Skeleton. He picked the look
on a card: pale, slightly see-through.

- New hand look ANIMATED (settings "Hand look: Animated", now the default; key bumped to hand_look_v4 so the old
  Ghost default moves over). core HandMesh builds a hand every frame from the 21 tracked joints: a sphere per
  knuckle, a tapered tube per finger bone, a rounded slab palm and a short forearm stub faded out at the wrist.
  The joints drive the shape directly, so every finger bends as tracked and nothing can drift from the pinch.
- Each joint sits on the same sight line the touch ray uses for that point of the camera picture (same geometry
  and touch calibration), at the palm's estimated depth (smoothed) plus the tracker's relative depth, so the
  drawn pinch lands where the pinch cursor is. Stereo now gives the hand real depth.
- Drawn after every screen and panel with nothing able to hide it (hands always in front, Dylan 10-11 Dec),
  with its own depth pre-pass so overlapping pieces read as one surface. Look: light grey with a soft white rim,
  a thin darker edge so it shows on white pages, ~62% opaque, thumb and index tips glow as they pinch, a blue
  tint while holding a window.
- In a virtual environment the camera looks (Ghost, Real, Both) are drawn as the animated hand instead
  (RenderPlan inEnvironment), so no real-room pixels can appear around the hand there. In your room they work
  as before. Skeleton and Off are unchanged.
- Gesture recognition, pinch, click, grab and the touch rays are untouched: only the drawing changed.
- Open-source check: a skinned hand model (e.g. the MIT WebXR input-profile hands) was considered, but fitting
  its bones to 21 camera points needs retargeting that bends fingers wrongly and can drift from the pinch point;
  the joint-driven mesh needs no outside code or assets. Cost: ~3,000 vertices for two hands, two small draws.

## 124. Cinema mode (17 Dec)

Dylan approved: "pinch a screen's title bar and it sweeps up into a single IMAX-sized screen in front of him, the
other screens fade out and the surroundings darken ... pinching again returns every screen to exactly where it was."

- Pinch the screen's title (now a target) or its new film button in the top pill; the dock also has a Cinema button
  (the focused screen, else the one you look at most directly), as Dylan wants toggles on the dock.
- core CinemaMode: a VIEW of the layout, not an edit. No ScreenState changes while it runs; a snapshot still puts
  back anything that moved meanwhile. The big screen is 7.8 m wide at 6 m (about 66 degrees, Quest-style theatre
  size), a touch above eye level, curved around you, at most 4.4 m tall for tall pictures. 650 ms ease in-out
  sweep on an arc; the other screens shrink and fade (and their streams pause as out of view); a dark veil (82%)
  dims the room or place. Hands stay drawn in front of everything.
- On the big screen the top pill keeps only the title and the film button (plus Back/Reload/address on web pages);
  touch, click and scroll work as on any screen. Fists can't move or resize it. Recenter moves the big screen in
  front of you without touching the layout. Layout buttons leave cinema mode first.

## 125. Tabletop world (17 Dec)

- Gesture: an open flat palm turned UP, held 0.5 s. Told apart from the palm-toward-you recenter by the hand's
  lean away from the camera (wrist -> middle knuckle at least 40 degrees out of the picture plane, from MediaPipe's
  relative depth) and by being held low in the view (core PalmUp). While it reads as palm-up the recenter hold
  doesn't run. Untuned on hardware; the dock's Tabletop button is the sure way in.
- core Tabletop: a world-aligned 1:16 model (shrunk so the farthest screen fits a 22 cm radius) floating 16 cm
  above the palm and following it; from the dock it floats in front of you at chest height. You are the bright dot
  in the middle; each screen is a live miniature (its own picture) where it really is.
- Pinch a miniature with the other hand and drag: the grab point stays at the same distance along the ray
  (headset ray-drag), and the real screen moves live, kept within the usual distance and height limits. Closing
  the summoning hand (fist) or Done keeps the layout; "Undo moves" puts every screen back. Fist grabs on screens
  are off while the model is open, so the closing hand can't grab a window.
- Under the model: Open 1-3 and Save as 1-3, the same workspaces as the Layouts popover, so whole layouts are
  saved and switched here.

## 126. Third-person camera (17 Dec)

- The phone's camera looks outward and can't film Dylan, so the camera films a stand-in he picked on a card:
  "Head, goggles and shoulders" (core AvatarMesh), same pale see-through material as the animated hands, built
  from head tracking; shoulders turn lazily after the head; chest fades out. Hands are the animated hands
  (always drawn last, in front), whatever hand look he uses himself.
- Dock button places the camera behind your right shoulder, 1.3 m away, 30 cm up: the over-the-shoulder shot that
  shows you and the fronts of your screens (a camera in front of you would film the screens' backs). Pinch the
  camera and drag it anywhere; it always aims at you (smoothed 0.45 s), or between you and your screens
  ("Me + my screens", default). Normal (62 degree) or wide (92 degree) lens.
- Its panel: Record/Stop, framing, lens, "Behind my shoulder", Remove. Same recorder as "Record what you see"
  (1080p30 MP4 with the microphone to Gallery, Movies/DeskVR); one recording at a time.
- Backdrop: in a virtual place the place itself (it is drawn from any viewpoint). In your room, a 1024 cube map
  painted from the live camera picture every 4th frame where you look (app RoomPanorama), so the room fills in as
  you look around and stays live in front of you. Parts never looked at show the plain DeskVR backdrop.
- Cost: nothing while the camera isn't placed. Placed: ~5 cube faces drawn every 4th frame plus the camera model;
  recording adds one 1080p scene pass 30 times a second, as the first-person recording already did.

Open-source check: none needed beyond the Lucide icons already used (ISC): film, hand-platter, video.
Mixed-reality capture tools (e.g. LIV) need an external camera; not applicable to a single phone.

## 127. Animated hands are held and faded through tracking gaps (17 Dec)

Dylan, after trying build test-9432da5: he loves the animated hands but "they don't always show". With the
camera picture of the hand gone, every missed hand-tracking result (a dropped frame, a fast move, a hand turned
edge-on, the ~200 ms before a lost hand is declared) blanked the hand for those frames, where before you still
saw your real hand in the room. Now each hand stays where it was last seen and fades out over 350 ms, the way a
headset fades a lost hand, and snaps back the moment tracking returns. A tracker result with non-finite numbers
keeps the last good hand instead of dropping it. Both drawing passes share one depth (`invariant gl_Position`).
Only drawing changed: pinch, click and grab still act only on live tracking. Log: "Hand drawing: ... drawn=N".

## 128. Pinch a little less sensitive (17 Dec)
Dylan: "some false clicks happening". The pinch now has to close a bit tighter (0.37 palm widths, was 0.40) and
read closed for 70 ms (was 35, about two hand results instead of one). Both values are the strictest that still
turn every recorded real pinch of his into a click (GestureRegressionTest, RealHandThresholdsTest,
PinchScenariosTest: 0.36 already misses some). Saved gesture settings are reset to these (GESTURE_VERSION 8).

## 129. Hand smoothing that follows quickly and stays steady (18 Dec)
Dylan: make the hand tracking "just a bit better". Measured first on a simulated 30 Hz hand stream with MediaPipe-
sized jitter (core test HandTrackingBenchmark; no recorded raw hand streams exist): the old smoothing (one One Euro
filter per number, speed measured in 0..1 image units, beta 0.02) never let its cutoff rise above ~1.5 Hz, so a
moving hand trailed by ~3.8 degrees and a pinch was seen ~230 ms after the fingers met.
New core HandSmoother, per hand: speed in palm widths per second (same at any distance), the hand split into its
position (palm centre) and its shape (landmarks relative to the palm), each with its own cutoff, one cutoff for all
landmarks so the hand keeps its shape, a 2.5 palm-widths/s deadband so wobble never counts as movement, and state
kept through a missed result of up to 250 ms (it used to restart from a raw sample). Defaults 0.8 Hz / 4.0 / 2.0.
Simulated, old -> new: still wobble 0.062 -> 0.047 deg; moving lag 3.8 -> 0.5 deg; position predicted 40 ms ahead
off by 4.3 -> 0.8 deg; pinch seen 231 -> 99 ms after the fingers meet (slow pinch 224 -> 102); false pinches from a
loosely half-closed hand sweeping about, 12 -> 5 in 5 minutes; light quick taps (gap just 0.30, 120 ms) caught
0/40 -> 28/40. Pinch thresholds (0.37, 70 ms) unchanged. Settings sliders renamed and saved under new keys
(g_hand_smooth_*_v2) so the old 1.5 / 0.02 values are not read back. Idea of per-hand filtering from Google's
MediaPipe hand graph (Apache-2.0); no code copied.

## 130. Clicks land where you pointed before pinching (18 Dec)
Pre-pinch aim rewind 120 -> 200 ms. From fingers starting to close to the pinch being recognised takes ~195-295 ms
(70 ms debounce included); at 120 ms the saved aim was already mid-close and the click landed 2.3-2.7 degrees off.
With 200 ms and the new smoothing it lands within 0.1 degree for 90, 150 and 250 ms pinches (HandTrackingBenchmarkTest).
## 131. Scenes: the whole world in the workspace slots (18 Dec)
Dylan's "number 3": save the whole world and switch with one gesture. The six workspace slots now hold scenes
(name, place, screens; text format `deskvr-scene-v1`, old bare layouts still read). Switching plans moves rather
than rebuilds: a screen showing the same source (or the same web site) glides to its place and size over
0.65 s (cubic ease, shortest turn), so PC streams and web pages are not reloaded; the rest close or open.
The gesture is an open palm swiped sideways (20 cm in under 0.45 s, mostly sideways, head-relative so turning
your head is not a swipe, 0.9 s cooldown); a swipe cancels the palm-hold recenter until the hand opens again.
Settings switch to turn it off. Pinch, two-finger scroll and grab paths are untouched.

## 132. Jarvis built into DeskVR, offline (18 Dec)
Dylan has another Jarvis (not for VR); he said do whichever is best, and the choice made was a native one:
on the phone, free, offline, with a documented door (`GET /jarvis?text=`) so his existing assistant can drive
it later. Speech: Vosk 0.3.75 + vosk-model-small-en-us-0.15 (both Apache-2.0; JNA 5.18.1 dual Apache-2.0/LGPL,
used under Apache-2.0). Android's own SpeechRecognizer was rejected: it beeps, stops after each sentence, needs
Google's servers on most phones and can't stay listening. Tested in the cloud against the real model with
synthesized speech: every test command recognised exactly; random speech came out as word jumbles, which the
conversation rejects (a follow-up without the name must be an exact command at confidence 0.85+).

## 133. Jarvis command surface (18 Dec)
Every hand control has a voice form, through the same functions the hands use, plus things voice does better:
named screens ("close Netflix"), exact sizes ("sixty inches"), scenes and places by name, searches, scrolling
by amount and "keep scrolling" (a slow eased drag that stops when your hand touches that screen), time,
battery, status, timers, volume (phone and, through media keys, the PC). "Click" taps where you look.
"Full screen" maximizes the VR screen only (a key like F would type into a text box). Full list in JARVIS.md.

## 134. One microphone for Jarvis and the recording (18 Dec)
Many phones give the microphone to one recorder only. While "Record what you see" records with sound, the
recorder hands each microphone chunk (48 kHz) to Jarvis, which downsamples it 3:1 to 16 kHz. Jarvis's own
microphone is released when VR pauses (directly, not via the paused GL thread) and while Android dictation runs.

## 135. Dictation through Wispr Flow (18 Dec)
Dylan: integrate Wispr Flow so he can always dictate. Wispr Flow (his own copy, Windows) has no API; it is driven
by a shortcut and types into the focused window. So Dictate (dock button, "Jarvis, dictate") on a PC screen
focuses that display's window and taps Flow's hands-free shortcut (default ctrl+win+space, setting
`wispr_hotkey`, parsed by core Hotkey; modifiers-only push-to-talk shortcuts are refused because they must be
held) over the existing control link; Dictate again taps it again to stop. Jarvis stays silent while starting it
(the PC microphone would hear it). Elsewhere, Jarvis asks for the sentence and types it (offline). The Android
Wispr Flow app was not used: it types into real Android text fields, and DeskVR's screens are drawn in VR.

## PH1. "Mirror my phone" is a phone-shaped screen of the phone's own (18 Dec)
Dylan asked for a feature that "lets me mirror my phone into the VR headset". The S23 is the headset, so
copying its real screen would only put the VR view inside itself. Instead "Phone" on the hand menu (both
PC mode and DeX mode) opens a phone-shaped screen: a second display of the phone with the phone's own
shape held upright and its own density (1080 x 2340 at 420 dpi on the S23, capped at 1080 across), with
system decorations so Android gives it a home screen. Its top bar has a phone's three buttons: Back,
Home (Android's Home key on that display) and Apps (the phone's app list; a pinch opens the app full
screen there). Pinches are touches, typing goes to it, it moves and resizes like any screen.
- Reuses the DeX-mode helper (Shizuku user service, display flags and input injection after scrcpy,
  Apache-2.0); nothing new pulled in. Needs Shizuku running, like DeX mode.
- One phone screen at a time, sharing DeX mode's budget of 4 phone displays.
- The app list opens with it, because on phones whose home-screen app refuses a second screen the
  screen starts empty. Whether One UI's launcher shows there is unknown until tried on the S23.
- Notifications are not mirrored (Dylan turned down phone notifications in VR on 15 Dec).
- Leaving VR now always stops the helper (it used to only in DeX mode), so the display never lingers.

## 136. Steady hands again: whole-hand prediction, calmer position filter (18 Dec, afternoon)
Dylan, first goggles session with test-0cf74b8: "the hands are starting to look kind of crazy, moving and really
looking weird". Cause, measured (core test HandJitterTest, simulated phone-model wobble, hand predicted 50 ms
ahead as the headset does): the morning's snappier HandSmoother (129) let more wobble through, and
LandmarkPredictor then pushed each of the 21 landmarks along its own last-two-results velocity (up to ~1.8x),
so fingers shook and stretched. Morning build vs before 18 Dec, drawn-hand shake: still 5.6 vs 3.0 px a frame,
moving 7.9 vs 3.1, finger-shape wobble 4.5 vs 2.2, 5.6 px swing past a hand that stops; at 1.5x the wobble
14.6 vs 4.5.
- LandmarkPredictor now moves the whole hand as one piece by the palm centre's averaged velocity, and not at all
  below 1 palm width a second (fading in to 3).
- HandSmoother: position beta 4 -> 2.5, deadband 2.5 -> 4 palm widths/s; finger shape gets its own beta 6 and
  deadband 3, and its speed is read from the pinch gap and the five fingertips moving together (wobble cancels)
  instead of the fastest single fingertip.
- Now: still 0.9 px, moving 2.3, shape 1.3, overshoot 0.3 (1.5x wobble: 3.1 / 4.4); a head turn trails ~1.6 deg
  (was 3.1 before 18 Dec, 0.5 this morning). Clicks unchanged or better: pinch seen 99 ms, slow 99 ms, light quick
  taps missed 1/40 (12 this morning), false pinches 5.
- Animated hand: depth eased over 120 ms whatever the frame rate (was 30% a frame, ~no smoothing at 72 fps),
  fingertip glow eased so a one-frame gesture flip doesn't flash. Settings keys g_hand_smooth_*_v3 (a saved 4.0
  from the morning must not come back).
- Not yet seen on hardware. The phone log of that session also showed hands found in only 32-97% of camera
  frames and a frame-rate dip (72 -> 18 fps) as the hands appeared: separate, still open.

## 137. Jarvis's own place and Gemini voice (18 Dec)
- Environment JARVIS ("Jarvis", holographic deck): night-blue void, hex wall, glossy deck with turning rings and a
  scan sweep, a holographic core 6 m ahead (live layer env_jarvis_live.glsl, uniform uJarvis = loudness, talking,
  listening) that pulses with your voice while Jarvis listens and with its own while it talks. Choosing it opens
  Jarvis's screen. Jarvis stays reachable everywhere (voice, dock, menu). "Jarvis, take me to your place / your
  world / your deck"; the five 18 Dec places were added to Jarvis's place names too (words checked against the
  Vosk model).
- Gemini voice: Dylan asked for "a cool voice" with his Gemini API key. core.jarvis.GeminiTts builds the
  generateContent request (model gemini-3.8-flash-tts, voice Charon, a style line of our own wording: no impression
  of any character) and reads the WAV answer; app jarvis.GeminiVoice plays it (AudioTrack), caches the last 40
  lines, times out after 5 s and falls back to the phone's voice. Verified against the live API with his key from
  the cloud: HTTP 200, 24 kHz WAV, ~2.5 s for a sentence.
- The key is NOT in DeskVrSettings (the debug report prints those): GeminiKey keeps it in private preferences
  "jarvis_gemini". Settings > Jarvis and scenes: paste key (hidden), Save/Remove, voice choice, model name.
  Never committed, never logged.

## 138. Places don't bend: the ground is drawn by direction only (19 Dec)
Dylan: places looked like they had a "warp" in them, the whole place bending as he moved. The ground was met
at each eye's real position (E9) so it had stereo depth, but the camera tracking's few-centimetre wobble made it
slide and stretch against the sky and far scenery, which are drawn by direction only. He chose (card) "ground
stays still": the whole place, ground and live layers included, is now looked up by direction from the start
point. Particles keep their 3D depth.

## 139. "Jarvis, open <anything>" (20 Dec)
Dylan: "I should be able to say 'Open up Google Slides' and it just opens Google Slides by searching it up in
Google", for every app, not only the hand-menu ones. His answers (via the coordinator): websites open in the PC's
own signed-in browser on a headset screen; PC Start-menu programs launch on the PC; a program wins over its
website; the top result opens straight away (no results page); DeX mode opens the phone's installed app by name,
else the website.
- Hearing: the command list (grammar) can't know every name, so it hears the nearest words it has ("open up
  google lights", "launch flat" with the real model). For sentences that start with an open word (open, open up,
  launch, pull up, bring up, go to) the same sound is decoded again with the free-form recogniser, and its name wins
  unless the command list heard a whole known command that sounds the same ("open youtube" vs "you tube").
  JarvisCatalog.pickOpenHearing. The grammar also has "open [unk] ..." phrases; "Jarvis, open" alone asks "Open what?".
- Order: hand-menu app -> PC program (GET /launch?name=&monitor=, Get-StartApps, strict name match: every word said
  must start a word of the program's name; started with explorer.exe shell:AppsFolder\<id>; window moved to that
  display; needs "Allow mouse and keyboard control") -> a known web app (OpenTargets.SITES, ~50: Google
  Slides/Docs/Sheets/Drive, Canva, Discord...) -> the web's top result.
- Top result: Google's own "I'm Feeling Lucky" link (search?btnI) now stops on a "Redirect notice" page unless it
  is clicked on google.com, so it goes through DuckDuckGo's "!ducky", which redirects to the first result at once.
## H1-H4. Less heat for the same picture (20 Dec)
Dylan: the S23 heats up; cut it without losing any feature, power or picture quality. His 18 Dec phone log (real
phone): thermal status 2 (moderate) within ~6 min, GPU 93% busy, frame rate 72 dropping to 18 as hands appeared,
hand model runs 19-34 ms growing to 40-70 ms, render scale pushed from 1.4 to 1.2 by DynamicResolution. The GPU is
the bottleneck and the hot part, so the cuts go there first. Nothing here lowers a resolution, a frame rate or a
setting; DynamicResolution still steps in only when the phone is already slow or hot.
- H1. Depth that is never read is never written to memory. Each eye's depth buffer (1755 x 1620 at 1.5x) was
  stored out of the tiled GPU every frame and the window's depth/stencil read back in before the lens pass:
  ~11 MB an eye, ~1.6 GB/s at 72 fps of memory traffic for nothing (calculated, not measured). Now
  glInvalidateFramebuffer after each eye and after the lens pass, and the lens pass clears depth/stencil
  instead of loading them. Same pixels on screen.
- H2. Hand model at half rate (15/s) when no hand has been seen for a second (core HandScanRate), full rate the
  moment one is found, never lowered while a hand holds something, never below a rate the user set lower.
  Simulated 10-min session, hands up 45% of the time: model runs -25%, worst extra wait to first see a raised
  hand 27 ms. Applies to the phone's model and the PC's.
- H3. The phone's hand model runs on the main processor (CPU, XNNPACK) first, the GPU only as fallback or by
  Settings switch "Phone's hand model on the graphics chip" (key hand_model_gpu). Reason: the model's GPU runs
  queued behind (and held up) the eye drawing on a GPU already 93% busy, the likely cause of the 72 -> 18 fps dip.
  Needs a phone A/B: if CPU inference is slower than ~30 ms or the phone is hotter, flip the default back.
- H4. ARCore path never sends the same camera picture to the hand model twice (the render loop runs up to 4
  times per camera frame).
- H5 (22 Dec). The eyes are drawn again only when their picture would change (core FrameGate, unit-tested). With
  position tracking the view turns with the ~30 Hz camera picture while the loop runs at up to 120 Hz, so most
  frames redrew exactly the same picture at 1.5x per eye. Those frames now only repeat the lens pass on the kept
  eye pictures. Drawn at once: head moved a quarter of a rendered pixel or 0.2 mm, new camera frame, any change in
  the glass UI (fingerprint of its vertices), hands, screens or settings. New pictures inside screens alone redraw
  at most ~60-70 times a second (videos are at most 60). Always drawn: virtual places, recording, the floating
  camera, the tabletop. No resolution, refresh rate or feature changes. Anything new that VrScene.renderEye draws
  must be added to eyesChanged(). Calculated, NOT measured on the phone; the perf report has the new line "eye
  pictures drawn per second" next to "frame rate (fps)".
- Measuring on the phone: the perf report already records battery temperature (C), thermal status, fps, GPU
  busy, render scale, hand inference ms; it now also records "hand model rate allowed now". Compare a 10-minute
  session against the 18 Dec numbers above.

## 140. Screens are always flat (20 Dec)
Dylan's recording (19 Dec, 22:57) showed the "warping" was the big YouTube screen, not the place: its text
sloped ~20 degrees while the dock stayed level, and straight lines cannot curve on a flat panel. A curved screen
is a cylinder around one fixed point (the seat, or 6 m out for cinema); with position tracking his head is
rarely on that point, so the bend looks warped and changes as he moves. His choice on a card: flat always.
WorldRect.forScreen and CinemaMode now give curveRadius 0; the Curve button is gone from every screen's bar;
"Jarvis, curve it" answers that screens stay flat. The `curved` field stays in layouts so old saves load.
DECISIONS 138 (ground by direction) stays: harmless, but it was not the cause of what he saw.

## 141. Lens check: one "Lens shape" control and a straight-line grid (20 Dec)
The recording skips the lens correction, so it cannot show bending that comes from a correction that doesn't
match the goggles; only the wearer can see that. Dylan chose a lens check on a card. Quick settings now has one
"Lens shape" slider (k1; k2 follows at the generic preset's 0.55/0.34 ratio, core LensCheck) in place of the two
raw k1/k2 sliders, and a "Lens check" button that hides the screens and fills the view with a head-locked grid
(1.5 m away, lines every 15 cm, brighter every fourth, cyan centre cross) until he presses "Done checking lens"
or closes Quick settings. The value saves like any slider. Log: "Lens check: on/off (k1, k2)". The grid is not
drawn into recordings. The Settings screen keeps its separate k1/k2 controls for fine tuning.

## JV1. Jarvis covers every menu and dock button (21 Dec)
Dylan asked that Jarvis do everything listed for it ("fully control" VR, 18 Dec). A check of every hand-menu and dock
button against the command list found two with no sentence: the menu's **Phone** screen (added 18 Dec, after Jarvis)
and the dock's **Pin** button (pin or release every screen). Added `OpenPhoneScreen` ("show my phone", "mirror my
phone", "open up my phone screen"; in phone-only mode it opens the Apps list, as that menu does), the phone screen as a
named target ("close my phone", "make the phone screen bigger"), and `PinAll` ("pin everything" / "release
everything"; pinning with some already pinned pins only the rest instead of toggling them off). "Open my phone" is a
fixed phrase, so it is no longer sent to "open anything" (which would have looked for a PC program called "phone").
JarvisTest.everyMenuAndDockButtonHasAVoiceCommand keeps the list complete, every place included. JARVIS.md no longer
lists "curve it" as an action (DECISIONS 140).

## ST1-ST5, GM1-GM3, RR1-RR4. Step-through screens, giant mode, your room rebuilt (21 Dec)
Dylan picked three from the coordinator's pitch ("I want you to add a couple") and said nothing else about them,
so unanswered details follow his standing rule: do it the way a Quest does. All three are views: no saved layout,
size or scene changes. Recenter is the way back from all of them. Untested on the phone.

- ST1. Push to open (core PushDetector): the back of an OPEN hand toward a screen's picture, a quick reach out
  (reach rises 0.32+ within 650 ms to 0.86+), held 550 ms while a ring fills on the screen. A reach that turns
  into a fist (grab) or pinch (click) during the hold never opens. If you walked up and your palm is at or through
  the picture (6DoF), being there 550 ms is enough. Thresholds are first guesses; tune on the goggles.
- ST2. The doorway comes to you: the window grows (650 ms) into an upright, flat 0.84 x 1.9 m doorway 32 cm in
  front of you toward the screen, so one lean from a chair takes your head through. Flat because Dylan chose flat
  screens (140).
- ST3. The picture is a sky on a sphere centred on your eyes (core StepThrough.skyUv, app SkyPortalRenderer, one
  full-view pass: each pixel's ray is tested against the doorway, no stencil). It moves with your head's position,
  so nothing in it bends as you lean, which is what made curved screens look warped. A 2:1 picture (a raw 360 video)
  wraps the whole sphere; anything else is a front sky 100 degrees tall (16:9: ~178 wide) with a soft dark edge.
  YouTube's own player in a browser screen flattens 360 videos into a normal view, so those show as the front sky,
  not true 360 (no way to get the raw 360 frames out of the page).
- ST4. Lean through (head 3 cm past the doorway, inside its frame plus 25 cm) = inside: the sky fills everything,
  the other screens fade out, and the doorway behind you shows your room (or place) with a glowing cyan frame.
  Leaning back out (8 cm back, hysteresis) shrinks it back to the window, as pitched. Without position tracking a
  "Step in" / "Step out" dialog does the leaning. Clicks on the screen are off while it is a doorway.
- ST5. Recenter closes the doorway. Push detection is off in cinema, tabletop, lens check, with the menu open, and
  while a hand grabs, clicks or two-finger scrolls.
- GM1. Giant mode: both hands pinching empty air (a pinch that began on no target) then spread or squeezed. Scale =
  start x (hand gap ratio)^2.2, 0.12x to 16x. Size x scale, distance x scale^0.85 growing (16x: a 32-inch screen is
  11 m wide, 12.6 m away) and x scale^0.4 shrinking (0.12x: 8.5 cm wide, ~0.5 m away, never closer than 0.4 m).
- GM2. A view like cinema mode (ScreenEntity.baseRect), so hit-testing, clicks, buttons (sized for the drawn distance)
  and stream in-view checks follow the drawn size. Within 15% of normal on release snaps to exactly normal.
- GM3. Recenter returns to normal size. Off in cinema, tabletop, lens check and while a doorway is open.
- RR1. Room outline: ARCore surface finding (horizontal + vertical) and Depth (AUTOMATIC, where the phone has it)
  run ONLY while a place is chosen (or a doorway is open) and the setting is on, to keep the heat cuts (H1-H4).
  Needs position tracking (ARCore). Setting "room_outline", default on; toggle on the Environment panel and in
  Settings. Log tag DeskVR-ARCore "Room scan on/off", DeskVR-Scene "Room outline: N surfaces, M boxes".
- RR2. Surfaces twice a second (tracked, not merged into another); depth four times a second, ~1000 points a read,
  into 8 cm boxes in ARCore's world, a box counts after 3 sightings, 6000 boxes max (oldest forgotten). Boxes on a
  surface already drawn, or at floor level, are left out.
- RR3. Drawn after the place and before screens and hands (hands always in front): floor faint cyan grid, desk tops
  bright cyan outline + 30 cm grid, walls violet, everything else (chair, monitor) magenta wire boxes. Additive, a
  wide faint pass then a thin bright one, gently breathing. Fades with the place (gone when the real room shows) and
  stays on inside a doorway, so the real desk is still there.
- RR4. ARCore's world -> DeskVR's world with PositionFusion.arToWorld (as pinned screens), so recentering never
  moves the outline off the real furniture. Technique (plane polygons through centerPose, depth pixels through the
  texture intrinsics and camera pose) follows Google's ARCore SDK samples (Apache-2.0); no code copied.

## OS1-OS8. Home, one operating system for the headset (22 Dec)
Dylan asked for "a full OS for the actual VR" showing "all the apps and everything that I have access to", and to be
asked first. His four card answers: apps floating around him in 3D; one OS with everything together; the Spider-Man
pose opens Home; the full set in the first version. Unanswered details follow his rule: do it the way a Quest does.
Not tried on the phone. It must not be installed until the warping fix is confirmed in the goggles (his order).

- OS1. Home is a place you stand in (core os/HomeWall, app vr/HomeOs): a curved wall of icons fixed around where you
  were and faced when it opened. Pinch-drag or flick slides it. Each tile is flat and faces you. A pinch opens a
  tile on release, or after 350 ms held still, because his pinches last 1-8 s and drift. Hands stay in front.
- OS2. One library, no start choice. This replaces the 10 Dec "My laptop / PC or Samsung DeX" question. Phone apps, PC
  programs and websites share one list; PC programs grey out when the PC doesn't answer. If the PC is off at the
  start, its screens are parked (still saved), Home opens, and they return when it answers.
- OS3. The Spider-Man pose toggles Home instead of the nine-button menu; those nine are the first favorites. The
  dock's Home button does the same and no longer gathers screens (Gather is under Layouts). "Jarvis, go home" opens
  Home too. Open screens fade out behind Home and come back when it closes or something opens.
- OS4. "Open now" shows each open screen as a live card, with an X to close it.
- OS5. Files: phone photos, videos and music through Android's own media permissions; anything else through the
  phone's Files app, so DeskVR never asks for access to all files. On the PC only six folders in the user's own
  profile (Desktop, Documents, Downloads, Pictures, Videos, Music) can be seen, only with "Allow mouse and keyboard
  control" ticked, and files open on the PC itself.
- OS6. Now playing: the PC through Windows' own media controls, the phone through the Shizuku helper. No notification
  access, because he rejected phone notifications in VR.
- OS7. One list of settings (core os/SettingsCatalog) draws both the phone's settings screen and Home's, so they can't
  drift apart. Turning hand tracking off inside VR asks first, since hands are how you would turn it back on.
- OS8. Installed apps show their own launcher icon, as every launcher does. DeskVR draws only generic symbols; it
  ships no brand logos.

## OS9-OS11. Home polished (23 Dec)
Dylan, before trying it: "polish it, make it look better, check for any problems in the code, and then redo it."

- OS9. Every icon has one shape. Android's two-layer icons are cut to it; other icons sit on a light plate. DeskVR's own
  tools have one steady colour each, lit from above. Names stand on a dark strip so they read over a bright room. A
  clock, the date and the PC's state stand over the wall, and a marker shows how far along the wall you are.
- OS10. A website shows its installed app's icon, else its own icon, fetched from that website the way a browser does
  for a bookmark (no icon service in between, no cookies), kept on the phone. DeskVR still ships no logos (OS8). A site
  is contacted only when its tile is in view. Without one, a letter.
- OS11. Faults found by reading: a PC slow to list its programs counted as switched off; an icon file cut short stayed
  missing for good; photos in wide colour looked washed out; fast scrolling loaded every picture passed; tiles
  flickered at each letter typed; every icon could start PowerShell again after five minutes.

## OS12-OS13. Circles and Home's own background (23 Dec)
Dylan saw the pictures and disliked the icon shape and the background (the test phone's fake camera picture), was shown
four shapes and four backgrounds, and picked "Circles" and "Soft glow".

- OS12. App icons are circles, and so are folders and other tiles without a picture. A square icon isn't chopped: its
  edge colour is carried out to the circle and the picture sits inside. Photos, videos and live screens keep corners.
- OS13. Home covers your room with its own still background, painted once (env/HomeBackdrop), so the eyes are not redrawn
  for each camera picture while it shows. Your room is one step away: double-tap the goggles, pinch the dock's eye, or
  "Jarvis, show my room". Closing Home brings back your room or place. Over it, hands are the animated ones, as in any place.

## 142. View width in Lens check; the grid stays fixed in the room (28 Dec)
After the flat-screen build (test-676df6e, install confirmed 14:56 laptop time) Dylan still saw the place bend
as he moved. With every screen flat, the bend has to come from how the view is shown in the goggles. The eyes
were always drawn 90 degrees wide with no control anywhere; if the goggles' lenses are wider or narrower, the
world slides and stretches against the head on every turn, which a recording cannot show. Quick settings now
has a "View width" slider (60-120 degrees, settings fovDeg, saved like any slider), and the Lens check grid is
fixed in the room where you were facing when it opened (was head-locked), so turning the head shows a width
mismatch (the grid slides) as well as a lens-shape mismatch (lines bow). Log "Lens check: ... view width N".

## 143. The view turns with the motion sensor again; only the camera picture uses the camera's orientation (28 Dec)
Cause of "the whole place bends as I move" (still there after flat screens, 28 Dec). Since 10 Dec, with position
tracking on, the WHOLE VIEW turned with ARCore's camera orientation, which arrives ~30 times a second and
50-100 ms behind the head (the motion sensor's is ~5 ms, ~200 a second, plus prediction). That was done so the
camera picture and the screens agreed, but it meant every virtual thing (screens, places, dock, Home) was dragged
along with each head turn and caught up afterwards in 30 Hz steps. Model (core ViewLagTest, the app's own
HeadPosePredictor, natural 30-degree look-around): camera-driven view slips the world up to 14.9 degrees (mean 8.3);
sensor-driven 0.23 (mean 0.13). It cannot show in a recording, which is drawn from the same lagging pose.
Fix, the way Quest passthrough works: the view uses the sensor ([headQ], predicted to display time); the camera
picture, the camera-space hand shapes, hand rays/landmarks, the calibration dot and the room capture are placed
with the camera's own orientation for that picture ([camQ] = heading offset x ARCore rotation) through
camLockedVP = proj x eye x view x R(camQ). So the room picture stays where it was seen and everything virtual
stays fixed. Without tracking camQ == headQ (no change). Hardware check: log line every 5 s
"View lag: camera orientation up to N deg behind the motion sensor" (N while turning = how far the world used to slip).

## 144. Room outline: your own hands and arms are not the room; seen-through boxes are cleared (1 Jan)
Dylan's 31 Dec recording (test-0bb81ae, Jarvis place) shows the "warping": a mass of magenta wire boxes filling
the space round the dock and the Jarvis screen, changing shape as he moves. That is the room outline (RR1-RR4):
depth points were kept from 15 cm out, and a box counted after 3 sightings (under a second at four reads a second)
and was only ever forgotten when 6000 had piled up. His hands and arms are in front of the camera all the time
while he gestures at the dock, so every gesture left a trail of boxes right where he was looking. Replay (core
StepThroughGiantRoomTest, a hand sweeping 0.4 m out for 20 s with a wall behind): 137 box edges at arm's length
before, 0 after. Fix: depth points nearer than 0.8 m are ignored (MIN_RANGE_M), and every depth ray takes 2
sightings off each box it passes through (carve), so a hand, a passer-by or a moved chair leaves no ghost (chair
test: all its boxes gone once the wall behind is seen). Surfaces (desk top, floor, walls) are unchanged.

## 145. Steady view: sensor drift taken out, no late eye movement when turning (2 Jan)
Overnight sweep of every remaining warp source after 143/144 (Dylan: it must be 100% gone).
- Sensor heading drift: since 143 the view follows the game rotation vector, which drifts a few degrees a
  minute in heading while the camera-placed things (passthrough, hands, room outline, pins) follow ARCore, which
  doesn't; over a session the virtual world would slowly slide against the real room. YawDriftCorrector (core)
  nudges the sensor's heading toward the camera's only while the head is still (0.15 rad/s), half the gap a
  second, never more than 20 degrees at once. Test: 15 degrees of drift over 5 minutes -> view off by 0.13 deg.
- Late eye movement: turning the head moves the eyes (they sit ahead of and above the neck); ARCore reported that
  ~70 ms late, so near things swam by up to 1.6 cm (1.5 deg at the dock's 0.6 m) on every turn. NeckModel (core):
  only the slow body movement comes from ARCore, the turning part from the fast sensor at once. Test: 0.00 cm.
- Checked and left: environment ground/sky (direction only, 138), screens (flat, 140), frame gate (redraws on any
  quarter-pixel turn or 0.2 mm move), recording path (same view), lens pass (k1/k2 + View width, 141/142).
- Settings-only way to rule out everything ARCore feeds (room outline, camera orientation, position): Settings >
  "Position tracking" off (needs a restart of VR). What's left is sensor rotation only, drawn rigidly.
