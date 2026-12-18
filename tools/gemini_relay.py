#!/usr/bin/env python3
"""Relay for testing Gemini Live on a phone without putting the key on it (voicebar-495c.15).

The phone (debug build, GeminiLiveOnDeviceTest with -e relay ws://127.0.0.1:8799) connects here over
`adb reverse tcp:8799 tcp:8799`; the relay swaps the placeholder key for the real one, read from --key-file,
and forwards every frame both ways to Google unchanged (text stays text, binary stays binary). It logs each
step and the type and size of each frame, never the key.

    python3 tools/gemini_relay.py --key-file PATH [--port 8799]
"""
import argparse, asyncio, re, time, urllib.parse

import websockets

UPSTREAM = "wss://generativelanguage.googleapis.com"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--key-file", required=True)
    ap.add_argument("--port", type=int, default=8799)
    a = ap.parse_args()
    key = open(a.key_file).read().strip()

    def log(t0, s):
        print(f"[{(time.monotonic() - t0) * 1000:7.0f} ms] {s}", flush=True)

    def show(m):
        if isinstance(m, bytes):
            return f"binary {len(m)} B: {m[:60]!r}"
        return f"text {len(m)} B: {m[:60]!r}"

    async def handle(phone):
        t0 = time.monotonic()
        path = phone.request.path
        parts = urllib.parse.urlsplit(path)
        q = [(k, v) for k, v in urllib.parse.parse_qsl(parts.query) if k != "key"] + [("key", key)]
        url = UPSTREAM + parts.path + "?" + urllib.parse.urlencode(q)
        log(t0, f"phone connected: {parts.path}")
        try:
            async with websockets.connect(url, max_size=None, open_timeout=15) as google:
                log(t0, "Google connected")
                n = {"up": 0, "down": 0}

                async def pump(src, dst, name):
                    async for m in src:
                        n[name] += 1
                        if n[name] <= 3 or n[name] % 50 == 0:
                            log(t0, f"{name} #{n[name]} {show(m)}")
                        await dst.send(m)

                up = asyncio.create_task(pump(phone, google, "up"))
                down = asyncio.create_task(pump(google, phone, "down"))
                done, pending = await asyncio.wait({up, down}, return_when=asyncio.FIRST_COMPLETED)
                for t in pending:
                    t.cancel()
                for t in done:
                    if t.exception():
                        log(t0, f"stream ended: {type(t.exception()).__name__} {str(t.exception())[:120]}")
                log(t0, f"closing: phone close {phone.close_code}, Google close {google.close_code} {(google.close_reason or '')[:120]}; frames up {n['up']}, down {n['down']}")
                if google.close_code is not None:
                    await phone.close(google.close_code, (google.close_reason or "")[:120])
        except Exception as e:
            msg = re.sub(r"key=[^&\s]+", "key=REDACTED", str(e))[:200]
            log(t0, f"Google connection failed: {type(e).__name__} {msg}")
            await phone.close(1011, "relay: upstream failed")

    async def serve():
        async with websockets.serve(handle, "127.0.0.1", a.port, max_size=None):
            print(f"relay listening on 127.0.0.1:{a.port}", flush=True)
            await asyncio.Future()

    asyncio.run(serve())


if __name__ == "__main__":
    main()
