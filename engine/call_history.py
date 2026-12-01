#!/usr/bin/env python3
"""Riwayat 100 panggilan model terakhir untuk diagnostik.

Menyimpan waktu, provider, model yang DILAPORKAN provider, jenis tugas, token,
status, latensi, serta alasan pindah/menunggu. Kunci API tidak pernah dicatat:
modul ini hanya menerima metadata, bukan header atau kredensial.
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
import time
from datetime import datetime
from typing import Any, Dict, List, Optional

from engine.runtime import atomic_write_json, get_root_dir, redact_secrets

HISTORY_REL_PATH = os.path.join("config", "call_history.json")
MAX_ENTRIES = 100
_HISTORY_LOCK = threading.Lock()


def history_path() -> str:
    return os.path.join(get_root_dir(), HISTORY_REL_PATH)


def load_history() -> List[Dict[str, Any]]:
    path = history_path()
    data: Any = []
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as handle:
                data = json.load(handle)
        except Exception:
            data = []
    if isinstance(data, dict):
        data = data.get("entries") or []
    return [e for e in data or [] if isinstance(e, dict)]


def _save(entries: List[Dict[str, Any]]) -> bool:
    return atomic_write_json(history_path(), entries[-MAX_ENTRIES:])


def _known_secrets() -> List[str]:
    try:
        from engine import provider_config as pc
        keys = (pc.load_config().get("keys") or {}).values()
        return [str(v) for v in keys if v]
    except Exception:
        return []


def record(provider: str, model: str = "", task_type: str = "", tokens: int = 0,
           status: str = "ok", latency_ms: int = 0, reason: str = "",
           calls: int = 1, reported_model: str = "",
           serving_provider: str = "") -> Dict[str, Any]:
    """Catat satu panggilan; hanya metadata, tanpa kunci/header."""
    secrets = _known_secrets()
    clean_reason = redact_secrets(str(reason or ""), secrets)[:200]
    clean_model = redact_secrets(str(model or ""), secrets)[:120]
    clean_reported = redact_secrets(str(reported_model or ""), secrets)[:120]
    clean_serving = redact_secrets(str(serving_provider or ""), secrets)[:60]
    entry = {
        "at": datetime.now().replace(microsecond=0).isoformat(sep=" "),
        "epoch": int(time.time()),
        "provider": str(provider or "")[:40],
        "model": clean_model,
        "task_type": str(task_type or "")[:40],
        "tokens": int(tokens or 0),
        "status": str(status or "ok")[:24],
        "latency_ms": int(latency_ms or 0),
        "reason": clean_reason,
        "calls": int(calls or 1),
        "reported_model": clean_reported,
        "serving_provider": clean_serving,
    }
    with _HISTORY_LOCK:
        entries = load_history()
        entries.append(entry)
        _save(entries)
    return entry


def recent(limit: int = MAX_ENTRIES) -> List[Dict[str, Any]]:
    """Terbaru lebih dulu."""
    entries = load_history()
    return list(reversed(entries[-max(1, min(limit, MAX_ENTRIES)):]))


def summary_text(limit: int = MAX_ENTRIES) -> str:
    rows = recent(limit)
    if not rows:
        return "Belum ada panggilan model."
    lines = [f"Riwayat {len(rows)} panggilan model terakhir:"]
    for row in rows:
        bits = [str(row.get("at") or ""), str(row.get("provider") or "-")]
        if row.get("model"):
            bits.append(str(row["model"]))
        if row.get("task_type"):
            bits.append(f"tugas={row['task_type']}")
        bits.append(f"token={row.get('tokens') or 0}")
        bits.append(f"status={row.get('status') or '-'}")
        bits.append(f"latensi={row.get('latency_ms') or 0}ms")
        if row.get("reason"):
            bits.append(f"alasan={row['reason']}")
        lines.append(" | ".join(bits))
    return "\n".join(lines)


def payload(limit: int = MAX_ENTRIES) -> Dict[str, Any]:
    return {
        "status": "ok",
        "count": len(recent(limit)),
        "entries": recent(limit),
        "summary": summary_text(limit),
    }


def cli_main(argv: Optional[List[str]] = None) -> int:
    argv = argv if argv is not None else sys.argv[1:]
    if argv and argv[0] == "summary":
        print(json.dumps({"status": "ok", "summary": summary_text()}, ensure_ascii=False))
        return 0
    print(json.dumps(payload(), ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(cli_main())
