"""Tes Referensi Jangkar, Kartu Usulan Workspace, dan Siap Upload (V3.7)."""

import json
import os

from tests.support import IsolatedTest
from engine import workspace_anchor as wa


class ProposalGateTest(IsolatedTest):
    def test_anchor_pada_workspace_belum_konfirmasi_masuk_proposal(self):
        self.make_workspace("kanal", confirmed=False)
        res = wa.add_reference_anchor(
            "kanal",
            source_url="https://youtu.be/abc123",
            source_title="Referensi Tier",
            transcript="Halo\n\nini   transkrip\nbersih",
            transcript_mode="narasi",
            domain="menggambar",
            mechanics="tier progresif",
            presentation_style="tanpa_narasi",
        )
        self.assertEqual(res["status"], "ok")
        self.assertEqual(res["target"], "proposal.json")
        self.assertTrue(res["needs_confirmation"])
        # workspace.json TIDAK boleh tercipta
        self.assertFalse(os.path.exists(wa.workspace_rules_path("kanal")))
        proposal = wa.load_proposal("kanal")
        self.assertEqual(len(proposal["reference_anchors"]), 1)
        self.assertNotIn("\n", proposal["reference_anchors"][0]["transcript"])

    def test_save_workspace_json_langsung_diblokir_tanpa_konfirmasi(self):
        self.make_workspace("kanal", confirmed=False)
        res = wa.save_workspace_json("kanal", {"rules": "aturan langsung"})
        self.assertEqual(res["status"], "error")
        self.assertTrue(res.get("blocked"))
        self.assertFalse(os.path.exists(wa.workspace_rules_path("kanal")))

    def test_konfirmasi_proposal_menulis_workspace_json(self):
        self.make_workspace("kanal", confirmed=False)
        wa.add_reference_anchor("kanal", source_url="https://x.test/a", domain="kuliner")
        self.assertEqual(wa.save_proposal("kanal", {"rules": "selalu 16:9"})["status"], "ok")
        res = wa.confirm_proposal_to_workspace("kanal")
        self.assertEqual(res["status"], "ok")
        data = wa.load_workspace_json("kanal")
        self.assertEqual(data["rules"], "selalu 16:9")
        self.assertEqual(len(data["reference_anchors"]), 1)
        self.assertTrue(wa.is_workspace_confirmed("kanal"))

    def test_anchor_crud_setelah_konfirmasi_masuk_workspace_json(self):
        self.make_workspace("kanal", rules="tetap visual")
        added = wa.add_reference_anchor("kanal", source_url="https://x.test/b", domain="edukasi")
        self.assertEqual(added["target"], "workspace.json")
        anchor_id = added["anchor"]["id"]

        edited = wa.edit_reference_anchor("kanal", anchor_id, {"domain": "edukasi sains", "confirmed": True})
        self.assertEqual(edited["status"], "ok")
        self.assertEqual(edited["anchor"]["domain"], "edukasi sains")
        self.assertTrue(edited["anchor"]["confirmed"])

        removed = wa.remove_reference_anchor("kanal", anchor_id)
        self.assertEqual(removed["removed_id"], anchor_id)
        self.assertEqual(wa.anchors_for_workspace("kanal"), [])

    def test_edit_anchor_tidak_ada_mengembalikan_error(self):
        self.make_workspace("kanal")
        res = wa.edit_reference_anchor("kanal", "tidak_ada", {"domain": "x"})
        self.assertEqual(res["status"], "error")


class NamingTest(IsolatedTest):
    def test_nama_biasa_diterima(self):
        self.assertTrue(wa.validate_project_name("Rahasia Laut Dalam")["ok"])

    def test_nama_berpola_eps_ditolak(self):
        for name in ("eps 1", "eps_02", "01-eps", "episode 7", "Ep 3"):
            self.assertFalse(wa.validate_project_name(name)["ok"], name)

    def test_aturan_workspace_bisa_mewajibkan_pola_eps(self):
        self.make_workspace("seri", rules="penamaan wajib eps agar urut")
        self.assertTrue(wa.validate_project_name("eps 1", "seri")["ok"])


class PublishKitTest(IsolatedTest):
    def test_siap_upload_tersimpan_dan_terbaca(self):
        self.make_workspace("kanal")
        res = wa.save_publish_kit("kanal", "judul-satu", "Judul Video", "Deskripsi\nbersih", "#a #b")
        self.assertEqual(res["status"], "ok")
        kit = wa.load_publish_kit("kanal", "judul-satu")["publish_kit"]
        self.assertEqual(kit["title"], "Judul Video")
        self.assertEqual(kit["tags"], "#a #b")
        self.assertNotIn("\n", kit["description"])


class AmbientGateTest(IsolatedTest):
    def test_instruksi_eksplisit_dianggap_jelas(self):
        ok, why = wa.is_instructions_clear("buatkan video tentang sejarah kopi", "")
        self.assertTrue(ok, why)

    def test_input_ambigu_meminta_satu_pertanyaan(self):
        ok, _ = wa.is_instructions_clear("https://youtu.be/abc", "")
        self.assertFalse(ok)
        q = wa.clarify_question_for_ambiguous("https://youtu.be/abc")
        self.assertIsInstance(q, str)
        self.assertGreater(len(q), 10)
