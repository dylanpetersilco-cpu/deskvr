"""Pairing: the PC shows a 6-digit code, the headset sends it once and receives the token.

Replaces typing a long token into the phone. The code changes every time the companion starts,
pairing closes after 10 minutes or 5 wrong codes, and every later request still needs the token.
"""
from __future__ import annotations

import hmac
import secrets
import time


class Pairing:
    def __init__(self, window_s: float = 600.0, max_failures: int = 5, clock=time.monotonic):
        self.code = f"{secrets.randbelow(1_000_000):06d}"
        self._clock = clock
        self._deadline = clock() + window_s
        self._failures = 0
        self._max_failures = max_failures
        self.paired: list[str] = []

    @property
    def open(self) -> bool:
        return self._failures < self._max_failures and self._clock() < self._deadline

    def reopen(self, window_s: float = 600.0) -> None:
        self.code = f"{secrets.randbelow(1_000_000):06d}"
        self._deadline = self._clock() + window_s
        self._failures = 0

    def try_pair(self, code: str | None, device: str | None) -> bool:
        if not self.open or not code:
            return False
        if hmac.compare_digest(self.code.encode(), str(code).strip().encode()):
            self.paired.append((device or "headset")[:40])
            return True
        self._failures += 1
        return False
