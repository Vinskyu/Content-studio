"""Helper isolasi tes: setiap tes memakai TemporaryDirectory sendiri.

Tidak ada tes yang boleh menyentuh workspaces/ atau library/ milik repo asli.
Direktori root dipalsukan lewat CONTENTSTUDIO_ROOT + patch eksplisit pada
engine.runtime sehingga aman meski modul lain sudah meng-cache path.
"""

import json
import os
import tempfile
import unittest
from unittest import mock


class IsolatedTest(unittest.TestCase):
    """Base class: root sementara + workspaces/ dan library/ bersih per tes."""

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory(prefix="cs_test_")
        self.root = self._tmp.name
        os.makedirs(os.path.join(self.root, "workspaces"), exist_ok=True)
        os.makedirs(os.path.join(self.root, "library", "sessions"), exist_ok=True)
        self._env = mock.patch.dict(os.environ, {"CONTENTSTUDIO_ROOT": self.root})
        self._env.start()
        self._patches = [
            mock.patch("engine.runtime.get_root_dir", lambda: self.root),
            mock.patch("engine.runtime.get_workspaces_dir",
                       lambda: os.path.join(self.root, "workspaces")),
            mock.patch("engine.runtime.get_cache_dir",
                       lambda: os.path.join(self.root, ".cache")),
            mock.patch("engine.workspace_anchor.get_root_dir", lambda: self.root),
            mock.patch("engine.workspace_anchor.get_workspaces_dir",
                       lambda: os.path.join(self.root, "workspaces")),
            mock.patch("engine.creative_framework.get_root_dir", lambda: self.root),
            mock.patch("engine.creative_framework.get_cache_dir",
                       lambda: os.path.join(self.root, ".cache")),
        ]
        for p in self._patches:
            p.start()

    def tearDown(self):
        for p in reversed(self._patches):
            try:
                p.stop()
            except RuntimeError:
                pass
        self._env.stop()
        self._tmp.cleanup()

    # ------------------------------------------------------------------ util
    @property
    def workspaces_dir(self) -> str:
        return os.path.join(self.root, "workspaces")

    def ws_dir(self, name: str) -> str:
        return os.path.join(self.workspaces_dir, name)

    def make_workspace(self, name: str = "kanal", rules: str = "",
                       anchors=None, confirmed: bool = True) -> str:
        wd = self.ws_dir(name)
        os.makedirs(wd, exist_ok=True)
        if confirmed:
            payload = {
                "version": 1, "name": name, "rules": rules, "rules_version": 1,
                "reference_anchors": anchors or [],
            }
            with open(os.path.join(wd, "workspace.json"), "w", encoding="utf-8") as f:
                json.dump(payload, f)
        return name

    def make_file(self, workspace: str, rel: str, content: str = "x") -> str:
        full = os.path.join(self.ws_dir(workspace), rel)
        os.makedirs(os.path.dirname(full), exist_ok=True) if os.path.dirname(full) else None
        with open(full, "w", encoding="utf-8") as f:
            f.write(content)
        return full
