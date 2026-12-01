"""Tes ketahanan Agent Hub (I4).

Kegagalan satu provider harus berpindah ke agen berikutnya tanpa memutus
percakapan. Tes memakai mock penuh: tidak ada panggilan jaringan.
"""

import os
import sys
import tempfile
import unittest
from unittest import mock

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import llm_hub  # noqa: E402
from engine import quota_governor as qg  # noqa: E402


class HubResilienceTest(unittest.TestCase):
    def setUp(self):
        # State governor (cooldown/circuit breaker) bersifat persisten; tes
        # memakai root sementara agar tidak mewarisi cooldown run sebelumnya.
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

    def test_hub_switches_agent_after_provider_failure(self):
        route = {
            "provider": "gemini", "provider_label": "Gemini", "kind": "direct",
            "model": "gemini-live-kuat", "model_label": "gemini-live-kuat",
            "capabilities": {}, "task_type": "deep_creative", "label": "Riset",
            "profile": {"task_type": "deep_creative"}, "fallback_chain": [],
        }
        chain = [{"provider": "groq", "model": "groq-live-cepat", "kind": "direct"}]
        seen = []

        def fake_chat(provider, model, handoff, prompt, attachments=None,
                      effort="medium", **kwargs):
            seen.append(provider)
            if provider == "gemini":
                raise llm_hub.HubError(503, "provider down", "gemini")
            return {"content": "jawaban aman", "model": "groq-live-cepat",
                    "provider": "groq", "tokens": 2}

        with mock.patch.object(llm_hub, "_resolve_route", return_value=route), \
                mock.patch.object(llm_hub, "_fallback_chain_for", return_value=chain), \
                mock.patch.object(llm_hub.pc, "load_config",
                                  return_value={"reasoning_effort": "medium"}), \
                mock.patch.object(llm_hub.pc, "is_configured", return_value=True), \
                mock.patch.object(llm_hub, "direct_chat", side_effect=fake_chat), \
                mock.patch.object(llm_hub.ut, "quota_status", return_value={"status": "ok"}), \
                mock.patch.object(llm_hub.ut, "record_usage"), \
                mock.patch.object(llm_hub, "_sync_working_memory", lambda *a, **k: None), \
                mock.patch.object(llm_hub.cm, "build_handoff_payload", return_value={}), \
                mock.patch.object(llm_hub.cm, "record_turn"), \
                mock.patch.object(llm_hub.cm, "add_completed_step"):
            res = llm_hub.run_agent_turn("halo", timeout=5)

        self.assertEqual(seen, ["gemini", "groq"])
        self.assertEqual(res["provider"], "groq")
        self.assertIn("jawaban aman", res["reply"])


if __name__ == "__main__":
    unittest.main()
