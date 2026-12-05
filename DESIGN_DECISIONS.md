# DeskVR Glass: design decisions and research

## How this was made (tools and skills)

- **Research:** web search of Meta's public Horizon design documentation (links below), read for
  numbers only. Nothing was copied: no names, logos, typefaces, sounds or icons.
- **Design-system skill:** shaped `design/tokens.json` (colour, type, radius, space, size,
  elevation, motion, layout, blur, sound) and the component list in `DESIGN_SYSTEM.md`.
- **Frontend-design skill:** built the HTML UI kit and mockups (`design/ui-kit.html`,
  `design/mockups.html`) as a reference before any Kotlin, rendered to PNG with headless Chrome.
- **Design-critique and accessibility-review skills:** reviewed the mockups; findings and the fixes
  they caused are in `design/REVIEWS.md`.
- **Code generation from tokens:** a Gradle task turns the JSON into `GlassTokens.kt`; Python scripts
  make the CSS, the icon subset and the UI sounds. Unit tests check the generated values.

## What the research taught (and what we did with it)

| Finding (public guidance) | Our decision |
|---|---|
| Hand and controller targets should be at least about 48 dp, primary controls about 60 dp, with about 12 mm between them. | `targetMin` 48, `targetPrimary` 60, `targetGap` 12; hit areas are clamped to 48 dp even at 80% UI size. Dock buttons are 60 dp. |
| Design in dp that scale with distance (the Spatial SDK uses 500 dp per metre at 0.5 m-ish panels; angular sizing is what matters). | We define 1 dp = 1 mm at 1 m, so a dp is a fixed angle. Panels place at 0.8–1.2 m and multiply by distance. |
| Keep indirect (ray) UI roughly 0.8–3 m away and avoid 0.5–0.8 m, which strains focus. | All panels clamp to 0.8–1.2 m. The keyboard sits at 0.8 m, the dock at 0.9 m. |
| Type scale around H1 32, H2 24, H3 20, body 14–18; nothing tiny; sans-serif. | Display 32, title 24, headline 20, label 18, body 17, caption 15, micro 13 (minimum). Inter instead of the platform's own typeface. |
| Icons on a 24 dp grid; filled/strong shapes read better in a 3D scene. | Lucide icons on a 24 grid with a heavier 2 px stroke, always with a label. |
| Buttons should react to hover and press with movement (press travel ~7 mm) and every selection should have both a visual and an audio cue. | Hover lifts 4 mm and scales 1.06; press pushes 3 mm and dims; click sound + 12 ms vibration. |
| Head-locked UI is uncomfortable; prefer world-locked UI, and lazy-follow when something must follow. | Only toasts and the HUD follow the head, with a 10° dead zone and slow catch-up. Everything else is world-locked. |
| Contrast should meet WCAG levels; provide accessibility options. | 4.5:1 for all text over the worst-case backdrop, a high-contrast mode, reduce motion, UI size, sound and vibration settings. |

Sources (accessed 2026-12-05):
- [Hit targets](https://developers.meta.com/horizon/design/styles_inputs_hit_targets/)
- [Layouts](https://developers.meta.com/horizon/design/styles_layouts/)
- [Fonts and icons](https://developers.meta.com/horizon/design/fonts-icons/)
- [Icons and images](https://developers.meta.com/horizon/design/styles_icons_images/)
- [Buttons](https://developers.meta.com/vr/design/buttons_implementation/)
- [Hands UI best practices](https://developers.meta.com/horizon/design/hands-ui-best-practices/)
- [Accessibility](https://developers.meta.com/horizon/design/accessibility/)
- [Android apps design requirements](https://developers.meta.com/horizon/documentation/android-apps/design-requirements)

## Key decisions

1. **One batched renderer instead of Canvas textures.** Every glass panel, control, glyph, icon,
   shadow and the pointer go into one vertex stream with a single shader and one atlas texture: two
   draw calls per eye for all UI. Shapes are signed-distance fields, so corners stay crisp at any
   size and there are no per-panel textures to repaint.
2. **Blur is cheap and optional.** The passthrough frame is blurred at 320 px wide with three
   Kawase passes, only when a new camera frame arrives. Glass samples it by projecting each pixel's
   view direction onto the passthrough quad. Blur turns off in low-power mode, by setting, or after
   about half a second of slow frames, and comes back when frames are fast again.
3. **Accent never sits under text at its plain value.** `#2D7BFF` with white text is only 3.9:1, so
   primary buttons use `#2368E8` (4.98:1); the bright accent is kept for rings and fills.
4. **Selected = white pill with dark content.** Clearer than a blue tint against a busy room.
5. **Destructive actions are quiet until confirmed.** "Exit VR" in quick settings is red text on a
   neutral pill; only the confirm dialog uses a filled red button.
6. **Messages split by need.** Plain notices became toasts; notices with an action (thermal offer)
   became a dialog with two big buttons.
7. **Dock replaces the old toolbar.** "Add screen" became direct app buttons; the sliders panel and
   exit moved into quick settings; dictation moved to a mic key on the keyboard.
8. **Corner handles and the top pill appear only on hover** so screens look clean; the grab bar and
   close button show whenever the screen is focused or hovered.
9. **Fonts and icons are bundled, licences recorded:** Inter (SIL OFL 1.1, `design/fonts/OFL.txt`),
   Lucide (ISC, `design/icons/LUCIDE_LICENSE.txt`).
10. **Sounds are synthesized by a script** from token frequencies, so there are no third-party
    samples and they are easy to change.
