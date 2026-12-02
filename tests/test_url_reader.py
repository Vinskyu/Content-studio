"""Tes kejujuran pembaca tautan: klasifikasi sumber + ringkasan kegagalan."""

from tests.support import IsolatedTest
from engine import url_reader as ur


class ClassifySourceTest(IsolatedTest):
    def test_youtube_dikenali(self):
        for url in ("https://www.youtube.com/watch?v=abc123",
                    "https://youtu.be/abc123",
                    "https://m.youtube.com/shorts/xyz"):
            self.assertEqual(ur.classify_source(url), "youtube", url)

    def test_short_video_dikenali(self):
        for url in ("https://www.tiktok.com/@user/video/123",
                    "https://www.instagram.com/reel/Cx1/",
                    "https://www.facebook.com/reel/999"):
            self.assertEqual(ur.classify_source(url), "short_video", url)

    def test_web_biasa(self):
        self.assertEqual(ur.classify_source("https://example.com/artikel"), "web")

    def test_url_tidak_valid(self):
        for url in ("", "bukan url", "ftp://example.com/x"):
            self.assertEqual(ur.classify_source(url), "unknown", url)


class FailureHonestyTest(IsolatedTest):
    def test_403_dilaporkan_sebagai_akses_ditolak(self):
        msg = ur._http_error_summary(403, "https://situs.test/a")
        low = msg.lower()
        self.assertTrue("403" in low or "akses" in low or "tolak" in low, msg)

    def test_404_dilaporkan_tidak_ditemukan(self):
        msg = ur._http_error_summary(404, "https://situs.test/a").lower()
        self.assertTrue("404" in msg or "tidak ditemukan" in msg, msg)

    def test_429_dilaporkan_sebagai_batas_akses(self):
        msg = ur._http_error_summary(429, "https://situs.test/a").lower()
        self.assertTrue("429" in msg or "batas" in msg or "limit" in msg, msg)

    def test_402_paywall_disebut(self):
        msg = ur._http_error_summary(402, "https://situs.test/a").lower()
        self.assertTrue("402" in msg or "bayar" in msg or "paywall" in msg or "langganan" in msg, msg)

    def test_read_url_tanpa_http_mengembalikan_error_bukan_karangan(self):
        res = ur.read_url("bukan-url-sama-sekali")
        self.assertNotEqual(res.get("status"), "ok")
        self.assertIn("message", res)


class StripTagsTest(IsolatedTest):
    def test_script_style_dibuang_dan_spasi_dinormalkan(self):
        raw = (
            "<html><head><script>var a = 1;</script><style>.x{color:red}</style></head>"
            "<body><p>Baris satu</p><p>Baris dua</p></body></html>"
        )
        text = ur._strip_tags(raw)
        self.assertNotIn("var a", text)
        self.assertNotIn("color:red", text)
        self.assertIn("Baris satu", text)
        self.assertIn("Baris dua", text)

    def test_paragraf_pertama_diambil(self):
        raw = "<p>Paragraf pertama yang cukup panjang untuk diuji.</p><p>Kedua.</p>"
        self.assertIn("Paragraf pertama", ur._first_paragraph(raw))
