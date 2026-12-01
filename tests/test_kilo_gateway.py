"""Tes provider Kilo Gateway (M1).

Yang diuji adalah keputusan nyata, bukan tebakan:

- base URL resmi dari dokumentasi kilo.ai/docs/gateway dan daftar model yang
  boleh dipakai tanpa kunci (anonim);
- saringan gratis: hanya model ID :free atau harga prompt/completion 0;
- 429 dengan Retry-After diteruskan ke gerbang kuota yang sudah ada;
- provider tanpa kunci tetap "terkonfigurasi" dan model gratisnya masuk
  kumpulan kandidat Auto, bukan antrean kosong.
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

from engine import llm_hub  # noqa: E402
from engine import model_ledger  # noqa: E402
from engine import provider_config as pc  # noqa: E402
from engine import quota_governor as qg  # noqa: E402

OFFICIAL_BASE = "https://ai-gateway.kilo.ai/api/v1"


class FakeResponse:
    def __init__(self, payload, status=200, headers=None):
        self._body = json.dumps(payload).encode("utf-8")
        self.status = status
        self.headers = headers or {}

    def read(self):
        return self._body

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


def models_payload():
    return {
        "data": [
            # Gratis lewat akhiran :free.
            {"id": "vendor/free-a:free", "name": "Free A",
             "pricing": {"prompt": "0", "completion": "0"}, "context_length": 128000},
            # Gratis lewat harga 0 tanpa akhiran.
            {"id": "vendor/fast-mini", "name": "Fast Mini",
             "pricing": {"prompt": "0", "completion": "0"}},
            # Penanda isFree dari gateway.
            {"id": "vendor/flagged", "name": "Flagged", "isFree": True},
            # Berbayar: harus dibuang.
            {"id": "vendor/paid-pro", "name": "Paid Pro",
             "pricing": {"prompt": "0.000002", "completion": "0.000004"}},
        ]
    }


class KiloProviderTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {
            "CONTENTSTUDIO_ROOT": self.tmp.name,
            "CONTENTSTUDIO_OUT_DIR": os.path.join(self.tmp.name, "out"),
            "CONTENTSTUDIO_DISABLE_PROBE": "1",
        })
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)
        qg.reset_runtime_memory()

    def tearDown(self):
        qg.reset_runtime_memory()
        self.env.stop()
        self.tmp.cleanup()

    def _fetch(self, payload=None):
        captured = {}

        def fake_open(req, timeout=15):
            captured["url"] = req.full_url
            captured["headers"] = {str(k).lower(): str(v) for k, v in dict(req.headers).items()}
            return FakeResponse(payload if payload is not None else models_payload())

        with mock.patch.object(pc, "_open", fake_open):
            result = pc.verify_and_fetch_models("kilo")
        return result, captured

    def test_models_are_listed_from_official_base_url_without_key(self):
        result, captured = self._fetch()
        self.assertTrue(result.get("ok"), result)
        self.assertEqual(captured["url"], f"{OFFICIAL_BASE}/models")
        # Anonim: tidak ada header Authorization.
        self.assertNotIn("authorization", captured["headers"])
        ids = {m["id"] for m in result["models"]}
        self.assertIn("vendor/free-a:free", ids)
        self.assertIn("vendor/fast-mini", ids)
        self.assertIn("vendor/flagged", ids)
        self.assertNotIn("vendor/paid-pro", ids)

    def test_anonymous_provider_counts_as_configured(self):
        self.assertTrue(pc.is_configured("kilo"))
        self.assertTrue(pc.is_configured("kilo", {"keys": {"kilo": ""}, "verified_models": {}}))

    def test_free_models_are_classified_free(self):
        self.assertEqual(model_ledger.classify("kilo", "vendor/free-a:free"), model_ledger.FREE)
        self.assertEqual(model_ledger.classify(
            "kilo", "vendor/fast-mini", {"pricing": {"prompt": "0", "completion": "0"}}),
            model_ledger.FREE)
        self.assertEqual(model_ledger.classify(
            "kilo", "vendor/paid-pro", {"pricing": {"prompt": "0.000002", "completion": "0"}}),
            model_ledger.PAID)

    def test_429_with_retry_after_is_passed_to_the_governor(self):
        info = {
            "url": f"{OFFICIAL_BASE}/chat/completions",
            "code": 429,
            "msg": "Too Many Requests",
            "hdrs": {"retry-after": "30"},
            "fp": io.BytesIO(b'{"error":"rate limited"}'),
        }
        with self.assertRaises(llm_hub.HubError) as ctx:
            llm_hub._raise_for_http("kilo", urllib.error.HTTPError(**info))
        self.assertEqual(ctx.exception.status, 429)
        self.assertEqual(ctx.exception.retry_after, 30)
        kind = qg.classify(llm_hub.HubError(429, "rate limited", "kilo", 30))
        self.assertEqual(kind.get("action"), "switch")
        self.assertEqual(kind.get("retry_after"), 30)

    def test_key_is_optional_and_sent_only_when_present(self):
        captured = {}

        def fake_open(req, timeout=15):
            captured["headers"] = {str(k).lower(): str(v) for k, v in dict(req.headers).items()}
            return FakeResponse(models_payload())

        with mock.patch.object(pc, "_open", fake_open):
            pc.verify_and_fetch_models("kilo", api_key="kunci-kilo")
        self.assertEqual(captured["headers"].get("authorization"), "Bearer kunci-kilo")

    def test_free_models_enter_the_auto_pool_instead_of_an_empty_queue(self):
        cfg = pc.default_config()
        cfg["verified_models"]["kilo"] = [
            {"id": "vendor/fast-mini", "label": "Fast Mini", "tier": "fast",
             "pricing": {"prompt": "0", "completion": "0"}},
        ]
        with mock.patch.object(pc, "load_config", return_value=cfg), \
                mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            pool = llm_hub._free_candidates(cfg, {"task_type": "fast_chat"})
        providers = [c["provider"] for c in pool]
        self.assertIn("kilo", providers, pool)
        self.assertEqual(pool[providers.index("kilo")]["model"], "vendor/fast-mini")

    def test_there_is_no_key_required_warning_for_kilo(self):
        # Kunci kosong bukan sebab permanen: provider tanpa kunci tidak pernah
        # muncul sebagai "tanpa kunci" di sebab kegagalan.
        cfg = pc.default_config()
        cfg["verified_models"]["kilo"] = []
        with mock.patch.object(pc, "load_config", return_value=cfg), \
                mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            cause = llm_hub.no_candidate_cause(cfg)
        self.assertEqual(cause["cause"], "no_credentials")

    def test_policy_records_official_source_and_data_notice(self):
        from engine import model_policy

        source = (model_policy.load_policy().get("free_access_sources") or {}).get("kilo") or ""
        self.assertIn("kilo.ai/docs/gateway", source)
        self.assertIn("2026-12-01", source)
        notice = model_policy.data_notice("kilo")
        self.assertIn("Jangan kirim data pribadi", notice)


if __name__ == "__main__":
    unittest.main()
