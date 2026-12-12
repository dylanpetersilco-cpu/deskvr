"""A control link that drops while a pinch holds the mouse button must let the button go."""
import asyncio
import sys
import types

import server
from deskvr_common import Config


class _DroppingSocket:
    """Delivers the given messages, then fails like a pulled cable."""

    def __init__(self, messages):
        self.messages = list(messages)

    def __aiter__(self):
        return self

    async def __anext__(self):
        if self.messages:
            return self.messages.pop(0)
        raise type("ConnectionClosedError", (Exception,), {})()


def _fake_pynput(monkeypatch, got):
    mouse = types.SimpleNamespace(position=(0, 0), press=lambda b: got.append(("press", b)),
                                  release=lambda b: got.append(("release", b)), scroll=lambda *a: None)
    kb = types.ModuleType("pynput.keyboard")
    kb.Controller = lambda: types.SimpleNamespace(press=None, release=None, tap=None, type=None)
    kb.Key = types.SimpleNamespace(ctrl="ctrl", alt="alt", shift="shift", cmd="cmd")
    ms = types.ModuleType("pynput.mouse")
    ms.Controller = lambda: mouse
    ms.Button = types.SimpleNamespace(left="L", right="R", middle="M")
    monkeypatch.setitem(sys.modules, "pynput", types.ModuleType("pynput"))
    monkeypatch.setitem(sys.modules, "pynput.keyboard", kb)
    monkeypatch.setitem(sys.modules, "pynput.mouse", ms)
    monkeypatch.setattr(server, "list_monitors", lambda: [{"left": 0, "top": 0, "width": 100, "height": 100}])


def test_held_button_released_when_link_drops(monkeypatch):
    got = []
    _fake_pynput(monkeypatch, got)
    handler = server.make_control_handler(Config())
    ws = _DroppingSocket(['{"type": "down", "monitor": 1, "x": 0.5, "y": 0.5}'])
    asyncio.run(handler(ws, "127.0.0.1"))
    assert got == [("press", "L"), ("release", "L")]


def test_released_button_not_released_twice(monkeypatch):
    got = []
    _fake_pynput(monkeypatch, got)
    handler = server.make_control_handler(Config())
    ws = _DroppingSocket(['{"type": "down", "monitor": 1, "x": 0.5, "y": 0.5}',
                          '{"type": "up", "monitor": 1, "x": 0.5, "y": 0.5}'])
    asyncio.run(handler(ws, "127.0.0.1"))
    assert got == [("press", "L"), ("release", "L")]
