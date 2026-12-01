"""Tes validasi provider pada test_model Agent Hub.

Hanya agen resmi yang boleh diuji; nama provider lain harus ditolak sebelum
ada panggilan LLM.
"""

import os
import sys
import unittest
from unittest import mock

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import agent_hub, llm_hub  # noqa: E402


class TestModelProviderTest(unittest.TestCase):
    def test_test_model_rejects_unknown_provider(self):
        with mock.patch.object(llm_hub, "run_agent_turn",
                               side_effect=AssertionError("tidak boleh dipanggil")):
            res = agent_hub.test_model("vendor-tak-dikenal", "model-asing")
        self.assertFalse(res["ok"])
        self.assertEqual(res["provider"], "vendor-tak-dikenal")
        self.assertIn("resmi", res["error"])

    def test_test_model_rejects_empty_and_auto_provider(self):
        for provider in ("", "auto"):
            with self.subTest(provider=provider):
                res = agent_hub.test_model(provider)
                self.assertFalse(res["ok"])
                self.assertIn("resmi", res["error"])


if __name__ == "__main__":
    unittest.main()
