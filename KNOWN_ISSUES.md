# Known issues and limits

Honest list, December 2026. **Nothing has run on a real phone, headset or your PC yet.** The PC
app's capture and H.264 encoding, three virtual displays and the exe start-up ran on GitHub's
Windows VMs (no GPU); the phone app compiles, passes lint and unit tests.

## Must-know

1. **Signing secrets not added yet.** Until `DESKVR_KEYSTORE_B64` and `DESKVR_KEYSTORE_PASSWORD`
   are added as GitHub repository secrets, `DeskVR.apk` in DeskVR-dist is the **debug-signed**
   build. It installs fine, but each CI run may use a different debug key, so updating can need
   **uninstall first** (you lose DeskVR's settings). With the secrets, updates install over the top.
2. **SmartScreen and Play Protect warnings** are expected: neither app is code-signed by a paid
   certificate or published in a store. INSTALL.md shows how to get past them.
3. **H.264 software encoding is GPL x264** (inside PyAV). Fine for you; see THIRD_PARTY.md before
   giving the exe to anyone.

## Limits by design

- App windows stream as MJPEG only (sharper H.264 is only for whole displays). Window capture uses
  `PrintWindow`; a few apps (some games, DRM video) show black.
- Minimised windows are not listed and can't be shown.
- The phone's hardware decoder limits how many sharp screens play at once. The performance manager
  lowers size and frame rate as screens are added; 8-10 screens will not all be sharp at 30 fps.
- 3DoF only (head rotation). No positional tracking.
- USB-C carries data (`adb reverse`), not video; it needs USB debugging and adb on the PC.
- Depth for pushing/pulling windows is estimated from palm size.

## Not yet verified (test these first)

- Hand gestures in the headset (HAND_REPORT.md, "What to test first").
- Real-hand cut-out quality and its cost on the S23's GPU.
- Wi-Fi bandwidth with 3+ H.264 screens on a home router.
- The Samsung install wording in INSTALL.md against your phone's One UI version.
- The PC app window and tray on a real desktop (CI only checks it starts headless).
