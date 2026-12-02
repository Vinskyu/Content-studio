#!/usr/bin/env python3
"""Tes urutan Auto: provider gratis resmi ber-API key sebelum Kilo anonim."""

import unittest

from engine import llm_hub


class AutoProviderOrderTest(unittest.TestCase):
    def test_kilo_di_belakang_provider_ber_api_key(self):
        pool = [
            {"provider": "kilo", "model": "kilo-anon", "tier": "fast"},
            {"provider": "gemini", "model": "gemini-2.5-flash", "tier": "fast"},
            {"provider": "groq", "model": "llama-3.3-70b", "tier": "fast"},
        ]
        ordered = llm_hub._prefer_keyed_providers(pool)
        self.assertEqual([c["provider"] for c in ordered][-1], "kilo")
        self.assertEqual(sorted(c["provider"] for c in ordered[:2]), ["gemini", "groq"])

    def test_kilo_tetap_dipakai_bila_satu_satunya_kandidat(self):
        pool = [{"provider": "kilo", "model": "kilo-anon", "tier": "fast"}]
        self.assertEqual(llm_hub._prefer_keyed_providers(pool), pool)

    def test_sort_kilo_tidak_mendahului_provider_resmi(self):
        pool = [
            {"provider": "kilo", "model": "kilo-anon", "tier": "fast", "caps": {}},
            {"provider": "cloudflare", "model": "cf-free", "tier": "fast", "caps": {}},
        ]
        ordered = llm_hub._order_candidates(pool, "light", "fast_lightweight")
        self.assertEqual(ordered[0]["provider"], "cloudflare")


if __name__ == "__main__":
    unittest.main(verbosity=2)
