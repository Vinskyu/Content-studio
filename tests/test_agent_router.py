"""Tes router agen (Fase 3).

Memastikan Brief memakai model kuat, pekerjaan mekanis memakai model cepat,
router pindah agen saat kuota habis, dan nama model yang dipakai UI berasal dari
field `model` pada respons (bukan nama pilihan pengguna).
"""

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
        self.assertEqual(ids, ["antigravity", "groq", "gemini", "openrouter"])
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


if __name__ == "__main__":
    unittest.main()
