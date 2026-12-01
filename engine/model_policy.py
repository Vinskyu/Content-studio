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
    for key in ("poll_seconds", "short_wait_seconds", "degrade_after_seconds",
                "max_ui_wait_seconds", "expire_grace_seconds", "max_wait_seconds"):
        try:
            out[key] = int(data.get(key))
        except (TypeError, ValueError):
            out[key] = 0
    return out


def free_access(provider: str, policy: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Aturan gratis per provider (sumber resmi ada di free_access_sources)."""
    data = _section("free_access", policy)
    row = data.get(str(provider or "").lower())
    if not isinstance(row, dict):
        return {"rule": "never_free", "auto_allow": [], "pricing_known": False}
    return {
        "rule": str(row.get("rule") or "allow_list"),
        "free_suffix": str(row.get("free_suffix") or ":free"),
        "pricing_known": bool(row.get("pricing_known", False)),
        "allow_proven_by_usage": bool(row.get("allow_proven_by_usage", False)),
        "auto_allow": [str(p) for p in (row.get("auto_allow") or [])],
    }


def routing(policy: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Aturan pemilihan model menurut jenis tugas (M3)."""
    data = _section("routing", policy)
    initial = data.get("initial_latency_ms") if isinstance(data.get("initial_latency_ms"), dict) else {}
    out: Dict[str, Any] = {
        "heavy_tier": str((data.get("heavy") or {}).get("tier") or "strong"),
        "light_tier": str((data.get("light") or {}).get("tier") or "fast"),
        "heavy_first": [str(p).lower() for p in ((data.get("heavy") or {}).get("first") or [])],
        "light_last": [str(p).lower() for p in ((data.get("light") or {}).get("last") or [])],
        "unclassified_label": str(data.get("unclassified_label") or "belum diklasifikasi"),
        "initial_latency_ms": {str(k).lower(): float(v) for k, v in initial.items()},
        "max_provider_switches": int(data.get("max_provider_switches") or 1),
        "latency_ewma_alpha": float(data.get("latency_ewma_alpha") or 0.4),
    }
    return out


def initial_latency_ms(provider: str, policy: Optional[Dict[str, Any]] = None) -> float:
    table = routing(policy)["initial_latency_ms"]
    return float(table.get(str(provider or "").lower()) or 0.0)


def data_notice(provider: str, policy: Optional[Dict[str, Any]] = None) -> str:
    """Peringatan data sekali jalan untuk provider yang mencatat prompt."""
    rows = _section("data_notices", policy)
    return str(rows.get(str(provider or "").lower()) or "")


def thinking_policy(policy: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    data = _section("thinking", policy)
    order = [str(x) for x in (data.get("order") or ["off", "low", "medium", "high"])]
    levels = data.get("levels") if isinstance(data.get("levels"), dict) else {}
    providers = data.get("providers") if isinstance(data.get("providers"), dict) else {}
    try:
        threshold = float(data.get("quota_downgrade_below_percent") or 0)
    except (TypeError, ValueError):
        threshold = 0.0
    return {
        "order": order,
        "task_levels": {str(k): str(v) for k, v in (data.get("task_levels") or {}).items()},
        "levels": levels,
        "providers": providers,
        "quota_downgrade_below_percent": threshold,
    }


def thinking_level_for_task(task_type: str, policy: Optional[Dict[str, Any]] = None) -> str:
    data = thinking_policy(policy)
    return data["task_levels"].get(str(task_type or ""), data["order"][0])


def thinking_support(provider: str, model: str,
                     policy: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Gaya parameter pemikiran yang boleh dikirim untuk provider+model ini."""
    data = thinking_policy(policy)
    row = data["providers"].get(str(provider or "").lower())
    if not isinstance(row, dict):
        return {"style": "none", "source": ""}
    patterns = [str(p) for p in (row.get("models") or [])]
    mid = str(model or "").lower()
    matched = any(_glob_match(p, mid) for p in patterns)
    if not matched:
        return {"style": "none", "source": str(row.get("source") or "")}
    return {"style": str(row.get("style") or "none"), "source": str(row.get("source") or "")}


def downgrade_level(level: str, policy: Optional[Dict[str, Any]] = None) -> str:
    order = thinking_policy(policy)["order"]
    try:
        idx = order.index(str(level))
    except ValueError:
        return order[0]
    return order[max(0, idx - 1)]


def thinking_token_budget(level: str, policy: Optional[Dict[str, Any]] = None) -> int:
    levels = thinking_policy(policy)["levels"]
    row = levels.get(str(level)) or {}
    try:
        return int(row.get("token_budget") or 0)
    except (TypeError, ValueError):
        return 0


def thinking_latency_factor(level: str, policy: Optional[Dict[str, Any]] = None) -> float:
    levels = thinking_policy(policy)["levels"]
    row = levels.get(str(level)) or {}
    try:
        return float(row.get("latency_factor") or 1.0)
    except (TypeError, ValueError):
        return 1.0


def _glob_match(pattern: str, value: str) -> bool:
    """Pencocokan sederhana: '*' hanya di akhir/awal pola."""
    pattern = str(pattern or "").lower()
    value = str(value or "").lower()
    if not pattern:
        return False
    if pattern == "*":
        return True
    if pattern.endswith("*"):
        return value.startswith(pattern[:-1])
    if pattern.startswith("*"):
        return value.endswith(pattern[1:])
    return pattern == value


def matches_any(patterns: List[str], value: str) -> bool:
    return any(_glob_match(p, value) for p in patterns or [])


def discovery_policy(policy: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    data = _section("model_discovery", policy)
    out: Dict[str, Any] = {
        "cache_hours": int(data.get("cache_hours") or 0),
        "timeout_seconds": float(data.get("timeout_seconds") or 0),
        "exclude_patterns": [str(p).lower() for p in (data.get("exclude_patterns") or [])],
        "gemini_required_method": str(data.get("gemini_required_method") or ""),
        "ready_after_real_use": bool(data.get("ready_after_real_use", True)),
        "boot_providers": [str(p).lower() for p in (data.get("boot_providers") or [])],
    }
    return out
