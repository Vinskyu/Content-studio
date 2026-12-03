"""Tes isolasi sesi: chat per Project, Beranda terisolasi, jembatan, galeri."""

import json
import os

from tests.support import IsolatedTest
from engine import workspace_anchor as wa


class ProjectChatIsolationTest(IsolatedTest):
    def test_chat_dua_project_tidak_saling_bocor(self):
        self.make_workspace("kanal", rules="gaya ringkas")
        self.assertEqual(wa.create_project("kanal", "Rahasia Laut")["status"], "ok")
        self.assertEqual(wa.create_project("kanal", "Kopi Pagi")["status"], "ok")

        wa.append_chat_message("kanal", "Rahasia Laut", "user", "pesan untuk laut")
        wa.append_chat_message("kanal", "Kopi Pagi", "user", "pesan untuk kopi")

        laut = wa.load_chat_json("kanal", "Rahasia Laut")["messages"]
        kopi = wa.load_chat_json("kanal", "Kopi Pagi")["messages"]
        self.assertEqual([m["content"] for m in laut], ["pesan untuk laut"])
        self.assertEqual([m["content"] for m in kopi], ["pesan untuk kopi"])

    def test_chat_workspace_berbeda_terisolasi(self):
        self.make_workspace("kanal", rules="a")
        self.make_workspace("lain", rules="b")
        wa.create_project("kanal", "Proyek Satu")
        wa.create_project("lain", "Proyek Satu")
        wa.append_chat_message("kanal", "Proyek Satu", "user", "isi kanal")
        self.assertEqual(wa.load_chat_json("lain", "Proyek Satu")["messages"], [])

    def test_project_duplikat_ditolak(self):
        self.make_workspace("kanal")
        self.assertEqual(wa.create_project("kanal", "Satu")["status"], "ok")
        self.assertEqual(wa.create_project("kanal", "Satu")["status"], "error")

    def test_chat_json_dibuat_saat_project_dibuat(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "Judul Bebas")
        self.assertTrue(os.path.exists(wa.project_chat_path("kanal", "Judul Bebas")))


class HomeChatIsolationTest(IsolatedTest):
    def test_beranda_terpisah_dari_project(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "Proyek")
        wa.append_home_message("user", "pesan beranda")
        self.assertEqual(
            [m["content"] for m in wa.load_home_chat()["messages"]], ["pesan beranda"]
        )
        self.assertEqual(wa.load_chat_json("kanal", "Proyek")["messages"], [])

    def test_mode_beranda_ditandai(self):
        self.make_workspace("kanal")
        wa.append_home_message("user", "halo")
        self.assertEqual(wa.load_home_chat()["mode"], "tanpa_workspace")


class BridgeToProjectTest(IsolatedTest):
    def test_pesan_beranda_membuat_project_baru_dan_chat_terisolasi(self):
        self.make_workspace("kanal", anchors=[{
            "id": "a1", "source_url": "https://x.test/r", "source_title": "Ref",
            "transcript": "isi", "transcript_mode": "narasi", "domain": "edukasi",
            "mechanics": "tier", "presentation_style": "narasi", "confirmed": True,
        }])
        res = wa.bridge_message_to_workspace("kanal", "Buat seri edukasi laut dalam")
        self.assertEqual(res["status"], "ok")
        project = res["project"]
        self.assertTrue(project)
        self.assertFalse(wa._is_ep_name(project, "kanal"))
        self.assertEqual(res["context"]["anchor_count"], 1)
        messages = wa.load_chat_json("kanal", project)["messages"]
        self.assertEqual(len(messages), 1)
        self.assertIn("laut dalam", messages[0]["content"])

    def test_bridge_ke_workspace_tidak_ada_ditolak(self):
        res = wa.bridge_message_to_workspace("tidak_ada", "buat sesuatu")
        self.assertEqual(res["status"], "error")


class GalleryTest(IsolatedTest):
    def test_file_sampah_internal_tersaring(self):
        self.make_workspace("kanal")
        self.make_file("kanal", "renders/hasil_final.mp4")
        self.make_file("kanal", "assets/bahan_mentah.jpg")
        self.make_file("kanal", "cache/temp_.json")
        self.make_file("kanal", "_attachments/lampiran.jpg")
        self.make_file("kanal", "assets/contact_sheet_1.jpg")
        self.make_file("kanal", "assets/seg_01.png")
        self.make_file("kanal", "assets/thumb_01.jpg")
        self.make_file("kanal", "project.json", "{}")

        res = wa.list_gallery("kanal")
        names = sorted(i["name"] for i in res["items"])
        self.assertEqual(names, ["bahan_mentah.jpg", "hasil_final.mp4"])

    def test_bucket_hasil_jadi_dan_bahan_mentah_dipisah(self):
        self.make_workspace("kanal")
        self.make_file("kanal", "renders/final.mp4")
        self.make_file("kanal", "assets/stok.jpg")
        hasil = wa.list_gallery("kanal", kind="hasil_jadi")["items"]
        bahan = wa.list_gallery("kanal", kind="bahan_mentah")["items"]
        self.assertEqual([i["name"] for i in hasil], ["final.mp4"])
        self.assertEqual([i["name"] for i in bahan], ["stok.jpg"])

    def test_galeri_workspace_tidak_ada_kosong(self):
        res = wa.list_gallery("tidak_ada")
        self.assertEqual(res["total"], 0)


class ProjectMenuTest(IsolatedTest):
    def test_rename_project_memindahkan_folder_tanpa_sampah(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "Kopi Pagi")
        wa.append_chat_message("kanal", "Kopi Pagi", "user", "halo kopi")
        res = wa.rename_project("kanal", "Kopi Pagi", "Kopi Sore")
        self.assertEqual(res["status"], "ok")
        self.assertFalse(os.path.isdir(wa.project_dir("kanal", "Kopi Pagi")))
        self.assertTrue(os.path.isdir(wa.project_dir("kanal", "Kopi Sore")))
        self.assertEqual(
            [m["content"] for m in wa.load_chat_json("kanal", "Kopi Sore")["messages"]],
            ["halo kopi"],
        )

    def test_rename_project_menolak_nama_eps(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "Kopi Pagi")
        res = wa.rename_project("kanal", "Kopi Pagi", "EPS 12")
        self.assertEqual(res["status"], "error")
        self.assertTrue(os.path.isdir(wa.project_dir("kanal", "Kopi Pagi")))

    def test_delete_project_hanya_di_dalam_workspace(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "Kopi Pagi")
        res = wa.delete_project("kanal", "Kopi Pagi")
        self.assertEqual(res["status"], "ok")
        self.assertFalse(os.path.isdir(wa.project_dir("kanal", "Kopi Pagi")))
        self.assertEqual(wa.delete_project("kanal", "Kopi Pagi")["status"], "error")

    def test_simpan_aturan_workspace(self):
        self.make_workspace("kanal")
        saved = wa.save_workspace_json("kanal", {"rules": "gaya ringkas"}, confirmed=True)
        self.assertEqual(saved["status"], "ok")
        self.assertEqual(wa.load_workspace_json("kanal")["rules"], "gaya ringkas")
