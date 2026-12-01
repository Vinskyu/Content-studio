"""Gateway palsu kompatibel OpenAI untuk tes tingkat bridge.

Dipakai tes alur penuh: bridge menjalankan engine sungguhan, tetapi panggilan
HTTP provider diarahkan ke server lokal ini lewat CONTENTSTUDIO_BASE_URL_KILO.
Tidak ada jaringan nyata, tidak ada kunci nyata.
"""

import json
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

FREE_MODELS = [
    {"id": "fake/fast-mini:free", "name": "Fake Fast Mini",
     "pricing": {"prompt": "0", "completion": "0"}, "context_length": 128000},
    {"id": "fake/strong-pro:free", "name": "Fake Strong Pro",
     "pricing": {"prompt": "0", "completion": "0"}, "context_length": 200000},
]

REPLY_TEXT = "Balasan uji dari model palsu."


class _Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):  # senyap di tes
        return

    def _json(self, payload, status=200):
        body = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.rstrip("/").endswith("/models"):
            self.server.calls.append(("models", self.path, dict(self.headers)))
            return self._json({"data": FREE_MODELS})
        return self._json({"error": "not found"}, 404)

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            payload = json.loads(raw.decode("utf-8") or "{}")
        except ValueError:
            payload = {}
        self.server.calls.append(("chat", self.path, payload))
        model = str(payload.get("model") or "")
        return self._json({
            "id": "chatcmpl-fake",
            "model": model,
            "provider": "fake-hulu",
            "choices": [{"index": 0, "finish_reason": "stop",
                         "message": {"role": "assistant", "content": REPLY_TEXT}}],
            "usage": {"total_tokens": 12},
        })


class FakeGateway:
    def __init__(self):
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), _Handler)
        self.server.calls = []
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)

    @property
    def base_url(self):
        return f"http://127.0.0.1:{self.server.server_address[1]}/v1"

    def start(self):
        self.thread.start()
        return self

    def stop(self):
        self.server.shutdown()
        self.server.server_close()

    def calls_of(self, kind):
        return [c for c in self.server.calls if c[0] == kind]

    def reset(self):
        self.server.calls.clear()
