"""Tes HTTP untuk model Proyek/Cabang, ide-brief, Agent Hub, dan referensi.

Menjalankan studio-bridge.js nyata di port acak dengan HOME sementara.
Tidak ada panggilan jaringan: analisis referensi memakai seam offline resmi
(CONTENTSTUDIO_REFERENCE_OFFLINE=1) sehingga kontrak HTTP tetap diuji.
"""

import hashlib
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


def node_bin():
    return shutil.which("node") or os.path.expanduser("~/.local/node/bin/node")


def free_port():
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
    sock.close()
    return port


class ProjectsHttpTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.node = node_bin()
        if not cls.node or not os.path.exists(cls.node):
            raise unittest.SkipTest("node tidak tersedia; tidak bisa menjalankan bridge")
        cls.tmp = tempfile.TemporaryDirectory()
        cls.home = os.path.join(cls.tmp.name, "home")
        cls.studio = os.path.join(cls.home, "ContentStudio")
        os.makedirs(cls.studio, exist_ok=True)
        shutil.copytree(
            os.path.join(ROOT_DIR, "engine"),
            os.path.join(cls.studio, "engine"),
            ignore=shutil.ignore_patterns("__pycache__"),
        )

        # Workspace lama tanpa parent harus tetap terbaca.
        legacy = os.path.join(cls.studio, "workspaces", "lama")
        os.makedirs(os.path.join(legacy, "scripts"), exist_ok=True)
        os.makedirs(os.path.join(legacy, "assets"), exist_ok=True)
        with open(os.path.join(legacy, "project.json"), "w", encoding="utf-8") as handle:
            json.dump({"version": 1, "name": "lama", "aspect_ratio": "16:9",
                       "stage": "script", "scenes": []}, handle)
        with open(os.path.join(legacy, "assets", "warisan.jpg"), "wb") as handle:
            handle.write(b"\xff\xd8\xff\xe0legacy")

        cls.port = free_port()
        env = {
            k: v for k, v in os.environ.items()
            if k not in ("GEMINI_API_KEY", "OPENAI_API_KEY", "PEXELS_API_KEY", "PIXABAY_API_KEY")
        }
        env.update({
            "HOME": cls.home,
            "PORT": str(cls.port),
            "PREFIX": "/usr",
            "NO_COLOR": "1",
            "CONTENTSTUDIO_REFERENCE_OFFLINE": "1",
        })
        cls.proc = subprocess.Popen(
            [cls.node, BRIDGE], env=env,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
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
    def request(cls, method, path, body=None):
        url = f"http://127.0.0.1:{cls.port}{path}"
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(url, data=data, method=method)
        if data is not None:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return resp.status, json.loads(resp.read().decode() or "{}")
        except urllib.error.HTTPError as err:
            return err.code, json.loads(err.read().decode() or "{}")

    def create_project(self, name, niche="kuliner", rules="Selalu pakai hook 3 detik"):
        status, payload = self.request("POST", "/api/projects", {
            "name": name, "niche": niche, "rules": rules, "branch_name": f"{name} utama",
        })
        self.assertEqual(status, 200, payload)
        return payload

    # ── Fase 2 ──────────────────────────────────────────────────────────────

    def test_idea_brief_accept_creates_project_and_branch(self):
        status, payload = self.request("POST", "/api/ideas/brief", {
            "idea": "Tips memilih kopi untuk pemula", "niche": "kopi",
        })
        self.assertEqual(status, 200)
        brief = payload["brief"]
        for key in ("title", "platform", "format", "aspect_ratio", "duration", "style", "points"):
            self.assertIn(key, brief)
        self.assertEqual(len(brief["points"]), 3)

        status, accepted = self.request("POST", "/api/ideas/accept", {
            "idea": brief["idea"], "brief": brief, "project_name": "Kopi Pemula",
        })
        self.assertEqual(status, 200, accepted)
        self.assertEqual(accepted["created"], "project")
        self.assertTrue(os.path.isdir(os.path.join(self.studio, "workspaces", accepted["workspace"])))

    def test_branch_inherits_parent_rules_and_records_ids(self):
        created = self.create_project("Warung Nusantara")
        project_id = created["project_id"]
        status, payload = self.request("POST", f"/workspaces/{project_id}/branches", {
            "name": "Episode dua",
        })
        self.assertEqual(status, 200, payload)
        branch_path = os.path.join(self.studio, "workspaces", payload["workspace"], "project.json")
        with open(branch_path, encoding="utf-8") as handle:
            branch = json.load(handle)
        self.assertEqual(branch["parent"], project_id)
        self.assertEqual(branch["rules"], "Selalu pakai hook 3 detik")
        self.assertEqual(branch["project_id"], project_id)
        self.assertEqual(branch["cabang_id"], payload["workspace"])

    def test_same_niche_projects_do_not_see_each_other_files(self):
        a = self.create_project("Dapur A", niche="resep")
        b = self.create_project("Dapur B", niche="resep")
        for payload, filename in ((a, "milik_a.mp4"), (b, "milik_b.mp4")):
            branch_dir = os.path.join(self.studio, "workspaces", payload["workspace"])
            os.makedirs(os.path.join(branch_dir, "renders"), exist_ok=True)
            with open(os.path.join(branch_dir, "renders", filename), "wb") as handle:
                handle.write(b"video")

        status, tree = self.request("GET", "/api/gallery/tree")
        self.assertEqual(status, 200)
        by_name = {p["projectId"]: p for p in tree["projects"]}
        names_a = [f["name"] for br in by_name[a["project_id"]]["branches"] for f in br["finished"]]
        names_b = [f["name"] for br in by_name[b["project_id"]]["branches"] for f in br["finished"]]
        self.assertIn("milik_a.mp4", names_a)
        self.assertNotIn("milik_b.mp4", names_a)
        self.assertIn("milik_b.mp4", names_b)
        self.assertNotIn("milik_a.mp4", names_b)

    def test_legacy_workspace_is_readable_as_project_with_one_branch(self):
        status, payload = self.request("GET", "/api/projects")
        self.assertEqual(status, 200)
        legacy = next((p for p in payload["projects"] if p["project_id"] == "lama"), None)
        self.assertIsNotNone(legacy)
        self.assertTrue(legacy["legacy"])
        self.assertEqual(legacy["branch_count"], 1)
        self.assertEqual(legacy["branches"][0]["workspace"], "lama")

        status, tree = self.request("GET", "/api/gallery/tree")
        group = next(p for p in tree["projects"] if p["projectId"] == "lama")
        self.assertEqual(group["branches"][0]["branchName"], "lama")
        self.assertEqual(group["branches"][0]["rawCount"], 1)

    def test_delete_branch_does_not_delete_parent(self):
        created = self.create_project("Induk Kuat")
        project_id = created["project_id"]
        status, branch = self.request("POST", f"/workspaces/{project_id}/branches", {"name": "sementara"})
        self.assertEqual(status, 200, branch)
        branch_ws = branch["workspace"]

        status, _ = self.request("DELETE", f"/workspaces/{branch_ws}")
        self.assertEqual(status, 200)
        self.assertTrue(os.path.isdir(os.path.join(self.studio, "workspaces", project_id)))
        self.assertFalse(os.path.isdir(os.path.join(self.studio, "workspaces", branch_ws)))

    def test_project_delete_requires_confirmation_with_branch_count(self):
        created = self.create_project("Hapus Hati-hati")
        status, payload = self.request("DELETE", f"/api/projects/{created['project_id']}")
        self.assertEqual(status, 409)
        self.assertEqual(payload["code"], "confirmation_required")
        self.assertEqual(payload["branch_count"], 1)

        status, payload = self.request("DELETE", f"/api/projects/{created['project_id']}",
                                       {"include_branches": True})
        self.assertEqual(status, 200)
        self.assertFalse(os.path.isdir(os.path.join(self.studio, "workspaces", created["project_id"])))

    # ── Fase 3 ──────────────────────────────────────────────────────────────

    def test_agent_selection_is_saved_per_project(self):
        first = self.create_project("Agen Satu", niche="satu")
        second = self.create_project("Agen Dua", niche="dua")
        status, saved = self.request("POST", f"/api/projects/{first['project_id']}/agent", {
            "agent": "groq", "model": "model-terverifikasi",
        })
        self.assertEqual(status, 200, saved)
        self.assertEqual(saved["selection"]["agent"], "groq")

        status, payload = self.request("GET", f"/api/projects/{first['project_id']}/agent")
        self.assertEqual(payload["selection"]["model"], "model-terverifikasi")
        status, other = self.request("GET", f"/api/projects/{second['project_id']}/agent")
        self.assertEqual(other["selection"]["agent"], "auto")

    def test_agent_selection_written_atomically_without_losing_fields(self):
        created = self.create_project("Agen Atomik", niche="atomik")
        project_id = created["project_id"]
        status, saved = self.request("POST", f"/api/projects/{project_id}/agent", {
            "agent": "gemini", "model": "model-atomik",
        })
        self.assertEqual(status, 200, saved)
        project_dir = os.path.join(self.studio, "workspaces", project_id)
        with open(os.path.join(project_dir, "project.json"), encoding="utf-8") as handle:
            data = json.load(handle)
        self.assertEqual(data["agent_selection"], {
            "agent": "gemini", "model": "model-atomik", "auto_free": True,
            "thinking": "auto", "paid_confirmed": [],
        })
        # Field lain tetap utuh: satu jalur baca-ubah-tulis, bukan timpa total.
        self.assertEqual(data["niche"], "atomik")
        self.assertEqual(data["rules"], "Selalu pakai hook 3 detik")
        leftovers = [n for n in os.listdir(project_dir) if n.endswith(".tmp")]
        self.assertEqual(leftovers, [])

    def test_agents_endpoint_lists_only_official_agents(self):
        status, payload = self.request("GET", "/api/agents")
        self.assertEqual(status, 200)
        self.assertEqual(payload["auto"]["id"], "auto")
        ids = [a["id"] for a in payload["agents"]]
        self.assertEqual(ids, ["antigravity", "kilo", "cloudflare", "cohere",
                               "groq", "gemini", "openrouter", "nvidia"])
        for agent in payload["agents"]:
            self.assertIn("ready", agent)
            self.assertIn("models", agent)

    # ── Fase 4 ──────────────────────────────────────────────────────────────

    def wait_reference_job(self, job_id, timeout=20):
        deadline = time.time() + timeout
        while time.time() < deadline:
            status, payload = self.request("GET", f"/api/references/{job_id}")
            if payload.get("state") in ("done", "error", "cancelled"):
                return payload
            time.sleep(0.2)
        self.fail("pekerjaan referensi tidak selesai")

    def test_valid_reference_yields_dna_and_cache_is_reused(self):
        url = "https://contoh.test/referensi-valid"
        status, started = self.request("POST", "/api/references/resolve", {"urls": [url]})
        self.assertEqual(status, 200, started)
        job = self.wait_reference_job(started["job_id"])
        self.assertEqual(job["state"], "done", job)
        self.assertEqual(len(job["results"]), 1)
        dna = job["results"][0]["dna"]
        for key in ("aspect_ratio", "duration_seconds", "pacing", "audio_style"):
            self.assertIn(key, dna)

        # Panggilan kedua memakai cache: tidak membuat pekerjaan unduh baru.
        status, again = self.request("POST", "/api/references/resolve", {"urls": [url]})
        job2 = self.wait_reference_job(again["job_id"])
        self.assertTrue(job2["results"][0]["cached"])

        cache_file = os.path.join(
            self.studio, ".cache", "references",
            hashlib.md5(url.encode()).hexdigest() + ".json",
        )
        self.assertTrue(os.path.exists(cache_file))

    def test_invalid_reference_is_rejected_cleanly(self):
        status, payload = self.request("POST", "/api/references/resolve", {"urls": ["bukan tautan"]})
        self.assertEqual(status, 400)
        self.assertEqual(payload["status"], "error")
        self.assertIn("tautan", payload["error"].lower())


if __name__ == "__main__":
    unittest.main()
