import json
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_common as c  # noqa: E402


def test_token_check():
    assert c.token_ok("abc", "abc")
    assert not c.token_ok("abc", "abd")
    assert not c.token_ok("abc", None)
    assert not c.token_ok("abc", "")


def test_private_clients_only():
    assert c.is_private_client("192.168.1.10")
    assert c.is_private_client("10.1.2.3")
    assert c.is_private_client("127.0.0.1")
    assert c.is_private_client("::ffff:192.168.0.5")
    assert not c.is_private_client("8.8.8.8")
    assert not c.is_private_client("not-an-ip")


def test_fit_size_keeps_aspect_and_never_upscales():
    assert c.fit_size(3840, 2160, 1280, 720) == (1280, 720)
    assert c.fit_size(2560, 1440, 1920, 1920) == (1920, 1080)
    assert c.fit_size(800, 600, 1920, 1080) == (800, 600)
    w, h = c.fit_size(1080, 1920, 1280, 720)
    assert h == 720 and w == 405


def test_clamp_request():
    cfg = c.Config()
    assert c.clamp_request(cfg, None, None, None) == (1280, 720, 30)
    assert c.clamp_request(cfg, 99999, 99999, 500) == (3840, 2160, 60)


def test_old_config_cap_is_lifted_to_4k(tmp_path):
    import json
    p = tmp_path / "config.json"
    p.write_text(json.dumps({"token": "abc", "max_width": 2560, "max_height": 1440}))
    cfg = c.load_config(str(p))
    assert (cfg.max_width, cfg.max_height) == (3840, 2160)
    assert json.loads(p.read_text())["max_width"] == 3840
    # A cap the user chose themselves is kept.
    p.write_text(json.dumps({"token": "abc", "max_width": 1920, "max_height": 1080}))
    assert (c.load_config(str(p)).max_width, c.load_config(str(p)).max_height) == (1920, 1080)


def test_normalized_to_absolute_multi_monitor():
    m = {"left": -1920, "top": 0, "width": 1920, "height": 1080}
    assert c.normalized_to_absolute(m, 0, 0) == (-1920, 0)
    assert c.normalized_to_absolute(m, 1, 1) == (-1, 1079)
    assert c.normalized_to_absolute(m, 2, -1) == (-1, 0)


def test_multipart_part_has_length():
    part = c.multipart_part(b"\xff\xd8abc\xff\xd9")
    assert part.startswith(b"--deskvrframe\r\n")
    assert b"Content-Length: 7\r\n\r\n" in part


def test_monitors_json():
    mons = [{"left": 0, "top": 0, "width": 2560, "height": 1440}]
    data = json.loads(c.monitors_json(mons, c.Config(allow_control=True)))
    assert data["monitors"][0]["index"] == 1
    assert data["monitors"][0]["primary"] is True
    assert data["control_enabled"] is True


def test_config_created_with_token(tmp_path):
    p = tmp_path / "config.json"
    cfg = c.load_config(str(p))
    assert p.exists() and len(cfg.token) >= 8
    assert cfg.allow_control is False
    again = c.load_config(str(p))
    assert again.token == cfg.token


def test_every_common_name_used_by_the_pc_app_exists():
    """DeskVR-PC.exe crashed at start-up on main ('deskvr_common' has no attribute
    'MAX_VIRTUAL_MONITORS'): the window code used a name that a merge had dropped. CI never opens
    the window, so check every `common.NAME` the PC app's modules use is really defined."""
    import ast

    here = os.path.join(os.path.dirname(__file__), "..")
    missing = []
    for name in sorted(os.listdir(here)):
        if not name.endswith(".py"):
            continue
        with open(os.path.join(here, name), encoding="utf-8") as f:
            tree = ast.parse(f.read())
        for node in ast.walk(tree):
            if (isinstance(node, ast.Attribute) and isinstance(node.value, ast.Name)
                    and node.value.id == "common" and not hasattr(c, node.attr)):
                missing.append(f"{name}:{node.lineno} common.{node.attr}")
    assert not missing, missing


def test_broken_config_starts_fresh_and_is_kept(tmp_path):
    for i, text in enumerate(('{"port": 87', "[]", "")):
        p = tmp_path / f"c{i}.json"
        p.write_text(text)
        cfg = c.load_config(str(p))
        assert cfg.port == 8765 and cfg.token
        assert c.load_config(str(p)).token == cfg.token
        assert (tmp_path / f"c{i}.json.bad").read_text() == text


def test_config_saved_by_notepad_loads(tmp_path):
    p = tmp_path / "config.json"
    p.write_text('{"token": "abc", "allow_control": true}', encoding="utf-8-sig")
    cfg = c.load_config(str(p))
    assert cfg.token == "abc" and cfg.allow_control
