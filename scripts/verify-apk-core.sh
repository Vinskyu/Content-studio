#!/bin/sh
# Verifikasi KERAS: APK harus membawa assets/studio-core.zip yang berisi source
# Python terbaru (engine/url_reader.py, engine/llm_hub.py, AGENTS.md).
# Dipakai di CI setelah assembleDebug dan bisa dijalankan lokal:
#   sh scripts/verify-apk-core.sh android/app/build/outputs/apk/debug/app-debug.apk
set -e
APK="${1:-android/app/build/outputs/apk/debug/app-debug.apk}"
if [ ! -f "$APK" ]; then
  echo "[verify] APK tidak ditemukan: $APK" >&2
  exit 1
fi
python3 - "$APK" <<'PY'
import hashlib
import io
import sys
import zipfile

apk_path = sys.argv[1]
REQUIRED = [
    "engine/url_reader.py",
    "engine/llm_hub.py",
    "engine/task_router.py",
    "engine/context_manager.py",
    "engine/provider_config.py",
    "AGENTS.md",
]

with zipfile.ZipFile(apk_path) as apk:
    names = apk.namelist()
    if "assets/studio-core.zip" not in names:
        print("[verify] GAGAL: APK tidak memuat assets/studio-core.zip", file=sys.stderr)
        sys.exit(1)
    blob = apk.read("assets/studio-core.zip")

print(f"[verify] APK: {apk_path}")
print(f"[verify] assets/studio-core.zip bytes={len(blob)} sha256={hashlib.sha256(blob).hexdigest()}")

with zipfile.ZipFile(io.BytesIO(blob)) as core:
    entries = sorted(core.namelist())
    missing = [name for name in REQUIRED if name not in entries]
    if missing:
        print("[verify] GAGAL: file wajib tidak ada di studio-core.zip: " + ", ".join(missing),
              file=sys.stderr)
        sys.exit(1)
    for name in REQUIRED:
        digest = hashlib.sha256(core.read(name)).hexdigest()
        print(f"[verify] core {name} sha256={digest}")
    print(f"[verify] total entri studio-core.zip = {len(entries)}")
    print("[verify] contoh entri: " + ", ".join(entries[:12]))
print("[verify] OK: APK membawa studio-core.zip dari source terbaru")
PY
