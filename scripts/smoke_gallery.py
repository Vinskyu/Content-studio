#!/usr/bin/env python3
"""Live smoke-test HTTP Galeri 3 Tingkat (Tahap C).

Menjalankan studio-bridge.js pada HOME sementara (tidak menyentuh repo),
lalu menguji Tingkat 1/2/3, album, paginasi, reuse tanpa duplikasi fisik,
proteksi hapus (blocked/detach/delete_permanent), 0 sampah, dan tool agen
on-demand.
"""

import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BRIDGE = os.path.join(REPO, "android", "app", "src", "main", "assets", "studio-bridge.js")
PORT = 18951
BASE = f"http://127.0.0.1:{PORT}"

PASSED = []
FAILED = []


def check(name, condition, detail=""):
    if condition:
        PASSED.append(name)
        print(f"PASS  {name}")
    else:
        FAILED.append(name)
        print(f"FAIL  {name}  {detail}")


def http(method, path, body=None, timeout=60):
    data = None
    headers = {"Accept": "application/json"}
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"
    req = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as res:
            raw = res.read().decode("utf-8", "replace")
            try:
                return res.status, json.loads(raw)
            except Exception:
                return res.status, {"raw": raw}
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw}


def write(path, data=b"x"):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(data)
    return path


def seed(root):
    ws = os.path.join(root, "workspaces")
    for name in ("kanal", "lain"):
        os.makedirs(os.path.join(ws, name), exist_ok=True)
        with open(os.path.join(ws, name, "workspace.json"), "w", encoding="utf-8") as f:
            json.dump({"version": 1, "name": name, "rules": "gaya ringkas",
                       "rules_version": 1, "reference_anchors": []}, f)
    for w, p in (("kanal", "ProyekA"), ("kanal", "ProyekB"), ("lain", "ProyekC")):
        pdir = os.path.join(ws, w, "projects", p)
        os.makedirs(pdir, exist_ok=True)
        with open(os.path.join(pdir, "project.json"), "w", encoding="utf-8") as f:
            json.dump({"name": p, "workspace": w, "title": p, "aspect_ratio": "9:16",
                       "media_refs": []}, f)
    bahan = write(os.path.join(ws, "kanal", "projects", "ProyekA", "assets", "bahan.jpg"))
    write(os.path.join(ws, "kanal", "projects", "ProyekA", "renders", "hasil.mp4"))
    write(os.path.join(ws, "kanal", "projects", "ProyekA", "assets", "klip2.mp4"))
    write(os.path.join(ws, "kanal", "projects", "ProyekA", "assets", "thumb_bahan.jpg"))
    write(os.path.join(ws, "kanal", "projects", "ProyekA", "assets", "notes.txt"))
    write(os.path.join(ws, "kanal", "projects", "ProyekA", "cache", "chunk.json"))
    write(os.path.join(ws, "kanal", "projects", "ProyekA", "_attachments", "a.png"))
    write(os.path.join(ws, "kanal", "projects", "ProyekA", "assets", "contact_sheet.jpg"))
    write(os.path.join(ws, "lain", "projects", "ProyekC", "assets", "video.mp4"))
    write(os.path.join(root, "library", "media", "raw", "bersama.jpg"))
    return bahan


JUNK = ("thumb_", "contact_sheet", ".json", ".txt", ".md", ".py", ".log", "_attachments", "cache", "tmp/")


def assert_clean(label, items):
    bad = []
    for item in items:
        blob = (str(item.get("name", "")) + " " + str(item.get("relative_path", ""))).lower()
        if any(token in blob for token in JUNK):
            bad.append(blob)
    check(f"0 sampah internal — {label}", not bad, str(bad[:3]))


def main():
    home = tempfile.mkdtemp(prefix="cs_gallery_smoke_")
    cs = os.path.join(home, "ContentStudio")
    os.makedirs(cs, exist_ok=True)
    shutil.copytree(os.path.join(REPO, "engine"), os.path.join(cs, "engine"),
                    ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))
    bahan = seed(cs)

    env = dict(os.environ)
    env["HOME"] = home
    env["PORT"] = str(PORT)
    env["PYTHONPATH"] = cs
    proc = subprocess.Popen(
        ["node", BRIDGE],
        cwd=cs,
        env=env,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
    )
    try:
        ready = False
        for _ in range(60):
            try:
                status, body = http("GET", "/health", timeout=3)
                if status == 200:
                    ready = True
                    break
            except Exception:
                pass
            if proc.poll() is not None:
                break
            time.sleep(0.5)
        if not ready:
            out = ""
            try:
                out = proc.stdout.read() if proc.stdout else ""
            except Exception:
                pass
            print("Bridge gagal siap:\n" + out[-2000:])
            return 1

        # ── Tingkat 2: isolasi Workspace + Album + paginasi ──────────────
        st, page1 = http("GET", "/api/workspace/gallery?workspace=kanal&offset=0&limit=2")
        check("T2 HTTP 200", st == 200, str(st))
        check("T2 album lengkap", {"semua_hasil_jadi", "semua_bahan_mentah", "project:ProyekA"}
              <= {a.get("id") for a in page1.get("albums", [])}, str(page1.get("albums")))
        check("T2 halaman pertama 2 item", len(page1.get("items", [])) == 2, str(page1.get("total")))
        check("T2 has_more benar", page1.get("has_more") is True)
        check("T2 total 3", page1.get("total") == 3, str(page1.get("total")))
        check("T2 terisolasi Workspace", all(i.get("workspace") == "kanal" for i in page1.get("items", [])))
        st, page2 = http("GET", "/api/workspace/gallery?workspace=kanal&offset=2&limit=2")
        check("T2 halaman kedua 1 item", len(page2.get("items", [])) == 1, str(len(page2.get("items", []))))
        check("T2 halaman terakhir has_more false", page2.get("has_more") is False)
        assert_clean("Tingkat 2", page1.get("items", []) + page2.get("items", []))

        # ── Tingkat 1: global + album lintas Workspace ───────────────────
        st, glob = http("GET", "/api/gallery/global?limit=24")
        check("T1 HTTP 200", st == 200, str(st))
        check("T1 total 5", glob.get("total") == 5, str(glob.get("total")))
        check("T1 album Workspace", "workspace:kanal" in {a.get("id") for a in glob.get("albums", [])})
        check("T1 mencakup library bersama", any(i.get("source") == "library" for i in glob.get("items", [])))
        st, lain = http("GET", "/api/gallery/global?album=workspace:lain")
        check("T1 filter album Workspace lain", lain.get("total") == 1, str(lain.get("total")))
        assert_clean("Tingkat 1", glob.get("items", []))

        # ── Tingkat 3: media Project ─────────────────────────────────────
        st, pm = http("GET", "/api/workspace/project/media?workspace=kanal&project=ProyekB")
        check("T3 HTTP 200", st == 200, str(st))
        check("T3 awal kosong", pm.get("total") == 0, str(pm.get("total")))
        assert_clean("Tingkat 3", pm.get("items", []))

        # ── Reuse tanpa duplikasi fisik ──────────────────────────────────
        st, reuse = http("POST", "/api/gallery/reuse", {
            "source_path": bahan, "target_workspace": "kanal", "target_project": "ProyekB"
        })
        check("Reuse HTTP 200", st == 200, str(st))
        check("Reuse ok tanpa salin", reuse.get("status") == "ok" and reuse.get("copied") is False, str(reuse))
        check("File asli tetap ada", os.path.isfile(bahan))
        copied = [f for _r, _d, files in os.walk(os.path.join(cs, "workspaces/kanal/projects/ProyekB"))
                  for f in files if f == "bahan.jpg"]
        check("0 duplikasi file fisik", not copied, str(copied))
        st, pm2 = http("GET", "/api/workspace/project/media?workspace=kanal&project=ProyekB")
        check("T3 menampilkan referensi", pm2.get("total") == 1 and pm2.get("references"), str(pm2.get("total")))

        # ── Proteksi hapus ──────────────────────────────────────────────
        st, refs = http("GET", "/api/gallery/references?path=" + urllib.request.quote(bahan))
        check("Laporan referensi", refs.get("count") == 1, str(refs))
        st, blocked = http("DELETE", "/api/gallery/media", {
            "paths": [bahan], "workspace": "kanal", "project": "ProyekA", "mode": "delete_permanent"
        })
        check("Hapus permanen diblokir", blocked.get("status") == "blocked", str(blocked.get("status")))
        check("referenced_by dikembalikan", len(blocked.get("referenced_by") or []) == 1,
              str(blocked.get("referenced_by")))
        check("File tidak terhapus saat diblokir", os.path.isfile(bahan))

        st, detach = http("DELETE", "/api/gallery/media", {
            "paths": [bahan], "workspace": "kanal", "project": "ProyekB", "mode": "detach"
        })
        check("Detach berhasil", detach.get("status") == "ok" and os.path.isfile(bahan), str(detach.get("status")))
        st, permanent = http("DELETE", "/api/gallery/media", {
            "paths": [bahan], "workspace": "kanal", "project": "ProyekA", "mode": "delete_permanent"
        })
        check("Hapus permanen setelah detach", permanent.get("status") == "ok" and not os.path.isfile(bahan),
              str(permanent.get("status")))

        # ── Tool agen on-demand ─────────────────────────────────────────
        st, search = http("GET", "/api/gallery/search?workspace=kanal&scope=workspace&limit=1")
        check("Tool agen HTTP 200", st == 200, str(st))
        check("Tool agen membatasi hasil", search.get("returned") == 1, str(search.get("returned")))
        check("Tool agen menandai on-demand", "prompt" in str(search.get("note", "")))
        assert_clean("Tool agen", search.get("items", []))
    finally:
        try:
            proc.terminate()
            proc.wait(timeout=10)
        except Exception:
            try:
                proc.kill()
            except Exception:
                pass
        shutil.rmtree(home, ignore_errors=True)

    print(f"\n{len(PASSED)} lulus, {len(FAILED)} gagal")
    return 0 if not FAILED else 1


if __name__ == "__main__":
    sys.exit(main())
