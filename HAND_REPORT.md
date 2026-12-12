# Hand interaction report (pass 2, updated in pass 4)

**Pass 4:** hands are drawn as white, see-through ghost hands (DECISIONS 70) and the hand model runs on
the PC, with the phone's own model as a fallback (DECISIONS 71). The camera is held at 30 fps and digital
stabilisation is off (DECISIONS 77). Corner resizing no longer jumps (DECISIONS 76). Checked in CI only:
the PC finds a hand in a real photo (Google's MediaPipe test picture) both from Python and inside the
built DeskVR-PC.exe. Not yet tried with the S23's camera.

**Status: built and unit-tested. Not tried on a phone or in a headset.** Every number below is a
starting value to tune on the S23, not a measured result.

## What changed

The pointer ray and cursor are gone. You act where you see your hand:

| Hand | What it does |
|---|---|
| Open hand near a screen | Hover: soft glow, screen lifts 2 cm |
| Pinch (thumb + index) | Touch content: tap, long press, drag/scroll, long-press-drag |
| Fist | Grab a window: move, push/pull, corner resize, two-fist scale |
| Web pose | Quick menu |
| Open palm to the camera, held | Recenter |

Decisions 1-21 in `PASS2_DECISIONS.md` give the rules and reasons.

## How it works (core, unit-tested)

- `GestureClassifier`: 3D finger curl decides OPEN / FIST / PINCH / WEB / PALM, with debounce.
  Fist always beats pinch. Pinch thresholds 0.40 close / 0.80 open (thumb gap over palm width),
  taken from CardboardXR's measurements (about 0.23 pinched, 1.8-2.1 open).
- `HandGate`: a hand acts only after 2 results in a row, and a new hand must be within 0.8 m
  (the palm detector reports stray "hands" 0.9-1.7 m away).
- `PinchTouch`: tap under 300 ms, long press at 550 ms, drag past 1.2 degrees; a release in between
  does nothing.
- `WindowGrabController`, `GrabFilter`: grab target remembered 400 ms before the fist closed;
  multiplicative push/pull (0.5-4 m); dead zone + low-pass while holding; 300 ms grace when
  tracking drops.
- `DepthEstimator`, `ReachCalibration`, `TouchCalibration`: reach from palm size, tuned by the
  optional 15 s calibration.
- `HandMaskBuilder`: real-hand cut-out geometry (same formula as the GPU shader).

Tests: `DirectTouchTest`, `GrabTest`, `HandMotionTest`, `WebPoseTest`, `OneEuroFilterTest`,
`ProjectionTest` (143 core tests in total pass; see BUILD_REPORT.md for the run).

## What to test first on the phone

1. Debug view (outside the headset): the gesture label must read FIST for a fist and PINCH only
   when the index finger is out. If fists are missed or read as pinches, raise *Grab sensitivity* in Settings > Hands.
2. Tap a PC screen 10 times: count misses. If taps land low or to one side, run **Calibrate reach**.
3. Hold a pinch still: a long press should fire once at about half a second.
4. Fist-grab a screen, move it around and push it away: watch for jumps (report the hand and where).
5. Wave a hand through the camera's view without meaning to: nothing should click.

## Known limits

- Depth comes from palm size, so it is approximate; near/far reach needs calibration per person.
- The camera's field of view (about 68 x 42 degrees on the S23 main camera) loses hands at the
  edges; touch only works where the camera sees your hand.
- Lighting matters: MediaPipe needs a reasonably lit room.
