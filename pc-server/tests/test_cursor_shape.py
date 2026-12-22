import os
import sys

import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_cursor as cur  # noqa: E402


def test_opaque_transparent_and_inverting_pixels():
    black = np.zeros((1, 3, 3), dtype=np.uint8)
    white = np.full((1, 3, 3), 255, dtype=np.uint8)
    # pixel 0: opaque red; pixel 1: transparent; pixel 2: inverting (white on black, black on white)
    black[0, 0] = (0, 0, 200); white[0, 0] = (0, 0, 200)
    black[0, 2] = (255, 255, 255); white[0, 2] = (0, 0, 0)
    s = cur.sprite_from_black_white(black, white)
    assert tuple(s[0, 0]) == (0, 0, 200, 255)
    assert s[0, 1, 3] == 0
    assert s[0, 2, 3] == 255 and s[0, 2, :3].max() < 60  # drawn dark so it shows on light screens


def test_half_transparent_shadow_keeps_its_alpha():
    black = np.zeros((1, 1, 3), dtype=np.uint8)
    white = np.full((1, 1, 3), 128, dtype=np.uint8)  # 50% black shadow
    s = cur.sprite_from_black_white(black, white)
    assert 120 <= s[0, 0, 3] <= 135


def test_blend_places_the_sprite_and_clips_at_edges():
    frame = np.full((10, 10, 4), 100, dtype=np.uint8)
    sprite = np.zeros((4, 4, 4), dtype=np.uint8)
    sprite[..., :3] = 250
    sprite[..., 3] = 255
    assert cur.blend_sprite(frame, sprite, 8, 8)  # partly off the frame
    assert frame[9, 9, 0] == 250 and frame[7, 7, 0] == 100
    assert not cur.blend_sprite(frame, sprite, 20, 20)


def test_overlay_redraws_when_only_the_shape_changes():
    mon = {"left": 0, "top": 0, "width": 100, "height": 100}
    shape = [1]
    ov = cur.PointerOverlay(mon, locate=lambda: (10, 10), shape=lambda: shape[0])
    assert ov.poll()
    assert not ov.poll()
    shape[0] = 2  # e.g. arrow -> text cursor over a text box
    assert ov.poll()


def test_windows_draws_the_real_text_cursor():
    if sys.platform != "win32":
        return
    import ctypes
    ctypes.windll.user32.LoadCursorW.restype = ctypes.c_void_p
    for idc in (32512, 32513):  # IDC_ARROW, IDC_IBEAM
        handle = ctypes.windll.user32.LoadCursorW(None, ctypes.c_void_p(idc))
        shape = cur.cursor_shape(handle)
        assert shape is not None, idc
        sprite, hx, hy = shape
        assert sprite.shape[2] == 4 and sprite[..., 3].max() == 255
        print("cursor", idc, sprite.shape, "hot spot", hx, hy)
