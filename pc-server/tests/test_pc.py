import hashlib
import json
import os
import sys

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_common as c
import vdd


def test_parse_source():
    assert c.parse_source(None) == ("monitor", 1)
    assert c.parse_source("3") == ("monitor", 3)
    assert c.parse_source("monitor:2") == ("monitor", 2)
    assert c.parse_source("window:123456") == ("window", 123456)
    assert c.parse_source("monitor:0") == ("monitor", 1)
    with pytest.raises(ValueError):
        c.parse_source("disk:1")
    with pytest.raises(ValueError):
        c.parse_source("window:abc")


def test_sources_json_hides_disabled_and_windows_when_off():
    mons = [{"left": 0, "top": 0, "width": 1920, "height": 1080},
            {"left": 1920, "top": 0, "width": 1920, "height": 1080, "virtual": True}]
    wins = [{"hwnd": 42, "title": "Notes", "width": 800, "height": 600}]
    cfg = c.Config(disabled_monitors=[1])
    data = json.loads(c.sources_json(mons, wins, cfg, ["h264", "mjpeg"], True))
    assert [m["id"] for m in data["monitors"]] == ["monitor:2"]
    assert data["monitors"][0]["virtual"] is True
    assert data["windows"][0]["id"] == "window:42"
    assert data["codecs"] == ["h264", "mjpeg"]
    cfg.share_windows = False
    data = json.loads(c.sources_json(mons, wins, cfg, ["mjpeg"], True))
    assert data["windows"] == [] and data["windows_supported"] is False


def test_codec_negotiation_falls_back_to_mjpeg():
    cfg = c.Config()
    assert c.offered_codecs(cfg, True) == ["h264", "mjpeg"]
    assert c.offered_codecs(cfg, False) == ["mjpeg"]
    cfg.codec = "mjpeg"
    assert c.offered_codecs(cfg, True) == ["mjpeg"]
    assert c.negotiate_codec(["h264", "mjpeg"], "auto") == "h264"
    assert c.negotiate_codec(["mjpeg"], "h264") == "mjpeg"
    assert c.negotiate_codec(["h264", "mjpeg"], "mjpeg") == "mjpeg"


def test_h264_record_framing():
    rec = c.h264_record(b"\x00\x00\x00\x01\x65abc", 123456)
    assert rec[:4] == c.H264_MAGIC
    assert int.from_bytes(rec[4:8], "big") == 8
    assert int.from_bytes(rec[8:16], "big", signed=True) == 123456
    assert rec[16:] == b"\x00\x00\x00\x01\x65abc"
    assert c.even(1281) == 1280 and c.even(720) == 720


def test_pairing_uri_round_trip():
    uri = c.pairing_uri("192.168.1.20", 8765, "a+b/c", "My PC")
    assert uri.startswith("deskvr://pair?")
    assert c.parse_pairing_uri(uri) == {"host": "192.168.1.20", "port": 8765, "token": "a+b/c", "name": "My PC"}
    with pytest.raises(ValueError):
        c.parse_pairing_uri("https://example.com")


def test_config_defaults_are_safe(tmp_path):
    cfg = c.load_config(str(tmp_path / "config.json"))
    assert cfg.allow_control is False
    assert cfg.start_with_windows is False
    assert cfg.virtual_monitors == 4
    raw = json.loads((tmp_path / "config.json").read_text())
    raw.update({"virtual_monitors": 99, "codec": "weird", "unknown_key": 1})
    (tmp_path / "config.json").write_text(json.dumps(raw))
    cfg = c.load_config(str(tmp_path / "config.json"))
    assert cfg.virtual_monitors == c.MAX_VIRTUAL_MONITORS and cfg.codec == "auto"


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


def test_h264_encoder_when_available():
    av = pytest.importorskip("av")
    assert av is not None
    import h264
    from PIL import Image
    name = h264.probe()
    if name is None:
        pytest.skip("no H.264 encoder on this machine")
    enc = h264.H264Encoder(name, 320, 180, 30, 800)
    out = []
    for _ in range(5):
        out += enc.encode(Image.new("RGB", (320, 180), (200, 10, 10)))
    enc.close()
    assert out and out[0].startswith(b"\x00\x00\x00\x01")
