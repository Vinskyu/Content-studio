#!/usr/bin/env python3
"""Gerbang tunggal semua panggilan LLM (quota governor).

Setiap panggilan model — llm_hub, operator, brief, referensi, tes model, dan
CLI Antigravity — melewati `run()` di modul ini. Modul ini mengurus:

- ledger per provider yang persisten & atomik (sisa kuota, waktu reset dari
  header respons nyata, latensi EWMA, kesehatan, laju adaptif);
- pacing adaptif AIMD: laju turun setengah saat 429 (Retry-After dihormati)
  dan naik pelan saat lancar; permintaan yang melebihi laju MENUNGGU;
- pemilihan shortlist maksimal 3 model dari tier (tanpa eksplorasi), skor
  kecocokan tier x sisa kuota x kesehatan x kecepatan, sticky per percakapan;
- kebijakan gagal: maksimal SATU pindah ke provider berbeda, tanpa ulang pada
  model yang sama, tanpa pindah untuk 401/403/404/400;
- circuit breaker persisten dan deteksi badai (mode aman);
- pelindung bug: batas konkurensi, batas per menit, tenggat, dan maksimal 3
  panggilan per permintaan.

Angka-angka kebijakan dibaca dari engine/config/models_policy.json.
"""

import os
import sys

_SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
if sys.path and sys.path[0] == _SCRIPT_DIR:
    sys.path.pop(0)
_ROOT_DIR = os.path.dirname(_SCRIPT_DIR)
if _ROOT_DIR not in sys.path:
    sys.path.append(_ROOT_DIR)

import contextlib
import json
import threading
import time
from typing import Any, Callable, Dict, List, Optional

from engine import model_ledger
from engine import model_policy
from engine import usage_tracker as ut
from engine.runtime import get_root_dir

STATE_REL_PATH = os.path.join("config", "quota_state.json")

# Status HTTP yang TIDAK memicu pindah provider maupun antrean.
NON_RETRYABLE_STATUS = (400, 401, 403, 404, 422)

_LOCK = threading.RLock()
_SEMAPHORE: Optional[threading.Semaphore] = None
_SEMAPHORE_SIZE = 0
_MINUTE_HITS: List[float] = []


class GovernorError(Exception):
    """Kegagalan panggilan yang penyebabnya harus ditampilkan ke pengguna."""

    def __init__(self, status: int, message: str, provider: str = "",
                 retry_after: int = 0, offline: bool = False):
        super().__init__(message)
        self.status = int(status or 0)
        self.provider = provider
        self.retry_after = int(retry_after or 0)
        self.offline = bool(offline)


class GovernorBusy(Exception):
    """Belum ada provider siap; permintaan sebaiknya masuk antrean."""

    def __init__(self, message: str, wait_seconds: int = 0, provider: str = ""):
        super().__init__(message)
        self.wait_seconds = int(wait_seconds or 0)
        self.provider = provider


# ── State persisten ──────────────────────────────────────────────────────────

def state_path() -> str:
    return os.path.join(get_root_dir(), STATE_REL_PATH)


def _empty_provider() -> Dict[str, Any]:
    return {
        "rate_per_minute": 0,
        "initial_rate_per_minute": 0,
        "next_allowed_at": 0.0,
        "latency_ewma_ms": 0.0,
        "health": "ok",
        "cooldown_until": 0.0,
        "successes": 0,
        "failures": 0,
        "last_status": 0,
        "remaining": None,
        "reset_at": 0,
        "last_provider_error": "",
    }


def default_state() -> Dict[str, Any]:
    return {
        "version": 1,
        "providers": {},
        "model_cooldowns": {},
        "storm": {"failures": [], "paused_until": 0.0, "events": []},
        "minute": {"window_start": 0.0, "count": 0},
        "sticky": {},
    }


def load_state() -> Dict[str, Any]:
    path = state_path()
    data: Any = {}
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as handle:
                data = json.load(handle)
        except Exception:
            data = {}
    state = default_state()
    if isinstance(data, dict):
        if isinstance(data.get("providers"), dict):
            state["providers"] = data["providers"]
        if isinstance(data.get("model_cooldowns"), dict):
            state["model_cooldowns"] = {
                str(k): float(v or 0.0) for k, v in data["model_cooldowns"].items()
            }
        if isinstance(data.get("storm"), dict):
            state["storm"].update({
                "failures": list(data["storm"].get("failures") or []),
                "paused_until": float(data["storm"].get("paused_until") or 0.0),
                "events": list(data["storm"].get("events") or []),
            })
        if isinstance(data.get("minute"), dict):
            state["minute"].update({
                "window_start": float(data["minute"].get("window_start") or 0.0),
                "count": int(data["minute"].get("count") or 0),
            })
        if isinstance(data.get("sticky"), dict):
            state["sticky"] = {str(k): v for k, v in data["sticky"].items() if isinstance(v, dict)}
    return state


def save_state(state: Dict[str, Any]) -> bool:
    try:
        from engine.runtime import atomic_write_json
        return atomic_write_json(state_path(), state)
    except Exception:
        return False


def _provider_state(state: Dict[str, Any], provider: str) -> Dict[str, Any]:
    pid = str(provider or "").lower()
    row = state["providers"].get(pid)
    if not isinstance(row, dict):
        row = _empty_provider()
        state["providers"][pid] = row
    for key, value in _empty_provider().items():
        row.setdefault(key, value)
    if not row.get("initial_rate_per_minute"):
        initial = model_policy.initial_rate(pid)["requests_per_minute"]
        row["initial_rate_per_minute"] = initial
        if not row.get("rate_per_minute"):
            row["rate_per_minute"] = initial
    if not row.get("rate_per_minute"):
        row["rate_per_minute"] = row["initial_rate_per_minute"]
    return row


def reset_runtime_memory() -> None:
    """Bersihkan cache proses (semaphore & hitungan menit) — dipakai tes."""
    global _SEMAPHORE, _SEMAPHORE_SIZE
    with _LOCK:
        _SEMAPHORE = None
        _SEMAPHORE_SIZE = 0
        _MINUTE_HITS.clear()


# ── Status kesehatan & cooldown ──────────────────────────────────────────────

def _pair_key(provider: str, model: str = "") -> str:
    pid = str(provider or "").lower().strip()
    mid = str(model or "").strip()
    return f"{pid}:{mid}" if mid else pid


def cooldown_remaining(provider: str, state: Optional[Dict[str, Any]] = None, model: str = "") -> int:
    state = state or load_state()
    now = time.time()
    pid = str(provider or "").lower().strip()
    row = _provider_state(state, pid)
    prov_rem = max(0, int(float(row.get("cooldown_until") or 0) - now))
    mc = state.get("model_cooldowns") or {}
    if model:
        pair_rem = max(0, int(float(mc.get(_pair_key(pid, model)) or 0) - now))
        return max(pair_rem, prov_rem)
    any_model_rem = max(
        (max(0, int(float(v or 0) - now)) for k, v in mc.items() if k.startswith(f"{pid}:")),
        default=0,
    )
    return max(prov_rem, any_model_rem)


def is_available(provider: str, state: Optional[Dict[str, Any]] = None, model: str = "") -> bool:
    state = state or load_state()
    if float(state["storm"].get("paused_until") or 0) > time.time():
        return False
    return cooldown_remaining(provider, state, model=model) == 0


def storm_paused(state: Optional[Dict[str, Any]] = None) -> bool:
    state = state or load_state()
    return float(state["storm"].get("paused_until") or 0) > time.time()


def _storm_wait(state: Dict[str, Any]) -> int:
    return max(0, int(float(state["storm"].get("paused_until") or 0) - time.time()))


def _note_failure(state: Dict[str, Any], provider: str, status: int, message: str,
                  latency_ms: float = 15000.0) -> None:
    now = time.time()
    row = _provider_state(state, provider)
    row["failures"] = int(row.get("failures") or 0) + 1
    row["last_status"] = int(status or 0)
    row["last_provider_error"] = str(message or "")[:200]
    row["health"] = "degraded"
    # Penalti EWMA latensi agar pasangan yang gagal turun prioritasnya.
    ewma = float(row.get("latency_ewma_ms") or 0.0)
    penalty = max(float(latency_ms or 0.0), 15000.0)
    row["latency_ewma_ms"] = round(penalty if ewma <= 0 else (ewma * 0.7 + penalty * 0.3), 1)
    storm = state["storm"]
    failures = [float(t) for t in storm.get("failures") or []]
    policy = model_policy.storm_policy()
    failures.append(now)
    failures = [t for t in failures if now - t <= policy["window_seconds"]]
    storm["failures"] = failures
    if policy["failure_threshold"] and len(failures) >= policy["failure_threshold"]:
        storm["paused_until"] = now + policy["pause_seconds"]
        events = list(storm.get("events") or [])
        events.append({"at": int(now), "reason": "badai kegagalan",
                       "failures": len(failures), "pause_seconds": policy["pause_seconds"]})
        storm["events"] = events[-20:]
        storm["failures"] = []


def _note_success(state: Dict[str, Any], provider: str, latency_ms: float, model: str = "") -> None:
    row = _provider_state(state, provider)
    row["successes"] = int(row.get("successes") or 0) + 1
    row["health"] = "ok"
    row["last_status"] = 200
    row["cooldown_until"] = 0.0
    row["next_allowed_at"] = 0.0
    if model:
        state.setdefault("model_cooldowns", {}).pop(_pair_key(provider, model), None)
    ewma = float(row.get("latency_ewma_ms") or 0.0)
    row["latency_ewma_ms"] = round(latency_ms if ewma <= 0 else (ewma * 0.7 + latency_ms * 0.3), 1)
    pacing = model_policy.pacing()
    initial = float(row.get("initial_rate_per_minute") or 0)
    rate = float(row.get("rate_per_minute") or 0)
    if initial > 0:
        row["rate_per_minute"] = round(min(initial, rate + initial * pacing["increase_per_success"]), 2)


def _note_throttled(state: Dict[str, Any], provider: str, retry_after: int = 0, model: str = "") -> int:
    """AIMD: laju turun setengah, cooldown pada pasangan (provider, model)."""
    row = _provider_state(state, provider)
    pacing = model_policy.pacing()
    initial = float(row.get("initial_rate_per_minute") or 0)
    rate = float(row.get("rate_per_minute") or 0)
    floor = initial * pacing["min_rate_ratio"] if initial else 1.0
    row["rate_per_minute"] = round(max(floor, rate * pacing["decrease_factor"]), 2)
    wait = int(retry_after or model_policy.cooldown_seconds())
    until = time.time() + max(1, wait)
    if model:
        state.setdefault("model_cooldowns", {})[_pair_key(provider, model)] = until
    else:
        row["cooldown_until"] = until
    row["health"] = "cooling"
    return max(1, wait)


def _note_circuit_open(state: Dict[str, Any], provider: str, model: str = "") -> int:
    row = _provider_state(state, provider)
    wait = model_policy.cooldown_seconds()
    until = time.time() + max(1, wait)
    if model:
        state.setdefault("model_cooldowns", {})[_pair_key(provider, model)] = until
    else:
        row["cooldown_until"] = until
    row["health"] = "cooling"
    return max(1, wait)


def note_headers(provider: str, headers: Any) -> None:
    """Simpan sisa kuota + waktu reset dari header respons nyata."""
    try:
        ut.update_from_headers(provider, headers)
    except Exception:
        return
    try:
        status = ut.quota_status(provider)
    except Exception:
        return
    with _LOCK:
        state = load_state()
        row = _provider_state(state, provider)
        row["remaining"] = status.get("remaining")
        row["reset_at"] = int(status.get("retry_after_until") or 0)
        save_state(state)


# ── Pacing & batas global ────────────────────────────────────────────────────

def _global_semaphore() -> threading.Semaphore:
    global _SEMAPHORE, _SEMAPHORE_SIZE
    size = model_policy.limits()["max_concurrent"] or 1
    with _LOCK:
        if _SEMAPHORE is None or _SEMAPHORE_SIZE != size:
            _SEMAPHORE = threading.Semaphore(size)
            _SEMAPHORE_SIZE = size
        return _SEMAPHORE


def _reserve_minute_slot(state: Dict[str, Any]) -> None:
    limit = model_policy.limits()["max_per_minute"]
    now = time.time()
    global _MINUTE_HITS
    with _LOCK:
        _MINUTE_HITS = [t for t in _MINUTE_HITS if now - t < 60]
        window_start = float(state["minute"].get("window_start") or 0)
        count = int(state["minute"].get("count") or 0)
        if now - window_start >= 60:
            window_start, count = now, 0
        if limit and (len(_MINUTE_HITS) >= limit or count >= limit):
            sleep_for = max(0.0, 60 - (now - min(_MINUTE_HITS or [now])))
            if sleep_for > 0:
                time.sleep(min(sleep_for, 60))
            now = time.time()
            _MINUTE_HITS = [t for t in _MINUTE_HITS if now - t < 60]
        _MINUTE_HITS.append(now)
        state["minute"] = {"window_start": window_start, "count": count + 1}


def wait_for_pacing(provider: str, deadline: Optional[float] = None) -> float:
    """Tunggu sampai token bucket provider mengizinkan; tidak pernah gagal cepat."""
    waited = 0.0
    state = load_state()
    row = _provider_state(state, provider)
    now = time.time()
    next_at = float(row.get("next_allowed_at") or 0)
    if next_at > now:
        pause = next_at - now
        max_wait = model_policy.pacing()["max_wait_seconds"]
        if max_wait and pause > max_wait:
            raise GovernorBusy(
                f"Laju {provider} sedang dibatasi; coba lagi sekitar {int(pause)} detik.",
                wait_seconds=int(pause), provider=provider,
            )
        if deadline is not None and now + pause > deadline:
            raise GovernorBusy(
                f"Menunggu laju {provider} melebihi tenggat permintaan.",
                wait_seconds=int(pause), provider=provider,
            )
        time.sleep(pause)
        waited += pause
        now = time.time()
    rate = float(row.get("rate_per_minute") or 0) or float(row.get("initial_rate_per_minute") or 0)
    interval = 60.0 / rate if rate > 0 else 0.0
    state = load_state()
    row = _provider_state(state, provider)
    row["next_allowed_at"] = now + interval
    save_state(state)
    return waited


# ── Pemilihan kandidat ───────────────────────────────────────────────────────

def _catalog_rows(cfg: Dict[str, Any]) -> List[Dict[str, Any]]:
    from engine import provider_config as pc

    catalog = pc.catalog(cfg)
    providers = catalog.get("providers") or []
    if isinstance(providers, dict):
        rows = [dict(v, id=k) for k, v in providers.items() if isinstance(v, dict)]
    else:
        rows = [dict(p) for p in providers if isinstance(p, dict)]
    return rows


def _model_tier(model: Dict[str, Any]) -> Optional[str]:
    return model.get("tier") or model_policy.tier_for_model(str(model.get("id") or ""))


def _quota_factor(provider: str, row: Dict[str, Any]) -> float:
    status = str(row.get("status") or "ok").lower()
    if status == "exhausted":
        return 0.0
    try:
        percent = float(row.get("percent") or 0.0)
    except (TypeError, ValueError):
        percent = 0.0
    return max(0.1, 1.0 - (percent / 100.0) * 0.5)


def score_candidate(candidate: Dict[str, Any], tier_match: float,
                    provider_row: Dict[str, Any], governor_row: Dict[str, Any]) -> float:
    quota = _quota_factor(candidate.get("provider", ""), provider_row)
    health = 1.0 if str(governor_row.get("health") or "ok") == "ok" else 0.3
    latency = float(governor_row.get("latency_ewma_ms") or 0.0)
    threshold_ms = model_policy.latency_threshold(candidate.get("task_type") or "fast_chat") * 1000.0
    speed = 1.0 if threshold_ms <= 0 else max(0.1, min(1.0, threshold_ms / max(latency, 1.0)))
    return round(tier_match * quota * health * speed, 4)


def shortlist(cfg: Dict[str, Any], providers: Optional[List[str]], model: Optional[str],
              profile: Dict[str, Any], task_type: str,
              conversation_id: str = "") -> List[Dict[str, Any]]:
    """Model bertier saja, maksimal `shortlist_size`, tanpa eksplorasi berurutan."""
    from engine import provider_config as pc

    manual = bool(providers)
    wanted_provider = (providers[0] if providers else "").lower()
    wanted_model = str(model or "").strip()
    wanted_tier = "strong" if model_policy.task_kind(task_type) == "heavy" else "fast"

    rows = _catalog_rows(cfg)
    usage = ut.summary()
    state = load_state()
    scored: List[Dict[str, Any]] = []
    for row in rows:
        pid = str(row.get("id") or "").lower()
        if not pid:
            continue
        if manual and pid != wanted_provider:
            continue
        if not manual and not row.get("configured"):
            continue
        governor_row = _provider_state(state, pid)
        quota_row = (usage.get("providers") or {}).get(pid) or {}
        for item in row.get("models") or []:
            if not isinstance(item, dict):
                continue
            mid = str(item.get("id") or "")
            if not mid:
                continue
            if manual and wanted_model and mid != wanted_model:
                continue
            tier = _model_tier(item)
            if not tier and not manual:
                continue  # model tanpa tier hanya boleh dipilih manual
            match = 1.0 if tier == wanted_tier else 0.4
            scored.append({
                "provider": pid,
                "provider_label": row.get("label") or pid,
                "model": mid,
                "model_label": item.get("label") or mid,
                "tier": tier,
                "kind": row.get("kind") or "direct",
                "task_type": task_type,
                "score": score_candidate({"provider": pid, "task_type": task_type},
                                         match, quota_row, governor_row),
            })
    scored.sort(key=lambda c: c["score"], reverse=True)
    limit = model_policy.shortlist_size() or 1
    shortlisted = scored[:max(2, limit)]
    if manual:
        shortlisted = scored[:1]

    # Sticky per percakapan: model yang sama dipakai lagi bila masih sehat.
    if conversation_id and not manual:
        sticky = (state.get("sticky") or {}).get(conversation_id) or {}
        sticky_provider = str(sticky.get("provider") or "")
        sticky_model = str(sticky.get("model") or "")
        if sticky_provider and is_available(sticky_provider, state):
            for idx, cand in enumerate(shortlisted):
                if cand["provider"] == sticky_provider and cand["model"] == sticky_model:
                    shortlisted.insert(0, shortlisted.pop(idx))
                    break
    return shortlisted


def _remember_sticky(conversation_id: str, provider: str, model: str) -> None:
    if not conversation_id:
        return
    with _LOCK:
        state = load_state()
        sticky = state.get("sticky") if isinstance(state.get("sticky"), dict) else {}
        sticky[conversation_id] = {"provider": provider, "model": model, "at": int(time.time())}
        if len(sticky) > 200:
            ordered = sorted(sticky.items(), key=lambda kv: kv[1].get("at") or 0, reverse=True)
            sticky = dict(ordered[:200])
        state["sticky"] = sticky
        save_state(state)


# ── Kebijakan gagal ──────────────────────────────────────────────────────────

def _record_history(provider: str, model: str, task_type: str, tokens: int,
                    status: str, latency_ms: int, reason: str, calls: int,
                    reported_model: str = "", serving_provider: str = "") -> None:
    """Catat metadata panggilan; tidak pernah menyimpan kunci atau header."""
    try:
        from engine import call_history
        call_history.record(provider=provider, model=model, task_type=task_type,
                            tokens=tokens, status=status, latency_ms=latency_ms,
                            reason=reason, calls=calls,
                            reported_model=reported_model,
                            serving_provider=serving_provider)
    except Exception:
        return


def classify(exc: Exception) -> Dict[str, Any]:
    import socket
    from engine.runtime import redact_secrets
    status = int(getattr(exc, "status", 0) or 0)
    retry_after = int(getattr(exc, "retry_after", 0) or 0)
    offline = bool(getattr(exc, "offline", False))
    text = redact_secrets(str(exc) or exc.__class__.__name__)
    low = text.lower()
    if status in NON_RETRYABLE_STATUS:
        return {"action": "fail", "status": status, "reason": text[:200]}
    if status == 429:
        return {"action": "switch", "status": status, "retry_after": retry_after,
                "reason": "batas laju provider"}
    if status == 0 and not retry_after:
        is_local_net = (
            offline
            or isinstance(exc, (ConnectionError, socket.gaierror))
            or (isinstance(exc, OSError) and not isinstance(exc, TimeoutError) and "ttft" not in low)
            or any(k in low for k in (
                "koneksi", "connection", "name resolution", "nodename",
                "dns", "network is unreachable", "no route to host",
                "offline", "failed to resolve",
            ))
        )
        if is_local_net:
            return {"action": "offline", "status": 0, "reason": text[:200]}
        if isinstance(exc, TimeoutError) or "timeout" in low or "timed out" in low or "ttft" in low:
            return {"action": "switch", "status": 0, "retry_after": retry_after,
                    "reason": "tenggat provider terlampaui"}
        return {"action": "fail", "status": 0, "reason": text[:200]}
    if status >= 500 or status in (408, 409):
        return {"action": "switch", "status": status, "retry_after": retry_after,
                "reason": f"provider gagal (HTTP {status})"}
    return {"action": "fail", "status": status, "reason": text[:200]}


BILLING_HINTS = ("billing", "limit 0", "credit", "insufficient", "payment",
                 "not available in your", "quota 0", "free tier")


def _billing_failure(exc: Exception) -> bool:
    """402/403 atau pesan tagihan: model tidak gratis untuk akun ini."""
    status = int(getattr(exc, "status", 0) or 0)
    message = str(exc or "").lower()
    if status == 402:
        return True
    if status == 403 and any(hint in message for hint in ("billing", "limit 0", "credit", "payment")):
        return True
    return any(hint in message for hint in BILLING_HINTS) and status in (0, 402, 403, 429)


def run(candidates: List[Dict[str, Any]], invoke: Callable[[Dict[str, Any]], Dict[str, Any]],
        *, task_type: str = "fast_chat", manual: bool = False, allow_fallback: bool = True,
        conversation_id: str = "", deadline_seconds: Optional[float] = None,
        require_free: bool = False, max_calls_limit: Optional[int] = None,
        bypass_cooldown: bool = False) -> Dict[str, Any]:
    """Jalankan satu permintaan lewat gerbang; kembalikan hasil + jejak keputusan.

    `require_free` dipakai mode Auto gratis: kandidat berbayar/belum terbukti
    dilewati, pindah mengikuti `max_provider_switches` dari models_policy.json.
    `bypass_cooldown` dipakai tombol manual Coba lagi agar menembus cooldown.
    """
    if not candidates:
        raise GovernorBusy("Belum ada agen siap; permintaan bisa menunggu otomatis.",
                           wait_seconds=model_policy.queue_policy()["poll_seconds"])
    deadline = time.time() + float(deadline_seconds or model_policy.deadline_seconds())
    max_calls = model_policy.max_calls_per_request() or 1
    if max_calls_limit:
        max_calls = max(1, int(max_calls_limit))
    elif require_free:
        switches = int(model_policy.queue_policy().get("max_provider_switches") or 1)
        max_calls = max(1, 1 + max(0, switches))
    if manual or not allow_fallback:
        candidates = candidates[:1]

    calls = 0
    switched_from = ""
    failed_providers: List[str] = []
    waited_total = 0.0
    last_error: Optional[Exception] = None
    retry_after_wait = False

    while True:
        if calls >= max_calls:
            break
        if time.time() >= deadline:
            raise GovernorBusy("Tenggat permintaan habis.", wait_seconds=0)

        with _LOCK:
            state = load_state()
        paused = _storm_wait(state)
        if paused and not manual and not bypass_cooldown:
            raise GovernorBusy(
                f"Mode aman aktif setelah badai kegagalan; coba lagi sekitar {paused} detik.",
                wait_seconds=paused,
            )

        candidate = _next_candidate(candidates, failed_providers, state, manual or bypass_cooldown)
        if candidate is None:
            if retry_after_wait or not manual:
                candidate = _waiting_candidate(candidates, failed_providers, state, deadline)
            if candidate is None:
                break
            retry_after_wait = True

        provider = str(candidate.get("provider") or "")
        model_id = str(candidate.get("model") or "")
        if require_free and not model_ledger.auto_eligible(provider, model_id):
            # Berbayar, ditagih akun, atau perlu dicurigai: tidak pernah dipanggil Auto.
            failed_providers.append(provider)
            continue
        if require_free and candidate.get("thinking"):
            candidate = dict(candidate)
            usage_rows = (ut.summary().get("providers") or {})
            used_percent = float((usage_rows.get(provider) or {}).get("percent") or 0.0)
            threshold = model_policy.thinking_policy()["quota_downgrade_below_percent"]
            if threshold and used_percent >= (100.0 - threshold):
                candidate["thinking"] = model_policy.downgrade_level(candidate["thinking"])
                candidate["thinking_downgraded"] = True
        pair_cd = 0 if bypass_cooldown else cooldown_remaining(provider, state, model=model_id)
        if pair_cd > 0 and not manual:
            failed_providers.append(provider)
            continue
        if pair_cd > 0 and manual:
            raise GovernorBusy(
                f"Menunggu {provider}, lanjut otomatis.",
                wait_seconds=pair_cd, provider=provider,
            )

        if str(candidate.get("kind") or "") != "cli":
            # Provider CLI lokal (Antigravity) tidak punya laju HTTP untuk
            # ditahan: pacing hanya berlaku untuk provider jaringan.
            waited_total += wait_for_pacing(provider, deadline)
        sem = _global_semaphore()
        acquired_at = time.time()
        if not sem.acquire(timeout=max(0.0, deadline - acquired_at)):
            raise GovernorBusy("Antrean panggilan penuh; permintaan menunggu.",
                               wait_seconds=model_policy.queue_policy()["poll_seconds"])
        try:
            with _LOCK:
                state = load_state()
                _reserve_minute_slot(state)
                save_state(state)
            started = time.time()
            calls += 1
            try:
                result = invoke(candidate)
            except Exception as exc:  # noqa: BLE001 - klasifikasi terpusat di sini
                latency_ms = (time.time() - started) * 1000.0
                last_error = exc
                decision = classify(exc)
                if decision["action"] == "offline":
                    # Tanpa jaringan / DNS lokal: tunda, JANGAN sentuh cooldown.
                    raise GovernorBusy(
                        "Tidak ada koneksi ke provider; permintaan ditunda.",
                        wait_seconds=model_policy.queue_policy()["poll_seconds"], provider=provider,
                    ) from exc
                if _billing_failure(exc):
                    # Bukan kegagalan provider: tandai persisten, keluarkan dari Auto,
                    # dan hitung sebagai satu-satunya pindah yang diizinkan.
                    model_ledger.mark_paid_for_account(provider, model_id,
                                                       str(decision["reason"])[:160])
                    _record_history(provider, model_id, task_type,
                                    0, "billing", int(latency_ms),
                                    "tidak gratis untuk akun ini", calls)
                    failed_providers.append(provider)
                    switched_from = switched_from or provider
                    if manual or not allow_fallback:
                        raise GovernorError(
                            decision["status"] or 402,
                            f"Model {model_id} tidak gratis untuk akun ini: {decision['reason']}",
                            provider=provider,
                        ) from exc
                    continue
                if decision["action"] == "fail":
                    raise GovernorError(
                        decision["status"], decision["reason"], provider=provider,
                        retry_after=int(getattr(exc, "retry_after", 0) or 0),
                    ) from exc
                _record_history(provider, model_id, task_type,
                                0, str(decision["status"]), int(latency_ms),
                                decision["reason"], calls)
                with _LOCK:
                    state = load_state()
                    _note_failure(state, provider, decision["status"], decision["reason"], latency_ms=latency_ms)
                    if decision["status"] == 429:
                        _note_throttled(state, provider, decision.get("retry_after") or 0, model=model_id)
                    else:
                        _note_circuit_open(state, provider, model=model_id)
                    save_state(state)
                failed_providers.append(provider)
                switched_from = switched_from or provider
                if manual or not allow_fallback:
                    raise GovernorError(
                        decision["status"], decision["reason"], provider=provider,
                        retry_after=int(getattr(exc, "retry_after", 0) or 0),
                    ) from exc
                continue

            latency_ms = (time.time() - started) * 1000.0
            with _LOCK:
                state = load_state()
                _note_success(state, provider, latency_ms, model=model_id)
                save_state(state)
            reported_model = str(result.get("reported_model") or "")
            serving_provider = str(result.get("serving_provider") or "")
            mismatch = bool(reported_model and candidate.get("model")
                            and reported_model != candidate.get("model"))
            reasons: List[str] = []
            if switched_from:
                reasons.append(f"pindah dari {switched_from}")
            if waited_total:
                reasons.append(f"menunggu {round(waited_total, 1)} dtk")
            if mismatch:
                reasons.append(f"model dilaporkan {reported_model}")
            if candidate.get("thinking_downgraded"):
                reasons.append(f"pemikiran turun ke {candidate.get('thinking')}")
            _record_history(
                provider,
                str(result.get("model") or candidate.get("model") or ""),
                task_type,
                int(result.get("tokens") or 0),
                "ok",
                int(latency_ms),
                "; ".join(reasons),
                calls,
                reported_model=reported_model,
                serving_provider=serving_provider,
            )
            _remember_sticky(conversation_id, provider, str(candidate.get("model") or ""))
            outcome = {
                "provider": provider,
                "model": str(candidate.get("model") or ""),
                "model_label": candidate.get("model_label") or candidate.get("model"),
                "tier": candidate.get("tier"),
                "switched_from": switched_from,
                "calls": calls,
                "waited_seconds": round(waited_total, 2),
                "latency_ms": int(latency_ms),
                "thinking": candidate.get("thinking") or "",
                "thinking_downgraded": bool(candidate.get("thinking_downgraded")),
                "result": result,
            }
            return outcome
        finally:
            sem.release()

    provider_hint = str((candidates[0] or {}).get("provider") or "") if candidates else ""
    status = int(getattr(last_error, "status", 0) or 0)
    message = str(last_error) if last_error else "Semua provider gagal"
    raise GovernorError(status, message[:200], provider=provider_hint,
                        retry_after=int(getattr(last_error, "retry_after", 0) or 0))


@contextlib.contextmanager
def gate(provider: str = "legacy_router", task_type: str = "fast_chat",
         deadline_seconds: Optional[float] = None):
    """Gerbang untuk pemanggil yang mengurus failover internal sendiri.

    Dipakai jalur lama (router multi-key) agar tetap melewati satu pintu:
    mode aman badai, pacing adaptif, batas konkurensi, dan batas per menit.
    """
    deadline = time.time() + float(deadline_seconds or model_policy.deadline_seconds())
    state = load_state()
    if storm_paused(state):
        raise GovernorBusy(
            f"Mode aman aktif setelah badai kegagalan; coba lagi sekitar {_storm_wait(state)} detik.",
            wait_seconds=_storm_wait(state), provider=provider,
        )
    wait_for_pacing(provider, deadline)
    sem = _global_semaphore()
    if not sem.acquire(timeout=max(0.0, deadline - time.time())):
        raise GovernorBusy("Antrean panggilan penuh; permintaan menunggu.",
                           wait_seconds=model_policy.queue_policy()["poll_seconds"],
                           provider=provider)
    try:
        state = load_state()
        _reserve_minute_slot(state)
        save_state(state)
        yield {"provider": provider, "task_type": task_type}
    finally:
        sem.release()


def prepare_candidates(candidates: List[Dict[str, Any]], task_type: str,
                       conversation_id: str = "") -> List[Dict[str, Any]]:
    """Normalisasi shortlist: satu model per provider, maksimal `shortlist_size`.

    Cadangan tidak pernah berada di provider yang sama, dan urutan mengikuti
    skor pemanggil. Sticky per percakapan hanya mengangkat model yang memang
    sudah ada di shortlist.
    """
    prepared: List[Dict[str, Any]] = []
    seen_providers = set()
    for candidate in candidates or []:
        if not isinstance(candidate, dict):
            continue
        provider = str(candidate.get("provider") or "").lower()
        model = str(candidate.get("model") or "")
        if not provider or not model:
            continue
        if provider in seen_providers:
            continue
        seen_providers.add(provider)
        # Salin seluruh kandidat: penanda tambahan (mis. `unclassified` dari
        # aturan anti-kosong M3) harus tetap terbaca setelah normalisasi.
        item = dict(candidate)
        item.update({
            "provider": provider,
            "model": model,
            "model_label": candidate.get("model_label") or model,
            "kind": candidate.get("kind") or "direct",
            "tier": candidate.get("tier") or model_policy.tier_for_model(model),
            "task_type": task_type,
        })
        prepared.append(item)
    limit = max(1, model_policy.shortlist_size() or 1)
    prepared = prepared[:limit]
    if conversation_id and prepared:
        sticky = (load_state().get("sticky") or {}).get(conversation_id) or {}
        sticky_provider = str(sticky.get("provider") or "")
        sticky_model = str(sticky.get("model") or "")
        for idx, candidate in enumerate(prepared):
            if candidate["provider"] == sticky_provider and candidate["model"] == sticky_model:
                prepared.insert(0, prepared.pop(idx))
                break
    return prepared


def _next_candidate(candidates: List[Dict[str, Any]], failed_providers: List[str],
                    state: Dict[str, Any], manual: bool) -> Optional[Dict[str, Any]]:
    for candidate in candidates:
        provider = str(candidate.get("provider") or "")
        model_id = str(candidate.get("model") or "")
        if provider in failed_providers:
            continue  # dilarang mengulang model/provider yang baru gagal
        if cooldown_remaining(provider, state, model=model_id) > 0 and not manual:
            continue
        return candidate
    return None


def _waiting_candidate(candidates: List[Dict[str, Any]], failed_providers: List[str],
                       state: Dict[str, Any], deadline: float) -> Optional[Dict[str, Any]]:
    """Satu panggilan setelah menunggu, hanya ke provider yang pulih."""
    now = time.time()
    best: Optional[Dict[str, Any]] = None
    best_wait = None
    for candidate in candidates:
        provider = str(candidate.get("provider") or "")
        model_id = str(candidate.get("model") or "")
        if provider in failed_providers:
            continue
        wait = cooldown_remaining(provider, state, model=model_id)
        if best_wait is None or wait < best_wait:
            best, best_wait = candidate, wait
    if best is None or best_wait is None:
        return None
    if now + best_wait >= deadline:
        return None
    if best_wait > 0:
        time.sleep(min(best_wait, max(0.0, deadline - now)))
    return best


# ── Ringkasan status untuk UI ────────────────────────────────────────────────

def provider_status(provider: str) -> Dict[str, Any]:
    state = load_state()
    row = _provider_state(state, provider)
    return {
        "provider": provider,
        "health": row.get("health") or "ok",
        "rate_per_minute": row.get("rate_per_minute"),
        "latency_ewma_ms": row.get("latency_ewma_ms"),
        "cooldown_remaining": cooldown_remaining(provider, state),
        "failures": row.get("failures"),
        "successes": row.get("successes"),
        "remaining": row.get("remaining"),
        "reset_at": row.get("reset_at"),
    }


def snapshot() -> Dict[str, Any]:
    state = load_state()
    return {
        "storm_paused_seconds": _storm_wait(state),
        "providers": {pid: provider_status(pid) for pid in state.get("providers") or {}},
        "limits": model_policy.limits(),
    }


def cli_main(argv: Optional[List[str]] = None) -> int:
    print(json.dumps(snapshot(), indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(cli_main())
