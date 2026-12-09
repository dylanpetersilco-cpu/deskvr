import hashlib
import os
import sys

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_common as c
import vdd


def test_pairing_uri_round_trip():
    uri = c.pairing_uri("192.168.1.20", 8765, "123456", "My PC")
    assert uri.startswith("deskvr://pair?")
    assert c.parse_pairing_uri(uri) == {"host": "192.168.1.20", "port": 8765, "code": "123456", "name": "My PC",
                                      "fp": ""}
    with pytest.raises(ValueError):
        c.parse_pairing_uri("https://example.com")


def test_window_source_parsing():
    assert c.parse_window_source("window:4242") == 4242
    assert c.parse_window_source("monitor:2") is None
    assert c.parse_window_source(None) is None
    assert c.parse_window_source("window:abc") is None


def test_config_defaults_are_safe(tmp_path):
    cfg = c.load_config(str(tmp_path / "config.json"))
    assert cfg.allow_control is False
    assert cfg.start_with_windows is False
    assert cfg.share_windows is True


def test_app_page_has_qr_and_samsung_fixes():
    import deskvr_apppage as page
    html = page.PAGE.format(link="http://x/DeskVR.apk", qr=page.qr_svg("http://x/DeskVR.apk"), missing="")
    for needle in ("Auto Blocker", "Play Protect", "App not installed", "Install unknown apps", "http://x/DeskVR.apk"):
        assert needle in html


def test_vdd_plan_shows_source_license_and_hash():
    text = vdd.plan(4)
    for needle in (vdd.VDD["url"], vdd.VDD["sha256"], "MIT", "UAC", "uninstall_vdd.bat", "4 virtual monitor"):
        assert needle in text


def test_vdd_never_installs_without_confirmation():
    with pytest.raises(PermissionError):
        vdd.install(4, confirmed=False)


def test_vdd_verify_rejects_wrong_file(tmp_path):
    p = tmp_path / "x.zip"
    p.write_bytes(b"not the driver")
    assert not vdd.verify(str(p))
    assert vdd.sha256_of(str(p)) == hashlib.sha256(b"not the driver").hexdigest()


def test_vdd_scripts_exist_and_check_hash():
    d = os.path.join(os.path.dirname(__file__), "..", "vdd")
    install = open(os.path.join(d, "install_vdd.ps1"), encoding="utf-8").read()
    assert "Get-FileHash" in install and "SHA-256 mismatch" in install
    assert os.path.exists(os.path.join(d, "uninstall_vdd.ps1"))
    assert os.path.exists(os.path.join(d, "uninstall_vdd.bat"))


def test_vdd_bundled_zip_must_match_pinned_hash(tmp_path, monkeypatch):
    import vdd
    monkeypatch.setattr(vdd, "script_dir", lambda: str(tmp_path))
    assert vdd.bundled_zip() is None  # nothing bundled
    (tmp_path / vdd.BUNDLED_NAME).write_bytes(b"not the driver")
    assert vdd.bundled_zip() is None  # wrong hash is never used


def test_window_focus_is_safe_off_windows():
    import deskvr_windows
    if not deskvr_windows.IS_WINDOWS:
        assert deskvr_windows.focus(12345) is False


def test_only_listed_windows_are_shareable(monkeypatch):
    import deskvr_windows
    monkeypatch.setattr(deskvr_windows, "list_windows", lambda: [{"hwnd": 42, "title": "Notes", "width": 800, "height": 600}])
    deskvr_windows._share_cache["at"] = -1e9
    assert deskvr_windows.is_shareable(42)
    assert not deskvr_windows.is_shareable(43)  # a guessed handle is refused
