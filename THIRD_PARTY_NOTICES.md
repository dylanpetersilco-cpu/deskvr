# Third-party notices

## Ideas adapted (no code copied)

**CardboardXR** – https://github.com/brenpoly/CardboardXR – Apache License 2.0.
DeskVR re-implements, in its own Kotlin, these techniques and tuning values from CardboardXR's hand tracker: the pinch thresholds (thumb-tip gap over palm width, close below 0.4, open above 0.8), palm-velocity prediction of the latest hand result (gain 0.8, at most 150 ms ahead), the steady-result gate and 0.8 m limit for new hands, and aiming the pointer ray through the index knuckle. See `core/src/main/kotlin/com/deskvr/core/hand/HandMotion.kt` and `GestureConfig.kt`.

**Pocket XR** (GPL-3.0) and **FOLD** (proprietary freeware) informed the architecture (one virtual display and one video stream per headset screen; video over Wi-Fi or `adb` forwarding). No code from either was used.

## Libraries used

| Component | Licence | Where |
|---|---|---|
| MediaPipe Tasks (Hand Landmarker) | Apache-2.0 | Android app |
| CameraX, AndroidX, Jetpack Compose | Apache-2.0 | Android app |
| GeckoView | MPL-2.0 | Android app |
| OkHttp | Apache-2.0 | Android app |
| mss | MIT | PC companion |
| Pillow | MIT-CMU (HPND) | PC companion |
| websockets | BSD-3-Clause | PC companion |
| pynput | LGPL-3.0 | PC companion (used as an unmodified library) |
| PyAV | BSD-3-Clause; its wheels bundle FFmpeg (LGPL) and x264 (GPL-2.0) | PC companion (installed by pip on the user's PC, not redistributed by DeskVR) |
| NumPy | BSD-3-Clause | PC companion |
| Virtual Display Driver | MIT | Installed separately by the user (winget), not bundled |
