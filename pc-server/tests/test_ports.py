"""choose_ports: another program (Dylan's laptop had one) may already own 8765 on 127.0.0.1."""
import os
import socket
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import deskvr_common as common  # noqa: E402
import server  # noqa: E402


def test_keeps_configured_ports_when_free():
    cfg = common.Config()
    assert server.choose_ports(cfg, ["127.0.0.1"], free=lambda h, p: True) == (8765, 8766)


def test_steps_past_a_busy_loopback_port():
    cfg = common.Config()
    busy = {("127.0.0.1", 8765)}
    got = server.choose_ports(cfg, ["192.168.1.5", "127.0.0.1"], free=lambda h, p: (h, p) not in busy)
    assert got == (8775, 8776)


def test_gives_up_when_everything_is_busy():
    cfg = common.Config()
    assert server.choose_ports(cfg, ["127.0.0.1"], free=lambda h, p: False) is None


def test_port_free_sees_a_real_listener():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    s.listen(1)
    try:
        assert not server.port_free("127.0.0.1", s.getsockname()[1])
    finally:
        s.close()
