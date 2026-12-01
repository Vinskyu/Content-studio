#!/usr/bin/env python3
"""
ContentStudio Centralized Runtime & Android-Safe Environment (engine/runtime.py)
Sprint H: Sumber kebenaran tunggal untuk resolusi path, binary toolchain,
          dan konfigurasi environment APK Chaquopy / CLI.
"""

import os
import sys
import tempfile
from typing import Dict, Any, Optional

def get_root_dir() -> str:
    """Membaca CONTENTSTUDIO_ROOT dari environment atau fallback ke parent engine/."""
    env_root = os.environ.get("CONTENTSTUDIO_ROOT")
    if env_root and os.path.isdir(env_root):
        return os.path.abspath(env_root)
    # Fallback ke direktori induk dari folder engine/
    current_dir = os.path.dirname(os.path.abspath(__file__))
    return os.path.abspath(os.path.dirname(current_dir))

def get_ffmpeg_bin() -> str:
    """Membaca binary ffmpeg dari FFMPEG_BIN, shutil.which('ffmpeg'), atau fallback Android."""
    env_bin = os.environ.get("FFMPEG_BIN")
    if env_bin and os.path.exists(env_bin):
        return env_bin
    import shutil
    which_bin = shutil.which("ffmpeg")
    if which_bin:
        return which_bin
    known_paths = [
        "/data/user/0/com.agy/files/usr/bin/ffmpeg",
        "/data/data/com.agy/files/usr/bin/ffmpeg",
        "/system/bin/ffmpeg"
    ]
    for p in known_paths:
        if os.path.exists(p):
            return p
    return "ffmpeg"

def get_ffprobe_bin() -> str:
    """Membaca binary ffprobe dari FFPROBE_BIN, shutil.which('ffprobe'), atau fallback Android."""
    env_bin = os.environ.get("FFPROBE_BIN")
    if env_bin and os.path.exists(env_bin):
        return env_bin
    import shutil
    which_bin = shutil.which("ffprobe")
    if which_bin:
        return which_bin
    known_paths = [
        "/data/user/0/com.agy/files/usr/bin/ffprobe",
        "/data/data/com.agy/files/usr/bin/ffprobe",
        "/system/bin/ffprobe"
    ]
    for p in known_paths:
        if os.path.exists(p):
            return p
    return "ffprobe"

def get_output_base_dir() -> str:
    """Membaca base output direktori dari CONTENTSTUDIO_OUT_DIR atau fallback Android-safe."""
    env_out = os.environ.get("CONTENTSTUDIO_OUT_DIR")
    if env_out:
        return os.path.abspath(env_out)
    if os.path.exists("/sdcard"):
        return "/sdcard/ContentStudio/out"
    return os.path.join(get_root_dir(), "out")

def get_inbox_dir() -> str:
    """Membaca direktori inbox ContentStudio."""
    env_inbox = os.environ.get("CONTENTSTUDIO_INBOX_DIR")
    if env_inbox:
        return os.path.abspath(env_inbox)
    if os.path.exists("/sdcard"):
        return "/sdcard/ContentStudio/inbox"
    return os.path.join(get_root_dir(), "inbox")

def get_fonts_dir() -> str:
    """Membaca direktori fonts ContentStudio."""
    return os.path.join(get_root_dir(), "assets", "fonts")

def get_assets_dir() -> str:
    """Membaca direktori assets ContentStudio (memprioritaskan persistent storage jika ada)."""
    if os.path.exists("/sdcard/ContentStudio/assets") and os.access("/sdcard/ContentStudio/assets", os.W_OK):
        return "/sdcard/ContentStudio/assets"
    return os.path.join(get_root_dir(), "assets")

def get_workspaces_dir() -> str:
    """Membaca direktori workspaces ContentStudio (memprioritaskan persistent storage jika ada)."""
    if os.path.exists("/sdcard/ContentStudio/workspaces") and os.access("/sdcard/ContentStudio/workspaces", os.W_OK):
        return "/sdcard/ContentStudio/workspaces"
    return os.path.join(get_root_dir(), "workspaces")

def get_skills_dir() -> str:
    """Membaca direktori skills ContentStudio (memprioritaskan persistent storage jika ada)."""
    if os.path.exists("/sdcard/ContentStudio/skills") and os.access("/sdcard/ContentStudio/skills", os.W_OK):
        return "/sdcard/ContentStudio/skills"
    p_skills = os.path.join(get_root_dir(), "skills")
    if os.path.exists(p_skills):
        return p_skills
    return os.path.join(get_root_dir(), ".agents", "skills")

def get_cache_dir() -> str:
    """Membaca direktori cache ContentStudio."""
    return os.path.join(get_root_dir(), ".cache")

def resolve_path(path: str) -> str:
    """Mengatasi path Linux virtual /tmp/ yang dialihkan ke $TMPDIR pada Android."""
    if not path:
        return path
    if path.startswith("/tmp/") and not os.path.exists("/tmp"):
        rel = os.path.relpath(path, "/tmp")
        resolved = os.path.join(tempfile.gettempdir(), rel)
        os.makedirs(os.path.dirname(resolved), exist_ok=True)
        return resolved
    return os.path.abspath(path)

def load_runtime_env() -> Dict[str, str]:
    """Membaca environment variables dengan fallback ke .env di root ContentStudio."""
    env_vars = dict(os.environ)
    env_file = os.path.join(get_root_dir(), ".env")
    if os.path.exists(env_file):
        try:
            with open(env_file, "r", encoding="utf-8") as f:
                for line in f:
                    line = line.strip()
                    if not line or line.startswith("#") or "=" not in line:
                        continue
                    k, v = line.split("=", 1)
                    k = k.strip()
                    v = v.strip().strip("'\"")
                    if k and k not in env_vars:
                        env_vars[k] = v
                    elif k and not env_vars.get(k):
                        env_vars[k] = v
        except Exception:
            pass
    return env_vars


def atomic_write_text(path: str, content: str) -> bool:
    """Tulis file secara atomik (.tmp -> flush -> fsync -> rename)."""
    import json  # noqa: F401
    parent = os.path.dirname(os.path.abspath(path))
    if parent:
        os.makedirs(parent, exist_ok=True)
    tmp = f"{path}.{os.getpid()}.tmp"
    try:
        with open(tmp, "w", encoding="utf-8") as handle:
            handle.write(content)
            handle.flush()
            try:
                os.fsync(handle.fileno())
            except OSError:
                pass
        os.replace(tmp, path)
        return True
    except Exception:
        try:
            if os.path.exists(tmp):
                os.remove(tmp)
        except OSError:
            pass
        return False


def atomic_write_json(path: str, data: Any, indent: int = 2) -> bool:
    """Tulis JSON secara atomik (.tmp -> flush -> fsync -> rename)."""
    import json
    return atomic_write_text(path, json.dumps(data, indent=indent, ensure_ascii=False))


def redact_secrets(text: str, extra_secrets: Optional[Any] = None) -> str:
    """Sensor seluruh API key, Bearer token, dan ACCOUNT_ID:TOKEN dari teks/log/galat."""
    import re
    if not text:
        return ""
    out = str(text)
    if extra_secrets:
        for secret in extra_secrets:
            s = str(secret or "").strip()
            if len(s) >= 6:
                out = out.replace(s, "[REDACTED]")
                if ":" in s:
                    acct, tok = s.split(":", 1)
                    if len(acct.strip()) >= 6:
                        out = out.replace(acct.strip(), "[REDACTED_ACCOUNT]")
                    if len(tok.strip()) >= 6:
                        out = out.replace(tok.strip(), "[REDACTED_TOKEN]")
    patterns = [
        (r"(?i)(Bearer\s+)[A-Za-z0-9._~+/-]{8,}=*", r"\1[REDACTED]"),
        (r"\bgsk_[A-Za-z0-9_-]{8,}", "gsk_[REDACTED]"),
        (r"\bAIza[A-Za-z0-9_-]{12,}", "AIza[REDACTED]"),
        (r"\bsk-or-v1-[A-Za-z0-9_-]{8,}", "sk-or-v1-[REDACTED]"),
        (r"\bsk-[A-Za-z0-9_-]{12,}", "sk-[REDACTED]"),
        (r"\bnvapi-[A-Za-z0-9_-]{8,}", "nvapi-[REDACTED]"),
        # Cloudflare ACCOUNT_ID:TOKEN atau kredensial pasangan colon panjang
        (r"\b[0-9a-fA-F]{16,}:[A-Za-z0-9_=-]{12,}\b", "[REDACTED_ACCOUNT:TOKEN]"),
        (r"\b[A-Za-z0-9_-]{20,}:[A-Za-z0-9_=-]{16,}\b", "[REDACTED_CRED]"),
        # URL query key=...
        (r"(?i)([?&](?:key|api_key|token|access_token)=)[^&\s]+", r"\1[REDACTED]"),
    ]
    for pat, repl in patterns:
        out = re.sub(pat, repl, out)
    return out

