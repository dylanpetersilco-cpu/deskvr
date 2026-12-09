"""The "Get the phone app" page the PC serves at http://<pc>:<port>/ (LAN only), with a QR code."""
from __future__ import annotations


def qr_svg(text: str, scale: int = 6) -> str:
    """QR code as inline SVG (qrcode package), or nothing if it is missing."""
    try:
        import qrcode
        q = qrcode.QRCode(border=2, error_correction=qrcode.constants.ERROR_CORRECT_M)
        q.add_data(text)
        q.make(fit=True)
        m = q.get_matrix()
    except ImportError:
        return ""
    n = len(m)
    rects = "".join(f'<rect x="{x}" y="{y}" width="1" height="1"/>'
                    for y, row in enumerate(m) for x, v in enumerate(row) if v)
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {n} {n}" width="{n * scale}" '
            f'height="{n * scale}" shape-rendering="crispEdges"><rect width="{n}" height="{n}" fill="#fff"/>'
            f'<g fill="#000">{rects}</g></svg>')


MISSING = "<p class=warn>DeskVR.apk is not next to DeskVR-PC.exe yet. Put it in the same folder.</p>"

PAGE = """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width">
<title>Get the DeskVR phone app</title><style>
body{{font-family:system-ui,sans-serif;background:#0d0f14;color:#e9edf5;max-width:640px;margin:auto;padding:24px}}
a.btn{{display:inline-block;background:#4f8cff;color:#fff;padding:14px 22px;border-radius:14px;text-decoration:none;
font-size:18px}} .qr{{background:#fff;display:inline-block;padding:10px;border-radius:12px}}
.warn{{color:#ffb454}} li{{margin:6px 0}} small{{color:#9aa3b2}}</style></head><body>
<h1>Get the DeskVR phone app</h1>
<p>On your Galaxy phone, open the Camera and point it at this code, or open this page on the phone and tap the button.</p>
<div class=qr>{qr}</div>
<p><a class=btn href="{link}">Download DeskVR.apk</a></p>{missing}
<h2>If Android blocks it</h2><ul>
<li><b>"Install unknown apps"</b>: tap Settings in the message, turn on <i>Allow from this source</i>, go back.</li>
<li><b>Auto Blocker</b> (Samsung): Settings &gt; Security and privacy &gt; Auto Blocker &gt; turn it off while
you install, then turn it back on.</li>
<li><b>Play Protect</b> says "unsafe app" or "app scanning": tap <i>More details</i> &gt; <i>Install anyway</i>.
DeskVR is not from the Play Store, so Google has not scanned it.</li>
<li><b>"App not installed"</b> or "conflicts with an existing package": uninstall the old DeskVR first
(only needed once, if the old copy was signed with a different key), then install again.</li>
</ul><small>This page is only reachable on your home network, from this PC.</small></body></html>"""
