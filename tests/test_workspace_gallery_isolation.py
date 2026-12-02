#!/usr/bin/env python3
"""Tes galeri per Workspace: satu workspace banyak project, isolasi antar workspace.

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


class WorkspaceGalleryIsolationTest(unittest.TestCase):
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
        time.sleep(0.3)
        tmp = getattr(cls, "tmp", None)
        if tmp:
            # Bridge bisa masih menulis __pycache__ tepat setelah SIGTERM.
            shutil.rmtree(tmp.name, ignore_errors=True)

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

    def make_workspace(self, name):
        status, payload = self.request("POST", "/api/workspaces", {"name": name})
        self.assertEqual(status, 200, payload)
        return payload["workspace"]["id"]

    def make_project(self, ws, title):
        status, payload = self.request("POST", f"/api/workspaces/{ws}/projects", {
            "title": title, "aspect_ratio": "9:16",
        })
        self.assertEqual(status, 200, payload)
        return payload["project"]["id"]

    def write_file(self, ws, project_id, folder, name):
        target = os.path.join(self.studio, "workspaces", ws, "projects", project_id, folder)
        os.makedirs(target, exist_ok=True)
        full = os.path.join(target, name)
        with open(full, "w", encoding="utf-8") as handle:
            handle.write("isi nyata")
        return full

    def test_galeri_workspace_hanya_project_miliknya_sendiri(self):
        ws_a = self.make_workspace("Galeri Alpha")
        ws_b = self.make_workspace("Galeri Beta")
        a1 = self.make_project(ws_a, "Project Alpha Satu")
        a2 = self.make_project(ws_a, "Project Alpha Dua")
        b1 = self.make_project(ws_b, "Project Beta Satu")

        self.write_file(ws_a, a1, "final", "hasil-satu.mp4")
        self.write_file(ws_a, a2, "final", "hasil-dua.mp4")
        self.write_file(ws_a, a1, "raw", "bahan-satu.txt")
        self.write_file(ws_b, b1, "final", "rahasia-beta.mp4")

        status, payload = self.request("GET", f"/api/workspaces/{ws_a}/gallery?kind=final")
        self.assertEqual(status, 200, payload)
        names = sorted(item["name"] for item in payload["items"])
        self.assertEqual(names, ["hasil-dua.mp4", "hasil-satu.mp4"])
        self.assertTrue(all("beta" not in item["name"] for item in payload["items"]))
        self.assertTrue(all(item["workspace"] == ws_a for item in payload["items"]))
        # Dua hasil berasal dari dua project berbeda di workspace yang sama.
        self.assertEqual({item["project"] for item in payload["items"]}, {a1, a2})

        status, raw_payload = self.request("GET", f"/api/workspaces/{ws_a}/gallery?kind=raw")
        self.assertEqual(status, 200, raw_payload)
        self.assertEqual([item["name"] for item in raw_payload["items"]], ["bahan-satu.txt"])
        self.assertEqual(raw_payload["items"][0]["kind"], "raw")

        status, beta_payload = self.request("GET", f"/api/workspaces/{ws_b}/gallery?kind=final")
        self.assertEqual(status, 200, beta_payload)
        self.assertEqual([item["name"] for item in beta_payload["items"]], ["rahasia-beta.mp4"])

    def test_hapus_file_galeri_terkunci_di_dalam_workspace(self):
        ws_a = self.make_workspace("Hapus Alpha")
        ws_b = self.make_workspace("Hapus Beta")
        a1 = self.make_project(ws_a, "Project Hapus")
        b1 = self.make_project(ws_b, "Project Tetangga")
        full_a = self.write_file(ws_a, a1, "final", "hapus-aku.mp4")
        full_b = self.write_file(ws_b, b1, "final", "jangan-hapus.mp4")

        # Workspace lain tidak boleh menghapus file workspace ini.
        status, denied = self.request("POST", f"/api/workspaces/{ws_b}/gallery/delete", {
            "path": full_a,
        })
        self.assertEqual(status, 400, denied)
        self.assertTrue(os.path.isfile(full_a))

        status, ok = self.request("POST", f"/api/workspaces/{ws_a}/gallery/delete", {
            "path": full_a,
        })
        self.assertEqual(status, 200, ok)
        self.assertFalse(os.path.exists(full_a))
        self.assertTrue(os.path.isfile(full_b))


if __name__ == "__main__":
    unittest.main(verbosity=2)
