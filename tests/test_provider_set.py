"""Tes daftar provider resmi: provider `custom` sudah tidak ada di aplikasi.

Aplikasi hanya mengenal provider resmi (antigravity, gemini, groq, openrouter,
nvidia) plus router `auto`. Endpoint custom dihapus dari katalog penyedia,
penemuan model, pemilih tugas, penyusun konteks, pelacak kuota, dan kebijakan
model, sehingga tidak ada jalur yang masih menawarkannya.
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

from engine import context_manager  # noqa: E402
from engine import model_discovery  # noqa: E402
from engine import model_policy  # noqa: E402
from engine import provider_config as pc  # noqa: E402
from engine import task_router  # noqa: E402
from engine import usage_tracker  # noqa: E402

POLICY_PATH = os.path.join(ROOT_DIR, "engine", "config", "models_policy.json")


def _policy():
    with open(POLICY_PATH, "r", encoding="utf-8") as handle:
        return json.load(handle)


class ProviderSetTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {"CONTENTSTUDIO_ROOT": self.tmp.name})
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)

    def tearDown(self):
        self.env.stop()
        self.tmp.cleanup()

    def test_provider_catalog_has_no_custom(self):
        self.assertNotIn("custom", pc.PROVIDER_IDS)
        self.assertNotIn("custom", pc.PROVIDER_META)
        self.assertNotIn("custom", pc.PROVIDER_MODELS)
        self.assertNotIn("custom", pc.DIRECT_PROVIDERS)
        self.assertNotIn("custom", pc.DEFAULT_FALLBACK_ORDER)

    def test_other_provider_lists_have_no_custom(self):
        self.assertNotIn("custom", model_discovery.PROVIDER_KIND)
        self.assertNotIn("custom", context_manager.DIRECT_PROVIDERS)
        self.assertNotIn("custom", usage_tracker.BASELINE_LIMITS)
        for task_type, priorities in task_router.TASK_PRIORITIES.items():
            for pref in priorities:
                self.assertNotEqual("custom", pref.get("provider"), task_type)

    def test_config_and_settings_have_no_custom_block(self):
        cfg = pc.default_config()
        self.assertNotIn("custom", cfg)
        self.assertNotIn("custom", cfg["keys"])
        settings = pc.sanitized_settings(pc._merge_defaults(cfg))
        self.assertNotIn("custom", settings)

    def test_custom_verification_is_rejected_without_network(self):
        with mock.patch.object(pc, "_open", side_effect=AssertionError("tidak boleh dipanggil")):
            res = pc.verify_and_fetch_models("custom")
        self.assertFalse(res["ok"])
        self.assertIn("tidak dikenali", res["error"])

    def test_policy_has_no_custom_entry(self):
        data = _policy()
        self.assertNotIn("custom", data["free_access"])
        self.assertNotIn("custom", data["initial_rate_per_provider"])

    def test_unknown_provider_is_never_free(self):
        access = model_policy.free_access("vendor-baru")
        self.assertEqual("never_free", access["rule"])
        self.assertEqual([], access["auto_allow"])

    def test_unknown_provider_limits_fall_back_to_default(self):
        limits = usage_tracker._limits_for("vendor-baru", {})
        self.assertEqual(usage_tracker.BASELINE_LIMITS["default"], limits)


if __name__ == "__main__":
    unittest.main()
