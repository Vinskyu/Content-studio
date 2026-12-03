"""Tes Galeri 3 Tingkat, Album, Shared Media Reference & Proteksi Hapus (Tahap C)."""

import json
import os

from tests.support import IsolatedTest
from engine import workspace_anchor as wa


class GalleryThreeLevelTest(IsolatedTest):
    def _write(self, rel: str, data: bytes = b"x") -> str:
        full = os.path.join(self.root, rel)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "wb") as f:
            f.write(data)
        return full

    def _seed(self):
        self.make_workspace("kanal", rules="gaya ringkas")
        self.make_workspace("lain", rules="b")
        wa.create_project("kanal", "ProyekA")
        wa.create_project("kanal", "ProyekB")
        wa.create_project("lain", "ProyekC")
        hasil = self._write("workspaces/kanal/projects/ProyekA/renders/hasil.mp4")
        bahan = self._write("workspaces/kanal/projects/ProyekA/assets/bahan.jpg")
        self._write("workspaces/kanal/projects/ProyekA/assets/thumb_bahan.jpg")
        self._write("workspaces/kanal/projects/ProyekA/assets/notes.txt")
        self._write("workspaces/kanal/projects/ProyekA/cache/chunk.json")
        self._write("workspaces/kanal/projects/ProyekA/_attachments/a.png")
        self._write("workspaces/kanal/projects/ProyekA/assets/contact_sheet.jpg")
        self._write("workspaces/kanal/projects/ProyekB/assets/lain.mp4")
        self._write("workspaces/lain/projects/ProyekC/assets/video.mp4")
        self._write("library/media/raw/bersama.jpg")
        return hasil, bahan

    def test_tingkat2_album_dan_isolasi_workspace(self):
        self._seed()
        res = wa.list_workspace_gallery("kanal")
        self.assertEqual(res["status"], "ok")
        self.assertEqual(res["level"], 2)
        album_ids = [a["id"] for a in res["albums"]]
        self.assertIn("semua_hasil_jadi", album_ids)
        self.assertIn("semua_bahan_mentah", album_ids)
        self.assertIn("project:ProyekA", album_ids)
        self.assertIn("project:ProyekB", album_ids)
        # 0 media Workspace lain
        self.assertTrue(all(i["workspace"] == "kanal" for i in res["items"]))
        self.assertEqual(res["total"], 3)

    def test_tingkat2_paginasi_24_default(self):
        self._seed()
        first = wa.list_workspace_gallery("kanal", offset=0, limit=2)
        self.assertEqual(len(first["items"]), 2)
        self.assertTrue(first["has_more"])
        self.assertEqual(first["limit"], 2)
        second = wa.list_workspace_gallery("kanal", offset=2, limit=2)
        self.assertEqual(len(second["items"]), 1)
        self.assertFalse(second["has_more"])
        paths = {i["path"] for i in first["items"]} | {i["path"] for i in second["items"]}
        self.assertEqual(len(paths), 3)

    def test_tingkat1_global_album_lintas_workspace_dan_library(self):
        self._seed()
        res = wa.list_global_gallery()
        self.assertEqual(res["level"], 1)
        self.assertEqual(res["total"], 5)
        workspaces = {i["workspace"] for i in res["items"]}
        self.assertIn("kanal", workspaces)
        self.assertIn("lain", workspaces)
        self.assertTrue(any(i["source"] == "library" for i in res["items"]))
        album_ids = [a["id"] for a in res["albums"]]
        self.assertIn("semua_hasil_jadi", album_ids)
        self.assertIn("workspace:kanal", album_ids)
        filtered = wa.list_global_gallery(album="workspace:lain")
        self.assertEqual(filtered["total"], 1)
        self.assertEqual(filtered["items"][0]["workspace"], "lain")

    def test_0_sampah_di_tiga_tingkat(self):
        hasil, bahan = self._seed()
        results = [
            wa.list_workspace_gallery("kanal", limit=100),
            wa.list_global_gallery(limit=100),
            wa.project_media("kanal", "ProyekA"),
        ]
        junk_tokens = ("thumb_", "contact_sheet", ".json", ".txt", ".md", ".py", ".log", "_attachments", "cache")
        for res in results:
            for item in res["items"]:
                label = (item["name"] + " " + item.get("relative_path", "")).lower()
                for token in junk_tokens:
                    self.assertNotIn(token, label, f"sampah {token} bocor di {label}")

    def test_tingkat3_media_project_milik_dan_referensi(self):
        hasil, bahan = self._seed()
        before = wa.project_media("kanal", "ProyekA")
        self.assertEqual(before["level"], 3)
        self.assertEqual(before["total"], 2)
        self.assertTrue(all(i["bucket"] in ("hasil_jadi", "bahan_mentah") for i in before["items"]))
        reuse = wa.reuse_media(bahan, "kanal", "ProyekB")
        self.assertEqual(reuse["status"], "ok")
        after = wa.project_media("kanal", "ProyekB")
        self.assertEqual(after["total"], 2)  # 1 milik sendiri + 1 referensi
        ref = [i for i in after["items"] if i.get("referenced")]
        self.assertEqual(len(ref), 1)
        self.assertTrue(ref[0]["exists"])


class SharedMediaReuseTest(IsolatedTest):
    def _write(self, rel: str, data: bytes = b"x") -> str:
        full = os.path.join(self.root, rel)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "wb") as f:
            f.write(data)
        return full

    def test_reuse_lintas_workspace_tanpa_duplikasi_fisik(self):
        self.make_workspace("kanal")
        self.make_workspace("lain")
        wa.create_project("kanal", "Sumber")
        wa.create_project("lain", "Tujuan")
        src = self._write("workspaces/kanal/projects/Sumber/assets/klip.mp4")
        size_before = os.path.getsize(src)

        res = wa.reuse_media(src, "lain", "Tujuan")
        self.assertEqual(res["status"], "ok")
        self.assertFalse(res["copied"])
        self.assertTrue(os.path.isfile(src))
        self.assertEqual(os.path.getsize(src), size_before)
        # 0 duplikasi: tidak ada file baru dengan nama sama di Project tujuan
        target_files = []
        for root, _dirs, files in os.walk(wa.project_dir("lain", "Tujuan")):
            target_files.extend(files)
        self.assertNotIn("klip.mp4", target_files)

        refs = wa.load_project_json("lain", "Tujuan")["media_refs"]
        self.assertEqual(len(refs), 1)
        self.assertEqual(refs[0]["path"], os.path.abspath(src))

        again = wa.reuse_media(src, "lain", "Tujuan")
        self.assertTrue(again["duplicate"])
        self.assertEqual(len(wa.load_project_json("lain", "Tujuan")["media_refs"]), 1)

    def test_reuse_menolak_file_sampah(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "Tujuan")
        junk = self._write("workspaces/kanal/projects/Tujuan/cache/tmp.json")
        self.assertEqual(wa.reuse_media(junk, "kanal", "Tujuan")["status"], "error")


class DeleteProtectionTest(IsolatedTest):
    def _write(self, rel: str, data: bytes = b"x") -> str:
        full = os.path.join(self.root, rel)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "wb") as f:
            f.write(data)
        return full

    def test_proteksi_hapus_blocked_lalu_detach_lalu_permanen(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "A")
        wa.create_project("kanal", "B")
        src = self._write("workspaces/kanal/projects/A/assets/klip.mp4")
        wa.reuse_media(src, "kanal", "B")

        report = wa.media_reference_report(src)
        self.assertEqual(report["count"], 1)
        self.assertEqual(report["referenced_by"][0]["project"], "B")

        blocked = wa.delete_gallery_media([src], workspace="kanal", project="A", mode="delete_permanent")
        self.assertEqual(blocked["status"], "blocked")
        self.assertTrue(blocked["blocked"])
        self.assertEqual(len(blocked["referenced_by"]), 1)
        self.assertTrue(os.path.isfile(src))

        detached = wa.delete_gallery_media([src], workspace="kanal", project="B", mode="detach")
        self.assertEqual(detached["status"], "ok")
        self.assertTrue(os.path.isfile(src))
        self.assertEqual(wa.load_project_json("kanal", "B")["media_refs"], [])

        deleted = wa.delete_gallery_media([src], workspace="kanal", project="A", mode="delete_permanent")
        self.assertEqual(deleted["status"], "ok")
        self.assertIn(src, deleted["deleted"])
        self.assertFalse(os.path.isfile(src))

    def test_hapus_file_tak_dipakai_langsung_permanen(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "A")
        src = self._write("workspaces/kanal/projects/A/assets/sendiri.jpg")
        res = wa.delete_gallery_media([src], workspace="kanal", project="A", mode="delete_permanent")
        self.assertEqual(res["status"], "ok")
        self.assertFalse(os.path.isfile(src))


class AgentOnDemandToolTest(IsolatedTest):
    def test_search_gallery_assets_hanya_bahan_mentah_dan_terbatas(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "A")
        for name in ("klip_laut.mp4", "foto_pantai.jpg", "musik.mp3", "catatan.txt"):
            full = os.path.join(self.root, "workspaces/kanal/projects/A/assets", name)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "wb") as f:
                f.write(b"x")

        res = wa.search_gallery_assets(workspace="kanal", query="laut")
        self.assertEqual(res["status"], "ok")
        self.assertEqual(res["scope"], "workspace")
        self.assertEqual(res["returned"], 1)
        self.assertEqual(res["items"][0]["name"], "klip_laut.mp4")
        self.assertIn("tidak pernah dimasukkan ke prompt", res["note"])

        all_raw = wa.list_reusable_raw_media("kanal", limit=2)
        self.assertEqual(all_raw["returned"], 2)
        self.assertEqual(all_raw["total"], 3)
        self.assertTrue(all(i["bucket"] == "bahan_mentah" for i in all_raw["items"]))

    def test_tool_global_tidak_membocorkan_seluruh_daftar(self):
        self.make_workspace("kanal")
        wa.create_project("kanal", "A")
        for i in range(30):
            full = os.path.join(self.root, f"workspaces/kanal/projects/A/assets/klip_{i}.mp4")
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "wb") as f:
                f.write(b"x")
        res = wa.search_gallery_assets(scope="global", limit=5)
        self.assertEqual(res["returned"], 5)
        self.assertEqual(res["total"], 30)
        self.assertEqual(len(res["items"]), 5)
