"""Tes penemuan model otomatis: /models sukses, galat, cache, saringan, tier.

Semua panggilan jaringan diganti `engine.model_discovery.TRANSPORT`.
"""

import json
import os
import sys
import tempfile
import unittest
import urllib.error
from unittest import mock

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import model_discovery as md  # noqa: E402
from engine import provider_config as pc  # noqa: E402

GEMINI_PAYLOAD = {
    "models": [
        {
            "name": "models/gemini-2.5-pro",
            "displayName": "Gemini 2.5 Pro",
            "supportedGenerationMethods": ["generateContent"],
            "inputTokenLimit": 1000000,
        },
        {
            "name": "models/gemini-2.5-flash",
            "displayName": "Gemini 2.5 Flash",
            "supportedGenerationMethods": ["generateContent"],
        },
        {
            "name": "models/text-embedding-004",
            "displayName": "Embedding",
            "supportedGenerationMethods": ["generateContent"],
        },
        {
            "name": "models/gemini-live-voice",
            "displayName": "Gemini Voice",
            "supportedGenerationMethods": ["generateContent"],
        },
        {
            "name": "models/imagen-3",
            "displayName": "Imagen",
            "supportedGenerationMethods": ["predict"],
        },
    ]
}

GROQ_PAYLOAD = {
    "data": [
        {"id": "llama-3.3-70b-versatile", "context_window": 131072},
        {"id": "llama-3.1-8b-instant", "context_window": 8192},
        {"id": "whisper-large-v3", "context_window": 0},
        {"id": "playai-tts", "context_window": 0},
        {"id": "meta-llama/guard-eval", "context_window": 0},
        {"id": "model-tanpa-pola", "context_window": 4096},
    ]
}


class DiscoveryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {
            "CONTENTSTUDIO_ROOT": self.tmp.name,
            "CONTENTSTUDIO_OUT_DIR": os.path.join(self.tmp.name, "out"),
        })
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)
        cfg = pc.default_config()
        cfg["keys"]["gemini"] = "kunci-gemini"
        cfg["keys"]["groq"] = "kunci-groq"
        pc.save_config(cfg)
        self.calls = []

    def tearDown(self):
        from engine import agent_hub
        agent_hub._stale_refreshed = False
        self.env.stop()
        self.tmp.cleanup()

    def _transport(self, payload, provider_hint=""):
        def fake(url, headers, timeout):
            self.calls.append(url)
            return payload
        return fake

    def test_gemini_success_filters_text_models_and_keeps_ids(self):
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GEMINI_PAYLOAD)):
            res = md.refresh("gemini")
        self.assertTrue(res["ok"], res)
        ids = [m["id"] for m in res["models"]]
        self.assertIn("gemini-2.5-pro", ids)
        self.assertIn("gemini-2.5-flash", ids)
        self.assertNotIn("text-embedding-004", ids)
        self.assertNotIn("gemini-live-voice", ids)
        self.assertNotIn("imagen-3", ids)
        pro = next(m for m in res["models"] if m["id"] == "gemini-2.5-pro")
        self.assertEqual(pro["label"], "Gemini 2.5 Pro")
        self.assertEqual(pro["tier"], "strong")
        self.assertEqual(md.models_for("gemini", allow_refresh=False)["models"][0]["id"],
                         res["models"][0]["id"])

    def test_groq_success_drops_audio_and_guard_models(self):
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            res = md.refresh("groq")
        self.assertTrue(res["ok"], res)
        ids = [m["id"] for m in res["models"]]
        self.assertIn("llama-3.3-70b-versatile", ids)
        self.assertIn("model-tanpa-pola", ids)
        for dropped in ("whisper-large-v3", "playai-tts", "meta-llama/guard-eval"):
            self.assertNotIn(dropped, ids)

    def test_model_without_tier_is_never_auto_candidate(self):
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            res = md.refresh("groq")
        auto_ids = [m["id"] for m in md.auto_candidates(res["models"])]
        self.assertIn("llama-3.3-70b-versatile", auto_ids)
        self.assertNotIn("model-tanpa-pola", auto_ids)

    def test_401_keeps_cached_list_and_reports_short_error(self):
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            md.refresh("groq")
        cached = [m["id"] for m in md.models_for("groq", allow_refresh=False)["models"]]

        def unauthorized(url, headers, timeout):
            raise urllib.error.HTTPError(url, 401, "Unauthorized", {}, None)

        with mock.patch.object(md, "TRANSPORT", side_effect=unauthorized):
            res = md.refresh("groq")
        self.assertFalse(res["ok"])
        self.assertTrue(res["from_cache"])
        self.assertEqual([m["id"] for m in res["models"]], cached)
        self.assertIn("401", res["error"])
        self.assertNotEqual(pc.load_config()["verified_models"]["groq"], [])

    def test_429_keeps_cached_list(self):
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            md.refresh("groq")

        def limited(url, headers, timeout):
            raise urllib.error.HTTPError(url, 429, "Too Many Requests", {}, None)

        with mock.patch.object(md, "TRANSPORT", side_effect=limited):
            res = md.refresh("groq")
        self.assertFalse(res["ok"])
        self.assertTrue(res["models"])
        self.assertIn("429", res["error"])

    def test_fresh_cache_is_used_without_network(self):
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            md.refresh("groq")
        before = len(self.calls)
        data = md.models_for("groq")
        self.assertEqual(len(self.calls), before)
        self.assertTrue(data["models"])

    def test_stale_cache_triggers_refresh(self):
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            md.refresh("groq")
        cache = md.load_cache()
        cache["providers"]["groq"]["fetched_at"] = 1
        md.save_cache(cache)
        calls_before = len(self.calls)
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            md.models_for("groq")
        self.assertEqual(len(self.calls), calls_before + 1)

    def test_selected_model_missing_returns_to_auto_with_notice(self):
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            md.refresh("groq")
        cfg = pc.load_config()
        kept = md.resolve_selection(cfg, "groq", "llama-3.1-8b-instant")
        self.assertEqual(kept["provider"], "groq")
        self.assertEqual(kept["notice"], "")
        gone = md.resolve_selection(cfg, "groq", "model-yang-hilang")
        self.assertEqual(gone["provider"], "auto")
        self.assertIn("Auto", gone["notice"])

    def test_mark_ready_only_touches_selected_model(self):
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            md.refresh("groq")
        md.mark_ready("groq", "llama-3.3-70b-versatile")
        self.assertTrue(md.is_ready("groq", "llama-3.3-70b-versatile"))
        self.assertFalse(md.is_ready("groq", "llama-3.1-8b-instant"))
        cache = md.load_cache()
        ready_ids = [m["id"] for m in cache["providers"]["groq"]["models"] if m.get("ready")]
        self.assertEqual(ready_ids, ["llama-3.3-70b-versatile"])

    def test_agent_catalog_refreshes_stale_cache_once(self):
        from engine import agent_hub
        agent_hub._stale_refreshed = False
        cfg = pc.load_config()
        cfg["keys"]["gemini"] = ""
        pc.save_config(cfg)
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GROQ_PAYLOAD)):
            agent_hub.catalog_payload()
            first = len(self.calls)
            agent_hub.catalog_payload()
        self.assertEqual(first, 1)
        self.assertEqual(len(self.calls), 1)

    def test_refresh_all_skips_provider_without_key(self):
        cfg = pc.load_config()
        cfg["keys"]["gemini"] = ""
        cfg["keys"]["groq"] = ""
        pc.save_config(cfg)
        with mock.patch.object(md, "TRANSPORT", side_effect=self._transport(GEMINI_PAYLOAD)):
            res = md.refresh_all()
        self.assertTrue(res["providers"]["gemini"]["skipped"])
        self.assertTrue(res["providers"]["openrouter"]["skipped"])


if __name__ == "__main__":
    unittest.main()
