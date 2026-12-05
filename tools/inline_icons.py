#!/usr/bin/env python3
"""Inlines design/icons/icons.svg into the design HTML pages (between <!--ICONS--> markers) so they work from file://."""
import os, re
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sprite = open(os.path.join(ROOT, "design", "icons", "icons.svg")).read().strip()
for name in ("ui-kit.html", "mockups.html"):
    p = os.path.join(ROOT, "design", name)
    s = open(p).read()
    s = re.sub(r"<!--ICONS-->.*?<!--/ICONS-->", lambda m: "<!--ICONS-->" + sprite + "<!--/ICONS-->", s, flags=re.S)
    open(p, "w").write(s)
print("icons inlined")
