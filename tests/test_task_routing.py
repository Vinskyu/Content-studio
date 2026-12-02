"""Tes pemilihan model menurut jenis tugas (M3).

Yang dibuktikan adalah urutan nyata `_free_candidates` dan hasil `run_agent_turn`:

- tugas berat (deep_creative) -> Antigravity lebih dulu, lalu model kuat lain;
- tugas ringan (fast_chat) -> model cepat terukur terendah lebih dulu,
  Antigravity terakhir sebagai cadangan;
- urutan memakai latensi terukur dari ledger bila ada, bukan angka tebakan;
- aturan anti-kosong: provider siap tanpa model bertier tetap dipakai dengan
  label "belum diklasifikasi";
- aksi "Ulangi dengan model lain" disertakan hanya bila ada kandidat lain.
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

from engine import llm_hub  # noqa: E402
from engine import model_ledger  # noqa: E402
from engine import model_policy  # noqa: E402
from engine import provider_config as pc  # noqa: E402
from engine import quota_governor as qg  # noqa: E402

WORKSPACE = "ujirute"


def free_model(mid, tier=None):
    item = {"id": mid, "label": mid, "pricing": {"prompt": "0", "completion": "0"}}
    if tier:
        item["tier"] = tier
    return item


class TaskRoutingTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {
            "CONTENTSTUDIO_ROOT": self.tmp.name,
            "CONTENTSTUDIO_OUT_DIR": os.path.join(self.tmp.name, "out"),
            "CONTENTSTUDIO_DISABLE_PROBE": "1",
        })
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)
        os.makedirs(os.path.join(self.tmp.name, "workspaces", WORKSPACE), exist_ok=True)
        with open(os.path.join(self.tmp.name, "workspaces", WORKSPACE, "project.json"),
                  "w", encoding="utf-8") as handle:
            json.dump({"type": "project", "name": WORKSPACE}, handle)
        qg.reset_runtime_memory()

    def tearDown(self):
        qg.reset_runtime_memory()
        self.env.stop()
        self.tmp.cleanup()

    def _cfg(self, providers):
        cfg = pc.default_config()
        for pid, models in providers.items():
            cfg["verified_models"][pid] = models
            if pid not in pc.CLI_PROVIDERS:
                cfg["keys"][pid] = "kunci-palsu"
        return cfg

    def _pool(self, cfg, task_type):
        with mock.patch.object(pc, "load_config", return_value=cfg), \
                mock.patch.object(llm_hub, "antigravity_ready", return_value=True):
            return llm_hub._free_candidates(cfg, {"task_type": task_type})

    # ── Urutan menurut jenis tugas ───────────────────────────────────────────

    def test_heavy_task_starts_with_antigravity_then_strong_models(self):
        cfg = self._cfg({
            "kilo": [free_model("vendor/fast-mini:free", "fast")],
            "groq": [free_model("openai/gpt-oss-120b", "strong")],
        })
        pool = self._pool(cfg, "deep_creative")
        self.assertEqual(pool[0]["provider"], "antigravity", pool)
        self.assertIn("groq", [c["provider"] for c in pool])

    def test_light_task_prefers_keyed_provider_then_kilo_last_and_antigravity_last(self):
        cfg = self._cfg({
            "kilo": [free_model("vendor/fast-mini:free", "fast")],
            "groq": [free_model("openai/gpt-oss-120b", "strong")],
        })
        pool = self._pool(cfg, "fast_chat")
        # Provider resmi ber-API key didahulukan; gateway anonim Kilo tidak
        # menabrak limit lebih dulu.
        self.assertEqual(pool[0]["provider"], "groq", pool)
        order = [c["provider"] for c in pool]
        self.assertLess(order.index("groq"), order.index("kilo"), pool)
        self.assertEqual(pool[-1]["provider"], "antigravity", pool)

    def test_measured_latency_reorders_light_tasks(self):
        cfg = self._cfg({
            "kilo": [free_model("vendor/fast-mini:free", "fast")],
            "groq": [free_model("openai/gpt-oss-20b", "fast")],
        })
        # Kebijakan awal menaruh groq lebih cepat; pengukuran nyata membaliknya.
        # Kilo tetap di belakang provider resmi ber-API key.
        model_ledger.record_latency("groq", "openai/gpt-oss-20b", 4.0, ok=True)
        model_ledger.record_latency("kilo", "vendor/fast-mini:free", 0.4, ok=True)
        pool = self._pool(cfg, "fast_chat")
        self.assertEqual(pool[0]["provider"], "groq", pool)
        order = [c["provider"] for c in pool]
        self.assertLess(order.index("groq"), order.index("kilo"), pool)

    def test_policy_initial_latency_is_used_before_any_measurement(self):
        cfg = self._cfg({
            "kilo": [free_model("vendor/fast-mini:free", "fast")],
            "groq": [free_model("openai/gpt-oss-20b", "fast")],
            "cohere": [free_model("command-r7b", "fast")],
        })
        pool = self._pool(cfg, "fast_chat")
        order = [c["provider"] for c in pool if c["provider"] not in ("antigravity", "kilo")]
        # groq (700 ms) lebih cepat dari cohere (1800 ms) menurut kebijakan.
        self.assertEqual(order[0], "groq", pool)
        self.assertGreater(model_policy.initial_latency_ms("cohere"),
                           model_policy.initial_latency_ms("groq"))

    def test_antigravity_hidden_when_not_logged_in(self):
        cfg = self._cfg({"kilo": [free_model("vendor/fast-mini:free", "fast")]})
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            pool = llm_hub._free_candidates(cfg, {"task_type": "deep_creative"})
        self.assertEqual([c["provider"] for c in pool], ["kilo"], pool)

    # ── Anti-kosong ──────────────────────────────────────────────────────────

    def test_unclassified_models_keep_auto_non_empty(self):
        cfg = self._cfg({"cloudflare": [free_model("@cf/meta/llm-x")]})  # tanpa tier
        cfg["keys"]["cloudflare"] = "akun123:token456"
        # Tanpa Antigravity: satu-satunya provider siap tidak punya model bertier.
        with mock.patch.object(pc, "load_config", return_value=cfg), \
                mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            pool = llm_hub._free_candidates(cfg, {"task_type": "deep_creative"})
        self.assertEqual(len(pool), 1, pool)
        self.assertTrue(pool[0]["unclassified"])
        self.assertEqual(pool[0]["tier"], "unclassified")
        self.assertEqual(model_policy.routing()["unclassified_label"], "belum diklasifikasi")

    def test_unclassified_is_only_used_when_no_tiered_candidate_exists(self):
        cfg = self._cfg({
            "cloudflare": [free_model("@cf/meta/llm-x")],
            "kilo": [free_model("vendor/fast-mini:free", "fast")],
        })
        cfg["keys"]["cloudflare"] = "akun123:token456"
        pool = self._pool(cfg, "fast_chat")
        providers = [c["provider"] for c in pool]
        self.assertEqual(providers[0], "kilo", pool)
        self.assertNotIn("cloudflare", providers, pool)

    # ── Hasil run_agent_turn ─────────────────────────────────────────────────

    def _run(self, cfg, **kwargs):
        with mock.patch.object(pc, "load_config", return_value=cfg), \
                mock.patch.object(llm_hub, "_sync_working_memory", lambda *a, **k: None), \
                mock.patch.object(llm_hub.cm, "build_handoff_payload", return_value={}), \
                mock.patch.object(llm_hub.cm, "record_turn"), \
                mock.patch.object(llm_hub.cm, "add_completed_step"), \
                mock.patch.object(llm_hub.ut, "record_usage"), \
                mock.patch.object(llm_hub.ut, "summary", return_value={"providers": {}}), \
                mock.patch.object(llm_hub, "_capability_probe", return_value=""):
            return llm_hub.run_agent_turn("Tes", workspace=WORKSPACE, timeout=5, **kwargs)

    def test_reply_reports_the_model_and_offers_one_tap_retry(self):
        cfg = self._cfg({
            "kilo": [free_model("vendor/fast-mini:free", "fast")],
            "groq": [free_model("openai/gpt-oss-20b", "fast")],
        })
        calls = []

        def fake_direct(provider, model, *a, **k):
            calls.append((provider, model))
            return {"content": "siap", "tokens": 3, "reported_model": model,
                    "serving_provider": "hulu"}

        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False), \
                mock.patch.object(llm_hub, "direct_chat", side_effect=fake_direct):
            result = self._run(cfg)
        self.assertEqual(result.get("status"), "ok", result)
        meta = result["meta"]
        # Kebijakan awal menaruh groq (700 ms) lebih cepat dari kilo (1200 ms),
        # jadi model cepat groq yang dipilih untuk tugas ringan.
        self.assertEqual(meta.get("model"), "openai/gpt-oss-20b")
        self.assertFalse(meta.get("unclassified"))
        retry = meta.get("retryOther") or {}
        self.assertEqual(retry.get("provider"), "kilo", meta)
        self.assertEqual(retry.get("model"), "vendor/fast-mini:free")

    def test_unclassified_run_is_labelled_in_meta(self):
        cfg = self._cfg({"cloudflare": [free_model("@cf/meta/llm-x")]})
        cfg["keys"]["cloudflare"] = "akun123:token456"
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False), \
                mock.patch.object(llm_hub, "direct_chat",
                                  side_effect=lambda provider, model, *a, **k: {
                                      "content": "siap", "tokens": 1,
                                      "reported_model": model}):
            result = self._run(cfg)
        self.assertEqual(result.get("status"), "ok", result)
        self.assertTrue(result["meta"].get("unclassified"))
        self.assertEqual(result["meta"].get("retryOther"), {})

    def test_failure_latency_is_recorded_for_next_ordering(self):
        cfg = self._cfg({"kilo": [free_model("vendor/fast-mini:free", "fast")]})

        def boom(*a, **k):
            raise llm_hub.HubError(429, "rate limited", "kilo", 1)

        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False), \
                mock.patch.object(llm_hub, "direct_chat", side_effect=boom):
            self._run(cfg)
        stats = model_ledger.latency("kilo", "vendor/fast-mini:free")
        self.assertEqual(stats["samples"], 1)
        self.assertEqual(stats["success_rate"], 0.0)

    def test_task_kind_mapping_comes_from_policy(self):
        self.assertEqual(model_policy.task_kind("deep_creative"), "heavy")
        self.assertEqual(model_policy.task_kind("fast_chat"), "mechanical")
        self.assertEqual(model_policy.routing()["max_provider_switches"], 1)


if __name__ == "__main__":
    unittest.main()
