#!/usr/bin/env python3
"""Tes kualitas agen: tautan nyata disuntik, prompt luwes, dan workspace aman."""

import os
import sys
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from engine import llm_hub, provider_config as pc, url_reader


class AgentContextQualityTest(unittest.TestCase):
    def test_base_prompt_is_natural_and_has_workspace_proposal_contract(self):
        prompt = llm_hub._base_system_prompt("director")
        self.assertNotIn("ATURAN KERAS", prompt)
        self.assertNotIn("Mode SUTRADARA:", prompt)
        self.assertIn("[WORKSPACE_PROPOSAL]", prompt)
        self.assertIn("DILARANG mengarang", prompt)
        self.assertIn("partner kreatif", prompt)

    def test_url_content_is_injected_into_system_prompt(self):
        captured = {}

        def fake_direct(provider, model, handoff, *args, **kwargs):
            captured["system"] = handoff.get("system", "")
            return {"content": "Baik, isi tautan sudah dibaca.", "tokens": 5}

        fake = [{
            "ok": True, "url": "https://contoh.com/artikel", "kind": "web",
            "title": "Artikel Nyata", "author": "", "truncated": False,
            "text": "Fakta nyata dari tautan: kopi robusta punya kafein lebih tinggi.",
            "error": "",
        }]
        cfg = {"keys": {}, "verified_models": {}, "active_provider": "auto",
               "active_model": "smart-auto"}
        with mock.patch.object(pc, "load_config", return_value=cfg), \
                mock.patch.object(url_reader, "read_urls", return_value=fake), \
                mock.patch.object(llm_hub, "antigravity_ready", return_value=False), \
                mock.patch.object(llm_hub, "_free_candidates", return_value=[
                    {"provider": "groq", "model": "openai/gpt-oss-120b", "kind": "direct",
                     "tier": "strong", "caps": {"reasoning": True}},
                ]), \
                mock.patch.object(llm_hub, "direct_chat", side_effect=fake_direct):
            result = llm_hub.run_agent_turn(
                "Tolong baca https://contoh.com/artikel lalu ringkas faktanya",
                provider="auto",
            )
        self.assertEqual(result.get("status"), "ok", result)
        system = captured.get("system", "")
        self.assertIn("[ISI TAUTAN NYATA", system)
        self.assertIn("kafein lebih tinggi", system)

    def test_failed_link_is_reported_as_failure_not_invented(self):
        captured = {}

        def fake_direct(provider, model, handoff, *args, **kwargs):
            captured["system"] = handoff.get("system", "")
            return {"content": "Tautan tidak bisa dibaca.", "tokens": 5}

        fake = [{
            "ok": False, "url": "https://contoh.com/paywall", "kind": "web",
            "title": "", "author": "", "text": "", "truncated": False,
            "error": "HTTP 403 saat mengambil tautan (kemungkinan diblokir/paywall).",
        }]
        cfg = {"keys": {}, "verified_models": {}, "active_provider": "auto",
               "active_model": "smart-auto"}
        with mock.patch.object(pc, "load_config", return_value=cfg), \
                mock.patch.object(url_reader, "read_urls", return_value=fake), \
                mock.patch.object(llm_hub, "antigravity_ready", return_value=False), \
                mock.patch.object(llm_hub, "_free_candidates", return_value=[
                    {"provider": "groq", "model": "openai/gpt-oss-120b", "kind": "direct",
                     "tier": "strong", "caps": {"reasoning": True}},
                ]), \
                mock.patch.object(llm_hub, "direct_chat", side_effect=fake_direct):
            llm_hub.run_agent_turn("Baca https://contoh.com/paywall", provider="auto")
        system = captured.get("system", "")
        self.assertIn("TAUTAN GAGAL DIBACA", system)
        self.assertIn("DILARANG mengarang", system)

    def test_agent_cannot_write_workspace_json_directly(self):
        output = llm_hub._execute_tool(
            "write_workspace_file",
            {"path": "/tmp/ContentStudio/workspaces/dapur/workspace.json", "content": "{}"},
        )
        self.assertIn("[ERR]", output)
        self.assertIn("Konfirmasi & Simpan", output)

    def test_antigravity_not_configured_without_binary_and_login(self):
        cfg = {"keys": {}, "verified_models": {}}
        with mock.patch.object(llm_hub, "antigravity_ready", return_value=False):
            self.assertFalse(pc.is_configured("antigravity", cfg) and
                             pc._cli_provider_ready("antigravity"))


if __name__ == "__main__":
    unittest.main()
