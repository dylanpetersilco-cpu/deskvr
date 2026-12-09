"""
Real smoke test of the PC companion: starts the server on 127.0.0.1 with a temporary config,
calls every HTTP endpoint (health, monitors/info, one MJPEG frame), checks the token is enforced,
then stops it. Run on Windows (CI uses windows-latest):  python pc-server/tests/smoke_test.py
"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
SERVER_DIR = os.path.dirname(HERE)
TOKEN = "smoketoken123"
PORT = 18765


def get(path: str, timeout: float = 5.0) -> tuple[int, bytes]:
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{PORT}{path}", timeout=timeout) as r:
            return r.status, r.read(200_000) if "stream" not in path else r.read(300_000)
    except urllib.error.HTTPError as e:
        return e.code, e.read()


def main() -> int:
    work = tempfile.mkdtemp(prefix="deskvr-smoke-")
    for name in os.listdir(SERVER_DIR):
        src = os.path.join(SERVER_DIR, name)
        if name.endswith(".py") or name == "deskvr_pc":
            (shutil.copytree if os.path.isdir(src) else shutil.copy)(src, os.path.join(work, name))
    with open(os.path.join(work, "config.json"), "w", encoding="utf-8") as f:
        json.dump({"port": PORT, "control_port": PORT + 1, "bind": "127.0.0.1", "token": TOKEN,
                   "mdns": False, "gui": False}, f)
    env = dict(os.environ, DESKVR_HEADLESS="1", PYTHONUNBUFFERED="1")
    proc = subprocess.Popen([sys.executable, "server.py", "--headless"], cwd=work, env=env,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    failures: list[str] = []
    try:
        for _ in range(60):
            try:
                if get(f"/health?token={TOKEN}", 1.0)[0] == 200:
                    break
            except Exception:
                pass
            if proc.poll() is not None:
                break
            time.sleep(0.5)
        else:
            failures.append("server never answered /health")

        code, _ = get("/health?token=wrong")
        if code != 401:
            failures.append(f"bad token should be 401, got {code}")
        code, body = get(f"/monitors?token={TOKEN}")
        if code != 200:
            failures.append(f"/monitors -> {code}")
        else:
            info = json.loads(body)
            print("monitors:", info.get("monitors"))
            if not info.get("monitors"):
                failures.append("no monitors reported")
        code, body = get(f"/stream?token={TOKEN}&monitor=1&w=640&h=360&fps=5", timeout=15)
        if code != 200 or b"\xff\xd8" not in body:
            failures.append(f"/stream gave no JPEG (code {code}, {len(body)} bytes)")
        else:
            print(f"stream ok: {len(body)} bytes read, JPEG found")
    finally:
        proc.terminate()
        try:
            out, _ = proc.communicate(timeout=10)
        except subprocess.TimeoutExpired:
            proc.kill()
            out, _ = proc.communicate()
        print("---- server output ----")
        print(out[-4000:] if out else "(none)")
        shutil.rmtree(work, ignore_errors=True)
    if failures:
        print("SMOKE TEST FAILED:", *failures, sep="\n  ")
        return 1
    print("SMOKE TEST PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
