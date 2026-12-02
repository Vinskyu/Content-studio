#!/usr/bin/env python3
"""
ContentStudio Smart Task-Based Auto Router (V3.7)

Klasifikasi deterministik tanpa panggilan LLM tambahan. Hasil klasifikasi
memuat batasan keras (hard locks) yang wajib dipatuhi pemilih rute:

- multimodal_visual : HANYA model dengan capabilities.multimodal == true
- pipeline_execution: WAJIB capabilities.tools == true atau CLI agent
"""

import os
import sys

# Cegah engine/ membayangi modul stdlib 'operator' saat dijalankan langsung.
_SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
if sys.path and sys.path[0] == _SCRIPT_DIR:
    sys.path.pop(0)
_ROOT_DIR = os.path.dirname(_SCRIPT_DIR)
if _ROOT_DIR not in sys.path:
    sys.path.append(_ROOT_DIR)


import os
import re
import sys
from typing import Any, Dict, List, Optional


VISUAL_EXTENSIONS = (".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".heic",
                     ".mp4", ".mov", ".mkv", ".webm", ".avi")

TASK_LABELS = {
    "multimodal_visual": "Visual Multimodal",
    "deep_creative": "Riset Kreatif Mendalam",
    "pipeline_execution": "Eksekusi Produksi",
    "complex_agent": "Agen Kompleks",
    "fast_chat": "Chat Cepat",
}

# Prioritas per profil (provider, model-preference). Model kosong = pilih model
# pertama yang memenuhi kapabilitas.
TASK_PRIORITIES: Dict[str, List[Dict[str, Any]]] = {
    "multimodal_visual": [
        {"provider": "gemini", "models": ["gemini-2.5-flash", "gemini-2.5-pro"]},
        {"provider": "zai", "models": ["glm-4.6v-flash"]},
        {"provider": "mistral", "models": ["mistral-small-latest", "mistral-large-latest"]},
        {"provider": "antigravity", "models": ["gemini-4-neon", "gemini-4-hydrogen"]},
        {"provider": "openrouter", "models": []},
        {"provider": "cline", "models": []},
    ],
    "deep_creative": [
        {"provider": "nvidia", "models": ["deepseek-ai/deepseek-v4.1-flash", "deepseek-ai/deepseek-r1"]},
        {"provider": "sambanova", "models": ["DeepSeek-V3.2"]},
        {"provider": "gemini", "models": ["gemini-2.5-pro"]},
        {"provider": "antigravity", "models": ["gemini-4-neon", "claude-sonnet-5.5"]},
        {"provider": "cloudflare", "models": ["@cf/deepseek-ai/deepseek-r1-distill-qwen-32b"]},
        {"provider": "cohere", "models": ["command-a-03-2025"]},
        {"provider": "cline", "models": []},
    ],
    "pipeline_execution": [
        {"provider": "gemini", "models": ["gemini-2.5-flash"]},
        {"provider": "mistral", "models": ["mistral-large-latest", "mistral-small-latest"]},
        {"provider": "groq", "models": ["llama-3.3-70b-versatile"]},
        {"provider": "antigravity", "models": ["gemini-4-hydrogen"]},
        {"provider": "cline", "models": []},
        {"provider": "zai", "models": ["glm-4.7-flash"]},
    ],
    "complex_agent": [
        {"provider": "antigravity", "models": []},
        {"provider": "cline", "models": []},
        {"provider": "mistral", "models": ["codestral-latest"]},
        {"provider": "nvidia", "models": ["deepseek-ai/deepseek-v4.1-flash", "deepseek-ai/deepseek-r1"]},
        {"provider": "gemini", "models": ["gemini-2.5-pro"]},
    ],
    "fast_chat": [
        {"provider": "groq", "models": ["llama-3.1-8b-instant", "llama-3.3-70b-versatile"]},
        {"provider": "gemini", "models": ["gemini-2.5-flash-lite"]},
        {"provider": "zai", "models": ["glm-4.7-flash"]},
        {"provider": "sambanova", "models": ["Meta-Llama-3.3-70B-Instruct"]},
        {"provider": "groq", "models": []},
        {"provider": "gemini", "models": []},
    ],
}

VISUAL_HINTS = (
    "screenshot", "tangkapan layar", "bedah visual", "analisis visual", "apa isi gambar",
    "deskripsikan gambar", "gambar ini", "foto ini", "video ini", "footage", "contact sheet",
    "analisis gambar", "bedah gambar", "bedah foto", "warna di gambar",
)
PIPELINE_HINTS = (
    "buat proyek", "bikin proyek", "buat video", "susun plan", "plan.json", "resolve-assets",
    "render", "generate-media", "reference dna", "reference_dna", "save-reference-dna",
    "split-scenes", "voice generate", "voiceover", "set-bgm", "publish", "studio_cli",
    "5 worker", "lima worker", "assets", "asset", "produksi video", "render final",
)
DEEP_HINTS = (
    "riset", "research", "ide viral", "kurasi ide", "naskah mendalam", "struktur bab",
    "long-form", "video panjang", "hook", "angle", "anti-monoton", "brainstorm",
    "konsep kreatif", "analisis kompetitor", "pacing", "storyline", "narasi",
)
COMPLEX_HINTS = (
    "debug", "traceback", "error", "exception", "refactor", "ubah banyak file", "orkestrasi",
    "perbaiki bug", "compile", "build gagal", "sistem", "arsitektur", "migrasi",
    "audit kode", "pull request", "optimasi", "root cause",
)
FAST_HINTS = (
    "halo", "hai", "hi", "terima kasih", "makasih", "apa kabar", "singkat", "cepat",
    "ringkas", "variasi keyword", "sinonim", "berapa", "ya", "tidak", "oke",
)


def _has_visual_attachment(attachments: Optional[List[str]]) -> bool:
    for path in attachments or []:
        if str(path).lower().endswith(VISUAL_EXTENSIONS):
            return True
    return False


def _count_hits(text: str, hints: tuple) -> int:
    hits = 0
    for hint in hints:
        if hint in text:
            hits += 1
    return hits


def classify_task(prompt: str, attachments: Optional[List[str]] = None,
                  project_context: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Klasifikasi zero-latency menjadi salah satu dari 5 profil tugas."""
    text = (prompt or "").lower()
    attachments = attachments or []
    project_context = project_context or {}
    signals: List[str] = []

    visual_attachment = _has_visual_attachment(attachments)
    visual_hits = _count_hits(text, VISUAL_HINTS)
    pipeline_hits = _count_hits(text, PIPELINE_HINTS)
    deep_hits = _count_hits(text, DEEP_HINTS)
    complex_hits = _count_hits(text, COMPLEX_HINTS)
    fast_hits = _count_hits(text, FAST_HINTS)

    if visual_attachment:
        signals.append("attachment_visual")
    if visual_hits:
        signals.append(f"visual_hints={visual_hits}")
    if pipeline_hits:
        signals.append(f"pipeline_hints={pipeline_hits}")
    if deep_hits:
        signals.append(f"deep_hints={deep_hits}")
    if complex_hits:
        signals.append(f"complex_hints={complex_hits}")
    if fast_hits:
        signals.append(f"fast_hints={fast_hits}")

    task_type = "fast_chat"
    if visual_attachment or visual_hits >= 1:
        task_type = "multimodal_visual"
    elif complex_hits >= 1:
        task_type = "complex_agent"
    elif pipeline_hits >= 1 and pipeline_hits >= deep_hits:
        task_type = "pipeline_execution"
    elif deep_hits >= 1:
        task_type = "deep_creative"
    elif len(text) > 420:
        task_type = "deep_creative"
    elif fast_hits >= 1 or len(text) <= 80:
        task_type = "fast_chat"
    else:
        task_type = "pipeline_execution" if project_context.get("active_project") else "fast_chat"

    requires_multimodal = task_type == "multimodal_visual"
    requires_tools = task_type in ("pipeline_execution", "complex_agent")
    requires_reasoning = task_type in ("deep_creative",)
    preferred_speed = {
        "fast_chat": "ultra",
        "multimodal_visual": "fast",
        "pipeline_execution": "fast",
        "deep_creative": "deep",
        "complex_agent": "deep",
    }[task_type]

    return {
        "task_type": task_type,
        "label": TASK_LABELS[task_type],
        "requires_multimodal": requires_multimodal,
        "requires_tools": requires_tools,
        "requires_reasoning": requires_reasoning,
        "preferred_speed": preferred_speed,
        "confidence": "high" if visual_attachment or complex_hits or pipeline_hits else "medium",
        "signals": signals,
    }


def _provider_lookup(catalog: Dict[str, Any]) -> Dict[str, Dict[str, Any]]:
    providers = catalog.get("providers") or []
    if isinstance(providers, dict):
        return {str(k).lower(): v for k, v in providers.items() if isinstance(v, dict)}
    return {str(p.get("id")).lower(): p for p in providers if isinstance(p, dict)}


def _quota_ok(provider: str, usage_tracker: Any) -> bool:
    try:
        if usage_tracker is None:
            return True
        if hasattr(usage_tracker, "is_available"):
            return bool(usage_tracker.is_available(provider))
        if isinstance(usage_tracker, dict):
            row = (usage_tracker.get("providers") or {}).get(provider) or usage_tracker.get(provider)
            if isinstance(row, dict):
                return str(row.get("status") or "ok") != "exhausted"
        return True
    except Exception:
        return True


def _model_matches(model: Dict[str, Any], profile: Dict[str, Any]) -> bool:
    caps = model.get("capabilities") or {}
    if profile.get("requires_multimodal") and not caps.get("multimodal"):
        return False
    return True


def _route_for(provider: Dict[str, Any], preferred_models: List[str],
               profile: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    if not provider.get("configured"):
        return None
    is_cli = str(provider.get("kind") or "") == "cli"
    if profile.get("requires_multimodal") and is_cli:
        # CLI tetap boleh, tetapi hanya model multimodal yang dipilih.
        pass
    models = provider.get("models") or []
    ordered: List[Dict[str, Any]] = []
    for mid in preferred_models:
        for m in models:
            if m.get("id") == mid and _model_matches(m, profile):
                ordered.append(m)
    for m in models:
        if m not in ordered and _model_matches(m, profile):
            ordered.append(m)
    if not ordered:
        return None
    if profile.get("requires_tools") and not is_cli:
        with_tools = [m for m in ordered if (m.get("capabilities") or {}).get("tools")]
        if not with_tools:
            return None
        ordered = with_tools
    chosen = ordered[0]
    return {
        "provider": provider.get("id"),
        "provider_label": provider.get("label"),
        "kind": provider.get("kind"),
        "model": chosen.get("id"),
        "model_label": chosen.get("label"),
        "capabilities": chosen.get("capabilities") or {},
    }


def select_best_route(task_profile: Dict[str, Any], catalog: Dict[str, Any],
                      usage_tracker: Any = None) -> Dict[str, Any]:
    """Pilih rute terbaik + fallback_chain yang memenuhi kunci kapabilitas & kuota."""
    task_type = task_profile.get("task_type") or "fast_chat"
    providers = _provider_lookup(catalog)
    priorities = TASK_PRIORITIES.get(task_type, TASK_PRIORITIES["fast_chat"])

    candidates: List[Dict[str, Any]] = []
    seen = set()
    for pref in priorities:
        pid = pref.get("provider")
        provider = providers.get(pid) or {}
        route = _route_for(provider, pref.get("models") or [], task_profile)
        if route and route["provider"] not in seen and _quota_ok(pid, usage_tracker):
            candidates.append(route)
            seen.add(pid)

    # Cadangan universal: provider terkonfigurasi yang memenuhi kapabilitas.
    fallback_order = catalog.get("fallback_order") or list(providers.keys())
    for pid in fallback_order:
        pid = str(pid).lower()
        if pid in seen:
            continue
        provider = providers.get(pid) or {}
        route = _route_for(provider, [], task_profile)
        if route and _quota_ok(pid, usage_tracker):
            candidates.append(route)
            seen.add(pid)

    if not candidates:
        for pid, provider in providers.items():
            route = _route_for(provider, [], task_profile)
            if route:
                candidates.append(route)
                break

    if not candidates:
        return {
            "provider": None,
            "model": None,
            "fallback_chain": [],
            "task_type": task_type,
            "label": task_profile.get("label") or TASK_LABELS.get(task_type),
            "profile": task_profile,
        }

    best = candidates[0]
    return {
        "provider": best["provider"],
        "provider_label": best.get("provider_label"),
        "kind": best.get("kind"),
        "model": best["model"],
        "model_label": best.get("model_label"),
        "capabilities": best.get("capabilities") or {},
        "fallback_chain": candidates[1:],
        "task_type": task_type,
        "label": task_profile.get("label") or TASK_LABELS.get(task_type),
        "profile": task_profile,
    }


# ---------------------------------------------------------------------------
# Resolusi rute nyata: Manual 100% dipatuhi, Auto mengejar KUALITAS (bukan latensi)
# ---------------------------------------------------------------------------

SPEED_RANK = {"ultra": 0, "fast": 1, "deep": 3}
QUALITY_MARKERS = ("r1", "reason", "thinking", "pro", "opus", "sonnet", "large", "120b", "72b", "70b")


def _route_quality_score(route: Dict[str, Any], model_meta: Optional[Dict[str, Any]] = None) -> int:
    """Skor kualitas: reasoning & kedalaman menang; kecepatan hanya pengali kecil."""
    caps = route.get("capabilities") or {}
    score = 0
    if caps.get("reasoning"):
        score += 60
    if caps.get("tools"):
        score += 20
    if caps.get("multimodal"):
        score += 10
    score += SPEED_RANK.get(str(caps.get("speed") or "fast"), 1) * 10
    model_id = str(route.get("model") or route.get("model_id") or "").lower()
    if any(m in model_id for m in QUALITY_MARKERS):
        score += 8
    ctx = (model_meta or {}).get("context_window") or 0
    try:
        if int(ctx) >= 200000:
            score += 4
    except Exception:
        pass
    return score


def _capability_warning(profile: Dict[str, Any], route: Dict[str, Any]) -> Optional[str]:
    caps = route.get("capabilities") or {}
    if profile.get("requires_multimodal") and not caps.get("multimodal") and route.get("kind") != "cli":
        return "Model terpilih tidak multimodal padahal tugas butuh visual."
    if profile.get("requires_tools") and not caps.get("tools") and route.get("kind") != "cli":
        return "Model terpilih tidak mendukung tool-calling padahal tugas butuh tools."
    return None


def resolve_route(config: Dict[str, Any], task_profile: Dict[str, Any],
                  catalog: Dict[str, Any], usage_tracker: Any = None) -> Dict[str, Any]:
    """
    RUTE FINAL yang dipakai agent.

    * mode Manual (active_provider != 'auto'): provider+model user dipakai APA ADANYA,
      tanpa ditimpa fallback (fallback_chain kosong). Bila tidak tersedia → status
      error yang jujur, bukan diam-diam pindah model.
    * mode Auto: kandidat dipilih berdasarkan KUALITAS/reasoning, bukan latensi.
    """
    cfg = config or {}
    profile = task_profile or {}
    providers = _provider_lookup(catalog)
    active_provider = str(cfg.get("active_provider") or "auto").lower()
    active_model = str(cfg.get("active_model") or "smart-auto")

    if active_provider and active_provider != "auto":
        provider = providers.get(active_provider)
        if not provider:
            return {
                "status": "error", "mode": "manual", "provider": None, "model": None,
                "fallback_chain": [], "overrode_manual": False,
                "message": f"Provider manual '{active_provider}' tidak ada di katalog.",
                "task_type": profile.get("task_type"),
            }
        if not provider.get("configured"):
            return {
                "status": "error", "mode": "manual", "provider": active_provider,
                "model": active_model, "fallback_chain": [], "overrode_manual": False,
                "message": f"Provider manual '{active_provider}' belum dikonfigurasi (tanpa key). "
                           "Mode Manual tidak ditimpa fallback.",
                "task_type": profile.get("task_type"),
            }
        models = provider.get("models") or []
        chosen = None
        if active_model and active_model != "smart-auto":
            for m in models:
                if str(m.get("id")) == active_model:
                    chosen = m
                    break
        if chosen is None:
            chosen = models[0] if models else None
        if chosen is None:
            return {
                "status": "error", "mode": "manual", "provider": active_provider,
                "model": active_model, "fallback_chain": [], "overrode_manual": False,
                "message": f"Provider manual '{active_provider}' tidak punya model.",
                "task_type": profile.get("task_type"),
            }
        route = {
            "provider": active_provider,
            "provider_label": provider.get("label"),
            "kind": provider.get("kind"),
            "model": chosen.get("id"),
            "model_label": chosen.get("label"),
            "capabilities": chosen.get("capabilities") or {},
        }
        warning = _capability_warning(profile, route)
        return {
            "status": "ok", "mode": "manual", **route,
            "requested_provider": active_provider, "requested_model": active_model,
            "fallback_chain": [], "overrode_manual": False,
            "capability_warning": warning,
            "task_type": profile.get("task_type"),
            "label": profile.get("label"),
        }

    selected = select_best_route(profile, catalog, usage_tracker)
    if not selected.get("provider"):
        return {
            "status": "error", "mode": "auto", "provider": None, "model": None,
            "fallback_chain": [], "overrode_manual": False,
            "message": "Tidak ada provider terkonfigurasi yang memenuhi kebutuhan tugas.",
            "task_type": profile.get("task_type"),
        }

    candidates = [selected] + list(selected.get("fallback_chain") or [])
    model_index = {}
    for pid, models in (catalog.get("models") or {}).items():
        for m in models or []:
            model_index[(str(pid).lower(), str(m.get("id")))] = m
    scored = []
    for idx, cand in enumerate(candidates):
        meta = model_index.get((str(cand.get("provider")).lower(), str(cand.get("model"))))
        scored.append((_route_quality_score(cand, meta), -idx, cand, meta))
    scored.sort(key=lambda t: (t[0], t[1]), reverse=True)
    best_score, _, best, best_meta = scored[0]
    rest = [c for (s, _, c, _m) in scored[1:]]
    speed_chosen = (selected.get("capabilities") or {}).get("speed")
    return {
        "status": "ok", "mode": "auto",
        "provider": best.get("provider"),
        "provider_label": best.get("provider_label"),
        "kind": best.get("kind"),
        "model": best.get("model"),
        "model_label": best.get("model_label"),
        "capabilities": best.get("capabilities") or {},
        "context_window": (best_meta or {}).get("context_window"),
        "quality_score": best_score,
        "fallback_chain": rest,
        "overrode_manual": False,
        "selection_reason": "Kualitas/reasoning tertinggi untuk tugas '%s' (bukan latensi tercepat)." % profile.get("task_type"),
        "priority_speed": speed_chosen,
        "capability_warning": _capability_warning(profile, best),
        "task_type": profile.get("task_type"),
        "label": profile.get("label"),
    }


def honest_model_label(provider: Optional[str], model: Optional[str],
                       requested_provider: str = "", requested_model: str = "",
                       fallback_from: str = "") -> Dict[str, Any]:
    """Label model yang JUJUR: sebut model nyata, tandai fallback & ketidakcocokan."""
    prov = str(provider or "").strip()
    mdl = str(model or "").strip()
    if not prov:
        return {"label": "Belum ada model aktif", "provider": "", "model": "",
                "is_fallback": False, "mismatch": False, "honest": True}
    is_fallback = bool(fallback_from) and fallback_from.lower() != prov.lower()
    mismatch = bool(requested_provider and requested_provider.lower() not in ("", "auto")
                    and requested_provider.lower() != prov.lower())
    label = f"{prov}/{mdl or 'default'}"
    if is_fallback:
        label += f" (fallback dari {fallback_from})"
    elif mismatch:
        label += f" (bukan {requested_provider}/{requested_model or 'auto'})"
    return {
        "label": label,
        "provider": prov,
        "model": mdl,
        "requested_provider": requested_provider,
        "requested_model": requested_model,
        "is_fallback": is_fallback,
        "mismatch": mismatch or is_fallback,
        "honest": True,
    }


def cli_main(argv: Optional[List[str]] = None) -> int:
    import argparse
    import json

    parser = argparse.ArgumentParser(prog="task_router.py", description="ContentStudio Task Router V3.7")
    parser.add_argument("prompt", nargs="?", default="")
    parser.add_argument("--attachment", action="append", default=[])
    parser.add_argument("--select", action="store_true", help="Pilih rute berdasarkan katalog aktif")
    args = parser.parse_args(argv if argv is not None else sys.argv[1:])

    profile = classify_task(args.prompt, args.attachment)
    if args.select:
        try:
            from engine.provider_config import catalog
            from engine.usage_tracker import summary
            route = select_best_route(profile, catalog(), summary())
            route.pop("profile", None)
            profile["route"] = route
        except Exception as exc:
            profile["route_error"] = str(exc)
    print(json.dumps(profile, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(cli_main())
