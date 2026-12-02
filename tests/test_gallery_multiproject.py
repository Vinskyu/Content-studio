"""Tes Multi-Project per Workspace + filter galeri (jenis, project, rasio)."""

import json
import os

from tests.support import IsolatedTest
from engine import bridge
from engine import workspace_anchor as wa


class MultiProjectTest(IsolatedTest):
    def test_satu_workspace_bisa_punya_banyak_project(self):
        self.make_workspace("kanal")
        a = wa.create_project("kanal", "Selat Taiwan")
        b = wa.create_project("kanal", "Sejarah Rempah")
        self.assertEqual(a["status"], "ok")
        self.assertEqual(b["status"], "ok")

        listed = json.loads(bridge.project_list("kanal"))
        self.assertEqual(listed["status"], "ok")
        names = sorted(p["name"] for p in listed["projects"])
        self.assertEqual(names, sorted(["Selat_Taiwan", "Sejarah_Rempah"]))
        self.assertEqual(listed["total"], 2)

    def test_chat_terisolasi_antar_project(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "Proyek A")
        wa.create_project("kanal", "Proyek B")
        wa.append_chat_message("kanal", "Proyek_A", "user", "pesan rahasia A")

        chat_b = wa.load_chat_json("kanal", "Proyek_B")
        self.assertEqual(chat_b["messages"], [])
        chat_a = wa.load_chat_json("kanal", "Proyek_A")
        self.assertEqual(len(chat_a["messages"]), 1)


class GalleryFilterTest(IsolatedTest):
    def setUp(self):
        super().setUp()
        self.make_workspace("kanal")
        wa.create_project("kanal", "Rempah")
        wa.create_project("kanal", "Taiwan")
        # rasio project Taiwan = 16:9
        pj_path = wa.project_json_path("kanal", "Taiwan")
        with open(pj_path, "r", encoding="utf-8") as f:
            pj = json.load(f)
        pj["aspect_ratio"] = "16:9"
        with open(pj_path, "w", encoding="utf-8") as f:
            json.dump(pj, f)

        self.make_file("kanal", "projects/Taiwan/renders/final.mp4")
        self.make_file("kanal", "projects/Rempah/assets/bahan_9x16.jpg")
        # sampah internal yang wajib tidak tampil
        self.make_file("kanal", "projects/Taiwan/renders/seg_001.mp4")
        self.make_file("kanal", "projects/Taiwan/cache/tmp_note.txt")
        self.make_file("kanal", "projects/Taiwan/plan.json", "{}")

    def test_hasil_jadi_vs_bahan_mentah(self):
        hasil = wa.list_gallery("kanal", kind="hasil_jadi")
        names = [i["name"] for i in hasil["items"]]
        self.assertIn("final.mp4", names)
        self.assertNotIn("bahan_9x16.jpg", names)

        bahan = wa.list_gallery("kanal", kind="bahan_mentah")
        names = [i["name"] for i in bahan["items"]]
        self.assertIn("bahan_9x16.jpg", names)
        self.assertNotIn("final.mp4", names)

    def test_filter_project_dan_jenis_media(self):
        hanya_taiwan = wa.list_gallery("kanal", project="Taiwan")
        self.assertTrue(all(i["project"] == "Taiwan" for i in hanya_taiwan["items"]))

        video = wa.list_gallery("kanal", media_type="video")
        self.assertTrue(all(i["type"] == "video" for i in video["items"]))
        self.assertTrue(any(i["name"] == "final.mp4" for i in video["items"]))

        gambar = wa.list_gallery("kanal", media_type="image")
        self.assertEqual([i["name"] for i in gambar["items"]], ["bahan_9x16.jpg"])

    def test_filter_rasio_nyata_bukan_karangan(self):
        r169 = wa.list_gallery("kanal", ratio="16:9")
        self.assertEqual([i["name"] for i in r169["items"]], ["final.mp4"])

        r916 = wa.list_gallery("kanal", ratio="9:16")
        self.assertEqual([i["name"] for i in r916["items"]], ["bahan_9x16.jpg"])

        r45 = wa.list_gallery("kanal", ratio="4:5")
        self.assertEqual(r45["items"], [])

    def test_zero_sampah_internal(self):
        semua = wa.list_gallery("kanal")
        names = [i["name"] for i in semua["items"]]
        self.assertNotIn("seg_001.mp4", names)
        self.assertNotIn("tmp_note.txt", names)
        self.assertNotIn("plan.json", names)
