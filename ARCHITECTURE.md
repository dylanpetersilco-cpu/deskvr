# DeskVR architecture (Windows-first)

**Windows PC = the computer. Galaxy S23 in a headset case = the display and hand-tracking client. Windows companion = display management, streaming and input bridge.**

```
 WINDOWS PC                                                       GALAXY S23 (in headset)
 ┌──────────────────────────────────────────────┐                 ┌──────────────────────────────────────────┐
 │ Apps you drag onto any display               │                 │ VrScene (GL ES 3, 60/120 Hz, 2 eyes)     │
 │                                              │                 │  ├ Screen 1 ← PcScreenContent(display 2) │
 │ Display 1 (real)   Display 2..4 (virtual,    │                 │  ├ Screen 2 ← PcScreenContent(display 3) │
 │                    Virtual Display Driver)   │                 │  ├ Screen 3 ← PcScreenContent(display 4) │
 │        │                │                    │                 │  └ web screens (GeckoView)               │
 │        ▼                ▼                    │                 │                                          │
 │  pc-server/server.py (one process)           │   Wi-Fi or USB  │ PcVideoContent per screen:               │
 │   /video?monitor=N  capture → H.264 encoder  │ ═══════════════▶│  HTTP → VideoStreamParser → MediaCodec   │
 │     (NVENC/QSV/AMF/MF, else x264) per display│  DeskVR video   │  (hardware) → SurfaceTexture → mipmapped │
 │   /stream  MJPEG fallback; ?source=window:H  │  stream v1      │  texture (TextureCopier)                 │
 │   /monitors names, virtual flag, VDD status  │                 │  falls back to PcMirrorContent (MJPEG)   │
 │   /pair 6-digit code → token                 │                 │                                          │
 │   /stats capture/encode ms, fps, Mbit/s      │                 │ Hands: CameraX → MediaPipe → HandGate →  │
 │   UDP 47620 "Find my PC"                     │◀═══════════════ │  GestureClassifier → PinchTouch (direct  │
 │   ws :8766 input bridge (pynput):            │  JSON input     │  touch, no ray) → PcScreenContent → PcControl │
 │     move, left/right/middle, wheel,          │                 │                                          │
 │     keys + Ctrl/Alt/Shift/Win, text          │                 │ Bluetooth keyboard/mouse on the phone →  │
 │   UsbLink: adb reverse tcp:8765/8766         │
 │   app.py: window + tray, pairing QR, VDD     │
 │     install/remove (confirmed + UAC)         │                 │  PcControl.key / text                    │
 └──────────────────────────────────────────────┘                 └──────────────────────────────────────────┘
```

## Transports

| Mode | How the phone reaches the PC | Notes |
|---|---|---|
| Wi-Fi | The PC's LAN address (found with *Find my PC*, UDP broadcast on port 47620) | Companion binds the LAN address only, plus loopback; private-network clients only |
| USB cable (adb) | `127.0.0.1` on the phone, forwarded to the PC by `adb reverse` (the companion keeps it set up) | Needs USB debugging and adb on the PC. The cable carries data; the S23 cannot take video **in** over USB-C |
| USB cable (tethering) | The PC's address on the phone's USB-tethering network, found by *Find my PC* (the phone broadcasts on every interface) | No developer mode or adb. Windows has the RNDIS/NCM driver built in. Windows may also route its internet through the phone while it is on (see DECISIONS 59). Not tried with a real phone |

Bluetooth is not used for video (too slow). Samsung DeX is not part of the design (DECISIONS 80).

### Comparing the connections

From specifications and design, **not measured** on the S23 and your PC yet (that is the first hardware test).

| | USB cable, `adb reverse` | USB cable, tethering | Wi-Fi (5 GHz, same router) | Bluetooth |
|---|---|---|---|---|
| Latency added | ~1 ms; most predictable | ~1 ms | 2-10 ms, with spikes when the air is busy | 20-100 ms |
| Bandwidth | S23 port is USB 3.2 Gen 1; adb's forwarding, not the cable, is the limit (well above 3 x 15 Mbit/s) | hundreds of Mbit/s | 100-600 Mbit/s real, shared with everything on the router | ~2 Mbit/s: can't carry video |
| Stability | best: no interference | best | depends on the room, distance and neighbours | n/a for video |
| Image quality | same H.264 settings on every link; a wired link can use a higher bitrate without stalls | same | may need a lower bitrate when the signal drops | n/a |
| Setup | USB debugging on the phone + adb on the PC (DeskVR fetches adb) | turn on USB tethering; no developer mode | type nothing: *Find my PC* | n/a |
| Battery | phone charges from the PC while connected | charges | radio costs battery | low |
| Compatibility | any Windows PC with a USB port | Windows' built-in RNDIS/NCM driver | any PC on the same network | used only by keyboards and mice |
| Reliability | cable can be pulled; DeskVR falls back to Wi-Fi | same; Windows may route its own internet through the phone | router or band changes break it; DeskVR reconnects | n/a |

**Choice:** the USB-C cable is the default (DECISIONS 73), Wi-Fi is the wireless alternative. The cable
carries data only: the S23's USB-C port can output video but not take it in.

## Why three screens are three desktops

Each headset screen opens its own `/video?monitor=N` stream. The companion captures **only display N** and encodes it with **its own encoder instance**. Windows treats each Virtual Display Driver monitor as a real display: its own resolution, its own windows, its own taskbar if you want. Moving a window between headset screens is moving it between Windows displays. This is tested in CI: `tests/test_server_http.py` checks three streams carry three different pictures, and the `virtual-displays-windows` job installs the driver on a Windows runner and checks three real virtual displays.

## Wire formats

- **Video stream v1** (`core/.../net/VideoStream.kt`, `pc-server/deskvr_video.py`): 16-byte header `"DVRV" | 1 | codec(1=H.264) | w | h | 6×0`, then frames `len u32 | flags u8 (1 key, 2 SPS/PPS) | 3×0 | pts µs u64 | Annex-B`. Big-endian.
- **Input** (`core/.../input/PcInput.kt`): JSON `{"type":"move|down|up|scroll|key|text|focus", "monitor":N, "x":0..1, "y":0..1, "button":"left|right|middle", "dx", "dy", "key", "ctrl", "alt", "shift", "win"}`.
- **Discovery**: `DESKVR-FIND 1` → `DESKVR-HERE 1 <port> <pairing 0|1> <pc name>`.

## Security

- **Encrypted link (TLS 1.2+).** The companion makes its own EC P-256 certificate once (`deskvr_tls.py`,
  kept next to `config.json`) and serves HTTPS and WSS. The headset **pins** the certificate's SHA-256:
  from the pairing QR (`fp=`), or learned on the first connection after pairing by typed code, with a
  12-character security check code shown on both screens to compare. A different certificate is refused.
  Plain HTTP on the same port only serves the "get the phone app" page, the APK and `/health` (HTTP 426
  for everything else). The phone app allows no cleartext traffic at all.
- Every endpoint except `/health` and `/pair` needs the token (constant-time compare).
- Pairing: 6-digit code printed on the PC, changes each start, closes after 10 minutes or 5 wrong codes.
- Only private/loopback clients are answered; the phone only allows cleartext to the configured PC on a private address.
- Mouse/keyboard control stays **off** until `allow_control` is set to true on the PC.

## Gestures on PC screens

| Gesture | Windows action |
|---|---|
| Point (index knuckle ray) | Cursor follows |
| Thumb + index pinch | Left click; hold and move = drag |
| Thumb + middle pinch, release | Right click |
| Thumb + middle pinch, move | Scroll wheel (drag up = scroll down, like a touchscreen) |
| Pinch the handle bar / corner | Move / resize the floating screen (never sent to Windows) |
| Two-hand pinch on a screen | Scale it |
| Phone's Bluetooth keyboard | Keys and shortcuts (Ctrl/Alt/Shift/Win held) |

## Pass 2 additions

- **App windows without a driver:** `/stream?source=window:HWND` (PrintWindow capture, MJPEG only) and
  pointer input aimed at that window (`"window": HWND` in the input message; the PC maps it onto the
  window's current rectangle and brings it to the front on press).
- **Performance manager** (`core/stream/StreamPlanner.kt`): per-screen stream size from apparent size,
  slow then pause out of view, total decode budget. `PcScreenContent.applyPlan` forwards it to the H.264
  player (pause closes the stream so the PC stops encoding) or the MJPEG player.
- **Hands:** pass 2 replaced the pointer ray with direct touch in image space (see `HAND_REPORT.md`).
  Only the stray-hand gate and the pinch thresholds were kept from the earlier ray model.
- **PC app:** `DeskVR-PC.exe` (PyInstaller, one file, window + tray). It shows the pairing QR
  (`deskvr://pair?host&port&code&name`, never the token), serves the phone app at `/` and `/DeskVR.apk`
  on the LAN, and installs or removes the Virtual Display Driver only after a confirmation box and UAC.

## Pass 3 additions

- **Encrypted link**: HTTPS/WSS with the companion's own pinned certificate (see Security).
- **Display management**: `/display/modes`, `/display/set` (next size, closest shape, or exact size; portrait by
  turning the display 90°), `/display/count` (the PC window confirms, then UAC). `deskvr_modes.py`.
- **Latency**: video pts = capture time on the PC; `/time` + `ClockSync` give capture-to-decoded age per frame.
- **Workspace**: `ScreenState` gained tilt, turn, aspect lock and minimized; `Workspace.kt` holds orientation
  presets, letterbox fit, maximize and named workspaces; layout text format v2.
- **Input**: `focus` message brings the display's top window forward; drags carried onto another PC screen move
  the cursor to that display with the button held.
