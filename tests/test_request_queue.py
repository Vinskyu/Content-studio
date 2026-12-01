"""Tes antrean tunda persisten: selamat restart, Batal, nol panggilan saat menunggu."""

import os
import sys
import tempfile
import time
import unittest
from unittest import mock

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT_DIR not in sys.path:
    sys.path.insert(0, ROOT_DIR)

from engine import request_queue as rq  # noqa: E402


class RequestQueueTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.env = mock.patch.dict(os.environ, {
            "CONTENTSTUDIO_ROOT": self.tmp.name,
            "CONTENTSTUDIO_OUT_DIR": os.path.join(self.tmp.name, "out"),
        })
        self.env.start()
        os.makedirs(os.path.join(self.tmp.name, "config"), exist_ok=True)
        self.sent = []

    def tearDown(self):
        self.env.stop()
        self.tmp.cleanup()

    def sender(self, item):
        self.sent.append(item["id"])
        return {"reply": "selesai"}

    def test_queue_survives_restart(self):
        item = rq.enqueue("tulis naskah", workspace="proj", provider="groq", wait_seconds=30)
        self.assertTrue(item["id"])
        # "Restart": baca ulang dari berkas, bukan state memori.
        fresh = rq.load_queue()
        self.assertEqual(len(fresh["items"]), 1)
        self.assertEqual(fresh["items"][0]["prompt"], "tulis naskah")
        self.assertEqual(fresh["items"][0]["status"], rq.WAITING)

    def test_duplicate_prompt_is_not_queued_twice(self):
        first = rq.enqueue("naskah", workspace="p", provider="groq", wait_seconds=5)
        second = rq.enqueue("naskah", workspace="p", provider="groq", wait_seconds=5)
        self.assertEqual(first["id"], second["id"])
        self.assertEqual(len(rq.list_items()), 1)

    def test_cancel_clears_queue(self):
        rq.enqueue("a", workspace="p", provider="groq", wait_seconds=10)
        rq.enqueue("b", workspace="p", provider="gemini", wait_seconds=10)
        self.assertEqual(rq.cancel(), 2)
        self.assertEqual(rq.list_items([rq.WAITING]), [])
        self.assertEqual(len(rq.list_items([rq.CANCELLED])), 2)
        self.assertEqual(rq.current_status()["message"], "")

    def test_cancel_single_item(self):
        first = rq.enqueue("a", workspace="p", provider="groq", wait_seconds=10)
        rq.enqueue("b", workspace="p", provider="gemini", wait_seconds=10)
        self.assertEqual(rq.cancel(first["id"]), 1)
        self.assertEqual(len(rq.list_items([rq.WAITING])), 1)

    def test_no_call_while_waiting(self):
        rq.enqueue("a", workspace="p", provider="groq", wait_seconds=120)
        result = rq.drain_once(self.sender)
        self.assertEqual(result["sent"], 0)
        self.assertEqual(self.sent, [])
        self.assertEqual(len(rq.list_items([rq.WAITING])), 1)

    def test_auto_continues_after_countdown_with_one_call(self):
        item = rq.enqueue("a", workspace="p", provider="groq", wait_seconds=60)
        queue = rq.load_queue()
        queue["items"][0]["wait_until"] = time.time() - 1
        rq.save_queue(queue)
        result = rq.drain_once(self.sender)
        self.assertEqual(result["sent"], 1)
        self.assertEqual(self.sent, [item["id"]])
        self.assertEqual(rq.load_queue()["items"][0]["status"], rq.DONE)

    def test_exactly_one_call_even_with_many_due_items(self):
        for name in ("a", "b", "c"):
            rq.enqueue(name, workspace="p", provider="groq", wait_seconds=1)
        queue = rq.load_queue()
        for item in queue["items"]:
            item["wait_until"] = time.time() - 1
        rq.save_queue(queue)
        first = rq.drain_once(self.sender)
        self.assertEqual(first["sent"], 1)
        self.assertEqual(len(self.sent), 1)
        self.assertEqual(len(rq.list_items([rq.WAITING])), 2)

    def test_short_wait_uses_seconds_message(self):
        rq.enqueue("a", workspace="p", provider="groq", wait_seconds=45)
        status = rq.current_status()
        self.assertIn("Menunggu groq", status["message"])
        self.assertIn("dtk", status["message"])

    def test_daily_limit_does_not_use_long_countdown(self):
        rq.enqueue("a", workspace="p", provider="groq", wait_seconds=3 * 3600)
        message = rq.current_status()["message"]
        self.assertIn("Menunggu reset ±", message)
        self.assertNotIn("dtk", message)

    def test_sender_error_marks_failed_and_keeps_queue_clean(self):
        rq.enqueue("a", workspace="p", provider="groq", wait_seconds=1)
        queue = rq.load_queue()
        queue["items"][0]["wait_until"] = time.time() - 1
        rq.save_queue(queue)

        def broken(item):
            raise RuntimeError("provider mati")

        result = rq.drain_once(broken)
        self.assertEqual(result["sent"], 1)
        self.assertEqual(rq.load_queue()["items"][0]["status"], rq.FAILED)


if __name__ == "__main__":
    unittest.main()
