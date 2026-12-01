#!/usr/bin/env python3
"""Pilihan agen per proyek: satu sakelar Auto gratis + tingkat pemikiran.

Sumber kebenaran ada di `workspaces/<proyek>/project.json` pada kunci
`agent_selection`, sehingga pilihan bertahan setelah aplikasi ditutup dan
setiap cabang proyek punya pilihannya sendiri.

Kunci yang dipakai:
- `agent`/`model`: pilihan manual (hanya berlaku saat auto_free mati)
- `auto_free`: default true; saat hidup, model berbayar tidak pernah dipilih
- `thinking`: "auto" | "off" | "low" | "medium" | "high" (default "auto")
- `paid_confirmed`: daftar "provider/model" yang sudah dikonfirmasi berbayar
"""

import json
import os
import sys
import threading
from typing import Any, Dict, Optional

_SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
if sys.path and sys.path[0] == _SCRIPT_DIR:
    sys.path.pop(0)
_ROOT_DIR = os.path.dirname(_SCRIPT_DIR)
if _ROOT_DIR not in sys.path:
    sys.path.append(_ROOT_DIR)

from engine import model_policy
from engine.runtime import get_root_dir

_LOCK = threading.RLock()

DEFAULTS: Dict[str, Any] = {
    "agent": "auto",
    "model": "",
    "auto_free": True,
    "thinking": "auto",
    "paid_confirmed": [],
}


def safe_name(workspace: str) -> str:
    name = os.path.basename(str(workspace or "").strip())
    if name in ("", ".", "..") or "/" in name or "\\" in name:
        return ""
    return name


def project_path(workspace: str) -> str:
    name = safe_name(workspace)
    if not name:
        return ""
    return os.path.join(get_root_dir(), "workspaces", name, "project.json")


def _read(workspace: str) -> Dict[str, Any]:
    path = project_path(workspace)
    if not path or not os.path.exists(path):
        return {}
    try:
        with open(path, "r", encoding="utf-8") as handle:
            data = json.load(handle)
    except Exception:
        return {}
    return data if isinstance(data, dict) else {}


def normalize(selection: Optional[Dict[str, Any]]) -> Dict[str, Any]:
    sel = selection if isinstance(selection, dict) else {}
    out = dict(DEFAULTS)
    out["agent"] = str(sel.get("agent") or "auto").strip() or "auto"
    out["model"] = str(sel.get("model") or "").strip()
    out["auto_free"] = bool(sel.get("auto_free", True))
    level = str(sel.get("thinking") or "auto").strip().lower()
    allowed = ["auto"] + list(model_policy.thinking_policy()["order"])
    out["thinking"] = level if level in allowed else "auto"
    confirmed = sel.get("paid_confirmed")
    out["paid_confirmed"] = [str(x) for x in confirmed] if isinstance(confirmed, list) else []
    return out


def options(workspace: str) -> Dict[str, Any]:
    """Pilihan efektif proyek; workspace kosong memakai default (Auto gratis ON)."""
    raw = _read(workspace).get("agent_selection")
    return normalize(raw if isinstance(raw, dict) else None)


def auto_free_enabled(workspace: str) -> bool:
    return bool(options(workspace)["auto_free"])


def thinking_choice(workspace: str) -> str:
    return str(options(workspace)["thinking"])


def paid_key(provider: str, model: str) -> str:
    return f"{str(provider or '').lower()}/{str(model or '').strip()}"


def is_paid_confirmed(workspace: str, provider: str, model: str) -> bool:
    return paid_key(provider, model) in options(workspace)["paid_confirmed"]


def save(workspace: str, patch: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Gabungkan patch ke agent_selection lalu tulis project.json secara atomik."""
    path = project_path(workspace)
    if not path or not os.path.exists(path):
        return {}
    with _LOCK:
        try:
            with open(path, "r", encoding="utf-8") as handle:
                data = json.load(handle)
        except Exception:
            return {}
        if not isinstance(data, dict):
            return {}
        current = normalize(data.get("agent_selection"))
        incoming = patch if isinstance(patch, dict) else {}
        for key in ("agent", "model", "auto_free", "thinking", "paid_confirmed"):
            if key in incoming:
                current[key] = incoming[key]
        current = normalize(current)
        data["agent_selection"] = current
        try:
            tmp = f"{path}.tmp"
            with open(tmp, "w", encoding="utf-8") as handle:
                json.dump(data, handle, ensure_ascii=False, indent=2)
            os.replace(tmp, path)
        except OSError:
            return {}
        return current


def confirm_paid(workspace: str, provider: str, model: str) -> Dict[str, Any]:
    """Konfirmasi satu kali per model berbayar, disimpan per proyek."""
    current = options(workspace)
    key = paid_key(provider, model)
    confirmed = current["paid_confirmed"]
    if key and key not in confirmed:
        confirmed = confirmed + [key]
    return save(workspace, {"paid_confirmed": confirmed})
