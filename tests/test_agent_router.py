"""Tes router agen (Fase 3).

Memastikan Brief memakai model kuat, pekerjaan mekanis memakai model cepat,
router pindah agen saat kuota habis, dan nama model yang dipakai UI berasal dari
field `model` pada respons (bukan nama pilihan pengguna).
"""

import json
import os
import sys
import unittest

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import agent_hub  # noqa: E402
from engine import task_router  # noqa: E402


def model(mid, speed="fast", reasoning=False, multimodal=True, tools=True):
    return {
        "id": mid,
        "label": mid,
        "capabilities": {
            "speed": speed,
            "reasoning": reasoning,
            "multimodal": multimodal,
            "tools": tools,
        },
    }


CATALOG = {
    "providers": [
        {
            "id": "gemini", "label": "Gemini", "configured": True, "kind": "direct",
            "models": [model("gemini-live-kuat", speed="deep", reasoning=True)],
        },
        {
            "id": "groq", "label": "Groq", "configured": True, "kind": "direct",
            "models": [model("groq-live-cepat", speed="ultra", reasoning=False, multimodal=False)],
        },
        {
            "id": "openrouter", "label": "OpenRouter", "configured": True, "kind": "direct",
            "models": [model("openrouter-live", speed="fast", tools=True)],
        },
        {
            "id": "antigravity", "label": "Antigravity", "configured": False, "kind": "cli",
            "models": [model("default", speed="fast", tools=True)],
        },
    ],
    "fallback_order": ["gemini", "groq", "openrouter", "antigravity"],
}


class AgentRouterTest(unittest.TestCase):
    def test_brief_uses_strong_model(self):
        profile = task_router.classify_task("riset ide viral dan hook yang kuat")
        route = task_router.select_best_route(profile, CATALOG)
        self.assertEqual(profile["task_type"], "deep_creative")
        self.assertEqual(route["model"], "gemini-live-kuat")

    def test_mechanical_task_uses_fast_cheap_model(self):
        profile = task_router.classify_task("ringkas teks adegan ini agar rapi")
        route = task_router.select_best_route(profile, CATALOG)
        self.assertEqual(profile["task_type"], "fast_chat")
        self.assertEqual(route["provider"], "groq")
        self.assertEqual(route["model"], "groq-live-cepat")

    def test_router_switches_agent_when_quota_exhausted(self):
        usage = {"providers": {"gemini": {"status": "exhausted"}}}
        profile = task_router.classify_task("riset ide viral dan hook yang kuat")
        route = task_router.select_best_route(profile, CATALOG, usage)
        self.assertEqual(route["task_type"], "deep_creative")
        self.assertNotEqual(route["provider"], "gemini")
        self.assertTrue(route["fallback_chain"])

    def test_agent_models_come_only_from_live_catalog(self):
        agents = agent_hub.build_agents(CATALOG, {"providers": {}})
        ids = [a["id"] for a in agents]
        self.assertEqual(ids, ["antigravity", "kilo", "cloudflare", "cohere",
                               "groq", "gemini", "openrouter", "nvidia"])
        gemini = next(a for a in agents if a["id"] == "gemini")
        self.assertEqual([m["id"] for m in gemini["models"]], ["gemini-live-kuat"])
        self.assertTrue(gemini["ready"])

    def test_reported_model_is_provider_field_not_user_choice(self):
        result = {"model": "model-dilaporkan-provider", "meta": {"model": "model-lain"}}
        self.assertEqual(agent_hub.reported_model(result), "model-dilaporkan-provider")

    def test_auto_routing_shapes(self):
        agents = agent_hub.build_agents(CATALOG, {"providers": {}})
        strong = agent_hub.resolve_for_task("deep_creative", agents)
        cheap = agent_hub.resolve_for_task("fast_chat", agents)
        self.assertTrue(strong["strong"])
        self.assertEqual(strong["model"], "gemini-live-kuat")
        self.assertFalse(cheap["strong"])
        self.assertEqual(cheap["model"], "groq-live-cepat")

    # ── Delegasi router & kuota (1) ───────────────────────────────────────

    def test_resolve_for_task_delegates_to_task_router(self):
        agents = agent_hub.build_agents(CATALOG, {"providers": {}})
        profile = task_router.classify_task("riset ide viral dan hook yang kuat")
        route = task_router.select_best_route(profile, CATALOG)
        result = agent_hub.resolve_for_task("deep_creative", agents)
        self.assertEqual(result["agent"], route["provider"])
        self.assertEqual(result["model"], route["model"])
        self.assertEqual(result["agent_name"], route["provider_label"])

    def test_resolve_for_task_skips_exhausted_agent(self):
        usage = {"providers": {"gemini": {"status": "exhausted"}}}
        agents = agent_hub.build_agents(CATALOG, usage)
        result = agent_hub.resolve_for_task("deep_creative", agents)
        self.assertIsNotNone(result)
        self.assertNotEqual(result["agent"], "gemini")
        self.assertIn(result["agent"], ("groq", "openrouter"))

    def test_resolve_for_task_returns_none_without_ready_agent(self):
        self.assertIsNone(agent_hub.resolve_for_task("deep_creative", []))
        mati = [{"id": "groq", "name": "Groq", "ready": False, "configured": False,
                 "models": [], "quota": {"status": "unconfigured"}}]
        self.assertIsNone(agent_hub.resolve_for_task("fast_chat", mati))

    # ── Brief oleh LLM (I1) ──────────────────────────────────────────────

    def test_brief_uses_strong_agent_and_provider_reported_model(self):
        agents = agent_hub.build_agents(CATALOG, {"providers": {}})
        prompts = []

        def runner(prompt, choice):
            prompts.append((prompt, choice))
            return {
                "reply": json.dumps({
                    "title": "Kopi untuk pemula",
                    "platform": "TikTok",
                    "format": "short",
                    "aspect_ratio": "9:16",
                    "duration": "45 detik",
                    "style": "Edukasi cepat",
                    "points": ["Hook biji kopi", "Demo seduh", "Ajakan simpan"],
                }),
                "model": "model-dilaporkan-provider",
            }

        res = agent_hub.brief_for_idea(
            "tips memilih kopi", niche="kopi",
            references=[{"url": "https://contoh.test/a", "summary": "9:16, cepat"}],
            runner=runner, agents=agents,
        )
        self.assertEqual(res["status"], "ok")
        self.assertFalse(res["automatic"])
        self.assertEqual(res["agent"], "gemini")
        self.assertEqual(res["model"], "model-dilaporkan-provider")
        self.assertEqual(len(res["brief"]["points"]), 3)
        self.assertIn("kopi", prompts[0][0])
        self.assertIn("9:16", prompts[0][0])

    def test_brief_retries_once_when_json_broken(self):
        calls = []

        def runner(prompt, choice):
            calls.append(prompt)
            if len(calls) == 1:
                return {"reply": "ini bukan json"}
            return {"reply": (
                "```json\n{\"title\":\"T\",\"platform\":\"P\",\"format\":\"long\","
                "\"aspect_ratio\":\"16:9\",\"duration\":\"8 menit\",\"style\":\"S\","
                "\"points\":[\"a\",\"b\",\"c\"]}\n```"
            )}

        res = agent_hub.brief_for_idea(
            "ide", runner=runner, agents=agent_hub.build_agents(CATALOG, {"providers": {}}),
        )
        self.assertEqual(res["status"], "ok")
        self.assertEqual(res["attempts"], 2)
        self.assertEqual(res["brief"]["format"], "long")

    def test_brief_falls_back_when_two_attempts_broken(self):
        def runner(prompt, choice):
            return {"reply": "tidak ada json"}

        res = agent_hub.brief_for_idea(
            "ide", runner=runner, agents=agent_hub.build_agents(CATALOG, {"providers": {}}),
        )
        self.assertEqual(res["status"], "fallback")
        self.assertTrue(res["automatic"])
        self.assertEqual(res["reason"], "invalid_response")

    def test_brief_falls_back_without_ready_agent(self):
        res = agent_hub.brief_for_idea("ide", agents=[])
        self.assertEqual(res["status"], "fallback")
        self.assertTrue(res["automatic"])
        self.assertEqual(res["reason"], "no_agent_ready")

    def test_parse_brief_json_rejects_incomplete_payload(self):
        self.assertIsNone(agent_hub.parse_brief_json('{"title":"x"}'))
        self.assertIsNone(agent_hub.parse_brief_json("bukan json"))


if __name__ == "__main__":
    unittest.main()
