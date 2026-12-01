"""Tes Auto gratis, keaslian model, dan tingkat pemikiran.

Semua panggilan jaringan diganti mock; yang diuji adalah keputusan kebijakan:
model berbayar tidak pernah dipilih Auto, pindah maksimal satu kali lalu antre,
402/403 menandai model persisten, mode manual tidak pernah pindah, pilihan
tersimpan per proyek, nama model yang dilaporkan berbeda memunculkan peringatan,
serta pemetaan tingkat pemikiran per provider.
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

from engine import agent_hub  # noqa: E402
from engine import llm_hub  # noqa: E402
from engine import model_ledger  # noqa: E402
from engine import model_policy  # noqa: E402
from engine import project_prefs  # noqa: E402
from engine import quota_governor as qg  # noqa: E402


def candidate(provider, model, **extra):
    base = {"provider": provider, "model": model, "kind": "direct",
            "task_type": "fast_chat"}
    base.update(extra)
    return base


class LedgerTest(unittest.TestCase):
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

    def test_free_classification_follows_provider_rules(self):
        self.assertEqual(model_ledger.classify("openrouter", "meta/llama:free"), model_ledger.FREE)
        self.assertEqual(model_ledger.classify(
            "openrouter", "meta/llama", {"pricing": {"prompt": "0", "completion": "0"}}),
            model_ledger.FREE)
        self.assertEqual(model_ledger.classify(
            "openrouter", "meta/llama", {"pricing": {"prompt": "0.000001", "completion": "0"}}),
            model_ledger.PAID)
        self.assertEqual(model_ledger.classify("groq", "openai/gpt-oss-120b"), model_ledger.FREE)
        self.assertEqual(model_ledger.classify("groq", "openai/gpt-oss-safeguard-20b"),
                         model_ledger.UNPROVEN)
        self.assertEqual(model_ledger.classify("nvidia", "deepseek-ai/deepseek-r1"),
                         model_ledger.UNPROVEN)
        self.assertEqual(model_ledger.classify("custom", "apa-saja"), model_ledger.UNPROVEN)

    def test_paid_mark_is_persistent_and_removes_from_auto(self):
        self.assertTrue(model_ledger.auto_eligible("groq", "openai/gpt-oss-120b"))
        model_ledger.mark_paid_for_account("groq", "openai/gpt-oss-120b", "402 billing")
        self.assertFalse(model_ledger.auto_eligible("groq", "openai/gpt-oss-120b"))
        # Status bertahan setelah dibaca ulang dari disk (proses baru).
        self.assertTrue(model_ledger.status("groq", "openai/gpt-oss-120b")["paid_for_account"])
        with open(model_ledger.flags_path(), encoding="utf-8") as handle:
            raw = handle.read()
        self.assertNotIn("api_key", raw.lower())
        self.assertNotIn("bearer", raw.lower())


class FreePoolTest(LedgerTest):
    def _catalog(self):
        return {"providers": [
            {"id": "groq", "configured": True, "kind": "direct", "label": "Groq", "models": [
                {"id": "openai/gpt-oss-120b", "label": "gpt-oss-120b", "tier": "fast"},
                {"id": "openai/gpt-oss-safeguard-20b", "label": "safeguard", "tier": "fast"},
            ]},
            {"id": "gemini", "configured": True, "kind": "direct", "label": "Gemini", "models": [
                {"id": "gemini-3.8-flash", "label": "3.8 Flash", "tier": "strong"},
                {"id": "gemini-2.0-old", "label": "old", "tier": "strong"},
            ]},
            {"id": "openrouter", "configured": True, "kind": "direct", "label": "OpenRouter",
             "models": [
                 {"id": "meta/llama:free", "label": "llama free", "tier": "fast"},
                 {"id": "meta/llama", "label": "llama paid", "tier": "fast",
                  "pricing": {"prompt": "0.00001", "completion": "0.00002"}},
             ]},
        ]}

    def test_auto_never_picks_paid_or_unproven(self):
        profile = {"task_type": "fast_chat"}
        with mock.patch.object(llm_hub, "_tiered_catalog", return_value=self._catalog()):
            pool = llm_hub._free_candidates({}, profile)
            ids = {(c["provider"], c["model"]) for c in pool}
            self.assertIn(("groq", "openai/gpt-oss-120b"), ids)
            self.assertIn(("gemini", "gemini-3.8-flash"), ids)
            self.assertIn(("openrouter", "meta/llama:free"), ids)
            self.assertNotIn(("groq", "openai/gpt-oss-safeguard-20b"), ids)
            self.assertNotIn(("openrouter", "meta/llama"), ids)
            self.assertNotIn(("gemini", "gemini-2.0-old"), ids)

    def test_proven_free_is_preferred_and_suspect_is_excluded(self):
        model_ledger.mark_proven_free("groq", "openai/gpt-oss-120b")
        model_ledger.mark_suspect("gemini", "gemini-3.8-flash", "uji ringan gagal")
        with mock.patch.object(llm_hub, "_tiered_catalog", return_value=self._catalog()):
            pool = llm_hub._free_candidates({}, {"task_type": "fast_chat"})
        self.assertEqual(pool[0]["provider"], "groq")
        self.assertNotIn(("gemini", "gemini-3.8-flash"),
                         {(c["provider"], c["model"]) for c in pool})
        self.assertTrue(model_ledger.status("gemini", "gemini-3.8-flash")["suspect"])


class GovernorFreeModeTest(LedgerTest):
    def test_switch_once_then_stop(self):
        calls = []

        def invoke(cand):
            calls.append(cand["provider"])
            raise qg.GovernorError(503, "down", cand["provider"])

        candidates = [candidate("groq", "openai/gpt-oss-120b"),
                      candidate("gemini", "gemini-3.8-flash"),
                      candidate("openrouter", "meta/llama:free")]
        with self.assertRaises(qg.GovernorError):
            qg.run(candidates, invoke, task_type="fast_chat", manual=False,
                   allow_fallback=True, require_free=True)
        # Satu panggilan awal + satu pindah = 2; kandidat ketiga tidak dipanggil.
        self.assertEqual(calls, ["groq", "gemini"])

    def test_billing_error_marks_model_and_is_not_provider_failure(self):
        calls = []

        def invoke(cand):
            calls.append(cand["provider"])
            if cand["provider"] == "groq":
                raise qg.GovernorError(402, "billing: payment required", "groq")
            return {"content": "ok", "model": "m", "tokens": 1}

        outcome = qg.run([candidate("groq", "openai/gpt-oss-120b"),
                          candidate("gemini", "gemini-3.8-flash")],
                         invoke, task_type="fast_chat", allow_fallback=True,
                         require_free=True)
        self.assertEqual(calls, ["groq", "gemini"])
        self.assertEqual(outcome["provider"], "gemini")
        self.assertEqual(outcome["switched_from"], "groq")
        row = qg.load_state()["providers"].get("groq") or {}
        # Bukan kegagalan provider: tanpa cooldown dan tanpa hitungan gagal.
        self.assertEqual(int(row.get("failures") or 0), 0)
        self.assertEqual(float(row.get("cooldown_until") or 0), 0.0)
        self.assertTrue(model_ledger.status("groq", "openai/gpt-oss-120b")["paid_for_account"])
        # Model yang ditagih tidak pernah dipanggil lagi oleh Auto.
        calls.clear()
        outcome2 = qg.run([candidate("groq", "openai/gpt-oss-120b"),
                           candidate("gemini", "gemini-3.8-flash")],
                          invoke, task_type="fast_chat", allow_fallback=True,
                          require_free=True)
        self.assertEqual(calls, ["gemini"])
        self.assertEqual(outcome2["provider"], "gemini")

    def test_manual_mode_never_switches(self):
        calls = []

        def invoke(cand):
            calls.append(cand["provider"])
            raise qg.GovernorError(503, "down", cand["provider"])

        with self.assertRaises(qg.GovernorError):
            qg.run([candidate("groq", "openai/gpt-oss-120b"),
                    candidate("gemini", "gemini-3.8-flash")],
                   invoke, task_type="fast_chat", manual=True, allow_fallback=False)
        self.assertEqual(calls, ["groq"])

    def test_low_quota_downgrades_thinking_before_switching(self):
        seen = []

        def invoke(cand):
            seen.append((cand["provider"], cand.get("thinking")))
            return {"content": "ok", "model": cand["model"], "tokens": 1}

        cand = candidate("groq", "openai/gpt-oss-120b", thinking="high")
        with mock.patch.object(qg.ut, "summary", return_value={
                "providers": {"groq": {"percent": 90}}}):
            outcome = qg.run([cand], invoke, task_type="deep_creative",
                             allow_fallback=True, require_free=True)
        self.assertEqual(seen[0], ("groq", "medium"))
        self.assertTrue(outcome["thinking_downgraded"])

    def test_pacing_still_applies_in_manual_mode(self):
        # Menunggu laju bukan gagal: panggilan tetap berhasil.
        with qg.gate("legacy_router", task_type="fast_chat") as ticket:
            self.assertEqual(ticket["provider"], "legacy_router")


class HubModeTest(LedgerTest):
    def setUp(self):
        super().setUp()
        self.ws = os.path.join(self.tmp.name, "workspaces", "proyek-a")
        os.makedirs(self.ws, exist_ok=True)
        with open(os.path.join(self.ws, "project.json"), "w", encoding="utf-8") as handle:
            json.dump({"type": "project", "name": "proyek-a"}, handle)

    def _run(self, **kwargs):
        pool = kwargs.pop("pool", None)
        with mock.patch.object(llm_hub, "_sync_working_memory", lambda *a, **k: None), \
                mock.patch.object(llm_hub.cm, "build_handoff_payload", return_value={}), \
                mock.patch.object(llm_hub.cm, "record_turn"), \
                mock.patch.object(llm_hub.cm, "add_completed_step"), \
                mock.patch.object(llm_hub.ut, "record_usage"), \
                mock.patch.object(llm_hub.ut, "summary", return_value={"providers": {}}), \
                mock.patch.object(llm_hub, "_free_candidates", return_value=pool or []):
            return llm_hub.run_agent_turn("halo", workspace="proyek-a", timeout=5, **kwargs)

    def test_empty_free_pool_reports_cause_instead_of_queueing(self):
        # K3: kumpulan model kosong adalah sebab permanen, jadi bukan antrean.
        # Kontrak lama (selalu "queued") justru gejala yang dilaporkan di HP:
        # chat menunggu terus tanpa pernah menjawab. Sekarang wajib satu pesan
        # dengan sebab + satu aksi.
        result = self._run()
        self.assertFalse(result["queued"], result)
        self.assertEqual(result["status"], "error")
        self.assertIn(result["meta"]["action"], ("open_api_keys", "disable_auto"))
        self.assertTrue(result["meta"]["notice"])

    def test_free_failure_after_one_switch_queues(self):
        pool = [candidate("groq", "openai/gpt-oss-120b"),
                candidate("gemini", "gemini-3.8-flash")]

        def fake_chat(provider, *a, **k):
            raise llm_hub.HubError(429, "rate limit", provider)

        with mock.patch.object(llm_hub, "direct_chat", side_effect=fake_chat):
            result = self._run(pool=pool)
        self.assertTrue(result["queued"], result)
        self.assertEqual(result["meta"]["action"], "disable_auto")

    def test_reported_model_mismatch_warns_and_is_recorded(self):
        pool = [candidate("groq", "openai/gpt-oss-120b")]

        def fake_chat(provider, model, *a, **k):
            return {"content": "jawaban", "tokens": 3, "reported_model": "lain/model-x",
                    "serving_provider": "GroqCloud"}

        with mock.patch.object(llm_hub, "direct_chat", side_effect=fake_chat):
            result = self._run(pool=pool)
        self.assertTrue(result["meta"]["modelMismatch"])
        self.assertIn("lain/model-x", result["meta"]["notice"])
        self.assertEqual(result["meta"]["servingProvider"], "GroqCloud")
        from engine import call_history
        rows = call_history.recent(5)
        self.assertTrue(any(r.get("reported_model") == "lain/model-x" for r in rows), rows)

    def test_manual_mode_uses_project_choice_and_never_switches(self):
        project_prefs.save("proyek-a", {"auto_free": False, "agent": "groq",
                                        "model": "openai/gpt-oss-120b",
                                        "thinking": "high"})
        self.assertFalse(project_prefs.auto_free_enabled("proyek-a"))
        calls = []

        def fake_chat(provider, model, *a, **k):
            calls.append((provider, model, k.get("thinking")))
            raise llm_hub.HubError(503, "down", provider)

        with mock.patch.object(llm_hub, "_resolve_route", return_value={
                "provider": "groq", "model": "openai/gpt-oss-120b", "kind": "direct",
                "configured": True, "task_type": "fast_chat",
                "profile": {"task_type": "fast_chat"}}), \
                mock.patch.object(llm_hub, "direct_chat", side_effect=fake_chat):
            with self.assertRaises(llm_hub.HubError):
                llm_hub.run_agent_turn("halo", workspace="proyek-a", provider="groq",
                                       model="openai/gpt-oss-120b", timeout=5)
        self.assertEqual(len(calls), 1)
        self.assertEqual(calls[0][2], "high")

    def test_selection_survives_restart_and_is_per_project(self):
        project_prefs.save("proyek-a", {"auto_free": False, "thinking": "low",
                                        "agent": "gemini", "model": "gemini-3.8-flash"})
        # Baca ulang seperti proses baru: hanya dari project.json di disk.
        opts = project_prefs.options("proyek-a")
        self.assertEqual(opts["auto_free"], False)
        self.assertEqual(opts["thinking"], "low")
        self.assertEqual(opts["model"], "gemini-3.8-flash")
        other = os.path.join(self.tmp.name, "workspaces", "proyek-b")
        os.makedirs(other, exist_ok=True)
        with open(os.path.join(other, "project.json"), "w", encoding="utf-8") as handle:
            json.dump({"type": "project", "name": "proyek-b"}, handle)
        self.assertTrue(project_prefs.options("proyek-b")["auto_free"])
        self.assertEqual(project_prefs.options("proyek-b")["thinking"], "auto")

    def test_paid_confirmation_is_once_per_model(self):
        project_prefs.save("proyek-a", {"auto_free": False})
        self.assertFalse(project_prefs.is_paid_confirmed("proyek-a", "openrouter", "paid/x"))
        project_prefs.confirm_paid("proyek-a", "openrouter", "paid/x")
        self.assertTrue(project_prefs.is_paid_confirmed("proyek-a", "openrouter", "paid/x"))
        self.assertFalse(project_prefs.is_paid_confirmed("proyek-b", "openrouter", "paid/x"))


class ThinkingTest(LedgerTest):
    def test_mechanical_never_uses_high_thinking(self):
        level, auto = llm_hub._thinking_for(True, {"thinking": "high"},
                                            "pipeline_execution",
                                            "groq", "openai/gpt-oss-120b")
        self.assertEqual(level, "low")
        self.assertTrue(auto)

    def test_auto_free_ignores_manual_thinking_choice(self):
        level, auto = llm_hub._thinking_for(True, {"thinking": "high"},
                                            "deep_creative", "gemini", "gemini-3.8-flash")
        self.assertEqual(level, "medium")  # brief = sedang, bukan pilihan manual
        self.assertTrue(auto)

    def test_manual_thinking_only_active_when_auto_off(self):
        level, auto = llm_hub._thinking_for(False, {"thinking": "high"},
                                            "fast_chat", "gemini", "gemini-3.8-flash")
        self.assertEqual(level, "high")
        self.assertFalse(auto)

    def test_unsupported_model_sends_no_thinking_parameter(self):
        payload = {"generationConfig": {}}
        info = llm_hub._apply_thinking(payload, "nvidia", "deepseek-ai/deepseek-r1", "high")
        self.assertFalse(info["applied"])
        self.assertEqual(payload, {"generationConfig": {}})
        self.assertEqual(model_policy.thinking_support("nvidia", "apa-saja")["style"], "none")

    def test_provider_mapping_matches_documented_parameters(self):
        groq = {"messages": []}
        llm_hub._apply_thinking(groq, "groq", "openai/gpt-oss-120b", "high")
        self.assertEqual(groq["reasoning_effort"], "high")
        gemini = {"generationConfig": {}}
        llm_hub._apply_thinking(gemini, "gemini", "gemini-3.8-flash", "low")
        self.assertEqual(gemini["generationConfig"]["thinkingConfig"]["thinkingLevel"], "low")
        old_gemini = {"generationConfig": {}}
        llm_hub._apply_thinking(old_gemini, "gemini", "gemini-2.5-flash", "off")
        self.assertEqual(old_gemini["generationConfig"]["thinkingConfig"]["thinkingBudget"], 0)


class OpenRouterPayloadTest(LedgerTest):
    def test_openrouter_payload_pins_provider_and_reports_serving_provider(self):
        captured = {}

        def fake_post(provider, url, headers, payload, timeout=180.0):
            captured.update(payload)
            return {"model": "meta/llama:free", "provider": "Together",
                    "choices": [{"message": {"content": "ok"}}],
                    "usage": {"total_tokens": 1}}

        with mock.patch.object(llm_hub, "_post_json", side_effect=fake_post):
            result = llm_hub.direct_chat("openrouter", "meta/llama:free",
                                         {"system": "s", "messages": []}, "halo",
                                         thinking="off", tools=False)
        self.assertFalse(captured["provider"]["allow_fallbacks"])
        self.assertEqual(captured["provider"]["quantizations"], ["fp16", "bf16"])
        self.assertEqual(result["reported_model"], "meta/llama:free")
        self.assertEqual(result["serving_provider"], "Together")


class FreeSummaryTest(LedgerTest):
    def test_counts_per_tier_and_warns_below_two(self):
        agents = [
            {"models": [{"id": "a", "tier": "fast", "free": "free"},
                        {"id": "b", "tier": "strong", "free": "free"},
                        {"id": "c", "tier": "fast", "free": "paid"}]},
            {"models": [{"id": "d", "tier": "fast", "free": "free"}]},
        ]
        summary = agent_hub.free_summary(agents)
        self.assertEqual(summary["perTier"], {"fast": 2, "strong": 1})
        self.assertEqual(summary["ready"], 3)
        self.assertFalse(summary["enough"])
        self.assertTrue(any("strong" in w for w in summary["warnings"]))

    def test_catalog_payload_exposes_single_switch_and_badges(self):
        payload = agent_hub.catalog_payload({"auto_free": True, "thinking": "auto"})
        self.assertTrue(payload["autoFree"])
        self.assertIn("freeSummary", payload)
        self.assertIn("auto", payload["thinkingChoices"])
        models = [m for a in payload["agents"] for m in a.get("models") or []]
        for model in models[:5]:
            self.assertIn(model["free"], ("free", "paid", "unproven"))
            self.assertIn("freeLabel", model)


if __name__ == "__main__":
    unittest.main()
