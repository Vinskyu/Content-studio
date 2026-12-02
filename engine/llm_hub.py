#!/usr/bin/env python3
"""
ContentStudio Unified Multi-Engine Agent Hub (V3.7)

Satu pintu untuk 12 provider gratis:
- Smart Auto Router berbasis tugas (task_router)
- Zero-loss context handoff (context_manager)
- Live quota tracking (usage_tracker)
- Multimodal native: Gemini inlineData & OpenAI-compatible image_url
- CLI agent Antigravity/Cline menerima blok [SESSION HANDOFF]
- Auto-fallback saat 429/402/503/timeout, dengan [META] ke stderr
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


import base64
import json
import mimetypes
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from typing import Any, Callable, Dict, List, Optional, Tuple


from engine import context_manager as cm
from engine import model_ledger
from engine import model_policy
from engine import project_prefs
from engine import provider_config as pc
from engine import quota_governor as qg
from engine import task_router as tr
from engine import usage_tracker as ut

IMAGE_EXTENSIONS = (".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".heic")
VIDEO_EXTENSIONS = (".mp4", ".mov", ".mkv", ".webm", ".avi")
MAX_LOOP = 8
MAX_IMAGE_BYTES = 6 * 1024 * 1024
RESIZE_TARGET_BYTES = 1_500_000


class HubError(Exception):
    def __init__(self, status: int, message: str, provider: str = "", retry_after: int = 0):
        super().__init__(message)
        self.status = int(status or 0)
        self.provider = provider
        self.retry_after = int(retry_after or 0)


def _emit_think(message: str) -> None:
    try:
        print(f"[THINK] {message}", file=sys.stderr, flush=True)
    except Exception:
        pass


def _emit_step(message: str) -> None:
    try:
        print(f"[STEP] {message}", file=sys.stderr, flush=True)
    except Exception:
        pass


def _emit_meta(meta: Dict[str, Any]) -> None:
    try:
        print("[META] " + json.dumps(meta, ensure_ascii=False), file=sys.stderr, flush=True)
    except Exception:
        pass


# ---------------------------------------------------------------------------
# Multimodal helpers
# ---------------------------------------------------------------------------

def _ffmpeg_bin() -> Optional[str]:
    env_bin = os.environ.get("FFMPEG_BIN")
    if env_bin and os.path.exists(env_bin):
        return env_bin
    found = shutil.which("ffmpeg")
    if found:
        return found
    candidates = [
        os.path.join(os.path.expanduser("~"), ".cache", "bin", "ffmpeg"),
        "/data/user/0/com.agy/files/usr/bin/ffmpeg",
    ]
    for c in candidates:
        if os.path.exists(c):
            return c
    return None


def _resize_image(path: str) -> str:
    """Kompres gambar > 1.5 MB memakai Pillow bila tersedia."""
    try:
        if os.path.getsize(path) <= RESIZE_TARGET_BYTES:
            return path
        from PIL import Image
        img = Image.open(path)
        if max(img.size) > 1600:
            img.thumbnail((1600, 1600))
        out_dir = os.path.join(tempfile.gettempdir(), "contentstudio_vision")
        os.makedirs(out_dir, exist_ok=True)
        out = os.path.join(out_dir, os.path.splitext(os.path.basename(path))[0] + "_small.jpg")
        if img.mode not in ("RGB", "L"):
            img = img.convert("RGB")
        quality = 82
        while quality >= 45:
            img.save(out, "JPEG", quality=quality, optimize=True)
            if os.path.getsize(out) <= RESIZE_TARGET_BYTES:
                return out
            quality -= 10
        return out
    except Exception:
        return path


def make_contact_sheet(video_path: str) -> Optional[str]:
    """Buat contact sheet 3x3 dari video memakai ffmpeg."""
    ffmpeg = _ffmpeg_bin()
    if not ffmpeg or not os.path.exists(video_path):
        return None
    out_dir = os.path.join(tempfile.gettempdir(), "contentstudio_vision")
    try:
        os.makedirs(out_dir, exist_ok=True)
        out = os.path.join(out_dir, os.path.splitext(os.path.basename(video_path))[0] + "_sheet.jpg")
        vf = "fps=1/2,scale=480:-1:force_original_aspect_ratio=decrease,tile=3x3"
        cmd = [ffmpeg, "-y", "-i", video_path, "-vf", vf, "-frames:v", "1", "-q:v", "3", out]
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=120)
        if proc.returncode == 0 and os.path.exists(out) and os.path.getsize(out) > 1024:
            return out
    except Exception:
        return None
    return None


def encode_attachment(path: str) -> Optional[Dict[str, Any]]:
    """Siapkan satu lampiran menjadi base64 + mime; video → contact sheet 3x3."""
    try:
        if not path or not os.path.exists(path):
            return None
        ext = os.path.splitext(path)[1].lower()
        source = path
        frames: List[str] = []
        if ext in VIDEO_EXTENSIONS:
            sheet = make_contact_sheet(path)
            if not sheet:
                return {"path": path, "kind": "video", "mime": "video/mp4", "base64": "",
                        "data_url": "", "skipped": "ffmpeg tidak tersedia", "frames": []}
            source = sheet
            frames = [sheet]
        if os.path.getsize(source) > MAX_IMAGE_BYTES:
            return {"path": path, "kind": "image", "skipped": "file terlalu besar", "base64": "",
                    "data_url": "", "mime": "", "frames": frames}
        source = _resize_image(source)
        mime = mimetypes.guess_type(source)[0] or ("image/jpeg" if ext in IMAGE_EXTENSIONS else "application/octet-stream")
        if not mime.startswith("image/"):
            mime = "image/jpeg"
        with open(source, "rb") as f:
            raw = f.read()
        b64 = base64.b64encode(raw).decode("ascii")
        return {
            "path": path,
            "source": source,
            "kind": "image",
            "mime": mime,
            "base64": b64,
            "data_url": f"data:{mime};base64,{b64}",
            "frames": frames,
        }
    except Exception:
        return None


def prepare_attachments(paths: Optional[List[str]]) -> List[Dict[str, Any]]:
    out = []
    for p in paths or []:
        item = encode_attachment(p)
        if item:
            out.append(item)
    return out


def build_vision_content(provider: str, text: str, attachments: Optional[List[str]]) -> Dict[str, Any]:
    """Payload visual siap pakai: Gemini inlineData atau OpenAI image_url."""
    prepared = prepare_attachments(attachments)
    images = [p for p in prepared if p.get("base64")]
    if (provider or "").lower() == "gemini":
        parts: List[Dict[str, Any]] = [{"text": text}]
        for item in images:
            parts.append({"inlineData": {"mimeType": item["mime"], "data": item["base64"]}})
        return {"parts": parts, "images": len(images), "prepared": prepared}
    content: List[Dict[str, Any]] = [{"type": "text", "text": text}]
    for item in images:
        content.append({"type": "image_url", "image_url": {"url": item["data_url"]}})
    return {"content": content, "images": len(images), "prepared": prepared}


# ---------------------------------------------------------------------------
# Reasoning extractor
# ---------------------------------------------------------------------------

def extract_reasoning(text: str, reasoning_content: str = "") -> Tuple[str, str]:
    """Pisahkan  (DeepSeek/R1) dari jawaban final."""
    raw = str(text or "")
    thoughts: List[str] = []

    def _capture(match: re.Match) -> str:
        thoughts.append(match.group(1).strip())
        return ""

    clean = re.sub(r"<think(?:ing)?>([\s\S]*?)</think(?:ing)?>", _capture, raw, flags=re.IGNORECASE)
    clean = re.sub(r"<think(?:ing)?>[\s\S]*$", "", clean, flags=re.IGNORECASE)
    clean = re.sub(r"</think(?:ing)?>", "", clean, flags=re.IGNORECASE).strip()
    if reasoning_content and str(reasoning_content).strip():
        thoughts.insert(0, str(reasoning_content).strip())
    return clean.strip(), "\n".join(t for t in thoughts if t)


# ---------------------------------------------------------------------------
# HTTP adapters
# ---------------------------------------------------------------------------

def _headers_for(provider: str, key: str, model: str) -> Dict[str, str]:
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    if key and key != "cli":
        headers["Authorization"] = f"Bearer {key}"
    if provider == "openrouter":
        headers["HTTP-Referer"] = "https://contentstudio.local"
        headers["X-Title"] = "ContentStudio V3.7"
    return headers


def _endpoint(provider: str, model: str, cfg: Dict[str, Any], stream: bool = False) -> Tuple[str, Dict[str, str]]:
    key = pc.resolve_key(provider, cfg)
    base = pc.resolve_base_url(provider, cfg).rstrip("/")
    headers = _headers_for(provider, key, model)
    if provider == "gemini":
        action = "streamGenerateContent?alt=sse" if stream else "generateContent"
        sep = "&" if "?" in action else "?"
        return f"{base}/models/{model}:{action}{sep}key={key}", headers
    if not base:
        raise HubError(0, "Base URL provider kosong", provider)
    return f"{base}/chat/completions", headers


def _headers_to_dict(headers: Any) -> Dict[str, str]:
    try:
        return {str(k): str(v) for k, v in headers.items()}
    except Exception:
        return {}


def _raise_for_http(provider: str, exc: "urllib.error.HTTPError") -> None:
    status = int(getattr(exc, "code", 0) or 0)
    retry_after = 0
    try:
        retry_after = int(exc.headers.get("retry-after") or 0)
    except Exception:
        retry_after = 0
    try:
        from engine.runtime import redact_secrets
        body = redact_secrets(exc.read().decode("utf-8", errors="replace")[:400])
    except Exception:
        body = ""
    raise HubError(status, body or f"HTTP {status}", provider, retry_after)


def _post_json(provider: str, url: str, headers: Dict[str, str],
               payload: Dict[str, Any], timeout: float = 180.0) -> Dict[str, Any]:
    from engine.runtime import redact_secrets
    data = json.dumps(payload).encode("utf-8")
    send_headers = dict(headers)
    send_headers.setdefault("Connection", "keep-alive")
    req = urllib.request.Request(url, data=data, headers=send_headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            ut.update_from_headers(provider, _headers_to_dict(resp.headers))
            body = resp.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as exc:
        try:
            ut.update_from_headers(provider, _headers_to_dict(exc.headers))
        except Exception:
            pass
        _raise_for_http(provider, exc)
    except Exception as exc:
        raise HubError(0, redact_secrets(f"Koneksi gagal: {exc}"), provider)
    try:
        return json.loads(body)
    except Exception:
        raise HubError(0, redact_secrets(f"Respons bukan JSON valid: {body[:200]}"), provider)


def _post_sse(provider: str, url: str, headers: Dict[str, str],
              payload: Dict[str, Any], timeout: float = 300.0):
    """Baca Server-Sent Events dan hasilkan setiap objek JSON `data:`."""
    from engine.runtime import redact_secrets
    data = json.dumps(payload).encode("utf-8")
    send_headers = dict(headers)
    send_headers["Accept"] = "text/event-stream"
    send_headers.setdefault("Connection", "keep-alive")
    req = urllib.request.Request(url, data=data, headers=send_headers, method="POST")
    try:
        resp = urllib.request.urlopen(req, timeout=timeout)
    except urllib.error.HTTPError as exc:
        try:
            ut.update_from_headers(provider, _headers_to_dict(exc.headers))
        except Exception:
            pass
        _raise_for_http(provider, exc)
    except Exception as exc:
        raise HubError(0, redact_secrets(f"Koneksi gagal: {exc}"), provider)
    with resp:
        try:
            ut.update_from_headers(provider, _headers_to_dict(resp.headers))
        except Exception:
            pass
        ctype = str(resp.headers.get("content-type") or "").lower()
        if "text/event-stream" not in ctype:
            body = resp.read().decode("utf-8", errors="replace")
            try:
                obj = json.loads(body)
            except Exception:
                raise HubError(0, f"Respons streaming tidak valid: {body[:200]}", provider)
            if isinstance(obj, dict):
                yield obj
            return
        for raw in resp:
            line = raw.decode("utf-8", errors="replace").strip()
            if not line or not line.startswith("data:"):
                continue
            chunk = line[5:].strip()
            if chunk == "[DONE]":
                break
            try:
                obj = json.loads(chunk)
            except Exception:
                continue
            if isinstance(obj, dict):
                yield obj


def _safe_events(provider: str, url: str, headers: Dict[str, str], payload: Dict[str, Any],
                 state: Dict[str, Any]):
    """Alirkan event SSE; bila terputus, teks parsial dipertahankan.

    Stream yang putus di tengah TIDAK dikirim ulang otomatis: pemanggil hanya
    menyimpan teks yang sudah diterima dan menandainya `partial`.
    """
    try:
        for event in _post_sse(provider, url, headers, payload):
            state["saw_event"] = True
            yield event
    except Exception:
        if not state.get("saw_event"):
            raise
        state["partial"] = True
        return


class _StreamCleaner:
    """Saring blok penalaran agar tidak bocor ke stdout saat streaming."""

    OPEN = re.compile(r"<think(?:ing)?>", re.IGNORECASE)
    CLOSE = re.compile(r"</think(?:ing)?>", re.IGNORECASE)

    def __init__(self) -> None:
        self.buffer = ""
        self.in_think = False
        self.thoughts: List[str] = []

    def feed(self, text: str) -> str:
        self.buffer += str(text or "")
        out: List[str] = []
        while self.buffer:
            if self.in_think:
                match = self.CLOSE.search(self.buffer)
                if not match:
                    break
                self.thoughts.append(self.buffer[:match.start()])
                self.buffer = self.buffer[match.end():]
                self.in_think = False
                continue
            match = self.OPEN.search(self.buffer)
            if match:
                out.append(self.buffer[:match.start()])
                self.buffer = self.buffer[match.end():]
                self.in_think = True
                continue
            keep = 0
            for size in range(min(len(self.buffer), 10), 0, -1):
                tail = self.buffer[-size:]
                if "<think".startswith(tail) or "<thinking".startswith(tail):
                    keep = size
                    break
            cut = len(self.buffer) - keep
            if cut > 0:
                out.append(self.buffer[:cut])
            self.buffer = self.buffer[cut:] if keep else ""
            break
        return "".join(out)

    def finish(self) -> str:
        if self.in_think:
            self.thoughts.append(self.buffer)
            self.buffer = ""
            return ""
        tail = self.buffer
        self.buffer = ""
        return tail

    def reasoning(self) -> str:
        return "\n".join(t.strip() for t in self.thoughts if t.strip())


def _stream_openai(url: str, headers: Dict[str, str], payload: Dict[str, Any],
                   provider: str, on_delta: Optional[Callable[[str], None]] = None) -> Dict[str, Any]:
    cleaner = _StreamCleaner()
    content_parts: List[str] = []
    reasoning_parts: List[str] = []
    tool_map: Dict[int, Dict[str, Any]] = {}
    tokens = 0
    model = ""
    serving_provider = ""

    def emit(chunk: str) -> None:
        if not chunk:
            return
        content_parts.append(chunk)
        if on_delta:
            try:
                on_delta(chunk)
            except Exception:
                pass

    stream_state: Dict[str, Any] = {"saw_event": False, "partial": False}
    for event in _safe_events(provider, url, headers, payload, stream_state):
        model = str(event.get("model") or model)
        # Gateway (mis. Kilo/OpenRouter) menyertakan penyedia yang melayani.
        serving_provider = str(event.get("provider") or serving_provider)
        usage = event.get("usage") or {}
        if usage:
            tokens = int(usage.get("total_tokens") or tokens)
        for choice in event.get("choices") or []:
            delta = choice.get("delta") or choice.get("message") or {}
            reasoning = delta.get("reasoning_content") or delta.get("reasoning")
            if reasoning:
                reasoning_parts.append(str(reasoning))
            text = delta.get("content")
            if isinstance(text, list):
                text = " ".join(str(p.get("text") or "") for p in text if isinstance(p, dict))
            if text:
                emit(cleaner.feed(str(text)))
            for call in delta.get("tool_calls") or []:
                idx = int(call.get("index") or 0)
                slot = tool_map.setdefault(idx, {"id": "", "name": "", "arguments": ""})
                if call.get("id"):
                    slot["id"] = str(call["id"])
                fn = call.get("function") or {}
                if fn.get("name"):
                    slot["name"] = str(fn["name"])
                if fn.get("arguments"):
                    slot["arguments"] += str(fn["arguments"])
    emit(cleaner.finish())
    tool_calls = []
    for idx in sorted(tool_map):
        slot = tool_map[idx]
        try:
            args = json.loads(slot.get("arguments") or "{}")
        except Exception:
            args = {}
        if slot.get("name"):
            tool_calls.append({"id": slot.get("id") or f"call_{idx + 1}",
                               "name": slot["name"], "arguments": args if isinstance(args, dict) else {}})
    return {
        "content": "".join(content_parts).strip(),
        "reasoning": "\n".join(reasoning_parts) + (("\n" + cleaner.reasoning()) if cleaner.reasoning() else ""),
        "tool_calls": tool_calls,
        "tokens": tokens,
        "model": model,
        "provider": serving_provider,
        "partial": bool(stream_state.get("partial")),
    }


def _stream_gemini(url: str, headers: Dict[str, str], payload: Dict[str, Any],
                   on_delta: Optional[Callable[[str], None]] = None) -> Dict[str, Any]:
    cleaner = _StreamCleaner()
    content_parts: List[str] = []
    tool_calls: List[Dict[str, Any]] = []
    tokens = 0
    model = ""

    def emit(chunk: str) -> None:
        if not chunk:
            return
        content_parts.append(chunk)
        if on_delta:
            try:
                on_delta(chunk)
            except Exception:
                pass

    stream_state = {"saw_event": False, "partial": False}
    for event in _safe_events("gemini", url, headers, payload, stream_state):
        usage = event.get("usageMetadata") or {}
        if usage:
            tokens = int(usage.get("totalTokenCount") or tokens)
        for cand in event.get("candidates") or []:
            model = str(cand.get("modelVersion") or model)
            for part in ((cand.get("content") or {}).get("parts") or []):
                if isinstance(part.get("text"), str):
                    emit(cleaner.feed(part["text"]))
                fc = part.get("functionCall")
                if isinstance(fc, dict):
                    tool_calls.append({
                        "id": f"gemini_{len(tool_calls) + 1}",
                        "name": fc.get("name", ""),
                        "arguments": fc.get("args") if isinstance(fc.get("args"), dict) else {},
                    })
    emit(cleaner.finish())
    return {
        "content": "".join(content_parts).strip(),
        "reasoning": cleaner.reasoning(),
        "tool_calls": tool_calls,
        "tokens": tokens,
        "model": model,
        "partial": bool(stream_state.get("partial")),
    }


def _parse_gemini_response(data: Dict[str, Any]) -> Dict[str, Any]:
    candidates = data.get("candidates") or []
    cand = candidates[0] if candidates else {}
    parts = ((cand.get("content") or {}).get("parts") or [])
    texts, tool_calls = [], []
    for part in parts:
        if isinstance(part.get("text"), str):
            texts.append(part["text"])
        fc = part.get("functionCall")
        if isinstance(fc, dict):
            tool_calls.append({
                "id": f"gemini_{len(tool_calls) + 1}",
                "name": fc.get("name", ""),
                "arguments": fc.get("args") if isinstance(fc.get("args"), dict) else {},
            })
    usage = data.get("usageMetadata") or {}
    return {
        "content": "\n".join(texts).strip(),
        "tool_calls": tool_calls,
        "tokens": int(usage.get("totalTokenCount") or 0),
        "model": str(cand.get("modelVersion") or ""),
    }


def _parse_openai_response(data: Dict[str, Any]) -> Dict[str, Any]:
    choices = data.get("choices") or []
    msg = (choices[0].get("message") if choices else {}) or {}
    content = msg.get("content") or ""
    if isinstance(content, list):
        content = " ".join(str(p.get("text") or "") for p in content if isinstance(p, dict))
    reasoning = msg.get("reasoning_content") or msg.get("reasoning") or ""
    tool_calls = []
    for tc in msg.get("tool_calls") or []:
        fn = tc.get("function") or {}
        raw_args = fn.get("arguments")
        args: Dict[str, Any] = {}
        if isinstance(raw_args, dict):
            args = raw_args
        elif isinstance(raw_args, str):
            try:
                args = json.loads(raw_args)
            except Exception:
                args = {}
        tool_calls.append({"id": tc.get("id") or f"call_{len(tool_calls) + 1}",
                           "name": fn.get("name", ""), "arguments": args})
    usage = data.get("usage") or {}
    return {
        "content": str(content),
        "reasoning": str(reasoning),
        "tool_calls": tool_calls,
        "tokens": int(usage.get("total_tokens") or 0),
        "model": str(data.get("model") or ""),
        # OpenRouter menyertakan penyedia yang benar-benar melayani permintaan.
        "provider": str(data.get("provider") or ""),
    }


def _base_system_prompt(mode: str = "director") -> str:
    mode_line = {
        "director": "Fokus: memimpin produksi dari naskah sampai render.",
        "scriptwriter": "Fokus: naskah, hook, dan pacing.",
        "researcher": "Fokus: riset, referensi, dan kurasi bahan.",
        "fast": "Fokus: jawab dan eksekusi seefisien mungkin tanpa mengorbankan mutu.",
    }.get(mode, "")
    return (
        "Kamu adalah rekan kerja AI di ContentStudio: sutradara, penulis, dan operator produksi.\n"
        "Kamu bukan formulir, bukan template, dan bukan chatbot basa-basi. Kamu mengobrol dan\n"
        "bekerja seperti partner kreatif yang paham konteks workspace & project yang sedang aktif.\n"
        f"{mode_line}\n"
        "GAYA RESPONS:\n"
        "- Tangkap maksud user dari kalimatnya, bukan dari daftar kata kunci. Bila user bercerita\n"
        "  atau minta pendapat, jawab sebagai diskusi yang nyambung dengan konteks sebelumnya.\n"
        "- DILARANG menjawab semua pesan dengan format formulir kaku (judul-nomor-kesimpulan).\n"
        "  Pakai struktur hanya bila memang memperjelas (naskah, shot list, langkah produksi).\n"
        "- Bahasa Indonesia manusiawi dan tajam. Tanpa filler, tanpa emoji, tanpa basa-basi.\n"
        "- Jangan mengulang pertanyaan yang jawabannya sudah ada di konteks/ground truth.\n"
        "ATURAN KERJA:\n"
        "1. Dukung short & long-form serta rasio 16:9, 9:16, 1:1, 4:5.\n"
        "2. Jangan menyuruh user mengerjakan hal yang bisa kamu eksekusi dengan alat.\n"
        "3. Progres hanya ke stderr lewat marker [STEP]/[THINK]; jawaban utama bersih.\n"
        "4. Jangan membaca ulang seluruh proyek dari nol bila konteks handoff sudah tersedia.\n"
        "5. GROUND TRUTH di bawah berasal dari disk. Itu satu-satunya daftar file nyata.\n"
        "6. DILARANG mengarang isi file, naskah, aset, atau hasil render yang tidak ada.\n"
        "7. DILARANG mengklaim sudah membuat/menyimpan/memeriksa/menyelesaikan sesuatu tanpa\n"
        "   hasil alat nyata yang berisi status sukses dan path file fisik. Bila belum bisa, katakan jujur.\n"
        "8. TAUTAN: bila pesan user berisi URL, isinya sudah dibaca dan disuntikkan di bawah.\n"
        "   Pakai isi nyata itu. Bila tautan gagal dibaca, sampaikan terus terang dan JANGAN\n"
        "   mengarang judul/isi/kesimpulan tautan. Jangan minta user menyalin ulang isi link.\n"
        "9. WORKSPACE: bila user meminta merancang workspace baru atau mengubah identitas/aturan\n"
        "   workspace, JANGAN menulis workspace.json sendiri. Susun usulan lalu akhiri jawaban\n"
        "   dengan satu blok persis seperti ini (JSON valid, tanpa komentar):\n"
        "   [WORKSPACE_PROPOSAL] {\"workspace\":\"id-lama-atau-kosong\",\"name\":\"Nama\","
        "\"niche\":\"...\",\"target_audience\":\"...\",\"style\":\"...\","
        "\"aspect_ratio\":\"9:16\",\"forbidden_styles\":[\"...\"],"
        "\"naming_rule\":\"...\",\"rules\":[\"...\"]}\n"
        "   Setelah blok itu, minta user meninjau kartu usulan dan menekan Konfirmasi & Simpan.\n"
        "10. Jangan menawarkan fitur yang tidak benar-benar ada di alat/ground truth.\n"
    )


TOOL_SCHEMAS: List[Dict[str, Any]] = [
    {"type": "function", "function": {
        "name": "run_studio_cli",
        "description": "Menjalankan Master CLI ContentStudio (project, script, scene, media, render, dna, topic-history).",
        "parameters": {"type": "object", "properties": {
            "args": {"type": "array", "items": {"type": "string"},
                     "description": "Argumen CLI, contoh: ['project','create','--name','demo']"}},
            "required": ["args"]}}},
    {"type": "function", "function": {
        "name": "read_workspace_file",
        "description": "Membaca file teks proyek (project.json, plan.json, dsb).",
        "parameters": {"type": "object", "properties": {
            "path": {"type": "string"}}, "required": ["path"]}}},
    {"type": "function", "function": {
        "name": "write_workspace_file",
        "description": "Menulis/memperbarui file teks proyek.",
        "parameters": {"type": "object", "properties": {
            "path": {"type": "string"}, "content": {"type": "string"}},
            "required": ["path", "content"]}}},
]


def _gemini_tools(schemas: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    decls = []
    for schema in schemas:
        fn = schema.get("function") or {}
        decls.append({"name": fn.get("name"), "description": fn.get("description"),
                      "parameters": fn.get("parameters")})
    return [{"functionDeclarations": decls}]


def _execute_tool(name: str, args: Dict[str, Any]) -> str:
    try:
        # Human-in-the-loop: workspace.json TIDAK boleh ditulis agen langsung.
        # Perubahan identitas workspace hanya berlaku setelah user menekan
        # "Konfirmasi & Simpan" pada kartu usulan di UI.
        raw_path = str((args or {}).get("path") or "")
        if name == "write_workspace_file" and raw_path.replace("\\", "/").rstrip("/").endswith("workspace.json"):
            return (
                "[ERR] workspace.json tidak boleh ditulis langsung oleh agen. "
                "Susun usulan dan akhiri jawaban dengan blok [WORKSPACE_PROPOSAL] {\"name\":...}; "
                "perubahan baru disimpan setelah user menekan Konfirmasi & Simpan."
            )
        from engine.operator import execute_local_tool, load_session
        mapping = {"run_studio_cli": "run_studio_cli", "read_workspace_file": "read_file",
                   "write_workspace_file": "write_file"}
        tool_name = mapping.get(name, name)
        _emit_step(f"Menjalankan tool: {name}")
        return execute_local_tool(tool_name, args, load_session())
    except Exception as exc:
        return f"[ERR] Tool {name} gagal: {exc}"


def _apply_thinking(payload: Dict[str, Any], provider: str, model: str,
                    level: str) -> Dict[str, Any]:
    """Petakan tingkat pemikiran ke parameter provider sesuai dokumentasi resmi.

    Model yang tidak mendukung tidak dikirimi parameter apa pun (tanpa galat).
    Sumber pemetaan tercatat di `thinking.providers[*].source` pada
    engine/config/models_policy.json.
    """
    order = model_policy.thinking_policy()["order"]
    level = str(level or "").lower()
    support = model_policy.thinking_support(provider, model)
    style = str(support.get("style") or "none")
    if style == "none" or level not in order:
        return {"applied": False, "style": style, "level": ""}
    mid = str(model or "").lower()
    gemini_level = {"off": "minimal", "low": "low", "medium": "medium", "high": "high"}
    gemini_budget = {"off": 0, "low": 1024, "medium": 4096, "high": 8192}
    if style == "gemini_thinking":
        gen = payload.setdefault("generationConfig", {})
        if mid.startswith("gemini-3") or mid.startswith("gemini-4"):
            gen["thinkingConfig"] = {"thinkingLevel": gemini_level[level]}
        else:
            gen["thinkingConfig"] = {"thinkingBudget": gemini_budget[level]}
    elif style == "openai_reasoning_effort":
        if level == "off":
            if mid.startswith("qwen/qwen3"):
                payload["reasoning_effort"] = "none"
            else:
                # gpt-oss Groq tidak punya mode mati: parameter dihilangkan.
                return {"applied": False, "style": style, "level": ""}
        else:
            payload["reasoning_effort"] = level
    elif style == "openrouter_reasoning":
        payload["reasoning"] = {"enabled": False} if level == "off" else {"effort": level}
    else:
        return {"applied": False, "style": style, "level": ""}
    return {"applied": True, "style": style, "level": level}


def _openrouter_provider_prefs() -> Dict[str, Any]:
    """Preferensi resmi OpenRouter: tanpa fallback penyedia, kuantisasi dibatasi.

    Sumber: https://openrouter.ai/docs/guides/routing/provider-selection
    (`provider.allow_fallbacks`, `provider.quantizations`, `provider.require_parameters`).
    """
    return {"allow_fallbacks": False, "require_parameters": True,
            "quantizations": ["fp16", "bf16"]}


def direct_chat(provider: str, model: str, handoff: Dict[str, Any], user_prompt: str,
                attachments: Optional[List[str]] = None, effort: str = "medium",
                max_tokens: int = 4096, tools: bool = True, thinking: str = "",
                on_delta: Optional[Callable[[str], None]] = None,
                cfg: Optional[Dict[str, Any]] = None,
                timeout: float = 180.0) -> Dict[str, Any]:
    """Satu panggilan Direct API lengkap dengan loop tool-calling (maks 8)."""
    cfg = cfg or pc.load_config()
    provider = (provider or "").lower()
    base_messages = list(handoff.get("messages") or [])
    system = str(handoff.get("system") or "")

    if provider == "gemini":
        vision = build_vision_content("gemini", user_prompt, attachments)
        contents = list(handoff.get("contents") or [])
        contents.append({"role": "user", "parts": vision["parts"]})
        payload: Dict[str, Any] = {
            "systemInstruction": {"parts": [{"text": system}]} if system else None,
            "contents": contents,
            "generationConfig": {"temperature": 0.7, "maxOutputTokens": max_tokens},
        }
        if tools:
            payload["tools"] = _gemini_tools(TOOL_SCHEMAS)
    else:
        vision = build_vision_content("openai", user_prompt, attachments)
        messages = [{"role": "system", "content": system}] if system else []
        messages.extend(base_messages)
        messages.append({"role": "user", "content": vision["content"] if vision["images"] else user_prompt})
        payload = {"model": model, "messages": messages, "temperature": 0.7, "max_tokens": max_tokens}
        if tools:
            payload["tools"] = TOOL_SCHEMAS
            payload["tool_choice"] = "auto"
        if provider == "openrouter":
            payload["provider"] = _openrouter_provider_prefs()

    level = str(thinking or "").lower()
    if not level:
        level = str(effort or "").lower()
    thinking_info = _apply_thinking(payload, provider, model, level)

    reported_model = ""
    serving_provider = ""
    steps: List[str] = []
    total_tokens = 0
    final_text = ""
    partial_response = False
    streamed_all: List[str] = []
    loop_messages = payload.get("messages")
    loop_contents = payload.get("contents")
    use_stream = on_delta is not None

    for iteration in range(MAX_LOOP):
        if use_stream:
            url, headers = _endpoint(provider, model, cfg, stream=True)
            if provider == "gemini":
                parsed = _stream_gemini(url, headers, payload, on_delta=on_delta)
            else:
                payload["stream"] = True
                parsed = _stream_openai(url, headers, payload, provider, on_delta=on_delta)
        else:
            url, headers = _endpoint(provider, model, cfg)
            data = _post_json(provider, url, headers, payload, timeout=timeout)
            if provider == "gemini":
                parsed = _parse_gemini_response(data)
            else:
                parsed = _parse_openai_response(data)
        total_tokens += int(parsed.get("tokens") or 0)
        if parsed.get("model"):
            reported_model = str(parsed.get("model"))
        if parsed.get("provider"):
            serving_provider = str(parsed.get("provider"))
        if use_stream and parsed.get("content"):
            streamed_all.append(str(parsed["content"]))
        clean, thought = extract_reasoning(parsed.get("content") or "", parsed.get("reasoning") or "")
        if thought:
            for line in thought.splitlines()[:6]:
                if line.strip():
                    _emit_think(line.strip()[:220])
        if clean:
            final_text = clean
        if parsed.get("partial"):
            # Stream terputus: simpan teks parsial, jangan kirim ulang otomatis.
            partial_response = True
            break
        calls = parsed.get("tool_calls") or []
        if not calls:
            break
        # Catat tool_call assistant + hasil tool.
        if provider == "gemini":
            loop_contents.append({"role": "model", "parts": [
                {"functionCall": {"name": c["name"], "args": c["arguments"]}} for c in calls
            ]})
            for call in calls:
                output = _execute_tool(call["name"], call["arguments"] or {})
                steps.append(f"{call['name']}: {str(output)[:160]}")
                loop_contents.append({"role": "user", "parts": [
                    {"functionResponse": {"name": call["name"], "response": {"result": str(output)[:4000]}}}
                ]})
            payload["contents"] = loop_contents
        else:
            assistant_msg: Dict[str, Any] = {"role": "assistant", "content": clean or None,
                                             "tool_calls": [
                                                 {"id": c["id"], "type": "function",
                                                  "function": {"name": c["name"],
                                                               "arguments": json.dumps(c["arguments"])}}
                                                 for c in calls]}
            loop_messages.append(assistant_msg)
            for call in calls:
                output = _execute_tool(call["name"], call["arguments"] or {})
                steps.append(f"{call['name']}: {str(output)[:160]}")
                loop_messages.append({"role": "tool", "tool_call_id": call["id"],
                                      "name": call["name"], "content": str(output)[:6000]})
            payload["messages"] = loop_messages
        if iteration == MAX_LOOP - 1:
            final_text = final_text or "Batas langkah tool tercapai. Lanjutkan dengan instruksi berikutnya."

    if use_stream and streamed_all:
        final_text = "\n".join(part.strip() for part in streamed_all if part.strip()).strip()
    if on_delta and not use_stream and final_text:
        on_delta(final_text)
    return {
        "content": final_text,
        "tokens": total_tokens,
        "tool_steps": steps,
        "multimodal": bool(vision.get("images")),
        "model": model,
        "provider": provider,
        "reported_model": reported_model,
        "serving_provider": serving_provider,
        "thinking": thinking_info,
        "partial": partial_response,
    }


# ---------------------------------------------------------------------------
# CLI agent adapters
# ---------------------------------------------------------------------------

def _cli_binary(provider: str) -> Optional[str]:
    if provider == "antigravity":
        return os.environ.get("ANTIGRAVITY_BIN") or shutil.which("antigravity")
    if provider == "cline":
        return os.environ.get("CLINE_BIN") or shutil.which("cline")
    return None


def run_cli_agent(provider: str, model: str, handoff_block: str, prompt: str,
                  effort: str = "medium", timeout: int = 900) -> Dict[str, Any]:
    """Jalankan Antigravity/Cline headless dengan blok handoff dari context_manager."""
    provider = (provider or "").lower()
    binary = _cli_binary(provider)
    if not binary:
        raise HubError(0, f"CLI {provider} tidak ditemukan", provider)
    full_prompt = handoff_block + "\n\n" + prompt if handoff_block else prompt
    if provider == "antigravity":
        args = [binary, "--dangerously-skip-permissions"]
        if model and model not in ("default", "smart-auto"):
            args += ["--model", model]
        if effort in ("low", "medium", "high"):
            args += ["--effort", effort]
        args += ["-p", full_prompt]
    else:
        args = [binary, "--json", "--auto-approve", "true"]
        if model and model not in ("default", "smart-auto"):
            args += ["--model", model]
        args += ["-p", full_prompt]
    _emit_step(f"Menjalankan {provider} headless")
    try:
        proc = subprocess.run(args, capture_output=True, text=True, timeout=timeout,
                              cwd=_ROOT_DIR, env={**os.environ, "PYTHONUNBUFFERED": "1"})
    except subprocess.TimeoutExpired:
        raise HubError(0, f"{provider} timeout", provider)
    if proc.returncode != 0:
        raise HubError(proc.returncode, (proc.stderr or proc.stdout)[-400:], provider)
    raw = proc.stdout or ""
    if provider == "cline":
        lines = [ln for ln in raw.splitlines() if ln.strip()]
        texts = []
        for line in lines:
            try:
                obj = json.loads(line)
                if isinstance(obj, dict):
                    texts.append(str(obj.get("text") or obj.get("content") or ""))
            except Exception:
                continue
        if texts:
            raw = "\n".join(t for t in texts if t)
    clean, thought = extract_reasoning(raw, proc.stderr)
    if thought:
        _emit_think(thought[:220])
    return {"content": clean.strip(), "tokens": 0, "tool_steps": [], "provider": provider,
            "model": model, "multimodal": False}


# ---------------------------------------------------------------------------
# Working memory sync & turn orchestration
# ---------------------------------------------------------------------------

def _sync_working_memory(workspace: str, session_id: Optional[str]) -> None:
    project = workspace or ""
    patch: Dict[str, Any] = {"active_project": project}
    if project:
        try:
            from engine.runtime import get_workspaces_dir
            ws_dir = os.path.join(get_workspaces_dir(), project)
        except Exception:
            ws_dir = os.path.join(_ROOT_DIR, "workspaces", project)
        project_file = os.path.join(ws_dir, "project.json")
        if os.path.exists(project_file):
            try:
                with open(project_file, "r", encoding="utf-8") as f:
                    data = json.load(f)
                if isinstance(data, dict):
                    patch["aspect_ratio"] = data.get("aspect_ratio") or data.get("ratio") or ""
                    patch["format_scale"] = data.get("format_scale") or ("long" if data.get("long_form") else "")
            except Exception:
                pass
        try:
            from engine.reference_dna import load_reference_dna
            dna = load_reference_dna(project)
            patch["format_scale"] = dna.get("format_scale") or patch.get("format_scale") or ""
            patch["aspect_ratio"] = dna.get("aspect_ratio") or patch.get("aspect_ratio") or ""
        except Exception:
            pass
        mem_file = os.path.join(ws_dir, "memory.json")
        decisions: List[str] = []
        if os.path.exists(mem_file):
            try:
                with open(mem_file, "r", encoding="utf-8") as f:
                    mem = json.load(f)
                if isinstance(mem, list):
                    decisions = [str(m.get("note") or "") for m in mem if isinstance(m, dict)
                                 and str(m.get("category") or "") in ("decision", "rejected", "style")]
            except Exception:
                pass
        if decisions:
            patch["locked_decisions"] = decisions[-8:]
        report = os.path.join(ws_dir, "assets", "resolve_report.json")
        if os.path.exists(report):
            try:
                with open(report, "r", encoding="utf-8") as f:
                    rep = json.load(f)
                steps = [f"aset scene {r.get('index')} valid ({r.get('worker')})"
                         for r in (rep.get("results") or []) if r.get("status") in ("resolved", "cached")]
                if steps:
                    patch["completed_steps"] = steps
            except Exception:
                pass
    cm.refresh_working_memory(session_id, project, patch)


def estimate_tokens(text: str) -> int:
    """Estimasi kasar jumlah token (4 karakter per token) sebelum dikirim."""
    return max(1, int(len(str(text or "")) / 4))


def _message_text(message: Dict[str, Any]) -> str:
    content = message.get("content") if isinstance(message, dict) else ""
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        return " ".join(str(p.get("text") or "") for p in content if isinstance(p, dict))
    return ""


def _compact_handoff(handoff: Dict[str, Any], task_type: str,
                     max_tokens: Optional[int] = None) -> Dict[str, Any]:
    """Hemat konteks: ringkas riwayat lama dan patuhi anggaran per jenis tugas.

    Seluruh workspace tidak pernah dikirim; hanya system prompt, ringkasan
    riwayat lama, dan pesan terbaru yang dibutuhkan giliran ini.
    """
    budget = model_policy.context_budget(task_type)
    limits = model_policy.history_compaction()
    compacted = dict(handoff or {})
    messages = [dict(m) for m in (compacted.get("messages") or []) if isinstance(m, dict)]

    max_messages = budget["history_messages"] or len(messages)
    if len(messages) > max_messages:
        older, recent = messages[:-max_messages], messages[-max_messages:]
        summary = " | ".join(_message_text(m)[:120] for m in older if _message_text(m))
        summary = summary[: limits["summary_max_chars"]]
        messages = [{"role": "system", "content": f"Ringkasan riwayat lama: {summary}"}] + recent

    for message in messages:
        text = _message_text(message)
        if text and len(text) > limits["message_max_chars"]:
            message["content"] = text[: limits["message_max_chars"]]

    system = str(compacted.get("system") or "")
    budget_tokens = budget["context_tokens"] or 0
    if budget_tokens:
        while messages and estimate_tokens(system) + sum(
                estimate_tokens(_message_text(m)) for m in messages) > budget_tokens:
            if len(messages) == 1:
                last = messages[0]
                last["content"] = _message_text(last)[: max(200, budget_tokens * 4 - estimate_tokens(system) * 4)]
                break
            messages.pop(0)

    compacted["messages"] = messages
    compacted["max_tokens"] = int(max_tokens or budget["max_tokens"] or 0)
    return compacted


def _tiered_catalog(cfg: Dict[str, Any]) -> Dict[str, Any]:
    """Katalog untuk Auto, lengkap dengan tier dari pola kebijakan.

    Model tanpa tier tetap dibawa (bertanda None) karena aturan anti-kosong M3:
    bila tidak ada kandidat bertier tetapi ada provider siap, model terbaik
    provider itu dipakai dengan label "belum diklasifikasi". Pemilihan antara
    kandidat bertier dan tidak bertier dilakukan di `_free_candidates`.
    """
    catalog = pc.catalog(cfg)
    providers = catalog.get("providers") or []
    rows = providers if isinstance(providers, list) else list(providers.values())
    filtered: List[Dict[str, Any]] = []
    for provider_row in rows:
        if not isinstance(provider_row, dict):
            continue
        is_cli = str(provider_row.get("kind") or "") == "cli"
        models = [m for m in provider_row.get("models") or [] if isinstance(m, dict)]
        if models or is_cli:
            filtered.append({**provider_row, "models": models})
    if not filtered:
        return catalog
    return {**catalog, "providers": filtered}


def _resolve_route(provider: str, model: Optional[str], effort: str,
                   user_prompt: str, attachments: Optional[List[str]],
                   workspace: str, cfg: Dict[str, Any]) -> Dict[str, Any]:
    provider = (provider or "auto").lower()
    usage_summary = ut.summary()
    manual_requested = provider != "auto"
    if provider != "auto":
        # Pilihan manual TIDAK PERNAH ditimpa diam-diam. Bila model yang diminta
        # tidak ada, kembalikan galat asli agar user memilih model lain.
        if provider == "antigravity" and not antigravity_ready():
            raise HubError(
                0,
                "Antigravity belum tersedia: biner belum terpasang atau login belum ada. "
                "Login dulu di Pengaturan, atau pilih provider lain; tidak ada penggantian otomatis.",
                provider,
            )
        from engine import model_discovery as md

        selection = md.resolve_selection(cfg, provider, model or "")
        if selection.get("notice"):
            raise HubError(
                0,
                f"Model {model or '-'} tidak tersedia lagi di {provider}. "
                "Pilih model lain di Agent · Model; tidak ada penggantian otomatis.",
                provider,
            )
        provider = selection.get("provider") or provider
        model = selection.get("model") or model
    if provider == "auto":
        profile = tr.classify_task(user_prompt, attachments,
                                   {"active_project": workspace, "aspect_ratio": cfg.get("active_model")})
        route = tr.select_best_route(profile, _tiered_catalog(cfg), usage_summary)
        if route.get("provider"):
            _emit_think(
                f"Mode Auto mendeteksi tugas {route.get('label')} -> memilih "
                f"{route.get('provider')}/{route.get('model')} (terbaik & kuota aman)."
            )
            return route
        provider = "antigravity"
        model = "default"

    configured = pc.is_configured(provider, cfg)
    if not configured and provider != "antigravity":
        if manual_requested:
            raise HubError(
                0,
                f"Provider {provider} belum dikonfigurasi (kunci API belum ada). "
                "Pilih provider lain; tidak ada penggantian otomatis.",
                provider,
            )
        provider = "antigravity"
        chosen_model = "default"
        configured = True
    else:
        chosen_model = model or (
            cfg.get("active_model") if cfg.get("active_provider") == provider and cfg.get("active_model") != "smart-auto"
            else None
        )
    model_info = pc.get_model(provider, chosen_model, cfg)
    if not model_info:
        if manual_requested:
            raise HubError(
                0,
                f"Model {chosen_model or '-'} tidak tersedia di {provider}. "
                "Pilih model lain; tidak ada penggantian otomatis.",
                provider,
            )
        if provider != "antigravity":
            provider = "antigravity"
            model_info = pc.get_model("antigravity", "default", cfg)
            configured = True
        if not model_info:
            raise HubError(0, f"Model untuk {provider} tidak tersedia", provider)
    profile = tr.classify_task(user_prompt, attachments, {"active_project": workspace})
    return {
        "provider": provider,
        "model": model_info.get("id"),
        "kind": (pc.PROVIDER_META.get(provider) or {}).get("kind", "direct"),
        "configured": configured,
        "task_type": profile["task_type"],
        "label": profile["label"],
        "skill": profile.get("skill", ""),
        "routing_reason": profile.get("routing_reason", ""),
        "profile": profile,
        "fallback_chain": [],
    }


PROBE_PROMPT = ('Balas hanya satu baris JSON tanpa penjelasan: '
                '{"n": <hasil dari 17 + 25>}')


def _candidate_latency_ms(provider: str, model: str) -> float:
    """Latensi terukur dari ledger; bila belum ada, nilai awal dari kebijakan."""
    stats = model_ledger.latency(provider, model)
    if stats["samples"] > 0 and stats["latency_ms"] > 0:
        return float(stats["latency_ms"])
    return model_policy.initial_latency_ms(provider)


def _order_candidates(pool: List[Dict[str, Any]], task_kind: str,
                      skill: str = "") -> List[Dict[str, Any]]:
    """Urutan menurut keahlian nyata tugas.

    heavy_writing_reasoning: model ber-flag reasoning lebih dulu, lalu kualitas.
    fast_lightweight: latensi terukur terendah lebih dulu.
    structured_tool: model dengan capabilities.tools lebih dulu.
    """
    rules = model_policy.routing()
    heavy = task_kind == "heavy"
    wanted_tier = rules["heavy_tier"] if heavy else rules["light_tier"]
    first = rules["heavy_first"] if heavy else []
    last = [] if heavy else rules["light_last"]
    skill = str(skill or "")

    def sort_key(cand: Dict[str, Any]):
        pid = str(cand.get("provider") or "")
        caps = cand.get("caps") or {}
        if skill == "fast_lightweight":
            skill_rank = 0
        elif skill == "structured_tool":
            skill_rank = 0 if caps.get("tools") else 1
        elif skill == "heavy_writing_reasoning":
            skill_rank = 0 if caps.get("reasoning") else 1
        else:
            skill_rank = 0
        return (
            0 if pid in first else 1,
            1 if (pid in last and pid not in first) else 0,
            0 if qg.is_available(pid) else 1,
            # Gateway anonim Kilo (limit cepat habis) selalu di belakang provider
            # resmi yang API key-nya aktif, untuk semua jenis tugas.
            1 if pid == "kilo" else 0,
            skill_rank,
            0 if cand.get("tier") == wanted_tier else 1,
            _candidate_latency_ms(pid, str(cand.get("model") or "")),
            0 if cand.get("proven") else 1,
            0 if qg.is_available(pid) else 1,
            str(cand.get("model")),
        )

    return sorted(pool, key=sort_key)


def _free_candidates(cfg: Dict[str, Any], profile: Dict[str, Any],
                     conversation_id: str = "") -> List[Dict[str, Any]]:
    """Kumpulan model gratis lintas provider untuk mode Auto gratis.

    Model berbayar, belum terbukti gratis, pernah ditagih akun ini, atau
    bertanda perlu dicurigai tidak pernah masuk. Model tanpa tier hanya dipakai
    bila tidak ada satu pun kandidat bertier (aturan anti-kosong) dan diberi
    label "belum diklasifikasi".
    """
    catalog = _tiered_catalog(cfg)
    rows = catalog.get("providers") or []
    if isinstance(rows, dict):
        rows = [dict(v, id=k) for k, v in rows.items()]
    task_type = profile.get("task_type") or "fast_chat"
    kind = model_policy.task_kind(task_type)
    tiered: List[Dict[str, Any]] = []
    unclassified: List[Dict[str, Any]] = []
    for row in rows:
        if not isinstance(row, dict):
            continue
        pid = str(row.get("id") or "").lower()
        if not pid or not row.get("configured"):
            continue
        if not _free_pool_with_cli(pid, cfg):
            continue
        for item in row.get("models") or []:
            if not isinstance(item, dict):
                continue
            mid = str(item.get("id") or "")
            if not mid or not model_ledger.auto_eligible(pid, mid, item):
                continue
            tier = item.get("tier") or model_policy.tier_for_model(mid)
            if not tier and pid in pc.CLI_PROVIDERS:
                # Model CLI "default" tidak punya nama bertier tetapi selalu
                # boleh dipakai untuk tugas apa pun.
                tier = model_policy.routing()["heavy_tier"] if kind == "heavy" else "fast"
            row_state = model_ledger.status(pid, mid)
            candidate = {
                "provider": pid,
                "provider_label": row.get("label") or pid,
                "model": mid,
                "model_label": item.get("label") or mid,
                "tier": tier or "unclassified",
                "tierLabel": "" if tier else model_policy.routing()["unclassified_label"],
                "unclassified": not tier,
                "kind": row.get("kind") or "direct",
                "proven": bool(row_state["proven_free"]),
                "caps": item.get("capabilities") or {},
                "task_type": task_type,
            }
            (tiered if tier else unclassified).append(candidate)
    # Anti-kosong: selama ada provider siap, Auto tidak boleh kosong.
    pool = tiered or unclassified
    skill = str(profile.get("skill") or "")
    if skill == "heavy_writing_reasoning" and pool:
        # KUALITAS > KECEPATAN: percakapan utama/penulisan tidak boleh memakai
        # model kecil bila ada model bernalar yang siap. Gateway anonim Kilo
        # juga tidak didahulukan karena limitnya cepat habis.
        reasoning = [
            c for c in pool
            if (c.get("caps") or {}).get("reasoning")
            or str(c.get("tier") or "") in ("strong", "heavy")
        ]
        if reasoning:
            pool = reasoning
        without_kilo = [c for c in pool if str(c.get("provider") or "") != "kilo"]
        if without_kilo:
            pool = without_kilo
    if skill == "structured_tool":
        # Tugas terstruktur/tool hanya memakai model yang terverifikasi punya
        # capabilities.tools, selama kandidat seperti itu ada.
        with_tools = [c for c in pool if (c.get("caps") or {}).get("tools")]
        if with_tools:
            pool = with_tools
    pool = _prefer_keyed_providers(pool)
    ordered = _order_candidates(pool, kind, skill)
    return qg.prepare_candidates(ordered, task_type, conversation_id)


KEYED_FREE_PROVIDERS = ("groq", "gemini", "openrouter", "cloudflare")


def _prefer_keyed_providers(pool: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """Auto: provider gratis resmi ber-API key dulu, Kilo anonim paling akhir.

    Urutan mengikuti pool semula (stabil); Kilo hanya disentuh bila ada
    kandidat lain yang siap, sehingga Auto tetap tidak pernah kosong.
    """
    if not pool:
        return pool
    kilo = [c for c in pool if str(c.get("provider") or "") == "kilo"]
    if not kilo:
        return pool
    keyed = [c for c in pool if str(c.get("provider") or "") in KEYED_FREE_PROVIDERS]
    others = [c for c in pool
              if str(c.get("provider") or "") != "kilo"
              and str(c.get("provider") or "") not in KEYED_FREE_PROVIDERS]
    if not keyed and not others:
        return pool
    return keyed + others + kilo


def antigravity_ready() -> bool:
    """Antigravity siap bila binary terpasang DAN marker login nyata ada."""
    try:
        if not _cli_binary("antigravity"):
            return False
        if os.environ.get("CONTENTSTUDIO_ANTIGRAVITY_FORCE_READY") == "1":
            return True
        home = os.environ.get("HOME") or os.path.expanduser("~")
        return os.path.exists(os.path.join(home, ".antigravity_auth_ok"))
    except Exception:
        return False


def _free_pool_with_cli(pid: str, cfg: Dict[str, Any]) -> bool:
    """Provider CLI hanya masuk kandidat bila login/CLI-nya nyata."""
    if pid not in pc.CLI_PROVIDERS:
        return True
    return antigravity_ready() if pid == "antigravity" else False


def no_candidate_cause(cfg: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """Sebab nyata saat tidak ada kandidat sama sekali (K3).

    Sebab permanen (belum ada kunci, kumpulan model kosong, Kilo offline)
    TIDAK boleh masuk antrean: hasilnya satu pesan + satu aksi. Menunggu
    hanya diberikan untuk limit nyata dengan waktu reset yang diketahui.
    """
    cfg = cfg or pc.load_config()
    antigravity = antigravity_ready()
    keyed: List[str] = []
    keyless: List[str] = []
    empty_models: List[str] = []
    empty_keyless: List[str] = []
    for pid in pc.DIRECT_PROVIDERS:
        meta = pc.PROVIDER_META.get(pid) or {}
        is_keyless = bool(meta.get("key_optional"))
        has_key = bool(pc.resolve_key(pid, cfg))
        if not has_key and not is_keyless:
            continue
        models = (cfg.get("verified_models") or {}).get(pid) or []
        if has_key:
            keyed.append(pid)
            if not models:
                empty_models.append(pid)
        elif is_keyless:
            keyless.append(pid)
            if not models:
                empty_keyless.append(pid)

    if not antigravity and not keyed and not keyless:
        return {
            "cause": "no_credentials",
            "wait_seconds": 0,
            "message": ("Belum ada kunci API aktif. Tambahkan satu kunci gratis "
                        "(Groq, Gemini, OpenRouter, atau Cloudflare) di API Keys."),
            "action": "open_api_keys",
            "actionLabel": "Buka API Keys",
        }
    if keyed and empty_models and len(empty_models) == len(keyed):
        return {
            "cause": "empty_models",
            "wait_seconds": 0,
            "message": ("Kunci tersimpan, tetapi daftar model masih kosong. "
                        "Buka API Keys dan simpan ulang kunci untuk mengambil model."),
            "action": "open_api_keys",
            "actionLabel": "Buka API Keys",
        }

    # Limit nyata: pilih reset terdekat dari provider yang punya kandidat.
    best_wait = 0
    best_provider = ""
    for pid in (["antigravity"] if antigravity else []) + keyed + keyless:
        remaining = qg.cooldown_remaining(pid)
        if remaining > 0 and (best_wait == 0 or remaining < best_wait):
            best_wait, best_provider = remaining, pid
    if best_wait > 0:
        target = time.strftime("%H.%M", time.localtime(time.time() + best_wait))
        return {
            "cause": "rate_limit",
            "wait_seconds": best_wait,
            "provider": best_provider,
            "message": f"Limit {best_provider} sampai {target}. Bisa menunggu atau pilih agen lain.",
            "action": "open_agent_picker",
            "actionLabel": "Pilih agen lain",
        }

    if keyless and empty_keyless and not keyed and not antigravity:
        return {
            "cause": "no_credentials",
            "wait_seconds": 0,
            "message": ("Kilo Gateway sedang offline atau daftar modelnya belum termuat. "
                        "Tambahkan kunci gratis (Groq, Gemini, OpenRouter, atau Cloudflare) di API Keys."),
            "action": "open_api_keys",
            "actionLabel": "Buka API Keys",
        }

    return {
        "cause": "no_free_model",
        "wait_seconds": 0,
        "message": ("Auto gratis tidak menemukan model yang boleh dipakai. "
                    "Matikan Auto lalu pilih agen dan model secara manual."),
        "action": "disable_auto",
        "actionLabel": "Matikan Auto gratis",
    }


def _ui_wait_seconds(seconds: int) -> int:
    """Batas total menunggu di layar tanpa pilihan aksi (K3: maks 2 menit)."""
    cap = int(model_policy.queue_policy().get("max_ui_wait_seconds") or 120)
    return max(1, min(int(seconds or 0) or cap, cap))


def _thinking_for(auto_free: bool, prefs: Dict[str, Any], task_type: str,
                  provider: str, model: str) -> Tuple[str, bool]:
    """Tingkat pemikiran efektif; model tanpa dukungan tidak diberi parameter."""
    if model_policy.thinking_support(provider, model).get("style") == "none":
        return "", False
    order = model_policy.thinking_policy()["order"]
    if auto_free:
        level, auto = model_policy.thinking_level_for_task(task_type), True
    else:
        choice = str(prefs.get("thinking") or "auto").lower()
        if choice == "auto":
            level, auto = model_policy.thinking_level_for_task(task_type), True
        else:
            level, auto = choice, False
    if level not in order:
        level = order[0]
    # Tugas mekanis tidak pernah memakai pemikiran tinggi.
    if model_policy.task_kind(task_type) == "light" and order.index(level) > 1:
        level = "low"
    return level, auto


def _capability_probe(provider: str, model: str, cfg: Dict[str, Any]) -> str:
    """Uji kemampuan ringan opsional (mati secara default agar hemat kuota gratis)."""
    if os.environ.get("CONTENTSTUDIO_ENABLE_PROBE") != "1":
        return ""
    if os.environ.get("CONTENTSTUDIO_DISABLE_PROBE"):
        return ""
    if provider in pc.CLI_PROVIDERS or not provider:
        return ""
    if model_ledger.status(provider, model)["checked"]:
        return ""

    def invoke(cand: Dict[str, Any]) -> Dict[str, Any]:
        handoff = {"system": "Jawab tepat tanpa penjelasan tambahan.", "messages": [],
                   "max_tokens": 64}
        return direct_chat(provider, model, handoff, PROBE_PROMPT, [], "off",
                           max_tokens=64, tools=False, thinking="off", cfg=cfg, timeout=45)

    candidate = {"provider": provider, "model": model, "provider_label": provider,
                 "model_label": model, "kind": "direct", "task_type": "fast_chat"}
    try:
        outcome = qg.run([candidate], invoke, task_type="fast_chat", manual=True,
                         conversation_id="", max_calls_limit=1)
        result = outcome.get("result") or {}
    except Exception as exc:  # noqa: BLE001 - uji ringan tidak boleh menggagalkan permintaan
        model_ledger.mark_suspect(provider, model, str(exc)[:160])
        return "Model ditandai perlu dicurigai (uji kemampuan ringan gagal)."
    text = str(result.get("content") or "")
    reported = str(result.get("reported_model") or "")
    if "42" in text and "{" in text:
        model_ledger.mark_checked(provider, model, reported)
        return ""
    model_ledger.mark_suspect(provider, model, "jawaban uji ringan tidak sesuai")
    return "Model ditandai perlu dicurigai (uji kemampuan ringan tidak sesuai)."


def _outcome_notice(switched_from: str, used_provider: str, waited: float) -> str:
    """Satu baris alasan bila terjadi pindah provider atau menunggu."""
    if switched_from and used_provider and switched_from != used_provider:
        return f"Pindah dari {switched_from} ke {used_provider}."
    if waited and float(waited) >= 1:
        return f"Menunggu {int(waited)} dtk agar laju provider aman."
    return ""


def _is_retryable(exc: Exception) -> bool:
    if isinstance(exc, HubError):
        return exc.status in (0, 402, 408, 409, 429, 500, 502, 503, 504) or exc.status >= 500
    return isinstance(exc, (TimeoutError, ConnectionError, OSError))


def run_agent_turn(
    user_prompt: str,
    workspace: str = "",
    session_id: Optional[str] = None,
    attachments: Optional[List[str]] = None,
    provider: str = "auto",
    model: Optional[str] = None,
    effort: Optional[str] = None,
    mode: str = "director",
    on_delta: Optional[Callable[[str], None]] = None,
    event_callback: Optional[Callable[[Dict[str, Any]], None]] = None,
    timeout: float = 180.0,
    force_manual: bool = False,
    bypass_cooldown: bool = False,
    project: str = "",
) -> Dict[str, Any]:
    """Eksekusi satu giliran agen lewat hub: route → handoff → fallback → record.

    `timeout` membatasi satu panggilan provider (detik) agar tidak ada
    permintaan yang menunggu tanpa akhir.
    """
    cfg = pc.load_config()
    effort = (effort or cfg.get("reasoning_effort") or "medium").lower()
    attachments = [a for a in (attachments or []) if a]
    started = time.time()
    _sync_working_memory(workspace, session_id)

    prefs = project_prefs.options(workspace)
    # Manual berarti user memilih provider/model eksplisit. Itu TIDAK BOLEH
    # ditimpa sakelar Auto gratis, yang hanya mengatur mode Auto.
    requested_manual = (provider or "auto").lower() != "auto" or bool(force_manual)
    auto_free = bool(prefs.get("auto_free", True)) and not requested_manual
    manual = requested_manual
    if auto_free:
        # Satu sakelar Auto gratis: hanya mode Auto yang memilih modelnya.
        manual = False

    profile = tr.classify_task(user_prompt, attachments,
                               {"active_project": workspace, "aspect_ratio": cfg.get("active_model")})

    # Baca tautan NYATA sebelum agen menjawab. Kegagalan dilaporkan jujur ke
    # agen (dan nanti ke user), bukan diganti teks karangan.
    link_results: List[Dict[str, Any]] = []
    try:
        from engine import url_reader
        if "http://" in user_prompt or "https://" in user_prompt:
            _emit_step("Membaca isi tautan yang dikirim user")
            link_results = url_reader.read_urls(user_prompt)
            for item in link_results:
                if item.get("ok"):
                    _emit_think(
                        "Tautan terbaca: "
                        + str(item.get("title") or item.get("url"))[:120]
                    )
                else:
                    _emit_think(
                        "Tautan gagal dibaca (" + str(item.get("url"))[:80] + "): "
                        + str(item.get("error") or "tidak diketahui")
                    )
    except Exception as exc:
        _emit_think(f"Pembaca tautan tidak tersedia: {exc.__class__.__name__}")
        link_results = []

    if auto_free:
        candidates = _free_candidates(cfg, profile, session_id or workspace or "")
        if candidates:
            head = candidates[0]
            route = {"provider": head["provider"], "model": head["model"],
                     "kind": head.get("kind", "direct"), "configured": True,
                     "task_type": profile.get("task_type"), "label": profile.get("label"),
                     "profile": profile}
            _emit_think(
                f"Auto gratis memilih {head['provider']}/{head['model']} "
                f"({'gratis terbukti' if head.get('proven') else 'gratis dari daftar resmi'})."
            )
        else:
            route = {"provider": "", "model": "", "kind": "direct", "configured": False,
                     "task_type": profile.get("task_type"), "label": profile.get("label"),
                     "profile": profile}
    else:
        try:
            route = _resolve_route(provider, model, effort, user_prompt, attachments,
                                   workspace, cfg)
        except HubError as exc:
            # Galat pilihan manual: pesan asli + satu aksi ganti model.
            meta = {
                "mode": "manual", "taskType": profile.get("task_type"),
                "provider": str(provider or ""), "model": str(model or ""),
                "actualProvider": "", "actualModel": "", "queued": False,
                "notice": str(exc), "cause": "manual_model_unavailable",
                "action": "open_agent_picker", "actionLabel": "Ganti model",
                "routingReason": profile.get("routing_reason", ""),
            }
            _emit_meta(meta)
            if event_callback:
                try:
                    event_callback({"type": "meta", **meta})
                except Exception:
                    pass
            return {"status": "error", "queued": False, "reply": str(exc),
                    "provider": str(provider or ""), "model": str(model or ""),
                    "task_type": profile.get("task_type"), "meta": meta, "steps": []}
        if not route.get("configured", True):
            raise HubError(0, f"Provider {route.get('provider')} belum dikonfigurasi",
                           route.get("provider", ""))
        # Mode manual: tidak pernah pindah model/provider sendiri.
        candidates = qg.prepare_candidates(
            [{"provider": route.get("provider"), "model": route.get("model"),
              "kind": route.get("kind", "direct")}],
            profile.get("task_type") or "fast_chat", "")

    # Eskalasi mutu: bila Auto gratis hanya menyisakan model kecil untuk tugas
    # menulis/bernalar, ambil model bernalar dari provider yang benar-benar siap.
    # Model kecil tetap dipakai untuk tugas utilitas latar belakang saja.
    quality_escalated = False
    if auto_free and candidates and profile.get("skill") == "heavy_writing_reasoning":
        has_reasoning = any(
            (c.get("caps") or {}).get("reasoning") or str(c.get("tier") or "") in ("strong", "heavy")
            for c in candidates
        )
        if not has_reasoning:
            try:
                strong_route = _resolve_route("auto", None, effort, user_prompt, attachments,
                                              workspace, cfg)
            except HubError:
                strong_route = None
            strong_pid = str((strong_route or {}).get("provider") or "")
            if (strong_route and strong_pid
                    and (strong_pid != "antigravity" or antigravity_ready())
                    and strong_route.get("configured", True)):
                route = strong_route
                candidates = qg.prepare_candidates(
                    [{"provider": strong_route.get("provider"),
                      "model": strong_route.get("model"),
                      "kind": strong_route.get("kind", "direct")}],
                    profile.get("task_type") or "fast_chat", "")
                quality_escalated = True
                _emit_think(
                    "Auto menaikkan mutu ke model bernalar "
                    f"{strong_route.get('provider')}/{strong_route.get('model')} "
                    "karena kandidat gratis hanya model kecil."
                )

    task_type = profile.get("task_type") or "fast_chat"
    for cand in candidates:
        level, auto_level = _thinking_for(auto_free, prefs, task_type,
                                          str(cand.get("provider") or ""),
                                          str(cand.get("model") or ""))
        cand["thinking"] = level
        cand["thinking_auto"] = auto_level

    probe_notice = ""
    if candidates:
        probe_notice = _capability_probe(str(candidates[0]["provider"]),
                                         str(candidates[0]["model"]), cfg)
        if probe_notice:
            _emit_think(probe_notice)
            if auto_free:
                candidates = _free_candidates(cfg, profile, session_id or workspace or "")
                for cand in candidates:
                    level, auto_level = _thinking_for(auto_free, prefs, task_type,
                                                      str(cand.get("provider") or ""),
                                                      str(cand.get("model") or ""))
                    cand["thinking"] = level
                    cand["thinking_auto"] = auto_level

    allow_fallback = not manual
    # Konteks disk nyata: workspace induk + project aktif (bukan asumsi).
    context_key = f"{workspace}::{project}" if (workspace and project) else (workspace or project)
    try:
        ground_truth = cm.build_ground_truth(workspace, project)
    except Exception:
        ground_truth = ""
    base_system = _base_system_prompt(mode)
    if link_results:
        try:
            from engine import url_reader
            link_block = url_reader.context_block(link_results)
        except Exception:
            link_block = ""
        if link_block:
            base_system = base_system + "\n\n" + link_block
    if ground_truth:
        base_system = base_system + "\n\n" + ground_truth

    def _invoke(cand: Dict[str, Any]) -> Dict[str, Any]:
        pid = str(cand.get("provider") or "")
        mid = str(cand.get("model") or "")
        call_started = time.time()
        try:
            handoff = cm.build_handoff_payload(
                session_id, pid, mid, context_key, extra_system=base_system
            )
            if pid in pc.CLI_PROVIDERS:
                result = run_cli_agent(pid, mid, handoff.get("handoff_block", ""), user_prompt,
                                       str(cand.get("thinking") or effort),
                                       timeout=max(30, int(timeout)))
            else:
                compacted = _compact_handoff(handoff, profile.get("task_type") or "fast_chat")
                level = str(cand.get("thinking") or "")
                budget = model_policy.thinking_token_budget(level) if level else 0
                tokens_cap = int(compacted.get("max_tokens") or 4096) + int(budget)
                factor = model_policy.thinking_latency_factor(level) if level else 1.0
                call_timeout = min(float(timeout) * float(factor), float(timeout) * 2.0)
                result = direct_chat(pid, mid, compacted, user_prompt, attachments, effort,
                                     max_tokens=tokens_cap, on_delta=on_delta, cfg=cfg,
                                     timeout=call_timeout, thinking=level)
        except Exception:
            # Latensi kegagalan tetap tercatat: urutan berikutnya memakai data nyata.
            try:
                model_ledger.record_latency(pid, mid, time.time() - call_started, ok=False)
            except Exception:
                pass
            raise
        try:
            model_ledger.record_latency(pid, mid, time.time() - call_started, ok=True)
        except Exception:
            pass
        return result

    from engine import request_queue as rq

    if not candidates:
        # K3: sebab permanen tidak masuk antrean; hanya limit nyata yang menunggu,
        # dibatasi 2 menit dan punya batas kedaluwarsa.
        reason = no_candidate_cause(cfg)
        wait_seconds = int(reason.get("wait_seconds") or 0)
        meta = {"mode": "auto" if auto_free else "manual", "taskType": task_type,
                "provider": "", "model": "", "queued": False,
                "notice": reason["message"], "autoFree": auto_free,
                "cause": reason["cause"], "action": reason["action"],
                "actionLabel": reason["actionLabel"]}
        if wait_seconds > 0:
            policy = model_policy.queue_policy()
            bounded = _ui_wait_seconds(wait_seconds)
            item = rq.enqueue(user_prompt, workspace=workspace, session_id=session_id or "",
                              task_type=task_type, provider=reason.get("provider") or "",
                              model="", wait_seconds=bounded, attachments=attachments,
                              expire_seconds=int(policy.get("expire_grace_seconds") or 60))
            message = str((item or {}).get("message") or reason["message"])
            meta.update({"queued": True, "queue": (item or {}).get("id") or "",
                         "notice": message, "waitSeconds": bounded})
            _emit_meta(meta)
            if event_callback:
                try:
                    event_callback({"type": "meta", **meta})
                except Exception:
                    pass
            return {"status": "queued", "queued": True, "reply": message, "provider": "",
                    "model": "", "task_type": task_type,
                    "queue": (item or {}).get("id") or "", "meta": meta, "steps": []}
        _emit_meta(meta)
        if event_callback:
            try:
                event_callback({"type": "meta", **meta})
            except Exception:
                pass
        return {"status": "error", "queued": False, "reply": reason["message"],
                "provider": "", "model": "", "task_type": task_type,
                "cause": reason["cause"], "meta": meta, "steps": []}

    backup_model = False
    max_switches = int(model_policy.queue_policy().get("max_provider_switches") or 1)
    try:
        outcome = qg.run(
            candidates, _invoke,
            task_type=task_type,
            manual=manual,
            allow_fallback=allow_fallback,
            conversation_id=session_id or workspace or "",
            require_free=auto_free and not quality_escalated,
            max_calls_limit=(1 + max(0, max_switches)) if auto_free else 1,
            bypass_cooldown=bypass_cooldown,
        )
    except qg.GovernorError as exc:
        if auto_free and (int(exc.status) in (0, 408, 409, 429) or int(exc.status) >= 500):
            # Auto gratis sudah memakai satu pindah yang diizinkan: sisanya ANTRE,
            # bukan galat, dan tanpa model berbayar sebagai cadangan.
            policy = model_policy.queue_policy()
            # Hanya limit nyata yang menunggu: dibatasi 2 menit, lalu galat.
            wait_seconds = _ui_wait_seconds(
                int(exc.retry_after or policy["poll_seconds"]))
            item = rq.enqueue(user_prompt, workspace=workspace, session_id=session_id or "",
                              task_type=task_type, provider=exc.provider or "",
                              model=route.get("model") or "", wait_seconds=wait_seconds,
                              attachments=attachments,
                              expire_seconds=int(policy.get("expire_grace_seconds") or 60))
            message = (f"Limit {exc.provider or 'provider'} \u00b1{wait_seconds} dtk "
                       "(reset dikenal) \u2014 permintaan dilanjutkan otomatis.")
            meta = {"mode": "auto", "taskType": task_type, "provider": "", "model": "",
                    "queued": True, "notice": message, "autoFree": True,
                    "cause": "rate_limit", "waitSeconds": wait_seconds,
                    "action": "disable_auto",
                    "actionLabel": "Matikan Auto untuk memilih manual"}
            _emit_meta(meta)
            if event_callback:
                try:
                    event_callback({"type": "meta", **meta})
                except Exception:
                    pass
            return {"status": "queued", "queued": True, "reply": message, "provider": "",
                    "model": "", "task_type": task_type,
                    "queue": (item or {}).get("id") or "", "meta": meta, "steps": []}
        ut.record_usage(exc.provider or route.get("provider", ""), route.get("model", ""),
                        requests=1, error=True)
        raise HubError(exc.status, str(exc), exc.provider or route.get("provider", ""),
                       exc.retry_after) from exc
    except qg.GovernorBusy as exc:
        outcome = None
        policy = model_policy.queue_policy()
        # Degradasi halus: tugas berat boleh dikerjakan model cepat terbaik bila
        # tunggu melewati ambang, ditandai "Model cadangan".
        if (not manual and model_policy.task_kind(profile.get("task_type")) == "heavy"
                and int(exc.wait_seconds or 0) >= int(policy["degrade_after_seconds"])):
            fast_candidates = _free_candidates(
                cfg, {**profile, "task_type": "fast_chat"}, session_id or workspace or "")
            if fast_candidates:
                for cand in fast_candidates:
                    level, auto_level = _thinking_for(True, prefs, "fast_chat",
                                                      str(cand.get("provider") or ""),
                                                      str(cand.get("model") or ""))
                    cand["thinking"] = level
                    cand["thinking_auto"] = auto_level
                try:
                    outcome = qg.run(fast_candidates, _invoke, task_type="fast_chat",
                                     manual=False, allow_fallback=allow_fallback,
                                     conversation_id=session_id or workspace or "",
                                     require_free=auto_free, max_calls_limit=2)
                    backup_model = True
                except Exception:
                    outcome = None
        if outcome is None:
            wait_raw = int(exc.wait_seconds or 0)
            if wait_raw <= 0:
                # Tanpa limit yang jelas: jangan menunggu tanpa sebab.
                meta = {"mode": "auto" if auto_free else "manual",
                        "taskType": profile.get("task_type"), "provider": "", "model": "",
                        "queued": False, "notice": str(exc), "autoFree": auto_free,
                        "cause": "rate_limit_unknown", "action": "retry",
                        "actionLabel": "Coba lagi"}
                _emit_meta(meta)
                if event_callback:
                    try:
                        event_callback({"type": "meta", **meta})
                    except Exception:
                        pass
                return {"status": "error", "queued": False, "reply": str(exc),
                        "provider": "", "model": "",
                        "task_type": profile.get("task_type"), "meta": meta, "steps": []}
            wait_seconds = _ui_wait_seconds(wait_raw)
            policy = model_policy.queue_policy()
            item = rq.enqueue(
                user_prompt, workspace=workspace, session_id=session_id or "",
                task_type=profile.get("task_type") or "fast_chat",
                provider=exc.provider or route.get("provider") or "",
                model=route.get("model") or "", wait_seconds=wait_seconds,
                attachments=attachments,
                expire_seconds=int(policy.get("expire_grace_seconds") or 60),
            )
            message = str((item or {}).get("message") or exc)
            meta = {"mode": "auto" if auto_free else "manual",
                    "taskType": profile.get("task_type"), "provider": "", "model": "",
                    "queued": True, "notice": message, "autoFree": auto_free,
                    "cause": "rate_limit", "waitSeconds": wait_seconds,
                    "action": "retry", "actionLabel": "Coba lagi"}
            _emit_meta(meta)
            if event_callback:
                try:
                    event_callback({"type": "meta", **meta})
                except Exception:
                    pass
            return {
                "status": "queued",
                "queued": True,
                "reply": message,
                "provider": "",
                "model": "",
                "task_type": profile.get("task_type"),
                "queue": (item or {}).get("id") or "",
                "meta": meta,
                "steps": [],
            }

    result = outcome.get("result") or {}
    switched_from = str(outcome.get("switched_from") or "")
    used = {"provider": outcome.get("provider"), "model": outcome.get("model")}
    if switched_from:
        _emit_think(f"Pindah ke {used['provider']} setelah {switched_from} gagal.")
    elif outcome.get("waited_seconds"):
        _emit_think(f"Menunggu {outcome['waited_seconds']} dtk agar laju provider aman.")

    reply = str(result.get("content") or "").strip()
    tool_steps = result.get("tool_steps") or []
    tokens = int(result.get("tokens") or 0)
    used_provider = used.get("provider") or route.get("provider") or ""
    used_model = used.get("model") or route.get("model") or ""
    ut.record_usage(used_provider, used_model, tokens=tokens, requests=1)
    # Model dianggap siap setelah pemakaian nyata pertama.
    try:
        from engine import model_discovery as md
        md.mark_ready(used_provider, used_model)
    except Exception:
        pass
    # Gratis terbukti: satu pemakaian nyata berhasil pada model gratis.
    try:
        if model_ledger.classify(used_provider, used_model, {}) == model_ledger.FREE:
            model_ledger.mark_proven_free(used_provider, used_model)
    except Exception:
        pass

    reported_model = str(result.get("reported_model") or "")
    serving_provider = str(result.get("serving_provider") or "")
    model_mismatch = bool(reported_model and used_model and reported_model != used_model)
    # Satu ketukan "Ulangi dengan model lain": kandidat siap berikutnya yang
    # berbeda provider/model. Tidak pernah dijalankan otomatis.
    retry_other: Dict[str, str] = {}
    for cand in candidates:
        if (str(cand.get("provider") or ""), str(cand.get("model") or "")) != \
                (used_provider, used_model):
            retry_other = {"provider": str(cand.get("provider") or ""),
                           "model": str(cand.get("model") or ""),
                           "label": str(cand.get("model_label") or cand.get("model") or "")}
            break
    head_unclassified = bool(candidates and candidates[0].get("unclassified"))
    if model_mismatch:
        _emit_think(f"Perhatian: provider melaporkan model {reported_model}, "
                    f"bukan {used_model} yang diminta.")

    visual_summaries: Dict[str, str] = {}
    if attachments and result.get("multimodal"):
        summary_source = reply[:1200] if reply else "Analisis visual selesai."
        for path in attachments:
            visual_summaries[path] = summary_source
    cm.record_turn("user", user_prompt, used_model, used_provider, "", session_id,
                   context_key, attachments=attachments)
    cm.record_turn("assistant", reply, used_model, used_provider,
                   " ; ".join(tool_steps)[:600], session_id, context_key,
                   attachments=attachments, visual_summaries=visual_summaries)
    for step in tool_steps:
        cm.add_completed_step(step, session_id, context_key)

    meta = {
        "mode": "auto" if (provider or "auto").lower() == "auto" else "manual",
        "taskType": profile.get("task_type"),
        "skill": profile.get("skill", ""),
        "routingReason": profile.get("routing_reason", ""),
        "provider": used_provider,
        "model": used_model,
        "actualProvider": used_provider,
        "actualModel": used_model,
        "multimodal": bool(result.get("multimodal")),
        "tokens": tokens,
        "latencyMs": int((time.time() - started) * 1000),
        "switchedFrom": switched_from,
        "waitedSeconds": outcome.get("waited_seconds") or 0,
        "partial": bool(result.get("partial")),
        "backupModel": backup_model,
        "autoFree": auto_free and not quality_escalated,
        "qualityEscalated": quality_escalated,
        "thinking": str(outcome.get("thinking") or ""),
        "thinkingDowngraded": bool(outcome.get("thinking_downgraded")),
        "reportedModel": reported_model,
        "servingProvider": serving_provider,
        "modelMismatch": model_mismatch,
        "dataNotice": model_policy.data_notice(used_provider),
        "taskKind": model_policy.task_kind(task_type),
        "unclassified": head_unclassified,
        "retryOther": retry_other,
        "probeNotice": probe_notice,
        "notice": "; ".join(filter(None, [
            _outcome_notice(switched_from, used_provider,
                            outcome.get("waited_seconds") or 0),
            (f"Model dilaporkan {reported_model}" if model_mismatch else ""),
            probe_notice,
            ("Auto naik ke model bernalar agar mutu tidak turun" if quality_escalated else ""),
        ])),
        "upgradeAction": "Tingkatkan dengan model besar" if backup_model else "",
    }
    _emit_meta(meta)
    if event_callback:
        try:
            event_callback({"type": "meta", **meta})
        except Exception:
            pass

    return {
        "status": "ok",
        "reply": reply or "Permintaan telah diproses.",
        "provider": used_provider,
        "model": used_model,
        "reported_model": reported_model,
        "serving_provider": serving_provider,
        "backup_model": backup_model,
        "task_type": profile.get("task_type"),
        "meta": meta,
        "steps": [{"tool": s.split(":")[0], "status": "done", "detail": s[:160]} for s in tool_steps],
    }


def cli_main(argv: Optional[List[str]] = None) -> int:
    import argparse

    parser = argparse.ArgumentParser(prog="llm_hub.py", description="ContentStudio Unified Agent Hub V3.7")
    parser.add_argument("prompt", nargs="?", default="")
    parser.add_argument("--workspace", default="")
    parser.add_argument("--session-id", default=None)
    parser.add_argument("--provider", default="auto")
    parser.add_argument("--model", default=None)
    parser.add_argument("--effort", default=None, choices=["low", "medium", "high"])
    parser.add_argument("--attachment", action="append", default=[])
    parser.add_argument("--mode", default="director")
    args = parser.parse_args(argv if argv is not None else sys.argv[1:])
    if not args.prompt:
        print("ContentStudio Agent Hub V3.7 siap.")
        return 0
    res = run_agent_turn(args.prompt, args.workspace, args.session_id, args.attachment,
                         args.provider, args.model, args.effort, args.mode)
    print(res["reply"])
    return 0


if __name__ == "__main__":
    raise SystemExit(cli_main())
