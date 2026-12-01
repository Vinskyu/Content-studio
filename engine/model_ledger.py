#!/usr/bin/env python3
"""Status nyata per model: gratis terbukti, perlu dicurigai, ditagih akun.

Modul ini menyimpan fakta yang hanya bisa diketahui dari pemakaian nyata
(satu panggilan berhasil, galat 402/403/"limit 0"/"billing", atau gagal uji
kemampuan ringan). Fakta itu dipakai Auto gratis dan label di sheet model.

Berkas status (`config/model_flags.json`) tidak pernah memuat kunci API,
prompt, atau jawaban model. Isinya hanya penanda per `provider/model`.
"""

import json
import os
import sys
import threading
import time
from typing import Any, Dict, Optional

_SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
if sys.path and sys.path[0] == _SCRIPT_DIR:
    sys.path.pop(0)
_ROOT_DIR = os.path.dirname(_SCRIPT_DIR)
if _ROOT_DIR not in sys.path:
    sys.path.append(_ROOT_DIR)

from engine import model_policy
from engine.runtime import get_root_dir

FLAGS_REL_PATH = os.path.join("config", "model_flags.json")
_LOCK = threading.RLock()

FREE = "free"
PAID = "paid"
UNPROVEN = "unproven"

_LABELS = {
    FREE: "Gratis",
    PAID: "Berbayar",
    UNPROVEN: "Belum terbukti gratis",
}


def flags_path() -> str:
    return os.path.join(get_root_dir(), FLAGS_REL_PATH)


def _key(provider: str, model: str) -> str:
    return f"{str(provider or '').lower()}/{str(model or '').strip()}"


def _empty() -> Dict[str, Any]:
    return {"version": 1, "models": {}}


def load() -> Dict[str, Any]:
    path = flags_path()
    data: Any = {}
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as handle:
                data = json.load(handle)
        except Exception:
            data = {}
    state = _empty()
    if isinstance(data, dict) and isinstance(data.get("models"), dict):
        state["models"] = data["models"]
    return state


def save(state: Dict[str, Any]) -> bool:
    path = flags_path()
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        tmp = f"{path}.{os.getpid()}.{threading.get_ident()}.tmp"
        with open(tmp, "w", encoding="utf-8") as handle:
            json.dump(state, handle, ensure_ascii=False, indent=2)
        os.replace(tmp, path)
        return True
    except OSError:
        return False


def _entry(state: Dict[str, Any], provider: str, model: str) -> Dict[str, Any]:
    rows = state.setdefault("models", {})
    row = rows.get(_key(provider, model))
    if not isinstance(row, dict):
        row = {}
        rows[_key(provider, model)] = row
    return row


def status(provider: str, model: str) -> Dict[str, Any]:
    with _LOCK:
        row = (load().get("models") or {}).get(_key(provider, model)) or {}
    return {
        "proven_free": bool(row.get("proven_free")),
        "suspect": bool(row.get("suspect")),
        "paid_for_account": bool(row.get("paid_for_account")),
        "checked": bool(row.get("checked")),
        "reported": str(row.get("reported") or ""),
        "message": str(row.get("message") or ""),
        "updated_at": int(row.get("updated_at") or 0),
    }


def mark_proven_free(provider: str, model: str) -> bool:
    """Satu pemakaian nyata berhasil: model ini gratis untuk akun ini."""
    with _LOCK:
        state = load()
        row = _entry(state, provider, model)
        row.update({"proven_free": True, "paid_for_account": False,
                    "updated_at": int(time.time())})
        row.pop("message", None)
        return save(state)


def mark_suspect(provider: str, model: str, message: str = "") -> bool:
    """Gagal uji kemampuan ringan: turun dari Auto, tetap bisa dipilih manual."""
    with _LOCK:
        state = load()
        row = _entry(state, provider, model)
        row.update({"suspect": True, "checked": True, "message": str(message)[:200],
                    "updated_at": int(time.time())})
        return save(state)


def mark_paid_for_account(provider: str, model: str, message: str = "") -> bool:
    """402/403/"limit 0"/"billing": model TIDAK gratis untuk akun ini (persisten)."""
    with _LOCK:
        state = load()
        row = _entry(state, provider, model)
        row.update({"paid_for_account": True, "proven_free": False,
                    "message": str(message or "tidak gratis untuk akun ini")[:200],
                    "updated_at": int(time.time())})
        return save(state)


def record_latency(provider: str, model: str, seconds: float, ok: bool = True) -> bool:
    """Catat latensi terukur (rata-rata bergerak) dan keberhasilan panggilan.

    Nilai awal bila belum ada pengukuran diambil dari tabel kebijakan
    `routing.initial_latency_ms`, bukan angka di kode.
    """
    alpha = float(model_policy.routing()["latency_ewma_alpha"])
    measured = max(0, int(float(seconds or 0) * 1000))
    with _LOCK:
        state = load()
        row = _entry(state, provider, model)
        previous = int(row.get("latency_ms") or 0)
        row["latency_ms"] = measured if not previous else int(
            alpha * measured + (1.0 - alpha) * previous)
        row["samples"] = int(row.get("samples") or 0) + 1
        key = "ok" if ok else "fail"
        row[key] = int(row.get(key) or 0) + 1
        row["updated_at"] = int(time.time())
        return save(state)


def latency(provider: str, model: str) -> Dict[str, Any]:
    """Latensi terukur terakhir (ms) dan tingkat keberhasilan."""
    with _LOCK:
        row = (load().get("models") or {}).get(_key(provider, model)) or {}
    samples = int(row.get("samples") or 0)
    ok = int(row.get("ok") or 0)
    fail = int(row.get("fail") or 0)
    total = ok + fail
    return {
        "latency_ms": int(row.get("latency_ms") or 0),
        "samples": samples,
        "success_rate": (ok / total) if total else 0.0,
    }


def mark_checked(provider: str, model: str, reported: str = "") -> bool:
    with _LOCK:
        state = load()
        row = _entry(state, provider, model)
        row.update({"checked": True, "updated_at": int(time.time())})
        if reported:
            row["reported"] = str(reported)[:120]
        return save(state)


def clear(provider: str, model: str) -> bool:
    with _LOCK:
        state = load()
        (state.get("models") or {}).pop(_key(provider, model), None)
        return save(state)


# ── Klasifikasi gratis ───────────────────────────────────────────────────────

def _price_is_zero(value: Any) -> bool:
    try:
        return float(str(value).strip() or "1") == 0.0
    except (TypeError, ValueError):
        return False


def classify(provider: str, model: str, entry: Optional[Dict[str, Any]] = None,
             policy: Optional[Dict[str, Any]] = None) -> str:
    """Kembalikan `free`, `paid`, atau `unproven` menurut aturan resmi provider."""
    provider = str(provider or "").lower()
    mid = str(model or "").strip()
    entry = entry if isinstance(entry, dict) else {}
    access = model_policy.free_access(provider, policy)
    rule = access["rule"]

    if rule == "never_free":
        return UNPROVEN
    if rule == "provider_quota":
        # Seluruh katalog provider ini dilayani dari kuota gratis (bukan harga 0
        # per model). Kuota habis ditangani gerbang kuota, bukan label ini.
        return FREE
    if rule == "id_suffix_or_zero_price":
        if mid.lower().endswith(str(access["free_suffix"]).lower()):
            return FREE
        pricing = entry.get("pricing") if isinstance(entry.get("pricing"), dict) else {}
        if pricing and _price_is_zero(pricing.get("prompt")) and _price_is_zero(pricing.get("completion")):
            return FREE
        if entry.get("free") is True:
            return FREE
        if pricing or entry.get("pricing_known"):
            return PAID
        return UNPROVEN

    patterns = access["auto_allow"]
    if model_policy.matches_any(patterns, mid):
        return FREE
    row = status(provider, mid)
    if row["proven_free"] and access.get("allow_proven_by_usage"):
        return FREE
    if not access.get("pricing_known") and not row["proven_free"]:
        return UNPROVEN
    return UNPROVEN


def label(kind: str) -> str:
    return _LABELS.get(str(kind), _LABELS[UNPROVEN])


def auto_eligible(provider: str, model: str, entry: Optional[Dict[str, Any]] = None,
                  policy: Optional[Dict[str, Any]] = None) -> bool:
    """Hanya model gratis yang belum ditagih dan belum dicurigai."""
    row = status(provider, model)
    if row["paid_for_account"] or row["suspect"]:
        return False
    return classify(provider, model, entry, policy) == FREE


def describe(provider: str, model: str, entry: Optional[Dict[str, Any]] = None,
             policy: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Ringkasan untuk UI: kelas gratis + penanda lain, tanpa data sensitif."""
    kind = classify(provider, model, entry, policy)
    row = status(provider, model)
    return {
        "freeClass": kind,
        "freeLabel": label(kind),
        "provenFree": row["proven_free"],
        "suspect": row["suspect"],
        "paidForAccount": row["paid_for_account"],
        "checked": row["checked"],
    }
