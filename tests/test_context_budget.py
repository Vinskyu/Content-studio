"""Tes hemat konteks dan perbaikan brief JSON rusak (Fase C)."""

import os
import sys
import unittest

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import agent_hub, llm_hub, model_policy  # noqa: E402

VALID_BRIEF = (
    '{"title":"Kopi untuk pemula","platform":"YouTube Shorts","format":"short",'
    '"aspect_ratio":"9:16","duration":"30 detik","style":"hangat",'
    '"points":["pilih biji","suhu air","rasio seduh"]}'
)


def agents_fixture():
    return [{
        "id": "groq",
        "label": "Groq",
        "kind": "direct",
        "ready": True,
        "configured": True,
        "models": [{
            "id": "llama-3.3-70b-versatile",
            "label": "Llama 3.3 70B",
            "capabilities": {"tools": True, "multimodal": False},
        }],
        "quota": {"status": "ok", "remaining": 100},
    }]


class ContextBudgetTest(unittest.TestCase):
    def test_estimate_tokens(self):
        self.assertEqual(llm_hub.estimate_tokens("abcd" * 10), 10)
        self.assertEqual(llm_hub.estimate_tokens(""), 1)

    def test_old_history_is_summarised_to_budget(self):
        budget = model_policy.context_budget("deep_creative")
        messages = [{"role": "user" if i % 2 else "assistant", "content": f"pesan {i} " + "x" * 200}
                    for i in range(budget["history_messages"] + 8)]
        compacted = llm_hub._compact_handoff({"messages": messages, "system": "sistem"}, "deep_creative")
        self.assertLessEqual(len(compacted["messages"]), budget["history_messages"] + 1)
        self.assertEqual(compacted["messages"][0]["role"], "system")
        self.assertIn("Ringkasan riwayat lama", compacted["messages"][0]["content"])
        self.assertEqual(compacted["max_tokens"], budget["max_tokens"])

    def test_oversized_message_is_trimmed_to_context_budget(self):
        budget = model_policy.context_budget("fast_chat")
        huge = "y" * (budget["context_tokens"] * 8)
        compacted = llm_hub._compact_handoff({"messages": [{"role": "user", "content": huge}],
                                              "system": ""}, "fast_chat")
        total = sum(llm_hub.estimate_tokens(m["content"]) for m in compacted["messages"])
        self.assertLessEqual(total, budget["context_tokens"] + 1)

    def test_message_cap_is_applied(self):
        limits = model_policy.history_compaction()
        compacted = llm_hub._compact_handoff(
            {"messages": [{"role": "user", "content": "z" * (limits["message_max_chars"] * 3)}]},
            "deep_creative",
        )
        self.assertLessEqual(len(compacted["messages"][-1]["content"]), limits["message_max_chars"])


class BriefRepairTest(unittest.TestCase):
    def test_broken_json_is_repaired_once_with_same_model(self):
        calls = []

        def runner(prompt, choice):
            calls.append((choice["agent"], choice["model"]))
            if len(calls) == 1:
                return {"reply": "ini bukan json"}
            return {"reply": VALID_BRIEF}

        result = agent_hub.brief_for_idea("kopi untuk pemula", runner=runner, agents=agents_fixture())
        self.assertEqual(result["status"], "ok")
        self.assertEqual(result["attempts"], 2)
        self.assertEqual(len(set(calls)), 1)  # model yang sama untuk perbaikan
        self.assertEqual(result["brief"]["title"], "Kopi untuk pemula")

    def test_still_broken_after_repair_falls_back_to_automatic_draft(self):
        calls = []

        def runner(prompt, choice):
            calls.append(prompt)
            return {"reply": "tetap bukan json"}

        result = agent_hub.brief_for_idea("kopi", runner=runner, agents=agents_fixture())
        self.assertEqual(result["status"], "fallback")
        self.assertTrue(result["automatic"])
        self.assertEqual(result["reason"], "invalid_response")
        self.assertEqual(len(calls), 2)

    def test_no_agent_ready_reports_fallback(self):
        result = agent_hub.brief_for_idea("kopi", runner=lambda p, c: {}, agents=[])
        self.assertEqual(result["status"], "fallback")
        self.assertTrue(result["automatic"])


if __name__ == "__main__":
    unittest.main()
