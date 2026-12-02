#!/usr/bin/env python3
"""
ContentStudio Creative Framework (engine/creative_framework.py) V3.7

Empat komponen wajib Tahap 1 yang sebelumnya bolong:

2.G  Jalur Pembeda Klise vs Kreatif + Arsitektur Retensi + Karakter 5 Platform
2.H  Auto-Install Skill/MCP (dengan verifikasi nyata), Multi-Platform Sourcing,
     dan Konfirmasi Konten Sensitif (kartu konfirmasi → eksekusi penuh bila disetujui)
3    Kontrol STOP (pembatalan proses) + status runtime yang jujur

Modul ini murni stdlib + engine.runtime. Tidak memanggil LLM dan tidak
mengarang hasil: setiap fungsi yang gagal mengembalikan status jujur
("error"/"unverified"/"not_checked"), bukan klaim sukses palsu.
"""

import os
import re
import sys
import json
import time
import shutil
import secrets
import socket
from datetime import datetime
from typing import Any, Callable, Dict, List, Optional, Tuple

from engine.runtime import get_root_dir, get_cache_dir

# ============================================================================
# 1. Jalur Pembeda: KLISE vs KREATIF (parameter, bukan larangan niche)
# ============================================================================

# Setiap sumbu: (key, label, pertanyaan_pemicu, contoh_klise, contoh_kreatif)
DIFFERENTIATOR_AXES: List[Dict[str, str]] = [
    {
        "key": "angle",
        "label": "Sudut Pandang",
        "probe": "Apakah sudut ini sudah dipakai 100 video lain di platform yang sama?",
        "cliche": "menjelaskan topik dari definisi umum",
        "creative": "membalik asumsi umum atau melihat dari pihak yang jarang disorot",
    },
    {
        "key": "tension",
        "label": "Ketegangan",
        "probe": "Apa yang dipertaruhkan? Penonton harus menunggu jawaban apa?",
        "cliche": "tanpa konflik, hanya daftar informasi",
        "creative": "satu pertanyaan terbuka yang wajib dijawab sebelum video selesai",
    },
    {
        "key": "specificity",
        "label": "Kekhususan",
        "probe": "Apakah ada detail konkret (angka, nama, kejadian) yang tidak bisa diganti?",
        "cliche": "kalimat umum yang bisa dipakai topik apa pun",
        "creative": "detail spesifik yang hanya benar untuk topik ini",
    },
    {
        "key": "visual_idea",
        "label": "Ide Visual",
        "probe": "Apakah ada satu gambar/gerakan yang belum pernah dilihat penonton?",
        "cliche": "stock footage generik + teks di tengah layar",
        "creative": "satu visual kunci yang jadi identitas video",
    },
    {
        "key": "payoff",
        "label": "Payoff",
        "probe": "Apakah akhirnya memberi hasil yang terasa pantas, bukan sekadar selesai?",
        "cliche": "penutup 'sekian dan terima kasih'",
        "creative": "payoff yang menjawab hook dan meninggalkan satu pertanyaan baru",
    },
    {
        "key": "voice",
        "label": "Suara/Nada",
        "probe": "Apakah ada cara bicara/penyajian yang khas, bukan nada netral AI?",
        "cliche": "nada seragam, kalimat panjang, tanpa opini",
        "creative": "irama pendek, pilihan kata khas, sudut personal yang jelas",
    },
]

# Frasa penanda klise (sinyal, bukan vonis)
_CLICHE_MARKERS = (
    "di era digital", "di zaman modern", "seiring perkembangan", "tak dapat dipungkiri",
    "pada dasarnya", "secara umum", "hal ini dikarenakan", "mari kita bahas",
    "jangan lupa like", "sekian dan terima kasih", "semoga bermanfaat",
    "in today's world", "in this video we will", "let's dive in", "without further ado",
)

# Frasa penanda kreatif
_CREATIVE_MARKERS = (
    "ternyata", "padahal", "tapi ada satu hal", "yang tidak orang tahu", "kebetulan",
    "justru", "sebaliknya", "bukan karena", "rahasianya", "kisahnya",
)

# Arsitektur retensi universal (tanpa mengunci niche)
RETENTION_ARCHITECTURE: Dict[str, Any] = {
    "short": [
        {"beat": "hook", "window": "0-3 detik", "goal": "satu klaim/visual yang memaksa berhenti scroll"},
        {"beat": "open_loop", "window": "3-8 detik", "goal": "janjikan sesuatu yang baru dibuka di akhir"},
        {"beat": "escalation", "window": "25-70%", "goal": "naikkan taruhan tiap 5-8 detik, satu ide per beat"},
        {"beat": "payoff", "window": "70-92%", "goal": "jawab hook secara memuaskan"},
        {"beat": "loop_out", "window": "92-100%", "goal": "kalimat/visual yang memutar ulang ke awal"},
    ],
    "long": [
        {"beat": "hook", "window": "0-15 detik", "goal": "kontrak tontonan: apa yang didapat penonton"},
        {"beat": "roadmap", "window": "15-45 detik", "goal": "peta bab, bikin penonton memilih bertahan"},
        {"beat": "chapters", "window": "tiap 2-5 menit", "goal": "chapter card + re-hook di awal bab"},
        {"beat": "midpoint_turn", "window": "45-60%", "goal": "pembalikan/penemuan baru supaya tidak datar"},
        {"beat": "payoff", "window": "85-95%", "goal": "jawab semua janji bab"},
        {"beat": "loop_out", "window": "95-100%", "goal": "jembatan ke video berikutnya"},
    ],
}

# Karakter 5 platform: retensi, caption, rasio, durasi, safe zone
PLATFORM_PROFILES: Dict[str, Dict[str, Any]] = {
    "youtube_shorts": {
        "label": "YouTube Shorts",
        "aspect_ratio": "9:16",
        "sweet_duration_sec": [20, 45],
        "max_duration_sec": 180,
        "hook_window_sec": 1.5,
        "caption_style": "caption besar 2-4 kata, kontras tinggi, hindari area bawah 20%",
        "safe_zone": "atas 10% & bawah 20% tertutup UI",
        "retention_rules": [
            "detik pertama harus sudah bergerak (tidak ada intro diam)",
            "satu ide per 5-8 detik, tanpa jeda kosong",
            "teks judul di frame pertama, bukan setelah intro",
        ],
        "title_limit": 100,
        "hashtag_style": "#shorts + 2 tag topik",
    },
    "youtube_long": {
        "label": "YouTube Long-Form",
        "aspect_ratio": "16:9",
        "sweet_duration_sec": [480, 900],
        "max_duration_sec": 43200,
        "hook_window_sec": 15,
        "caption_style": "caption ringkas, aktifkan subtitle manual per bab",
        "safe_zone": "bebas (tanpa UI overlay)",
        "retention_rules": [
            "chapter card tiap 2-5 menit",
            "re-hook 10 detik pertama setiap bab",
            "satu pertanyaan penutup per bab",
        ],
        "title_limit": 100,
        "hashtag_style": "3 tag topik utama",
    },
    "facebook_reels": {
        "label": "Facebook Reels",
        "aspect_ratio": "9:16",
        "sweet_duration_sec": [15, 60],
        "max_duration_sec": 90,
        "hook_window_sec": 2,
        "caption_style": "caption besar, aman untuk ditonton tanpa suara",
        "safe_zone": "bawah 25% tertutup CTA/komentar",
        "retention_rules": [
            "harus bisa dipahami tanpa audio (caption wajib)",
            "payoff di 70% karena drop-off lebih awal",
            "hindari teks di area CTA",
        ],
        "title_limit": 255,
        "hashtag_style": "2-3 tag luas",
    },
    "instagram_reels": {
        "label": "Instagram Reels",
        "aspect_ratio": "9:16",
        "sweet_duration_sec": [15, 40],
        "max_duration_sec": 90,
        "hook_window_sec": 1.5,
        "caption_style": "caption pendek, estetis, hindari teks menutupi subjek",
        "safe_zone": "atas 14% & bawah 20% tertutup UI",
        "retention_rules": [
            "frame pertama harus 'screenshot-able'",
            "irama cepat, cut tiap 2-3 detik",
            "loop-out mulus untuk menambah plays",
        ],
        "title_limit": 125,
        "hashtag_style": "3-5 tag campuran besar & niche",
    },
    "tiktok": {
        "label": "TikTok",
        "aspect_ratio": "9:16",
        "sweet_duration_sec": [21, 60],
        "max_duration_sec": 600,
        "hook_window_sec": 1,
        "caption_style": "caption per frasa, gaya native, boleh teks bergerak",
        "safe_zone": "kanan & bawah 20% tertutup UI",
        "retention_rules": [
            "hook harus selesai sebelum detik ke-1",
            "perubahan visual/kamera tiap 2-4 detik",
            "teks pertanyaan di awal untuk memancing komentar",
        ],
        "title_limit": 150,
        "hashtag_style": "3-4 tag tren + 1 tag niche",
    },
}

PLATFORM_ALIASES = {
    "yt_shorts": "youtube_shorts", "shorts": "youtube_shorts", "youtube-shorts": "youtube_shorts",
    "yt_long": "youtube_long", "long": "youtube_long", "youtube": "youtube_long",
    "fb": "facebook_reels", "facebook": "facebook_reels", "fb_reels": "facebook_reels",
    "ig": "instagram_reels", "instagram": "instagram_reels", "ig_reels": "instagram_reels",
    "tt": "tiktok", "tik_tok": "tiktok",
}


def normalize_platform(name: str) -> str:
    key = (name or "").strip().lower().replace(" ", "_")
    key = PLATFORM_ALIASES.get(key, key)
    return key if key in PLATFORM_PROFILES else ""


def platform_profile(name: str) -> Dict[str, Any]:
    key = normalize_platform(name)
    if not key:
        return {"status": "error", "message": f"Platform '{name}' tidak dikenali. Pilihan: {list(PLATFORM_PROFILES)}"}
    prof = dict(PLATFORM_PROFILES[key])
    prof["status"] = "ok"
    prof["platform"] = key
    return prof


def score_cliche_risk(text: str) -> Dict[str, Any]:
    """
    Skor risiko klise 0-100 berdasarkan sinyal linguistik. Ini PARAMETER
    pembeda, bukan larangan niche: niche apa pun boleh, asal pembedanya jelas.
    """
    body = (text or "").strip()
    low = body.lower()
    if not low:
        return {"status": "warn", "score": 0, "verdict": "unknown",
                "cliche_signals": [], "creative_signals": [], "message": "Teks kosong."}
    cliche_hits = [m for m in _CLICHE_MARKERS if m in low]
    creative_hits = [m for m in _CREATIVE_MARKERS if m in low]
    sentences = [s for s in re.split(r"[.!?\n]+", body) if s.strip()]
    avg_len = (sum(len(s.split()) for s in sentences) / len(sentences)) if sentences else 0
    concrete = len(re.findall(r"\b\d+([.,]\d+)?\b", body))
    score = 0
    score += min(60, len(cliche_hits) * 20)
    score -= min(30, len(creative_hits) * 10)
    if avg_len > 22:
        score += 15
    elif avg_len < 12 and sentences:
        score -= 5
    if concrete == 0:
        score += 15
    elif concrete >= 3:
        score -= 10
    score = max(0, min(100, score))
    verdict = "kreatif" if score < 35 else ("campuran" if score < 50 else "klise")
    return {
        "status": "ok",
        "score": score,
        "verdict": verdict,
        "avg_sentence_words": round(avg_len, 1),
        "concrete_numbers": concrete,
        "cliche_signals": cliche_hits,
        "creative_signals": creative_hits,
        "axes_to_fix": [a["key"] for a in DIFFERENTIATOR_AXES] if verdict == "klise" else [],
    }


def differentiator_plan(topic: str, platform: str = "", findings: Optional[Dict[str, str]] = None) -> Dict[str, Any]:
    """
    Susun rencana pembeda klise-vs-kreatif untuk topik APA PUN.
    `findings` boleh berisi jawaban per sumbu (angle, tension, ...).
    """
    findings = findings or {}
    prof = platform_profile(platform) if platform else {"status": "ok", "platform": "", "label": "-"}
    axes = []
    for axis in DIFFERENTIATOR_AXES:
        value = str(findings.get(axis["key"]) or "").strip()
        axes.append({
            "key": axis["key"],
            "label": axis["label"],
            "probe": axis["probe"],
            "cliche": axis["cliche"],
            "creative": axis["creative"],
            "decision": value,
            "decided": bool(value),
        })
    undecided = [a["key"] for a in axes if not a["decided"]]
    return {
        "status": "ok",
        "topic": (topic or "").strip(),
        "platform": prof.get("platform", ""),
        "platform_label": prof.get("label", "-"),
        "axes": axes,
        "undecided_axes": undecided,
        "ready": len(undecided) == 0,
        "cliche_check": score_cliche_risk(" ".join(str(v) for v in findings.values()) if findings else topic),
    }


def retention_plan(format_scale: str = "short", platform: str = "") -> Dict[str, Any]:
    scale = "long" if str(format_scale).lower() in ("long", "longform", "long-form") else "short"
    beats = [dict(b) for b in RETENTION_ARCHITECTURE[scale]]
    prof = platform_profile(platform) if platform else {"status": "error"}
    if prof.get("status") == "ok":
        beats[0]["goal"] = f"{beats[0]['goal']} (jendela hook {prof['hook_window_sec']}s di {prof['label']})"
    return {"status": "ok", "format_scale": scale, "platform": prof.get("platform", ""), "beats": beats}


def creative_brief(topic: str = "", format_scale: str = "short", platform: str = "",
                   findings: Optional[Dict[str, str]] = None) -> Dict[str, Any]:
    """
    Blok prompt siap tempel untuk agen: pembeda klise/kreatif + retensi +
    karakter platform. Tidak memblokir niche apa pun.
    """
    plan = differentiator_plan(topic, platform, findings)
    retention = retention_plan(format_scale, platform)
    prof = platform_profile(platform) if platform else None
    lines = [
        "=== JALUR PEMBEDA KLISE vs KREATIF ===",
        f"Topik: {plan['topic'] or '(belum ditentukan)'}",
    ]
    for a in plan["axes"]:
        state = a["decision"] if a["decided"] else f"BELUM DIPUTUS → {a['probe']}"
        lines.append(f"- {a['label']}: {state}")
    lines.append(f"Risiko klise: {plan['cliche_check']['score']}/100 ({plan['cliche_check']['verdict']})")
    lines.append("=== ARSITEKTUR RETENSI ({}) ===".format(retention["format_scale"]))
    for b in retention["beats"]:
        lines.append(f"- {b['beat']} [{b['window']}]: {b['goal']}")
    if prof and prof.get("status") == "ok":
        lines.append(f"=== KARAKTER PLATFORM: {prof['label']} ===")
        lines.append(f"- rasio {prof['aspect_ratio']}, durasi ideal {prof['sweet_duration_sec'][0]}-{prof['sweet_duration_sec'][1]}s, hook {prof['hook_window_sec']}s")
        lines.append(f"- caption: {prof['caption_style']}")
        lines.append(f"- safe zone: {prof['safe_zone']}")
        for rule in prof["retention_rules"]:
            lines.append(f"- {rule}")
    return {
        "status": "ok",
        "brief": "\n".join(lines),
        "differentiator": plan,
        "retention": retention,
        "platform": prof,
    }


def cross_platform_plan(platforms: List[str], topic: str = "", format_scale: str = "short") -> Dict[str, Any]:
    """Adaptasi satu master video ke beberapa platform (tanpa mengunci niche)."""
    targets, unknown = [], []
    for p in platforms or []:
        prof = platform_profile(p)
        if prof.get("status") != "ok":
            unknown.append(p)
            continue
        targets.append({
            "platform": prof["platform"],
            "label": prof["label"],
            "aspect_ratio": prof["aspect_ratio"],
            "sweet_duration_sec": prof["sweet_duration_sec"],
            "hook_window_sec": prof["hook_window_sec"],
            "caption_style": prof["caption_style"],
            "safe_zone": prof["safe_zone"],
            "title_limit": prof["title_limit"],
            "hashtag_style": prof["hashtag_style"],
            "retention_rules": prof["retention_rules"],
        })
    return {
        "status": "ok" if targets else "error",
        "topic": (topic or "").strip(),
        "format_scale": format_scale,
        "targets": targets,
        "unknown_platforms": unknown,
        "message": (f"{len(targets)} platform siap." if targets else "Tidak ada platform valid."),
    }


# ============================================================================
# 2. Multi-Platform Sourcing (riset bahan lintas platform)
# ============================================================================

def source_queries(topic: str, platforms: Optional[List[str]] = None, keywords: Optional[List[str]] = None) -> Dict[str, Any]:
    """Bangun query riset per platform dari satu topik (murni, tanpa jaringan)."""
    topic = (topic or "").strip()
    if not topic:
        return {"status": "error", "message": "Topik kosong."}
    keys = [k.strip() for k in (keywords or []) if str(k).strip()]
    base = topic if not keys else f"{topic} {' '.join(keys[:3])}"
    plats = platforms or ["youtube_shorts", "youtube_long", "tiktok", "instagram_reels", "facebook_reels"]
    queries = {}
    for p in plats:
        prof = platform_profile(p)
        if prof.get("status") != "ok":
            continue
        queries[prof["platform"]] = [
            base,
            f"{base} {prof['label']}",
            f"{base} {' '.join(prof['hashtag_style'].split()[:2])}",
        ]
    return {"status": "ok", "topic": topic, "queries": queries, "platform_count": len(queries)}


def multi_platform_source(topic: str, platforms: Optional[List[str]] = None,
                          limit: int = 5, fetcher: Optional[Callable[..., Any]] = None) -> Dict[str, Any]:
    """
    Riset bahan lintas platform. `fetcher(query, platform, limit)` disuntikkan
    (mis. engine.media_fetcher.search). Tanpa fetcher → status jujur
    "requires_fetcher", bukan hasil karangan.
    """
    plan = source_queries(topic, platforms)
    if plan.get("status") != "ok":
        return plan
    if fetcher is None:
        return {
            "status": "requires_fetcher",
            "topic": plan["topic"],
            "queries": plan["queries"],
            "message": "Query riset siap; belum ada fetcher nyata yang dijalankan (tidak ada klaim hasil).",
            "results": {},
        }
    results, errors = {}, []
    for plat, queries in plan["queries"].items():
        items: List[Any] = []
        for q in queries[:2]:
            try:
                found = fetcher(q, plat, limit) or []
                if isinstance(found, dict):
                    found = found.get("items") or found.get("results") or []
                items.extend(list(found))
            except Exception as exc:
                errors.append(f"{plat}:{exc}")
        seen, unique = set(), []
        for it in items:
            key = (str(it.get("url") or it.get("path") or it.get("title") or "")).strip().lower()
            if key and key in seen:
                continue
            if key:
                seen.add(key)
            unique.append(it)
        results[plat] = unique[:limit]
    return {
        "status": "ok",
        "topic": plan["topic"],
        "queries": plan["queries"],
        "results": results,
        "total": sum(len(v) for v in results.values()),
        "errors": errors,
    }


# ============================================================================
# 3. Konfirmasi Konten Sensitif (kartu → eksekusi penuh bila disetujui)
# ============================================================================

SENSITIVE_CATEGORIES: Dict[str, List[str]] = {
    "kekerasan": ["darah", "pembunuhan", "kekerasan", "senjata", "perang", "bunuh"],
    "kesehatan_medis": ["diagnosis", "obat", "dosis", "resep dokter", "penyakit", "terapi"],
    "keuangan": ["investasi", "saham", "crypto", "pinjaman", "jaminan keuntungan", "profit pasti"],
    "politik_sosial": ["pemilu", "presiden", "partai", "agama", "suku", "ras"],
    "hak_cipta": ["klaim musik", "copyright", "lagu milik", "footage berlisensi"],
    "privasi": ["data pribadi", "nomor telepon", "alamat rumah", "wajah anak"],
}


def _store_path(name: str) -> str:
    base = get_cache_dir()
    try:
        os.makedirs(base, exist_ok=True)
    except Exception:
        base = get_root_dir()
    return os.path.join(base, name)


def _load_json(path: str, default: Any) -> Any:
    if not os.path.exists(path):
        return default
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        return data if isinstance(data, type(default)) else default
    except Exception:
        return default


def _save_json(path: str, data: Any) -> bool:
    tmp = path + ".tmp"
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, ensure_ascii=False)
        os.replace(tmp, path)
        return True
    except Exception:
        return False


def detect_sensitive(text: str) -> Dict[str, Any]:
    low = (text or "").lower()
    hits = []
    for cat, words in SENSITIVE_CATEGORIES.items():
        matched = [w for w in words if w in low]
        if matched:
            hits.append({"category": cat, "matched": matched})
    return {
        "status": "ok",
        "sensitive": bool(hits),
        "hits": hits,
        "categories": [h["category"] for h in hits],
        "requires_confirmation": bool(hits),
    }


def create_sensitive_confirmation(text: str, workspace: str = "", project: str = "",
                                  action: str = "") -> Dict[str, Any]:
    """
    Buat kartu konfirmasi konten sensitif (event untuk UI).
    Bila tidak sensitif → langsung boleh jalan tanpa kartu.
    """
    scan = detect_sensitive(text)
    if not scan["sensitive"]:
        return {
            "status": "ok",
            "requires_confirmation": False,
            "allowed": True,
            "allow_full_execution": True,
            "scan": scan,
        }
    token = f"sens_{int(time.time() * 1000)}_{secrets.token_hex(3)}"
    store_path = _store_path("sensitive_confirmations.json")
    store = _load_json(store_path, {})
    record = {
        "token": token,
        "workspace": workspace,
        "project": project,
        "action": action,
        "categories": scan["categories"],
        "matched": [m for h in scan["hits"] for m in h["matched"]],
        "approved": None,
        "created_at": datetime.now().isoformat(),
    }
    store[token] = record
    saved = _save_json(store_path, store)
    return {
        "status": "ok" if saved else "error",
        "requires_confirmation": True,
        "allowed": False,
        "allow_full_execution": False,
        "token": token,
        "scan": scan,
        "card": {
            "type": "sensitive_confirmation",
            "token": token,
            "title": "Konten sensitif terdeteksi",
            "categories": scan["categories"],
            "matched": record["matched"],
            "approve_label": "Setujui & jalankan penuh",
            "reject_label": "Batalkan",
            "message": "Produksi penuh (termasuk render/publish) hanya berjalan setelah disetujui.",
        },
        "message": "Tunggu persetujuan user sebelum eksekusi penuh." if saved else "Gagal menyimpan kartu konfirmasi.",
    }


def resolve_sensitive_confirmation(token: str, approved: bool) -> Dict[str, Any]:
    store_path = _store_path("sensitive_confirmations.json")
    store = _load_json(store_path, {})
    record = store.get(str(token or "").strip())
    if not record:
        return {"status": "error", "message": f"Token konfirmasi '{token}' tidak ditemukan."}
    record["approved"] = bool(approved)
    record["resolved_at"] = datetime.now().isoformat()
    store[token] = record
    _save_json(store_path, store)
    return {
        "status": "ok",
        "token": token,
        "approved": bool(approved),
        "allowed": bool(approved),
        "allow_full_execution": bool(approved),
        "message": "Disetujui: eksekusi penuh diizinkan." if approved else "Ditolak: eksekusi dihentikan.",
    }


def sensitive_gate(token: str) -> Dict[str, Any]:
    """Cek apakah aksi sensitif bertoken boleh lanjut ke eksekusi penuh."""
    record = _load_json(_store_path("sensitive_confirmations.json"), {}).get(str(token or "").strip())
    if not record:
        return {"status": "error", "allowed": False, "allow_full_execution": False,
                "message": "Token konfirmasi tidak ditemukan."}
    approved = record.get("approved")
    if approved is None:
        return {"status": "pending", "allowed": False, "allow_full_execution": False,
                "message": "Menunggu persetujuan user."}
    return {
        "status": "ok",
        "allowed": bool(approved),
        "allow_full_execution": bool(approved),
        "message": "Disetujui." if approved else "Ditolak.",
    }


# ============================================================================
# 4. Auto-Install Skill / MCP dengan validasi nyata (tanpa klaim palsu)
# ============================================================================

def install_skill_verified(source: str, installer: Optional[Callable[[str], Any]] = None,
                           lister: Optional[Callable[[], Any]] = None) -> Dict[str, Any]:
    """
    Pasang skill lalu VERIFIKASI keberadaannya. Status "ok" hanya jika skill
    benar-benar muncul di daftar setelah install.
    """
    src = (source or "").strip()
    if not src:
        return {"status": "error", "verified": False, "message": "Sumber skill kosong."}
    if installer is None or lister is None:
        return {"status": "requires_installer", "verified": False,
                "message": "Installer/lister belum disuntikkan; tidak ada klaim instalasi."}
    try:
        installer(src)
    except Exception as exc:
        return {"status": "error", "verified": False, "message": f"Install gagal: {exc}"}
    try:
        listed = lister() or []
    except Exception as exc:
        return {"status": "error", "verified": False, "message": f"Verifikasi gagal: {exc}"}
    if isinstance(listed, dict):
        listed = listed.get("skills") or listed.get("items") or []
    names = set()
    for item in listed:
        if isinstance(item, str):
            names.add(item.lower())
        elif isinstance(item, dict):
            for key in ("slug", "name", "id", "path"):
                if item.get(key):
                    names.add(str(item[key]).lower())
    stem = os.path.splitext(os.path.basename(src))[0].lower()
    found = any(stem and (stem in n or n.endswith(stem)) for n in names if n)
    return {
        "status": "ok" if found else "unverified",
        "verified": found,
        "source": src,
        "installed_count": len(names),
        "message": "Skill terpasang & terverifikasi." if found else
                   "Installer selesai tapi skill tidak ditemukan di daftar — dianggap BELUM terpasang.",
    }


def install_mcp_verified(name: str, url: str, headers_json: str = "{}",
                         saver: Optional[Callable[..., Any]] = None,
                         lister: Optional[Callable[[], Any]] = None) -> Dict[str, Any]:
    """Daftarkan MCP server lalu verifikasi entri tersimpan (bukan asumsi)."""
    nm = (name or "").strip()
    if not nm or not (url or "").strip():
        return {"status": "error", "verified": False, "message": "Nama/URL MCP kosong."}
    if saver is None or lister is None:
        return {"status": "requires_installer", "verified": False,
                "message": "Saver/lister belum disuntikkan; tidak ada klaim instalasi."}
    try:
        saver(nm, url, headers_json)
    except Exception as exc:
        return {"status": "error", "verified": False, "message": f"Simpan MCP gagal: {exc}"}
    try:
        listed = lister() or []
    except Exception as exc:
        return {"status": "error", "verified": False, "message": f"Verifikasi gagal: {exc}"}
    if isinstance(listed, dict):
        listed = listed.get("mcp") or listed.get("servers") or listed.get("items") or []
    found = False
    for item in listed:
        if isinstance(item, dict) and str(item.get("name") or item.get("id") or "").lower() == nm.lower():
            found = True
            break
        if isinstance(item, str) and item.lower() == nm.lower():
            found = True
            break
    return {
        "status": "ok" if found else "unverified",
        "verified": found,
        "name": nm,
        "message": "MCP terdaftar & terverifikasi." if found else
                   "MCP tidak ditemukan setelah disimpan — dianggap BELUM terdaftar.",
    }


def auto_install(payload: Dict[str, Any]) -> Dict[str, Any]:
    """
    Handler tunggal Auto-Install: {"skills": [...], "mcp": [{"name","url","headers"}]}.
    Semua hasil diverifikasi via engine.bridge (install asli, bukan tiruan).
    """
    skills = payload.get("skills") or []
    mcp_servers = payload.get("mcp") or payload.get("mcp_servers") or []
    try:
        from engine import bridge
        skill_installer = bridge.install_skill
        skill_lister = bridge.list_skills
        mcp_saver = bridge.save_mcp_server
        mcp_lister = bridge.list_mcp_servers
    except Exception as exc:  # pragma: no cover - jalur darurat
        return {"status": "error", "message": f"Bridge tidak tersedia: {exc}", "results": []}
    results = []
    for src in skills:
        results.append({"kind": "skill", "target": src,
                        **install_skill_verified(src, skill_installer, skill_lister)})
    for entry in mcp_servers:
        if isinstance(entry, str):
            entry = {"name": entry, "url": ""}
        results.append({"kind": "mcp", "target": entry.get("name", ""),
                        **install_mcp_verified(entry.get("name", ""), entry.get("url", ""),
                                               entry.get("headers", "{}"), mcp_saver, mcp_lister)})
    if not results:
        return {"status": "error", "message": "Tidak ada skill/MCP yang diminta.", "results": []}
    ok_count = sum(1 for r in results if r.get("verified"))
    return {
        "status": "ok" if ok_count == len(results) else "partial",
        "requested": len(results),
        "verified": ok_count,
        "results": results,
        "message": f"{ok_count}/{len(results)} terpasang & terverifikasi.",
    }


# ============================================================================
# 5. Kontrol STOP + Status Runtime Jujur
# ============================================================================

class StopRequested(RuntimeError):
    """Dilempar saat user menekan Stop; ditangkap pemanggil sebagai pembatalan bersih."""


def _stop_path() -> str:
    return _store_path("stop_flags.json")


def request_stop(scope: str = "default", reason: str = "user_stop") -> Dict[str, Any]:
    path = _stop_path()
    flags = _load_json(path, {})
    key = (scope or "default").strip() or "default"
    flags[key] = {"stopped": True, "reason": reason, "at": datetime.now().isoformat(),
                  "nonce": secrets.token_hex(4)}
    saved = _save_json(path, flags)
    return {"status": "ok" if saved else "error", "scope": key, "stopped": True,
            "message": "Permintaan Stop dicatat." if saved else "Gagal menulis flag Stop."}


def clear_stop(scope: str = "default") -> Dict[str, Any]:
    path = _stop_path()
    flags = _load_json(path, {})
    key = (scope or "default").strip() or "default"
    removed = flags.pop(key, None) is not None
    _save_json(path, flags)
    return {"status": "ok", "scope": key, "cleared": removed}


def is_stopped(scope: str = "default") -> bool:
    flags = _load_json(_stop_path(), {})
    key = (scope or "default").strip() or "default"
    return bool((flags.get(key) or {}).get("stopped"))


def stop_status(scope: str = "default") -> Dict[str, Any]:
    key = (scope or "default").strip() or "default"
    flags = _load_json(_stop_path(), {})
    rec = flags.get(key) or {}
    return {"status": "ok", "scope": key, "stopped": bool(rec.get("stopped")),
            "reason": rec.get("reason"), "at": rec.get("at")}


def checkpoint(scope: str = "default") -> None:
    """Dipanggil agen di antara langkah; raise StopRequested bila user menekan Stop."""
    if is_stopped(scope):
        clear_stop(scope)
        raise StopRequested(f"Proses dihentikan user (scope={scope}).")


def _cli_binary_fallback(name: str) -> str:
    """Cari biner CLI di PREFIX runtime Android bila tidak ada di PATH."""
    prefix = os.environ.get("PREFIX") or os.environ.get("TERMUX_PREFIX") or ""
    candidates = []
    if prefix:
        candidates.append(os.path.join(prefix, "bin", name))
    candidates.append(os.path.join(get_root_dir(), "bin", name))
    for path in candidates:
        try:
            if os.path.isfile(path) and os.access(path, os.X_OK):
                return path
        except Exception:
            continue
    return ""


def verify_runtime(probe_network: bool = False, hosts: Optional[List[Tuple[str, int]]] = None,
                   timeout: float = 2.0) -> Dict[str, Any]:
    """
    Status Runtime/Agen/CLI yang JUJUR: biner dicek nyata, login dicek dari
    marker file, koneksi hanya diklaim bila benar-benar diuji.
    """
    binaries = {}
    for name in ("python3", "ffmpeg", "ffprobe", "node", "antigravity"):
        path = shutil.which(name) or _cli_binary_fallback(name)
        binaries[name] = {"available": bool(path), "path": path or ""}

    # Provider CLI: hanya diklaim tersedia bila biner-nya benar-benar ditemukan.
    provider_cli = {}
    for name in ("antigravity", "claude", "gemini", "codex"):
        found = shutil.which(name) or _cli_binary_fallback(name)
        provider_cli[name] = {"available": bool(found), "path": found or ""}

    login = {"authenticated": False, "checked": False, "marker": ""}
    try:
        from engine.bridge import get_auth_marker_path  # type: ignore
        marker = get_auth_marker_path()
    except Exception:
        marker = ""
        candidate = os.path.join(get_root_dir(), ".cache", "auth.json")
        if os.path.exists(candidate):
            marker = candidate
    if marker:
        login = {"authenticated": os.path.exists(marker), "checked": True, "marker": marker}

    network = {}
    if probe_network:
        for host, port in (hosts or [("generativelanguage.googleapis.com", 443)]):
            try:
                with socket.create_connection((host, port), timeout=timeout):
                    network[host] = {"reachable": True, "checked": True}
            except Exception as exc:
                network[host] = {"reachable": False, "checked": True, "error": str(exc)}
    else:
        network = {"checked": False, "note": "Koneksi tidak diuji (probe_network=False)."}

    cli_ok = binaries["python3"]["available"]
    agent_ok = cli_ok and binaries["antigravity"]["available"]
    return {
        "status": "ok",
        "binaries": binaries,
        "provider_cli": provider_cli,
        "login": login,
        "network": network,
        "runtime_ready": cli_ok,
        "agent_ready": agent_ok,
        "cli_ready": cli_ok,
        "honest": True,
    }


# ============================================================================
# CLI kecil untuk pengujian manual / dipanggil bridge
# ============================================================================

def cli_main(argv: Optional[List[str]] = None) -> int:
    import argparse
    parser = argparse.ArgumentParser(prog="creative_framework.py", description="ContentStudio Creative Framework V3.7")
    sub = parser.add_subparsers(dest="cmd")

    p_brief = sub.add_parser("brief")
    p_brief.add_argument("--topic", default="")
    p_brief.add_argument("--format-scale", default="short")
    p_brief.add_argument("--platform", default="")

    p_plat = sub.add_parser("platform")
    p_plat.add_argument("--platform", default="")

    p_plan = sub.add_parser("cross-platform")
    p_plan.add_argument("--platforms", default="")
    p_plan.add_argument("--topic", default="")

    p_src = sub.add_parser("sourcing")
    p_src.add_argument("--topic", required=True)
    p_src.add_argument("--platforms", default="")

    p_cliche = sub.add_parser("cliche")
    p_cliche.add_argument("--text", required=True)

    p_sens = sub.add_parser("sensitive-check")
    p_sens.add_argument("--text", required=True)

    p_sens_res = sub.add_parser("sensitive-resolve")
    p_sens_res.add_argument("--token", required=True)
    p_sens_res.add_argument("--approve", action="store_true")

    p_stop = sub.add_parser("stop")
    p_stop.add_argument("--scope", default="default")

    p_clear = sub.add_parser("resume")
    p_clear.add_argument("--scope", default="default")

    p_runtime = sub.add_parser("runtime")
    p_runtime.add_argument("--probe-network", action="store_true")

    args = parser.parse_args(argv if argv is not None else sys.argv[1:])
    if not args.cmd:
        parser.print_help()
        return 1
    if args.cmd == "brief":
        out = creative_brief(args.topic, args.format_scale, args.platform)
    elif args.cmd == "platform":
        out = platform_profile(args.platform)
    elif args.cmd == "cross-platform":
        plats = [p.strip() for p in args.platforms.split(",") if p.strip()]
        out = cross_platform_plan(plats, args.topic)
    elif args.cmd == "sourcing":
        plats = [p.strip() for p in args.platforms.split(",") if p.strip()] or None
        out = source_queries(args.topic, plats)
    elif args.cmd == "cliche":
        out = score_cliche_risk(args.text)
    elif args.cmd == "sensitive-check":
        out = create_sensitive_confirmation(args.text)
    elif args.cmd == "sensitive-resolve":
        out = resolve_sensitive_confirmation(args.token, args.approve)
    elif args.cmd == "stop":
        out = request_stop(args.scope)
    elif args.cmd == "resume":
        out = clear_stop(args.scope)
    else:
        out = verify_runtime(args.probe_network)
    print(json.dumps(out, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(cli_main())
