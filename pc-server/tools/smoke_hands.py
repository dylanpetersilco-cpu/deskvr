"""CI check of the built DeskVR-PC.exe: hand tracking really runs inside it.

Reads the token from the exe's config.json, sends a hand photo to wss://127.0.0.1:<control_port>/hands
(as the phone does) and expects at least one hand of 21 points back.
Usage: python smoke_hands.py path\\to\\config.json path\\to\\hand.jpg
"""
import asyncio
import io
import json
import ssl
import struct
import sys
import time

import websockets
from PIL import Image


async def main(cfg_path: str, photo: str) -> int:
    with open(cfg_path, encoding="utf-8") as f:  # noqa: ASYNC230  (nothing else runs yet)
        cfg = json.load(f)
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE  # CI only: the exe's own self-made certificate
    buf = io.BytesIO()
    Image.open(photo).convert("RGB").resize((320, 240)).save(buf, "JPEG", quality=75)
    url = f"wss://127.0.0.1:{cfg['control_port']}/hands?token={cfg['token']}"
    deadline = time.monotonic() + 60
    while True:
        try:
            ws = await websockets.connect(url, ssl=ctx)
            break
        except OSError:
            if time.monotonic() > deadline:
                raise
            await asyncio.sleep(1)
    async with ws:
        hello = json.loads(await asyncio.wait_for(ws.recv(), 60))
        print("exe says:", hello)
        if hello.get("type") != "ready":
            return 1
        for i in range(3):
            await ws.send(struct.pack(">q", i) + buf.getvalue())
            msg = json.loads(await asyncio.wait_for(ws.recv(), 30))
            print(f"frame {i}: {len(msg['hands'])} hand(s) in {msg['ms']} ms")
        return 0 if msg["hands"] and len(msg["hands"][0]["lm"]) == 63 else 1


if __name__ == "__main__":
    sys.exit(asyncio.run(main(sys.argv[1], sys.argv[2])))
