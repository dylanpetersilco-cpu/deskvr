"""A DXGI capture that dies mid-stream (driver reset on Dylan's laptop) must fall back to GDI, not end the stream."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import deskvr_capture as capture  # noqa: E402


class Broken:
    name = "dxgi"
    closed = False

    def grab(self):
        raise OSError("DXGI_ERROR_DEVICE_REMOVED")

    def close(self):
        Broken.closed = True


class Gdi:
    name = "gdi"

    def grab(self):
        return "frame"

    def close(self):
        pass


def test_switches_to_gdi_when_dxgi_fails():
    logs = []
    cap = capture.FallbackCapture(Broken(), Gdi, log=logs.append)
    assert cap.grab() == "frame"
    assert cap.name == "gdi" and Broken.closed and logs
    assert cap.grab() == "frame"
