#!/usr/bin/env python3
"""Tes HTTP hierarki Workspace -> banyak Project, isolasi chat, dan kartu usulan.

Menjalankan studio-bridge.js nyata di port acak dengan HOME sementara.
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


def node_bin():
    return shutil.which("node") or os.path.expanduser("~/.local/node/bin/node")


def free_port():
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
    sock.close()
    return port


class WorkspaceHierarchyHttpTest(unittest.TestCase):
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
        cls.port = free_port()
        env = {k: v for k, v in os.environ.items() if not k.endswith("_API_KEY")}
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

    def ws_json(self, ws):
        with open(os.path.join(self.studio, "workspaces", ws, "workspace.json"),
                  encoding="utf-8") as handle:
            return json.load(handle)

    def test_1_workspace_baru_lalu_banyak_project_dengan_raw_final(self):
        status, payload = self.request("POST", "/api/workspaces", {
            "name": "Dapur Nusantara", "niche": "kuliner rumahan",
            "style": "hangat dan santai", "aspect_ratio": "9:16",
        })
        self.assertEqual(status, 200, payload)
        ws = payload["workspace"]["id"]
        self.assertTrue(os.path.isfile(os.path.join(
            self.studio, "workspaces", ws, "workspace.json")))

        titles = ["Resep mie instan level pedas", "Cara memilih kopi untuk pemula"]
        for title in titles:
            status, created = self.request("POST", f"/api/workspaces/{ws}/projects", {
                "title": title, "aspect_ratio": "9:16",
            })
            self.assertEqual(status, 200, created)
            pid = created["project"]["id"]
            project_dir = os.path.join(self.studio, "workspaces", ws, "projects", pid)
            self.assertTrue(os.path.isfile(os.path.join(project_dir, "project.json")))
            self.assertTrue(os.path.isfile(os.path.join(project_dir, "chat.json")))
            self.assertTrue(os.path.isdir(os.path.join(project_dir, "raw")))
            self.assertTrue(os.path.isdir(os.path.join(project_dir, "final")))

        status, listing = self.request("GET", "/api/workspaces")
        self.assertEqual(status, 200, listing)
        row = next(w for w in listing["workspaces"] if w["id"] == ws)
        self.assertEqual(row["project_count"], 2)
        self.assertEqual(len(row["projects"]), 2)

    def test_2_riwayat_chat_terisolasi_per_project(self):
        _, payload = self.request("POST", "/api/workspaces", {"name": "Ruang Isolasi"})
        ws = payload["workspace"]["id"]
        ids = []
        for title in ("Project Alpha", "Project Beta"):
            _, created = self.request("POST", f"/api/workspaces/{ws}/projects", {"title": title})
            ids.append(created["project"]["id"])

        alpha_chat = os.path.join(self.studio, "workspaces", ws, "projects", ids[0], "chat.json")
        beta_chat = os.path.join(self.studio, "workspaces", ws, "projects", ids[1], "chat.json")
        with open(alpha_chat, "w", encoding="utf-8") as handle:
            json.dump({"version": 1, "messages": [
                {"role": "user", "content": "pesan khusus alpha", "at": "2026-01-01T00:00:00Z"},
            ]}, handle)
        with open(beta_chat, "w", encoding="utf-8") as handle:
            json.dump({"version": 1, "messages": [
                {"role": "user", "content": "pesan khusus beta", "at": "2026-01-02T00:00:00Z"},
            ]}, handle)

        status, alpha = self.request("GET", f"/api/workspaces/{ws}/projects/{ids[0]}/chat")
        self.assertEqual(status, 200, alpha)
        self.assertEqual([m["content"] for m in alpha["messages"]], ["pesan khusus alpha"])
        status, beta = self.request("GET", f"/api/workspaces/{ws}/projects/{ids[1]}/chat")
        self.assertEqual([m["content"] for m in beta["messages"]], ["pesan khusus beta"])

    def test_3_usulan_tidak_menulis_workspace_json_sebelum_konfirmasi(self):
        _, payload = self.request("POST", "/api/workspaces", {
            "name": "Workspace Lama", "niche": "lama", "style": "kaku",
        })
        ws = payload["workspace"]["id"]
        before = self.ws_json(ws)

        status, saved = self.request("POST", f"/api/workspaces/{ws}/proposal", {
            "fields": {
                "name": "Workspace Baru", "niche": "kuliner pedas",
                "target_audience": "mahasiswa", "style": "santai",
                "aspect_ratio": "16:9", "forbidden_styles": ["Eps", "Part"],
            },
        })
        self.assertEqual(status, 200, saved)
        # Belum berubah sebelum konfirmasi.
        self.assertEqual(self.ws_json(ws), before)

        status, pending = self.request("GET", f"/api/workspaces/{ws}/proposal")
        self.assertEqual(status, 200, pending)
        self.assertEqual(pending["proposal"]["fields"]["niche"], "kuliner pedas")

        status, applied = self.request("POST", f"/api/workspaces/{ws}/proposal/apply", {
            "fields": {"aspect_ratio": "16:9"},
        })
        self.assertEqual(status, 200, applied)
        meta = self.ws_json(ws)
        self.assertEqual(meta["name"], "Workspace Baru")
        self.assertEqual(meta["niche"], "kuliner pedas")
        self.assertEqual(meta["aspect_ratio"], "16:9")
        self.assertIn("Eps", meta["forbidden_styles"])
        status, pending = self.request("GET", f"/api/workspaces/{ws}/proposal")
        self.assertIsNone(pending["proposal"])

    def test_4_usulan_untuk_workspace_baru_belum_ada_file(self):
        status, saved = self.request("POST", "/api/workspaces/kuliner-malam/proposal", {
            "fields": {"name": "Kuliner Malam", "niche": "street food"},
        })
        self.assertEqual(status, 200, saved)
        self.assertTrue(saved["proposal"]["is_new"])
        self.assertFalse(os.path.exists(os.path.join(
            self.studio, "workspaces", "kuliner-malam", "workspace.json")))

        status, applied = self.request(
            "POST", "/api/workspaces/kuliner-malam/proposal/apply", {"fields": {}})
        self.assertEqual(status, 200, applied)
        meta = self.ws_json("kuliner-malam")
        self.assertEqual(meta["name"], "Kuliner Malam")
        self.assertEqual(meta["niche"], "street food")

    def test_5_konfirmasi_tanpa_nama_ditolak(self):
        status, payload = self.request("POST", "/api/workspaces/tanpa-nama/proposal/apply", {
            "fields": {"niche": "tanpa nama"},
        })
        self.assertEqual(status, 400, payload)
        self.assertFalse(os.path.exists(os.path.join(
            self.studio, "workspaces", "tanpa-nama", "workspace.json")))

    def test_7_chat_menampilkan_kartu_usulan_tanpa_menulis_workspace_json(self):
        # Operator palsu: meniru agen yang mengusulkan workspace lewat chat.
        op = os.path.join(self.studio, "engine", "operator.py")
        # Tanpa import apa pun: file bernama operator.py akan membayangi modul
        # stdlib `operator`, jadi JSON ditulis literal.
        payload = (
            '{"workspace": "dapur-malam", "name": "Dapur Malam", '
            '"niche": "street food", "target_audience": "pekerja malam", '
            '"style": "santai", "aspect_ratio": "9:16", '
            '"forbidden_styles": ["Eps", "Part"], '
            '"naming_rule": "judul topik nyata", "rules": ["tanpa label Eps"]}'
        )
        with open(op, "w", encoding="utf-8") as handle:
            handle.write(
                "print('Berikut usulan identitas workspace-nya.')\n"
                f"print('[WORKSPACE_PROPOSAL] {payload}')\n"
            )

        url = f"http://127.0.0.1:{self.port}/chat"
        body = json.dumps({
            "message": "Rancang workspace street food malam",
            "workspace": "dapur-malam",
            "project": "",
            "provider": "auto",
        }).encode()
        req = urllib.request.Request(url, data=body, method="POST")
        req.add_header("Content-Type", "application/json")
        events = []
        with urllib.request.urlopen(req, timeout=60) as resp:
            for raw in resp:
                line = raw.decode("utf-8", errors="replace").strip()
                if line.startswith("data: "):
                    try:
                        events.append(json.loads(line[6:]))
                    except Exception:
                        pass

        kinds = [e.get("type") for e in events]
        self.assertIn("workspace_proposal", kinds, events)
        proposal = next(e for e in events if e.get("type") == "workspace_proposal")
        self.assertEqual(proposal["proposal"]["niche"], "street food")
        self.assertEqual(proposal["workspace"], "dapur-malam")

        # Draf usulan tersimpan, tetapi workspace.json BELUM dibuat.
        self.assertTrue(os.path.isfile(os.path.join(
            self.studio, "workspaces", "dapur-malam", "proposal.json")))
        self.assertFalse(os.path.exists(os.path.join(
            self.studio, "workspaces", "dapur-malam", "workspace.json")))

        done = next(e for e in events if e.get("type") == "done")
        self.assertNotIn("[WORKSPACE_PROPOSAL]", done.get("text") or "")

        status, applied = self.request(
            "POST", "/api/workspaces/dapur-malam/proposal/apply", {"fields": {}})
        self.assertEqual(status, 200, applied)
        meta = self.ws_json("dapur-malam")
        self.assertEqual(meta["name"], "Dapur Malam")
        self.assertEqual(meta["target_audience"], "pekerja malam")

    def test_6_nama_workspace_kosong_ditolak(self):
        status, payload = self.request("POST", "/api/workspaces", {"name": "   "})
        self.assertEqual(status, 400, payload)


if __name__ == "__main__":
    unittest.main()
