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
import re

from engine import model_ledger
from engine import model_policy
from engine import provider_config as pc

# Urutan tampil di sheet [Agent · Model]. Hanya provider resmi; label diambil
# dari katalog provider, bukan dari tabel hardcode di sini.
AGENT_ORDER = ["antigravity", "kilo", "cloudflare", "cohere",
               "groq", "gemini", "openrouter", "nvidia"]

# Tugas yang selalu memakai model kuat vs pekerjaan mekanis yang memakai model
# cepat & murah. Nilainya adalah task_type milik task_router.
STRONG_TASKS = ("deep_creative", "multimodal_visual", "complex_agent")
CHEAP_TASKS = ("fast_chat", "pipeline_execution")

# Brief produksi selalu masuk aturan Auto "Brief = model kuat".
BRIEF_TASK = "deep_creative"
BRIEF_TIMEOUT = 45.0
BRIEF_FIELDS = ("title", "platform", "format", "aspect_ratio", "duration", "style")
BRIEF_RATIOS = ("16:9", "9:16", "1:1", "4:5")
BRIEF_INSTRUCTION = (
    "Kamu perencana konten senior ContentStudio.\n"
    "Ubah ide pengguna menjadi satu brief produksi ringkas dan siap eksekusi.\n"
    "Balas HANYA objek JSON valid tanpa markdown, tanpa pagar kode, dan tanpa penjelasan, "
    "dengan bentuk persis:\n"
    '{"title":"...","platform":"...","format":"short|long",'
    '"aspect_ratio":"16:9|9:16|1:1|4:5","duration":"...","style":"...",'
    '"points":["...","...","..."]}\n'
    "points wajib tepat 3 poin utama eksekusi. Gunakan Bahasa Indonesia."
)


# Hanya agen resmi yang muncul di Agent Hub; daftarnya dari katalog provider.
def _providers(catalog):
    providers = (catalog or {}).get("providers") or []
    if isinstance(providers, dict):
        return {str(k).lower(): v for k, v in providers.items() if isinstance(v, dict)}
    return {str(p.get("id")).lower(): p for p in providers if isinstance(p, dict)}


def _quota_for(usage, provider):
    """Baris kuota mentah dari usage_tracker; {} bila tidak dilaporkan."""
    providers = (usage or {}).get("providers") or {}
    row = providers.get(provider)
    if not isinstance(row, dict):
        return {}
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
        label = str(provider.get("label") or pid)
        raw_models = list(provider.get("models") or [])
        # Provider tanpa kunci (Kilo anonim) belum punya daftar model sampai
        # /models diambil sekali; ambil dari cache/live agar agen bisa siap.
        if not raw_models and (pc.PROVIDER_META.get(pid) or {}).get("key_optional"):
            try:
                from engine import model_discovery as _md

                # Hanya dari cache: tidak ada panggilan jaringan di jalur ini.
                raw_models = _md.provider_catalog_models(pid, refresh_if_stale=False)
            except Exception:
                raw_models = []
        keyless = bool((pc.PROVIDER_META.get(pid) or {}).get("key_optional"))
        models = []
        for m in raw_models:
            mid = str(m.get("id") or "").strip()
            if not mid:
                continue
            ledger = model_ledger.describe(pid, mid, m)
            models.append({
                "id": mid,
                "label": str(m.get("label") or mid),
                "capabilities": m.get("capabilities") or {},
                # Tier dari pola kebijakan; Auto hanya memilih model bertier.
                "tier": m.get("tier") or model_policy.tier_for_model(mid),
                # Kejujuran label: gratis / berbayar / belum terbukti gratis.
                "free": ledger["freeClass"],
                "freeLabel": ledger["freeLabel"],
                "provenFree": ledger["provenFree"],
                "suspect": ledger["suspect"],
                "paidForAccount": ledger["paidForAccount"],
                "thinking": model_policy.thinking_support(pid, mid)["style"] != "none",
            })
        configured = bool(provider.get("configured"))
        kind = str(provider.get("kind") or "")
        # Provider CLI butuh login nyata: tanpa biner/CLI ia "belum login",
        # bukan "siap", supaya chat tidak masuk antrean tanpa sebab.
        logged_in = True
        if pid == "antigravity":
            try:
                from engine import llm_hub as _llm

                logged_in = _llm.antigravity_ready()
            except Exception:
                logged_in = True
        # Provider tanpa konfigurasi tidak punya kuota nyata: jangan tampilkan
        # angka dasar dari usage_tracker sebagai sisa kuota.
        quota = _quota_for(usage, pid) if configured else {}
        exhausted = str(quota.get("status") or "").lower() == "exhausted"
        # Provider CLI (antigravity) tetap siap walau katalog model kosong,
        # tetapi kuota habis selalu membuat agen tidak siap.
        ready = bool(configured and logged_in and (models or kind == "cli")
                     and not exhausted)
        agents.append({
            "id": pid,
            "name": label,
            "label": label,
            "kind": kind,
            "ready": ready,
            "configured": configured,
            "loggedIn": logged_in,
            "keyless": keyless,
            "models": models,
            "quota": {
                "status": str(quota.get("status") or ("ok" if configured else "unconfigured")),
                "remaining": _quota_remaining(quota) if configured else None,
                "label": str(quota.get("label") or ""),
            },
            "official": True,
        })
    return agents


def free_summary(agents):
    """Jumlah model gratis siap per tier + peringatan bila kurang dari 2."""
    per_tier = {}
    for agent in agents or []:
        for model in agent.get("models") or []:
            if model.get("free") != "free" or model.get("suspect") or model.get("paidForAccount"):
                continue
            tier = str(model.get("tier") or "")
            if not tier:
                continue
            per_tier[tier] = per_tier.get(tier, 0) + 1
    warnings = [
        f"Hanya {count} alternatif gratis untuk tier {tier}; tambahkan kunci provider lain."
        for tier, count in sorted(per_tier.items()) if count < 2
    ]
    return {
        "perTier": per_tier,
        "ready": sum(per_tier.values()),
        "warnings": warnings,
        "enough": bool(per_tier) and not warnings,
    }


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


def _catalog_from_agents(agents):
    """Bentuk katalog provider dari daftar agen Agent Hub."""
    providers = []
    order = []
    for agent in agents or []:
        pid = str(agent.get("id") or "").strip()
        if not pid:
            continue
        order.append(pid)
        providers.append({
            "id": pid,
            "label": str(agent.get("name") or agent.get("label") or pid),
            "kind": str(agent.get("kind") or "direct"),
            "configured": bool(agent.get("configured")),
            "models": list(agent.get("models") or []),
        })
    return {"providers": providers, "fallback_order": order}


def _usage_from_agents(agents):
    """Ringkasan kuota gaya usage_tracker dari agen (untuk task_router)."""
    providers = {}
    for agent in agents or []:
        pid = str(agent.get("id") or "")
        if not pid:
            continue
        quota = agent.get("quota") if isinstance(agent.get("quota"), dict) else {}
        providers[pid] = {
            "status": str(quota.get("status") or "ok"),
            "remaining": quota.get("remaining"),
        }
    return {"providers": providers}


def _profile_for_task(task_type):
    """Profil tugas untuk task_router tanpa klasifikasi teks ulang."""
    from engine import task_router as tr

    return {
        "task_type": task_type,
        "label": tr.TASK_LABELS.get(task_type, task_type),
        "requires_multimodal": task_type == "multimodal_visual",
        "requires_tools": task_type in ("pipeline_execution", "complex_agent"),
        "requires_reasoning": task_type == "deep_creative",
        "preferred_speed": {
            "fast_chat": "ultra",
            "multimodal_visual": "fast",
            "pipeline_execution": "fast",
            "deep_creative": "deep",
            "complex_agent": "deep",
        }.get(task_type, "fast"),
        "confidence": "high",
        "signals": [],
    }


def resolve_for_task(task_type, agents):
    """Pilih agen+model lewat task_router.select_best_route.

    Prioritas, kapabilitas keras, dan penyaringan kuota sepenuhnya milik
    task_router; Agent Hub hanya menolak hasil yang bukan agen siap.
    """
    from engine import task_router as tr

    task_type = str(task_type or "fast_chat")
    if task_type not in tr.TASK_PRIORITIES:
        task_type = "fast_chat"
    ready_ids = {
        str(a.get("id"))
        for a in agents or []
        if a.get("ready")
        and str((a.get("quota") or {}).get("status") or "").lower() != "exhausted"
    }
    if not ready_ids:
        return None
    route = tr.select_best_route(
        _profile_for_task(task_type),
        _catalog_from_agents(agents),
        _usage_from_agents(agents),
    )
    agent_id = str(route.get("provider") or "")
    if not agent_id or agent_id not in ready_ids:
        return None
    return {
        "agent": agent_id,
        "agent_name": route.get("provider_label") or agent_id,
        "model": str(route.get("model") or ""),
        "model_label": route.get("model_label") or route.get("model") or "",
        "kind": route.get("kind") or "direct",
        "strong": task_type in STRONG_TASKS,
        "fallback_chain": route.get("fallback_chain") or [],
    }


def _reference_lines(references):
    """Ringkas DNA referensi yang sudah dianalisis menjadi baris pendek."""
    lines = []
    for ref in references or []:
        if isinstance(ref, str):
            if ref.strip():
                lines.append("- " + ref.strip())
            continue
        if not isinstance(ref, dict):
            continue
        url = str(ref.get("url") or "").strip()
        summary = str(ref.get("summary") or "").strip()
        dna = ref.get("dna") if isinstance(ref.get("dna"), dict) else {}
        dna_bits = []
        for key in ("aspect_ratio", "pacing", "audio_style", "mechanics_summary"):
            value = dna.get(key)
            if value not in (None, ""):
                dna_bits.append(str(value))
        parts = [p for p in (url, summary, "; ".join(dna_bits)[:240]) if p]
        if parts:
            lines.append("- " + " · ".join(parts))
    return lines[:3]


def build_brief_prompt(idea, niche="", references=None):
    """Prompt sistem + data ide dan DNA referensi untuk satu brief."""
    lines = [BRIEF_INSTRUCTION, "", f"Ide: {str(idea or '').strip()}"]
    if str(niche or "").strip():
        lines.append(f"Niche proyek terkait: {str(niche).strip()}")
    refs = _reference_lines(references)
    if refs:
        lines.append("Ringkasan DNA referensi:")
        lines.extend(refs)
    return "\n".join(lines)


def parse_brief_json(text):
    """Ambil dan validasi brief dari balasan model; None bila tidak sah."""
    raw = str(text or "").strip()
    if not raw:
        return None
    raw = re.sub(r"^```[a-zA-Z]*\s*", "", raw)
    raw = re.sub(r"```\s*$", "", raw).strip()
    start, end = raw.find("{"), raw.rfind("}")
    if start < 0 or end <= start:
        return None
    try:
        data = json.loads(raw[start:end + 1])
    except Exception:
        return None
    if not isinstance(data, dict):
        return None
    brief = {}
    for key in BRIEF_FIELDS:
        value = str(data.get(key) or "").strip()
        if not value:
            return None
        brief[key] = value
    points = data.get("points")
    if isinstance(points, str):
        points = [p for p in re.split(r"[\n;]+", points)]
    if not isinstance(points, list):
        return None
    points = [str(p).strip() for p in points if str(p).strip()]
    if len(points) < 3:
        return None
    brief["points"] = points[:3]
    fmt = brief["format"].lower()
    brief["format"] = "long" if ("long" in fmt or "panjang" in fmt) else "short"
    ratio = brief["aspect_ratio"].replace(" ", "")
    brief["aspect_ratio"] = ratio if ratio in BRIEF_RATIOS else "9:16"
    return brief


def _default_brief_runner(prompt, choice):
    from engine import llm_hub

    return llm_hub.run_agent_turn(
        prompt,
        provider=choice["agent"],
        model=choice["model"],
        mode="scriptwriter",
        timeout=BRIEF_TIMEOUT,
    )


def brief_for_idea(idea, niche="", references=None, runner=None, agents=None):
    """Brief produksi oleh model kuat; coba ulang sekali bila JSON rusak.

    `runner(prompt, choice)` dapat diganti untuk tes offline. Bila tidak ada
    agen siap atau dua percobaan gagal, hasilnya `status=fallback` supaya
    pemanggil memakai draf deterministik berlabel "Draf otomatis".
    """
    idea = str(idea or "").strip()
    if not idea:
        return {"status": "error", "automatic": True, "error": "Ide tidak boleh kosong"}
    if agents is None:
        try:
            agents = catalog_payload().get("agents") or []
        except Exception:
            agents = []
    choice = resolve_for_task(BRIEF_TASK, agents)
    if not choice:
        return {
            "status": "fallback",
            "automatic": True,
            "reason": "no_agent_ready",
            "error": "Belum ada agen siap; brief memakai draf otomatis.",
        }
    runner = runner or _default_brief_runner
    prompt = build_brief_prompt(idea, niche, references)
    errors = []
    for attempt in range(2):
        try:
            attempt_prompt = prompt if attempt == 0 else (
                prompt + "\n\nBalasan sebelumnya tidak valid. Balas ulang HANYA JSON valid "
                "sesuai bentuk di atas, tanpa teks lain."
            )
            result = runner(attempt_prompt, choice)
            text = ""
            if isinstance(result, dict):
                text = str(result.get("reply") or result.get("content") or "")
            brief = parse_brief_json(text)
            if brief:
                return {
                    "status": "ok",
                    "automatic": False,
                    "brief": brief,
                    "agent": choice["agent"],
                    "agent_name": choice.get("agent_name") or choice["agent"],
                    "requested_model": choice["model"],
                    "model": reported_model(result) or choice["model"],
                    "strong": bool(choice.get("strong")),
                    "attempts": attempt + 1,
                }
            errors.append("JSON tidak valid")
        except Exception as exc:
            errors.append(str(exc)[:160])
    return {
        "status": "fallback",
        "automatic": True,
        "reason": "invalid_response",
        "error": ("; ".join(errors)[:280] or "Balasan agen tidak bisa dipakai"),
        "agent": choice["agent"],
        "requested_model": choice["model"],
    }


def reported_model(result):
    """Nama model yang DILAPORKAN provider, bukan yang diminta pengguna."""
    if not isinstance(result, dict):
        return ""
    meta = result.get("meta")
    meta_model = meta.get("model") if isinstance(meta, dict) else ""
    return str(result.get("model") or meta_model or "").strip()


_stale_refreshed = False


def _refresh_stale_caches() -> None:
    """Segarkan daftar model sekali per proses bila cache sudah kedaluwarsa."""
    global _stale_refreshed
    if _stale_refreshed:
        return
    _stale_refreshed = True
    try:
        from engine import model_discovery as md
        from engine import provider_config as pc

        cfg = pc.load_config()
        for provider in pc.PROVIDER_IDS:
            if provider in pc.CLI_PROVIDERS:
                continue
            if not pc.resolve_key(provider, cfg):
                continue
            if md.cache_stale(provider):
                md.refresh(provider, cfg)
    except Exception:
        return


def catalog_payload(selection=None):
    from engine import project_prefs
    from engine import provider_config as pc
    from engine import usage_tracker as ut

    _refresh_stale_caches()
    try:
        catalog = pc.catalog()
    except Exception:
        catalog = {"providers": []}
    try:
        usage = ut.summary()
    except Exception:
        usage = {"providers": {}}
    agents = build_agents(catalog, usage)
    prefs = project_prefs.normalize(selection)
    summary = free_summary(agents)
    summary["current"] = {"agent": prefs["agent"], "model": prefs["model"]}
    summary["autoFree"] = prefs["auto_free"]
    summary["thinking"] = prefs["thinking"]
    return {
        "status": "ok",
        "auto": auto_mode(),
        "agents": agents,
        "autoFree": prefs["auto_free"],
        "thinkingChoices": ["auto"] + list(model_policy.thinking_policy()["order"]),
        "paidConfirmed": prefs["paid_confirmed"],
        "freeSummary": summary,
        "routing": {"strong_tasks": list(STRONG_TASKS), "cheap_tasks": list(CHEAP_TASKS)},
        "last_sync": (usage or {}).get("last_sync") or "",
    }


def test_model(provider, model=""):
    """Satu prompt pendek ke provider resmi; kembalikan model yang dilaporkan."""
    import time

    from engine import llm_hub

    provider = (provider or "").lower().strip()
    if provider not in AGENT_ORDER:
        # Hanya agen resmi yang boleh diuji dari Agent Hub.
        return {
            "ok": False,
            "provider": provider,
            "model": "",
            "requested_model": model or "",
            "latency_ms": 0,
            "error": f"Provider {provider or '-'} bukan agen resmi Agent Hub",
        }
    started = time.time()
    try:
        result = llm_hub.run_agent_turn(
            "Balas dengan satu kata: siap.",
            provider=provider,
            model=model or None,
            mode="fast",
            force_manual=True,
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


def _status_label(agent):
    """Status satu baris untuk layar Pengaturan -> Agen (K5)."""
    quota = agent.get("quota") or {}
    if str(quota.get("status") or "").lower() == "exhausted":
        reset = quota.get("resetAt") or ""
        return f"limit sampai {reset}" if reset else "limit tercapai"
    if not agent.get("configured"):
        return "tanpa kunci"
    if not agent.get("ready"):
        if str(agent.get("kind") or "") == "cli":
            return "belum login"
        return "kumpulan model kosong"
    return "siap"


def diagnostics(selection=None):
    """Status tiap provider + alasan model terpilih, untuk disalin pengguna."""
    import time as _time

    from engine import quota_governor as qg

    payload = catalog_payload(selection)
    rows = []
    for agent in payload.get("agents") or []:
        pid = str(agent.get("id") or "")
        cooldown = 0
        try:
            cooldown = qg.cooldown_remaining(pid)
        except Exception:
            cooldown = 0
        quota = dict(agent.get("quota") or {})
        if cooldown > 0:
            quota["status"] = "exhausted"
            quota["resetAt"] = _time.strftime("%H.%M", _time.localtime(_time.time() + cooldown))
        row = {
            "id": pid,
            "name": agent.get("name") or pid,
            "kind": agent.get("kind") or "",
            "ready": bool(agent.get("ready")),
            "models": len(agent.get("models") or []),
            "configured": bool(agent.get("configured")),
            "cooldownSeconds": cooldown,
            "status": "",
        }
        row["status"] = _status_label({**agent, "quota": quota})
        rows.append(row)

    chosen = resolve_for_task("fast_chat", payload.get("agents") or [])
    reason = ""
    if chosen:
        reason = (f"{chosen.get('agent')}/{chosen.get('model')} untuk tugas cepat "
                  f"(tier {chosen.get('kind')}, urutan: Antigravity lalu provider berkunci)")
    else:
        reason = "Belum ada agen siap; Auto tidak bisa memilih model."

    lines = ["Diagnosa Agen ContentStudio"]
    for row in rows:
        lines.append(f"- {row['name']} ({row['id']}): {row['status']} - {row['models']} model")
    lines.append(f"Model terpilih: {reason}")
    lines.append(f"Auto gratis: {'aktif' if payload.get('autoFree') else 'nonaktif'}")
    return {
        "status": "ok",
        "providers": rows,
        "chosen": chosen or {},
        "chosenReason": reason,
        "autoFree": bool(payload.get("autoFree")),
        "text": "\n".join(lines),
    }


def main(argv=None):
    if argv is None:
        argv = sys.argv[1:]
    if argv and argv[0] == "agents":
        selection = None
        for i, arg in enumerate(argv):
            if arg == "--workspace" and i + 1 < len(argv):
                try:
                    from engine import project_prefs

                    selection = project_prefs.options(argv[i + 1])
                except Exception:
                    selection = None
        print(json.dumps(catalog_payload(selection), ensure_ascii=False))
        return 0
    if argv and argv[0] == "diagnostics":
        selection = None
        for i, arg in enumerate(argv):
            if arg == "--workspace" and i + 1 < len(argv):
                try:
                    from engine import project_prefs

                    selection = project_prefs.options(argv[i + 1])
                except Exception:
                    selection = None
        print(json.dumps(diagnostics(selection), ensure_ascii=False))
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
    if argv and argv[0] == "brief":
        idea = ""
        niche = ""
        references = []
        for i, arg in enumerate(argv):
            if arg == "--idea" and i + 1 < len(argv):
                idea = argv[i + 1]
            if arg == "--niche" and i + 1 < len(argv):
                niche = argv[i + 1]
            if arg == "--references-json" and i + 1 < len(argv):
                try:
                    parsed = json.loads(argv[i + 1])
                    references = parsed if isinstance(parsed, list) else []
                except Exception:
                    references = []
        print(json.dumps(brief_for_idea(idea, niche, references), ensure_ascii=False))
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
