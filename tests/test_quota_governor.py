"""Tes quota governor: satu pintu untuk semua panggilan LLM.

Mencakup kebijakan gagal (cadangan beda provider, maksimal 3 panggilan,
401/404 tidak pindah), pacing AIMD yang menunggu bukan gagal, circuit breaker
persisten, mode aman badai, pilihan manual yang tidak pindah, sakelar
"Pindah otomatis saat gagal", dan pemeriksaan statis bahwa tidak ada panggilan
LLM di luar gerbang.
"""

import os
import re
import sys
import tempfile
import time
import unittest
from unittest import mock

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import model_policy  # noqa: E402
from engine import quota_governor as qg  # noqa: E402


def candidate(provider, model, tier="fast"):
    return {"provider": provider, "model": model, "kind": "direct", "tier": tier,
            "model_label": model}


class GovernorTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {
            "CONTENTSTUDIO_ROOT": self.tmp.name,
            "CONTENTSTUDIO_OUT_DIR": os.path.join(self.tmp.name, "out"),
        })
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)
        qg.reset_runtime_memory()
        for provider in ("groq", "gemini", "openrouter", "nvidia"):
            self._fast_provider(provider)

    def tearDown(self):
        qg.reset_runtime_memory()
        self.env.stop()
        self.tmp.cleanup()

    def _fast_provider(self, provider, rate=60000):
        state = qg.load_state()
        row = qg._provider_state(state, provider)
        row["initial_rate_per_minute"] = rate
        row["rate_per_minute"] = rate
        row["next_allowed_at"] = 0
        row["cooldown_until"] = 0
        mc = state.get("model_cooldowns") or {}
        for k in [key for key in mc if key.startswith(f"{provider.lower()}:")]:
            mc.pop(k, None)
        qg.save_state(state)

    def _ok(self, name="ok"):
        def invoke(cand):
            invoke.seen.append(cand["provider"])
            return {"content": name, "model": cand["model"]}
        invoke.seen = []
        return invoke

    # ── kebijakan gagal ──────────────────────────────────────────────────

    def test_backup_never_on_the_same_provider(self):
        prepared = qg.prepare_candidates(
            [candidate("groq", "m1"), candidate("groq", "m2"), candidate("gemini", "m3")],
            "deep_creative",
        )
        self.assertEqual([c["provider"] for c in prepared], ["groq", "gemini"])

    def test_failure_switches_to_different_provider_only(self):
        calls = []

        def invoke(cand):
            calls.append(cand["provider"])
            if cand["provider"] == "groq":
                raise qg.GovernorError(429, "rate limit", "groq")
            return {"content": "aman", "model": cand["model"]}

        outcome = qg.run(qg.prepare_candidates(
            [candidate("groq", "m1"), candidate("groq", "m2"), candidate("gemini", "m3")],
            "deep_creative"), invoke, task_type="deep_creative")
        self.assertEqual(calls, ["groq", "gemini"])
        self.assertEqual(outcome["switched_from"], "groq")
        self.assertEqual(outcome["result"]["content"], "aman")

    def test_total_calls_never_exceed_three(self):
        calls = []

        def invoke(cand):
            calls.append(cand["provider"])
            raise qg.GovernorError(503, "down", cand["provider"])

        candidates = [candidate("groq", "m1"), candidate("gemini", "m2"),
                      candidate("openrouter", "m3"), candidate("nvidia", "m4")]
        with self.assertRaises(qg.GovernorError):
            qg.run(candidates, invoke, task_type="fast_chat")
        self.assertLessEqual(len(calls), model_policy.max_calls_per_request())
        self.assertLessEqual(len(calls), 3)

    def test_401_does_not_switch_nor_queue(self):
        calls = []

        def invoke(cand):
            calls.append(cand["provider"])
            raise qg.GovernorError(401, "API Key tidak valid", cand["provider"])

        with self.assertRaises(qg.GovernorError) as ctx:
            qg.run([candidate("groq", "m1"), candidate("gemini", "m2")], invoke,
                   task_type="fast_chat")
        self.assertEqual(calls, ["groq"])
        self.assertEqual(ctx.exception.status, 401)
        self.assertIn("API Key", str(ctx.exception))

    def test_404_does_not_switch(self):
        calls = []

        def invoke(cand):
            calls.append(cand["provider"])
            raise qg.GovernorError(404, "model tidak ada", cand["provider"])

        with self.assertRaises(qg.GovernorError):
            qg.run([candidate("groq", "m1"), candidate("gemini", "m2")], invoke,
                   task_type="fast_chat")
        self.assertEqual(len(calls), 1)

    def test_network_error_is_delayed_not_counted(self):
        def invoke(cand):
            raise ConnectionError("jaringan putus")

        with self.assertRaises(qg.GovernorBusy) as ctx:
            qg.run([candidate("groq", "m1")], invoke, task_type="fast_chat")
        self.assertGreater(ctx.exception.wait_seconds, 0)
        state = qg.load_state()
        self.assertEqual(int(qg._provider_state(state, "groq").get("failures") or 0), 0)
        self.assertEqual(qg.cooldown_remaining("groq"), 0)

    # ── pacing & circuit breaker ─────────────────────────────────────────

    def test_rate_halves_on_429_and_wait_honours_retry_after(self):
        self._fast_provider("groq", rate=20)

        def invoke(cand):
            raise qg.GovernorError(429, "rate limit", "groq", retry_after=30)

        with self.assertRaises(qg.GovernorError):
            qg.run([candidate("groq", "m1")], invoke, task_type="fast_chat",
                   allow_fallback=False)
        state = qg.load_state()
        row = qg._provider_state(state, "groq")
        self.assertEqual(row["rate_per_minute"], 10)
        self.assertGreater(qg.cooldown_remaining("groq"), 20)

    def test_request_waits_instead_of_failing_when_over_rate(self):
        self._fast_provider("groq", rate=60)
        state = qg.load_state()
        row = qg._provider_state(state, "groq")
        row["next_allowed_at"] = time.time() + 0.7
        qg.save_state(state)

        invoke = self._ok()
        started = time.time()
        outcome = qg.run([candidate("groq", "m1")], invoke, task_type="fast_chat")
        elapsed = time.time() - started
        self.assertEqual(invoke.seen, ["groq"])
        self.assertGreaterEqual(elapsed, 0.5)
        self.assertGreaterEqual(outcome["waited_seconds"], 0.5)

    def test_cooldown_persists_after_restart(self):
        def invoke(cand):
            raise qg.GovernorError(503, "down", cand["provider"])

        with self.assertRaises(qg.GovernorError):
            qg.run([candidate("groq", "m1")], invoke, task_type="fast_chat",
                   allow_fallback=False)
        before = qg.cooldown_remaining("groq")
        self.assertGreater(before, 0)
        # "Restart": hanya cache proses yang dibersihkan, berkas state tetap.
        qg.reset_runtime_memory()
        self.assertGreater(qg.cooldown_remaining("groq"), 0)
        self.assertFalse(qg.is_available("groq"))

    def test_storm_triggers_safe_mode(self):
        policy = model_policy.storm_policy()
        def invoke(cand):
            raise qg.GovernorError(503, "down", cand["provider"])

        for _ in range(policy["failure_threshold"]):
            # Tiap percobaan dari permintaan berbeda: cooldown provider tunggal
            # dibersihkan agar penghitung badai yang diuji, bukan cooldown-nya.
            self._fast_provider("groq")
            with self.assertRaises(qg.GovernorError):
                qg.run([candidate("groq", "m1")], invoke, task_type="fast_chat",
                       allow_fallback=False)
        self.assertTrue(qg.storm_paused())
        with self.assertRaises(qg.GovernorBusy):
            qg.run([candidate("groq", "m1")], self._ok(), task_type="fast_chat")
        events = qg.load_state()["storm"]["events"]
        self.assertTrue(events)
        self.assertEqual(events[-1]["reason"], "badai kegagalan")

    # ── manual & sakelar ─────────────────────────────────────────────────

    def test_manual_selection_never_switches_provider(self):
        calls = []

        def invoke(cand):
            calls.append(cand["provider"])
            raise qg.GovernorError(429, "rate limit", cand["provider"])

        with self.assertRaises(qg.GovernorError):
            qg.run([candidate("groq", "m1"), candidate("gemini", "m2")], invoke,
                   task_type="fast_chat", manual=True)
        self.assertEqual(len(calls), 1)

    def test_switch_off_disables_backup(self):
        calls = []

        def invoke(cand):
            calls.append(cand["provider"])
            raise qg.GovernorError(503, "down", cand["provider"])

        with self.assertRaises(qg.GovernorError):
            qg.run([candidate("groq", "m1"), candidate("gemini", "m2")], invoke,
                   task_type="fast_chat", allow_fallback=False)
        self.assertEqual(len(calls), 1)

    def test_old_dual_switches_are_gone(self):
        # Dua sakelar lama diganti satu sakelar per proyek: "Auto gratis".
        from engine import project_prefs
        from engine import provider_config as pc

        cfg = pc.default_config()
        self.assertNotIn("auto_switch_on_failure", cfg)
        self.assertNotIn("auto_fallback", cfg)
        self.assertTrue(project_prefs.options("")["auto_free"])
        self.assertEqual(project_prefs.options("")["thinking"], "auto")

    # ── satu pintu ───────────────────────────────────────────────────────

    def test_gate_applies_limits_for_legacy_router(self):
        with qg.gate("legacy_router", task_type="deep_creative") as ticket:
            self.assertEqual(ticket["provider"], "legacy_router")
        state = qg.load_state()
        self.assertGreaterEqual(int(state["minute"]["count"]), 1)


class GatewayStaticTest(unittest.TestCase):
    """Gagal bila ada panggilan LLM di luar gerbang."""

    PROVIDER_PATTERNS = (
        "chat/completions",
        "generativelanguage.googleapis.com/v1beta/models",
        "integrate.api.nvidia.com",
        "api.openai.com",
    )
    CLI_PATTERNS = ("shutil.which(\"antigravity\")", "shutil.which(\"cline\")")

    # Pengecualian eksplisit dengan alasan. Berkas di luar daftar ini tidak
    # boleh memuat URL chat provider atau spawn CLI agen.
    ALLOWED = {
        "engine/llm_hub.py": "transport HTTP/CLI; dipanggil hanya lewat quota_governor.run",
        "engine/router.py": "router multi-key; seluruh entri dibungkus quota_governor.gate",
        "engine/provider_config.py": "endpoint /models & verifikasi kunci, bukan panggilan LLM",
        "engine/usage_tracker.py": "baca katalog model & header kuota, bukan panggilan LLM",
        "engine/model_discovery.py": "endpoint /models, bukan panggilan LLM",
        "engine/inspect.py": "transkripsi audio Groq, bukan chat LLM",
        "engine/assets/generate_worker.py": "generasi gambar, bukan chat LLM",
        "engine/assets/clip_worker.py": "pencarian media, bukan chat LLM",
        "engine/assets/stock_worker.py": "pencarian media, bukan chat LLM",
    }

    def _engine_files(self):
        paths = []
        for root, dirs, files in os.walk(os.path.join(ROOT_DIR, "engine")):
            dirs[:] = [d for d in dirs if d != "__pycache__"]
            for name in files:
                if name.endswith(".py"):
                    paths.append(os.path.join(root, name))
        return paths

    def test_no_llm_call_outside_gateway(self):
        offenders = []
        for path in self._engine_files():
            rel = os.path.relpath(path, ROOT_DIR).replace(os.sep, "/")
            with open(path, encoding="utf-8") as handle:
                source = handle.read()
            hits = [p for p in self.PROVIDER_PATTERNS if p in source]
            hits += [p for p in self.CLI_PATTERNS if p in source]
            if not hits:
                continue
            if rel in self.ALLOWED:
                self.assertTrue(self.ALLOWED[rel].strip(), rel)
                continue
            if "quota_governor" in source:
                continue
            offenders.append((rel, hits))
        self.assertEqual(offenders, [])

    def test_llm_hub_uses_single_gate(self):
        with open(os.path.join(ROOT_DIR, "engine", "llm_hub.py"), encoding="utf-8") as handle:
            source = handle.read()
        self.assertIn("quota_governor as qg", source)
        self.assertIn("qg.run(", source)

    def test_router_entries_are_gated(self):
        with open(os.path.join(ROOT_DIR, "engine", "router.py"), encoding="utf-8") as handle:
            source = handle.read()
        self.assertGreaterEqual(len(re.findall(r"_qg\.gate\(", source)), 2)


if __name__ == "__main__":
    unittest.main()
