#!/usr/bin/env python3
"""Tes pembaca tautan nyata: ekstraksi, kegagalan jujur, dan blok konteks."""

import http.server
import os
import sys
import threading
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from engine import url_reader


ARTICLE_HTML = b"""<!doctype html><html><head>
<title>Naskah Mie Instan yang Menarik</title>
<meta name="description" content="Contoh deskripsi">
<script>window.secret = "jangan diambil";</script>
<style>.x { color: red }</style>
</head><body>
<nav>Beranda | Tentang</nav>
<article><h1>Judul Artikel</h1>
<p>Paragraf pertama berisi fakta nyata.</p>
<p>Paragraf kedua menjelaskan struktur hook.</p></article>
<footer>Kaki halaman</footer>
</body></html>"""


class _Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):  # noqa: N802
        if self.path.startswith("/ok"):
            body, status, ctype = ARTICLE_HTML, 200, "text/html; charset=utf-8"
        elif self.path.startswith("/json"):
            body, status, ctype = b'{"judul": "nyata"}', 200, "application/json"
        elif self.path.startswith("/empty"):
            body, status, ctype = b"<html><body><script>x</script></body></html>", 200, "text/html"
        else:
            body, status, ctype = b"ditolak", 403, "text/plain"
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


class UrlReaderTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _Handler)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.base = f"http://127.0.0.1:{cls.port}"

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def test_extract_urls_deduplicates_and_trims(self):
        urls = url_reader.extract_urls(
            "Lihat https://contoh.com/a, lalu https://contoh.com/b. Ulangi https://contoh.com/a"
        )
        self.assertEqual(urls, ["https://contoh.com/a", "https://contoh.com/b"])

    def test_article_text_is_clean_and_complete(self):
        result = url_reader.read_url(f"{self.base}/ok")
        self.assertTrue(result["ok"], result)
        self.assertIn("Paragraf pertama berisi fakta nyata.", result["text"])
        self.assertIn("Paragraf kedua", result["text"])
        self.assertNotIn("window.secret", result["text"])
        self.assertNotIn("color: red", result["text"])
        self.assertIn("Naskah Mie Instan", result["title"])

    def test_json_endpoint_is_returned_verbatim(self):
        result = url_reader.read_url(f"{self.base}/json")
        self.assertTrue(result["ok"], result)
        self.assertEqual(result["kind"], "json")
        self.assertIn("nyata", result["text"])

    def test_forbidden_link_reports_failure_not_invented_text(self):
        result = url_reader.read_url(f"{self.base}/forbidden")
        self.assertFalse(result["ok"])
        self.assertIn("403", result["error"])
        self.assertEqual(result["text"], "")

    def test_empty_page_reports_failure(self):
        result = url_reader.read_url(f"{self.base}/empty")
        self.assertFalse(result["ok"])
        self.assertTrue(result["error"])

    def test_context_block_marks_failed_link_as_forbidden_to_invent(self):
        ok = url_reader.read_url(f"{self.base}/ok")
        bad = url_reader.read_url(f"{self.base}/forbidden")
        block = url_reader.context_block([ok, bad])
        self.assertIn("[ISI TAUTAN NYATA", block)
        self.assertIn("TAUTAN GAGAL DIBACA", block)
        self.assertIn("DILARANG mengarang", block)
        self.assertIn("Paragraf pertama", block)


if __name__ == "__main__":
    unittest.main()
