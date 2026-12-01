"""Tes berkas kebijakan model: angka operasional berasal dari JSON, bukan kode.

Policy wajib ada di engine/, tanpa rahasia, dan dipakai lewat engine/model_policy.
"""

import json
import os
import sys
import unittest

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import model_policy  # noqa: E402

POLICY_FILE = os.path.join(ROOT_DIR, "engine", "config", "models_policy.json")


class ModelPolicyTest(unittest.TestCase):
    def test_policy_file_exists_and_has_required_sections(self):
        self.assertTrue(os.path.exists(POLICY_FILE))
        policy = model_policy.load_policy(force=True)
        for key in ("tiers", "latency_thresholds_seconds", "context_budget_by_task",
                    "initial_rate_per_provider", "cooldown_seconds", "limits", "queue"):
            self.assertIn(key, policy)
        self.assertEqual(policy["cooldown_seconds"], model_policy.cooldown_seconds(policy))

    def test_policy_contains_no_secrets(self):
        with open(POLICY_FILE, encoding="utf-8") as handle:
            raw = handle.read()
        for needle in ("api_key", "apikey", "sk-", "Bearer", "password", "token\":"):
            self.assertNotIn(needle.lower(), raw.lower())

    def test_latency_thresholds_come_from_file(self):
        self.assertEqual(model_policy.latency_threshold("fast_chat"), 15.0)
        self.assertEqual(model_policy.latency_threshold("pipeline_execution"), 15.0)
        self.assertEqual(model_policy.latency_threshold("deep_creative"), 60.0)

    def test_global_limits_come_from_file(self):
        limits = model_policy.limits()
        self.assertEqual(limits["max_concurrent"], 2)
        self.assertEqual(limits["max_per_minute"], 30)
        self.assertGreater(model_policy.cooldown_seconds(), 0)

    def test_context_budget_per_task(self):
        quick = model_policy.context_budget("fast_chat")
        heavy = model_policy.context_budget("deep_creative")
        self.assertGreater(quick["context_tokens"], 0)
        self.assertGreater(heavy["context_tokens"], quick["context_tokens"])
        self.assertGreater(heavy["max_tokens"], quick["max_tokens"])

    def test_tier_from_pattern_table(self):
        self.assertEqual(model_policy.tier_for_model("gemini-2.5-pro"), "strong")
        self.assertEqual(model_policy.tier_for_model("llama-3.3-70b-versatile"), "strong")
        self.assertEqual(model_policy.tier_for_model("meta/llama-3.1-405b-instruct"), "strong")
        self.assertEqual(model_policy.tier_for_model("gemini-2.5-flash"), "fast")
        self.assertEqual(model_policy.tier_for_model("llama-3.1-8b-instant"), "fast")
        self.assertIsNone(model_policy.tier_for_model("model-tanpa-pola"))

    def test_tier_uses_supplied_policy(self):
        custom = {"tiers": {"strong": {"patterns": ["zephyr"]}, "fast": {"patterns": []}}}
        self.assertEqual(model_policy.tier_for_model("zephyr-9", custom), "strong")
        self.assertIsNone(model_policy.tier_for_model("gemini-2.5-pro", custom))

    def test_models_with_tier_marks_untiered_models(self):
        models = [{"id": "gemini-2.5-pro"}, {"id": "model-tanpa-pola"}]
        out = model_policy.models_with_tier(models)
        self.assertEqual(out[0]["tier"], "strong")
        self.assertIsNone(out[1]["tier"])

    def test_initial_rate_and_queue_policy(self):
        groq = model_policy.initial_rate("groq")
        self.assertGreater(groq["requests_per_minute"], 0)
        unknown = model_policy.initial_rate("entah")
        self.assertGreater(unknown["requests_per_minute"], 0)
        queue = model_policy.queue_policy()
        self.assertGreater(queue["poll_seconds"], 0)
        self.assertGreater(queue["degrade_after_seconds"], 0)


if __name__ == "__main__":
    unittest.main()
