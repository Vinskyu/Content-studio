"""Tes jalur chat proyek (K1-K3, K6) dengan provider palsu.

Yang diuji adalah keputusan nyata jalur `llm_hub.run_agent_turn`:

- K1: dengan hanya Antigravity siap, kumpulan kandidat Auto gratis tidak kosong
  (dulu kosong karena model "default" tidak punya tier, lalu antre selamanya).
- K2: Antigravity dipanggil lebih dulu dan menjawab tanpa antrean.
- K3: sebab permanen (belum login / belum ada kunci / model kosong) gagal dalam
  3 detik dengan satu aksi, bukan antrean; limit nyata tetap menunggu.
- K6: pesan "Tes" menghasilkan balasan dalam batas waktu; mode manual tidak
  pernah masuk antrean.
"""

import json
import os
import sys
import tempfile
import time
import unittest
from unittest import mock

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import llm_hub  # noqa: E402
from engine import project_prefs  # noqa: E402
from engine import quota_governor as qg  # noqa: E402
from engine import request_queue as rq  # noqa: E402

WORKSPACE = "ujichat"


class AgentReadyTest(unittest.TestCase):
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

    # ── pembantu ─────────────────────────────────────────────────────────

    def _run(self, **kwargs):
        with mock.patch.object(llm_hub, "_sync_working_memory", lambda *a, **k: None), \
                mock.patch.object(llm_hub.cm, "build_handoff_payload", return_value={}), \
                mock.patch.object(llm_hub.cm, "record_turn"), \
                mock.patch.object(llm_hub.cm, "add_completed_step"), \
                mock.patch.object(llm_hub.ut, "record_usage"), \
                mock.patch.object(llm_hub.ut, "summary", return_value={"providers": {}}), \
                mock.patch.object(llm_hub, "_capability_probe", return_value=""):
            return llm_hub.run_agent_turn("Tes", workspace=WORKSPACE, timeout=5, **kwargs)

    def _write_keys(self, providers, verified=None):
        cfg = {"keys": {p: "kunci-palsu" for p in providers},
               "verified_models": verified or {}}
        with open(os.path.join(self.tmp.name, "config", "providers.json"),
                  "w", encoding="utf-8") as handle:
            json.dump(cfg, handle)

    # ── K1: reproduksi akar penyebab ─────────────────────────────────────

    def test_k1_repro_antigravity_only_has_candidates(self):
        # DIAGNOSA: model CLI "default" tidak punya tier, jadi Auto gratis dulu
        # membuang Antigravity dan berakhir di antrean tanpa pernah memanggilnya.
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=True):
            pool = llm_hub._free_candidates({}, {"task_type": "fast_chat"})
        self.assertEqual([c["provider"] for c in pool], ["antigravity"], pool)
        self.assertEqual(pool[0]["tier"], "fast")

    def test_k1_antigravity_missing_is_not_a_candidate(self):
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            pool = llm_hub._free_candidates({}, {"task_type": "fast_chat"})
        self.assertEqual(pool, [])

    # ── K2: Antigravity lebih dulu ───────────────────────────────────────

    def test_k2_antigravity_answers_first(self):
        calls = []

        def fake_cli(provider, model, handoff, prompt, effort="medium", timeout=900):
            calls.append(provider)
            return {"content": "siap", "tokens": 0, "provider": provider, "model": model}

        def fake_direct(*a, **k):
            calls.append("direct")
            return {"content": "dari-direct", "tokens": 1, "reported_model": ""}

        with mock.patch.object(llm_hub, "antigravity_ready", return_value=True), \
                mock.patch.object(llm_hub, "run_cli_agent", side_effect=fake_cli), \
                mock.patch.object(llm_hub, "direct_chat", side_effect=fake_direct):
            started = time.time()
            result = self._run()
        self.assertLess(time.time() - started, 10)
        self.assertEqual(result.get("status"), "ok", result)
        self.assertFalse(result.get("queued"))
        self.assertEqual(calls, ["antigravity"])
        self.assertEqual(result.get("reply"), "siap")
        self.assertEqual(result["meta"]["provider"], "antigravity")

    # ── K3: tidak ada menunggu tanpa sebab ───────────────────────────────

    def test_k3_no_login_no_keys_fails_fast_with_action(self):
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            started = time.time()
            result = self._run()
            elapsed = time.time() - started
        self.assertLess(elapsed, 3.0, "sebab permanen tidak boleh menunggu")
        self.assertFalse(result.get("queued"))
        self.assertEqual(result.get("status"), "error")
        self.assertEqual(result.get("cause"), "no_credentials")
        meta = result.get("meta") or {}
        self.assertEqual(meta.get("action"), "open_api_keys")
        self.assertIn("API Keys", meta.get("notice", ""))
        self.assertNotIn("Antigravity", meta.get("notice", ""))
        self.assertEqual(rq.list_items([rq.WAITING]), [])

    def test_k3_key_without_models_is_a_permanent_cause(self):
        self._write_keys(["groq"], verified={"groq": []})
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            result = self._run()
        self.assertFalse(result.get("queued"))
        self.assertEqual(result.get("cause"), "empty_models")
        self.assertEqual((result.get("meta") or {}).get("action"), "open_api_keys")

    def test_k3_real_limit_waits_with_bounded_budget_and_expiry(self):
        self._write_keys(["groq"], verified={"groq": [
            {"id": "openai/gpt-oss-120b", "label": "gpt-oss-120b", "tier": "fast"}]})
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            pool = llm_hub._free_candidates({}, {"task_type": "fast_chat"})
            self.assertTrue(pool)
            # Provider sedang cooldown: ini limit NYATA, jadi boleh menunggu.
            state = qg.load_state()
            qg._provider_state(state, "groq")["cooldown_until"] = time.time() + 900
            qg.save_state(state)
            with mock.patch.object(llm_hub, "direct_chat", side_effect=AssertionError(
                    "provider ber-cooldown tidak boleh dipanggil")):
                result = self._run()
        self.assertTrue(result.get("queued"), result)
        self.assertLessEqual(int((result["meta"] or {}).get("waitSeconds") or 0), 120)
        items = rq.list_items([rq.WAITING])
        self.assertEqual(len(items), 1)
        self.assertGreater(float(items[0].get("expires_at") or 0), time.time())
        # Hitung mundur habis: berhenti dengan galat, bukan menunggu selamanya.
        expired = rq.expire_overdue(now=time.time() + 10000)
        self.assertEqual(expired, 1)
        self.assertEqual(rq.list_items([rq.WAITING]), [])

    # ── K6: mode manual tidak pernah antre ───────────────────────────────

    def test_k6_manual_mode_failure_is_an_error_not_a_queue(self):
        project_prefs.save(WORKSPACE, {"auto_free": False, "agent": "groq",
                                       "model": "openai/gpt-oss-120b"})
        self._write_keys(["groq"], verified={"groq": [
            {"id": "openai/gpt-oss-120b", "label": "gpt-oss-120b", "tier": "fast"}]})

        def fake_direct(*a, **k):
            raise llm_hub.HubError(401, "kunci tidak valid", "groq")

        with mock.patch.object(llm_hub, "direct_chat", side_effect=fake_direct):
            with self.assertRaises(llm_hub.HubError):
                self._run(provider="groq", model="openai/gpt-oss-120b")
        self.assertEqual(rq.list_items([rq.WAITING]), [])

    def test_k6_fake_key_provider_fails_fast_not_forever(self):
        self._write_keys(["groq"], verified={"groq": [
            {"id": "openai/gpt-oss-120b", "label": "gpt-oss-120b", "tier": "fast"}]})

        def fake_direct(*a, **k):
            raise llm_hub.HubError(401, "kunci palsu ditolak", "groq")

        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False), \
                mock.patch.object(llm_hub, "direct_chat", side_effect=fake_direct):
            started = time.time()
            with self.assertRaises(llm_hub.HubError):
                self._run()
        self.assertLess(time.time() - started, 3.0)
        self.assertEqual(rq.list_items([rq.WAITING]), [])


if __name__ == "__main__":
    unittest.main()
