#!/usr/bin/env python3
"""
Agent Hub V1 (Fase 3).

Satu-satunya sumber daftar agen dan model adalah katalog provider yang sudah
diverifikasi lewat tes live (`verified_models` di config/providers.json).
Tidak ada nama model yang ditanam di kode ini.

Agen v1 adalah provider resmi yang sudah ada di llm_hub: antigravity, groq,
gemini, openrouter. Router tetap memakai task_router.py yang sudah ada.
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

import json

AGENT_LABELS = {
    "antigravity": "Antigravity",
    "groq": "Groq",
    "gemini": "Gemini",
    "openrouter": "OpenRouter",
}
# Urutan tampil di sheet [Agent · Model]. Hanya provider resmi.
AGENT_ORDER = ["antigravity", "groq", "gemini", "openrouter"]

# Tugas yang selalu memakai model kuat vs pekerjaan mekanis yang memakai model
# cepat & murah. Nilainya adalah task_type milik task_router.
STRONG_TASKS = ("deep_creative", "multimodal_visual", "complex_agent")
CHEAP_TASKS = ("fast_chat", "pipeline_execution")


def _providers(catalog):
    providers = (catalog or {}).get("providers") or []
    if isinstance(providers, dict):
        return {str(k).lower(): v for k, v in providers.items() if isinstance(v, dict)}
    return {str(p.get("id")).lower(): p for p in providers if isinstance(p, dict)}


def _quota_for(usage, provider):
    providers = (usage or {}).get("providers") or {}
    row = providers.get(provider)
    if not isinstance(row, dict):
        return {"status": "ok", "percent": 0}
    return row


def _quota_remaining(quota):
    """Sisa kuota dari usage_tracker; None bila tidak dilaporkan."""
    if not isinstance(quota, dict):
        return None
    if quota.get("remaining") is not None:
        try:
            return int(quota["remaining"])
        except Exception:
            return None
    limit = quota.get("limit")
    used = quota.get("used")
    if limit is not None and used is not None:
        try:
            return max(0, int(limit) - int(used))
        except Exception:
            return None
    return None


def build_agents(catalog, usage=None):
    """Daftar agen v1 + model terverifikasi tiap agen. Tanpa model hardcode."""
    providers = _providers(catalog)
    agents = []
    for pid in AGENT_ORDER:
        provider = providers.get(pid) or {}
        models = []
        for m in provider.get("models") or []:
            mid = str(m.get("id") or "").strip()
            if not mid:
                continue
            models.append({
                "id": mid,
                "label": str(m.get("label") or mid),
                "capabilities": m.get("capabilities") or {},
            })
        configured = bool(provider.get("configured"))
        ready = bool(configured and (models or pid == "antigravity"))
        quota = _quota_for(usage, pid)
        agents.append({
            "id": pid,
            "name": AGENT_LABELS.get(pid, pid),
            "ready": ready,
            "configured": configured,
            "models": models,
            "quota": {
                "status": quota.get("status") or "ok",
                "remaining": _quota_remaining(quota),
                "label": quota.get("label") or "",
            },
            "official": True,
        })
    return agents


def auto_mode():
    return {
        "id": "auto",
        "name": "Auto",
        "ready": True,
        "configured": True,
        "models": [],
        "quota": {"status": "ok", "remaining": None, "label": ""},
        "official": True,
    }


def pick_model(models, prefer_strong=True):
    """Pilih model dari daftar terverifikasi: kuat (reasoning/multimodal) atau cepat."""
    if not models:
        return None
    if prefer_strong:
        for m in models:
            caps = m.get("capabilities") or {}
            if caps.get("reasoning") or caps.get("multimodal"):
                return m
        return models[0]
    ordered = sorted(
        models,
        key=lambda m: 0 if str((m.get("capabilities") or {}).get("speed")) == "ultra" else 1,
    )
    return ordered[0]


def resolve_for_task(task_type, agents):
    """Pilih agen+model untuk satu task_type dari katalog terverifikasi.

    Kuat: kandidat diberi skor reasoning lalu multimodal. Mekanis: kecepatan
    ultra lebih dulu. Urutan agen hanya jadi penentu seri.
    """
    strong = task_type in STRONG_TASKS
    candidates = []
    for order, agent in enumerate(agents):
        if not agent.get("ready"):
            continue
        for model in agent.get("models") or []:
            caps = model.get("capabilities") or {}
            if strong:
                score = (2 if caps.get("reasoning") else 0) + (1 if caps.get("multimodal") else 0)
                score = (score, 0 if str(caps.get("speed")) == "deep" else 1)
            else:
                score = (1 if str(caps.get("speed")) == "ultra" else 0, 0)
            candidates.append((score, order, agent, model))
    if not candidates:
        return None
    candidates.sort(key=lambda row: (-row[0][0], row[0][1], row[1]))
    _, _, agent, model = candidates[0]
    return {
        "agent": agent["id"],
        "agent_name": agent["name"],
        "model": model["id"],
        "model_label": model.get("label") or model["id"],
        "strong": strong,
    }


def reported_model(result):
    """Nama model yang DILAPORKAN provider, bukan yang diminta pengguna."""
    if not isinstance(result, dict):
        return ""
    meta = result.get("meta") or {}
    return str(result.get("model") or meta.get("model") or "").strip()


def load_selection(project_dir):
    path = os.path.join(project_dir, "project.json")
    if not os.path.exists(path):
        return {"agent": "auto", "model": ""}
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
    except Exception:
        return {"agent": "auto", "model": ""}
    selection = data.get("agent_selection") or {}
    return {
        "agent": str(selection.get("agent") or "auto"),
        "model": str(selection.get("model") or ""),
    }


def save_selection(project_dir, agent, model=""):
    path = os.path.join(project_dir, "project.json")
    data = {}
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as f:
                data = json.load(f)
        except Exception:
            data = {}
    data["agent_selection"] = {
        "agent": str(agent or "auto").lower(),
        "model": str(model or ""),
    }
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
    return data["agent_selection"]


def catalog_payload():
    from engine import provider_config as pc
    from engine import usage_tracker as ut

    try:
        catalog = pc.catalog()
    except Exception:
        catalog = {"providers": []}
    try:
        usage = ut.summary()
    except Exception:
        usage = {"providers": {}}
    agents = build_agents(catalog, usage)
    return {
        "status": "ok",
        "auto": auto_mode(),
        "agents": agents,
        "routing": {"strong_tasks": list(STRONG_TASKS), "cheap_tasks": list(CHEAP_TASKS)},
        "last_sync": (usage or {}).get("last_sync") or "",
    }


def test_model(provider, model=""):
    """Satu prompt pendek ke provider resmi; kembalikan model yang dilaporkan."""
    import time

    from engine import llm_hub

    started = time.time()
    try:
        result = llm_hub.run_agent_turn(
            "Balas dengan satu kata: siap.",
            provider=(provider or "auto").lower(),
            model=model or None,
            mode="fast",
        )
        latency = int((time.time() - started) * 1000)
        return {
            "ok": True,
            "provider": result.get("provider") or provider,
            "model": reported_model(result),
            "requested_model": model or "",
            "latency_ms": latency,
            "reply": str(result.get("reply") or "")[:200],
            "task_type": result.get("task_type") or "",
        }
    except Exception as exc:
        return {
            "ok": False,
            "provider": provider,
            "model": "",
            "requested_model": model or "",
            "latency_ms": int((time.time() - started) * 1000),
            "error": str(exc)[:300],
        }


def main(argv=None):
    argv = argv or sys.argv[1:]
    if argv and argv[0] == "agents":
        print(json.dumps(catalog_payload(), ensure_ascii=False))
        return 0
    if argv and argv[0] == "test-model":
        provider = ""
        model = ""
        for i, arg in enumerate(argv):
            if arg == "--provider" and i + 1 < len(argv):
                provider = argv[i + 1]
            if arg == "--model" and i + 1 < len(argv):
                model = argv[i + 1]
        print(json.dumps(test_model(provider, model), ensure_ascii=False))
        return 0
    if argv and argv[0] == "report" and len(argv) > 1:
        try:
            payload = json.loads(argv[1])
        except Exception:
            payload = {}
        print(json.dumps({"status": "ok", "model": reported_model(payload)}, ensure_ascii=False))
        return 0
    print(json.dumps(catalog_payload(), ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
