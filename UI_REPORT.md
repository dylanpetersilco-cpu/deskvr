# DeskVR Glass UI report

**Honest status:** everything below compiles and the UI maths is unit-tested, but **none of it has
been seen on a phone or in a headset.** "Built" means the code exists and the cloud build passes.
"Tested" means a unit test checks it. Nothing is marked "works on hardware".

## Status by component

| Component | Built | Unit-tested logic | Seen on hardware |
|---|---|---|---|
| Tokens → Kotlin / CSS / sounds / icons | yes | yes (generated values match JSON) | n/a |
| SDF glass renderer (shapes, shadows, text, icons, one draw per layer) | yes | SDF generator only | no |
| Passthrough blur (320 px, 3 Kawase passes) | yes | no | no |
| Void background with floor shadows | yes | no | no |
| Dock (buttons, running dots, divider, status pill, tooltips) | yes | layout, symmetry, order, scale, tooltip clamp | no |
| Quick settings (tiles, sliders, thermal, 60/120 Hz, Settings, Exit) | yes | target sizes | no |
| Layouts popover | yes | no | no |
| Window chrome (grab bar, close, corners, top pill, focus dim, spawn anim) | yes | chrome layout, constant angular size | no |
| Pointer (ray, ring, pinch dot, glow, on top) | yes | no | no |
| Hands (off / fingertips / skeleton) | yes | no | no |
| Web-pose menu as glass discs | yes | no (menu logic unchanged and already tested) | no |
| Keyboard (keys, shift/caps, mic, suggestions, close) | yes | layout, suggestions | no |
| Toasts (lazy follow, 2.5 s, max 3) | yes | lazy follow | no |
| Dialog (Exit VR, low-power offer) | yes | no | no |
| HUD as glass card | yes | no | no |
| Compose settings restyle + new UI settings | yes | settings clamping | no |
| Debug overlay glass look | yes | no | no |
| UI Gallery (flat view of every component and state) | yes | no | no |
| Motion (easing, spring, reduce motion) | yes | yes | no |
| Contrast / high contrast | yes | yes (4.5:1 over worst backdrop) | no |

Hand tracking, pinch / web-pose / open-palm detection, ray maths, screen move/resize/scale and
layouts were not changed. Their hit-testing now uses the new chrome positions.

## How to look at it without a headset

Open DeskVR, tap **UI gallery** at the bottom of the settings screen. Drag to look around. Tap to
cycle normal → high contrast → reduce motion → no blur. It shows every panel, all button styles in
every state, the window chrome, the menu, two pointers and toasts on the void background.

## 10 likely visual or comfort problems

1. **Blur alignment.** Glass samples the blurred camera image by projecting onto the passthrough
   quad; if zoom/offset calibration is off, the frosted area will look shifted from the real room.
2. **Text sharpness on the phone's lenses.** SDF text is sharp in the eye buffer, but lens
   distortion and render scale below 1.0 may soften 13–15 dp captions. Try UI size 110–120%.
3. **Curved screens.** Chrome (grab bar, corners, top pill) is drawn flat at the right spot of the
   curve; on strongly curved screens corner handles may look slightly off the edge.
4. **Transparency sorting.** Glass layers are drawn in a fixed order (far to near by type). Two
   panels crossing in depth can blend in the wrong order for a moment.
5. **Dock height.** 30° below eye level with a 20° tilt is a guess; on some heads it may sit too
   low or hide behind the headset's nose cut-out. Recenter moves screens, not the dock's pitch.
6. **Battery and heat.** The blur pass and extra fill rate cost GPU time; on an S21 at 120 Hz the
   UI may exceed the 1 ms budget. Blur switches itself off after sustained slow frames.
7. **Sound loudness.** Synthesized clicks may sound sharp through phone speakers; the volume
   setting defaults to 50%.
8. **Keyboard reach.** 0.8 m with a 25° tilt keeps keys in ray range, but long typing sessions
   with a hand ray will be tiring whatever the styling.
9. **Toast placement.** 16° below view centre may be hidden by the lens edge on some viewers.
10. **High contrast in bright rooms.** 96% glass still lets a very bright window show through
    slightly; text stays 4.5:1 in our model, but the model is an approximation of the real camera.

## Simplifications made

- One blur level for every panel (no per-panel blur radius).
- Tooltips only on the dock.
- Floor shadows are flat ellipses, not real shadows.
- Corner handles are an "L" of two rounded strokes, not a true arc.
- The screen's spawn animation is scale + fade; no "fly-in" path.
- Word suggestions use a small built-in English word list, not a dictionary or learning.
- Keyboard and quick-settings focus states exist in the drawing code but there is no non-hand
  focus navigation in VR yet (a Bluetooth keyboard types into screens, it does not move UI focus).
- The gallery is a flat preview, not stereo, and has no hand input.
