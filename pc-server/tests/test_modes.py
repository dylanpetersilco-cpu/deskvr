"""Display mode choice for 'change resolution from the headset' (pure logic, no Windows needed)."""
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_modes as m  # noqa: E402

MODES = [m.Mode(1280, 720, 60), m.Mode(1920, 1080, 60), m.Mode(1920, 1080, 144), m.Mode(2560, 1440, 30),
         m.Mode(2560, 1440, 60), m.Mode(3840, 2160, 60), m.Mode(7680, 4320, 60), m.Mode(800, 480, 60),
         m.Mode(1920, 1200, 60), m.Mode(3440, 1440, 60)]


def test_resolutions_are_capped_and_sorted():
    res = m.resolutions(MODES)
    assert (7680, 4320) not in res and (800, 480) not in res
    assert res[0] == (1280, 720) and res[-1] == (3840, 2160)


def test_refresh_prefers_60():
    assert m.best_hz(MODES, 1920, 1080) == 60
    assert m.best_hz([m.Mode(1920, 1080, 144), m.Mode(1920, 1080, 120)], 1920, 1080) == 120
    assert m.best_hz([m.Mode(1920, 1080, 30)], 1920, 1080) == 30
    assert m.best_hz(MODES, 1, 1) is None


def test_next_mode_cycles_and_wraps():
    assert m.next_mode(MODES, m.Mode(1920, 1080, 60)) == m.Mode(1920, 1200, 60)
    assert m.next_mode(MODES, m.Mode(3840, 2160, 60)) == m.Mode(1280, 720, 60)
    # A portrait (turned) display cycles through turned sizes.
    assert m.next_mode(MODES, m.Mode(1080, 1920, 60)) == m.Mode(1200, 1920, 60)


def test_mode_for_aspect_matches_a_freeform_screen():
    cur = m.Mode(1920, 1080, 60)
    assert m.mode_for_aspect(MODES, 21 / 9, cur) == m.Mode(3440, 1440, 60)
    assert m.mode_for_aspect(MODES, 16 / 9, cur) == m.Mode(1920, 1080, 60)
    tall = m.mode_for_aspect(MODES, 9 / 16, cur)
    assert tall.height > tall.width and abs(tall.width / tall.height - 9 / 16) < 0.01
    assert m.mode_for_aspect(MODES, 0, cur) is None


def test_policy_protects_real_monitors_by_default():
    assert m.can_change("virtual", True) and not m.can_change("virtual", False)
    assert m.can_change("all", False) and not m.can_change("off", True)
