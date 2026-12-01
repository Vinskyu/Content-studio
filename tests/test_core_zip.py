"""Tes isi paket runtime studio-core.zip setelah scripts/sync-studio-core.sh.

Kebijakan model wajib ikut ke paket, sedangkan berkas data runtime berisi
kunci/kuota (providers.json, usage_ledger.json) TIDAK boleh ikut.
"""

import os
import shutil
import subprocess
import sys
import unittest
import zipfile

ROOT_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SYNC_SCRIPT = os.path.join(ROOT_DIR, "scripts", "sync-studio-core.sh")
ZIP_PATH = os.path.join(ROOT_DIR, "android", "app", "src", "main", "assets", "studio-core.zip")


class CoreZipTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not os.path.exists(SYNC_SCRIPT):
            raise unittest.SkipTest("skrip sync tidak tersedia")
        sh_bin = shutil.which("sh") or shutil.which("bash") or "/bin/sh"
        proc = subprocess.run([sh_bin, SYNC_SCRIPT], capture_output=True, text=True, timeout=180)
        if proc.returncode != 0:
            raise AssertionError(f"sync gagal: {proc.stderr[-800:]}")
        cls.result = proc
        with zipfile.ZipFile(ZIP_PATH) as archive:
            cls.names = archive.namelist()

    def test_policy_file_is_packaged(self):
        self.assertIn("engine/config/models_policy.json", self.names)

    def test_runtime_data_files_are_not_packaged(self):
        for name in self.names:
            base = os.path.basename(name)
            self.assertNotIn(base, ("providers.json", "usage_ledger.json"), name)
            self.assertNotIn("engine/config/queue.json", name)

    def test_engine_modules_are_packaged(self):
        self.assertIn("engine/model_policy.py", self.names)
        self.assertIn("engine/agent_hub.py", self.names)

    def test_no_local_absolute_paths_in_packaged_policy(self):
        with zipfile.ZipFile(ZIP_PATH) as archive:
            raw = archive.read("engine/config/models_policy.json").decode("utf-8")
        self.assertNotIn("/data/user/", raw)
        self.assertNotIn("/sdcard/", raw)


if __name__ == "__main__":
    unittest.main()
