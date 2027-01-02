"""Home in the headset: the PC's programs, files and media (deskvr_os.py and its server routes)."""
import io
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))

import deskvr_os as o  # noqa: E402
import server  # noqa: E402
from test_server_http import running  # noqa: E402,F401

APPS = [{"Name": "Steam", "AppID": "Valve.Steam"}, {"Name": "Blender", "AppID": "Blender!App"}, {"Name": "Steam", "AppID": "Valve.Steam"},
        {"Name": "Python docs", "AppID": "{x}\\python.chm"}, {"Name": "Website", "AppID": "https://example.com"}, {"Name": "", "AppID": "x"}]


@pytest.fixture()
def folders(tmp_path):
    root = tmp_path / "Pictures"
    (root / "Trip").mkdir(parents=True)
    (root / "Trip" / "a.jpg").write_bytes(b"x")
    for n in ("b.png", "run.exe", "link.lnk", "page.html", ".secret.jpg", "desktop.ini"):
        (root / n).write_bytes(b"x")
    (tmp_path / "private.pdf").write_bytes(b"x")
    return {"Pictures": str(root)}


def test_programs_are_listed_once_and_sorted():
    assert o.app_list(APPS) == [{"id": "Blender!App", "name": "Blender"}, {"id": "Valve.Steam", "name": "Steam"}]
    assert o.app_by_id("Valve.Steam", APPS)["Name"] == "Steam"
    assert o.app_by_id("evil", APPS) is None and o.app_by_id("", APPS) is None


def test_files_show_folders_and_openable_kinds_only(folders):
    assert o.list_files("", folders) == [{"name": "Pictures", "path": "Pictures", "folder": True}]
    names = {f["name"]: f for f in o.list_files("Pictures", folders)}
    assert set(names) == {"Trip", "b.png"} and names["Trip"]["folder"]
    assert o.list_files("Pictures/Trip", folders) == [{"name": "a.jpg", "path": "Pictures/Trip/a.jpg", "folder": False}]
    assert o.list_files("Pictures/none", folders) is None


@pytest.mark.parametrize("bad", ["Pictures/../private.pdf", "../private.pdf", "/etc/passwd", "C:/Windows", "Pictures/C:/x.jpg",
                                 "Pictures/.secret.jpg", "Pictures\\..\\private.pdf", "Music/a.mp3", "Pictures/run.exe", "Pictures/link.lnk",
                                 "Pictures/page.html", "Pictures/a\0.jpg", ""])
def test_nothing_outside_your_folders_or_runnable_opens(folders, bad):
    assert o.openable(bad, folders) is None
    assert o.thumbnail(bad, folders) is None


@pytest.mark.skipif(sys.platform == "win32", reason="making links needs admin rights on Windows")
def test_a_link_out_of_the_folder_is_refused(folders, tmp_path):
    os.symlink(tmp_path / "private.pdf", os.path.join(folders["Pictures"], "in.pdf"))
    os.symlink(tmp_path, os.path.join(folders["Pictures"], "up"))
    assert o.openable("Pictures/in.pdf", folders) is None
    assert o.list_files("Pictures/up", folders) is None


def test_openable(folders):
    assert o.openable("Pictures/Trip/a.jpg", folders).endswith("a.jpg")


def test_icon_pixels_become_a_png():
    from PIL import Image
    half_red = bytes([0, 0, 128, 128])  # blue, green, red (multiplied by alpha), alpha
    img = Image.open(io.BytesIO(o.bgra_png(half_red * 16, 4, 4, 160)))
    assert img.size == (4, 4) and img.getpixel((0, 0)) == (255, 0, 0, 128)
    solid = Image.open(io.BytesIO(o.bgra_png(bytes([10, 20, 30, 0]) * 400, 20, 20, 10)))
    assert solid.size == (10, 10) and solid.getpixel((0, 0)) == (30, 20, 10, 255)


def test_app_labels():
    assert o.app_label("Spotify.exe") == "Spotify"
    assert o.app_label("SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify") == "Spotify"
    assert o.app_label("chrome") == "Chrome" and o.app_label("") == ""


def _get(base, route, **q):
    return urllib.request.urlopen(f"{base}{route}?" + urllib.parse.urlencode({"token": "tok123", **q}))


def _code(base, route, **q):
    with pytest.raises(urllib.error.HTTPError) as e:
        _get(base, route, **q)
    return e.value.code


ROUTES = ["/apps", "/apps/icon", "/files", "/files/thumb", "/files/open", "/media", "/media/do"]


@pytest.mark.parametrize("path", ROUTES)
def test_home_needs_the_token_and_the_control_tick(running, path):  # noqa: F811
    base, _ = running
    assert _code(base, path) == 403  # allow_control is off by default
    server.Handler.cfg.allow_control = True
    assert _code(base, path, token="wrong") == 401


def test_home_over_http(running, monkeypatch, folders):  # noqa: F811
    base, _ = running
    server.Handler.cfg.allow_control = True
    monkeypatch.setattr(server.headset, "start_apps", lambda: APPS)
    monkeypatch.setattr(o, "known_folders", lambda: folders)
    monkeypatch.setattr(o, "app_icon", lambda i: b"PNG" + i.encode())
    monkeypatch.setattr(o, "now_playing", lambda: {"title": "T", "artist": "A", "app": "Spotify", "playing": True})
    acted, started, opened = [], [], []
    monkeypatch.setattr(o, "media_action", lambda a: acted.append(a) or True)
    monkeypatch.setattr(server.headset, "launch_app", lambda app, mon, w: started.append(app["AppID"]) or {"launched": True, "message": "ok"})
    monkeypatch.setattr(server.headset, "start_and_place", lambda start, mon, w: opened.append(mon["left"]) or True)
    assert [a["name"] for a in json.load(_get(base, "/apps"))["apps"]] == ["Blender", "Steam"]
    r = _get(base, "/apps/icon", id="Valve.Steam")
    assert r.headers["Content-Type"] == "image/png" and r.read() == b"PNGValve.Steam"
    assert _code(base, "/apps/icon", id="calc.exe") == 404
    assert json.load(_get(base, "/launch", id="Valve.Steam", monitor=1))["launched"] and started == ["Valve.Steam"]
    assert _code(base, "/launch", id="calc.exe", monitor=1) == 404 and started == ["Valve.Steam"]
    assert json.load(_get(base, "/files", path="Pictures/Trip"))["files"][0]["name"] == "a.jpg"
    assert _code(base, "/files", path="Pictures/../..") == 404
    assert "a.jpg" in json.load(_get(base, "/files/open", path="Pictures/Trip/a.jpg", monitor=2))["message"] and opened == [640]
    assert _code(base, "/files/open", path="Pictures/run.exe", monitor=1) == 404
    assert json.load(_get(base, "/media"))["playing"]["title"] == "T"
    assert json.load(_get(base, "/media/do", action="next"))["done"] and acted == ["next"]
    assert _code(base, "/media/do", action="format") == 400


@pytest.mark.skipif(sys.platform != "win32", reason="needs Windows")
def test_real_windows_icons_folders_and_media():
    import deskvr_headset as hs
    apps = hs.start_apps()
    listed = o.app_list(apps)
    print("Start menu:", len(listed), "programs")
    icons = [o.app_icon(a["id"]) for a in listed[:12]]
    print("Icons:", sum(i is not None for i in icons), "of", len(icons))
    if listed:
        assert any(i and i.startswith(b"\x89PNG") for i in icons)
    folders = o.known_folders()
    print("Folders:", sorted(folders))
    assert "Documents" in folders
    from winrt.windows.media.control import GlobalSystemMediaTransportControlsSessionManager  # noqa: F401
    print("Now playing:", o.now_playing())  # nothing plays on a build machine: None, without an error


def test_an_icon_wall_does_not_start_powershell_for_every_icon(monkeypatch):
    import deskvr_headset as hs
    calls = []
    monkeypatch.setattr(hs, "_start_apps", {"at": -1e9, "apps": list(APPS)})  # listed long ago
    monkeypatch.setattr(hs, "start_apps", lambda: calls.append(1) or APPS)
    assert hs.start_app_by_id("Valve.Steam")["Name"] == "Steam"
    assert not calls
    assert hs.start_app_by_id("gone") is None and len(calls) == 1
    assert hs.start_app_by_id("") is None and len(calls) == 1
