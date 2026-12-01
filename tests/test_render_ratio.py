"""Tes rasio render: rasio pilihan disimpan DAN dipakai pipeline.

Bug yang dijaga: `render start --ratio` hanya menulis project.json, sementara
pipeline render membaca kunci lain sehingga kanvas tetap 16:9.
"""

import json
import os
import sys
import tempfile
import unittest
from unittest import mock

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import build, studio_cli  # noqa: E402


class RenderRatioTest(unittest.TestCase):
    def test_plan_output_aspect_ratio_drives_canvas(self):
        plan = {
            "output": {"aspect_ratio": "9:16", "resolution": "1080p"},
            "segments": [{"source": "clip.mp4"}],
        }
        with mock.patch.object(build, "probe_file", return_value={"width": 1920, "height": 1080}):
            width, height, _fps = build.parse_dimensions(plan, preview_mode=False)
        self.assertEqual((width, height), (1080, 1920))

    def test_plan_aspect_ratio_falls_back_when_output_empty(self):
        plan = {"aspect_ratio": "1:1", "segments": [{"source": "clip.mp4"}]}
        with mock.patch.object(build, "probe_file", return_value={"width": 1920, "height": 1080}):
            width, height, _fps = build.parse_dimensions(plan, preview_mode=False)
        self.assertEqual((width, height), (1080, 1080))

    def test_render_start_sends_chosen_ratio_to_pipeline(self):
        with tempfile.TemporaryDirectory() as root:
            ws_dir = os.path.join(root, "workspaces", "ujiratio")
            os.makedirs(ws_dir)
            with open(os.path.join(ws_dir, "project.json"), "w", encoding="utf-8") as handle:
                json.dump({"name": "ujiratio", "aspect_ratio": "9:16",
                           "scenes": [{"id": "scene_1", "duration": 3}]}, handle)

            calls = []

            def fake_bridge(method, path, payload=None, timeout=10.0):
                calls.append({"method": method, "path": path, "payload": payload})
                return {"status": "ok", "job_id": "render_1"}

            env = {"CONTENTSTUDIO_ROOT": root, "CONTENTSTUDIO_OUT_DIR": os.path.join(root, "out")}
            with mock.patch.dict(os.environ, env):
                with mock.patch.object(studio_cli, "call_bridge", side_effect=fake_bridge):
                    result = studio_cli.cmd_render_start("ujiratio", ratio="1:1")

            self.assertEqual(result["status"], "ok")
            self.assertEqual(len(calls), 1)
            self.assertEqual(calls[0]["path"], "/workspaces/ujiratio/render")
            self.assertEqual(calls[0]["payload"]["ratio"], "1:1")
            self.assertEqual(calls[0]["payload"]["aspect_ratio"], "1:1")

            with open(os.path.join(ws_dir, "project.json"), encoding="utf-8") as handle:
                saved = json.load(handle)
            self.assertEqual(saved["aspect_ratio"], "1:1")

    def test_render_start_uses_saved_ratio_without_argument(self):
        with tempfile.TemporaryDirectory() as root:
            ws_dir = os.path.join(root, "workspaces", "ujisimpan")
            os.makedirs(ws_dir)
            with open(os.path.join(ws_dir, "project.json"), "w", encoding="utf-8") as handle:
                json.dump({"name": "ujisimpan", "aspect_ratio": "4:5", "scenes": []}, handle)

            calls = []
            env = {"CONTENTSTUDIO_ROOT": root, "CONTENTSTUDIO_OUT_DIR": os.path.join(root, "out")}
            with mock.patch.dict(os.environ, env):
                with mock.patch.object(
                    studio_cli, "call_bridge",
                    side_effect=lambda method, path, payload=None, timeout=10.0: calls.append(payload) or None,
                ):
                    studio_cli.cmd_render_start("ujisimpan")

            self.assertEqual(calls[0]["ratio"], "4:5")


if __name__ == "__main__":
    unittest.main()
