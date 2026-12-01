"""Tes kejujuran daftar gratis: setiap ID harus tercantum di sumber resminya.

Halaman sumber diperiksa manual pada tanggal akses yang dicatat; tes ini
menjaga agar daftar `auto_allow` tetap sinkron dengan catatan sumber dan agar
ID yang tidak ditemukan di halaman sumber tidak kembali masuk.
"""

import json
import os
import sys
import unittest

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

POLICY_PATH = os.path.join(ROOT_DIR, "engine", "config", "models_policy.json")
ACCESS_DATE = "2026-12-01"

# Provider yang daftar gratisnya berupa allow_list berisi ID model.
ID_LIST_PROVIDERS = ("groq", "gemini", "nvidia")


def _policy():
    with open(POLICY_PATH, "r", encoding="utf-8") as handle:
        return json.load(handle)


class FreeSourcesTest(unittest.TestCase):
    def setUp(self):
        self.policy = _policy()
        self.sources = self.policy["free_access_sources"]
        self.free_access = self.policy["free_access"]

    def test_every_allow_list_provider_has_source(self):
        for provider in ID_LIST_PROVIDERS:
            self.assertIn(provider, self.sources, provider)
            self.assertTrue(self.free_access[provider]["auto_allow"], provider)

    def test_url_sources_record_access_date(self):
        for provider, source in self.sources.items():
            if not str(source).startswith("http"):
                continue
            self.assertIn(ACCESS_DATE, source, provider)

    def test_allow_ids_are_listed_in_their_source_note(self):
        for provider in ("groq", "gemini"):
            note = self.sources[provider]
            for model_id in self.free_access[provider]["auto_allow"]:
                self.assertIn(model_id, note, f"{provider}: {model_id}")

    def test_allow_lists_have_no_duplicates(self):
        for provider, row in self.free_access.items():
            allow = row.get("auto_allow") or []
            self.assertEqual(len(allow), len(set(allow)), provider)

    def test_undocumented_ids_stay_removed(self):
        # ID ini tidak ditemukan di halaman sumber saat verifikasi 2026-12-01.
        gemini = self.free_access["gemini"]["auto_allow"]
        self.assertNotIn("gemini-3.7-flash", gemini)
        self.assertNotIn("gemini-3.5-flash", gemini)
        nvidia = self.free_access["nvidia"]["auto_allow"]
        # `deepseek-ai/deepseek-v4-pro` hanya pengalihan ke halaman -0813.
        self.assertNotIn("deepseek-ai/deepseek-v4-pro", nvidia)


if __name__ == "__main__":
    unittest.main()
