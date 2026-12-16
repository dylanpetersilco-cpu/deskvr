"""Software H.264 is held to 1440p for displays and shared windows alike (16 Dec sweep)."""
import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def test_software_encoder_is_held_to_1440p_for_windows_and_displays(monkeypatch):
    """No GPU encoder: a 4K display or a maximised window on a 4K monitor streams at 1440p (16 Dec sweep)."""
    server = pytest.importorskip("server")
    made = []

    class Fake:
        def __init__(self, w, h, fps, kbps=None, order=None):
            self.width, self.height = w, h
            self.info = type("I", (), {"hardware": False, "name": "libx264"})()
            made.append((w, h))

        def close(self):
            pass

    monkeypatch.setattr(server.video, "H264Encoder", Fake)
    enc = server._open_encoder(3840, 2160, 30, None)
    assert (enc.width, enc.height) == (2560, 1440)
    enc = server._open_encoder(1920, 1080, 30, None)
    assert (enc.width, enc.height) == (1920, 1080)
