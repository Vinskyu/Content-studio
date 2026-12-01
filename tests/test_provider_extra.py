"""Tes dua provider tambahan hasil evaluasi M2: Cloudflare Workers AI dan Cohere.

Yang diuji: alamat resmi yang dipakai, parsing daftar model, penyaringan model
chat, syarat account id Cloudflare, label gratis dari kuota, dan penanganan
kunci ditolak (401) tanpa menyentuh jaringan nyata.
"""

import io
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

from engine import model_ledger  # noqa: E402
from engine import model_policy  # noqa: E402
from engine import provider_config as pc  # noqa: E402


class FakeResponse:
    def __init__(self, payload, status=200):
        self._body = json.dumps(payload).encode("utf-8")
        self.status = status
        self.headers = {}

    def read(self):
        return self._body

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


CF_MODELS = {"result": [
    {"id": "@cf/meta/llama-3.1-8b-instruct", "name": "@cf/meta/llama-3.1-8b-instruct"},
    {"id": "@cf/qwen/qwen3-30b-a3b", "name": "@cf/qwen/qwen3-30b-a3b"},
    {"id": "@cf/baai/bge-large-en-v1.5", "name": "@cf/baai/bge-large-en-v1.5"},
]}
COHERE_MODELS = {"models": [
    {"name": "command-a-plus-05-2026", "endpoints": ["chat"]},
    {"name": "command-r7b", "endpoints": ["chat", "generate"]},
    {"name": "embed-v4", "endpoints": ["embed"]},
]}


class ExtraProvidersTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {
            "CONTENTSTUDIO_ROOT": self.tmp.name,
            "CONTENTSTUDIO_OUT_DIR": os.path.join(self.tmp.name, "out"),
        })
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)

    def tearDown(self):
        self.env.stop()
        self.tmp.cleanup()

    def _open(self, payload, captured):
        def fake_open(req, timeout=15):
            captured["url"] = req.full_url
            captured["headers"] = {str(k).lower(): str(v) for k, v in dict(req.headers).items()}
            return FakeResponse(payload)
        return fake_open

    # ── Cloudflare Workers AI ────────────────────────────────────────────────

    def test_cloudflare_account_and_token_build_the_official_endpoint(self):
        captured = {}
        with mock.patch.object(pc, "_open", self._open(CF_MODELS, captured)):
            res = pc.verify_and_fetch_models("cloudflare", api_key="acct123:token456")
        self.assertTrue(res.get("ok"), res)
        self.assertTrue(captured["url"].startswith(
            "https://api.cloudflare.com/client/v4/accounts/acct123/ai/v1/models"), captured["url"])
        self.assertEqual(captured["headers"].get("authorization"), "Bearer token456")
        ids = {m["id"] for m in res["models"]}
        self.assertIn("@cf/meta/llama-3.1-8b-instruct", ids)
        # Model embedding dibuang oleh penyaringan teks.
        self.assertNotIn("@cf/baai/bge-large-en-v1.5", ids)

    def test_cloudflare_without_account_id_is_not_configured(self):
        self.assertFalse(pc.is_configured("cloudflare", {"keys": {"cloudflare": "token456"}}))
        res = pc.verify_and_fetch_models("cloudflare", api_key="token456")
        self.assertFalse(res.get("ok"))
        self.assertIn("Account ID", res.get("error") or "")

    def test_cloudflare_models_are_free_by_quota(self):
        self.assertEqual(model_ledger.classify("cloudflare", "@cf/meta/llama-3.1-8b-instruct"),
                         model_ledger.FREE)
        self.assertTrue(model_ledger.auto_eligible("cloudflare", "@cf/meta/llama-3.1-8b-instruct"))

    # ── Cohere ───────────────────────────────────────────────────────────────

    def test_cohere_uses_compatibility_base_and_chat_models_only(self):
        captured = {}
        with mock.patch.object(pc, "_open", self._open(COHERE_MODELS, captured)):
            res = pc.verify_and_fetch_models("cohere", api_key="kunci-cohere")
        self.assertTrue(res.get("ok"), res)
        self.assertEqual(captured["url"], "https://api.cohere.ai/v1/models")
        self.assertEqual(pc.resolve_base_url("cohere"), "https://api.cohere.ai/compatibility/v1")
        ids = {m["id"] for m in res["models"]}
        self.assertIn("command-a-plus-05-2026", ids)
        self.assertNotIn("embed-v4", ids)

    def test_cohere_trial_models_are_free_by_quota(self):
        self.assertEqual(model_ledger.classify("cohere", "command-r7b"), model_ledger.FREE)

    # ── Kunci ditolak ────────────────────────────────────────────────────────

    def test_401_is_reported_without_leaking_the_key(self):
        def fake_open(req, timeout=15):
            raise urllib.error.HTTPError(req.full_url, 401, "Unauthorized", {},
                                         io.BytesIO(b'{"message":"invalid api token"}'))
        with mock.patch.object(pc, "_open", fake_open):
            res = pc.verify_and_fetch_models("cohere", api_key="kunci-rahasia")
        self.assertFalse(res.get("ok"))
        self.assertIn("API Key tidak valid", res.get("error") or "")
        self.assertNotIn("kunci-rahasia", json.dumps(res))

    # ── Sumber & kebijakan ───────────────────────────────────────────────────

    def test_policy_records_both_sources_with_access_date(self):
        policy = model_policy.load_policy()
        sources = policy.get("free_access_sources") or {}
        for pid, needle in (("cloudflare", "developers.cloudflare.com/workers-ai"),
                            ("cohere", "docs.cohere.com")):
            self.assertIn(needle, sources.get(pid) or "")
            self.assertIn("2026-12-01", sources.get(pid) or "")
            self.assertEqual(model_policy.free_access(pid)["rule"], "provider_quota")

    def test_new_providers_appear_in_the_catalog(self):
        cf = pc.list_providers(pc.default_config(), include_keys=False)
        ids = {row["id"] for row in cf}
        self.assertIn("cloudflare", ids)
        self.assertIn("cohere", ids)


if __name__ == "__main__":
    unittest.main()
