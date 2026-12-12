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

- App windows now stream as H.264 like whole displays (MJPEG only if the PC is older or H.264 fails). When
  a shared window changes size its stream restarts (a short pause). Window capture uses `PrintWindow`; a few
  apps (some games, DRM video) show black.
- Minimised windows are not listed and can't be shown.
- The phone's hardware decoder limits how many sharp screens play at once. The performance manager
  lowers size and frame rate as screens are added; 8-10 screens will not all be sharp at 30 fps.
- Rotation only (3DoF) by default. Position tracking (6DoF) is an option that uses ARCore: it needs texture in
  view (a blank wall stops it), always uses the main camera, costs more battery and heat, and may ask to
  install Google Play Services for AR the first time. When ARCore loses tracking the view holds still.
- Passthrough is one flat camera picture shown to both eyes: it is not depth-correct, and it is not equal to a
  headset with stereo passthrough cameras.
- Hand tracking on the PC adds the cable's round trip (a few ms) and the laptop's model time (about 25 ms on
  a CI machine's CPU) to each result. The phone predicts hands forward to hide it; if it feels late, set
  Settings > Hands > "Hand tracking runs on" to Phone.
- The mouse pointer drawn into PC screens now has its real shape (text cursor, resize arrows, hand),
  read from Windows; animated cursors (the spinning busy circle) show one still frame.
- Ctrl+Alt+Shift shortcuts also reach the Windows app that has focus (Windows has no way to hide a key
  from apps without a driver); Ctrl+Alt+Shift+Enter could, in rare apps, do something there too.
- USB-C carries data, not video: `adb reverse` (needs USB debugging and adb on the PC) or USB tethering
  (no developer mode; Windows may then use the phone's mobile data for its own internet).
- Changing the number of virtual monitors from the headset needs you to lift the headset for Windows'
  permission prompt (it appears on a secure screen that capture can't see).
- By default the headset may change the resolution of virtual displays only, never your real monitor.
- Depth for pushing/pulling windows is estimated from palm size.

## Not yet verified (test these first)

Pass 4 (ghost hands, hand tracking on the PC, cable first, keyboard-and-mouse mode) is built and tested in
CI only. On your laptop and S23, check in this order:
- The USB cable: Get USB tools, then the DeskVR window says "Phone connected by cable", then pairing works.
- Ghost hands line up with your real hands and look white and see-through (Settings > Hands > Ghost fill).
- The performance overlay's hands line says "PC" (tracking on the laptop) and the rate stays near 30/s.
  Pull the cable: it should switch to the phone ("GPU" or "CPU") within a few seconds.
- Keyboard-and-mouse mode: the mouse pointer shows on the screens; looking at a screen moves it there;
  Ctrl+Alt+Shift + arrows move the screen you look at.
- Corner resize: no jump when the fist closes; sideways-only moves shrink and grow.
- Browser / YouTube from the menu open on a PC screen.

- Hand gestures in the headset (HAND_REPORT.md, "What to test first").
- Real-hand cut-out quality and its cost on the S23's GPU.
- Wi-Fi bandwidth with 3+ H.264 screens on a home router.
- The Samsung install wording in INSTALL.md against your phone's One UI version.
- The PC app window and tray on a real desktop (CI builds the window on a VM; the tray is not checked).
- USB tethering and `adb reverse` with a real cable: neither has been tried.
- Capture-to-decoded latency per screen (shown in the headset's performance overlay).
- Changing a virtual display's resolution or turning it to portrait from the headset.
- Position tracking (Settings > Passthrough): lean left and right, the screens should stay put; cover the
  camera, the view should hold still and carry on without a jump.
