# Design critique and accessibility review: DeskVR Glass mockups

I ran these with the `design:design-critique` and `design:accessibility-review` skills against `png/mockups.png`, `png/ui-kit.png` and `tokens.json`. Fixed items were applied to the mockups and/or to the app implementation.

## Design critique

**Overall:** the glass language reads clearly over a bright room and in the void. The dock, quick settings and keyboard feel like one system. The biggest risks are ambiguous icon-only controls and destructive actions placed too prominently.

| Finding | Severity | Fix |
|---|---|---|
| Quick-settings sliders were icon-only. The brightness and lens icons don't say what they change. | 🟡 | Every slider gets a text label on its left and a value on its right (app implementation). |
| A red, filled **Exit VR** in quick settings had the same visual weight as **Settings**. It's easy to hit by mistake right above the dock. | 🟡 | In quick settings it's a quiet pill with red text. The filled red button only appears in the confirm dialog. |
| The window close button disappeared in the void (dark glass on a dark background). | 🟡 | Added a 1.5 dp light stroke and a shadow (fixed in the mockup CSS and the shader border). |
| On the menu buttons, the label pills (caption, 15 dp) were small next to 64 dp discs. | 🟢 | Labels use the 18 dp label style in the app. |
| On first glance at the window chrome, the top control pill sits 72 dp above the window, so it's far from the grab bar. | 🟢 | Kept, as with familiar headset UIs: content controls on top, move/close at the bottom. Documented in DESIGN_SYSTEM.md. |
| The dock tooltip could overlap the quick-settings pill when you hover the last tool icon. | 🟢 | Tooltip placement is clamped inside the dock's span (`TooltipPlacement`, unit-tested). |

**Works well:** a single accent used sparingly; selected = white pill is unmistakable; generous 28 dp panel corners; strong hierarchy in the dialog.

## Accessibility (WCAG 2.1 AA, adapted for VR)

The glass colour is modelled as tint + backdrop × `backdropGain` (0.75). Worst case is a pure-white blurred backdrop; best case is black. The `ContrastTest` unit test enforces the same numbers in the app's generated tokens.

| Text | Background | Worst ratio | Required | Pass |
|---|---|---|---|---|
| textPrimary | glass | 12.67 | 4.5 | ✅ |
| textSecondary (64% white) | glass | 6.20 | 4.5 | ✅ |
| textSecondary | raised tile on glass | 5.17 | 4.5 | ✅ |
| textAccent | glass | 6.26 | 4.5 | ✅ |
| danger text | glass | 5.58 | 4.5 | ✅ |
| warning text | glass | 7.94 | 4.5 | ✅ |
| success text | raised tile | 5.75 | 4.5 | ✅ |
| onAccent | accentStrong | 4.98 | 4.5 | ✅ |
| onSelected | selected (white) | 18.59 | 4.5 | ✅ |
| white | dangerFill | 5.23 | 4.5 | ✅ |
| accent focus ring (non-text) | glass | 3.25 | 3.0 | ✅ |
| textDisabled | glass | 3.06 | exempt (disabled) | n/a |

Changes made after the review:
- The original accent `#2D7BFF` under white text measured only 3.9:1. It's now kept for rings, slider fills and indicators, and button fills use `accentStrong` `#2368E8` (4.98:1).
- The original danger fill `#E5484D` measured 3.9:1. Changed to `#C93338` (5.23:1).
- At 70% opacity the glass tint failed for secondary text over bright rooms (3.5:1). It's now 84%, and the blurred backdrop is dimmed by 0.75.
- **Targets:** minimum 48 dp (4.8 cm at 1 m, about 2.75°), primary 60 dp, gaps ≥ 12 dp. This meets the brief's 3 cm minimum and 4 cm preference. `UiMetrics.clampTarget` enforces it at every UI scale (80–140%). The smallest scaled target is 48 × 0.8 = 38 dp, so it's clamped back up to 48.
- **High contrast mode:** near-opaque glass (96%), a 2 dp white outline, and secondary text raised to primary.
- **Not applicable in a headset:** screen readers and keyboard tab order. The Bluetooth keyboard still works for text entry. Focus order follows the pointer.
