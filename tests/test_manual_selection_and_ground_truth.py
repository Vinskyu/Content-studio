"""Tes pilihan model manual, klasifikasi keahlian Auto, dan ground truth disk.

Yang dibuktikan:
- Pilihan manual (provider+model) TIDAK ditimpa sakelar Auto gratis.
- Model manual yang hilang menghasilkan galat asli + aksi ganti model,
  bukan penggantian model diam-diam.
- classify_task memberi tiga keahlian nyata: heavy_writing_reasoning,
  fast_lightweight, structured_tool.
- build_ground_truth hanya menyebut file yang benar-benar ada di disk.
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

from engine import context_manager as cm  # noqa: E402
from engine import llm_hub  # noqa: E402
from engine import provider_config as pc  # noqa: E402
from engine import quota_governor as qg  # noqa: E402
from engine import task_router as tr  # noqa: E402

WORKSPACE = "ujiws"


def free_model(mid, tier="fast", caps=None):
    return {
        "id": mid,
        "label": mid,
        "tier": tier,
        "pricing": {"prompt": "0", "completion": "0"},
        "capabilities": caps or {"tools": True, "reasoning": True, "multimodal": False},
    }


class SkillClassificationTest(unittest.TestCase):
    def test_research_and_long_writing_is_heavy(self):
        profile = tr.classify_task(
            "Lakukan riset mendalam dan tulis naskah panjang bersruktur bab "
            "dengan analisis kompetitor dan storyline yang kuat."
        )
        self.assertEqual(profile["skill"], "heavy_writing_reasoning")
        self.assertIn("Penulisan", profile["routing_reason"])

    def test_short_question_is_fast(self):
        profile = tr.classify_task("halo, apa kabar?")
        self.assertEqual(profile["skill"], "fast_lightweight")
        self.assertTrue(profile["routing_reason"])

    def test_production_pipeline_is_structured_tool(self):
        profile = tr.classify_task(
            "Buat proyek video, split-scenes, resolve-assets, lalu render final"
        )
        self.assertEqual(profile["skill"], "structured_tool")


class ManualSelectionTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {
            "CONTENTSTUDIO_ROOT": self.tmp.name,
            "CONTENTSTUDIO_OUT_DIR": os.path.join(self.tmp.name, "out"),
            "CONTENTSTUDIO_DISABLE_PROBE": "1",
        })
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)
        ws_dir = os.path.join(self.tmp.name, "workspaces", WORKSPACE)
        os.makedirs(ws_dir, exist_ok=True)
        with open(os.path.join(ws_dir, "project.json"), "w", encoding="utf-8") as handle:
            # Auto gratis aktif: dulu ini yang menimpa pilihan manual user.
            json.dump({"type": "project", "name": WORKSPACE,
                       "agent_selection": {"auto_free": True}}, handle)
        qg.reset_runtime_memory()

    def tearDown(self):
        qg.reset_runtime_memory()
        self.env.stop()
        self.tmp.cleanup()

    def _cfg(self):
        cfg = pc.default_config()
        cfg["verified_models"]["groq"] = [free_model("openai/gpt-oss-120b", "strong")]
        cfg["keys"]["groq"] = "kunci-palsu"
        cfg["active_provider"] = "auto"
        cfg["active_model"] = "smart-auto"
        return cfg

    def _run(self, cfg, **kwargs):
        with mock.patch.object(pc, "load_config", return_value=cfg), \
                mock.patch.object(llm_hub, "_sync_working_memory", lambda *a, **k: None), \
                mock.patch.object(llm_hub.cm, "build_handoff_payload", return_value={}), \
                mock.patch.object(llm_hub.cm, "record_turn"), \
                mock.patch.object(llm_hub.cm, "add_completed_step"), \
                mock.patch.object(llm_hub.ut, "record_usage"), \
                mock.patch.object(llm_hub.ut, "summary", return_value={"providers": {}}), \
                mock.patch.object(llm_hub, "_capability_probe", return_value=""), \
                mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            return llm_hub.run_agent_turn("halo", workspace=WORKSPACE, timeout=5, **kwargs)

    def test_manual_provider_wins_over_auto_free_preference(self):
        cfg = self._cfg()
        calls = []

        def fake_direct(provider, model, *a, **k):
            calls.append((provider, model))
            return {"content": "siap", "tokens": 2, "reported_model": model}

        with mock.patch.object(llm_hub, "direct_chat", side_effect=fake_direct):
            result = self._run(cfg, provider="groq", model="openai/gpt-oss-120b",
                               force_manual=True)
        self.assertEqual(result.get("status"), "ok", result)
        self.assertEqual(calls, [("groq", "openai/gpt-oss-120b")])
        meta = result["meta"]
        self.assertEqual(meta.get("mode"), "manual")
        self.assertEqual(meta.get("actualProvider"), "groq")
        self.assertEqual(meta.get("actualModel"), "openai/gpt-oss-120b")
        self.assertTrue(meta.get("routingReason"))

    def test_manual_missing_model_returns_action_instead_of_switching(self):
        cfg = self._cfg()
        with mock.patch.object(llm_hub, "direct_chat") as direct:
            result = self._run(cfg, provider="groq", model="model-yang-tidak-ada",
                               force_manual=True)
        direct.assert_not_called()
        self.assertEqual(result.get("status"), "error", result)
        self.assertIn("tidak tersedia", result.get("reply", "").lower())
        meta = result.get("meta") or {}
        self.assertEqual(meta.get("cause"), "manual_model_unavailable")
        self.assertEqual(meta.get("action"), "open_agent_picker")


class GroundTruthTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {"CONTENTSTUDIO_ROOT": self.tmp.name})
        self.env.start()
        self.ws = os.path.join(self.tmp.name, "workspaces", "kanal")
        self.proj = os.path.join(self.ws, "projects", "video_pertama")
        for sub in ("raw", "final"):
            os.makedirs(os.path.join(self.proj, sub), exist_ok=True)
        with open(os.path.join(self.ws, "workspace.json"), "w", encoding="utf-8") as handle:
            json.dump({"name": "Kanal Uji", "niche": "edukasi",
                       "style": "santai", "aspect_ratio": "9:16",
                       "forbidden_styles": "clickbait"}, handle)
        with open(os.path.join(self.proj, "project.json"), "w", encoding="utf-8") as handle:
            json.dump({"title": "Cara Menyusun Naskah", "status": "proses"}, handle)
        with open(os.path.join(self.proj, "raw", "naskah.txt"), "w", encoding="utf-8") as handle:
            handle.write("isi naskah asli")
        with open(os.path.join(self.proj, "final", "hasil.mp4"), "w", encoding="utf-8") as handle:
            handle.write("video")

    def tearDown(self):
        self.env.stop()
        self.tmp.cleanup()

    def test_reports_real_files_and_workspace_rules(self):
        text = cm.build_ground_truth("kanal", "video_pertama")
        self.assertIn("Kanal Uji", text)
        self.assertIn("edukasi", text)
        self.assertIn("clickbait", text)
        self.assertIn("Cara Menyusun Naskah", text)
        self.assertIn("naskah.txt", text)
        self.assertIn("hasil.mp4", text)
        self.assertIn("ANTI-HALUSINASI", text)

    def test_empty_final_is_reported_as_empty(self):
        os.remove(os.path.join(self.proj, "final", "hasil.mp4"))
        text = cm.build_ground_truth("kanal", "video_pertama")
        self.assertIn("file final/ nyata (0): kosong", text)

    def test_project_state_lives_in_project_folder(self):
        path = cm.session_state_path("sesi", "kanal::video_pertama")
        self.assertTrue(path.startswith(self.proj), path)
        self.assertTrue(path.endswith("session_state.json"))


if __name__ == "__main__":
    unittest.main()
