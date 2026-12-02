"""Tes Domain Lock GENERIK (bukan hardcode niche) + kunci presentasi."""

from tests.support import IsolatedTest
from engine import workspace_anchor as wa


class GenericDomainLockTest(IsolatedTest):
    def test_kasus_4_tier_menggambar_ke_memasak_ditolak(self):
        self.make_workspace("kanal")
        res = wa.pre_execution_alignment_check(
            "Buat video 4 tier menggambar karakter",
            "kanal",
            planned_domain="memasak mie instan",
            expected_domain="4 tier menggambar",
        )
        self.assertFalse(res["ok"])
        self.assertEqual(res["checks"]["domain"], "fail")
        self.assertTrue(any("Domain Lock" in v for v in res["violations"]))

    def test_domain_lain_generik_geopolitik_ke_resep_ditolak(self):
        self.make_workspace("kanal")
        res = wa.pre_execution_alignment_check(
            "Buat analisis geopolitik selat taiwan",
            "kanal",
            planned_domain="resep makanan penutup",
            expected_domain="geopolitik",
        )
        self.assertFalse(res["ok"])
        self.assertEqual(res["checks"]["domain"], "fail")

    def test_domain_sama_tetap_lolos(self):
        self.make_workspace("kanal")
        res = wa.pre_execution_alignment_check(
            "Buat video 4 tier menggambar karakter",
            "kanal",
            planned_domain="menggambar karakter anime",
            expected_domain="menggambar",
        )
        self.assertTrue(res["ok"], res["violations"])
        self.assertEqual(res["checks"]["domain"], "pass")

    def test_domain_dari_referensi_jangkar_terkunci(self):
        self.make_workspace("kanal", anchors=[{
            "id": "a1", "source_url": "https://x.test/a", "source_title": "Ref",
            "transcript": "", "transcript_mode": "tanpa_narasi",
            "domain": "seni patung", "mechanics": "tier progresif",
            "presentation_style": "tanpa_narasi", "confirmed": True,
        }])
        # rencana melenceng dari jangkar yang sudah dikonfirmasi
        res = wa.pre_execution_alignment_check(
            "kerjakan seperti referensi", "kanal", planned_domain="resep kue",
        )
        self.assertEqual(res["checks"]["domain"], "fail")

    def test_presentasi_tanpa_narasi_menolak_rencana_bernarasi(self):
        self.make_workspace("kanal")
        res = wa.pre_execution_alignment_check(
            "Buat konten visual",
            "kanal",
            planned_domain="seni visual",
            planned_presentation="narasi voiceover penuh",
            expected_domain="seni visual",
            expected_presentation="tanpa_narasi",
        )
        self.assertFalse(res["ok"])
        self.assertEqual(res["checks"]["presentation"], "fail")

    def test_override_narasi_eksplisit_user_lolos(self):
        self.make_workspace("kanal", anchors=[{
            "id": "a1", "source_url": "https://x.test/ref", "source_title": "Ref",
            "transcript": "proses visual", "transcript_mode": "tanpa_narasi",
            "domain": "seni patung", "mechanics": "tier progresif",
            "presentation_style": "tanpa_narasi", "confirmed": True,
        }])
        res = wa.pre_execution_alignment_check(
            "Tolong buatkan narasi voiceover penjelasan untuk video ini",
            "kanal",
            planned_domain="seni patung",
            planned_presentation="narasi voiceover penuh",
        )
        self.assertTrue(res["ok"], res["violations"])
        self.assertTrue(res["presentation_override"])
        self.assertEqual(res["checks"]["presentation"], "pass")

    def test_inisiatif_agen_narasi_tanpa_perintah_user_tetap_ditolak(self):
        self.make_workspace("kanal", anchors=[{
            "id": "a1", "source_url": "https://x.test/ref", "source_title": "Ref",
            "transcript": "proses visual", "transcript_mode": "tanpa_narasi",
            "domain": "seni patung", "mechanics": "tier progresif",
            "presentation_style": "tanpa_narasi", "confirmed": True,
        }])
        res = wa.pre_execution_alignment_check(
            "kerjakan seperti referensi",
            "kanal",
            planned_domain="seni patung",
            planned_presentation="narasi voiceover penuh",
        )
        self.assertFalse(res["ok"])
        self.assertEqual(res["checks"]["presentation"], "fail")
        self.assertFalse(res["presentation_override"])

    def test_workspace_bernarasi_tidak_direm_tanpa_narasi(self):
        self.make_workspace("kanal", anchors=[{
            "id": "a2", "source_url": "https://x.test/vo", "source_title": "Ref VO",
            "transcript": "narasi utuh", "transcript_mode": "narasi",
            "domain": "edukasi sejarah", "mechanics": "struktur bab",
            "presentation_style": "narasi voiceover", "confirmed": True,
        }])
        res = wa.pre_execution_alignment_check(
            "lanjutkan episode berikutnya", "kanal",
            planned_domain="edukasi sejarah",
            planned_presentation="narasi voiceover",
        )
        self.assertTrue(res["ok"], res["violations"])
        self.assertEqual(res["checks"]["presentation"], "pass")

    def test_presentasi_visual_murni_dengan_rencana_visual_lolos(self):
        self.make_workspace("kanal")
        res = wa.pre_execution_alignment_check(
            "Buat konten visual",
            "kanal",
            planned_domain="seni visual",
            planned_presentation="visual_only dengan label singkat",
            expected_domain="seni visual",
            expected_presentation="tanpa_narasi",
        )
        self.assertTrue(res["ok"], res["violations"])

    def test_domain_tidak_diketahui_hanya_warn(self):
        self.make_workspace("kanal")
        res = wa.pre_execution_alignment_check("halo", "kanal")
        self.assertEqual(res["checks"]["domain"], "warn")
        self.assertTrue(res["ok"])

    def test_domain_eksplisit_dibaca_dari_penanda_user(self):
        self.assertEqual(wa._extract_domain_from_prompt("domain: kuliner nusantara"), "kuliner nusantara")
        self.assertEqual(wa._extract_domain_from_prompt("buat video biasa saja"), "")

    def test_fakta_dikarang_terdeteksi(self):
        self.make_workspace("kanal")
        fake = "angka 1 2 3 4 5 6 7 8 9 10 tersebar tanpa dasar apa pun di sini"
        res = wa.pre_execution_alignment_check(
            "buat riset", "kanal", transcript_parts={"narasi": fake},
        )
        self.assertEqual(res["checks"]["no_fabrication"], "fail")
