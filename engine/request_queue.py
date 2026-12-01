#!/usr/bin/env python3
"""Antrean tunda persisten untuk permintaan yang belum bisa dikirim.

Bila tidak ada provider siap, permintaan tidak dibuang: disimpan di
`config/queue.json` (tulis atomik) dan dilanjutkan otomatis saat waktunya tiba.
Selama menunggu TIDAK ada panggilan ke provider mana pun; saat waktunya tiba
hanya SATU panggilan dikirim ke provider yang pulih.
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
import uuid
from datetime import datetime
from typing import Any, Dict, List, Optional

from engine import model_policy
from engine.runtime import get_root_dir

QUEUE_REL_PATH = os.path.join("config", "queue.json")

WAITING = "waiting"
RUNNING = "running"
DONE = "done"
FAILED = "failed"
CANCELLED = "cancelled"


def queue_path() -> str:
    return os.path.join(get_root_dir(), QUEUE_REL_PATH)


def _now() -> float:
    return time.time()


def load_queue() -> Dict[str, Any]:
    path = queue_path()
    data: Any = {}
    if os.path.exists(path):
        try:
            with open(path, "r", encoding="utf-8") as handle:
                data = json.load(handle)
        except Exception:
            data = {}
    items = data.get("items") if isinstance(data, dict) else []
    return {"version": 1, "items": [i for i in items or [] if isinstance(i, dict)]}


def save_queue(queue: Dict[str, Any]) -> bool:
    try:
        os.makedirs(os.path.dirname(queue_path()), exist_ok=True)
        tmp = queue_path() + ".tmp"
        with open(tmp, "w", encoding="utf-8") as handle:
            json.dump(queue, handle, indent=2, ensure_ascii=False)
        os.replace(tmp, queue_path())
        return True
    except Exception:
        return False


def inline_message(provider: str, wait_seconds: int) -> str:
    """Status inline di chat; tanpa dialog."""
    policy = model_policy.queue_policy()
    name = provider or "provider"
    wait = max(0, int(wait_seconds))
    if wait <= int(policy["short_wait_seconds"]):
        return f"Menunggu {name}, lanjut otomatis ±{max(1, wait)} dtk"
    target = datetime.fromtimestamp(_now() + wait)
    return f"Menunggu reset ±{target.strftime('%H.%M')}, dilanjutkan otomatis"


def enqueue(prompt: str, workspace: str = "", session_id: str = "",
            task_type: str = "fast_chat", provider: str = "", model: str = "",
            wait_seconds: int = 0, attachments: Optional[List[str]] = None,
            expire_seconds: int = 0) -> Dict[str, Any]:
    prompt = str(prompt or "").strip()
    if not prompt:
        return {}
    queue = load_queue()
    for item in queue["items"]:
        if (item.get("status") == WAITING and item.get("prompt") == prompt
                and item.get("workspace") == workspace
                and item.get("session_id") == session_id):
            return item  # jangan gandakan permintaan yang sama
    item = {
        "id": f"q_{uuid.uuid4().hex[:12]}",
        "created_at": _now(),
        "wait_until": _now() + max(0, int(wait_seconds)),
        "status": WAITING,
        "provider": provider,
        "model": model,
        "prompt": prompt,
        "workspace": workspace,
        "session_id": session_id,
        "task_type": task_type,
        "attachments": list(attachments or []),
        "attempts": 0,
        "message": inline_message(provider, wait_seconds),
        # Batas tunggu: hitung mundur yang habis tanpa perubahan kondisi
        # berhenti sebagai galat jelas, bukan menunggu selamanya.
        "expires_at": _now() + max(0, int(wait_seconds)) + int(expire_seconds or 0)
        if int(wait_seconds) > 0 else 0,
        "reply": "",
        "error": "",
    }
    queue["items"].append(item)
    save_queue(queue)
    return item


def list_items(statuses: Optional[List[str]] = None) -> List[Dict[str, Any]]:
    items = load_queue()["items"]
    if not statuses:
        return items
    wanted = {str(s).lower() for s in statuses}
    return [i for i in items if str(i.get("status") or "").lower() in wanted]


def expire_overdue(now: Optional[float] = None) -> int:
    """Tandai item yang batas tunggunya lewat sebagai gagal (dengan sebab)."""
    current = now if now is not None else _now()
    queue = load_queue()
    changed = 0
    for item in queue["items"]:
        if item.get("status") != WAITING:
            continue
        expires_at = float(item.get("expires_at") or 0)
        if expires_at and expires_at <= current:
            item["status"] = FAILED
            item["error"] = str(item.get("error") or
                                "Batas tunggu habis dan kondisi belum berubah. Coba lagi.")
            item["finished_at"] = current
            changed += 1
    if changed:
        save_queue(queue)
    return changed


def current_status() -> Dict[str, Any]:
    expire_overdue()
    waiting = list_items([WAITING])
    running = list_items([RUNNING])
    message = ""
    if waiting:
        first = waiting[0]
        remaining = max(0, int(float(first.get("wait_until") or 0) - _now()))
        message = inline_message(str(first.get("provider") or ""), remaining)
    return {
        "waiting": len(waiting),
        "running": len(running),
        "message": message,
        "items": [{"id": i.get("id"), "provider": i.get("provider"),
                   "wait_until": i.get("wait_until"), "status": i.get("status"),
                   "message": i.get("message")} for i in waiting],
    }


def cancel(item_id: str = "") -> int:
    """Batalkan satu item atau seluruh antrean yang belum berjalan."""
    queue = load_queue()
    count = 0
    for item in queue["items"]:
        if str(item.get("status")) not in (WAITING, RUNNING):
            continue
        if item_id and item.get("id") != item_id:
            continue
        item["status"] = CANCELLED
        count += 1
    if count:
        save_queue(queue)
    return count


def due_item(now: Optional[float] = None) -> Optional[Dict[str, Any]]:
    """Item paling lama yang sudah waktunya, tanpa memanggil provider."""
    current = now if now is not None else _now()
    candidates = [i for i in list_items([WAITING])
                  if float(i.get("wait_until") or 0) <= current]
    if not candidates:
        return None
    candidates.sort(key=lambda i: float(i.get("created_at") or 0))
    return candidates[0]


def claim(item_id: str) -> Optional[Dict[str, Any]]:
    """Tandai satu item berjalan; hanya satu item per pemanggilan."""
    queue = load_queue()
    for item in queue["items"]:
        if item.get("id") == item_id and item.get("status") == WAITING:
            item["status"] = RUNNING
            item["attempts"] = int(item.get("attempts") or 0) + 1
            item["started_at"] = _now()
            save_queue(queue)
            return item
    return None


def finish(item_id: str, ok: bool, reply: str = "", error: str = "") -> bool:
    queue = load_queue()
    changed = False
    for item in queue["items"]:
        if item.get("id") != item_id:
            continue
        item["status"] = DONE if ok else FAILED
        item["reply"] = str(reply or "")[:4000]
        item["error"] = str(error or "")[:400]
        item["finished_at"] = _now()
        changed = True
    if changed:
        save_queue(queue)
    return changed


def prune(max_items: int = 50) -> None:
    """Buang riwayat selesai/gagal lama agar berkas tetap kecil."""
    queue = load_queue()
    finished = [i for i in queue["items"] if i.get("status") in (DONE, FAILED, CANCELLED)]
    pending = [i for i in queue["items"] if i.get("status") in (WAITING, RUNNING)]
    finished.sort(key=lambda i: float(i.get("created_at") or 0))
    queue["items"] = pending + finished[-max_items:]
    save_queue(queue)


def drain_once(sender: Optional[Any] = None) -> Dict[str, Any]:
    """Kirim tepat SATU panggilan untuk item yang sudah waktunya."""
    expire_overdue()
    item = due_item()
    if not item:
        return {"status": "idle", "sent": 0}
    claimed = claim(str(item.get("id")))
    if not claimed:
        return {"status": "idle", "sent": 0}
    if sender is None:
        finish(str(item.get("id")), False, error="Pengirim tidak tersedia")
        return {"status": "error", "sent": 0}
    try:
        result = sender(claimed)
    except Exception as exc:
        finish(str(item.get("id")), False, error=str(exc)[:400])
        return {"status": "error", "sent": 1, "error": str(exc)[:200]}
    reply = ""
    if isinstance(result, dict):
        reply = str(result.get("reply") or result.get("content") or "")
    finish(str(item.get("id")), True, reply=reply)
    return {"status": "ok", "sent": 1, "item": claimed.get("id"), "reply": reply[:400]}


def cli_main(argv: Optional[List[str]] = None) -> int:
    argv = argv if argv is not None else sys.argv[1:]
    if argv and argv[0] == "drain":
        from engine.llm_hub import run_agent_turn

        def _sender(item: Dict[str, Any]) -> Dict[str, Any]:
            return run_agent_turn(
                item.get("prompt") or "",
                workspace=item.get("workspace") or "",
                session_id=item.get("session_id") or None,
                provider=item.get("provider") or "auto",
                model=item.get("model") or None,
                attachments=item.get("attachments") or [],
            )

        print(json.dumps(drain_once(_sender), ensure_ascii=False))
        return 0
    if argv and argv[0] == "cancel":
        print(json.dumps({"status": "ok", "cancelled": cancel(argv[1] if len(argv) > 1 else "")},
                         ensure_ascii=False))
        return 0
    print(json.dumps(current_status(), ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(cli_main())
