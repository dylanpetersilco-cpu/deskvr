# Third-party software and credits

DeskVR uses only free and open-source components. Nothing here is paid, and DeskVR sends nothing
to any third-party service (no analytics, no crash upload).

## Ideas adapted (no code copied)

**CardboardXR** (https://github.com/brenpoly/CardboardXR, Apache-2.0). DeskVR re-implements, in its
own Kotlin, two tuning results from CardboardXR's hand tracker: the pinch thresholds (thumb-tip gap
over palm width, close below 0.4, open above 0.8; see `GestureConfig.kt`) and the stray-hand gate
(a hand must appear in 2 results in a row, and a new hand must be within 0.8 m; see `HandMotion.kt`).

**Pocket XR** (GPL-3.0) and **FOLD** (proprietary freeware) informed the architecture only (one
virtual display and one video stream per headset screen; video over Wi-Fi or `adb` forwarding).
**Sunshine/Moonlight** and **Deskreen** were read as references. No code from any of them is used.

## Code adapted (permissive licences, credited)

**scrcpy** (https://github.com/Genymobile/scrcpy, Apache-2.0, Copyright Genymobile). The phone-app
helper (`app/.../dex/DexUserService.kt`) follows scrcpy's server for three already-solved problems,
rewritten in Kotlin: the virtual-display flags per Android version (`NewDisplayCapture`), the
"shell package" context the system needs before it makes a trusted display (`FakeContext`), and
input injection onto one display (`wrappers/InputManager`: `injectInputEvent` + `setDisplayId`) plus
the keyboard placement call (`wrappers/WindowManager.setDisplayImePolicy`).

**Grafika** (https://github.com/google/grafika, Apache-2.0, Copyright Google). The first-person
recorder (`app/.../record/`) follows Grafika's well-known pattern for recording a GL scene: draw into a
MediaCodec input surface as a second EGL window surface on the same context with a recordable config
(`RecordFBOActivity`, `WindowSurface`), stamp frames with `eglPresentationTimeANDROID`, drain the
encoder on its own thread into one MediaMuxer (`VideoEncoderCore`). Rewritten in Kotlin, no file copied.

## Phone app (Android), versions pinned in `gradle/libs.versions.toml`

| Component | Version | Licence |
|---|---|---|
| MediaPipe Tasks Vision (Hand Landmarker) | 0.10.33 | Apache-2.0 |
| CameraX | 1.7.0 | Apache-2.0 |
| ARCore SDK (optional position tracking) | 1.57.0 | Google APIs Terms of Service; free. Needs Google Play Services for AR on the phone (free, Play Store) |
| AndroidX Core / Activity / Lifecycle / DataStore | 1.19.1 / 1.13.0 / 2.11.1 / 1.3.0 | Apache-2.0 |
| Jetpack Compose (BOM) | 2026.12.00 | Apache-2.0 |
| GeckoView | 161.0.20261130185826 | MPL-2.0 (used unmodified) |
| OkHttp | 5.5.1 | Apache-2.0 |
| ZXing core (QR scanning) | 3.5.4 | Apache-2.0 |
| Shizuku API + provider (phone-app helper) | 13.1.5 | MIT (RikkaApps/Shizuku-API) |
| Vosk Android (Jarvis speech recognition, offline) | 0.3.75 | Apache-2.0 (alphacep/vosk-api) |
| Vosk English model (vosk-model-small-en-us-0.15, as com.alphacephei:vosk-model-en) | 0.3.32 | Apache-2.0 |
| JNA (needed by Vosk) | 5.18.1 | Apache-2.0 OR LGPL-2.1 (used under Apache-2.0) |
| Kotlin / Android Gradle Plugin (build only) | 2.4.21 / 9.5.3 | Apache-2.0 |
| JUnit (tests only) | 4.13.2 | EPL-1.0 |

The hand-landmark model file comes from Google's MediaPipe model card (Apache-2.0).

## PC app (Windows), versions pinned in `pc-server/requirements.txt`

| Component | Version | Licence | Notes |
|---|---|---|---|
| winrt-runtime, winrt-Windows.Media, winrt-Windows.Media.Control | 4.2.1 / 10.0.28000.3231 | MIT (pywinrt) | what is playing on the PC, and its media buttons |
| mss | 10.2.0 | MIT | screen capture fallback |
| dxcam | 0.3.0 | MIT | DXGI screen capture |
| Pillow | 13.0.0 | MIT-CMU (HPND) | JPEG encoding |
| NumPy | 2.5.5 | BSD-3-Clause | |
| PyAV | 19.0.2 | BSD-3-Clause | **its wheels bundle FFmpeg (LGPL-2.1+) and x264 (GPL-2.0+)**, see below |
| websockets | 17.4 | BSD-3-Clause | input bridge |
| cryptography | 51.0.1 | Apache-2.0 OR BSD-3-Clause | makes the PC's TLS certificate once (encrypted link) |
| pynput | 1.8.2 | LGPL-3.0 | mouse/keyboard (used unmodified) |
| psutil | 7.2.2 | BSD-3-Clause | PC CPU and memory numbers for the performance report |
| mediapipe (with opencv-contrib-python, matplotlib, absl-py, flatbuffers, sounddevice) | 1.3.0 | Apache-2.0 (deps: Apache-2.0 / PSF-style / BSD / MIT) | hand tracking on the PC; model file hand_landmarker.task (Apache-2.0) bundled |
| Android platform-tools (adb) | latest | Android SDK licence | **not bundled**: downloaded by the user's own click from Google, after agreeing to Google's terms |
| qrcode | 8.2 | BSD-3-Clause | pairing QR |
| pystray | 0.19.5 | LGPL-3.0 | tray icon (used unmodified) |
| PyInstaller (build only) | 6.22.3 | GPL-2.0 with bootloader exception | the exception allows any licence for the built exe |
| Python, tkinter | 3.12 | PSF / Tcl-Tk licence | |

### Important: H.264 and the GPL

When the PC has no hardware H.264 encoder (NVIDIA NVENC, Intel Quick Sync, AMD AMF), DeskVR-PC
falls back to the **x264** software encoder that comes inside PyAV's wheel. x264 is **GPL-2.0**.
`DeskVR-PC.exe` therefore contains GPL code. For your own use this changes nothing. **If you give
`DeskVR-PC.exe` to anyone else**, the GPL applies to that copy: you must also offer them the
complete source (this repository plus PyAV/FFmpeg/x264 sources). The simplest way to avoid that is
to share the source and let them build it with `pc-server\build_pc.bat`.

### Virtual Display Driver (bundled, installed only after you confirm)

Virtual Display Driver 26.12.3, driver-only x64 package
(`VirtualDisplayDriver-x64.Driver.Only.zip`, SHA-256
`9238068c6288e05445381e7bfb111d71e1a554d44f5f9293d5156d181c83c066`), from
https://github.com/VirtualDrivers/Virtual-Display-Driver, is included unmodified in
`DeskVR-PC.exe` and installed only when you click **Add virtual monitors** and confirm. Licence:

> MIT License
>
> Copyright (c) 2024 Virtual Display
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
> associated documentation files (the "Software"), to deal in the Software without restriction,
> including without limitation the rights to use, copy, modify, merge, publish, distribute,
> sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
> furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or
> substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
> NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
> NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
> DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT
> OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

## Environments (virtual places)

**webgl-noise** (https://github.com/ashima/webgl-noise, MIT, Copyright 2011 Ashima Arts and Stefan
Gustavson). The 3D simplex noise function is copied unchanged into `app/src/main/assets/env/env_common.glsl`
(with its licence header); the mountain, space and cinema places are DeskVR's own GLSL built on it.

**NASA Visible Earth, "Blue Marble"** (NASA imagery, US public domain; NASA asks for credit, given
here). `app/src/main/assets/env/earth_day.jpg`, 4096 x 2048, 1.4 MB, is the Earth in the Space place.
The copy used was taken from the example folder of three-globe (https://github.com/vasturiano/three-globe,
MIT), which redistributes NASA's picture. Clouds, air glow and stars are drawn procedurally.

Nothing else is bundled for environments: no photos, HDRIs or models (APK grows by ~1.5 MB).

## DeskVR's own assets

Icons, UI sounds and the PC app icon are generated by scripts in `tools/` (no third-party art or
audio). No Meta/Horizon, Chrome, YouTube or Claude branding is used.

## Apps the person installs themselves (not bundled)

**Shizuku** (https://github.com/RikkaApps/Shizuku, Apache-2.0, free on Google Play and GitHub). Only
for the phone's apps in VR: it starts DeskVR's helper with the phone's own "shell" rights through
Wireless debugging, without a PC or root. DeskVR works without it (the PC, websites, photos and videos, and
DeskVR's web screens only).

## Your room, rebuilt (21 Dec)

The room outline reads ARCore's own surfaces and depth (Google Play Services for AR, already used for position
tracking). The way plane outlines and depth pixels are turned into 3D points follows Google's ARCore SDK for
Android samples (https://github.com/google-ar/arcore-android-sdk, Apache-2.0); no code or assets were copied.
