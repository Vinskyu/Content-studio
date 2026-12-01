"""Alur penuh tingkat bridge dengan provider palsu (M4).

Bridge sungguhan + engine sungguhan, tetapi endpoint Kilo diarahkan ke gateway
palsu lokal lewat CONTENTSTUDIO_BASE_URL_KILO. Yang dibuktikan:

- ide -> Brief -> proyek -> pesan chat -> balasan nyata dari provider;
- model yang menjawab dan penyedia pelayannya dilaporkan ke UI;
- peringatan data Kilo muncul SEKALI, bukan setiap jawaban.
"""

import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import unittest
import urllib.error
import urllib.request

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from tests.fake_gateway import REPLY_TEXT, FakeGateway  # noqa: E402

BRIDGE = os.path.join(ROOT_DIR, "android", "app", "src", "main", "assets", "studio-bridge.js")


def node_bin():
    found = shutil.which("node")
    if found:
        return found
    local = os.path.expanduser("~/.local/node/bin/node")
    return local if os.path.exists(local) else None


def free_port():
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
    sock.close()
    return port


class ProviderFlowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.node = node_bin()
        if not cls.node:
            raise unittest.SkipTest("node tidak tersedia; tidak bisa menjalankan bridge")
        cls.gateway = FakeGateway().start()
        cls.tmp = tempfile.TemporaryDirectory()
        cls.home = os.path.join(cls.tmp.name, "home")
        cls.studio = os.path.join(cls.home, "ContentStudio")
        os.makedirs(cls.studio, exist_ok=True)
        shutil.copytree(os.path.join(ROOT_DIR, "engine"), os.path.join(cls.studio, "engine"),
                        ignore=shutil.ignore_patterns("__pycache__"))
        os.makedirs(os.path.join(cls.studio, "config"), exist_ok=True)
        # Model gratis Kilo sudah "terverifikasi" lewat gateway palsu.
        with open(os.path.join(cls.studio, "config", "providers.json"), "w",
                  encoding="utf-8") as handle:
            json.dump({
                "keys": {"kilo": ""},
                "verified_models": {
                    "kilo": [
                        {"id": "fake/fast-mini:free", "label": "Fake Fast Mini", "tier": "fast",
                         "pricing": {"prompt": "0", "completion": "0"}},
                        {"id": "fake/strong-pro:free", "label": "Fake Strong Pro", "tier": "strong",
                         "pricing": {"prompt": "0", "completion": "0"}},
                    ]
                },
            }, handle)

        cls.port = free_port()
        env = {k: v for k, v in os.environ.items()
               if k not in ("GEMINI_API_KEY", "OPENAI_API_KEY", "NVIDIA_API_KEY")}
        env.update({
            "HOME": cls.home,
            "PORT": str(cls.port),
            "PREFIX": "/usr",
            "NO_COLOR": "1",
            "CONTENTSTUDIO_IMAGE_OFFLINE": "1",
            "CONTENTSTUDIO_DISABLE_PROBE": "1",
            "CONTENTSTUDIO_BOOT_REFRESH": "0",
            "CONTENTSTUDIO_DEBUG": "1",
            "CONTENTSTUDIO_BASE_URL_KILO": cls.gateway.base_url,
        })
        cls.proc = subprocess.Popen([cls.node, BRIDGE], env=env,
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        deadline = time.time() + 25
        while time.time() < deadline:
            if cls.proc.poll() is not None:
                output = cls.proc.stdout.read() if cls.proc.stdout else ""
                raise RuntimeError(f"bridge berhenti saat start: {output[-800:]}")
            try:
                status, _ = cls.request("GET", "/health")
                if status == 200:
                    return
            except Exception:
                time.sleep(0.2)
        raise RuntimeError("bridge tidak siap dalam 25 detik")

    @classmethod
    def tearDownClass(cls):
        proc = getattr(cls, "proc", None)
        if proc and proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                proc.kill()
        gateway = getattr(cls, "gateway", None)
        if gateway:
            gateway.stop()
        tmp = getattr(cls, "tmp", None)
        if tmp:
            tmp.cleanup()

    @classmethod
    def request(cls, method, path, body=None):
        url = f"http://127.0.0.1:{cls.port}{path}"
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(url, data=data, method=method)
        if data is not None:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                return resp.status, json.loads(resp.read().decode() or "{}")
        except urllib.error.HTTPError as err:
            return err.code, json.loads(err.read().decode() or "{}")

    @classmethod
    def stream_chat(cls, message, workspace, timeout=60):
        url = f"http://127.0.0.1:{cls.port}/chat"
        data = json.dumps({"message": message, "workspace": workspace}).encode()
        req = urllib.request.Request(url, data=data, method="POST")
        req.add_header("Content-Type", "application/json")
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode()
        events = []
        for line in raw.splitlines():
            if line.startswith("data: "):
                try:
                    events.append(json.loads(line[6:]))
                except ValueError:
                    continue
        return events

    def test_idea_brief_project_chat_and_reply(self):
        status, payload = self.request("POST", "/api/ideas/brief", {
            "idea": "Tips memilih kopi untuk pemula", "niche": "kopi",
        })
        self.assertEqual(status, 200, payload)
        brief = payload["brief"]
        status, accepted = self.request("POST", "/api/ideas/accept", {
            "idea": brief["idea"], "brief": brief, "project_name": "Kopi Kilo",
        })
        self.assertEqual(status, 200, accepted)
        workspace = accepted["workspace"]

        events = self.stream_chat("Tes", workspace)
        kinds = [e.get("type") for e in events]
        self.assertIn("done", kinds, events)
        done = [e for e in events if e.get("type") == "done"][-1]
        self.assertIn(REPLY_TEXT, str(done.get("text") or ""))

        meta = done.get("meta") or next((e for e in events if e.get("type") == "meta"), {})
        self.assertEqual(meta.get("provider"), "kilo", meta)
        self.assertEqual(meta.get("model"), "fake/fast-mini:free", meta)
        self.assertEqual(meta.get("reportedModel"), "fake/fast-mini:free", meta)
        self.assertEqual(meta.get("servingProvider"), "fake-hulu", meta)

        chats = self.gateway.calls_of("chat")
        self.assertTrue(chats, "provider palsu tidak pernah dipanggil")
        self.assertEqual(chats[-1][2].get("model"), "fake/fast-mini:free")

    def test_data_warning_is_shown_once(self):
        status, payload = self.request("POST", "/api/projects", {
            "name": "Peringatan Kilo", "niche": "kopi", "branch_name": "Peringatan Kilo utama",
        })
        self.assertEqual(status, 200, payload)
        workspace = payload["workspace"]

        first = [e for e in self.stream_chat("Tes", workspace) if e.get("type") == "data_warning"]
        self.assertEqual(len(first), 1, first)
        self.assertIn("Jangan kirim data pribadi", first[0].get("text") or "")

        second = [e for e in self.stream_chat("Tes lagi", workspace) if e.get("type") == "data_warning"]
        self.assertEqual(second, [], "peringatan data tidak boleh muncul dua kali")


if __name__ == "__main__":
    unittest.main()
