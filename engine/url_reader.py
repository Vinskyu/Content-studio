#!/usr/bin/env python3
"""
ContentStudio Pembaca Link Nyata & Riset Mandiri (engine/url_reader.py)
V3.7 - Ekstraksi web/artikel dan metadata video/sosial media, plus kejujuran
mengingat kegagalan baca (403/paywall/timeout/offline) tanpa mengarang isi/topik.

Modul stdlib murni + urllib; tidak bergantung pada provider LLM.
"""

import os
import re
import json
import html
import urllib.request
import urllib.parse
import urllib.error
import ssl
from typing import Any, Dict, List, Optional, Tuple

from engine.runtime import get_root_dir, load_runtime_env

# ============================================================================
# Helper HTTP umum
# ============================================================================

USER_AGENTS = [
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 "
    "(KHTML, like Gecko) Version/17.4 Safari/605.1.15",
]

_TIMEOUT_READ = 15.0
_TIMEOUT_CONNECT = 8.0


def _http_get(
    url: str,
    timeout: float = _TIMEOUT_READ,
    follow_redirects: bool = True,
    accept: str = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
) -> Tuple[Optional[str], Optional[str], int]:
    """
    Return (body_or_none, final_url_or_none, status).
    body berisi teks respons jika berhasil; None bila gagal koneksi/HTTP.
    """
    headers = {
        "User-Agent": USER_AGENTS[0],
        "Accept": accept,
        "Accept-Language": "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7",
    }
    if not follow_redirects:
        headers["Cache-Control"] = "no-cache"

    ctx = ssl.create_default_context()
    ctx.set_flags(ssl.OP_NO_COMPILE) if hasattr(ctx, "set_flags") else None

    req = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout, context=ctx) as resp:
            code = getattr(resp, "status", 200)
            final = resp.geturl() or url
            raw = resp.read()
            charset = _detect_charset(resp.headers, raw)
            body = raw.decode(charset or "utf-8", errors="replace")
            return body, final, code
    except urllib.error.HTTPError as exc:
        try:
            body_exc = exc.read()
            code = exc.code
            final = exc.url or url
            return None, final, code
        except Exception:
            return None, url, getattr(exc, "code", 0)
    except Exception:
        return None, url, 0


def _detect_charset(headers: Any, raw: bytes) -> Optional[str]:
    # dari header content-type
    ct = headers.get("Content-Type") or ""
    m = re.search(r"charset=([A-Za-z0-9_-]+)", ct, re.IGNORECASE)
    if m:
        return m.group(1).strip()
    # meta charset di HTML
    head = raw[:4096].decode("utf-8", errors="ignore")
    m = re.search(r"<meta[^>]+charset=['\"]?([^'\">\s]+)", head, re.IGNORECASE)
    if m:
        return m.group(1).strip()
    return None


def _strip_tags(text: str) -> str:
    # hilangkan tag HTML tapi jaga paragraph spacing
    text = re.sub(r"<script[^>]*>[\s\S]*?</script>", " ", text, flags=re.IGNORECASE)
    text = re.sub(r"<style[^>]*>[\s\S]*?</style>", " ", text, flags=re.IGNORECASE)
    text = re.sub(r"<noscript[^>]*>[\s\S]*?</noscript>", " ", text, flags=re.IGNORECASE)
    text = re.sub(r"<[^>]+>", " ", text)
    text = html.unescape(text)
    text = re.sub(r"[ \t]+", " ", text)
    text = re.sub(r"\n{3,}", "\n\n", text)
    return text.strip()


def _meta_field(raw: str, name: str, default: str = "") -> str:
    m = re.search(
        rf"<meta\s+(?:name|property)=['\"]{name}['\"][^>]+content=['\"]([^'\"]*)['\"]",
        raw,
        re.IGNORECASE,
    )
    if not m:
        m = re.search(
            rf"<meta\s+content=['\"]([^'\"]*)['\"][^>]+(?:name|property)=['\"]{name}['\"]",
            raw,
            re.IGNORECASE,
        )
    return m.group(1).strip() if m else default


def _og_field(raw: str, name: str, default: str = "") -> str:
    m = re.search(
        rf"<meta\s+property=['\"]og:{name}['\"][^>]+content=['\"]([^'\"]*)['\"]",
        raw,
        re.IGNORECASE,
    )
    if not m:
        m = re.search(
            rf"<meta\s+content=['\"]([^'\"]*)['\"][^>]+property=['\"]og:{name}['\"]",
            raw,
            re.IGNORECASE,
        )
    return m.group(1).strip() if m else default


def _first_paragraph(raw: str) -> str:
    m = re.search(r"<p[^>]*>([\s\S]*?)</p>", raw, re.IGNORECASE)
    if m:
        return _strip_tags(m.group(1))
    return ""


def _readable_text_block(raw: str) -> str:
    """
    Ekstraksi teks bersih: pilih isi utama dari article/tag, atau gabungan
    paragraf terbesar. Buang script/style.
    """
    text = _strip_tags(raw)
    # Prioritaskan konten artikel bila tersedia
    article_m = re.search(r"<article[\s\S]*?</article>", raw, re.IGNORECASE)
    if article_m:
        article_text = _strip_tags(article_m.group(0))
        if len(article_text) > len(text) * 0.4:
            text = article_text
    # Jika terlalu pendek, coba gabung paragraf
    paragraphs = re.findall(r"<p[^>]*>([\s\S]*?)</p>", raw, re.IGNORECASE)
    if paragraphs:
        cleaned = [_strip_tags(p) for p in paragraphs]
        cleaned = [c for c in cleaned if len(c) > 40]
        if cleaned:
            joined = "\n\n".join(cleaned)
            if len(joined) > len(text):
                text = joined
    return text


# ============================================================================
# Deteksi jenis sumber
# ============================================================================

YOUTUBE_DOMAINS = ("youtube.com", "youtu.be", "www.youtube.com")
_SHORT_VIDEO_DOMAINS = ("tiktok.com", "v.tiktok.com", "x.com", "instagram.com",
                        "facebook.com", "fb.watch", "threads.net")


def classify_source(url: str) -> str:
    """Kembalikan satu-satunya label: 'web' | 'youtube' | 'short_video' | 'unknown'."""
    u = urllib.parse.urlparse(url)
    scheme = (u.scheme or "").lower()
    host = (u.netloc or "").lower()
    if not host or scheme not in ("http", "https"):
        return "unknown"
    if any(d in host for d in YOUTUBE_DOMAINS):
        return "youtube"
    if any(d in host for d in _SHORT_VIDEO_DOMAINS):
        return "short_video"
    return "web"


# ============================================================================
# Pembaca Web / Artikel
# ============================================================================

def read_web_page(url: str) -> Dict[str, Any]:
    """
    Ekstrak judul, meta description, dan isi teks bersih (buang script/style).
    Laporkan jujur bila gagal.
    """
    body, final_url, status = _http_get(url, accept="text/html,application/xhtml+xml")
    if body is None:
        return {
            "status": "error",
            "source": "web",
            "url": url,
            "final_url": final_url,
            "status_code": status,
            "title": "",
            "description": "",
            "text": "",
            "error": _http_error_summary(status, url),
            "partial": {},
        }

    raw = body
    title = _meta_field(raw, "title") or _og_field(raw, "title") or ""
    if not title:
        m = re.search(r"<title[^>]*>([\s\S]*?)</title>", raw, re.IGNORECASE)
        if m:
            title = _strip_tags(m.group(1))

    description = (_meta_field(raw, "description") or _og_field(raw, "description")
                   or _first_paragraph(raw) or "")
    text = _readable_text_block(raw)

    return {
        "status": "ok",
        "source": "web",
        "url": url,
        "final_url": final_url,
        "status_code": status,
        "title": _clean_line(title),
        "description": _clean_line(description),
        "text": text[:20000],
        "partial": {"text_length": len(text)},
        "error": None,
    }


# ============================================================================
# Pembaca YouTube / Video (metadata + transkrip publik bersih, opsional keyframe)
# ============================================================================

def _youtube_video_id(url: str) -> Optional[str]:
    u = urllib.parse.urlparse(url)
    host = (u.netloc or "").lower()
    path = u.path
    qs = urllib.parse.parse_qs(u.query)

    if host in ("youtu.be",):
        v = path.lstrip("/")
        if v and "/" not in v:
            return v.split("?")[0]
    if "youtube.com" in host:
        if path == "/watch":
            for val in qs.get("v", []):
                if val and len(val) == 11:
                    return val
        if path.startswith("/embed/") or path.startswith("/v/"):
            cand = path.split("/")[-1]
            if cand and len(cand) == 11:
                return cand
        if path == "/shorts":
            for val in qs.get("v", []):
                if val and len(val) == 11:
                    return val
    return None


def _youtube_noembed(url: str) -> Dict[str, Any]:
    """
    Metadata via noembed.com (publik, tanpa key). fallback ke parse manual
    bila tidak tersedia.
    """
    noembed_url = f"https://noembed.com/embed?url={urllib.parse.quote(url, safe='')}"
    body, final, status = _http_get(noembed_url, accept="application/json")
    if body and status == 200:
        try:
            data = json.loads(body)
            return {
                "status": "ok",
                "provider": "noembed",
                "title": _clean_line(data.get("title", "")),
                "description": _clean_line(data.get("description", "") or data.get("description", "")),
                "author_name": _clean_line(data.get("author_name", "") or ""),
                "author_url": data.get("author_url", ""),
                "thumbnail": data.get("thumbnail_url", ""),
                "image": data.get("thumbnail_url", ""),
                "html": "",
                "url": url,
                "final_url": final,
                "status_code": status,
                "partial": {"via": "noembed"},
                "error": None,
            }
        except Exception:
            pass
    return _youtube_fallback_metadata(url)


def _youtube_fallback_metadata(url: str) -> Dict[str, Any]:
    """
    Parse manual thumbnail/title dari halaman YouTube bila noembed gagal.
    Transkrip tidak diambil di sini (dipisah ke read_youtube_caption).
    """
    # Coba ambil halaman YouTube (biasanya berhasil tanpa auth).
    body, final_url, status = _http_get(url, accept="text/html")
    if body is None:
        return {
            "status": "error",
            "source": "youtube",
            "url": url,
            "final_url": final_url,
            "status_code": status,
            "title": "",
            "description": "",
            "author_name": "",
            "thumbnail": "",
            "image": "",
            "html": "",
            "partial": {},
            "error": _http_error_summary(status, url),
        }

    title = _og_field(body, "title") or _meta_field(body, "title") or ""
    desc = (_og_field(body, "description") or _meta_field(body, "description") or "")
    author = _og_field(body, "video.author") or ""
    thumb = (_og_field(body, "thumbnail") or _og_field(body, "video.thumbnail") or "")
    if not thumb:
        m = re.search(r'\"thumbnailUrl\":\"([^\"]+)\"', body)
        if m:
            thumb = m.group(1)
    if not thumb:
        m = re.search(r'<meta property=\"og:image\"[^>]+content=[\'"]([^\'"]+)[\'"]', body, re.IGNORECASE)
        if m:
            thumb = m.group(1)

    return {
        "status": "ok",
        "source": "youtube",
        "url": url,
        "final_url": final_url,
        "status_code": status,
        "title": _clean_line(title),
        "description": _clean_line(desc),
        "author_name": _clean_line(author),
        "thumbnail": thumb,
        "image": thumb,
        "html": "",
        "partial": {"via": "manual_parse"},
        "error": None,
    }


def read_youtube_video(url: str, include_caption: bool = True) -> Dict[str, Any]:
    """
    Metadata lengkap (judul, deskripsi, kanal, tag) untuk video YouTube.
    caption/transkrip publik bersih HANYA diambil jika memang berisi ucapan
    relevan; transkrip kosong/acak pada video musik/ambient/proses visual
    diabaikan.
    """
    vid = _youtube_video_id(url)
    if not vid:
        return {
            "status": "error",
            "source": "youtube",
            "url": url,
            "title": "",
            "description": "",
            "author_name": "",
            "tags": [],
            "caption": "",
            "caption_status": "skipped",
            "error": "Tidak bisa mengekstrak video ID dari URL.",
        }

    # Metadata via noembed (terbaik), fallback parse manual
    meta = _youtube_noembed(url)
    if meta.get("status") != "ok":
        meta = _youtube_fallback_metadata(url)

    caption = ""
    caption_status = "skipped"
    caption_clean = True
    if include_caption:
        cap_res = read_youtube_caption(vid, url)
        if cap_res.get("status") == "ok" and cap_res.get("caption"):
            caption = cap_res["caption"]
            caption_status = "ok"
            # Tandai bila transkrip terlihat kosong/acak (panjang pendek, atau
            # banyak huruf tak membentuk kata)
            words = len(re.findall(r"[A-Za-zId\u00C0-\u024F]{3,}", caption))
            if len(caption) < 40 or words < 2:
                caption_status = "empty_or_noisy"
                caption_clean = False
        elif cap_res.get("status") == "error":
            caption_status = "error"
        else:
            caption_status = "not_available"

    tags = []
    if meta.get("status") == "ok":
        # noembed tidak selalu tag; coba videoDetails via oembed-ish? skip
        pass

    return {
        "status": meta.get("status", "error"),
        "source": "youtube",
        "url": url,
        "final_url": meta.get("final_url", url),
        "status_code": meta.get("status_code"),
        "title": meta.get("title", ""),
        "description": meta.get("description", ""),
        "author_name": meta.get("author_name", ""),
        "author_url": meta.get("author_url", ""),
        "thumbnail": meta.get("thumbnail", ""),
        "image": meta.get("image", ""),
        "tags": tags,
        "caption": caption,
        "caption_status": caption_status,
        "caption_clean": caption_clean,
        "partial": {"video_id": vid, "via": meta.get("partial", {}).get("via", "manual")},
        "error": meta.get("error"),
    }


def read_youtube_caption(video_id: str, source_url: str = "") -> Dict[str, Any]:
    """
    Ambil caption/transkrip publik via YouTube-hosted sub (contoh:
    https://www.youtube.com/api/timedtext?...).
    Hanya return transkrip jika ada; jangan buat transkrip kosong.
    """
    # Pendekatan umum: coba feed caption via oEmbed? Tidak ada. 
    # Kami menggunakan endpoint transkrip publik (bukan autentikasi).
    url = (
        f"https://www.youtube.com/api/timedtext?"
        f"v={video_id}&type=asr&lang=id&name="
    )
    body, final, status = _http_get(url, accept="application/xml,text/plain")
    if body is None:
        # Coba tanpa bahasa (auto)
        body2, _, status2 = _http_get(
            f"https://www.youtube.com/api/timedtext?votes=up&lang=en&v={video_id}",
            accept="application/xml,text/plain",
        )
        if body2 is None:
            return {"status": "error", "source": "youtube_caption", "error": "Gagal mengambil caption."}
        body = body2
        status = status2

    # Parse XML transkrip Youtube (format SSML sederhana)
    caption = _parse_youtube_caption_xml(body)
    if not caption:
        return {"status": "not_available", "source": "youtube_caption", "error": "Transkrip tidak ditemukan/diawali kosong.", "caption": ""}
    return {"status": "ok", "source": "youtube_caption", "caption": caption, "url": source_url or f"https://youtube.com/watch?v={video_id}", "final_url": final, "status_code": status}


def _parse_youtube_caption_xml(body: str) -> str:
    """Ekstrak teks dari XML transkrip YouTube (body berisi <transcript>)."""
    if not body or not isinstance(body, str):
        return ""
    # gabungkan semua teks di dalam <text>...</text>
    texts = re.findall(r"<text[^>]*>([\s\S]*?)</text>", body, re.IGNORECASE)
    if not texts:
        return ""
    cleaned = []
    for t in texts:
        t_clean = html.unescape(t).strip()
        if t_clean:
            cleaned.append(t_clean)
    return "\n".join(cleaned).strip()


# ============================================================================
# Short-video / sosial media (metadata dasar, transkrip bila ada & relevan)
# ============================================================================

def read_short_video(url: str) -> Dict[str, Any]:
    """
    Metadata dasar video TikTok/Reels/Threads/fb.watch.
    Kebanyakan tautan pendek tanpa API publik mudah; kami coba resolve redirect
    dan ekstrak judul/meta dari halaman bila tersedia.
    """
    body, final_url, status = _http_get(url, accept="text/html,application/json")
    title = ""
    description = ""
    partial = {}

    if body is None:
        return {
            "status": "error",
            "source": "short_video",
            "url": url,
            "final_url": final_url,
            "status_code": status,
            "title": "",
            "description": "",
            "author_name": "",
            "tags": [],
            "caption": "",
            "partial": {},
            "error": _http_error_summary(status, url),
        }

    # Coba judul via og
    title = _og_field(body, "title") or _meta_field(body, "title") or ""
    description = _og_field(body, "description") or _meta_field(body, "description") or ""
    author = _og_field(body, "video.author") or _og_field(body, "author") or ""

    # Transkrip: biasanya tidak tersedia publik; beri status not_available
    return {
        "status": "ok",
        "source": "short_video",
        "url": url,
        "final_url": final_url,
        "status_code": status,
        "title": _clean_line(title),
        "description": _clean_line(description),
        "author_name": _clean_line(author),
        "tags": [],
        "caption": "",
        "caption_status": "not_available",
        "partial": {"via": "meta_extract"},
        "error": None,
    }


# ============================================================================
# Riset mandiri: satu fungsi puncak yang mencoba sumber sesuai jenis URL
# ============================================================================

def read_url(url: str, include_caption: bool = True) -> Dict[str, Any]:
    """
    Pintu masuk riset mandiri: deteksi jenis sumber, lalu ekstrak sesuai
    protokolnya.

    ATURAN KEJUJURAN: jika gagal, laporkan bagian mana yang berhasil & gagal
    tanpa mengarang isi/topik.
    """
    try:
        kind = classify_source(url)
        if kind == "unknown":
            return {
                "status": "error",
                "source_type": "unknown",
                "url": str(url or ""),
                "message": f"Tautan tidak valid / bukan http(s): {url!r}. Tidak ada isi yang dikarang.",
            }
        if kind == "youtube":
            return read_youtube_video(url, include_caption=include_caption)
        if kind == "short_video":
            return read_short_video(url)
        return read_web_page(url)
    except Exception as e:
        return {
            "status": "error",
            "source_type": classify_source(url),
            "url": str(url or ""),
            "message": f"Gagal membaca tautan: {e}",
        }


def _http_error_summary(status: int, url: str) -> str:
    if status == 403:
        return f"Akses ditolak (403) untuk {url}."
    if status == 402:
        return f"Tak dapat diproses (402/paywall) untuk {url}."
    if status == 404:
        return f"Halaman tidak ditemukan (404) untuk {url}."
    if status == 429:
        return f"Terlalu banyak permintaan (429) untuk {url}."
    if status == 0:
        return f"Gagal koneksi/timeout/offline untuk {url}."
    if status >= 500:
        return f"Server error ({status}) untuk {url}."
    return f"HTTP {status} untuk {url}."


def _clean_line(text: str) -> str:
    text = _strip_tags(text) if text and "<" in text else text
    text = html.unescape(text or "")
    text = re.sub(r"[ \t]+", " ", text)
    text = re.sub(r"\n{2,}", " ", text)
    return text.strip()


# ============================================================================
# Contoh CLI (bukan bagian dari runtime Android)
# ============================================================================

def cli_main(argv: Optional[List[str]] = None) -> int:
    import argparse
    parser = argparse.ArgumentParser(prog="url_reader.py", description="ContentStudio URL Reader & Riset Mandiri V3.7")
    parser.add_argument("url", nargs="?", help="URL yang akan dibaca")
    parser.add_argument("--no-caption", action="store_true", help="Untuk video: jangan ambil caption")
    args = parser.parse_args(argv if argv is not None else sys.argv[1:])
    if not args.url:
        parser.print_help()
        return 1
    include_caption = not args.no_caption
    res = read_url(args.url, include_caption=include_caption)
    print(json.dumps(res, indent=2, ensure_ascii=False))
    return 0 if res.get("status") == "ok" else 1


if __name__ == "__main__":
    import sys
    sys.exit(cli_main() or 0)
