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

4. **After updating, pair again only if asked.** Pass 3 encrypts the PC link. A phone paired before it
   learns the PC's security key on its next connection by itself. Update **both** apps together: an old
   phone app can't talk to the new PC app (it answers "update the DeskVR phone app").

## Limits by design

- App windows stream as MJPEG only (sharper H.264 is only for whole displays). Window capture uses
  `PrintWindow`; a few apps (some games, DRM video) show black.
- Minimised windows are not listed and can't be shown.
- The phone's hardware decoder limits how many sharp screens play at once. The performance manager
  lowers size and frame rate as screens are added; 8-10 screens will not all be sharp at 30 fps.
- 3DoF only (head rotation). No positional tracking.
- USB-C carries data, not video: `adb reverse` (needs USB debugging and adb on the PC) or USB tethering
  (no developer mode; Windows may then use the phone's mobile data for its own internet).
- Changing the number of virtual monitors from the headset needs you to lift the headset for Windows'
  permission prompt (it appears on a secure screen that capture can't see).
- By default the headset may change the resolution of virtual displays only, never your real monitor.
- Depth for pushing/pulling windows is estimated from palm size.

## Not yet verified (test these first)

- Hand gestures in the headset (HAND_REPORT.md, "What to test first").
- Real-hand cut-out quality and its cost on the S23's GPU.
- Wi-Fi bandwidth with 3+ H.264 screens on a home router.
- The Samsung install wording in INSTALL.md against your phone's One UI version.
- The PC app window and tray on a real desktop (CI builds the window on a VM; the tray is not checked).
- USB tethering and `adb reverse` with a real cable: neither has been tried.
- Capture-to-decoded latency per screen (shown in the headset's performance overlay).
- Changing a virtual display's resolution or turning it to portrait from the headset.
