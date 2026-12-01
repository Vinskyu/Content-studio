"""Tes daftar gratis NVIDIA NIM (auto_allow) dari katalog resmi.

Isi `auto_allow` hanya boleh memuat ID yang tercantum di katalog NVIDIA
(build.nvidia.com / integrate.api.nvidia.com/v1/models) pada tanggal akses
yang dicatat di `free_access_sources`. Model di luar daftar tetap hanya untuk
pilihan manual.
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

from engine import model_ledger, model_policy  # noqa: E402

POLICY_PATH = os.path.join(ROOT_DIR, "engine", "config", "models_policy.json")


def _policy():
    with open(POLICY_PATH, "r", encoding="utf-8") as handle:
        return json.load(handle)


class NvidiaFreeAllowListTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {"CONTENTSTUDIO_ROOT": self.tmp.name})
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)

    def tearDown(self):
        self.env.stop()
        self.tmp.cleanup()

    def test_auto_allow_is_filled_and_well_formed(self):
        access = model_policy.free_access("nvidia")
        self.assertEqual("allow_list", access["rule"])
        self.assertTrue(access["auto_allow"], "auto_allow NVIDIA tidak boleh kosong")
        for mid in access["auto_allow"]:
            self.assertRegex(mid.strip(), r"^[a-z0-9.\-]+/[a-z0-9.\-]+$", mid)

    def test_deepseek_family_is_listed(self):
        allow = model_policy.free_access("nvidia")["auto_allow"]
        deepseek = [m for m in allow if m.startswith("deepseek-ai/")]
        self.assertIn("deepseek-ai/deepseek-v4-flash", allow)
        self.assertIn("deepseek-ai/deepseek-v4-pro-0813", allow)
        self.assertGreaterEqual(len(deepseek), 3)

    def test_listed_model_is_free_and_auto_eligible(self):
        model = "deepseek-ai/deepseek-v4-flash"
        self.assertEqual(model_ledger.FREE, model_ledger.classify("nvidia", model))
        self.assertTrue(model_ledger.auto_eligible("nvidia", model))

    def test_unlisted_model_stays_manual(self):
        model = "meta/llama-9-ultra"
        self.assertNotEqual(model_ledger.FREE, model_ledger.classify("nvidia", model))
        self.assertFalse(model_ledger.auto_eligible("nvidia", model))

    def test_source_records_url_and_access_date(self):
        source = _policy()["free_access_sources"]["nvidia"]
        self.assertIn("https://build.nvidia.com", source)
        self.assertIn("2026-12-01", source)


if __name__ == "__main__":
    unittest.main()
