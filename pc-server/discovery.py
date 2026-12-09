"""mDNS / DNS-SD advertising (_deskvr._tcp) so the phone finds this PC without typing an address."""
from __future__ import annotations

import socket

import deskvr_common as common


class Advertiser:
    """Announces host:port on the LAN. The token is NOT advertised; pairing still needs it."""

    def __init__(self, host: str, port: int):
        self.host, self.port = host, port
        self._zc = None
        self._info = None

    def start(self) -> None:
        from zeroconf import ServiceInfo, Zeroconf
        name = socket.gethostname()[:40] or "DeskVR PC"
        self._info = ServiceInfo(
            common.MDNS_TYPE,
            f"{name}.{common.MDNS_TYPE}",
            addresses=[socket.inet_aton(self.host)],
            port=self.port,
            properties={"v": common.VERSION, "name": name},
            server=f"{name.replace(' ', '-')}.local.",
        )
        self._zc = Zeroconf(interfaces=[self.host])
        self._zc.register_service(self._info, allow_name_change=True)

    def stop(self) -> None:
        if self._zc is not None:
            try:
                if self._info is not None:
                    self._zc.unregister_service(self._info)
            finally:
                self._zc.close()
                self._zc = None
