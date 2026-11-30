"""Tes verifikasi model provider (I2) tanpa panggilan jaringan.

`provider_config._open` adalah seam resmi: tes menggantinya dengan respons
palsu sehingga kontrak penyimpanan `verified_models` bisa diuji offline.
Tes live ke endpoint provider hanya dijalankan manual lewat
`engine/provider_config.py verify-all` atau POST /api/models/verify.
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

from engine import provider_config as pc  # noqa: E402


class FakeResponse:
    status = 200
    headers = {}

    def __init__(self, payload):
        self._payload = json.dumps(payload).encode("utf-8")

    def read(self):
        return self._payload

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class ProviderVerifyTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {"CONTENTSTUDIO_ROOT": self.tmp.name})
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)
        cfg = pc.default_config()
        cfg["keys"]["gemini"] = "kunci-gemini"
        cfg["keys"]["groq"] = "kunci-groq"
        pc.save_config(cfg)

    def tearDown(self):
        self.env.stop()
        self.tmp.cleanup()

    def test_gemini_stores_model_ids_not_display_names(self):
        payload = {
            "models": [
                {
                    "name": "models/gemini-2.5-pro",
                    "displayName": "Gemini 2.5 Pro",
                    "supportedGenerationMethods": ["generateContent"],
                    "inputTokenLimit": 1000000,
                },
                {
                    "name": "models/text-embedding-004",
                    "displayName": "Embedding",
                    "supportedGenerationMethods": ["generateContent"],
                },
            ]
        }
        with mock.patch.object(pc, "_open", return_value=FakeResponse(payload)):
            res = pc.verify_and_fetch_models("gemini")
        self.assertTrue(res["ok"], res)
        stored = pc.load_config()["verified_models"]["gemini"]
        # ID dari endpoint yang disimpan; displayName hanya label tampilan.
        self.assertEqual([m["id"] for m in stored], ["gemini-2.5-pro"])
        self.assertEqual(stored[0]["label"], "Gemini 2.5 Pro")

    def test_custom_stores_ids_from_models_endpoint(self):
        cfg = pc.load_config()
        cfg["custom"] = {"base_url": "https://llm.contoh.test/v1", "api_key": "kunci-custom",
                         "model_id": "", "multimodal": False}
        pc.save_config(cfg)
        payload = {"data": [{"id": "model-a"}, {"id": "model-b"}]}
        with mock.patch.object(pc, "_open", return_value=FakeResponse(payload)):
            res = pc.verify_and_fetch_models("custom")
        self.assertTrue(res["ok"], res)
        stored = pc.load_config()["verified_models"]["custom"]
        self.assertEqual([m["id"] for m in stored], ["model-a", "model-b"])

    def test_verify_all_skips_providers_without_keys(self):
        gemini_payload = {
            "models": [
                {
                    "name": "models/gemini-x",
                    "displayName": "Gemini X",
                    "supportedGenerationMethods": ["generateContent"],
                }
            ]
        }
        groq_payload = {"data": [{"id": "llama-cepat", "context_window": 8192}]}

        def fake_open(req, timeout=15.0):
            url = getattr(req, "full_url", str(req))
            if "generativelanguage" in url:
                return FakeResponse(gemini_payload)
            if "groq" in url:
                return FakeResponse(groq_payload)
            return FakeResponse({"data": []})

        with mock.patch.object(pc, "_open", side_effect=fake_open):
            summary = pc.verify_all_configured()
        self.assertTrue(summary["providers"]["gemini"]["ok"])
        self.assertTrue(summary["providers"]["groq"]["ok"])
        self.assertTrue(summary["providers"]["openrouter"]["skipped"])
        self.assertIn("gemini-x", summary["verified_models"]["gemini"])
        self.assertIn("llama-cepat", summary["verified_models"]["groq"])

    def test_failed_live_test_clears_verified_models(self):
        cfg = pc.load_config()
        cfg["verified_models"]["gemini"] = [{"id": "model-lama"}]
        pc.save_config(cfg)
        with mock.patch.object(pc, "_open", side_effect=RuntimeError("timeout koneksi")):
            res = pc.verify_and_fetch_models("gemini")
        self.assertFalse(res["ok"])
        self.assertEqual(pc.load_config()["verified_models"]["gemini"], [])


if __name__ == "__main__":
    unittest.main()
