# DeskVR Glass design system

DeskVR Glass is DeskVR's own look for everything you see in the headset: dark frosted glass, large
rounded corners, pill buttons and one blue accent. It is inspired by how modern standalone headsets
feel, but it uses no one else's name, logo, typeface, sounds or icons.

**Source of truth:** [`design/tokens.json`](design/tokens.json). Everything else is generated from it:

| Output | Made by | Used by |
|---|---|---|
| `GlassTokens.kt` (Kotlin constants) | Gradle task `:core:generateGlassTokens` | VR renderer, Compose theme, unit tests |
| `design/tokens.css` | `python3 tools/gen_tokens_css.py` | HTML UI kit and mockups |
| `app/src/main/res/raw/ui_*.wav` | `python3 tools/gen_ui_sounds.py` | `Feedback` (SoundPool) |
| `GlassIconData.kt`, `design/icons/*` | `python3 tools/gen_icons.py` | icon atlas, mockups |

Change a value in `tokens.json`, rebuild, and both the VR UI and the phone settings screen follow.
A unit test (`GlassUiTest.tokensMatchJson`) fails if the generated Kotlin drifts from the JSON.

## Units

**1 dp = 1 mm at 1 m** (angular). A control `N dp` wide covers the same angle at any distance: the
renderer multiplies by `0.001 × distance × uiScale` metres. UI scale is 80–140% (setting).

## Colour

| Token | Value | Use |
|---|---|---|
| glassTint | `#16181C` at 84% | panel fill over the blurred passthrough |
| glassTintHighContrast | `#16181C` at 96% | high-contrast mode |
| glassStroke | white 12% | 1 px inner edge; 2 px at 60% in high contrast |
| textPrimary | white | labels, values |
| textSecondary | white 64% | supporting text (becomes white in high contrast) |
| accent | `#2D7BFF` | rings, slider focus, focus ring (not under text) |
| accentStrong | `#2368E8` | primary button fill with white text (4.98:1) |
| selectedFill / onSelected | white / `#111317` | selected = white pill with dark content |
| danger / dangerFill | soft red text / `#C93338` fill | destructive actions |

Contrast is checked with the glass compositing model (`Contrast.glassOver`) against a white wall,
a mid-grey room and black. All text pairs are at least 4.5:1; the table is in `design/REVIEWS.md`.

## Type

Inter (SIL OFL 1.1), Regular and SemiBold, rendered from a signed-distance-field atlas so it stays
sharp at any size. Scale (size/line, dp): display 32/40, title 24/30, headline 20/26, label 18/24,
body 17/24, caption 15/20, micro 13/16. Nothing below 13 dp; body text is 17 dp (about 1° at 1 m).

## Shape, space, size

- Radius: panel 28, card 20, control 16, key 14, pill = fully round.
- Space: 4 / 8 / 12 / 16 / 24 / 32 / 48.
- Targets: minimum 48 dp, primary 60 dp, at least 12 dp apart. `UiMetrics.clampTarget` keeps hit
  areas at 48 dp or more even at 80% UI scale.
- Dock 76 dp tall with 60 dp buttons; slider hit area 60 dp; keys 58 dp tall.

## Elevation

Every glass layer has a soft shadow below it and a 1 px highlight along the top edge. Hovered
controls lift 4 mm toward you; pressed ones push in 3 mm.

## Motion

120 / 180 / 250 ms, easing `cubic-bezier(0.2, 0.8, 0.2, 1)`, or a spring (stiffness 380, damping
0.62) for pop-ins. Hover: scale 1.06, lift, brighten. Press: scale 0.97, dim. Panels open from 0.92
scale with a fade. Tooltips wait 450 ms. Toasts last 2.5 s. **Reduce motion** turns every scale,
lift and bounce into a plain fade.

## Sound and haptics

Short synthesized blips (no samples from anyone else): hover 2400 Hz tick, click 1400 Hz, open and
close two-note sweeps, recenter and toast chimes. Volume setting 0–100%; a 12 ms vibration on click
(setting).

## Components

All components have default, hover, pressed, focused, disabled and selected states (see the UI
Gallery and `design/png/ui-kit.png`).

| Component | Where | Notes |
|---|---|---|
| Dock | world-locked 0.9 m, 30° below eye level, tilted 20° toward you | Home (gather), Browser, Claude, YouTube, PC (dot = running), divider, Layouts, Keyboard, Passthrough, Recenter, status pill (clock, connection, battery) that opens quick settings. Tooltips after 450 ms. |
| Quick settings | above the dock | tiles (passthrough, low power, keyboard, PC), sliders with text labels (volume, passthrough, eye distance, lens k1/k2, sharpness), thermal row, 60/120 Hz, Settings, Exit VR (quiet red). |
| Layouts | above the dock | five icon tiles. |
| Window chrome | on each screen | rounded content corners, grab-bar pill + round close below the centre, corner handles and a top pill (back, reload, address or title, rotate, size, curve) on hover. Unfocused screens dim to 82%. New screens scale in from 0.92. |
| Pointer | always on top | fading ray, white ring with a centre dot, filled dot while pinching, hover glow, constant angular size. |
| Hands | setting | off, fingertips, or skeleton; a faint thumb–index line shows a pinch is close. |
| Web-pose menu | at the hand | glass discs on an arc with icon and label, staggered springy pop-in, white when hovered. |
| Keyboard | 0.8 m, tilted | rounded keys, shift/caps, mic key (dictation), suggestion bar, close. |
| Toasts | only head-following UI | glass pills low in view with lazy follow (10° dead zone), fade after 2.5 s, up to 3. |
| Dialog | in front of you | glass card with two pill buttons; used for Exit VR and for "switch to low power?" offers. |
| Void | when passthrough is off | dark gradient with soft floor shadows under screens and the dock. |
| HUD | upper left, lazy follow | small glass card; turns dark red when the phone is hot. |
| Settings (phone) | Compose | same tokens, Inter, glass cards on the void gradient, pill buttons. |

## Icons

Original glyph icons from Lucide (ISC licence, `design/icons/LUCIDE_LICENSE.txt`), always paired
with a text label. No brand logos: Browser is a globe, Claude is a generic sparkle "assistant" glyph,
YouTube is a play button, PC is a monitor. To swap one, change its mapping in `tools/gen_icons.py`
and re-run it.

## Accessibility settings

UI size, reduce motion, high contrast, glass blur on/off, UI sound volume, vibration, hand style.
