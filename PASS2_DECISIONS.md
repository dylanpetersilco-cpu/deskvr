# Pass 2 decisions

Decisions made without asking, as requested. Newest parts are added at the end.
Nothing here has been tried on a phone yet; every item is "built and unit-tested", not "works on hardware".

## Part 1: direct hand grabbing (no mouse, no ray, no cursor)

1. **The ray and cursor are gone everywhere.** The renderer walks a `RenderPlan` (core) and the only
   pointer-like layer, `DEBUG_POINTER`, is only added when Settings > Hands > "Advanced: show pointer"
   is on (off by default). It is a small dot, drawn only in that mode, so it costs nothing otherwise.
   A unit test checks the default plan, and another scans the VR source for the old ray/cursor calls.
2. **Targets are picked in screen space.** The phone camera sees your hand where you see it (the
   passthrough is the same camera). A "touch ray" goes from your eyes through the point where the hand
   appears on the passthrough. Whatever that ray hits is what you are touching. Depth (from palm size)
   is only a soft "is the hand reaching forward?" check (`hoverMinReach`, default 0.15 of your reach).
3. **Touch point = 65% index tip + 35% thumb tip.** That point barely moves while a pinch closes (both
   fingers move toward it), so a pinch lands where you aimed. Grabbing uses the palm centre, which barely
   moves while the hand closes into a fist.
4. **Fist always beats pinch.** The classifier measures 3D finger curl (MediaPipe z included) so fingers
   pointing at the camera are not mistaken for a fist, and a pinch only counts while the index finger is
   out. A pinch turning into a fist cancels the touch (no click).
5. **The window to grab is the one hovered just before the fist closed** (remembered for 400 ms):
   curling fingers moves the landmarks, so the hover at the moment of the fist is not trusted.
6. **Push/pull is multiplicative**: window distance = start x (4.0/0.5)^(reach change), clamped to
   0.5-4 m, so small hand movements near you are fine control and big ones go far.
7. **Two fists on the same window scale it** by the change in angle between the hands (works at any
   distance). When one hand lets go, the other carries on moving it from where it is.
8. **Corner fist = resize with the aspect ratio locked**, sizes kept within 10-50 inches per side.
9. **Click rules for content (web pages, PC screens):** pinch + release within 300 ms without moving
   = click. Held still 550 ms = long press. Moved more than 1.2 degrees = drag/scroll. Released between
   300 and 550 ms = nothing (a hesitant pinch never clicks by accident).
10. **UI buttons, keys and the menu act like real buttons:** pressed look on pinch, action on release,
    unless you dragged off the button. Sliders follow the pinch and save on release.
11. **PC screens:** click = left click, long press = right click, drag = mouse wheel (drag down to scroll
    up, like a touchscreen), long press then drag = left-button drag. Mouse/keyboard control on the PC
    stays off by default (the PC's config decides).
12. **Pinching the grab bar or a corner shows a hint** ("make a fist") instead of moving, so pinch and
    fist never compete.
13. **Hand identity is locked while holding** (window or pinch): the tracker keeps each physical hand in
    its slot by position, and labels only break ties, so a left/right swap can't move a grab to the
    other hand. Jumps over 25 degrees in one frame are ignored while holding.
14. **Tracking lost mid-grab:** the window stays still for 300 ms; if the fist comes back it continues
    from where it is (re-anchored, no jump), otherwise it is released gently.
15. **Smoothing while holding:** dead zone 0.25 degrees, exponential low-pass (time constant from the
    "Held-window smoothing" setting), distance smoothed twice as much as direction.
16. **Latency:** hand tracking runs at ~30 fps; landmarks are predicted (velocity, capped at 60 ms) to
    the timestamp of the camera frame on screen, plus 20 ms for touch, and re-evaluated every display
    frame (60/120 Hz).
17. **Real hands cutout (default look):** camera pixels inside a soft hand-shaped mask (palm polygon
    + 15 finger capsules + wrist, sized from palm width, slightly dilated, feathered) are drawn over the
    screens and panels. Only the rectangle around each hand is redrawn. The shader uses the same formula
    as the unit-tested core code. "Virtual hands" (glow skeleton) is the fallback; "Both" and "Off" are
    options too. With passthrough off, the cutout still shows your hands (the camera is still running).
18. **Hover feedback:** an open hand over a window gives it a soft blue halo and lifts it 2 cm toward
    you; held windows glow fully. Fingertip hover highlights buttons with snap (1.5 degrees), an
    enlarged area once hovered (2.5 degrees) and 80 ms hysteresis so it never flickers.
19. **Grab/release feedback:** new synthesized "grab" and "release" sounds (tools/gen_ui_sounds.py, no
    third-party audio) plus a short vibration; a ripple shows where a pinch landed.
20. **Reach calibration (optional, ~15 s):** pinch five dots, then hold your hand at your chest for 3 s
    and stretch your arm for 3 s. It fits a touch offset/scale and your near/far reach and saves them.
    Start it from Settings > Hands (it opens the headset view).
21. **Flat debug mode:** the Debug view now draws the hand mask, the touch point, the live gesture and
    grab state, and two fake windows you can hover, grab with a fist and click with a pinch. It uses the
    same core classes as VR.
