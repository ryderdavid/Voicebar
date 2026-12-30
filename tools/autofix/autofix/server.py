"""The listener behind the Funnel port. It is on the public internet, so it does as little as it can:
a message without a valid, recent signature gets a 404, and a signed one is only stored or wakes the runner.
"""
import hashlib
import hmac
import json
import re
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LIMIT = 64 * 1024
SKEW = 600


def signature(secret, stamp, body):
    return hmac.new(secret.encode(), stamp.encode() + b"\n" + body, hashlib.sha256).hexdigest()


def valid(secret, stamp, given, body, now=None):
    if not re.fullmatch(r"\d{10}", stamp or "") or abs((now or time.time()) - int(stamp)) > SKEW:
        return False
    return hmac.compare_digest(signature(secret, stamp, body), given or "")


def report(body):
    """A report as the phone sends it, or None. The phone takes 4,000 characters, and placeholders can be longer than what they replace."""
    try:
        data = json.loads(body)
        text, facts = data["text"].strip(), data.get("facts") or {}
        if not re.fullmatch(r"[0-9a-f-]{36}", data["id"]) or not 3 <= len(text) <= 12000:
            return None
        return {"id": data["id"], "text": text, "facts": {str(k)[:40]: str(v)[:120] for k, v in list(facts.items())[:12]}}
    except (ValueError, KeyError, TypeError, AttributeError):
        return None


class Server(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, config, on_report, on_wake):
        self.config, self.on_report, self.on_wake = config, on_report, on_wake
        self.room = threading.BoundedSemaphore(16)
        super().__init__(("127.0.0.1", config.port), Handler)

    def process_request(self, request, address):
        if not self.room.acquire(blocking=False):
            return self.shutdown_request(request)
        super().process_request(request, address)

    def process_request_thread(self, request, address):
        try:
            super().process_request_thread(request, address)
        finally:
            self.room.release()

    def handle_error(self, request, address):
        pass


class Handler(BaseHTTPRequestHandler):
    timeout = 10
    server_version, sys_version = "voicebar", ""

    def answer(self, code):
        self.send_response(code)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_GET(self):
        self.answer(204 if self.path == "/health" else 404)

    def do_POST(self):
        config = self.server.config
        secret = {"/report": config.report_secret, "/wake": config.wake_secret}.get(self.path)
        length = self.headers.get("Content-Length", "")
        if not secret or not length.isdigit() or int(length) > LIMIT:
            return self.answer(404)
        body = self.rfile.read(int(length))
        if not valid(secret, self.headers.get("X-Voicebar-Time"), self.headers.get("X-Voicebar-Signature"), body):
            return self.answer(404)
        if self.path == "/wake":
            self.server.on_wake()
            return self.answer(204)
        found = report(body)
        if not found:
            return self.answer(400)
        self.server.on_report(found)
        self.answer(202)

    def log_message(self, *_):
        pass
