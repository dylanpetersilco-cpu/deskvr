"""Windows CI check: the DeskVR-PC window builds, fills in (QR, monitors, security code) and closes.
CI otherwise only starts the exe headless, which never builds the window. Needs a desktop session.
    python tools\\smoke_app_window.py
"""
import os
import sys
import tempfile

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))

import deskvr_common as common  # noqa: E402
import server  # noqa: E402

server.APP_DIR = tempfile.mkdtemp(prefix="deskvr-app-")
server.CONFIG_PATH = os.path.join(server.APP_DIR, "config.json")
import app  # noqa: E402

svc = server.Services(common.load_config(server.CONFIG_PATH))
ui = app.App(svc)
ui.refresh_static()
ui.root.update()
text = ui.addr.cget("text")
print("Window text:", text)
assert svc.pair.code in text, "pairing code missing from the window"
assert svc.identity is None or svc.identity.check_code in text, "security check code missing"
print("Monitor checkboxes:", len(ui.mon_vars))
ui.root.destroy()
print("DeskVR-PC window OK")
