"""The encrypted link: HTTPS on the same port as plain HTTP, certificate pinning, WSS control."""
import json
import os
import socket
import ssl
import sys
import threading
import types
import urllib.error
import urllib.request

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

pytest.importorskip("cryptography")

import deskvr_common as c  # noqa: E402
import deskvr_pairing as p  # noqa: E402
import deskvr_tls as tls  # noqa: E402
import server  # noqa: E402
from test_server_http import FakeMss  # noqa: E402


@pytest.fixture()
def secure(monkeypatch, tmp_path):
    fake = types.ModuleType("mss")
    fake.mss = FakeMss
    monkeypatch.setitem(sys.modules, "mss", fake)
    monkeypatch.setattr(server.displays, "windows_displays", lambda: [])
    ident = tls.Identity(str(tmp_path), "DeskVR test")
    server.Handler.cfg = c.Config(token="tok123")
    server.Handler.pair = p.Pairing()
    server.Handler.identity = ident
    srv = server.DeskVrHTTPServer(("127.0.0.1", 0), server.Handler)
    srv.ssl_context = ident.server_context()
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    yield srv.server_address[1], ident
    srv.shutdown()
    server.Handler.identity = None


def pinned_context():
    # The headset does not use certificate authorities; it compares the fingerprint itself.
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    return ctx


def test_identity_is_made_once_and_reused(tmp_path):
    a = tls.Identity(str(tmp_path))
    b = tls.Identity(str(tmp_path))
    assert a.fingerprint == b.fingerprint and len(a.fingerprint) == 64
    assert len(a.check_code) == 14 and a.check_code.count("-") == 2
    assert tls.check_code("ab" * 32) == "ABAB-ABAB-ABAB"


def test_https_serves_and_certificate_matches_pin(secure):
    port, ident = secure
    with socket.create_connection(("127.0.0.1", port)) as raw:
        with pinned_context().wrap_socket(raw) as s:
            assert tls.fingerprint_der(s.getpeercert(binary_form=True)) == ident.fingerprint
    data = json.load(urllib.request.urlopen(f"https://127.0.0.1:{port}/monitors?token=tok123", context=pinned_context()))
    assert [m["index"] for m in data["monitors"]] == [1, 2, 3]
    req = urllib.request.Request(f"https://127.0.0.1:{port}/time", headers={"X-DeskVR-Token": "tok123"})
    t = json.load(urllib.request.urlopen(req, context=pinned_context()))
    assert t["now_us"] > 1_600_000_000_000_000


def test_plain_http_refuses_secrets_but_serves_app_page(secure):
    port, _ = secure
    for path in ("/monitors?token=tok123", "/pair?code=000000", "/video?token=tok123", "/time?token=tok123"):
        with pytest.raises(urllib.error.HTTPError) as e:
            urllib.request.urlopen(f"http://127.0.0.1:{port}{path}")
        assert e.value.code == 426, path
    assert urllib.request.urlopen(f"http://127.0.0.1:{port}/health").read() == b"ok"
    assert urllib.request.urlopen(f"http://127.0.0.1:{port}/").status == 200


def test_pairing_over_tls(secure):
    port, _ = secure
    code = server.Handler.pair.code
    data = json.load(urllib.request.urlopen(f"https://127.0.0.1:{port}/pair?code={code}&device=S23",
                                            context=pinned_context()))
    assert data["token"] == "tok123"


def test_pairing_qr_carries_fingerprint():
    uri = c.pairing_uri("192.168.1.5", 8765, "123456", "PC", "AB" * 32)
    assert c.parse_pairing_uri(uri)["fp"] == "ab" * 32
    assert "fp=" not in c.pairing_uri("192.168.1.5", 8765, "123456", "PC")


def test_control_socket_is_wss(monkeypatch, tmp_path):
    pytest.importorskip("websockets")
    import asyncio

    import websockets
    ident = tls.Identity(str(tmp_path))
    cfg = c.Config(token="tok123", allow_control=True)
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        cfg.control_port = s.getsockname()[1]
    got = []
    # No real mouse/keyboard in CI: replace pynput with recorders.
    fake_mouse = types.SimpleNamespace(position=(0, 0), press=got.append, release=got.append, scroll=lambda *a: None)
    kb = types.ModuleType("pynput.keyboard")
    kb.Controller = lambda: types.SimpleNamespace(press=got.append, release=got.append, tap=got.append,
                                                  type=got.append)
    kb.Key = types.SimpleNamespace(ctrl="ctrl", alt="alt", shift="shift", cmd="cmd", enter="enter")
    ms = types.ModuleType("pynput.mouse")
    ms.Controller = lambda: fake_mouse
    ms.Button = types.SimpleNamespace(left="L", right="R", middle="M")
    pkg = types.ModuleType("pynput")
    monkeypatch.setitem(sys.modules, "pynput", pkg)
    monkeypatch.setitem(sys.modules, "pynput.keyboard", kb)
    monkeypatch.setitem(sys.modules, "pynput.mouse", ms)
    monkeypatch.setattr(server, "list_monitors", lambda: [{"left": 0, "top": 0, "width": 100, "height": 100}])
    threading.Thread(target=server.run_control_server, args=(cfg, "127.0.0.1", ident.server_context()),
                     daemon=True).start()

    async def send():
        url = f"wss://127.0.0.1:{cfg.control_port}/control?token=tok123"
        for _ in range(50):
            try:
                async with websockets.connect(url, ssl=pinned_context()) as ws:
                    await ws.send(json.dumps({"type": "text", "text": "hi"}))
                    await asyncio.sleep(0.3)
                    return
            except OSError:
                await asyncio.sleep(0.1)
        raise AssertionError("control server did not start")

    asyncio.run(send())
    assert "hi" in got
