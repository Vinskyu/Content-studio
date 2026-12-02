#!/usr/bin/env python3
"""
ContentStudio Provider Catalog & Hub Configuration (V3.8)

Mengelola `config/providers.json` untuk 5 provider resmi:
- auto (Auto Router)
- antigravity (CLI bawaan)
- gemini (Google Gemini Direct)
- groq (Groq Direct)
- openrouter (OpenRouter Direct)

Nol hardcode model tebakan: verified_models untuk gemini, groq, openrouter
awalnya kosong ([]) dan hanya terisi setelah live verifikasi koneksi API sukses.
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
import shutil
import urllib.request
import urllib.error
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional

from engine.runtime import get_root_dir

CONFIG_REL_PATH = os.path.join("config", "providers.json")

DIRECT_PROVIDERS = ("gemini", "groq", "openrouter", "nvidia", "kilo",
                     "cloudflare", "cohere")
CLI_PROVIDERS = ("antigravity",)
PROVIDER_IDS = CLI_PROVIDERS + DIRECT_PROVIDERS

PROVIDER_META: Dict[str, Dict[str, Any]] = {
    "antigravity": {
        "label": "Antigravity (Bawaan)",
        "kind": "cli",
        "format": "cli",
        "base_url": None,
        "docs": "CLI lokal terintegrasi",
        "env_keys": [],
        "needs_account_id": False,
    },
    "gemini": {
        "label": "Google Gemini",
        "kind": "direct",
        "format": "gemini",
        "base_url": "https://generativelanguage.googleapis.com/v1beta",
        "env_keys": ["GEMINI_API_KEY", "GOOGLE_API_KEY", "GOOGLE_GEMINI_API_KEY"],
        "needs_account_id": False,
    },
    "groq": {
        "label": "Groq",
        "kind": "direct",
        "format": "openai",
        "base_url": "https://api.groq.com/openai/v1",
        "env_keys": ["GROQ_API_KEY"],
        "needs_account_id": False,
    },
    "openrouter": {
        "label": "OpenRouter",
        "kind": "direct",
        "format": "openai",
        "base_url": "https://openrouter.ai/api/v1",
        "env_keys": ["OPENROUTER_API_KEY"],
        "needs_account_id": False,
    },
    "kilo": {
        "label": "Kilo Gateway",
        "kind": "direct",
        "format": "openai",
        # URL resmi menurut kilo.ai/docs/gateway (base URL `ai-gateway.kilo.ai/api/v1`).
        # `api.kilo.ai/api/gateway` (tanpa /v1) menjawab isi yang sama, diakses 2026-12-01.
        "base_url": "https://ai-gateway.kilo.ai/api/v1",
        "docs": "https://kilo.ai/docs/gateway/api-reference",
        "env_keys": ["KILO_API_KEY", "KILO_GATEWAY_API_KEY"],
        "needs_account_id": False,
        # Model gratis boleh dipakai tanpa kunci (anonim); kunci hanya menaikkan batas.
        "key_optional": True,
        "data_notice_key": "kilo",
    },
    # Evaluasi M2 (2026-12-01): Workers AI lolos semua syarat\u2014kuota gratis
    # 10.000 Neuron/hari tanpa kartu kredit, endpoint kompatibel OpenAI, katalog
    # model @cf, dan data tidak disimpan/dilatihkan (zero data retention).
    "cloudflare": {
        "label": "Cloudflare Workers AI",
        "kind": "direct",
        "format": "openai",
        "base_url": "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1",
        "docs": "https://developers.cloudflare.com/workers-ai/configuration/open-ai-compatibility",
        "env_keys": ["CLOUDFLARE_API_TOKEN", "CF_API_TOKEN"],
        "needs_account_id": True,
        "account_env": ["CLOUDFLARE_ACCOUNT_ID", "CF_ACCOUNT_ID"],
        "key_hint": "ACCOUNT_ID:TOKEN",
    },
    # Evaluasi M2 (2026-12-01): trial key Cohere gratis tanpa kartu kredit,
    # 20 permintaan/menit dan 1.000 panggilan/bulan, API kompatibel OpenAI.
    "cohere": {
        "label": "Cohere (trial)",
        "kind": "direct",
        "format": "openai",
        "base_url": "https://api.cohere.ai/compatibility/v1",
        "models_url": "https://api.cohere.ai/v1/models",
        "docs": "https://docs.cohere.com/docs/compatibility-api",
        "env_keys": ["COHERE_API_KEY"],
        "needs_account_id": False,
    },
    "nvidia": {
        "label": "NVIDIA NIM",
        "kind": "direct",
        "format": "openai",
        "base_url": "https://integrate.api.nvidia.com/v1",
        "docs": "https://integrate.api.nvidia.com/v1/models",
        "env_keys": ["NVIDIA_API_KEY", "NVIDIA_NIM_API_KEY"],
        "needs_account_id": False,
    },
}

def _caps(multimodal: bool = False, tools: bool = False, reasoning: bool = False,
          speed: str = "fast", coding: bool = False) -> Dict[str, Any]:
    return {
        "multimodal": bool(multimodal),
        "tools": bool(tools),
        "reasoning": bool(reasoning),
        "speed": speed,
        "coding": bool(coding),
    }

def _model(model_id: str, label: str, caps: Dict[str, Any],
           context_window: Optional[int] = None) -> Dict[str, Any]:
    item: Dict[str, Any] = {
        "id": model_id,
        "label": label,
        "capabilities": caps,
        "free": True,
    }
    if context_window:
        item["context_window"] = context_window
    return item

# Antigravity bawaan selalu punya 1 model pasti: "default"
# Provider BYOK (gemini, groq, openrouter, nvidia) awalnya KOSONG ([]).
PROVIDER_MODELS: Dict[str, List[Dict[str, Any]]] = {
    "antigravity": [
        _model("default", "Antigravity (Bawaan)", _caps(True, True, False, "fast"), 200000),
    ],
    "gemini": [],
    "groq": [],
    "openrouter": [],
    "nvidia": [],
    "kilo": [],
    "cloudflare": [],
    "cohere": [],
}

DEFAULT_FALLBACK_ORDER = [
    "antigravity",
    "kilo",
    "cloudflare",
    "cohere",
    "groq",
    "gemini",
    "openrouter",
    "nvidia",
]

def default_config() -> Dict[str, Any]:
    return {
        "version": 2,
        "active_provider": "auto",
        "active_model": "smart-auto",
        "reasoning_effort": "medium",
        "fallback_order": list(DEFAULT_FALLBACK_ORDER),
        "keys": {p: "" for p in PROVIDER_IDS},
        "verified_models": {p: [] for p in PROVIDER_IDS},
        "updated_at": "",
    }

def get_config_path() -> str:
    return os.path.join(get_root_dir(), CONFIG_REL_PATH)

def _merge_defaults(data: Any) -> Dict[str, Any]:
    cfg = default_config()
    if not isinstance(data, dict):
        return cfg
    for key, val in data.items():
        if key == "keys" and isinstance(val, dict):
            for p in PROVIDER_IDS:
                cfg["keys"][p] = str(val.get(p) or "")
        elif key == "verified_models" and isinstance(val, dict):
            for p in PROVIDER_IDS:
                v_list = val.get(p)
                if isinstance(v_list, list):
                    cfg["verified_models"][p] = v_list
        elif key in cfg:
            cfg[key] = val
    order = [str(p).lower() for p in (cfg.get("fallback_order") or []) if str(p).lower() in PROVIDER_IDS]
    for p in DEFAULT_FALLBACK_ORDER:
        if p not in order:
            order.append(p)
    cfg["fallback_order"] = order
    return cfg

def load_config() -> Dict[str, Any]:
    path = get_config_path()
    data: Any = {}
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as f:
                data = json.load(f)
        except Exception:
            data = {}
    return _merge_defaults(data)

def save_config(config: Dict[str, Any]) -> bool:
    path = get_config_path()
    try:
        from engine.runtime import atomic_write_json
        payload = _merge_defaults(config)
        import time
        payload["updated_at"] = time.strftime("%Y-%m-%dT%H:%M:%S")
        return atomic_write_json(path, payload)
    except Exception:
        return False

def _env_lookup(names: List[str]) -> str:
    for n in names:
        v = os.environ.get(n)
        if v and v.strip():
            return v.strip()
    try:
        from engine.router import load_env
        env = load_env()
        for n in names:
            v = env.get(n)
            if v and str(v).strip():
                return str(v).strip()
    except Exception:
        pass
    return ""

def _split_account_key(provider: str, raw: str) -> tuple:
    """Pisahkan `ACCOUNT_ID:TOKEN` untuk provider yang butuh account id."""
    meta = PROVIDER_META.get(provider) or {}
    raw = str(raw or "").strip()
    if not meta.get("needs_account_id"):
        return "", raw
    if ":" in raw:
        account, token = raw.split(":", 1)
        return account.strip(), token.strip()
    return _env_lookup(meta.get("account_env") or []), raw


def resolve_key(provider: str, config: Optional[Dict[str, Any]] = None) -> str:
    provider = (provider or "").lower()
    cfg = config or load_config()
    meta = PROVIDER_META.get(provider) or {}
    if meta.get("kind") == "cli":
        return "cli"
    val = str((cfg.get("keys") or {}).get(provider) or "").strip()
    raw = val or _env_lookup(meta.get("env_keys") or [])
    _, token = _split_account_key(provider, raw)
    return token


def resolve_account_id(provider: str, config: Optional[Dict[str, Any]] = None) -> str:
    """Account id untuk provider yang endpoint-nya memuat account id."""
    provider = (provider or "").lower()
    cfg = config or load_config()
    raw = str((cfg.get("keys") or {}).get(provider) or "").strip()
    if not raw:
        raw = _env_lookup((PROVIDER_META.get(provider) or {}).get("env_keys") or [])
    account, _ = _split_account_key(provider, raw)
    return account

def is_debug_or_test_mode() -> bool:
    """Override base URL hanya diizinkan pada mode debug atau unit test."""
    if os.environ.get("CONTENTSTUDIO_ENV", "").strip().lower() == "production":
        return False
    if os.environ.get("CONTENTSTUDIO_DEBUG", "").strip().lower() in ("1", "true", "yes"):
        return True
    if os.environ.get("PYTEST_CURRENT_TEST") or "unittest" in sys.modules:
        return True
    return False


def resolve_base_url(provider: str, config: Optional[Dict[str, Any]] = None) -> str:
    provider = (provider or "").lower()
    cfg = config or load_config()
    # Endpoint override hanya berlaku di mode debug/test, diabaikan pada build produksi.
    if is_debug_or_test_mode():
        override = os.environ.get("CONTENTSTUDIO_BASE_URL_" + provider.upper().replace("-", "_"))
        if override and override.strip():
            return override.strip()
    base = str((PROVIDER_META.get(provider) or {}).get("base_url") or "")
    if "{account_id}" in base:
        account = resolve_account_id(provider, cfg)
        if account:
            return base.replace("{account_id}", account)
    return base


def models_endpoint(provider: str, config: Optional[Dict[str, Any]] = None) -> str:
    """URL daftar model resmi (sebagian provider memakai path berbeda)."""
    provider = (provider or "").lower()
    cfg = config or load_config()
    explicit = str((PROVIDER_META.get(provider) or {}).get("models_url") or "")
    if explicit:
        return explicit
    base = resolve_base_url(provider, cfg).rstrip("/")
    return f"{base}/models" if base else ""

def _cli_provider_ready(provider: str) -> bool:
    """Cek nyata provider CLI: biner terpasang + login (marker) ada.

    Memakai `llm_hub.antigravity_ready` agar satu definisi kebenaran dan
    mudah diuji; impor dilakukan malas untuk menghindari siklus modul.
    """
    if provider != "antigravity":
        return True
    try:
        from engine import llm_hub as _llm

        return bool(_llm.antigravity_ready())
    except Exception:
        return False


def is_configured(provider: str, config: Optional[Dict[str, Any]] = None) -> bool:
    provider = (provider or "").lower()
    cfg = config or load_config()
    meta = PROVIDER_META.get(provider) or {}
    if meta.get("kind") == "cli":
        return True
    # Provider tanpa kunci (Kilo anonim) tetap terkonfigurasi walau kunci kosong.
    if meta.get("key_optional"):
        return True
    if not resolve_key(provider, cfg):
        return False
    # Provider yang endpoint-nya memuat account id wajib punya account id juga.
    if meta.get("needs_account_id") and not resolve_account_id(provider, cfg):
        return False
    verified = (cfg.get("verified_models") or {}).get(provider)
    if isinstance(verified, list) and len(verified) > 0:
        return True
    return False

def provider_models(provider: str, config: Optional[Dict[str, Any]] = None) -> List[Dict[str, Any]]:
    provider = (provider or "").lower()
    cfg = config or load_config()
    if provider == "antigravity":
        return [dict(m) for m in PROVIDER_MODELS["antigravity"]]
    verified = (cfg.get("verified_models") or {}).get(provider)
    if isinstance(verified, list) and len(verified) > 0:
        return [dict(m) for m in verified]
    # Provider tanpa kunci (Kilo anonim) memakai cache penemuan model terakhir
    # supaya katalog terisi tanpa panggilan jaringan di jalur ini.
    if (PROVIDER_META.get(provider) or {}).get("key_optional"):
        try:
            from engine import model_discovery as _md

            cached = (_md.load_cache().get("providers") or {}).get(provider) or {}
            models = cached.get("models") or []
            if isinstance(models, list):
                return [dict(m) for m in models if isinstance(m, dict)]
        except Exception:
            pass
    return []

def get_model(provider: str, model_id: Optional[str], config: Optional[Dict[str, Any]] = None) -> Optional[Dict[str, Any]]:
    models = provider_models(provider, config)
    if not models:
        return None
    if not model_id or model_id == "smart-auto" or model_id == "default":
        return models[0]
    for m in models:
        if m.get("id") == model_id:
            return m
    return models[0]

def list_providers(config: Optional[Dict[str, Any]] = None, include_keys: bool = False) -> List[Dict[str, Any]]:
    cfg = config or load_config()
    out: List[Dict[str, Any]] = []
    for pid in PROVIDER_IDS:
        meta = PROVIDER_META[pid]
        key = resolve_key(pid, cfg)
        masked = ""
        if key and key != "cli":
            masked = (key[:3] + "..." + key[-3:]) if len(key) > 8 else "***"
        models = provider_models(pid, cfg)
        configured = is_configured(pid, cfg)
        if str(meta.get("kind") or "") == "cli" and not _cli_provider_ready(pid):
            # KEJUJURAN STATUS: provider CLI tanpa biner/login nyata TIDAK siap.
            # Sebelum ini UI menampilkan Antigravity hijau padahal belum ada,
            # dan Auto bisa memilihnya lalu gagal tanpa sebab jelas.
            configured = False
        entry: Dict[str, Any] = {
            "id": pid,
            "label": meta.get("label"),
            "kind": meta.get("kind"),
            "format": meta.get("format", "cli"),
            "base_url": resolve_base_url(pid, cfg),
            "configured": configured,
            "has_key": bool(key),
            "key_masked": masked,
            "key_optional": bool(meta.get("key_optional")),
            "key_hint": str(meta.get("key_hint") or ""),
            "account_id": resolve_account_id(pid, cfg) if meta.get("needs_account_id") else "",
            "models": models,
        }
        if include_keys:
            entry["key"] = key
        out.append(entry)
    return out

def catalog(config: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    cfg = config or load_config()
    return {
        "providers": list_providers(cfg),
        "models": {pid: provider_models(pid, cfg) for pid in PROVIDER_IDS},
        "active_provider": cfg.get("active_provider", "auto"),
        "active_model": cfg.get("active_model", "smart-auto"),
        "reasoning_effort": cfg.get("reasoning_effort", "medium"),
        "fallback_order": cfg.get("fallback_order", list(DEFAULT_FALLBACK_ORDER)),
    }

def set_active(provider: str, model: str = "smart-auto", effort: str = "medium") -> bool:
    provider = (provider or "auto").lower()
    if provider not in PROVIDER_IDS and provider != "auto":
        return False
    effort = (effort or "medium").lower()
    if effort not in ("low", "medium", "high"):
        effort = "medium"
    cfg = load_config()
    cfg["active_provider"] = provider
    cfg["active_model"] = "smart-auto" if provider == "auto" else (model or "smart-auto")
    cfg["reasoning_effort"] = effort
    return save_config(cfg)

def mask_key(value: str) -> str:
    value = str(value or "")
    if not value:
        return ""
    if len(value) <= 8:
        return "*" * len(value)
    return value[:4] + "*" * (len(value) - 8) + value[-4:]

def apply_settings(payload: Dict[str, Any]) -> Dict[str, Any]:
    cfg = load_config()
    provider = str(payload.get("active_provider") or cfg.get("active_provider") or "auto").lower()
    if provider != "auto" and provider not in PROVIDER_IDS:
        provider = "auto"
    cfg["active_provider"] = provider
    cfg["active_model"] = "smart-auto" if provider == "auto" else str(payload.get("active_model") or cfg.get("active_model") or "smart-auto")
    effort = str(payload.get("reasoning_effort") or cfg.get("reasoning_effort") or "medium").lower()
    cfg["reasoning_effort"] = effort if effort in ("low", "medium", "high") else "medium"

    incoming_keys = payload.get("keys")
    if isinstance(incoming_keys, dict):
        keys = cfg.get("keys") if isinstance(cfg.get("keys"), dict) else {}
        verified = cfg.get("verified_models") if isinstance(cfg.get("verified_models"), dict) else {}
        for p, val in incoming_keys.items():
            pid = str(p).lower()
            if pid not in PROVIDER_IDS:
                continue
            text = str(val or "").strip()
            if not text:
                keys[pid] = ""
                verified[pid] = []
            elif "*" not in text:
                keys[pid] = text
        cfg["keys"] = keys
        cfg["verified_models"] = verified

    cfg["updated_at"] = datetime.now(timezone.utc).replace(microsecond=0).isoformat()
    save_config(cfg)
    return sanitized_settings(cfg)

def sanitized_settings(cfg: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    cfg = cfg or load_config()
    keys = cfg.get("keys") if isinstance(cfg.get("keys"), dict) else {}
    masked = {}
    configured = {}
    for p in PROVIDER_IDS:
        raw = str(keys.get(p) or "")
        masked[p] = mask_key(raw)
        configured[p] = is_configured(p, cfg)
    return {
        "active_provider": cfg.get("active_provider", "auto"),
        "active_model": cfg.get("active_model", "smart-auto"),
        "reasoning_effort": cfg.get("reasoning_effort", "medium"),
        "fallback_order": cfg.get("fallback_order", list(DEFAULT_FALLBACK_ORDER)),
        "keys_masked": masked,
        "configured": configured,
        "updated_at": cfg.get("updated_at") or "",
    }

# ── Live Connection Verification & Model Fetching (V3.8) ────────────────────

def _open(req: "urllib.request.Request", timeout: float = 15.0):
    """Seam jaringan: tes unit mengganti fungsi ini agar tidak ada panggilan live."""
    return urllib.request.urlopen(req, timeout=timeout)


def verify_and_fetch_models(provider: str, api_key: str = "",
                            base_url: Optional[str] = None,
                            model_id: Optional[str] = None) -> Dict[str, Any]:
    """
    Live test ke endpoint resmi provider.
    Jika sukses: mengembalikan {ok: True, count: N, models: [...]} dan menyimpan
    verified_models ke config/providers.json.
    Jika gagal: mengembalikan {ok: False, error: "..."} dan mengosongkan verified_models.
    """
    provider = (provider or "").lower().strip()
    if provider not in PROVIDER_IDS:
        return {"ok": False, "error": f"Provider {provider} tidak dikenali"}

    cfg = load_config()
    key = api_key.strip() if api_key else resolve_key(provider, cfg)
    if (PROVIDER_META.get(provider) or {}).get("needs_account_id"):
        # Kunci berbentuk ACCOUNT_ID:TOKEN; header hanya memakai token.
        _account, key = _split_account_key(provider, key)

    if provider == "antigravity":
        models = [dict(m) for m in PROVIDER_MODELS["antigravity"]]
        return {"ok": True, "count": len(models), "models": models}

    if not key and not (PROVIDER_META.get(provider) or {}).get("key_optional"):
        cfg.setdefault("verified_models", {})[provider] = []
        save_config(cfg)
        return {"ok": False, "error": "API Key kosong"}

    if (PROVIDER_META.get(provider) or {}).get("needs_account_id") \
            and not _split_account_key(provider, api_key or key)[0]:
        cfg.setdefault("verified_models", {})[provider] = []
        save_config(cfg)
        return {"ok": False, "error": "Account ID belum diisi (format ACCOUNT_ID:TOKEN)"}

    try:
        models: List[Dict[str, Any]] = []

        if provider == "gemini":
            url = f"https://generativelanguage.googleapis.com/v1beta/models?key={key}"
            req = urllib.request.Request(url, headers={"User-Agent": "ContentStudio/3.8"})
            with _open(req, timeout=15) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            raw_models = data.get("models") or []
            for m in raw_models:
                methods = m.get("supportedGenerationMethods") or []
                if "generateContent" in methods:
                    mid = str(m.get("name") or "").replace("models/", "")
                    display = str(m.get("displayName") or mid)
                    # Hindari model embedding/aqa
                    if "embedding" in mid.lower() or "aqa" in mid.lower():
                        continue
                    caps = _caps(multimodal=True, tools=True, reasoning=False, speed="fast")
                    models.append(_model(mid, display, caps, m.get("inputTokenLimit") or 1000000))

        elif provider == "groq":
            url = "https://api.groq.com/openai/v1/models"
            req = urllib.request.Request(
                url,
                headers={
                    "Authorization": f"Bearer {key}",
                    "User-Agent": "ContentStudio/3.8"
                }
            )
            with _open(req, timeout=15) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            raw_models = data.get("data") or []
            discard = ("whisper", "tts", "guard", "safeguard", "audio", "distil")
            for m in raw_models:
                mid = str(m.get("id") or "")
                if not mid or any(d in mid.lower() for d in discard):
                    continue
                caps = _caps(multimodal=False, tools=True, reasoning=False, speed="ultra")
                models.append(_model(mid, mid, caps, m.get("context_window") or 131072))

        elif provider == "nvidia":
            # NVIDIA NIM kompatibel OpenAI: daftar model dari /models.
            base = (base_url or resolve_base_url("nvidia", cfg)).rstrip("/")
            url = f"{base}/models"
            req = urllib.request.Request(
                url,
                headers={"Authorization": f"Bearer {key}", "User-Agent": "ContentStudio/1"},
            )
            with _open(req, timeout=15) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            for m in data.get("data") or []:
                mid = str(m.get("id") or "")
                if not mid:
                    continue
                caps = _caps(multimodal=False, tools=True, reasoning=False, speed="fast")
                models.append(_model(mid, mid, caps, 131072))

        elif provider == "kilo":
            # Kilo Gateway: daftar model tanpa autentikasi untuk model gratis.
            base = (base_url or resolve_base_url("kilo", cfg)).rstrip("/")
            headers = {"Accept": "application/json", "User-Agent": "ContentStudio/1"}
            if key and key != "cli":
                headers["Authorization"] = f"Bearer {key}"
            req = urllib.request.Request(f"{base}/models", headers=headers)
            with _open(req, timeout=15) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            for m in data.get("data") or []:
                if not isinstance(m, dict):
                    continue
                mid = str(m.get("id") or "").strip()
                if not mid:
                    continue
                pricing = m.get("pricing") if isinstance(m.get("pricing"), dict) else {}
                is_free = bool(m.get("isFree")) or ":free" in mid.lower()
                if not is_free:
                    try:
                        is_free = (float(str(pricing.get("prompt") or "1")) == 0.0
                                   and float(str(pricing.get("completion") or "1")) == 0.0)
                    except (TypeError, ValueError):
                        is_free = False
                if not is_free:
                    continue
                caps = _caps(multimodal=False, tools=True, reasoning=False, speed="fast")
                item = _model(mid, str(m.get("name") or mid), caps,
                              m.get("context_length") or 131072)
                # Harga disimpan agar status gratis bisa dijelaskan ulang.
                item["pricing"] = {k: pricing.get(k) for k in ("prompt", "completion")}
                models.append(item)

        elif provider in ("cloudflare", "cohere"):
            if provider == "cloudflare":
                account, _token = _split_account_key("cloudflare", api_key or key)
                url = (f"https://api.cloudflare.com/client/v4/accounts/{account}"
                       "/ai/v1/models")
            else:
                url = models_endpoint(provider, cfg)
            if not url:
                raise Exception("Base URL provider kosong")
            req = urllib.request.Request(
                url,
                headers={"Authorization": f"Bearer {key}", "Accept": "application/json",
                         "User-Agent": "ContentStudio/1"},
            )
            with _open(req, timeout=15) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            from engine import model_discovery as _md

            for m in _md.normalize(provider, data):
                caps = _caps(multimodal=False, tools=True, reasoning=False, speed="fast")
                models.append(_model(m["id"], m.get("label") or m["id"], caps,
                                     m.get("context_window") or 0))

        elif provider == "openrouter":
            # 1. Cek autentikasi key
            auth_url = "https://openrouter.ai/api/v1/auth/key"
            auth_req = urllib.request.Request(
                auth_url,
                headers={
                    "Authorization": f"Bearer {key}",
                    "User-Agent": "ContentStudio/3.8"
                }
            )
            with _open(auth_req, timeout=15) as resp:
                if resp.status != 200:
                    raise Exception(f"Autentikasi OpenRouter gagal (HTTP {resp.status})")

            # 2. Ambil daftar model free
            models_endpoint_url = "https://openrouter.ai/api/v1/models"
            m_req = urllib.request.Request(models_endpoint_url,
                                           headers={"User-Agent": "ContentStudio/3.8"})
            with _open(m_req, timeout=15) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            raw_models = data.get("data") or []
            for m in raw_models:
                mid = str(m.get("id") or "")
                pricing = m.get("pricing") or {}
                prompt_price = str(pricing.get("prompt") or "")
                # Hanya model 100% gratis
                if prompt_price == "0" or ":free" in mid.lower():
                    name = str(m.get("name") or mid)
                    caps = _caps(multimodal=False, tools=True, reasoning=False, speed="fast")
                    models.append(_model(mid, name, caps, m.get("context_length") or 128000))

        if not models:
            raise Exception("Tidak ada model aktif yang ditemukan untuk akun ini")

        # Urutkan berdasarkan id/label
        models.sort(key=lambda x: x.get("label", ""))

        # Saring model teks/chat + beri tier dari kebijakan, lalu simpan ke
        # cache penemuan model agar Auto hanya memakai model bertier.
        try:
            from engine import model_discovery as _md
            models = _md.prepare_models(provider, models)
            _md.remember_live_models(provider, models)
        except Exception:
            pass

        # Simpan verified_models ke config
        cfg.setdefault("verified_models", {})[provider] = models
        if api_key:
            cfg.setdefault("keys", {})[provider] = api_key
        save_config(cfg)

        return {"ok": True, "count": len(models), "models": models}

    except Exception as e:
        # Bersihkan verified_models jika gagal
        cfg.setdefault("verified_models", {})[provider] = []
        save_config(cfg)
        err_msg = str(e)
        if "HTTP Error 401" in err_msg or "401" in err_msg:
            err_msg = "API Key tidak valid atau kedaluwarsa"
        elif "HTTP Error 403" in err_msg:
            err_msg = "Akses ditolak (kuota habis atau izin dibatasi)"
        elif "timed out" in err_msg.lower():
            err_msg = "Koneksi time out saat memverifikasi API"
        return {"ok": False, "error": err_msg}

def verify_all_configured(config: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Tes live setiap provider yang kuncinya terisi; simpan verified_models.

    Provider tanpa kunci dilewati (bukan digagalkan) supaya kunci yang belum
    diisi tidak menghalangi provider lain. Hanya dipanggil manual/tes live.
    """
    cfg = config or load_config()
    results: Dict[str, Any] = {}
    for pid in PROVIDER_IDS:
        if pid in CLI_PROVIDERS:
            has_credentials = True
        else:
            has_credentials = bool(resolve_key(pid, cfg))
        if not has_credentials:
            results[pid] = {"ok": False, "skipped": True, "reason": "kunci belum diisi"}
            continue
        res = verify_and_fetch_models(pid)
        results[pid] = {
            "ok": bool(res.get("ok")),
            "count": res.get("count", 0),
            "error": res.get("error", ""),
        }
    verified = load_config().get("verified_models") or {}
    return {
        "ok": any(r.get("ok") for r in results.values()),
        "providers": results,
        "verified_models": {p: [m.get("id") for m in (verified.get(p) or []) if isinstance(m, dict)]
                            for p in PROVIDER_IDS},
    }


def cli_main(argv: Optional[List[str]] = None) -> int:
    import argparse
    import sys

    parser = argparse.ArgumentParser(prog="provider_config.py", description="ContentStudio Provider Catalog V3.8")
    sub = parser.add_subparsers(dest="cmd")
    p_models = sub.add_parser("models", help="Tampilkan katalog provider & model (JSON)")
    p_models.add_argument("--full", action="store_true", help="Sertakan semua metadata")
    p_set = sub.add_parser("set", help="Simpan provider/model aktif")
    p_set.add_argument("--provider", required=True)
    p_set.add_argument("--model", default="smart-auto")
    p_set.add_argument("--effort", default="medium", choices=["low", "medium", "high"])
    p_set.add_argument("--no-fallback", action="store_true")
    p_show = sub.add_parser("show", help="Tampilkan config (key dimasking)")
    p_settings = sub.add_parser("settings", help="Tampilkan settings hub (key dimasking)")
    p_save = sub.add_parser("save-settings", help="Simpan settings hub dari JSON")
    p_save.add_argument("--json", required=True)
    p_test = sub.add_parser("test-provider", help="Verifikasi koneksi & fetch model live")
    p_test.add_argument("--provider", required=True)
    p_test.add_argument("--key", default="")
    p_test.add_argument("--base-url", default=None)
    p_test.add_argument("--model-id", default=None)
    sub.add_parser("verify-all", help="Tes live semua provider berkunci & simpan ID model")

    args = parser.parse_args(argv if argv is not None else sys.argv[1:])

    if args.cmd == "set":
        ok = set_active(args.provider, args.model, args.effort, not args.no_fallback)
        print(json.dumps({"status": "ok" if ok else "error"}, ensure_ascii=False))
        return 0 if ok else 1
    if args.cmd == "show":
        print(json.dumps(load_config(), indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "settings":
        print(json.dumps(sanitized_settings(), indent=2, ensure_ascii=False))
        return 0
    if args.cmd == "save-settings":
        try:
            payload = json.loads(args.json)
        except Exception:
            print(json.dumps({"status": "error", "error": "JSON tidak valid"}))
            return 1
        print(json.dumps({"status": "ok", **apply_settings(payload)}, ensure_ascii=False))
        return 0
    if args.cmd == "verify-all":
        res = verify_all_configured()
        print(json.dumps(res, ensure_ascii=False))
        return 0 if res.get("ok") else 1
    if args.cmd == "test-provider":
        res = verify_and_fetch_models(args.provider, args.key, args.base_url, args.model_id)
        print(json.dumps(res, ensure_ascii=False))
        return 0 if res.get("ok") else 1

    data = catalog()
    if not getattr(args, "full", False):
        for p in data["providers"]:
            p.pop("models", None)
    print(json.dumps(data, indent=2, ensure_ascii=False))
    return 0

if __name__ == "__main__":
    import sys
    sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    raise SystemExit(cli_main())
