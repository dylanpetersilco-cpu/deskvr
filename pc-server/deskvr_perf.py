"""PC load numbers for the headset's session performance report (brief stage 6: CPU, GPU, memory).

CPU and memory come from psutil (BSD-3-Clause). GPU use on Windows comes from Windows' own
"GPU Engine" performance counters, read with the built-in typeperf tool, because no free Python
library reads GPU load across NVIDIA, AMD and Intel. Every number is measured; a number that
can't be read is left out rather than guessed.
"""
from __future__ import annotations

import csv
import io
import subprocess
import sys
import threading
import time

try:
    import psutil
except ImportError:  # the companion still runs; the report just lacks these numbers
    psutil = None

GPU_COUNTER = r"\GPU Engine(*engtype_3D)\Utilization Percentage"
GPU_EVERY_S = 5.0


def parse_typeperf_gpu(text: str) -> float | None:
    """Sum of the 3D engine utilisation of every process in typeperf CSV output, capped at 100."""
    rows = [r for r in csv.reader(io.StringIO(text)) if r]
    if len(rows) < 2:
        return None
    for row in reversed(rows[1:]):
        vals = []
        for cell in row[1:]:
            try:
                vals.append(float(cell))
            except ValueError:
                continue
        if vals:
            return round(min(100.0, sum(vals)), 1)
    return None


class PcLoad:
    """Samples CPU, memory and (on Windows) GPU in the background; snapshot() never blocks."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._gpu: float | None = None
        self._gpu_at = 0.0
        self._gpu_running = False
        self._proc = psutil.Process() if psutil else None
        if psutil:
            psutil.cpu_percent(None)  # primes the counters; the first real reading is the next call
            self._proc.cpu_percent(None)

    def _read_gpu(self) -> None:
        try:
            out = subprocess.run(["typeperf", GPU_COUNTER, "-sc", "1"], capture_output=True, text=True,
                                 timeout=10, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0)).stdout
            value = parse_typeperf_gpu(out)
        except (OSError, subprocess.SubprocessError):
            value = None
        with self._lock:
            self._gpu, self._gpu_at, self._gpu_running = value, time.monotonic(), False

    def snapshot(self) -> dict:
        data: dict = {}
        if psutil:
            data["cpu_pct"] = psutil.cpu_percent(None)
            data["companion_cpu_pct"] = round(self._proc.cpu_percent(None) / max(psutil.cpu_count() or 1, 1), 1)
            data["companion_mem_mb"] = round(self._proc.memory_info().rss / 1_048_576, 1)
            data["mem_used_pct"] = psutil.virtual_memory().percent
        if sys.platform == "win32":
            with self._lock:
                stale = time.monotonic() - self._gpu_at > GPU_EVERY_S
                if stale and not self._gpu_running:
                    self._gpu_running = True
                    threading.Thread(target=self._read_gpu, daemon=True).start()
                if self._gpu is not None:
                    data["gpu_3d_pct"] = self._gpu
        return data


LOAD = PcLoad()
