"""Kontrak CLI untuk endpoint aksi studio (F1).

Setiap tes menjalankan perintah CLI yang dipanggil endpoint baru dan memastikan
stdout berupa JSON valid serta kode keluar 0.
"""

import json
import os
import subprocess
import sys
import tempfile
import unittest

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CLI = os.path.join(ROOT_DIR, "engine", "studio_cli.py")

SCRIPT_TEXT = (
    "Pembuka yang langsung menarik perhatian.\n\n"
    "Masalah yang dialami penonton setiap hari.\n\n"
    "Solusi yang bisa dicoba sekarang juga."
)


def build_workspace(root, name="demo", scenes=None):
    ws = os.path.join(root, "workspaces", name)
    os.makedirs(os.path.join(ws, "scripts"), exist_ok=True)
    os.makedirs(os.path.join(ws, "assets"), exist_ok=True)
    project = {
        "version": 1,
        "name": name,
        "stage": "script",
        "aspect_ratio": "9:16",
        "scenes": scenes if scenes is not None else [],
    }
    with open(os.path.join(ws, "project.json"), "w", encoding="utf-8") as handle:
        json.dump(project, handle)
    return ws


def run_cli(root, *args):
    env = dict(os.environ)
    env["CONTENTSTUDIO_ROOT"] = root
    env["PYTHONPATH"] = ROOT_DIR
    result = subprocess.run(
        [sys.executable, CLI, *args],
        cwd=ROOT_DIR,
        env=env,
        capture_output=True,
        text=True,
        timeout=120,
    )
    payload = json.loads(result.stdout.strip())
    return result.returncode, payload


class StudioEndpointContractTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        self.ws = build_workspace(self.root)

    def tearDown(self):
        self.tmp.cleanup()

    def test_put_script_saves_main_txt(self):
        code, payload = run_cli(
            self.root,
            "script",
            "set",
            "--project",
            "demo",
            "--text",
            SCRIPT_TEXT,
        )
        self.assertEqual(code, 0)
        self.assertEqual(payload.get("status"), "ok")
        with open(os.path.join(self.ws, "scripts", "main.txt"), encoding="utf-8") as handle:
            self.assertIn("Pembuka", handle.read())

    def test_post_split_scenes_returns_scene_list(self):
        run_cli(self.root, "script", "set", "--project", "demo", "--text", SCRIPT_TEXT)
        code, payload = run_cli(self.root, "script", "split-scenes", "--project", "demo")
        self.assertEqual(code, 0)
        self.assertEqual(payload.get("status"), "ok")
        self.assertGreaterEqual(payload.get("scenes_count", 0), 1)

    def test_regenerate_accepts_scene_id_and_writes_prompt(self):
        with open(os.path.join(self.ws, "scripts", "main.txt"), "w", encoding="utf-8") as handle:
            handle.write(SCRIPT_TEXT)
        run_cli(self.root, "script", "split-scenes", "--project", "demo")
        code, payload = run_cli(
            self.root,
            "scene",
            "set-prompt",
            "--project",
            "demo",
            "--id",
            "scene_2",
            "--prompt",
            "Close up produk di meja kayu",
        )
        self.assertEqual(code, 0)
        self.assertEqual(payload.get("status"), "ok")
        self.assertEqual(payload.get("scene_index"), 1)

        # generate-media tanpa prompt & tanpa adegan valid harus gagal rapi, bukan crash.
        code, payload = run_cli(
            self.root,
            "generate-media",
            "--project",
            "demo",
            "--scene-id",
            "scene_tidak_ada",
        )
        self.assertEqual(code, 0)
        self.assertEqual(payload.get("status"), "error")

    def test_post_assets_resolve_scene_out_of_range(self):
        with open(os.path.join(self.ws, "scripts", "main.txt"), "w", encoding="utf-8") as handle:
            handle.write(SCRIPT_TEXT)
        run_cli(self.root, "script", "split-scenes", "--project", "demo")
        code, payload = run_cli(
            self.root,
            "resolve-assets",
            "--project",
            "demo",
            "--scene",
            "99",
        )
        self.assertEqual(code, 0)
        self.assertIn("status", payload)

    def test_render_start_accepts_ratio(self):
        with open(os.path.join(self.ws, "scripts", "main.txt"), "w", encoding="utf-8") as handle:
            handle.write(SCRIPT_TEXT)
        run_cli(self.root, "script", "split-scenes", "--project", "demo")
        code, payload = run_cli(
            self.root,
            "render",
            "start",
            "--project",
            "demo",
            "--ratio",
            "1:1",
        )
        self.assertEqual(code, 0)
        self.assertEqual(payload.get("status"), "ok")
        with open(os.path.join(self.ws, "project.json"), encoding="utf-8") as handle:
            project = json.load(handle)
        self.assertEqual(project.get("aspect_ratio"), "1:1")


if __name__ == "__main__":
    unittest.main()
