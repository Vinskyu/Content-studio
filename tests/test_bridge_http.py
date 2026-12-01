"""Tes HTTP nyata untuk lima endpoint aksi studio (G1).

Menjalankan studio-bridge.js dengan node di port acak dan HOME sementara,
lalu memanggil endpoint lewat HTTP: status code dan JSON valid diperiksa.
"""

import json
import os
import shutil
import socket
import subprocess
import tempfile
import time
import unittest
import urllib.error
import urllib.request

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BRIDGE = os.path.join(ROOT_DIR, "android", "app", "src", "main", "assets", "studio-bridge.js")
WORKSPACE = "httptest"
SCRIPT_TEXT = (
    "Kalimat pembuka yang singkat.\n\n"
    "Masalah yang sering dialami.\n\n"
    "Solusi yang bisa dicoba hari ini."
)


def node_bin():
    found = shutil.which("node")
    if found:
        return found
    local = os.path.expanduser("~/.local/node/bin/node")
    if os.path.exists(local):
        return local
    return None


def free_port():
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
    sock.close()
    return port


class BridgeHttpTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.node = node_bin()
        if not cls.node:
            raise unittest.SkipTest("node tidak tersedia; tidak bisa menjalankan bridge")
        cls.tmp = tempfile.TemporaryDirectory()
        cls.home = os.path.join(cls.tmp.name, "home")
        cls.studio_dir = os.path.join(cls.home, "ContentStudio")
        os.makedirs(cls.studio_dir, exist_ok=True)
        # Salin, bukan symlink: Python memakai path asli skrip sebagai sys.path[0]
        # sehingga symlink membuat engine/ membayangi modul standar.
        shutil.copytree(
            os.path.join(ROOT_DIR, "engine"),
            os.path.join(cls.studio_dir, "engine"),
            ignore=shutil.ignore_patterns("__pycache__"),
        )

        ws = os.path.join(cls.studio_dir, "workspaces", WORKSPACE)
        os.makedirs(os.path.join(ws, "scripts"), exist_ok=True)
        os.makedirs(os.path.join(ws, "assets"), exist_ok=True)
        with open(os.path.join(ws, "scripts", "main.txt"), "w", encoding="utf-8") as handle:
            handle.write(SCRIPT_TEXT)
        project = {
            "version": 1,
            "name": WORKSPACE,
            "stage": "scenes",
            "aspect_ratio": "9:16",
            "scenes": [
                {
                    "id": "scene_1",
                    "index": 0,
                    "title": "Pembuka",
                    "narration": "Kalimat pembuka yang singkat.",
                    "prompt": "Meja kayu dengan produk",
                    "duration": 4,
                    "visual": "",
                }
            ],
        }
        with open(os.path.join(ws, "project.json"), "w", encoding="utf-8") as handle:
            json.dump(project, handle)

        cls.port = free_port()
        env = {
            k: v
            for k, v in os.environ.items()
            if k not in ("GEMINI_API_KEY", "OPENAI_API_KEY", "PEXELS_API_KEY", "PIXABAY_API_KEY")
        }
        env.update({
            "HOME": cls.home,
            "PORT": str(cls.port),
            "PREFIX": "/usr",
            "NO_COLOR": "1",
            "CONTENTSTUDIO_IMAGE_OFFLINE": "1",
            # Tes ini menguji "belum ada agen siap": jangan biarkan provider
            # tanpa kunci (Kilo) mengambil katalog dari jaringan nyata.
            "CONTENTSTUDIO_BOOT_REFRESH": "0",
            "CONTENTSTUDIO_BASE_URL_KILO": "http://127.0.0.1:9/v1",
        })
        cls.proc = subprocess.Popen(
            [cls.node, BRIDGE],
            env=env,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
        )
        deadline = time.time() + 20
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
        raise RuntimeError("bridge tidak siap dalam 20 detik")

    @classmethod
    def tearDownClass(cls):
        proc = getattr(cls, "proc", None)
        if proc and proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                proc.kill()
        tmp = getattr(cls, "tmp", None)
        if tmp:
            tmp.cleanup()

    @classmethod
    def request(cls, method, path, body=None, raw=None):
        url = f"http://127.0.0.1:{cls.port}{path}"
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        req = urllib.request.Request(url, data=data, method=method)
        if data is not None:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                return resp.status, json.loads(resp.read().decode() or "{}")
        except urllib.error.HTTPError as err:
            payload = err.read().decode() or "{}"
            return err.code, json.loads(payload)

    # ── sukses ────────────────────────────────────────────────────────────

    def test_put_script(self):
        status, payload = self.request("PUT", f"/workspaces/{WORKSPACE}/script", {"text": SCRIPT_TEXT})
        self.assertEqual(status, 200)
        self.assertEqual(payload.get("status"), "ok")
        path = os.path.join(self.studio_dir, "workspaces", WORKSPACE, "scripts", "main.txt")
        with open(path, encoding="utf-8") as handle:
            self.assertIn("pembuka", handle.read())

    def test_split_scenes(self):
        self.request("PUT", f"/workspaces/{WORKSPACE}/script", {"text": SCRIPT_TEXT})
        status, payload = self.request("POST", f"/workspaces/{WORKSPACE}/script/split-scenes", {})
        self.assertEqual(status, 200)
        self.assertEqual(payload.get("status"), "ok")
        self.assertGreaterEqual(payload.get("scenes_count", 0), 1)

    def test_render_accepts_ratio(self):
        status, payload = self.request("POST", f"/workspaces/{WORKSPACE}/render", {"ratio": "16:9"})
        self.assertEqual(status, 200)
        self.assertEqual(payload.get("status"), "ok")
        self.assertIn("job_id", payload)
        with open(os.path.join(self.studio_dir, "workspaces", WORKSPACE, "project.json"), encoding="utf-8") as handle:
            project = json.load(handle)
        self.assertEqual(project.get("aspect_ratio"), "16:9")

    # ── galat body / workspace ────────────────────────────────────────────

    def test_script_empty_body_rejected(self):
        status, payload = self.request("PUT", f"/workspaces/{WORKSPACE}/script", {"text": "   "})
        self.assertEqual(status, 400)
        self.assertEqual(payload.get("status"), "error")

    def test_script_invalid_json_rejected(self):
        status, payload = self.request("PUT", f"/workspaces/{WORKSPACE}/script", raw=b"{bukan json")
        self.assertEqual(status, 400)
        self.assertEqual(payload.get("status"), "error")

    def test_unknown_workspace_returns_404(self):
        for method, path in (
            ("PUT", "/workspaces/tidak_ada/script"),
            ("POST", "/workspaces/tidak_ada/script/split-scenes"),
            ("POST", "/workspaces/tidak_ada/scenes/scene_1/regenerate"),
            ("POST", "/workspaces/tidak_ada/assets/resolve"),
            ("POST", "/workspaces/tidak_ada/render"),
        ):
            with self.subTest(path=path):
                status, payload = self.request(method, path, {"text": "halo"})
                self.assertEqual(status, 404)
                self.assertEqual(payload.get("status"), "error")

    # ── kunci tidak menghalangi jalur tanpa kunci (I3) ────────────────────

    def test_regenerate_without_key_uses_keyless_worker(self):
        status, payload = self.request(
            "POST", f"/workspaces/{WORKSPACE}/scenes/scene_1/regenerate", {"prompt": "coba"}
        )
        self.assertEqual(status, 200, payload)
        self.assertEqual(payload.get("status"), "ok")
        # Worker generate tanpa kunci (Pollinations/offline seam) tetap dipakai.
        self.assertEqual(payload["generate"].get("provider"), "offline")

    def test_resolve_without_key_is_not_blocked_by_precheck(self):
        created = self.request("POST", "/api/projects", {"name": "Tanpa Kunci", "niche": "uji"})
        self.assertEqual(created[0], 200, created[1])
        workspace = created[1]["workspace"]
        status, payload = self.request("POST", f"/workspaces/{workspace}/assets/resolve", {})
        self.assertEqual(status, 400)
        self.assertNotEqual(payload.get("code"), "missing_api_key")
        self.assertIn("scene", payload.get("error", "").lower())

    # ── Brief otomatis saat tidak ada agen siap (I1) ──────────────────────

    # ── K4/K6: chat tidak menunggu tanpa sebab ────────────────────────────

    def stream_chat(self, message, timeout=40):
        url = f"http://127.0.0.1:{self.port}/chat"
        data = json.dumps({"message": message, "workspace": WORKSPACE}).encode()
        req = urllib.request.Request(url, data=data, method="POST")
        req.add_header("Content-Type", "application/json")
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode()
        events = []
        for line in raw.splitlines():
            if not line.startswith("data: "):
                continue
            try:
                events.append(json.loads(line[6:]))
            except ValueError:
                continue
        return events

    def test_chat_without_ready_agent_answers_in_seconds_with_action(self):
        started = time.time()
        events = self.stream_chat("Tes")
        elapsed = time.time() - started
        self.assertLess(elapsed, 20, "penyiapan agen wajib berbatas 20 detik")
        steps = [e.get("step") for e in events if e.get("type") == "status"]
        self.assertIn("Memeriksa login Antigravity", steps)
        self.assertIn("Memeriksa kunci API", steps)
        errors = [e for e in events if e.get("type") == "error"]
        self.assertTrue(errors, events)
        self.assertEqual(errors[-1].get("action"), "open_api_keys")
        self.assertTrue(errors[-1].get("text"))
        # Tidak ada yang masuk antrean menunggu.
        status, queue = self.request("GET", "/api/agent/queue")
        self.assertEqual(status, 200)
        self.assertEqual(queue.get("waiting"), 0)

    def test_agent_diagnostics_lists_every_provider(self):
        status, payload = self.request("GET", "/api/agent/diagnostics")
        self.assertEqual(status, 200, payload)
        ids = {row.get("id") for row in payload.get("providers") or []}
        self.assertEqual(ids, {"antigravity", "gemini", "groq", "openrouter", "nvidia",
                               "kilo", "cloudflare", "cohere"})
        for row in payload.get("providers") or []:
            self.assertTrue(row.get("status"), row)
        self.assertTrue(payload.get("text"))
        self.assertIn("Model terpilih", payload["text"])

    def test_idea_brief_falls_back_to_automatic_draft(self):
        status, payload = self.request(
            "POST", "/api/ideas/brief", {"idea": "Tips memilih kopi untuk pemula", "niche": "kopi"}
        )
        self.assertEqual(status, 200, payload)
        brief = payload["brief"]
        self.assertTrue(payload.get("automatic"), payload)
        self.assertTrue(brief.get("automatic"))
        self.assertEqual(brief.get("note"), "Draf otomatis")
        self.assertEqual(len(brief["points"]), 3)


if __name__ == "__main__":
    unittest.main()
