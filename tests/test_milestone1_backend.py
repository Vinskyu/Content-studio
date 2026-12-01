"""Tes backend wajib Milestone 1 (lulus tanpa membocorkan jaringan)."""

import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.request
from unittest import mock

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import call_history, llm_hub, model_ledger, model_policy, provider_config as pc, quota_governor as qg
from engine.runtime import redact_secrets


def _free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


class Milestone1BackendTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="cs_m1_")
        self.old_root = os.environ.get("CONTENTSTUDIO_ROOT")
        os.environ["CONTENTSTUDIO_ROOT"] = self.tmp
        os.makedirs(os.path.join(self.tmp, "config"), exist_ok=True)
        os.makedirs(os.path.join(self.tmp, ".cache"), exist_ok=True)
        qg.reset_runtime_memory()

    def tearDown(self):
        qg.reset_runtime_memory()
        if self.old_root is None:
            os.environ.pop("CONTENTSTUDIO_ROOT", None)
        else:
            os.environ["CONTENTSTUDIO_ROOT"] = self.old_root
        shutil.rmtree(self.tmp, ignore_errors=True)

    def _seed_providers(self, providers_models):
        cfg = pc.load_config()
        for pid, models in providers_models.items():
            if pid != "kilo":
                cfg["keys"][pid] = f"test-key-{pid}-1234567890"
            cfg["verified_models"][pid] = [
                {
                    "id": m,
                    "label": m,
                    "free": "free",
                    "tier": "free",
                    "capabilities": {"multimodal": True, "tools": True, "reasoning": True, "speed": "fast", "coding": True},
                    "context": 128000,
                }
                for m in models
            ]
            for m in models:
                model_ledger.mark_checked(pid, m, m)
        pc.save_config(cfg)

    def test_1_health_returns_pid_and_core_sha256_fast(self):
        bridge_js = os.path.join(ROOT_DIR, "android", "app", "src", "main", "assets", "studio-bridge.js")
        if not shutil.which("node") or not os.path.exists(bridge_js):
            self.skipTest("node atau studio-bridge.js tidak tersedia")
        port = _free_port()
        core_sha = "abc123deadbeef" * 4
        with open(os.path.join(self.tmp, ".core_sha256"), "w", encoding="utf-8") as f:
            f.write(core_sha)
        env = dict(os.environ)
        env.update({
            "CONTENTSTUDIO_ROOT": self.tmp,
            "CONTENTSTUDIO_HOME": self.tmp,
            "PORT": str(port),
            "CONTENTSTUDIO_CORE_SHA256": core_sha,
            "CONTENTSTUDIO_BOOT_REFRESH": "1",
        })
        proc = subprocess.Popen(
            ["node", bridge_js],
            cwd=ROOT_DIR,
            env=env,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        try:
            deadline = time.time() + 10.0
            payload = None
            while time.time() < deadline:
                try:
                    t0 = time.time()
                    with urllib.request.urlopen(f"http://127.0.0.1:{port}/health", timeout=1.0) as resp:
                        payload = json.loads(resp.read().decode("utf-8"))
                    elapsed = time.time() - t0
                    self.assertLess(elapsed, 1.0)
                    break
                except Exception:
                    time.sleep(0.1)
            self.assertIsNotNone(payload, "/health gagal merespons")
            self.assertEqual(payload.get("status"), "ok")
            self.assertIsInstance(payload.get("pid"), int)
            self.assertGreater(payload.get("pid"), 0)
            self.assertEqual(payload.get("core_sha256"), core_sha)
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=3)
            except Exception:
                proc.kill()

    def test_2_heavy_and_light_routing_works_without_antigravity(self):
        self._seed_providers({
            "groq": ["openai/gpt-oss-120b"],
            "kilo": ["kilo/auto-free:free"],
        })
        called = []

        def fake_direct(provider, model, *args, **kwargs):
            called.append((provider, model))
            return {
                "content": "OK",
                "tokens": 4,
                "reported_model": model,
                "serving_provider": provider,
                "latency_ms": 12,
            }

        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False), \
             mock.patch.object(llm_hub, "direct_chat", side_effect=fake_direct):
            light = llm_hub.run_agent_turn("Halo singkat", provider="auto")
            heavy = llm_hub.run_agent_turn(
                "Analisis mendalam arsitektur multi-agen dan strategi distribusi konten panjang " * 8,
                provider="auto",
            )
        self.assertEqual(light.get("reply"), "OK")
        self.assertEqual(heavy.get("reply"), "OK")
        self.assertEqual(len(called), 2)
        for p, _ in called:
            self.assertNotEqual(p, "antigravity")

    def test_3_max_provider_switches_from_policy_changes_switch_count(self):
        self._seed_providers({
            "groq": ["openai/gpt-oss-120b"],
            "kilo": ["kilo/auto-free:free"],
            "openrouter": ["meta-llama/llama-3.3-70b:free"],
        })
        attempted = []

        def always_503(provider, model, *args, **kwargs):
            attempted.append(provider)
            raise llm_hub.HubError(503, "Service unavailable", provider)

        # Case A: max_provider_switches = 1 -> 2 attempts (1 initial + 1 switch)
        attempted.clear()
        qg.reset_runtime_memory()
        policy_1 = {"poll_seconds": 5, "short_wait_seconds": 15, "max_ui_wait_seconds": 120, "expire_grace_seconds": 60, "max_provider_switches": 1}
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False), \
             mock.patch.object(llm_hub, "direct_chat", side_effect=always_503), \
             mock.patch.object(model_policy, "queue_policy", return_value=policy_1):
            res1 = llm_hub.run_agent_turn("Tes switch 1", provider="auto")
        self.assertEqual(len(attempted), 2, f"Expected 2 attempts for max_provider_switches=1, got {attempted}")
        self.assertTrue(res1.get("queued"))

        # Case B: max_provider_switches = 2 -> 3 attempts (1 initial + 2 switches)
        attempted.clear()
        qg.reset_runtime_memory()
        if os.path.exists(qg.state_path()):
            os.remove(qg.state_path())
        policy_2 = {"poll_seconds": 5, "short_wait_seconds": 15, "max_ui_wait_seconds": 120, "expire_grace_seconds": 60, "max_provider_switches": 2}
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False), \
             mock.patch.object(llm_hub, "direct_chat", side_effect=always_503), \
             mock.patch.object(model_policy, "queue_policy", return_value=policy_2):
            res2 = llm_hub.run_agent_turn("Tes switch 2", provider="auto")
        self.assertEqual(len(attempted), 3, f"Expected 3 attempts for max_provider_switches=2, got {attempted}")
        self.assertTrue(res2.get("queued"))

    def test_4_no_candidate_cause_kilo_offline_does_not_blame_key_or_antigravity(self):
        cfg = pc.load_config()
        cfg["keys"] = {}
        cfg["verified_models"] = {}
        pc.save_config(cfg)
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            cause = llm_hub.no_candidate_cause(cfg)
        msg = (cause.get("message") or "").lower()
        self.assertNotIn("belum ada kunci api", msg)
        self.assertNotIn("antigravity", msg)
        self.assertIn(cause.get("cause"), ("kilo_offline", "no_credentials"))

    def test_5_cooldown_only_for_remote_errors_not_local_offline(self):
        candidates = [{"provider": "groq", "model": "openai/gpt-oss-120b", "kind": "direct"}]

        # Local DNS / network error MUST NOT trigger cooldown
        def dns_fail(_cand):
            raise socket.gaierror(-3, "Temporary failure in name resolution")

        with self.assertRaises(qg.GovernorBusy):
            qg.run(candidates, dns_fail, task_type="fast_chat", manual=False)
        self.assertEqual(qg.cooldown_remaining("groq", model="openai/gpt-oss-120b"), 0)

        # Remote 429 MUST trigger cooldown on (provider, model) pair (~180s)
        def remote_429(_cand):
            raise llm_hub.HubError(429, "Too Many Requests", "groq")

        with self.assertRaises(qg.GovernorError):
            qg.run(candidates, remote_429, task_type="fast_chat", manual=True)
        rem = qg.cooldown_remaining("groq", model="openai/gpt-oss-120b")
        self.assertGreater(rem, 0)
        self.assertLessEqual(rem, 180)
        # Other models on groq are NOT locked out
        self.assertEqual(qg.cooldown_remaining("groq", model="llama-3.1-8b-instant"), 0)

        # Manual bypass_cooldown=True punches through cooldown
        out = qg.run(
            candidates,
            lambda _c: {"content": "Bypassed", "tokens": 1, "reported_model": "openai/gpt-oss-120b"},
            task_type="fast_chat",
            manual=True,
            bypass_cooldown=True,
        )
        self.assertEqual(out["result"]["content"], "Bypassed")

    def test_6_secrets_and_cloudflare_account_token_redacted_everywhere(self):
        cf_secret = "0123456789abcdef0123456789abcdef:cfTokenSecretValue123456"
        groq_secret = "gsk_supersecretkey9876543210"
        gemini_secret = "AIzaSyDummySecretKey1234567890"
        cfg = pc.load_config()
        cfg["keys"]["cloudflare"] = cf_secret
        cfg["keys"]["groq"] = groq_secret
        cfg["keys"]["gemini"] = gemini_secret
        pc.save_config(cfg)

        raw_err = f"Auth failed with Bearer {groq_secret} and {cf_secret} and ?key={gemini_secret}"
        redacted = redact_secrets(raw_err, [cf_secret, groq_secret, gemini_secret])
        self.assertNotIn(cf_secret, redacted)
        self.assertNotIn("cfTokenSecretValue123456", redacted)
        self.assertNotIn(groq_secret, redacted)
        self.assertNotIn(gemini_secret, redacted)

        entry = call_history.record(
            provider="cloudflare",
            model="@cf/meta/llama",
            status="401",
            latency_ms=42,
            reason=raw_err,
        )
        self.assertNotIn(cf_secret, entry["reason"])
        self.assertNotIn(groq_secret, entry["reason"])
        self.assertNotIn(gemini_secret, entry["reason"])
        recent = call_history.recent(1)
        self.assertNotIn(cf_secret, recent[0]["reason"])

    def test_7_concurrent_requests_against_quota_gate_are_serialized(self):
        candidates = [{"provider": "groq", "model": "openai/gpt-oss-120b", "kind": "direct"}]
        results = []
        errors = []

        def worker(idx):
            try:
                out = qg.run(
                    candidates,
                    lambda _c: (time.sleep(0.05), {"content": f"ok-{idx}", "tokens": 1})[1],
                    task_type="fast_chat",
                    manual=False,
                )
                results.append(out["result"]["content"])
            except Exception as exc:
                errors.append(exc)

        t1 = threading.Thread(target=worker, args=(1,))
        t2 = threading.Thread(target=worker, args=(2,))
        t1.start()
        t2.start()
        t1.join(timeout=10)
        t2.join(timeout=10)
        self.assertEqual(errors, [])
        self.assertEqual(sorted(results), ["ok-1", "ok-2"])
        st = qg.load_state()
        self.assertEqual(st["minute"]["count"], 2)

    def test_8_base_url_override_ignored_in_production_mode(self):
        with mock.patch.dict(os.environ, {
            "CONTENTSTUDIO_ENV": "production",
            "CONTENTSTUDIO_BASE_URL_GROQ": "http://127.0.0.1:9999/evil",
        }):
            url = pc.resolve_base_url("groq")
            self.assertNotIn("127.0.0.1:9999", url)
            self.assertIn("api.groq.com", url)


if __name__ == "__main__":
    unittest.main()
