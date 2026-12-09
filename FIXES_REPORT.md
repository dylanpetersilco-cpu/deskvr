# Fixes report (pass 2)

What was found and fixed while making DeskVR build cleanly and fail safely. "Verified" means a test
or a CI job checks it; nothing here was checked on a phone or on your PC.

## Build and lint

| Problem | Fix | Verified by |
|---|---|---|
| Android lint **GestureBackNavigation** and **RestrictedApi** in `VrActivity.dispatchKeyEvent` | Suppressed with a reason: the headset has no back gesture, and key routing needs the raw event | CI `android` job, `lint` with `abortOnError = true` |
| Lint errors did not fail CI | `abortOnError = true`; CI prints `lint-results*.txt` on failure | CI |
| Release build needed a keystore that must not be in git | Release signing reads `DESKVR_KEYSTORE` / `DESKVR_KEYSTORE_PASSWORD`; without them the build still succeeds and the dist job ships the debug-signed APK (an unsigned APK can't install) | CI `android` and `dist` jobs |
| `ruff` results depended on the user's own config | `pc-server/ruff.toml` | CI `pc-server` job (`ruff check`) |
| Unpinned Python and Android dependencies | Every version pinned (`requirements.txt`, `libs.versions.toml`); Windows wheels checked for each | CI `pc-server-windows` installs them |

## Merging the Windows-first branch (PR 1)

| Problem | Fix |
|---|---|
| Two H.264 paths (pass 2 `/h264` + DVR1 framing, PR 1 `/video` + VideoStream) | Kept PR 1's; removed pass 2's framer, codec chooser and `/h264` |
| Two discovery methods (pass 2 mDNS/NSD, PR 1 UDP Find my PC) | Kept UDP; the QR pairing screen now lists PCs from it |
| Pass 2's QR held the long-lived token | QR now holds the 6-digit one-time code; the phone gets the token from `/pair` |
| Two hand models (pass 2 direct touch, PR 1 pointer ray) | Kept direct touch; PR 1's stray-hand gate wired in; ray-only code removed |
| Smallest screen changed from 10 in to phone size | Grab test updated to the new limits |
| Duplicate codec setting (`streamCodec` vs `pcVideo`) | Only `pcVideo` (Auto / H.264 / MJPEG) |

## Hardening (PC app)

| Risk | Fix | Test |
|---|---|---|
| A client could stream or click a hidden/system window by guessing its handle | Only windows the PC lists are streamable or clickable (`is_shareable`) | `test_only_listed_windows_are_shareable` |
| Input aimed at a closed window would click the same spot on display 1 | Dropped instead; a held button is still released so drags can't stick | code review |
| Driver install without consent | `vdd.install` refuses without the confirmation; the PS1 script re-checks the SHA-256; UAC required | `test_pc.py` VDD tests |
| Tampered driver zip | Bundled copy used only if its SHA-256 matches the pinned one, else downloaded and checked | `test_vdd_bundled_zip_must_match_pinned_hash` |
| Pairing code brute force | Already in PR 1: 5 wrong tries or 10 minutes closes pairing; constant-time token check | PR 1 tests |
| Non-LAN clients | Every HTTP request and the input socket refuse non-private addresses | PR 1 tests |
| Mouse/keyboard control on by accident | Off by default, turning it on asks first, setting stored on the PC | `test_pc.py` safe defaults |

## Diagnostics added

Crash handler (local file, no upload), **Check my setup**, **Copy debug report** (token hidden).
See `PASS2_DECISIONS.md` items 22-23.
