"""Tes jalur klise-vs-kreatif, retensi, 5 platform, konfirmasi sensitif,
auto-install terverifikasi, kontrol Stop, dan status runtime jujur."""

import os

from tests.support import IsolatedTest
from engine import creative_framework as cf


class DifferentiatorTest(IsolatedTest):
    def test_skor_klise_tinggi_untuk_frasa_umum(self):
        res = cf.score_cliche_risk(
            "Di era digital, seiring perkembangan zaman, pada dasarnya mari kita bahas. "
            "Semoga bermanfaat, jangan lupa like."
        )
        self.assertEqual(res["verdict"], "klise")
        self.assertGreaterEqual(res["score"], 65)
        self.assertTrue(res["cliche_signals"])

    def test_skor_kreatif_untuk_teks_spesifik(self):
        res = cf.score_cliche_risk(
            "Ternyata 3 dari 10 nelayan justru menolak alat baru. Padahal alat itu "
            "memotong waktu 4 jam. Ada satu hal yang tidak orang tahu."
        )
        self.assertEqual(res["verdict"], "kreatif")
        self.assertLess(res["score"], 35)

    def test_rencana_pembeda_menandai_sumbu_belum_diputus(self):
        plan = cf.differentiator_plan("sejarah kopi", "tiktok")
        self.assertFalse(plan["ready"])
        self.assertIn("angle", plan["undecided_axes"])
        plan2 = cf.differentiator_plan("sejarah kopi", "tiktok", {
            "angle": "sudut petani",
            "tension": "harga jatuh",
            "specificity": "3 angka panen",
            "visual_idea": "biji kopi makro",
            "payoff": "jawaban harga",
            "voice": "irama pendek",
        })
        self.assertTrue(plan2["ready"])

    def test_niche_apa_pun_tidak_diblokir(self):
        for topic in ("memasak", "geopolitik", "menggambar", "kripto", "astronomi"):
            brief = cf.creative_brief(topic, "short", "tiktok")
            self.assertEqual(brief["status"], "ok")
            self.assertIn(topic, brief["brief"])


class RetentionPlatformTest(IsolatedTest):
    def test_retensi_short_dan_long_berbeda(self):
        short = cf.retention_plan("short", "youtube_shorts")
        long = cf.retention_plan("long", "youtube_long")
        self.assertEqual([b["beat"] for b in short["beats"]][0], "hook")
        self.assertIn("chapters", [b["beat"] for b in long["beats"]])
        self.assertNotEqual(len(short["beats"]), len(long["beats"]))

    def test_lima_platform_punya_karakter(self):
        expected = {"youtube_shorts", "youtube_long", "facebook_reels", "instagram_reels", "tiktok"}
        self.assertEqual(set(cf.PLATFORM_PROFILES), expected)
        for name in expected:
            prof = cf.platform_profile(name)
            self.assertEqual(prof["status"], "ok", name)
            for key in ("aspect_ratio", "hook_window_sec", "caption_style", "safe_zone", "retention_rules"):
                self.assertIn(key, prof)
            self.assertTrue(prof["retention_rules"])

    def test_alias_platform_dikenali(self):
        self.assertEqual(cf.platform_profile("shorts")["platform"], "youtube_shorts")
        self.assertEqual(cf.platform_profile("ig reels")["platform"], "instagram_reels")
        self.assertEqual(cf.platform_profile("ngawur")["status"], "error")

    def test_rencana_lintas_platform(self):
        plan = cf.cross_platform_plan(["tiktok", "youtube_long", "ngawur"], "laut dalam")
        self.assertEqual(len(plan["targets"]), 2)
        self.assertEqual(plan["unknown_platforms"], ["ngawur"])


class SourcingTest(IsolatedTest):
    def test_query_per_platform_dibuat(self):
        res = cf.source_queries("terumbu karang", ["tiktok", "youtube_shorts"])
        self.assertEqual(res["platform_count"], 2)
        self.assertTrue(res["queries"]["tiktok"][0].startswith("terumbu karang"))

    def test_tanpa_fetcher_status_jujur(self):
        res = cf.multi_platform_source("terumbu karang", ["tiktok"])
        self.assertEqual(res["status"], "requires_fetcher")
        self.assertIn("tidak ada klaim hasil", res["message"])

    def test_dengan_fetcher_hasil_didedup(self):
        def fake_fetcher(query, platform, limit):
            return [{"url": "https://a.test/1"}, {"url": "https://a.test/1"}, {"url": "https://a.test/2"}]

        res = cf.multi_platform_source("terumbu", ["tiktok"], limit=5, fetcher=fake_fetcher)
        self.assertEqual(res["status"], "ok")
        self.assertEqual(len(res["results"]["tiktok"]), 2)


class SensitiveGateTest(IsolatedTest):
    def test_konten_biasa_langsung_boleh(self):
        res = cf.create_sensitive_confirmation("video tips menanam cabai")
        self.assertFalse(res["requires_confirmation"])
        self.assertTrue(res["allow_full_execution"])

    def test_konten_sensitif_butuh_persetujuan_lalu_eksekusi_penuh(self):
        res = cf.create_sensitive_confirmation("panduan dosis obat dan diagnosis penyakit")
        self.assertTrue(res["requires_confirmation"])
        self.assertFalse(res["allow_full_execution"])
        token = res["token"]
        self.assertEqual(res["card"]["type"], "sensitive_confirmation")
        self.assertEqual(cf.sensitive_gate(token)["status"], "pending")

        approved = cf.resolve_sensitive_confirmation(token, True)
        self.assertTrue(approved["allow_full_execution"])
        self.assertEqual(cf.sensitive_gate(token)["status"], "ok")
        self.assertTrue(cf.sensitive_gate(token)["allowed"])

    def test_penolakan_memblokir_eksekusi(self):
        res = cf.create_sensitive_confirmation("investasi saham dengan jaminan keuntungan")
        cf.resolve_sensitive_confirmation(res["token"], False)
        gate = cf.sensitive_gate(res["token"])
        self.assertFalse(gate["allowed"])
        self.assertFalse(gate["allow_full_execution"])

    def test_token_tidak_dikenal_error(self):
        self.assertEqual(cf.resolve_sensitive_confirmation("tidak_ada", True)["status"], "error")


class AutoInstallTest(IsolatedTest):
    def test_install_skill_diverifikasi(self):
        store = []

        def installer(src):
            store.append({"slug": os.path.splitext(os.path.basename(src))[0]})

        res = cf.install_skill_verified("skills/riset-visual", installer, lambda: store)
        self.assertEqual(res["status"], "ok")
        self.assertTrue(res["verified"])

    def test_installer_selesai_tapi_tidak_terverifikasi(self):
        res = cf.install_skill_verified("skills/hantu", lambda s: None, lambda: [])
        self.assertEqual(res["status"], "unverified")
        self.assertFalse(res["verified"])

    def test_tanpa_installer_tidak_mengklaim(self):
        res = cf.install_skill_verified("skills/x")
        self.assertEqual(res["status"], "requires_installer")
        self.assertFalse(res["verified"])

    def test_mcp_diverifikasi(self):
        store = []
        res = cf.install_mcp_verified(
            "media", "http://localhost:9000", "{}",
            lambda n, u, h: store.append({"name": n}),
            lambda: store,
        )
        self.assertTrue(res["verified"])

    def test_mcp_hilang_setelah_disimpan(self):
        res = cf.install_mcp_verified("media", "http://localhost:9000", "{}",
                                      lambda n, u, h: None, lambda: [])
        self.assertEqual(res["status"], "unverified")


class StopAndRuntimeTest(IsolatedTest):
    def test_stop_flag_memblokir_checkpoint(self):
        scope = "kanal-uji"
        self.assertFalse(cf.is_stopped(scope))
        cf.request_stop(scope)
        self.assertTrue(cf.is_stopped(scope))
        with self.assertRaises(cf.StopRequested):
            cf.checkpoint(scope)
        # setelah ditangkap, flag dibersihkan agar tidak memblokir sesi berikutnya
        self.assertFalse(cf.is_stopped(scope))

    def test_stop_terisolasi_per_scope(self):
        cf.request_stop("kanal-a")
        self.assertFalse(cf.is_stopped("kanal-b"))
        self.assertTrue(cf.stop_status("kanal-a")["stopped"])
        cf.clear_stop("kanal-a")
        self.assertFalse(cf.is_stopped("kanal-a"))

    def test_status_runtime_jujur(self):
        res = cf.verify_runtime()
        self.assertIn("python3", res["binaries"])
        self.assertFalse(res["network"]["checked"])  # tidak diuji = tidak diklaim
        self.assertTrue(res["honest"])
        self.assertIn("note", res["network"])
