#!/usr/bin/env python3
"""
ContentStudio Workspace Anchor, Project & Isolasi Sesi (engine/workspace_anchor.py)
V3.7 - Fondasi Referensi Jangkar + hierarki data + isolasi sesi + gate anti-asumsi
+ Pre-Execution Alignment Check + penamaan bebas.

Struktur di suatu workspace `W` atau `workspaces/<W>/`:
  * workspace.json          -> Aturan Workspace (rules) + reference_anchors[]
  * references_anchor.json -> opsional, sumber jangkar terpisah (jika dipisah)
  * projects/<P>/project.json -> spec Project (1 Project = 1 sesi produksi)
  * projects/<P>/chat.json     -> riwayat chat TERISOLASI per Project
  * projects/<P>/publish_kit.json -> 1 Hasil Jadi: judul/deskripsi/tag (Siap Upload)

Sesi Beranda ("Tanpa Workspace") terisolasi di library/sessions/home/ và
chat.json Beranda di library/sessions/home/chat.json (tidak pernah baca Project
lain atau Workspace lain).
"""

import os
import re
import sys
import json
import shutil
import time
from datetime import datetime
from typing import Any, Dict, List, Optional, Tuple

from engine.runtime import get_root_dir, get_workspaces_dir


# ============================================================================
# Konstanta & batasan naming
# ============================================================================

ANCHOR_FILENAME = "references_anchor.json"
WORKSPACE_FILENAME = "workspace.json"
PROJECT_FILENAME = "project.json"
CHAT_FILENAME = "chat.json"
PUBLISH_KIT_FILENAME = "publish_kit.json"
PROPOSAL_FILENAME = "proposal.json"

MAX_ANCHOR_TRANSCRIPT_CHARS = 15000
MAX_PROJECT_TITLE = 120
EPS_PATTERN = re.compile(r"^(eps[\s_-]*\d+|\d+[\s_-]*eps|episode\s*\d+|ep\s*\d+)", re.IGNORECASE)

# file sampah internal yang WAJIB disaring dari galeri
JUNK_FILENAMES = {
    "_attachments", "cache", "tmp", "segments", "contact_sheet",
    "contact_sheet_small", "contact_sheet_large",
}
JUNK_PREFIXES = ("seg_", "temp_", "thumb_")
JUNK_EXTENSIONS = {".json", ".txt", ".py", ".log", ".md", ".gitkeep"}


# ============================================================================
# Lokasi file
# ============================================================================

def workspace_dir(name: str) -> str:
    return os.path.join(get_workspaces_dir(), _safe_name(name))


def workspace_project_path(name: str) -> str:
    return os.path.join(workspace_dir(name), PROJECT_FILENAME)


def workspace_chat_path(name: str) -> str:
    return os.path.join(workspace_dir(name), CHAT_FILENAME)


def workspace_anchor_path(name: str) -> str:
    return os.path.join(workspace_dir(name), ANCHOR_FILENAME)


def workspace_rules_path(name: str) -> str:
    return os.path.join(workspace_dir(name), WORKSPACE_FILENAME)


def project_dir(workspace: str, project: str) -> str:
    return os.path.join(workspace_dir(workspace), "projects", _safe_name(project))


def project_json_path(workspace: str, project: str) -> str:
    return os.path.join(project_dir(workspace, project), PROJECT_FILENAME)


def project_chat_path(workspace: str, project: str) -> str:
    return os.path.join(project_dir(workspace, project), CHAT_FILENAME)


def project_publish_kit_path(workspace: str, project: str) -> str:
    return os.path.join(project_dir(workspace, project), PUBLISH_KIT_FILENAME)


def proposal_path(workspace: str) -> str:
    return os.path.join(workspace_dir(workspace), PROPOSAL_FILENAME)


def _safe_name(value: str) -> str:
    clean = re.sub(r"[^a-zA-Z0-9._-]+", "_", (value or "").strip())
    return clean or "default"


# ============================================================================
# Workspace JSON (Aturan + Referensi Jangkar opsional)
# ============================================================================

def default_workspace_json() -> Dict[str, Any]:
    return {
        "version": 1,
        "name": "",
        "rules": "",            # Aturan Workspace (teks bebas)
        "rules_version": 1,
        "reference_anchors": [],   # [{id, source_url, source_title, transcript, transcript_mode, domain, mechanics, presentation_style, confirmed}]
        "created_at": datetime.now().isoformat(),
        "updated_at": datetime.now().isoformat(),
    }


def load_workspace_json(name: str) -> Dict[str, Any]:
    path = workspace_rules_path(name)
    if not os.path.exists(path):
        return default_workspace_json()
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if not isinstance(data, dict):
            return default_workspace_json()
        out = default_workspace_json()
        out.update({k: v for k, v in data.items() if k in out})
        out["reference_anchors"] = _normalize_anchor_list(data.get("reference_anchors"))
        out["rules"] = str(data.get("rules") or "")
        out["rules_version"] = int(data.get("rules_version") or 1)
        out["name"] = _safe_name(name)
        out["updated_at"] = datetime.now().isoformat()
        return out
    except Exception:
        return default_workspace_json()


def is_workspace_confirmed(name: str) -> bool:
    """Workspace dianggap terkonfirmasi bila workspace.json sudah pernah ditulis."""
    return os.path.exists(workspace_rules_path(name))


def save_workspace_json(name: str, payload: Dict[str, Any], confirmed: bool = False) -> Dict[str, Any]:
    """
    Simpan workspace.json. Aturan/Referensi Jangkar TIDAK boleh ditulis langsung
    ke Workspace yang belum dikonfirmasi — jalurnya wajib lewat proposal.json +
    confirm_proposal_to_workspace().
    """
    if not confirmed and not is_workspace_confirmed(name):
        wants_rules = bool(str(payload.get("rules") or "").strip())
        wants_anchors = bool(payload.get("reference_anchors"))
        if wants_rules or wants_anchors:
            return {
                "status": "error",
                "blocked": True,
                "message": "Workspace belum dikonfirmasi. Simpan draf ke proposal.json, "
                           "lalu panggil proposal-confirm.",
            }
    ws = load_workspace_json(name)
    ws["rules"] = str(payload.get("rules") or ws["rules"] or "").strip()
    ws["rules_version"] = int(payload.get("rules_version") or ws["rules_version"] or 1)
    anchors = _normalize_anchor_list(payload.get("reference_anchors"))
    if anchors:
        ws["reference_anchors"] = anchors
    ws["name"] = _safe_name(name)
    ws["updated_at"] = datetime.now().isoformat()
    path = workspace_rules_path(name)
    tmp = path + ".tmp"
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(ws, f, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
        return {"status": "ok", "workspace": ws["name"], "reference_anchors_count": len(ws["reference_anchors"])}
    except Exception as e:
        return {"status": "error", "message": str(e)}


def _normalize_anchor_list(items: Any) -> List[Dict[str, Any]]:
    if not isinstance(items, list):
        return []
    out = []
    for it in items:
        if not isinstance(it, dict):
            continue
        a = {
            "id": str(it.get("id") or _anchor_id(it)),
            "source_url": str(it.get("source_url") or "").strip(),
            "source_title": str(it.get("source_title") or "").strip(),
            "transcript": str(it.get("transcript") or "").strip(),
            "transcript_mode": str(it.get("transcript_mode") or "narasi").strip() or "narasi",
            "domain": str(it.get("domain") or "").strip(),
            "mechanics": str(it.get("mechanics") or "").strip(),
            "presentation_style": str(it.get("presentation_style") or "").strip(),
            "confirmed": bool(it.get("confirmed", False)),
            "created_at": str(it.get("created_at") or datetime.now().isoformat()),
        }
        if a["transcript_mode"] not in ("narasi", "tanpa_narasi"):
            a["transcript_mode"] = "narasi"
        out.append(a)
    # deduplikat berdasar source_url non-kosong
    seen = {}
    for a in out:
        key = a["source_url"].lower() or a["id"]
        if key and key not in seen:
            seen[key] = a
    return list(seen.values())


def _anchor_id(it: Dict[str, Any]) -> str:
    ts = int(time.time() * 1000)
    return f"anchor_{ts}_{abs(hash(str(it))) % 100000}"


# ============================================================================
# Referensi Jangkar: transkrip + pembedahan 3 dimensi + konfirmasi
# ============================================================================

def add_reference_anchor(
    workspace: str,
    source_url: str,
    source_title: str = "",
    transcript: str = "",
    transcript_mode: str = "narasi",
    domain: str = "",
    mechanics: str = "",
    presentation_style: str = "",
    confirmed: bool = False,
) -> Dict[str, Any]:
    """
    Tambah/edit satu Referensi Jangkar di Workspace (opsional).
    Standar transkrip & pembedahan 3 dimensi diterapkan di sini (bukan di UI).
    """
    ws = load_workspace_json(workspace)
    # Transkrip bersih & terstruktur
    transcript = _clean_transcript(transcript, transcript_mode)
    if transcript and len(transcript) > MAX_ANCHOR_TRANSCRIPT_CHARS:
        transcript = transcript[:MAX_ANCHOR_TRANSCRIPT_CHARS].rstrip() + "...[dipotong]"

    anchor = {
        "id": _anchor_id({"source_url": source_url, "source_title": source_title}),
        "source_url": source_url.strip(),
        "source_title": _clean_line(source_title),
        "transcript": transcript,
        "transcript_mode": transcript_mode if transcript_mode in ("narasi", "tanpa_narasi") else ("tanpa_narasi" if not transcript or transcript_mode == "tanpa_narasi" else "narasi"),
        "domain": _clean_line(domain),
        "mechanics": _clean_line(mechanics),
        "presentation_style": _clean_line(presentation_style),
        "confirmed": bool(confirmed),
        "created_at": datetime.now().isoformat(),
    }
    # Jika user belum memberi domain/mechanics/presentation, tandai kosong
    # (agen nanti bisa mengisi setelah konfirmasi / riset mandiri).
    return _mutate_anchors(
        workspace,
        lambda items: (_normalize_anchor_list(list(items) + [anchor]), {"anchor": anchor}),
    )


def _mutate_anchors(workspace: str, mutate_fn: Any) -> Dict[str, Any]:
    """
    Satu jalur mutasi Referensi Jangkar:
    * Workspace BELUM dikonfirmasi → tulis ke proposal.json (workspace.json utuh).
    * Workspace SUDAH dikonfirmasi → tulis ke workspace.json.
    """
    try:
        if is_workspace_confirmed(workspace):
            ws = load_workspace_json(workspace)
            anchors, extra = mutate_fn(list(ws.get("reference_anchors") or []))
            ws["reference_anchors"] = anchors
            ws["updated_at"] = datetime.now().isoformat()
            path = workspace_rules_path(workspace)
            tmp = path + ".tmp"
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(ws, f, indent=2, ensure_ascii=False)
            os.replace(tmp, path)
            return {"status": "ok", "workspace": ws["name"], "target": "workspace.json", **extra}

        proposal = load_proposal(workspace) or {
            "version": 1, "workspace": _safe_name(workspace), "rules": "",
            "rules_version": 1, "reference_anchors": [], "mode": "creative",
        }
        anchors, extra = mutate_fn(list(proposal.get("reference_anchors") or []))
        proposal["reference_anchors"] = anchors
        saved = save_proposal(workspace, proposal)
        if saved.get("status") != "ok":
            return saved
        return {
            "status": "ok", "workspace": _safe_name(workspace), "target": "proposal.json",
            "needs_confirmation": True,
            "message": "Draf disimpan di proposal.json. Konfirmasi untuk menulis ke workspace.json.",
            **extra,
        }
    except Exception as e:
        return {"status": "error", "message": str(e)}


def edit_reference_anchor(workspace: str, anchor_id: str, patch: Dict[str, Any]) -> Dict[str, Any]:
    def _apply(items: List[Dict[str, Any]]) -> Tuple[List[Dict[str, Any]], Dict[str, Any]]:
        found = None
        for a in items:
            if a["id"] == anchor_id:
                found = a
                break
        if not found:
            raise KeyError(f"Referensi Jangkar '{anchor_id}' tidak ditemukan.")
        if patch.get("transcript") is not None:
            found["transcript"] = _clean_transcript(patch["transcript"], found["transcript_mode"])
        if patch.get("transcript_mode") is not None:
            found["transcript_mode"] = patch["transcript_mode"] if patch["transcript_mode"] in ("narasi", "tanpa_narasi") else found["transcript_mode"]
        for key in ("source_url", "source_title", "domain", "mechanics", "presentation_style"):
            if patch.get(key) is not None:
                found[key] = _clean_line(patch[key]) if isinstance(patch[key], str) else found[key]
        found["confirmed"] = bool(patch.get("confirmed", found.get("confirmed", False)))
        return _normalize_anchor_list(items), {"anchor": found}

    try:
        return _mutate_anchors(workspace, _apply)
    except KeyError as e:
        return {"status": "error", "message": str(e.args[0] if e.args else e)}


def remove_reference_anchor(workspace: str, anchor_id: str) -> Dict[str, Any]:
    return _mutate_anchors(
        workspace,
        lambda items: ([a for a in items if a["id"] != anchor_id], {"removed_id": anchor_id}),
    )


def _clean_transcript(text: str, mode: str) -> str:
    text = _clean_line(text or "")
    if mode == "tanpa_narasi" and not text:
        return ""
    return text


def _clean_line(text: str) -> str:
    if not text:
        return ""
    text = re.sub(r"[\r\n]+", " ", text)
    text = re.sub(r"[ \t]+", " ", text)
    return text.strip()


def anchors_for_workspace(workspace: str) -> List[Dict[str, Any]]:
    return load_workspace_json(workspace).get("reference_anchors", [])


def anchor_summary_for_project(workspace: str) -> Dict[str, Any]:
    """
    Ringkasan Referensi Jangkar + Aturan Workspace yang diwariskan ke Project.
    """
    ws = load_workspace_json(workspace)
    anchors = ws.get("reference_anchors", [])
    return {
        "workspace": ws["name"],
        "rules": ws.get("rules", ""),
        "rules_version": ws.get("rules_version", 1),
        "anchor_count": len(anchors),
        "anchors": [
            {
                "id": a["id"],
                "source_url": a["source_url"],
                "source_title": a["source_title"],
                "transcript_mode": a["transcript_mode"],
                "transcript_length": len(a["transcript"]),
                "domain": a["domain"],
                "mechanics": a["mechanics"],
                "presentation_style": a["presentation_style"],
                "confirmed": a["confirmed"],
            }
            for a in anchors
        ],
    }


# ============================================================================
# Project (Multi-Project per Workspace) + chat.json terisolasi
# ============================================================================

def default_project_json(project: str, workspace: str) -> Dict[str, Any]:
    return {
        "version": 1,
        "name": _safe_name(project),
        "workspace": _safe_name(workspace),
        "title": _safe_name(project),
        "aspect_ratio": "9:16",
        "format_scale": "short",
        "stage": "script",
        "scenes": [],
        "audio": {"vo_file": None, "bgm_file": None, "bgm_volume": 0.18},
        "output_file": None,
        "publish_kit": None,
        "media_refs": [],
        "created_at": datetime.now().isoformat(),
        "updated_at": datetime.now().isoformat(),
    }


def load_project_json(workspace: str, project: str) -> Dict[str, Any]:
    path = project_json_path(workspace, project)
    if not os.path.exists(path):
        return default_project_json(project, workspace)
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if not isinstance(data, dict):
            return default_project_json(project, workspace)
        p = default_project_json(project, workspace)
        p.update({k: v for k, v in data.items() if k in p})
        p["workspace"] = _safe_name(workspace)
        p["name"] = _safe_name(project)
        p["updated_at"] = datetime.now().isoformat()
        return p
    except Exception:
        return default_project_json(project, workspace)


def save_project_json(workspace: str, project: str, payload: Dict[str, Any]) -> Dict[str, Any]:
    p = load_project_json(workspace, project)
    p["title"] = str(payload.get("title") or p.get("title") or p["name"] or "").strip()[:MAX_PROJECT_TITLE] or p["name"]
    p["aspect_ratio"] = str(payload.get("aspect_ratio") or p.get("aspect_ratio") or "9:16").strip() or "9:16"
    p["format_scale"] = str(payload.get("format_scale") or p.get("format_scale") or "short").strip() or "short"
    p["stage"] = str(payload.get("stage") or p.get("stage") or "script").strip() or "script"
    for key in ("scenes", "audio", "output_file", "publish_kit", "media_refs"):
        if key in payload and isinstance(payload[key], (dict, list)) and payload[key] is not None:
            p[key] = payload[key]
    p["workspace"] = _safe_name(workspace)
    p["name"] = _safe_name(project)
    p["updated_at"] = datetime.now().isoformat()
    path = project_json_path(workspace, project)
    tmp = path + ".tmp"
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(p, f, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
        return {"status": "ok", "project": p["name"], "workspace": p["workspace"]}
    except Exception as e:
        return {"status": "error", "message": str(e)}


def create_project(workspace: str, project: str) -> Dict[str, Any]:
    """
    Buat 1 Project di dalam Workspace + inisialisasi chat.json terisolasi.
    Penamaan bebas: DILARANG nama otomatis berpola eps (kecuali tertulis di
    Aturan Workspace). Gunakan judul singkat sesuai topik nyata.
    """
    project = _safe_name(project)
    if _is_ep_name(project, workspace):
        return {"status": "error", "message": "Nama Project tidak boleh berpola 'eps' otomatis. Gunakan judul singkat sesuai topik."}
    pj_path = project_json_path(workspace, project)
    if os.path.exists(pj_path):
        return {"status": "error", "message": f"Project '{project}' sudah ada di Workspace '{workspace}'."}
    # Simpan project.json
    pj = default_project_json(project, workspace)
    tmp = pj_path + ".tmp"
    try:
        os.makedirs(os.path.dirname(pj_path), exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(pj, f, indent=2, ensure_ascii=False)
        os.replace(tmp, pj_path)
    except Exception as e:
        return {"status": "error", "message": str(e)}
    # Inisialisasi chat.json terisolasi per Project
    chat = default_chat_json(workspace, project)
    cpath = project_chat_path(workspace, project)
    ctmp = cpath + ".tmp"
    try:
        os.makedirs(os.path.dirname(cpath), exist_ok=True)
        with open(ctmp, "w", encoding="utf-8") as f:
            json.dump(chat, f, indent=2, ensure_ascii=False)
        os.replace(ctmp, cpath)
    except Exception as e:
        return {"status": "error", "message": f"Project dibuat tapi gagal inisialisasi chat: {e}"}
    return {"status": "ok", "project": project, "workspace": workspace, "message": f"Project '{project}' dibuat. chat.json terisolasi siap."}


def rename_project(workspace: str, project: str, new_name: str) -> Dict[str, Any]:
    """Ubah nama Project: folder lama dipindah, 0 folder sampah tersisa."""
    old = _safe_name(project)
    check = validate_project_name(new_name, workspace)
    if not check.get("ok"):
        return {"status": "error", "message": check.get("message") or "Nama Project tidak valid."}
    new = _safe_name(new_name)
    if new == old:
        return {"status": "ok", "project": old, "previous": old, "workspace": _safe_name(workspace), "message": "Nama Project tidak berubah."}
    src = project_dir(workspace, old)
    dst = project_dir(workspace, new)
    if not os.path.isdir(src):
        return {"status": "error", "message": f"Project '{old}' tidak ditemukan."}
    if os.path.isdir(dst):
        return {"status": "error", "message": f"Project '{new}' sudah ada di Workspace ini."}
    try:
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        os.replace(src, dst)
    except Exception as e:
        return {"status": "error", "message": str(e)}
    try:
        pj = load_project_json(workspace, new)
        pj["name"] = new
        save_project_json(workspace, new, pj)
        chat = load_chat_json(workspace, new)
        chat["project"] = new
        save_chat_json(workspace, new, chat.get("messages", []))
    except Exception:
        pass
    return {
        "status": "ok", "project": new, "previous": old, "workspace": _safe_name(workspace),
        "message": f"Project '{old}' diubah menjadi '{new}'.",
    }


def delete_project(workspace: str, project: str) -> Dict[str, Any]:
    """Hapus 1 Project beserta chat/publish kit-nya (hanya di dalam Workspace)."""
    name = _safe_name(project)
    base = os.path.join(workspace_dir(workspace), "projects")
    target = project_dir(workspace, name)
    if not os.path.abspath(target).startswith(os.path.abspath(base) + os.sep):
        return {"status": "error", "message": "Target hapus tidak valid."}
    if not os.path.isdir(target):
        return {"status": "error", "message": f"Project '{name}' tidak ditemukan."}
    try:
        shutil.rmtree(target)
    except Exception as e:
        return {"status": "error", "message": str(e)}
    return {
        "status": "ok", "workspace": _safe_name(workspace), "deleted": name,
        "message": f"Project '{name}' dan seluruh isinya dihapus.",
    }


def validate_project_name(project: str, workspace: str = "") -> Dict[str, Any]:
    """Validasi penamaan Project bebas (anti pola 'eps' otomatis)."""
    name = (project or "").strip()
    if not name:
        return {"status": "error", "ok": False, "message": "Nama Project kosong."}
    if len(name) > MAX_PROJECT_TITLE:
        return {"status": "error", "ok": False, "message": f"Nama Project maksimal {MAX_PROJECT_TITLE} karakter."}
    if _is_ep_name(name, workspace):
        return {
            "status": "error", "ok": False, "name": name,
            "message": "Nama Project tidak boleh berpola 'eps' otomatis. Gunakan judul singkat sesuai topik.",
        }
    return {"status": "ok", "ok": True, "name": _safe_name(name), "message": "Nama Project valid."}


def _is_ep_name(project: str, workspace: str) -> bool:
    """True hanya bila nama berpola 'eps otomatis' (bukan sekadar nama biasa)."""
    if not EPS_PATTERN.match(project or ""):
        return False
    # Kecualikan bila Aturan Workspace secara eksplisit mewajibkan pola tersebut
    ws = load_workspace_json(workspace)
    rules_lower = (ws.get("rules") or "").lower()
    if "eps" in rules_lower and "wajib" in rules_lower:
        return False
    return True


# ============================================================================
# chat.json terisolasi per Project + sesi Beranda
# ============================================================================

def default_chat_json(workspace: str, project: str) -> Dict[str, Any]:
    return {
        "version": 1,
        "workspace": _safe_name(workspace),
        "project": _safe_name(project),
        "messages": [],
        "created_at": datetime.now().isoformat(),
        "updated_at": datetime.now().isoformat(),
    }


def load_chat_json(workspace: str, project: str) -> Dict[str, Any]:
    path = project_chat_path(workspace, project)
    if not os.path.exists(path):
        return default_chat_json(workspace, project)
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if not isinstance(data, dict):
            return default_chat_json(workspace, project)
        c = default_chat_json(workspace, project)
        c.update({k: v for k, v in data.items() if k in c})
        c["workspace"] = _safe_name(workspace)
        c["project"] = _safe_name(project)
        c["messages"] = _normalize_messages(data.get("messages"))
        c["updated_at"] = datetime.now().isoformat()
        return c
    except Exception:
        return default_chat_json(workspace, project)


def save_chat_json(workspace: str, project: str, messages: List[Dict[str, Any]], append: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Simpan chat.json terisolasi (HARAM baca Project lain/Workspace lain)."""
    path = project_chat_path(workspace, project)
    chat = load_chat_json(workspace, project)
    if append:
        chat["messages"] = _normalize_messages(chat["messages"] + [append])
    else:
        chat["messages"] = _normalize_messages(messages)
    chat["workspace"] = _safe_name(workspace)
    chat["project"] = _safe_name(project)
    chat["updated_at"] = datetime.now().isoformat()
    tmp = path + ".tmp"
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(chat, f, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
        return {"status": "ok", "project": chat["project"], "workspace": chat["workspace"], "message_count": len(chat["messages"])}
    except Exception as e:
        return {"status": "error", "message": str(e)}


def _normalize_messages(items: Any) -> List[Dict[str, Any]]:
    if not isinstance(items, list):
        return []
    out = []
    for m in items:
        if not isinstance(m, dict):
            continue
        role = str(m.get("role") or "user").strip()
        content = str(m.get("content") or "").strip()
        if not content:
            continue
        out.append({"role": "user" if role in ("user", "user") else "assistant", "content": content, "time": str(m.get("time") or datetime.now().isoformat())})
    return out


def append_chat_message(workspace: str, project: str, role: str, content: str, meta: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Tambah 1 pesan ke chat.json Project (isolasi mutlak)."""
    if workspace and workspace.lower() != "tanpa_workspace" and not os.path.isdir(workspace_dir(workspace)):
        return {"status": "error", "message": f"Workspace '{workspace}' tidak ditemukan."}
    chat = load_chat_json(workspace, project)
    msg = {"role": "user" if role.lower() == "user" else "assistant", "content": str(content or "").strip(), "time": datetime.now().isoformat()}
    if meta:
        msg["meta"] = meta
    chat["messages"] = _normalize_messages(chat["messages"] + [msg])
    chat["updated_at"] = datetime.now().isoformat()
    path = project_chat_path(workspace, project)
    tmp = path + ".tmp"
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(chat, f, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
        return {"status": "ok", "project": chat["project"], "workspace": chat["workspace"], "message_count": len(chat["messages"])}
    except Exception as e:
        return {"status": "error", "message": str(e)}


# ============================================================================
# Sesi Beranda (Tanpa Workspace) yang terisolasi
# ============================================================================

def home_chat_path() -> str:
    return os.path.join(get_root_dir(), "library", "sessions", "home", CHAT_FILENAME)


def load_home_chat() -> Dict[str, Any]:
    path = home_chat_path()
    if not os.path.exists(path):
        return {"version": 1, "mode": "tanpa_workspace", "messages": [], "created_at": datetime.now().isoformat(), "updated_at": datetime.now().isoformat()}
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if not isinstance(data, dict):
            return {"version": 1, "mode": "tanpa_workspace", "messages": []}
        out = {"version": 1, "mode": "tanpa_workspace", "messages": _normalize_messages(data.get("messages")), "created_at": str(data.get("created_at") or datetime.now().isoformat()), "updated_at": datetime.now().isoformat()}
        return out
    except Exception:
        return {"version": 1, "mode": "tanpa_workspace", "messages": []}


def save_home_chat(messages: List[Dict[str, Any]], append: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    path = home_chat_path()
    home = load_home_chat()
    if append:
        home["messages"] = _normalize_messages(home["messages"] + [append])
    else:
        home["messages"] = _normalize_messages(messages)
    home["updated_at"] = datetime.now().isoformat()
    tmp = path + ".tmp"
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(home, f, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
        return {"status": "ok", "message_count": len(home["messages"])}
    except Exception as e:
        return {"status": "error", "message": str(e)}


def append_home_message(role: str, content: str, meta: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    msg = {"role": "user" if role.lower() == "user" else "assistant", "content": str(content or "").strip(), "time": datetime.now().isoformat()}
    if meta:
        msg["meta"] = meta
    return save_home_chat(None, append=msg)


# ============================================================================
# Kartu Usulan Workspace (proposal.json) — blokir tulis langsung
# ============================================================================

def save_proposal(workspace: str, proposal: Dict[str, Any]) -> Dict[str, Any]:
    """
    Simpan draf [WORKSPACE_PROPOSAL] sebagai proposal.json.
    workspace.json HANYA boleh ditulis lewat endpoint konfirmasi.
    """
    existing = load_proposal(workspace)
    if "reference_anchors" not in proposal and existing:
        proposal["reference_anchors"] = existing.get("reference_anchors", [])
    proposal = {
        "version": 1,
        "workspace": _safe_name(workspace),
        "rules": str(proposal.get("rules") or "").strip(),
        "rules_version": int(proposal.get("rules_version") or 1),
        "reference_anchors": _normalize_anchor_list(proposal.get("reference_anchors")),
        "mode": proposal.get("mode", "creative") or "creative",
        "created_at": datetime.now().isoformat(),
    }
    path = proposal_path(workspace)
    tmp = path + ".tmp"
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(proposal, f, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
        return {"status": "ok", "workspace": proposal["workspace"], "draf_simpan": True}
    except Exception as e:
        return {"status": "error", "message": str(e)}


def load_proposal(workspace: str) -> Dict[str, Any]:
    path = proposal_path(workspace)
    if not os.path.exists(path):
        return {}
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if not isinstance(data, dict):
            return {}
        data["reference_anchors"] = _normalize_anchor_list(data.get("reference_anchors"))
        return data
    except Exception:
        return {}


def confirm_proposal_to_workspace(workspace: str) -> Dict[str, Any]:
    """
    Jalur resmi: konfirmasi proposal.json → tulis workspace.json.
    Blokir penulisan langsung tanpa konfirmasi.
    """
    proposal = load_proposal(workspace)
    if not proposal:
        return {"status": "error", "message": "Tidak ada draf proposal untuk dikonfirmasi."}
    payload = {
        "rules": proposal.get("rules", ""),
        "rules_version": proposal.get("rules_version", 1),
        "reference_anchors": proposal.get("reference_anchors", []),
    }
    return save_workspace_json(workspace, payload, confirmed=True)


# ============================================================================
# Gate Anti-Asumsi & Pre-Execution Alignment Check
# ============================================================================

def is_instructions_clear(user_prompt: str, workspace: str, project: str = "") -> Tuple[bool, str]:
    """
    Return (jelas, alasan).
    Jelas = instruksi eksplisit user sudah cukup, atau sudah terkunci oleh
    Aturan + Referensi Jangkar Workspace.
    """
    prompt = (user_prompt or "").strip()
    if not prompt:
        return False, "Instruksi tidak ada."

    ws = load_workspace_json(workspace) if workspace and workspace.lower() != "tanpa_workspace" else None
    anchors = ws.get("reference_anchors", []) if ws else []
    rules = ws.get("rules", "") if ws else ""

    # Terkunci oleh Workspace + anchor?
    if ws and (rules or anchors):
        return True, "Terjadi di dalam Workspace yang memiliki Aturan dan/atau Referensi Jangkar."

    # Instruksi eksplisit cukup jika mengandung perintah produksi/rencana yang
    # konkret (buat, rancang, produksi, draft, tulis, render, publish, dsb.)
    production_signals = re.compile(
        r"(buat|rancang|produksi|draft|tulis|rekam|render|publish|"
        r"buatkan|buatlah|kerjakan|split|cetak|generate|assign|"
        r"simpan|ubah|edit|hapus|tampilkan|list|beri|berikan|rekam|"
        r"buatkan video|buatkan konten|produksi video)",
        re.IGNORECASE,
    )
    if production_signals.search(prompt):
        # pastikan ada topik/konteks nyata, bukan hanya kata kerja
        if len(prompt.split()) >= 2 or re.search(r"[A-Za-z\u0E00-\u0E7F]{3,}", prompt):
            return True, "Instruksi eksplisit mengandung perintah produksi + konteks/topik nyata."

    return False, "Input terlalu ambigu (hanya link mentah atau kata-kata tanpa perintah produksi)."


def clarify_question_for_ambiguous(user_prompt: str) -> str:
    """
    Jika input benar-benar ambigu, kembalikan tepat 1 pertanyaan klarifikasi singkat.
    DILARANG nekat mengarang topik.
    """
    prompt = (user_prompt or "").strip()
    # Deteksi pola: user hanya tempel link atau frasa "4 Tier Menggambar"
    has_link = re.search(r"https?://", prompt) is not None
    is_short_phrase = len(prompt.split()) <= 4 and not has_link
    if has_link and is_short_phrase:
        return "Link ini mau dijadikan Referensi Jangkar untuk Workspace, atau ambil format/mechaniknya untuk niche lain? (1 pilihan)"
    if is_short_phrase and not has_link:
        return "Topik/link apa yang mau jadi acuan? Beri 1 link atau 1 kalimat perintah produksi."
    return "Mau jadi Referensi Jangkar untuk Workspace, atau langsung produksi di Project?"


def pre_execution_alignment_check(
    user_prompt: str,
    workspace: str,
    project: str = "",
    planned_domain: str = "",
    planned_mechanics: str = "",
    planned_presentation: str = "",
    transcript_parts: Optional[Dict[str, Any]] = None,
    expected_domain: str = "",
    expected_presentation: str = "",
) -> Dict[str, Any]:
    """
    Wajib jalan sebelum keluarkan [WORKSPACE_PROPOSAL], rencana Project, atau
    panggil tool produksi.

    Return {
      "ok": bool,
      "violations": [str, ...],
      "checks": {
        "domain": "pass" | "warn" | "fail",
        "mechanics": "pass" | "warn" | "fail",
        "presentation": "pass" | "warn" | "fail",
        "no_fabrication": "pass" | "fail",
      }
    }
    """
    violations = []
    checks = {
        "domain": "pass",
        "mechanics": "pass",
        "presentation": "pass",
        "no_fabrication": "pass",
    }

    # 1) Domain cocok 100% dengan instruksi eksplisit user / expected_domain /
    #    Referensi Jangkar aktif — GENERIK untuk domain apa pun (tanpa hardcode).
    ws = load_workspace_json(workspace) if workspace and workspace.lower() != "tanpa_workspace" else None
    anchor_domain = ""
    anchor_present = ""
    anchor_mechanics = ""
    if ws:
        for a in ws.get("reference_anchors", []):
            if a.get("confirmed"):
                anchor_domain = (a.get("domain") or "").strip()
                anchor_present = (a.get("presentation_style") or "").strip()
                anchor_mechanics = (a.get("mechanics") or "").strip()
                break
    instruction_domain = _extract_domain_from_prompt(user_prompt)

    # prioritas: instruksi eksplisit > expected_domain pemanggil > jangkar
    locked_domain = instruction_domain or (expected_domain or "").strip() or anchor_domain
    if locked_domain and planned_domain and not _domains_match(locked_domain, planned_domain):
        violations.append(
            "Domain Lock: rencana berada di domain '%s' padahal domain terkunci '%s'. "
            "Perlu perintah eksplisit user untuk pindah domain." % (_clean_line(planned_domain), _clean_line(locked_domain))
        )
        checks["domain"] = "fail"
    elif locked_domain and planned_domain and _domains_match(locked_domain, planned_domain):
        checks["domain"] = "pass"
    elif not (locked_domain or planned_domain):
        checks["domain"] = "warn"

    # 2) Mekanik/Cara Kerja & Gaya Penyajian sesuai tanpa dipaksakan
    if ws and anchor_mechanics and planned_mechanics and not _mechanics_overlap(anchor_mechanics, planned_mechanics):
        violations.append("Mekanik rencana tidak selaras dengan Referensi Jangkar Workspace.")
        checks["mechanics"] = "fail"

    locked_presentation = (expected_presentation or "").strip() or anchor_present
    # Rem 'tanpa_narasi' HANYA berlaku bila presentasi terkunci benar-benar
    # visual-only (bukan Workspace yang memang bernarasi/VO), dan HANYA menolak
    # inisiatif agen. Permintaan narasi eksplisit dari user selalu menang.
    visual_only_lock = bool(locked_presentation) and any(
        h in locked_presentation.lower() for h in _NON_NARRATIVE_HINTS
    )
    explicit_narration = user_requests_narration(user_prompt)
    if (
        visual_only_lock
        and planned_presentation
        and not explicit_narration
        and _presentation_conflict(locked_presentation, planned_presentation)
    ):
        violations.append(
            "Presentasi terkunci '%s' (visual murni/tanpa narasi) tapi rencana memaksa narasi/VO."
            % _clean_line(locked_presentation)
        )
        checks["presentation"] = "fail"

    # 3) 0 fakta, 0 transkrip, 0 isi link, 0 topik yang dikarang
    if transcript_parts:
        for k, v in transcript_parts.items():
            if isinstance(v, str) and v.strip() and _looks_fabricated(v):
                violations.append(f"Bagian '{k}' terlihat dikarang (tidak ada di sumber nyata).")
                checks["no_fabrication"] = "fail"

    ok = len(violations) == 0
    return {
        "ok": ok,
        "violations": violations,
        "checks": checks,
        "locked_domain": locked_domain,
        "locked_presentation": locked_presentation,
        "visual_only_lock": visual_only_lock,
        "presentation_override": bool(visual_only_lock and explicit_narration),
    }


# Kata fungsi umum yang tidak menentukan domain (diabaikan saat membandingkan).
_DOMAIN_STOPWORDS = {
    "dan", "atau", "yang", "untuk", "dengan", "dari", "ke", "di", "pada",
    "video", "konten", "content", "tier", "style", "gaya", "format", "versi",
    "the", "and", "or", "of", "for", "with", "a", "an", "to", "in", "on",
    "4", "3", "2", "1", "5", "tier", "level", "mode", "sebuah", "satu",
}

_NON_NARRATIVE_HINTS = (
    "tanpa_narasi", "tanpa narasi", "tanpa-narasi", "visual_only", "visual only",
    "visual-only", "no_voiceover", "no voiceover", "no_vo", "no vo", "mute",
    "silent", "tanpa_vo", "tanpa vo", "tanpa suara", "no narration", "no_narration",
)

_NARRATIVE_HINTS = (
    "narasi", "narrative", "narration", "voiceover", "voice over", "vo",
    "narator", "commentary", "komentar", "talking head", "bicara",
)

# Permintaan narasi EKSPLISIT dari user pada prompt aktif (override diizinkan).
_USER_NARRATION_PATTERNS = (
    r"\bbuatkan narasi\b", r"\bnarasikan\b", r"\bnarasi\b", r"\bvoice\s?over\b",
    r"\bvoiceover\b", r"\bvo\b", r"\bdubbing\b", r"\bjelaskan\b", r"\bpenjelasan\b",
    r"\bbahas\b", r"\bulas\b", r"\bcommentary\b", r"\bnarator\b", r"\bsuara\b",
    r"\bwith voice\b", r"\bspeaking\b",
)

# Penyangkalan narasi pada prompt tidak boleh dihitung sebagai permintaan narasi.
_NEGATED_NARRATION_PATTERNS = (
    r"tanpa\s+(?:narasi|voice\s?over|vo|suara)",
    r"no\s+(?:narration|voice\s?over|vo)",
    r"jangan\s+(?:pakai\s+|pake\s+)?(?:narasi|voice\s?over|vo|suara)",
)


def user_requests_narration(prompt: str) -> bool:
    """True bila user SECARA EKSPLISIT meminta narasi/VO/penjelasan di prompt aktif."""
    text = (prompt or "").lower()
    if not text.strip():
        return False
    core = text
    for pat in _NEGATED_NARRATION_PATTERNS:
        core = re.sub(pat, " ", core)
    return any(re.search(pat, core) for pat in _USER_NARRATION_PATTERNS)


def _domain_tokens(text: str) -> List[str]:
    """Token domain yang bermakna (tanpa stopword, tanpa angka tier)."""
    raw = re.findall(r"[a-z0-9]+", (text or "").lower())
    out = []
    for t in raw:
        if t in _DOMAIN_STOPWORDS:
            continue
        if t.isdigit():
            continue
        if len(t) < 3:
            continue
        out.append(t)
    return out


def _token_matches(a: str, b: str) -> bool:
    """Cocok bila sama, berakar sama (>=5 karakter), atau salah satu memuat yang lain."""
    if a == b:
        return True
    if len(a) >= 5 and len(b) >= 5 and (a.startswith(b[:5]) or b.startswith(a[:5])):
        return True
    if len(a) >= 4 and len(b) >= 4 and (a in b or b in a):
        return True
    return False


def _domains_match(locked: str, planned: str) -> bool:
    """
    Domain Lock GENERIK: dua domain dianggap sama bila punya minimal satu token
    domain yang beririsan. Tidak ada daftar domain hardcode — berlaku untuk
    domain apa pun (menggambar, memasak, geopolitik, kuliner, dsb).
    """
    a_tokens = _domain_tokens(locked)
    b_tokens = _domain_tokens(planned)
    if not a_tokens or not b_tokens:
        return True  # tidak cukup sinyal → tidak boleh memblokir
    for a in a_tokens:
        for b in b_tokens:
            if _token_matches(a, b):
                return True
    return False


def _presentation_conflict(locked: str, planned: str) -> bool:
    """Tolak rencana bernarasi bila presentasi terkunci visual murni/tanpa narasi."""
    lock = (locked or "").lower()
    plan = (planned or "").lower()
    if not lock or not plan:
        return False
    lock_is_non_narrative = any(h in lock for h in _NON_NARRATIVE_HINTS)
    if not lock_is_non_narrative:
        return False
    return any(h in plan for h in _NARRATIVE_HINTS)


def _extract_domain_from_prompt(prompt: str) -> str:
    """
    Ambil domain dari instruksi eksplisit user bila ditulis eksplisit
    (mis. "domain: geopolitik", "niche = kuliner", "kategori: edukasi").
    Tanpa penanda eksplisit, tidak mengarang domain (return "").
    """
    text = prompt or ""
    m = re.search(
        r"(?:domain|niche|kategori|category)\s*[:=]\s*([^\n,;.]+)",
        text,
        re.IGNORECASE,
    )
    if m:
        return _clean_line(m.group(1))[:80]
    return ""


def expected_domain_for(workspace: str) -> str:
    """Domain terkunci dari Referensi Jangkar aktif (untuk dipakai pemanggil)."""
    for a in anchors_for_workspace(workspace):
        if a.get("confirmed") and a.get("domain"):
            return a["domain"]
    return ""


def expected_presentation_for(workspace: str) -> str:
    """Gaya penyajian terkunci dari Referensi Jangkar aktif."""
    for a in anchors_for_workspace(workspace):
        if a.get("confirmed") and a.get("presentation_style"):
            return a["presentation_style"]
    return ""


def _mechanics_overlap(a: str, b: str) -> bool:
    if not a or not b:
        return True
    a_set = set(re.findall(r"[a-z0-9]+", a.lower()))
    b_set = set(re.findall(r"[a-z0-9]+", b.lower()))
    common = a_set & b_set
    # overlap minimal 1 kata kunci mekanik
    keywords = {"tier", "progresi", "progresif", "simple", "normal", "pro", "expert", "legend", "eskalasi", "transisi", "eksekusi", "format", "struktur", "ritme", "pacing", "hook"}
    hits = common & keywords
    return len(hits) >= 1


def _looks_fabricated(text: str) -> bool:
    # heuristik kasar: kalimat panjang berisi klaim spesifik tanpa sinyal sumber
    if not text or len(text) < 30:
        return False
    # terlalu 'rapi' dan penuh angka spesifik yang tidak didukung sumber?
    numbers = len(re.findall(r"\d+\.?\d*", text))
    if numbers > 8 and "sumber" not in text and "link" not in text:
        return True
    return False


# ============================================================================
# Galeri terisolasi per Workspace (Hasil Jadi vs Bahan Mentah + filter + 0 sampah)
# ============================================================================

def list_gallery(
    workspace: str,
    kind: str = "all",      # "all" | "hasil_jadi" | "bahan_mentah"
    project: str = "",
    ratio: str = "",
    media_type: str = "",  # "" | "video" | "image" | "audio"
) -> Dict[str, Any]:
    """
    Endpoint media terpisah per Workspace. Otomatis pisahkan Hasil Jadi vs
    Bahan Mentah, filter (jenis, project, rasio), dan saring 0 file sampah
    internal.
    """
    ws_dir = workspace_dir(workspace)
    if not os.path.exists(ws_dir):
        return {"status": "ok", "workspace": _safe_name(workspace), "items": [], "total": 0}

    items = []
    for root, dirs, files in os.walk(ws_dir):
        dirs[:] = [d for d in dirs if not d.startswith(".")]
        for fn in files:
            if fn.startswith("."):
                continue
            full = os.path.join(root, fn)
            rel = os.path.relpath(full, ws_dir)
            # saring sampah internal
            if _is_gallery_junk(fn, rel):
                continue
            # tentukan bucket
            bucket = _gallery_bucket(fn, rel)
            if kind != "all" and bucket != kind:
                continue
            if project and project.lower() not in rel.lower():
                continue
            ftype = _media_type(fn)
            if media_type and ftype != media_type.lower():
                continue
            f_ratio = _gallery_ratio(ws_dir, full, rel)
            if ratio:
                if not f_ratio or f_ratio.lower() != ratio.lower():
                    continue
            items.append({
                "path": full,
                "relative_path": rel,
                "name": fn,
                "bucket": bucket,
                "type": ftype,
                "ratio": f_ratio,
                "project": _gallery_project(rel),
                "size_bytes": os.path.getsize(full),
                "modified": _mtime_iso(full),
            })

    items.sort(key=lambda x: x["modified"], reverse=True)
    return {"status": "ok", "workspace": _safe_name(workspace), "items": items, "total": len(items)}


def _is_gallery_junk(filename: str, rel: str) -> bool:
    base = os.path.splitext(filename)[0]
    fn_lower = filename.lower()
    if fn_lower in JUNK_FILENAMES:
        return True
    if filename.startswith("_"):
        return True
    for prefix in JUNK_PREFIXES:
        if base.startswith(prefix):
            return True
    if any(fn_lower.startswith(p) for p in ("contact_sheet", "seg_", "temp_", "thumb_")):
        return True
    if os.path.splitext(filename)[1].lower() in JUNK_EXTENSIONS:
        return True
    # folder sampah
    parts = PathObj(rel).parts
    for p in parts:
        if p.lower() in JUNK_FILENAMES or p.lower().startswith(("cache", "tmp", "segments")):
            return True
    return False


def _gallery_bucket(filename: str, rel: str) -> str:
    # Hasil Jadi hanya dari folder output; klip di assets/footage = bahan mentah.
    low = rel.lower()
    if any(x in low for x in ("renders", "output", "publish")):
        return "hasil_jadi"
    if any(x in low for x in ("assets", "bahan", "footage", "stock", "media/raw")):
        return "bahan_mentah"
    if filename.lower().endswith((".mp4", ".mov", ".webm")):
        return "hasil_jadi"
    return "bahan_mentah"


_MEDIA_TYPE_EXT = {
    "video": (".mp4", ".mov", ".webm", ".mkv", ".avi"),
    "image": (".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp"),
    "audio": (".mp3", ".wav", ".m4a", ".aac", ".ogg", ".flac"),
}


def _media_type(filename: str) -> str:
    ext = os.path.splitext(filename)[1].lower()
    for kind, exts in _MEDIA_TYPE_EXT.items():
        if ext in exts:
            return kind
    return "file"


def _gallery_project(rel: str) -> str:
    """Project pemilik file: sesudah folder 'projects/<nama>/' bila ada."""
    parts = PathObj(rel).parts
    for i, p in enumerate(parts):
        if p.lower() == "projects" and i + 1 < len(parts):
            return parts[i + 1]
    return ""


def _gallery_ratio(ws_dir: str, full: str, rel: str) -> Optional[str]:
    """
    Rasio nyata bila dapat dipastikan: dari nama file (mis. _9x16 / 16-9) atau
    dari aspect_ratio project.json pemilik file. Tidak dikarang bila tidak ada.
    """
    name = os.path.basename(full)
    m = re.search(r"(\d{1,2})\s*[x:\-]\s*(\d{1,2})", name.lower())
    if m:
        return "%s:%s" % (m.group(1), m.group(2))
    proj = _gallery_project(rel)
    if proj:
        try:
            pj = os.path.join(ws_dir, "projects", proj, "project.json")
            if os.path.isfile(pj):
                with open(pj, "r", encoding="utf-8") as f:
                    data = json.load(f)
                r = str(data.get("aspect_ratio") or "").strip()
                if r:
                    return r
        except Exception:
            return None
    return None


def _file_ratio(filename: str) -> Optional[str]:
    return _gallery_ratio("", filename, filename)


def _mtime_iso(path: str) -> str:
    try:
        return datetime.fromtimestamp(os.path.getmtime(path)).isoformat()
    except Exception:
        return datetime.now().isoformat()


class PathObj:
    def __init__(self, rel: str):
        self.parts = [p for p in rel.replace("\\", "/").split("/") if p]


# ============================================================================
# Galeri 3 Tingkat + Album + Shared Media Reference (V3.7 Tahap C)
# ============================================================================

GALLERY_PAGE_DEFAULT = 24
GALLERY_PAGE_MAX = 120
SHARED_MEDIA_DIR = os.path.join("library", "media", "raw")


def shared_media_dir() -> str:
    """Indeks bahan bersama lintas Project/Workspace (0 duplikasi fisik)."""
    return os.path.join(get_root_dir(), SHARED_MEDIA_DIR)


def _normalize_media_path(path: str) -> str:
    p = (path or "").strip()
    if not p:
        return ""
    if not os.path.isabs(p):
        p = os.path.join(get_root_dir(), p)
    return os.path.normpath(p)


def _is_allowed_media_source(full: str) -> bool:
    """Hanya file di dalam workspaces/ atau library media bersama."""
    full = os.path.abspath(full)
    roots = [os.path.abspath(get_workspaces_dir()), os.path.abspath(os.path.join(get_root_dir(), "library"))]
    return any(full.startswith(r + os.sep) for r in roots)


def _media_origin(path: str) -> str:
    """Asal media: nama Workspace, 'library', atau ''."""
    full = os.path.abspath(path)
    ws_root = os.path.abspath(get_workspaces_dir())
    if full.startswith(ws_root + os.sep):
        rel = os.path.relpath(full, ws_root).replace("\\", "/")
        return rel.split("/")[0]
    lib = os.path.abspath(os.path.join(get_root_dir(), "library"))
    if full.startswith(lib + os.sep):
        return "library"
    return ""


def _media_item(full: str, workspace: str, rel: str, bucket: str, project: str, source: str) -> Dict[str, Any]:
    fn = os.path.basename(full)
    try:
        size = os.path.getsize(full)
    except Exception:
        size = 0
    return {
        "path": os.path.abspath(full),
        "relative_path": rel.replace("\\", "/"),
        "name": fn,
        "bucket": bucket,
        "type": _media_type(fn),
        "ratio": _gallery_ratio(workspace_dir(workspace), full, rel) if workspace else None,
        "project": project,
        "workspace": workspace,
        "source": source,
        "size_bytes": size,
        "modified": _mtime_iso(full),
    }


def _scan_workspace_media(workspace: str) -> List[Dict[str, Any]]:
    ws_name = _safe_name(workspace)
    ws_dir = workspace_dir(ws_name)
    items: List[Dict[str, Any]] = []
    if not os.path.isdir(ws_dir):
        return items
    for root, dirs, files in os.walk(ws_dir):
        dirs[:] = [
            d for d in dirs
            if not d.startswith(".")
            and d.lower() not in {"cache", "tmp", "segments", "_attachments"}
            and not d.lower().startswith(("cache", "tmp", "segment"))
        ]
        for fn in files:
            if fn.startswith("."):
                continue
            full = os.path.join(root, fn)
            rel = os.path.relpath(full, ws_dir)
            if _is_gallery_junk(fn, rel):
                continue
            if _media_type(fn) == "file":
                continue
            items.append(_media_item(
                full, ws_name, rel, _gallery_bucket(fn, rel), _gallery_project(rel), "workspace"
            ))
    return items


def _scan_shared_library() -> List[Dict[str, Any]]:
    base = shared_media_dir()
    items: List[Dict[str, Any]] = []
    if not os.path.isdir(base):
        return items
    for root, dirs, files in os.walk(base):
        dirs[:] = [d for d in dirs if not d.startswith(".")]
        for fn in files:
            if fn.startswith("."):
                continue
            full = os.path.join(root, fn)
            rel = os.path.relpath(full, base)
            if _is_gallery_junk(fn, rel) or _media_type(fn) == "file":
                continue
            items.append(_media_item(full, "", rel, "bahan_mentah", "", "library"))
    return items


def _paginate(items: List[Dict[str, Any]], offset: Any, limit: Any) -> Tuple[List[Dict[str, Any]], int, int, int, bool]:
    try:
        off = max(0, int(offset))
    except Exception:
        off = 0
    try:
        lim = int(limit)
    except Exception:
        lim = GALLERY_PAGE_DEFAULT
    lim = max(1, min(lim, GALLERY_PAGE_MAX))
    total = len(items)
    page = items[off:off + lim]
    return page, total, off, lim, off + len(page) < total


def _build_workspace_albums(items: List[Dict[str, Any]], workspace: str) -> List[Dict[str, Any]]:
    hasil = sum(1 for i in items if i["bucket"] == "hasil_jadi")
    bahan = sum(1 for i in items if i["bucket"] == "bahan_mentah")
    albums: List[Dict[str, Any]] = [
        {"id": "semua_hasil_jadi", "title": "Hasil Jadi", "kind": "hasil_jadi", "count": hasil},
        {"id": "semua_bahan_mentah", "title": "Bahan Mentah", "kind": "bahan_mentah", "count": bahan},
    ]
    counts: Dict[str, int] = {}
    for i in items:
        p = i.get("project") or ""
        if p:
            counts[p] = counts.get(p, 0) + 1
    names = set(counts.keys())
    proj_root = os.path.join(workspace_dir(workspace), "projects")
    if os.path.isdir(proj_root):
        for name in os.listdir(proj_root):
            if os.path.isdir(os.path.join(proj_root, name)):
                names.add(name)
    for name in sorted(names):
        albums.append({
            "id": f"project:{name}",
            "title": name,
            "kind": "project",
            "count": counts.get(name, 0),
        })
    return albums


def _build_global_albums(items: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    hasil = sum(1 for i in items if i["bucket"] == "hasil_jadi")
    bahan = sum(1 for i in items if i["bucket"] == "bahan_mentah")
    albums: List[Dict[str, Any]] = [
        {"id": "semua_hasil_jadi", "title": "Semua Hasil Jadi", "kind": "hasil_jadi", "count": hasil},
        {"id": "semua_bahan_mentah", "title": "Semua Bahan Mentah", "kind": "bahan_mentah", "count": bahan},
    ]
    counts: Dict[str, int] = {}
    for i in items:
        ws = i.get("workspace") or ""
        if ws:
            counts[ws] = counts.get(ws, 0) + 1
    for ws in sorted(counts.keys()):
        albums.append({
            "id": f"workspace:{ws}",
            "title": ws,
            "kind": "workspace",
            "count": counts[ws],
        })
    lib = sum(1 for i in items if i.get("source") == "library")
    if lib:
        albums.append({"id": "library", "title": "Bahan Bersama", "kind": "library", "count": lib})
    return albums


def list_workspace_gallery(
    workspace: str,
    album: str = "",
    kind: str = "all",
    project: str = "",
    ratio: str = "",
    media_type: str = "",
    offset: Any = 0,
    limit: Any = GALLERY_PAGE_DEFAULT,
) -> Dict[str, Any]:
    """TINGKAT 2: galeri terisolasi 1 Workspace + Album + paginasi."""
    ws_name = _safe_name(workspace)
    all_items = _scan_workspace_media(ws_name)
    all_items.sort(key=lambda x: x["modified"], reverse=True)
    albums = _build_workspace_albums(all_items, ws_name)

    bucket = ""
    if album in ("semua_hasil_jadi", "hasil_jadi"):
        bucket = "hasil_jadi"
    elif album in ("semua_bahan_mentah", "bahan_mentah"):
        bucket = "bahan_mentah"
    elif kind in ("hasil_jadi", "bahan_mentah"):
        bucket = kind

    filtered = [i for i in all_items if not bucket or i["bucket"] == bucket]
    if album.startswith("project:"):
        pname = album.split(":", 1)[1]
        filtered = [i for i in filtered if i["project"] == pname]
    if project:
        filtered = [i for i in filtered if i["project"] == project]
    if media_type:
        filtered = [i for i in filtered if i["type"] == media_type.lower()]
    if ratio:
        filtered = [i for i in filtered if (i.get("ratio") or "").lower() == ratio.lower()]

    page, total, off, lim, has_more = _paginate(filtered, offset, limit)
    return {
        "status": "ok",
        "level": 2,
        "workspace": ws_name,
        "album": album,
        "kind": bucket or "all",
        "albums": albums,
        "items": page,
        "total": total,
        "offset": off,
        "limit": lim,
        "has_more": has_more,
    }


def list_global_gallery(
    album: str = "",
    kind: str = "all",
    workspace: str = "",
    ratio: str = "",
    media_type: str = "",
    offset: Any = 0,
    limit: Any = GALLERY_PAGE_DEFAULT,
) -> Dict[str, Any]:
    """TINGKAT 1: galeri umum lintas Workspace + library/media/raw."""
    items: List[Dict[str, Any]] = []
    seen = set()
    root = get_workspaces_dir()
    if os.path.isdir(root):
        for name in sorted(os.listdir(root)):
            if name.startswith("."):
                continue
            if not os.path.isdir(os.path.join(root, name)):
                continue
            for item in _scan_workspace_media(name):
                if item["path"] in seen:
                    continue
                seen.add(item["path"])
                items.append(item)
    for item in _scan_shared_library():
        if item["path"] in seen:
            continue
        seen.add(item["path"])
        items.append(item)

    items.sort(key=lambda x: x["modified"], reverse=True)
    albums = _build_global_albums(items)

    bucket = ""
    if album in ("semua_hasil_jadi", "hasil_jadi"):
        bucket = "hasil_jadi"
    elif album in ("semua_bahan_mentah", "bahan_mentah"):
        bucket = "bahan_mentah"
    elif kind in ("hasil_jadi", "bahan_mentah"):
        bucket = kind

    filtered = [i for i in items if not bucket or i["bucket"] == bucket]
    ws_filter = workspace
    if album.startswith("workspace:"):
        ws_filter = album.split(":", 1)[1]
        filtered = [i for i in filtered if i.get("workspace") == ws_filter]
    elif album == "library":
        filtered = [i for i in filtered if i.get("source") == "library"]
    if ws_filter:
        filtered = [i for i in filtered if i.get("workspace") == _safe_name(ws_filter)]
    if media_type:
        filtered = [i for i in filtered if i["type"] == media_type.lower()]
    if ratio:
        filtered = [i for i in filtered if (i.get("ratio") or "").lower() == ratio.lower()]

    page, total, off, lim, has_more = _paginate(filtered, offset, limit)
    return {
        "status": "ok",
        "level": 1,
        "album": album,
        "kind": bucket or "all",
        "workspace": _safe_name(ws_filter) if ws_filter else "",
        "albums": albums,
        "items": page,
        "total": total,
        "offset": off,
        "limit": lim,
        "has_more": has_more,
    }


def project_media(workspace: str, project: str) -> Dict[str, Any]:
    """TINGKAT 3: media milik Project + referensi bahan yang dipakai Project."""
    ws_name = _safe_name(workspace)
    pj_name = _safe_name(project)
    pdir = project_dir(ws_name, pj_name)
    own: List[Dict[str, Any]] = []
    if os.path.isdir(pdir):
        for root, dirs, files in os.walk(pdir):
            dirs[:] = [
                d for d in dirs
                if not d.startswith(".")
                and d.lower() not in {"cache", "tmp", "segments", "_attachments"}
            ]
            for fn in files:
                if fn.startswith("."):
                    continue
                full = os.path.join(root, fn)
                rel = os.path.relpath(full, pdir)
                if _is_gallery_junk(fn, rel) or _media_type(fn) == "file":
                    continue
                own.append(_media_item(
                    full, ws_name, os.path.relpath(full, workspace_dir(ws_name)),
                    _gallery_bucket(fn, rel), pj_name, "project"
                ))

    refs_out: List[Dict[str, Any]] = []
    data = load_project_json(ws_name, pj_name)
    for ref in data.get("media_refs") or []:
        path = _normalize_media_path(str(ref.get("path") or ""))
        if not path:
            continue
        item = {
            "path": path,
            "relative_path": "",
            "name": os.path.basename(path),
            "bucket": "bahan_mentah",
            "type": _media_type(path),
            "ratio": "",
            "project": pj_name,
            "workspace": ws_name,
            "source": "reference",
            "size_bytes": os.path.getsize(path) if os.path.isfile(path) else 0,
            "modified": _mtime_iso(path) if os.path.isfile(path) else "",
            "referenced": True,
            "exists": os.path.isfile(path),
            "origin_workspace": _media_origin(path),
        }
        refs_out.append(item)

    items = own + refs_out
    albums = [
        {"id": "semua_hasil_jadi", "title": "Hasil Jadi", "kind": "hasil_jadi",
         "count": sum(1 for i in items if i["bucket"] == "hasil_jadi")},
        {"id": "semua_bahan_mentah", "title": "Bahan Mentah", "kind": "bahan_mentah",
         "count": sum(1 for i in items if i["bucket"] == "bahan_mentah")},
    ]
    return {
        "status": "ok",
        "level": 3,
        "workspace": ws_name,
        "project": pj_name,
        "albums": albums,
        "items": items,
        "total": len(items),
        "references": refs_out,
    }


def _references_for_path(path: str) -> List[Dict[str, Any]]:
    target = _normalize_media_path(path)
    refs: List[Dict[str, Any]] = []
    if not target:
        return refs
    root = get_workspaces_dir()
    if not os.path.isdir(root):
        return refs
    for ws in sorted(os.listdir(root)):
        proj_root = os.path.join(root, ws, "projects")
        if not os.path.isdir(proj_root):
            continue
        for proj in sorted(os.listdir(proj_root)):
            pj = os.path.join(proj_root, proj, PROJECT_FILENAME)
            if not os.path.isfile(pj):
                continue
            try:
                with open(pj, "r", encoding="utf-8") as f:
                    data = json.load(f)
            except Exception:
                continue
            for ref in data.get("media_refs") or []:
                if _normalize_media_path(str(ref.get("path") or "")) == target:
                    refs.append({"workspace": ws, "project": proj, "name": os.path.basename(target)})
                    break
    return refs


def reuse_media(source_path: str, target_workspace: str, target_project: str) -> Dict[str, Any]:
    """Pakai bahan bersama di Project lain TANPA menyalin file fisik."""
    src = _normalize_media_path(source_path)
    ws = _safe_name(target_workspace)
    pj = _safe_name(target_project)
    if not src or not os.path.isfile(src):
        return {"status": "error", "message": "Sumber media tidak ditemukan."}
    if not _is_allowed_media_source(src):
        return {"status": "error", "message": "Sumber media di luar folder ContentStudio."}
    if _is_gallery_junk(os.path.basename(src), os.path.basename(src)):
        return {"status": "error", "message": "File sampah internal tidak boleh dipakai."}
    if _media_type(src) == "file":
        return {"status": "error", "message": "Bukan file media (video/gambar/audio)."}
    if not os.path.isdir(project_dir(ws, pj)):
        return {"status": "error", "message": f"Project '{pj}' tidak ditemukan di Workspace '{ws}'."}

    data = load_project_json(ws, pj)
    refs = list(data.get("media_refs") or [])
    for ref in refs:
        if _normalize_media_path(str(ref.get("path") or "")) == src:
            return {
                "status": "ok", "copied": False, "duplicate": True,
                "workspace": ws, "project": pj, "source_path": src,
                "message": "Bahan ini sudah dipakai di Project tersebut.",
            }
    refs.append({
        "path": src,
        "name": os.path.basename(src),
        "type": _media_type(src),
        "origin_workspace": _media_origin(src),
        "added_at": datetime.now().isoformat(),
    })
    saved = save_project_json(ws, pj, {"media_refs": refs})
    if saved.get("status") != "ok":
        return saved
    return {
        "status": "ok",
        "copied": False,
        "duplicate": False,
        "workspace": ws,
        "project": pj,
        "source_path": src,
        "reference_count": len(refs),
        "message": f"Bahan '{os.path.basename(src)}' ditempelkan ke Project '{pj}' tanpa menyalin file.",
    }


def media_reference_report(source_path: str) -> Dict[str, Any]:
    refs = _references_for_path(source_path)
    return {
        "status": "ok",
        "path": _normalize_media_path(source_path),
        "referenced_by": refs,
        "count": len(refs),
    }


def _remove_media_ref(workspace: str, project: str, path: str) -> bool:
    ws = _safe_name(workspace)
    pj = _safe_name(project)
    if not ws or not pj:
        return False
    data = load_project_json(ws, pj)
    refs = list(data.get("media_refs") or [])
    target = _normalize_media_path(path)
    kept = [r for r in refs if _normalize_media_path(str(r.get("path") or "")) != target]
    if len(kept) == len(refs):
        return False
    save_project_json(ws, pj, {"media_refs": kept})
    return True


def delete_gallery_media(
    paths: List[str],
    workspace: str = "",
    project: str = "",
    mode: str = "delete_permanent",
) -> Dict[str, Any]:
    """Proteksi hapus: detach referensi atau hapus permanen bila tak dipakai."""
    mode = (mode or "delete_permanent").strip().lower()
    if mode not in ("detach", "delete_permanent"):
        return {"status": "error", "message": "Mode hapus tidak dikenal."}
    results: List[Dict[str, Any]] = []
    blocked: List[Dict[str, Any]] = []
    deleted: List[str] = []
    for raw in paths or []:
        path = _normalize_media_path(raw)
        if not path or not _is_allowed_media_source(path):
            results.append({"path": path, "action": "skipped", "message": "Path tidak valid."})
            continue
        refs = _references_for_path(path)
        others = [
            r for r in refs
            if not (
                workspace and project
                and r.get("workspace") == _safe_name(workspace)
                and r.get("project") == _safe_name(project)
            )
        ]
        if mode == "detach":
            removed = _remove_media_ref(workspace, project, path)
            results.append({
                "path": path, "action": "detach", "removed": removed,
                "deleted": False, "referenced_by": refs,
            })
            continue
        if others:
            entry = {
                "path": path, "action": "blocked", "deleted": False,
                "referenced_by": others, "referenced_count": len(others),
            }
            results.append(entry)
            blocked.append(entry)
            continue
        try:
            if os.path.isfile(path):
                os.remove(path)
            for ref in refs:
                _remove_media_ref(ref.get("workspace", ""), ref.get("project", ""), path)
            deleted.append(path)
            results.append({"path": path, "action": "delete_permanent", "deleted": True})
        except Exception as e:
            results.append({"path": path, "action": "error", "message": str(e)})
    return {
        "status": "blocked" if blocked and not deleted else "ok",
        "mode": mode,
        "deleted": deleted,
        "blocked": blocked,
        "results": results,
        "referenced_by": blocked[0]["referenced_by"] if blocked else [],
    }


def search_gallery_assets(
    query: str = "",
    scope: str = "workspace",
    workspace: str = "",
    project: str = "",
    media_type: str = "",
    limit: Any = 12,
) -> Dict[str, Any]:
    """Tool agen ON-DEMAND: cari bahan mentah tanpa menyuntik seluruh galeri."""
    try:
        lim = max(1, min(int(limit), 40))
    except Exception:
        lim = 12
    if (scope or "workspace").lower() == "global":
        res = list_global_gallery(kind="bahan_mentah", media_type=media_type, offset=0, limit=200)
    else:
        res = list_workspace_gallery(
            workspace, kind="bahan_mentah", project=project,
            media_type=media_type, offset=0, limit=200,
        )
    words = [w for w in (query or "").lower().split() if w]
    items = res.get("items", [])
    if words:
        items = [
            i for i in items
            if all(w in (i.get("name", "") + " " + i.get("project", "")).lower() for w in words)
        ]
    picked = [
        {
            "name": i.get("name"), "path": i.get("path"), "type": i.get("type"),
            "ratio": i.get("ratio"), "workspace": i.get("workspace", ""),
            "project": i.get("project", ""), "bucket": i.get("bucket"),
        }
        for i in items[:lim]
    ]
    return {
        "status": "ok",
        "scope": "global" if (scope or "workspace").lower() == "global" else "workspace",
        "query": query or "",
        "items": picked,
        "total": len(items),
        "returned": len(picked),
        "note": "Bahan dicari on-demand; daftar lengkap tidak pernah dimasukkan ke prompt.",
    }


def list_reusable_raw_media(workspace: str, query: str = "", limit: Any = 12) -> Dict[str, Any]:
    return search_gallery_assets(query=query, scope="workspace", workspace=workspace, limit=limit)


# ============================================================================
# Output Siap Upload (Judul, Deskripsi, Tag)
# ============================================================================

def save_publish_kit(workspace: str, project: str, title: str, description: str, tags: str) -> Dict[str, Any]:
    p = load_project_json(workspace, project)
    p["publish_kit"] = {
        "title": _clean_line(title)[:120],
        "description": _clean_line(description)[:2000],
        "tags": _clean_line(tags)[:500],
        "updated_at": datetime.now().isoformat(),
    }
    path = project_json_path(workspace, project)
    tmp = path + ".tmp"
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(p, f, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
        return {"status": "ok", "project": p["name"], "workspace": p["workspace"], "publish_kit": p["publish_kit"]}
    except Exception as e:
        return {"status": "error", "message": str(e)}


def load_publish_kit(workspace: str, project: str) -> Dict[str, Any]:
    p = load_project_json(workspace, project)
    kit = p.get("publish_kit") or {}
    return {"status": "ok", "project": p["name"], "publish_kit": kit}


# ============================================================================
# Jembatan Beranda → Project baru (pesan ke target <Workspace>)
# ============================================================================

def bridge_message_to_workspace(workspace: str, user_prompt: str, role: str = "user", meta: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """
    Pesan yang dikirim ke target `<Workspace>` otomatis membuat 1 Project baru
    di Workspace tersebut, lalu langsung menyimpan dan memproses pesan pertamanya
    di chat.json milik Project baru dengan otomatis memuat Aturan + Referensi
    Jangkar Workspace induk.

    Nama Project bebas: gunakan judul singkat dari topik nyata, bukan eps.
    """
    workspace = _safe_name(workspace)
    if not os.path.isdir(workspace_dir(workspace)):
        return {"status": "error", "message": f"Workspace '{workspace}' tidak ditemukan."}

    # Tentukan nama Project bebas dari topik nyata (bukan eps)
    project = _suggest_project_name(user_prompt, workspace)
    if not project:
        project = _fallback_project_name(workspace)

    # Buat Project + chat.json terisolasi
    created = create_project(workspace, project)
    if created.get("status") != "ok":
        return created

    # Muat Aturan + Referensi Jangkar Workspace induk untuk konteks
    ctx = anchor_summary_for_project(workspace)

    # Simpan pesan pertama ke chat.json Project baru (isolasi mutlak)
    msg_result = append_chat_message(workspace, project, role, user_prompt, meta)
    if msg_result.get("status") != "ok":
        return msg_result

    return {
        "status": "ok",
        "workspace": workspace,
        "project": project,
        "context": ctx,
        "message": f"Pesan diterima di Project '{project}' (Workspace '{workspace}'). chat.json terisolasi digunakan. Aturan + Referensi Jangkar Workspace dimuat otomatis.",
    }


def _suggest_project_name(user_prompt: str, workspace: str) -> Optional[str]:
    """
    Usulkan nama Project bebas dari topik nyata.
    DILARANG menghasilkan nama berpola eps.
    """
    prompt = (user_prompt or "").strip()
    if not prompt:
        return None
    # Ambil frasa pertama yang wajar sebagai judul
    words = prompt.split()
    # lewati link/URL
    cleaned = [w for w in words if not w.startswith("http")]
    if not cleaned:
        return None
    # buat judul singkat dari beberapa kata pertama yang bermakna
    title_words = []
    for w in cleaned[:6]:
        wl = w.lower()
        if re.fullmatch(r"[a-z0-9\u0E00-\u0E7F]+", wl) and len(wl) >= 2:
            title_words.append(w)
        if len(title_words) >= 4:
            break
    if not title_words:
        return None
    title = " ".join(title_words)
    title = _clean_line(title)[:MAX_PROJECT_TITLE]
    if _is_ep_name(title, workspace):
        title = _escape_ep_name(title)
    if title:
        return title
    return None


def _fallback_project_name(workspace: str) -> str:
    ts = int(time.time())
    return f"project_{ts}"


def _escape_ep_name(title: str) -> str:
    # hindari pola eps dengan memasukkan kata kerja/isi
    if title.lower().startswith("eps"):
        return "proyek_" + title
    return title


# ============================================================================
# CLI kecil (bukan runtime Android baku)
# ============================================================================

def cli_main(argv: Optional[List[str]] = None) -> int:
    import argparse
    parser = argparse.ArgumentParser(prog="workspace_anchor.py", description="ContentStudio Workspace Anchor & Isolasi Sesi V3.7")
    sub = parser.add_subparsers(dest="cmd")

    p_rules = sub.add_parser("workspace-rules")
    p_rules.add_argument("--workspace", required=True)
    p_get = sub.add_parser("get-workspace")
    p_get.add_argument("--workspace", required=True)

    p_anchor = sub.add_parser("anchor-add")
    p_anchor.add_argument("--workspace", required=True)
    p_anchor.add_argument("--source-url", required=True)
    p_anchor.add_argument("--source-title", default="")
    p_anchor.add_argument("--transcript", default="")
    p_anchor.add_argument("--transcript-mode", default="narasi")
    p_anchor.add_argument("--domain", default="")
    p_anchor.add_argument("--mechanics", default="")
    p_anchor.add_argument("--presentation-style", default="")

    p_anchor_edit = sub.add_parser("anchor-edit")
    p_anchor_edit.add_argument("--workspace", required=True)
    p_anchor_edit.add_argument("--anchor-id", required=True)
    p_anchor_edit.add_argument("--transcript", default=None)
    p_anchor_edit.add_argument("--domain", default=None)
    p_anchor_edit.add_argument("--mechanics", default=None)
    p_anchor_edit.add_argument("--presentation-style", default=None)
    p_anchor_edit.add_argument("--confirmed", action="store_true")

    p_anchor_del = sub.add_parser("anchor-remove")
    p_anchor_del.add_argument("--workspace", required=True)
    p_anchor_del.add_argument("--anchor-id", required=True)

    p_anchor_list = sub.add_parser("anchor-list")
    p_anchor_list.add_argument("--workspace", required=True)

    p_proj_create = sub.add_parser("project-create")
    p_proj_create.add_argument("--workspace", required=True)
    p_proj_create.add_argument("--project", required=True)

    p_proj_chat = sub.add_parser("chat-append")
    p_proj_chat.add_argument("--workspace", required=True)
    p_proj_chat.add_argument("--project", required=True)
    p_proj_chat.add_argument("--role", default="user")
    p_proj_chat.add_argument("--content", required=True)

    p_home_chat = sub.add_parser("home-chat-append")
    p_home_chat.add_argument("--role", default="user")
    p_home_chat.add_argument("--content", required=True)

    p_proposal = sub.add_parser("proposal-save")
    p_proposal.add_argument("--workspace", required=True)
    p_proposal.add_argument("--rules", default="")
    p_proposal.add_argument("--reference-anchors", default="[]")

    p_proposal_confirm = sub.add_parser("proposal-confirm")
    p_proposal_confirm.add_argument("--workspace", required=True)

    p_gallery = sub.add_parser("gallery")
    p_gallery.add_argument("--workspace", required=True)
    p_gallery.add_argument("--kind", default="all")
    p_gallery.add_argument("--project", default="")
    p_gallery.add_argument("--ratio", default="")

    p_publish = sub.add_parser("publish-kit-save")
    p_publish.add_argument("--workspace", required=True)
    p_publish.add_argument("--project", required=True)
    p_publish.add_argument("--title", required=True)
    p_publish.add_argument("--description", required=True)
    p_publish.add_argument("--tags", required=True)

    p_publish_get = sub.add_parser("publish-kit-get")
    p_publish_get.add_argument("--workspace", required=True)
    p_publish_get.add_argument("--project", required=True)

    p_bridge = sub.add_parser("bridge-to-workspace")
    p_bridge.add_argument("--workspace", required=True)
    p_bridge.add_argument("--content", required=True)

    args = parser.parse_args(argv if argv is not None else sys.argv[1:])
    if not args.cmd:
        parser.print_help()
        return 1

    if args.cmd == "workspace-rules":
        ws = load_workspace_json(args.workspace)
        print(json.dumps({"status": "ok", "workspace": ws["name"], "rules": ws["rules"], "rules_version": ws["rules_version"], "reference_anchors_count": len(ws["reference_anchors"])}, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "get-workspace":
        ws = load_workspace_json(args.workspace)
        print(json.dumps({"status": "ok", "workspace": ws["name"], "rules": ws["rules"], "rules_version": ws["rules_version"], "reference_anchors": ws["reference_anchors"]}, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "anchor-add":
        res = add_reference_anchor(args.workspace, args.source_url, args.source_title, args.transcript, args.transcript_mode, args.domain, args.mechanics, args.presentation_style)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "anchor-edit":
        res = edit_reference_anchor(args.workspace, args.anchor_id, {"transcript": args.transcript, "domain": args.domain, "mechanics": args.mechanics, "presentation_style": args.presentation_style, "confirmed": args.confirmed})
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "anchor-remove":
        res = remove_reference_anchor(args.workspace, args.anchor_id)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "anchor-list":
        anchors = anchors_for_workspace(args.workspace)
        print(json.dumps({"status": "ok", "workspace": _safe_name(args.workspace), "anchors": anchors}, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "project-create":
        res = create_project(args.workspace, args.project)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "chat-append":
        res = append_chat_message(args.workspace, args.project, args.role, args.content)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "home-chat-append":
        res = append_home_message(args.role, args.content)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "proposal-save":
        import json as _json
        anchors = _json.loads(args.reference_anchors) if args.reference_anchors else []
        res = save_proposal(args.workspace, {"rules": args.rules, "reference_anchors": anchors})
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "proposal-confirm":
        res = confirm_proposal_to_workspace(args.workspace)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "gallery":
        res = list_gallery(args.workspace, args.kind, args.project, args.ratio)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "publish-kit-save":
        res = save_publish_kit(args.workspace, args.project, args.title, args.description, args.tags)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "publish-kit-get":
        res = load_publish_kit(args.workspace, args.project)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "bridge-to-workspace":
        res = bridge_message_to_workspace(args.workspace, args.content)
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0
    return 0


if __name__ == "__main__":
    import sys
    sys.exit(cli_main() or 0)
