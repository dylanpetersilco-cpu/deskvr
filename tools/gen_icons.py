#!/usr/bin/env python3
"""
Generates DeskVR Glass icon data from the open-source Lucide icon set (ISC licence).

Outputs:
  design/icons/lucide-subset.json   the source shapes we use (committed, so the build needs no network)
  design/icons/icons.svg            an SVG sprite for the HTML mockups
  core/src/main/kotlin/com/deskvr/core/ui/GlassIconData.kt
                                     SVG path strings (24x24 grid, 2 px round strokes) per semantic name

Usage:
  python3 tools/gen_icons.py --lucide <path to lucide-static package dir>   (refresh subset from npm package)
  python3 tools/gen_icons.py                                                 (regenerate outputs from committed subset)

To swap an icon: change the Lucide name in ICONS below (or edit the subset JSON by hand) and re-run.
"""
import json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SUBSET = os.path.join(ROOT, "design", "icons", "lucide-subset.json")

# semantic name used in the app -> Lucide icon name
ICONS = {
    "home": "house", "browser": "globe", "assistant": "sparkles", "video": "circle-play", "pc": "monitor",
    "layouts": "layout-grid", "keyboard": "keyboard", "passthrough": "eye", "passthroughOff": "eye-off",
    "recenter": "locate-fixed", "close": "x", "mic": "mic", "settings": "settings",
    "batteryFull": "battery-full", "batteryMedium": "battery-medium", "batteryLow": "battery-low",
    "batteryCharging": "battery-charging", "wifi": "wifi", "wifiOff": "wifi-off",
    "back": "arrow-left", "reload": "rotate-cw", "rotate": "rotate-ccw-square", "size": "maximize-2",
    "curve": "spline", "lowPower": "leaf", "bluetooth": "bluetooth", "pcLink": "cast",
    "thermometer": "thermometer", "volume": "volume-2", "ipd": "glasses", "lens": "aperture",
    "renderScale": "gauge", "refresh": "activity", "exit": "power", "check": "check", "alert": "triangle-exclamation-point",
    "rowOf3": "columns-3", "grid2x2": "grid-2x2", "centerSides": "layout-dashboard", "gather": "shrink",
    "testPattern": "grid-3x3", "shift": "arrow-big-up", "caps": "arrow-big-up-dash", "backspace": "delete",
    "enter": "corner-down-left", "space": "space", "search": "search", "link": "link-horizontal", "hand": "hand",
    "brightness": "sun", "contrast": "contrast", "motion": "wind", "haptics": "vibrate", "textSize": "a-large-small",
    "blur": "droplets", "plus": "plus", "minus": "minus", "chevronRight": "chevron-right", "more": "ellipsis",
    "webPose": "hand-metal", "window": "app-window", "unplug": "unplug",
    "lock": "lock", "unlock": "lock-open", "orient": "rotate-3d", "minimize": "minimize-2", "maximize": "maximize",
    "save": "save", "open": "folder-open",
    "tv": "tv-minimal-play", "camera": "camera", "record": "circle-dot", "stop": "square",
    "environment": "mountain-snow", "mountain": "mountain-snow", "earth": "earth", "cinema": "clapperboard", "room": "sofa",
    "pin": "pin", "pinOff": "pin-off", "phone": "smartphone",
    "film": "film", "tabletop": "hand-platter", "camera3p": "video",
    "aurora": "sparkles", "ocean": "fish", "neon": "sunset", "blackHole": "aperture", "alien": "orbit",
    "volcano": "flame", "storm": "cloud-lightning", "warp": "rocket", "crystal": "gem", "blossom": "flower-2",
    "favorite": "star", "folder": "folder", "photo": "image", "file": "file", "pdf": "file-text", "music": "eighth-notes",
    "play": "play", "pause": "pause", "next": "skip-forward", "previous": "skip-back", "chevronLeft": "chevron-left",
}

def fmt(v):
    s = ("%.3f" % float(v)).rstrip("0").rstrip(".")
    return s if s not in ("-0", "") else "0"

def node_to_path(tag, a):
    f = lambda k, d=0: float(a.get(k, d))
    if tag == "path":
        return a["d"]
    if tag == "line":
        return f"M{fmt(f('x1'))} {fmt(f('y1'))}L{fmt(f('x2'))} {fmt(f('y2'))}"
    if tag in ("polyline", "polygon"):
        pts = a["points"].replace(",", " ").split()
        xy = [(pts[i], pts[i + 1]) for i in range(0, len(pts), 2)]
        d = "M" + " L".join(f"{x} {y}" for x, y in xy)
        return d + ("Z" if tag == "polygon" else "")
    if tag == "circle":
        cx, cy, r = f("cx"), f("cy"), f("r")
        return (f"M{fmt(cx - r)} {fmt(cy)}a{fmt(r)} {fmt(r)} 0 1 0 {fmt(2 * r)} 0"
                f"a{fmt(r)} {fmt(r)} 0 1 0 {fmt(-2 * r)} 0Z")
    if tag == "ellipse":
        cx, cy, rx, ry = f("cx"), f("cy"), f("rx"), f("ry")
        return (f"M{fmt(cx - rx)} {fmt(cy)}a{fmt(rx)} {fmt(ry)} 0 1 0 {fmt(2 * rx)} 0"
                f"a{fmt(rx)} {fmt(ry)} 0 1 0 {fmt(-2 * rx)} 0Z")
    if tag == "rect":
        x, y, w, h = f("x"), f("y"), f("width"), f("height")
        rx = float(a.get("rx", a.get("ry", 0))); ry = float(a.get("ry", rx))
        rx = min(rx, w / 2); ry = min(ry, h / 2)
        if rx <= 0:
            return f"M{fmt(x)} {fmt(y)}h{fmt(w)}v{fmt(h)}h{fmt(-w)}Z"
        return (f"M{fmt(x + rx)} {fmt(y)}h{fmt(w - 2 * rx)}a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(rx)} {fmt(ry)}"
                f"v{fmt(h - 2 * ry)}a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(-rx)} {fmt(ry)}h{fmt(-(w - 2 * rx))}"
                f"a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(-rx)} {fmt(-ry)}v{fmt(-(h - 2 * ry))}"
                f"a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(rx)} {fmt(-ry)}Z")
    raise ValueError("unsupported svg element " + tag)

def main():
    if "--lucide" in sys.argv:
        pkg = sys.argv[sys.argv.index("--lucide") + 1]
        nodes = json.load(open(os.path.join(pkg, "icon-nodes.json")))
        version = json.load(open(os.path.join(pkg, "package.json")))["version"]
        subset = {"source": "lucide-static " + version, "license": "ISC (see design/icons/LUCIDE_LICENSE.txt)",
                  "icons": {name: nodes[luc] for name, luc in ICONS.items()}}
        os.makedirs(os.path.dirname(SUBSET), exist_ok=True)
        json.dump(subset, open(SUBSET, "w"), indent=1, sort_keys=True)
        lic = open(os.path.join(pkg, "LICENSE")).read()
        open(os.path.join(ROOT, "design", "icons", "LUCIDE_LICENSE.txt"), "w").write(lic)
    subset = json.load(open(SUBSET))
    icons = subset["icons"]
    missing = [n for n in ICONS if n not in icons]
    if missing:
        sys.exit("missing icons in subset (re-run with --lucide): " + ", ".join(missing))

    # SVG sprite for the mockups
    sprite = ['<svg xmlns="http://www.w3.org/2000/svg" style="display:none">']
    for name in sorted(icons):
        paths = "".join(f'<path d="{node_to_path(t, a)}"/>' for t, a in icons[name])
        sprite.append(f'<symbol id="i-{name}" viewBox="0 0 24 24" fill="none" stroke="currentColor" '
                      f'stroke-width="2" stroke-linecap="round" stroke-linejoin="round">{paths}</symbol>')
    sprite.append("</svg>")
    open(os.path.join(ROOT, "design", "icons", "icons.svg"), "w").write("\n".join(sprite) + "\n")

    # Kotlin
    out = os.path.join(ROOT, "core", "src", "main", "kotlin", "com", "deskvr", "core", "ui", "GlassIconData.kt")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    lines = [
        "// GENERATED by tools/gen_icons.py from " + subset["source"] + ". Do not edit by hand.",
        "// Icons: Lucide (https://lucide.dev), ISC licence, see design/icons/LUCIDE_LICENSE.txt.",
        "package com.deskvr.core.ui", "",
        "/** SVG path data on a 24x24 grid, drawn as 2-unit round strokes. Keys are semantic names used by the UI. */",
        "object GlassIconData {",
        "    const val GRID = 24f",
        "    const val STROKE = 2f",
        "    val paths: Map<String, List<String>> = mapOf(",
    ]
    for name in sorted(icons):
        ps = ", ".join(json.dumps(node_to_path(t, a)) for t, a in icons[name])
        lines.append(f"        {json.dumps(name)} to listOf({ps}),")
    lines += ["    )", "", "    val names: Set<String> get() = paths.keys", "}", ""]
    open(out, "w").write("\n".join(lines))
    print(f"{len(icons)} icons -> {out}")

if __name__ == "__main__":
    main()
