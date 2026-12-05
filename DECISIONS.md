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

## Things deliberately left out

39. **No position tracking (6DoF)**, per the brief: seated, rotation only.
40. **No user-agent spoofing**, per the brief.
41. **No analytics, crash reporting or frame saving.** Frames stay in memory and are dropped after use.
