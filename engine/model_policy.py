#!/usr/bin/env python3
"""Kebijakan model, kuota, dan antrean dari engine/config/models_policy.json.

Semua angka operasional (pola tier, ambang latensi, anggaran konteks, laju
awal per provider, durasi cooldown, batas global, parameter antrean) dibaca
dari berkas JSON ini. Modul lain WAJIB memakai fungsi di sini dan tidak
menanam angka-angka tersebut di logikanya sendiri.
"""

import os
import sys

_SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
if sys.path and sys.path[0] == _SCRIPT_DIR:
    sys.path.pop(0)
_ROOT_DIR = os.path.dirname(_SCRIPT_DIR)
if _ROOT_DIR not in sys.path:
    sys.path.append(_ROOT_DIR)

import json
import threading
from typing import Any, Dict, List, Optional

POLICY_REL_PATH = os.path.join("engine", "config", "models_policy.json")

_LOCK = threading.RLock()
_CACHE: Dict[str, Any] = {"path": "", "mtime": 0.0, "data": {}}


def policy_path() -> str:
    return os.path.join(_SCRIPT_DIR, "config", "models_policy.json")


def _read(path: str) -> Dict[str, Any]:
    with open(path, "r", encoding="utf-8") as handle:
        data = json.load(handle)
    if not isinstance(data, dict):
        raise ValueError("models_policy.json harus objek JSON")
    return data


def load_policy(force: bool = False) -> Dict[str, Any]:
    """Muat kebijakan; cache dibuang bila berkas berubah di disk."""
    path = policy_path()
    with _LOCK:
        try:
            mtime = os.path.getmtime(path)
        except OSError:
            mtime = 0.0
        if not force and _CACHE["data"] and _CACHE["path"] == path and _CACHE["mtime"] == mtime:
            return _CACHE["data"]
        data = _read(path)
        _CACHE.update({"path": path, "mtime": mtime, "data": data})
        return data


def _section(name: str, policy: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    data = (policy or load_policy()).get(name)
    return data if isinstance(data, dict) else {}


# ── Tier model ───────────────────────────────────────────────────────────────

def tier_patterns(policy: Optional[Dict[str, Any]] = None) -> Dict[str, List[str]]:
    tiers = _section("tiers", policy)
    out: Dict[str, List[str]] = {}
    for name, spec in tiers.items():
        patterns = spec.get("patterns") if isinstance(spec, dict) else spec
        if isinstance(patterns, list):
            out[str(name).lower()] = [str(p).lower() for p in patterns if str(p).strip()]
    return out


def tier_for_model(model_id: str, policy: Optional[Dict[str, Any]] = None) -> Optional[str]:
    """Tier dari tabel pola; None berarti model hanya boleh dipilih manual."""
    mid = str(model_id or "").strip().lower()
    if not mid:
        return None
    patterns = tier_patterns(policy)
    # Urutan penting: "strong" diperiksa lebih dulu agar model seperti
    # "...-pro-flash" tidak jatuh ke tier cepat.
    for tier in ("strong", "fast"):
        for pattern in patterns.get(tier) or []:
            if pattern and pattern in mid:
                return tier
    return None


def models_with_tier(models: List[Dict[str, Any]],
                     policy: Optional[Dict[str, Any]] = None) -> List[Dict[str, Any]]:
    """Salin daftar model + tambahkan `tier` (None bila tidak ada pola cocok)."""
    out = []
    for model in models or []:
        if not isinstance(model, dict):
            continue
        item = dict(model)
        item["tier"] = tier_for_model(item.get("id") or item.get("label") or "", policy)
        out.append(item)
    return out


# ── Latensi & jenis tugas ────────────────────────────────────────────────────

def task_kind(task_type: str, policy: Optional[Dict[str, Any]] = None) -> str:
    kinds = _section("task_kinds", policy)
    wanted = str(task_type or "").strip().lower()
    for kind, tasks in kinds.items():
        if wanted in [str(t).lower() for t in tasks or []]:
            return str(kind).lower()
    return "mechanical"


def latency_threshold(task_type: str, policy: Optional[Dict[str, Any]] = None) -> float:
    data = policy or load_policy()
    kind = task_kind(task_type, data)
    thresholds = _section("latency_thresholds_seconds", data)
    try:
        return float(thresholds.get(kind))
    except (TypeError, ValueError):
        return float(thresholds.get("mechanical") or 0)


# ── Anggaran konteks ─────────────────────────────────────────────────────────

def context_budget(task_type: str, policy: Optional[Dict[str, Any]] = None) -> Dict[str, int]:
    data = policy or load_policy()
    budgets = _section("context_budget_by_task", data)
    row = budgets.get(str(task_type or "")) or budgets.get("fast_chat") or {}
    out: Dict[str, int] = {}
    for key in ("context_tokens", "max_tokens", "history_messages"):
        try:
            out[key] = int(row.get(key))
        except (TypeError, ValueError):
            out[key] = 0
    return out


def history_compaction(policy: Optional[Dict[str, Any]] = None) -> Dict[str, int]:
    data = _section("history_compaction", policy)
    out: Dict[str, int] = {}
    for key in ("summary_max_chars", "message_max_chars"):
        try:
            out[key] = int(data.get(key))
        except (TypeError, ValueError):
            out[key] = 0
    return out


# ── Laju, batas, dan pemulihan ───────────────────────────────────────────────

def initial_rate(provider: str, policy: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    rates = _section("initial_rate_per_provider", policy)
    row = rates.get(str(provider or "").lower()) or rates.get("default") or {}
    out: Dict[str, Any] = {}
    for key in ("requests_per_minute", "concurrency"):
        try:
            out[key] = int(row.get(key))
        except (TypeError, ValueError):
            out[key] = 0
    return out


def pacing(policy: Optional[Dict[str, Any]] = None) -> Dict[str, float]:
    data = _section("pacing", policy)
    out: Dict[str, float] = {}
    for key in ("min_rate_ratio", "increase_per_success", "decrease_factor",
                "wait_jitter_seconds", "max_wait_seconds"):
        try:
            out[key] = float(data.get(key))
        except (TypeError, ValueError):
            out[key] = 0.0
    return out


def cooldown_seconds(policy: Optional[Dict[str, Any]] = None) -> int:
    try:
        return int((policy or load_policy()).get("cooldown_seconds"))
    except (TypeError, ValueError):
        return 0


def limits(policy: Optional[Dict[str, Any]] = None) -> Dict[str, int]:
    data = _section("limits", policy)
    out: Dict[str, int] = {}
    for key in ("max_concurrent", "max_per_minute"):
        try:
            out[key] = int(data.get(key))
        except (TypeError, ValueError):
            out[key] = 0
    return out


def storm_policy(policy: Optional[Dict[str, Any]] = None) -> Dict[str, int]:
    data = _section("storm", policy)
    out: Dict[str, int] = {}
    for key in ("failure_threshold", "window_seconds", "pause_seconds"):
        try:
            out[key] = int(data.get(key))
        except (TypeError, ValueError):
            out[key] = 0
    return out


def deadline_seconds(policy: Optional[Dict[str, Any]] = None) -> float:
    try:
        return float((policy or load_policy()).get("deadline_seconds"))
    except (TypeError, ValueError):
        return 0.0


def max_calls_per_request(policy: Optional[Dict[str, Any]] = None) -> int:
    try:
        return int((policy or load_policy()).get("max_calls_per_request"))
    except (TypeError, ValueError):
        return 0


def shortlist_size(policy: Optional[Dict[str, Any]] = None) -> int:
    try:
        return int((policy or load_policy()).get("shortlist_size"))
    except (TypeError, ValueError):
        return 0


def queue_policy(policy: Optional[Dict[str, Any]] = None) -> Dict[str, int]:
    data = _section("queue", policy)
    out: Dict[str, int] = {}
    for key in ("poll_seconds", "short_wait_seconds", "degrade_after_seconds", "max_wait_seconds"):
        try:
            out[key] = int(data.get(key))
        except (TypeError, ValueError):
            out[key] = 0
    return out


def discovery_policy(policy: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    data = _section("model_discovery", policy)
    out: Dict[str, Any] = {
        "cache_hours": int(data.get("cache_hours") or 0),
        "timeout_seconds": float(data.get("timeout_seconds") or 0),
        "exclude_patterns": [str(p).lower() for p in (data.get("exclude_patterns") or [])],
        "gemini_required_method": str(data.get("gemini_required_method") or ""),
        "ready_after_real_use": bool(data.get("ready_after_real_use", True)),
    }
    return out
