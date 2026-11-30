"""Tes status agen Agent Hub: label katalog dan kuota.

Label agen harus berasal dari katalog provider (bukan tabel hardcode), dan
`ready` harus memperhitungkan kuota: agen exhausted tidak siap, sedangkan
provider tanpa konfigurasi melaporkan kuota kosong, bukan angka dasar.
"""

import os
import sys
import unittest

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import agent_hub  # noqa: E402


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


def agent(agents, agent_id):
    return next(a for a in agents if a["id"] == agent_id)


class AgentStatusTest(unittest.TestCase):
    def test_agent_label_comes_from_catalog(self):
        catalog = {"providers": [
            {"id": "groq", "label": "Groq LPU", "configured": True, "kind": "direct",
             "models": [model("groq-cepat", speed="ultra", multimodal=False)]},
        ]}
        agents = agent_hub.build_agents(catalog, {"providers": {}})
        self.assertEqual(agent(agents, "groq")["name"], "Groq LPU")

    def test_ready_respects_exhausted_quota(self):
        catalog = {"providers": [
            {"id": "gemini", "label": "Google Gemini", "configured": True, "kind": "direct",
             "models": [model("gemini-kuat", speed="deep", reasoning=True)]},
        ]}
        usage = {"providers": {"gemini": {"status": "exhausted", "remaining": 0}}}
        gemini = agent(agent_hub.build_agents(catalog, usage), "gemini")
        self.assertFalse(gemini["ready"])
        self.assertEqual(gemini["quota"]["status"], "exhausted")

    def test_unconfigured_provider_reports_empty_quota(self):
        catalog = {"providers": [
            {"id": "groq", "label": "Groq", "configured": False, "kind": "direct", "models": []},
        ]}
        usage = {"providers": {"groq": {"remaining": 1000, "limit": 1000, "used": 0}}}
        groq = agent(agent_hub.build_agents(catalog, usage), "groq")
        self.assertFalse(groq["ready"])
        self.assertEqual(groq["quota"]["status"], "unconfigured")
        self.assertIsNone(groq["quota"]["remaining"])

    def test_configured_provider_without_usage_row_has_no_baseline(self):
        catalog = {"providers": [
            {"id": "groq", "label": "Groq", "configured": True, "kind": "direct",
             "models": [model("groq-cepat", speed="ultra", multimodal=False)]},
        ]}
        groq = agent(agent_hub.build_agents(catalog, {"providers": {}}), "groq")
        self.assertTrue(groq["ready"])
        self.assertIsNone(groq["quota"]["remaining"])


if __name__ == "__main__":
    unittest.main()
