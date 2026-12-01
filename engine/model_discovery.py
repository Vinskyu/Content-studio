#!/usr/bin/env python3
"""Penemuan model otomatis per provider (tanpa kolom ketik model ID).

Daftar model diambil dari endpoint /models provider resmi (Groq, Gemini,
OpenRouter, NVIDIA NIM) setelah kunci disimpan, disaring menjadi model
teks/chat saja, diberi tier dari pola di engine/config/models_policy.json, lalu
disimpan ke `verified_models` (katalog provider) dan ke cache
`config/models_cache.json` (data runtime, tidak ikut paket studio-core).

Aturan cache:
- disegarkan saat kunci disimpan, saat start bila cache lebih tua dari batas
  kebijakan, dan lewat tombol Segarkan;
- bila pengambilan gagal (401/429/jaringan), daftar cache tetap dipakai dan
  galat singkat dilaporkan; daftar tidak pernah dikosongkan.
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
import time
import urllib.error
import urllib.request
from typing import Any, Dict, List, Optional

from engine import model_policy
from engine.runtime import get_root_dir

CACHE_REL_PATH = os.path.join("config", "models_cache.json")

# Provider resmi yang punya endpoint /models. Base URL tetap milik katalog
# provider; modul ini tidak menanam URL baru selain yang tidak ada di sana.
PROVIDER_KIND = {
    "groq": "openai",
    "gemini": "gemini",
    "openrouter": "openrouter",
    "nvidia": "openai",
    "kilo": "kilo",
    "cloudflare": "cloudflare",
    "cohere": "cohere",
    "antigravity": "cli",
}


def cache_path() -> str:
    return os.path.join(get_root_dir(), CACHE_REL_PATH)


def _now() -> int:
    return int(time.time())


def _atomic_write(path: str, data: Dict[str, Any]) -> bool:
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        tmp = path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as handle:
            json.dump(data, handle, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
        return True
    except Exception:
        return False


def load_cache() -> Dict[str, Any]:
    path = cache_path()
    data: Any = {}
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as handle:
                data = json.load(handle)
        except Exception:
            data = {}
    providers = data.get("providers") if isinstance(data, dict) else {}
    return {"version": 1, "providers": providers if isinstance(providers, dict) else {}}


def save_cache(cache: Dict[str, Any]) -> bool:
    return _atomic_write(cache_path(), cache)


def _cache_row(cache: Dict[str, Any], provider: str) -> Dict[str, Any]:
    row = cache["providers"].get(provider)
    if not isinstance(row, dict):
        row = {"models": [], "fetched_at": 0, "error": "", "source": ""}
        cache["providers"][provider] = row
    row.setdefault("models", [])
    row.setdefault("fetched_at", 0)
    row.setdefault("error", "")
    row.setdefault("source", "")
    return row


def cache_age_hours(provider: str, cache: Optional[Dict[str, Any]] = None) -> float:
    cache = cache or load_cache()
    fetched_at = int((cache["providers"].get(provider) or {}).get("fetched_at") or 0)
    if not fetched_at:
        return float("inf")
    return max(0.0, (_now() - fetched_at) / 3600.0)


def cache_stale(provider: str, cache: Optional[Dict[str, Any]] = None) -> bool:
    limit = model_policy.discovery_policy()["cache_hours"]
    return cache_age_hours(provider, cache) > limit


# ── Transport (seam untuk tes offline) ───────────────────────────────────────

def _http_get_json(url: str, headers: Dict[str, str], timeout: float) -> Dict[str, Any]:
    req = urllib.request.Request(url, headers=headers, method="GET")
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8", errors="replace"))


TRANSPORT = _http_get_json


def _describe_error(exc: Exception) -> str:
    if isinstance(exc, urllib.error.HTTPError):
        code = int(getattr(exc, "code", 0) or 0)
        if code == 401:
            return "Kunci API ditolak (401). Daftar model memakai cache."
        if code == 403:
            return "Akses model ditolak (403). Daftar model memakai cache."
        if code == 429:
            return "Batas permintaan provider (429). Daftar model memakai cache."
        return f"Endpoint /models gagal (HTTP {code}). Daftar model memakai cache."
    text = str(exc) or exc.__class__.__name__
    if "timed out" in text.lower() or "timeout" in text.lower():
        return "Endpoint /models tidak merespons. Daftar model memakai cache."
    return f"Daftar model tidak bisa diambil: {text[:120]}. Memakai cache."


# ── Normalisasi & penyaringan ────────────────────────────────────────────────

def _is_text_model(model_id: str, policy: Optional[Dict[str, Any]] = None) -> bool:
    mid = str(model_id or "").lower()
    if not mid:
        return False
    for pattern in model_policy.discovery_policy(policy)["exclude_patterns"]:
        if pattern and pattern in mid:
            return False
    return True


def _normalize_gemini(data: Dict[str, Any]) -> List[Dict[str, Any]]:
    required = model_policy.discovery_policy()["gemini_required_method"]
    out: List[Dict[str, Any]] = []
    for item in data.get("models") or []:
        if not isinstance(item, dict):
            continue
        methods = item.get("supportedGenerationMethods") or []
        if required and required not in methods:
            continue
        raw_name = str(item.get("name") or "")
        mid = raw_name[len("models/"):] if raw_name.startswith("models/") else raw_name
        if not mid:
            continue
        out.append({
            "id": mid,
            "label": str(item.get("displayName") or mid),
            "context_window": item.get("inputTokenLimit") or 0,
            "capabilities": {"multimodal": True, "tools": True, "reasoning": False, "speed": "fast"},
            "free": True,
        })
    return out


def _normalize_openai(data: Dict[str, Any]) -> List[Dict[str, Any]]:
    out: List[Dict[str, Any]] = []
    for item in data.get("data") or []:
        if not isinstance(item, dict):
            continue
        mid = str(item.get("id") or "").strip()
        if not mid:
            continue
        out.append({
            "id": mid,
            "label": mid,
            "context_window": item.get("context_window") or item.get("context_length") or 0,
            "capabilities": {"multimodal": False, "tools": True, "reasoning": False, "speed": "fast"},
            "free": True,
        })
    return out


def _normalize_openrouter(data: Dict[str, Any]) -> List[Dict[str, Any]]:
    out: List[Dict[str, Any]] = []
    for item in data.get("data") or []:
        if not isinstance(item, dict):
            continue
        mid = str(item.get("id") or "").strip()
        if not mid:
            continue
        pricing = item.get("pricing") or {}
        prompt_price = str(pricing.get("prompt") or "")
        if prompt_price not in ("0", "0.0", "0.00", "0e-10") and ":free" not in mid.lower():
            continue
        out.append({
            "id": mid,
            "label": str(item.get("name") or mid),
            "context_window": item.get("context_length") or 0,
            "capabilities": {"multimodal": False, "tools": True, "reasoning": False, "speed": "fast"},
            "free": True,
        })
    return out


def _normalize_kilo(data: Dict[str, Any]) -> List[Dict[str, Any]]:
    """Hanya model gratis: `isFree`, ID berakhiran :free, atau harga prompt & completion 0."""
    out: List[Dict[str, Any]] = []
    for item in data.get("data") or []:
        if not isinstance(item, dict):
            continue
        mid = str(item.get("id") or "").strip()
        if not mid:
            continue
        pricing = item.get("pricing") if isinstance(item.get("pricing"), dict) else {}
        free = bool(item.get("isFree")) or ":free" in mid.lower()
        if not free:
            try:
                free = (float(str(pricing.get("prompt") or "1")) == 0.0
                        and float(str(pricing.get("completion") or "1")) == 0.0)
            except (TypeError, ValueError):
                free = False
        if not free:
            continue
        out.append({
            "id": mid,
            "label": str(item.get("name") or mid),
            "context_window": item.get("context_length") or 0,
            "capabilities": {"multimodal": False, "tools": True, "reasoning": False, "speed": "fast"},
            "free": True,
            "pricing": {k: pricing.get(k) for k in ("prompt", "completion")},
            "may_train_on_prompts": bool(item.get("mayTrainOnYourPrompts")),
        })
    return out


def _normalize_cloudflare(data: Dict[str, Any]) -> List[Dict[str, Any]]:
    """Workers AI: katalog @cf/...; endpoint OpenAI memakai `data`, native `result`."""
    if not isinstance(data.get("data"), list) and isinstance(data.get("result"), list):
        data = {**data, "data": data.get("result")}
    return _normalize_openai(data)


def _normalize_cohere(data: Dict[str, Any]) -> List[Dict[str, Any]]:
    out: List[Dict[str, Any]] = []
    for item in data.get("models") or []:
        if not isinstance(item, dict):
            continue
        mid = str(item.get("name") or item.get("id") or "").strip()
        if not mid:
            continue
        endpoints = [str(e).lower() for e in (item.get("endpoints") or [])]
        if endpoints and "chat" not in endpoints:
            continue
        out.append({
            "id": mid,
            "label": str(item.get("name") or mid),
            "context_window": item.get("context_length") or 0,
            "capabilities": {"multimodal": False, "tools": True, "reasoning": False, "speed": "fast"},
            "free": True,
        })
    return out


def normalize(provider: str, data: Dict[str, Any]) -> List[Dict[str, Any]]:
    kind = PROVIDER_KIND.get((provider or "").lower(), "openai")
    if kind == "cloudflare":
        return _normalize_cloudflare(data)
    if kind == "cohere":
        return _normalize_cohere(data)
    if kind == "gemini":
        return _normalize_gemini(data)
    if kind == "openrouter":
        return _normalize_openrouter(data)
    if kind == "kilo":
        return _normalize_kilo(data)
    return _normalize_openai(data)


def prepare_models(provider: str, models: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """Saring model teks/chat + beri tier dari pola kebijakan."""
    out: List[Dict[str, Any]] = []
    for model in models or []:
        if not isinstance(model, dict):
            continue
        mid = str(model.get("id") or "").strip()
        if not mid or not _is_text_model(mid):
            continue
        item = dict(model)
        item["id"] = mid
        item.setdefault("label", mid)
        item["tier"] = model_policy.tier_for_model(mid)
        out.append(item)
    out.sort(key=lambda m: str(m.get("label") or m.get("id")))
    return out


def auto_candidates(models: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """Hanya model bertier yang boleh dipilih Auto; sisanya manual saja."""
    return [dict(m) for m in models or [] if isinstance(m, dict) and m.get("tier")]


# ── Pengambilan live ─────────────────────────────────────────────────────────

def _models_url(provider: str, key: str, base_url: str) -> str:
    provider = (provider or "").lower()
    if provider == "gemini":
        base = (base_url or "https://generativelanguage.googleapis.com/v1beta").rstrip("/")
        return f"{base}/models?key={key}"
    try:
        from engine import provider_config as pc

        explicit = str((pc.PROVIDER_META.get(provider) or {}).get("models_url") or "")
        if explicit:
            return explicit
    except Exception:
        pass
    base = (base_url or "").rstrip("/")
    return f"{base}/models"


def _headers(provider: str, key: str) -> Dict[str, str]:
    headers = {"Accept": "application/json", "User-Agent": "ContentStudio/1"}
    if key and provider != "gemini":
        headers["Authorization"] = f"Bearer {key}"
    return headers


def _key_optional(provider: str) -> bool:
    """Provider yang model gratisnya boleh dipakai tanpa kunci (Kilo anonim)."""
    try:
        from engine import provider_config as pc

        return bool((pc.PROVIDER_META.get((provider or "").lower()) or {}).get("key_optional"))
    except Exception:
        return False


def fetch_models(provider: str, api_key: str = "", base_url: str = "",
                 timeout: Optional[float] = None) -> Dict[str, Any]:
    """Satu pengambilan /models. Tidak menyentuh cache; pemanggil yang mengurus."""
    provider = (provider or "").lower().strip()
    policy = model_policy.discovery_policy()
    timeout = float(timeout if timeout is not None else policy["timeout_seconds"]) or 15.0
    if provider == "antigravity":
        return {"ok": True, "models": [{
            "id": "default", "label": "Antigravity (Bawaan)", "tier": "fast",
            "capabilities": {"multimodal": True, "tools": True, "reasoning": False, "speed": "fast"},
        }]}
    if not api_key and not _key_optional(provider):
        return {"ok": False, "models": [], "error": "Kunci API belum diisi"}
    if not base_url:
        return {"ok": False, "models": [], "error": "Base URL provider kosong"}
    url = _models_url(provider, api_key, base_url)
    try:
        data = TRANSPORT(url, _headers(provider, api_key), timeout)
    except Exception as exc:
        return {"ok": False, "models": [], "error": _describe_error(exc)}
    if not isinstance(data, dict):
        return {"ok": False, "models": [], "error": "Balasan /models bukan JSON objek"}
    models = prepare_models(provider, normalize(provider, data))
    if not models:
        return {"ok": False, "models": [], "error": "Tidak ada model teks/chat yang tersedia"}
    return {"ok": True, "models": models, "error": ""}


def _provider_credentials(provider: str, cfg: Dict[str, Any]) -> Dict[str, str]:
    from engine import provider_config as pc

    return {
        "api_key": pc.resolve_key(provider, cfg),
        "base_url": pc.resolve_base_url(provider, cfg),
    }


def remember_live_models(provider: str, models: List[Dict[str, Any]]) -> bool:
    """Simpan hasil pengambilan live ke cache (dipakai jalur verifikasi kunci)."""
    cache = load_cache()
    row = _cache_row(cache, provider)
    row["models"] = list(models or [])
    row["fetched_at"] = _now()
    row["error"] = ""
    row["source"] = "live"
    return save_cache(cache)


def _store_verified(provider: str, models: List[Dict[str, Any]]) -> None:
    from engine import provider_config as pc

    cfg = pc.load_config()
    cfg.setdefault("verified_models", {})[provider] = models
    pc.save_config(cfg)


def refresh(provider: str, cfg: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Ambil daftar live lalu simpan cache + verified_models bila berhasil."""
    from engine import provider_config as pc

    provider = (provider or "").lower().strip()
    cfg = cfg or pc.load_config()
    creds = _provider_credentials(provider, cfg)
    result = fetch_models(provider, creds["api_key"], creds["base_url"])
    cache = load_cache()
    row = _cache_row(cache, provider)
    if result.get("ok"):
        row["models"] = result["models"]
        row["fetched_at"] = _now()
        row["error"] = ""
        row["source"] = "live"
        save_cache(cache)
        _store_verified(provider, result["models"])
        return {
            "ok": True,
            "provider": provider,
            "models": result["models"],
            "count": len(result["models"]),
            "error": "",
            "from_cache": False,
        }
    # Gagal: daftar cache dipertahankan, galat singkat dilaporkan.
    row["error"] = str(result.get("error") or "Gagal mengambil daftar model")
    row["source"] = "cache" if row.get("models") else ""
    save_cache(cache)
    cached = list(row.get("models") or [])
    if cached:
        _store_verified(provider, cached)
    return {
        "ok": False,
        "provider": provider,
        "models": cached,
        "count": len(cached),
        "error": row["error"],
        "from_cache": bool(cached),
    }


def models_for(provider: str, cfg: Optional[Dict[str, Any]] = None,
               allow_refresh: bool = True) -> Dict[str, Any]:
    """Model siap pakai: cache segar, atau ambil ulang bila cache kedaluwarsa."""
    provider = (provider or "").lower().strip()
    cache = load_cache()
    row = dict(_cache_row(cache, provider))
    if not allow_refresh:
        return {"provider": provider, "models": list(row.get("models") or []),
                "fetched_at": row.get("fetched_at") or 0, "error": row.get("error") or ""}
    if row.get("models") and not cache_stale(provider, cache):
        return {"provider": provider, "models": list(row["models"]),
                "fetched_at": row.get("fetched_at") or 0, "error": ""}
    refreshed = refresh(provider, cfg)
    return {
        "provider": provider,
        "models": refreshed["models"],
        "fetched_at": _now() if refreshed["ok"] else (row.get("fetched_at") or 0),
        "error": refreshed["error"],
    }


def refresh_all(cfg: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    from engine import provider_config as pc

    cfg = cfg or pc.load_config()
    results: Dict[str, Any] = {}
    for provider in pc.PROVIDER_IDS:
        creds = _provider_credentials(provider, cfg)
        keyless = bool((pc.PROVIDER_META.get(provider) or {}).get("key_optional"))
        if provider not in pc.CLI_PROVIDERS and not creds["api_key"] and not keyless:
            results[provider] = {"ok": False, "skipped": True, "count": 0,
                                 "error": "Kunci API belum diisi"}
            continue
        res = refresh(provider, cfg)
        results[provider] = {"ok": res["ok"], "count": res["count"], "error": res["error"]}
    return {"status": "ok", "providers": results}


# ── Status siap & pilihan model ──────────────────────────────────────────────

def mark_ready(provider: str, model_id: str) -> bool:
    """Tandai model siap setelah pemakaian nyata pertama."""
    provider = (provider or "").lower().strip()
    model_id = str(model_id or "").strip()
    if not provider or not model_id:
        return False
    cache = load_cache()
    row = _cache_row(cache, provider)
    changed = False
    for model in row.get("models") or []:
        if isinstance(model, dict) and model.get("id") == model_id and not model.get("ready"):
            model["ready"] = True
            changed = True
    if changed:
        save_cache(cache)
    return changed


def is_ready(provider: str, model_id: str) -> bool:
    cache = load_cache()
    for model in (cache["providers"].get(provider) or {}).get("models") or []:
        if isinstance(model, dict) and model.get("id") == model_id:
            return bool(model.get("ready"))
    return False


def first_auto_model(provider: str, tier: str = "",
                     cfg: Optional[Dict[str, Any]] = None) -> str:
    data = models_for(provider, cfg, allow_refresh=False)
    for model in auto_candidates(data["models"]):
        if tier and model.get("tier") != tier:
            continue
        return str(model.get("id") or "")
    return ""


def resolve_selection(cfg: Dict[str, Any], provider: str, model: str) -> Dict[str, Any]:
    """Pastikan model terpilih masih ada; bila hilang, kembali ke Auto."""
    from engine import provider_config as pc

    provider = (provider or "").lower().strip()
    model = str(model or "").strip()
    if provider in ("", "auto") or not model or model == "smart-auto":
        return {"provider": provider or "auto", "model": model, "notice": ""}
    available = {
        str(m.get("id")) for m in pc.provider_models(provider, cfg) if isinstance(m, dict)
    }
    if not available:
        cached = models_for(provider, cfg, allow_refresh=False)
        available = {str(m.get("id")) for m in cached["models"] if isinstance(m, dict)}
    if model in available:
        return {"provider": provider, "model": model, "notice": ""}
    return {
        "provider": "auto",
        "model": "",
        "notice": f"Model {model} tidak tersedia lagi; kembali ke Auto.",
    }


def provider_catalog_models(provider: str, cfg: Optional[Dict[str, Any]] = None,
                            refresh_if_stale: bool = True) -> List[Dict[str, Any]]:
    """Model untuk katalog Agent Hub: verified_models, atau cache bila kosong."""
    from engine import provider_config as pc

    models = pc.provider_models(provider, cfg)
    if models:
        return models
    data = models_for(provider, cfg, allow_refresh=refresh_if_stale)
    return data["models"]


def cli_main(argv: Optional[List[str]] = None) -> int:
    argv = argv if argv is not None else sys.argv[1:]
    if argv and argv[0] == "boot-refresh":
        # Hanya provider tanpa kunci yang cache-nya kosong/kedaluwarsa: satu kali
        # pengambilan saat aplikasi mulai, bukan setiap giliran chat.
        from engine import provider_config as pc

        cfg = pc.load_config()
        names = model_policy.discovery_policy().get("boot_providers") or []
        out: Dict[str, Any] = {}
        for pid in names:
            try:
                data = models_for(str(pid), cfg)
                out[str(pid)] = {"count": len(data.get("models") or []),
                                 "error": data.get("error") or ""}
            except Exception as exc:
                out[str(pid)] = {"count": 0, "error": str(exc)[:120]}
        print(json.dumps({"status": "ok", "providers": out}, ensure_ascii=False))
        return 0
    if argv and argv[0] == "refresh-all":
        print(json.dumps(refresh_all(), ensure_ascii=False))
        return 0
    if argv and argv[0] == "models":
        provider = argv[1] if len(argv) > 1 else ""
        print(json.dumps(models_for(provider), ensure_ascii=False))
        return 0
    print(json.dumps(load_cache(), indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(cli_main())
