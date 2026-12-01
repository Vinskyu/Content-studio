"""Tes NVIDIA NIM sebagai agen resmi dan riwayat 100 panggilan terakhir."""

import json
import os
import sys
import tempfile
import unittest
from unittest import mock

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import agent_hub, call_history, model_discovery as md  # noqa: E402
from engine import provider_config as pc  # noqa: E402
from engine import quota_governor as qg  # noqa: E402


class NvidiaProviderTest(unittest.TestCase):
    def test_nvidia_is_official_agent_with_openai_endpoint(self):
        self.assertIn("nvidia", pc.PROVIDER_IDS)
        self.assertIn("nvidia", agent_hub.AGENT_ORDER)
        meta = pc.PROVIDER_META["nvidia"]
        self.assertEqual(meta["base_url"], "https://integrate.api.nvidia.com/v1")
        self.assertEqual(meta["format"], "openai")
        self.assertIn("NVIDIA_API_KEY", meta["env_keys"])

    def test_deepseek_from_nvidia_is_strong_tier(self):
        payload = {"data": [
            {"id": "deepseek-ai/deepseek-r1"},
            {"id": "deepseek-ai/deepseek-v3"},
            {"id": "meta/llama-3.1-8b-instruct"},
        ]}
        models = md.prepare_models("nvidia", md.normalize("nvidia", payload))
        tiers = {m["id"]: m["tier"] for m in models}
        self.assertEqual(tiers["deepseek-ai/deepseek-r1"], "strong")
        self.assertEqual(tiers["deepseek-ai/deepseek-v3"], "strong")
        self.assertEqual(tiers["meta/llama-3.1-8b-instruct"], "fast")

    def test_agent_hub_lists_nvidia(self):
        catalog = {"providers": [{
            "id": "nvidia", "label": "NVIDIA NIM", "configured": True, "kind": "direct",
            "models": [{"id": "deepseek-ai/deepseek-r1", "label": "DeepSeek R1",
                        "capabilities": {"tools": True}}],
        }]}
        agents = agent_hub.build_agents(catalog, {"providers": {}})
        nvidia = next(a for a in agents if a["id"] == "nvidia")
        self.assertEqual(nvidia["name"], "NVIDIA NIM")
        self.assertEqual(nvidia["models"][0]["tier"], "strong")


class CallHistoryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {
            "CONTENTSTUDIO_ROOT": self.tmp.name,
            "CONTENTSTUDIO_OUT_DIR": os.path.join(self.tmp.name, "out"),
        })
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)
        qg.reset_runtime_memory()

    def tearDown(self):
        qg.reset_runtime_memory()
        self.env.stop()
        self.tmp.cleanup()

    def test_history_keeps_last_hundred_and_newest_first(self):
        for i in range(120):
            call_history.record(provider="groq", model=f"m{i}", task_type="fast_chat",
                                tokens=i, status="ok", latency_ms=i)
        rows = call_history.recent()
        self.assertEqual(len(rows), 100)
        self.assertEqual(rows[0]["model"], "m119")
        self.assertEqual(rows[-1]["model"], "m20")

    def test_history_never_stores_keys(self):
        call_history.record(provider="groq", model="m", status="ok", reason="pindah dari gemini")
        with open(call_history.history_path(), encoding="utf-8") as handle:
            raw = handle.read()
        for needle in ("sk-", "Bearer", "api_key", "authorization"):
            self.assertNotIn(needle.lower(), raw.lower())
        self.assertIn("pindah dari gemini", raw)

    def test_summary_text_lists_entries(self):
        call_history.record(provider="nvidia", model="deepseek-ai/deepseek-r1",
                            task_type="deep_creative", tokens=42, status="ok", latency_ms=900)
        text = call_history.summary_text()
        self.assertIn("nvidia", text)
        self.assertIn("deepseek-ai/deepseek-r1", text)
        self.assertIn("latensi=900ms", text)

    def test_empty_summary(self):
        self.assertEqual(call_history.summary_text(), "Belum ada panggilan model.")

    def test_governor_records_success_and_failure(self):
        state = qg.load_state()
        row = qg._provider_state(state, "groq")
        row["initial_rate_per_minute"] = 60000
        row["rate_per_minute"] = 60000
        qg.save_state(state)

        def invoke(cand):
            if cand["provider"] == "groq":
                raise qg.GovernorError(503, "down", "groq")
            return {"content": "ok", "model": "gemini-2.5-flash", "tokens": 7}

        qg.run([{"provider": "groq", "model": "m1"},
                {"provider": "gemini", "model": "gemini-2.5-flash"}],
               invoke, task_type="fast_chat")
        rows = call_history.recent()
        self.assertEqual(len(rows), 2)
        self.assertEqual(rows[0]["provider"], "gemini")
        self.assertEqual(rows[0]["status"], "ok")
        self.assertEqual(rows[1]["provider"], "groq")
        self.assertEqual(rows[1]["status"], "503")

    def test_history_file_is_valid_json(self):
        call_history.record(provider="gemini", model="x")
        with open(call_history.history_path(), encoding="utf-8") as handle:
            data = json.load(handle)
        self.assertIsInstance(data, list)
        self.assertEqual(data[0]["provider"], "gemini")


if __name__ == "__main__":
    unittest.main()
