# DeskVR – project and resource audit (December 2026)

This compares the existing projects and the 16 resources in the brief against the goal: **the Windows PC is the computer, the Galaxy S23 in a headset case is the display client, and a Windows companion manages displays, streaming and input.** Licences were read from each project's own repository or site.

## 1. The four projects

| Project | What it is | Licence | What it does well | Gaps for this goal | What DeskVR took |
|---|---|---|---|---|---|
| **DeskVR (Project A, this repo)** | Native Kotlin phone-VR desktop: GL ES 3 stereo renderer, CameraX passthrough, MediaPipe hands, GeckoView web screens, Python PC companion | Ours | Working stereo renderer, mipmapped text, glass UI, pinch/grab/resize, layouts, saved state, 83+ unit tests, CI-built APK | PC screens were MJPEG mirrors of physical monitors only; left-click only; token typed by hand; Wi-Fi only; no virtual displays | Kept as the base (it is the only one we own outright and can change freely) |
| **CardboardXR** | Unity phone-VR desktop with MediaPipe hands and ARCore | Apache-2.0 | Measured pinch thresholds, palm-velocity prediction, stray-hand gate, knuckle ray; ARCore 6DoF experiments | Unity runtime; ARCore holds the camera and caps the display at 60 Hz in 6DoF; camera FOV (~68°×42°) loses hands at the edges | Ideas, re-implemented in `core` with credit (see `THIRD_PARTY_NOTICES.md`): thresholds 0.40/0.80, prediction gain 0.8 / 150 ms, 2-result gate and 0.8 m new-hand limit, knuckle ray |
| **Pocket XR** | Native Kotlin phone XR with embedded moonlight-common-c and a PC helper that runs one Apollo (Sunshine fork) instance per screen, each on its own SudoVDA virtual display | GPL-3.0 | Proves the architecture: one virtual display + one encoder per headset screen gives truly independent monitors | GPL-3.0 would force DeskVR to GPL; runs several full game-streaming servers | The architecture idea only (no code). DeskVR's companion does the same job in ~600 lines of our own Python with permissive dependencies |
| **CanterVR** | Commercial phone-VR productivity app (Unity-style), up to 3 screens, ARCore tracking, passthrough, Bluetooth keyboard/mouse | Proprietary, subscription | Polished product, 3 screens | Closed source, paid, phone-primary | Feature benchmark only (3 screens is our minimum) |

## 2. The 16 resources

| # | Resource | Licence / cost | Role it could play | Decision |
|---|---|---|---|---|
| 1 | Antigravity | Free dev tool (Google) | AI IDE | Not a runtime dependency. Not needed: code is written and tested here and in CI |
| 2 | Figma | Freemium design tool | UI mock-ups | Not needed: the glass design system is generated from `design/tokens.json` |
| 3 | v0 | Freemium (Vercel) web UI generator | React UI | Not applicable: the headset UI is native GL, settings are Compose |
| 4 | MediaPipe | Apache-2.0 | Hand landmarks on the phone | **Used** (Hand Landmarker, GPU delegate) |
| 5 | ARCore | Free SDK, proprietary licence | 6DoF position tracking | **Deferred.** It takes over the camera (conflicts with CameraX + MediaPipe) and CardboardXR measured a 60 Hz cap in 6DoF. Rotation-only (3DoF) is what ships; see status report |
| 6 | Unity | Proprietary, free tier | Engine | **Not used.** Would mean a rewrite and a closed runtime; the native renderer already works |
| 7 | CameraX | Apache-2.0 | Passthrough camera | **Used** |
| 8 | Virtual Display Driver (VDD) | MIT, signed driver | Real extra Windows monitors with no cables | **Used** (installed by `setup_virtual_displays.ps1` from winget; the companion detects and streams its monitors) |
| 9 | Sunshine | GPL-3.0 | Game-streaming host (NVENC etc.) | **Not used as code** (GPL). It streams one desktop per instance; we needed one stream per display in one process |
| 10 | Moonlight | GPL-3.0 | Streaming client | **Not used** (GPL; one stream per client) |
| 11 | Deskreen | AGPL-3.0 | Turns a browser into a second screen via WebRTC | **Not used** (AGPL; browser-based client, one screen per tab) |
| 12 | scrcpy | Apache-2.0 | Android-to-PC mirroring over adb | **Idea used:** `adb reverse` as the USB transport (the cable carries data, not video) |
| 13 | FOLD | Proprietary freeware | Windows → Android extra monitors | **Architecture validated:** VDD display → capture → H.264 → TCP over Wi-Fi or ADB → Android MediaCodec. DeskVR does the same with its own code |
| 14 | CardboardXR | Apache-2.0 | (see above) | Ideas used with credit |
| 15 | Pocket XR | GPL-3.0 | (see above) | Architecture idea only |
| 16 | CanterVR | Proprietary | (see above) | Benchmark only |
| – | Apollo / SudoVDA (found via Pocket XR) | GPL-3.0 / driver licence | Sunshine fork that creates its own virtual displays | Not used: VDD (MIT) does the virtual display part, our companion does the streaming |
| – | PyAV (FFmpeg) | BSD-3 (wrapper), FFmpeg LGPL build in wheels | H.264 encoding on the PC | **Used**; picks NVIDIA NVENC, Intel QSV, AMD AMF, Media Foundation, then x264 |

## 3. What the audit decided

1. **Keep DeskVR as the base**, Windows-first. No phone-primary design, no Unity rewrite.
2. **Independent monitors come from Windows itself**: Virtual Display Driver adds real displays; the companion streams each one separately. A mirrored or split desktop is not used anywhere.
3. **H.264 per display, decoded in hardware on the phone** (MediaCodec → SurfaceTexture → mipmapped texture). MJPEG stays as an automatic fallback.
4. **USB-C carries data, not video**: the S23's USB-C port can't accept a video input, so the cable is used as a network link with `adb reverse`, like scrcpy and FOLD.
5. **No GPL/AGPL code** is copied, so DeskVR's licence stays open.
