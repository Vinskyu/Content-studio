#!/usr/bin/env python3
"""Pembaca tautan nyata (URL Reader) untuk ContentStudio.

Tujuan: setiap tautan yang ditempel user benar-benar dibaca isinya sebelum
agen menjawab, bukan dikarang. Mendukung:

- Halaman web/artikel: ekstraksi teks bersih dari HTML (tanpa script/style).
- YouTube: metadata judul + kanal lewat oEmbed, deskripsi, dan transkrip
  (caption) bila tersedia.
- Respons JSON/teks biasa: dikembalikan apa adanya (dipotong).

Kegagalan (403, paywall, timeout, offline, halaman kosong) SELALU dilaporkan
jujur sebagai kegagalan. Tidak ada teks pengganti yang dikarang.
"""

from __future__ import annotations

import html
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from html.parser import HTMLParser
from typing import Any, Dict, List, Optional

USER_AGENT = (
    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) "
    "Chrome/122.0 Mobile Safari/537.36 ContentStudio/2.1"
)
URL_RE = re.compile(r"https?://[^\s<>\"'\)\]\}]+", re.IGNORECASE)
MAX_BYTES = 2_500_000
MAX_TEXT_CHARS = 12_000
SKIP_TAGS = {"script", "style", "noscript", "svg", "template", "iframe"}
BLOCK_TAGS = {
    "p", "div", "section", "article", "main", "header", "footer", "li", "ul", "ol",
    "h1", "h2", "h3", "h4", "h5", "h6", "br", "tr", "td", "th", "blockquote", "pre",
}


def extract_urls(text: str, limit: int = 5) -> List[str]:
    """Ambil URL unik dari teks user, urutan kemunculan dipertahankan."""
    out: List[str] = []
    for match in URL_RE.findall(text or ""):
        url = match.rstrip(".,;:!?)]}'\"")
        if url and url not in out:
            out.append(url)
        if len(out) >= limit:
            break
    return out


def _youtube_id(url: str) -> str:
    try:
        parsed = urllib.parse.urlparse(url)
    except Exception:
        return ""
    host = (parsed.netloc or "").lower().replace("www.", "")
    if host == "youtu.be":
        return (parsed.path or "").strip("/").split("/")[0]
    if host.endswith("youtube.com"):
        if parsed.path.startswith("/watch"):
            query = urllib.parse.parse_qs(parsed.query)
            return (query.get("v") or [""])[0]
        for prefix in ("/shorts/", "/embed/", "/live/"):
            if parsed.path.startswith(prefix):
                return parsed.path[len(prefix):].split("/")[0]
    return ""


class _TextExtractor(HTMLParser):
    """Ambil teks yang terlihat + judul + meta description."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.parts: List[str] = []
        self.title = ""
        self.description = ""
        self._skip_depth = 0
        self._in_title = False

    def handle_starttag(self, tag: str, attrs) -> None:
        tag = tag.lower()
        if tag in SKIP_TAGS:
            self._skip_depth += 1
            return
        if tag == "title":
            self._in_title = True
        if tag == "meta":
            data = {str(k).lower(): (v or "") for k, v in attrs}
            name = (data.get("name") or data.get("property") or "").lower()
            if name in ("description", "og:description", "twitter:description") and not self.description:
                self.description = data.get("content", "").strip()
        if tag in BLOCK_TAGS:
            self.parts.append("\n")

    def handle_endtag(self, tag: str) -> None:
        tag = tag.lower()
        if tag in SKIP_TAGS and self._skip_depth > 0:
            self._skip_depth -= 1
            return
        if tag == "title":
            self._in_title = False
        if tag in BLOCK_TAGS:
            self.parts.append("\n")

    def handle_data(self, data: str) -> None:
        if self._skip_depth > 0 or not data:
            return
        if self._in_title:
            self.title += data
            return
        self.parts.append(data)

    def text(self) -> str:
        raw = "".join(self.parts)
        lines = [re.sub(r"[ \t\u00a0]+", " ", line).strip() for line in raw.splitlines()]
        kept = [line for line in lines if line]
        # Buang baris navigasi yang sangat pendek dan berulang.
        seen = set()
        clean: List[str] = []
        for line in kept:
            if len(line) <= 2 and line.lower() in {"|", "•", "»", "«", "-"}:
                continue
            key = line.lower()
            if key in seen and len(line) < 60:
                continue
            seen.add(key)
            clean.append(line)
        return "\n".join(clean)


def _fetch(url: str, timeout: float = 15.0) -> Dict[str, Any]:
    request = urllib.request.Request(
        url,
        headers={
            "User-Agent": USER_AGENT,
            "Accept": "text/html,application/xhtml+xml,application/json;q=0.9,text/plain;q=0.8,*/*;q=0.5",
            "Accept-Language": "id-ID,id;q=0.9,en;q=0.8",
            "Accept-Encoding": "identity",
        },
    )
    with urllib.request.urlopen(request, timeout=timeout) as response:
        status = int(getattr(response, "status", 200) or 200)
        content_type = str(response.headers.get("Content-Type") or "").lower()
        raw = response.read(MAX_BYTES)
    charset = "utf-8"
    match = re.search(r"charset=([\w\-]+)", content_type)
    if match:
        charset = match.group(1)
    try:
        body = raw.decode(charset, errors="replace")
    except LookupError:
        body = raw.decode("utf-8", errors="replace")
    return {"status": status, "content_type": content_type, "body": body}


def _clean_youtube_text(value: Any) -> str:
    text = str(value or "").strip()
    return html.unescape(text)


def _youtube_transcript(video_id: str, timeout: float = 15.0) -> str:
    """Ambil transkrip dari captionTracks bila memang tersedia publik."""
    try:
        page = _fetch(f"https://www.youtube.com/watch?v={video_id}&hl=id", timeout=timeout)
    except Exception:
        return ""
    body = page.get("body") or ""
    marker = '"captionTracks":'
    idx = body.find(marker)
    if idx < 0:
        return ""
    start = body.find("[", idx)
    if start < 0:
        return ""
    depth = 0
    end = -1
    for pos in range(start, min(len(body), start + 200_000)):
        char = body[pos]
        if char == "[":
            depth += 1
        elif char == "]":
            depth -= 1
            if depth == 0:
                end = pos + 1
                break
    if end < 0:
        return ""
    try:
        tracks = json.loads(body[start:end])
    except Exception:
        return ""
    if not isinstance(tracks, list) or not tracks:
        return ""
    ordered = sorted(
        [t for t in tracks if isinstance(t, dict) and t.get("baseUrl")],
        key=lambda t: 0 if str(t.get("languageCode") or "").startswith("id") else 1,
    )
    if not ordered:
        return ""
    caption_url = str(ordered[0]["baseUrl"]).replace("\\u0026", "&")
    try:
        caption = _fetch(caption_url, timeout=timeout)
    except Exception:
        return ""
    xml_text = caption.get("body") or ""
    pieces = re.findall(r"<text[^>]*>(.*?)</text>", xml_text, flags=re.S)
    cleaned = []
    for piece in pieces:
        line = html.unescape(re.sub(r"<[^>]+>", " ", piece))
        line = re.sub(r"\s+", " ", line).strip()
        if line:
            cleaned.append(line)
    return " ".join(cleaned).strip()


def read_url(url: str, timeout: float = 15.0) -> Dict[str, Any]:
    """Baca satu tautan. Hasil selalu memuat `ok` dan alasan bila gagal."""
    url = (url or "").strip()
    result: Dict[str, Any] = {
        "ok": False, "url": url, "kind": "web", "title": "", "author": "",
        "text": "", "error": "", "truncated": False,
    }
    if not url.lower().startswith(("http://", "https://")):
        result["error"] = "Bukan URL http/https yang valid."
        return result

    video_id = _youtube_id(url)
    if video_id:
        result["kind"] = "youtube"
        try:
            oembed = _fetch(
                "https://www.youtube.com/oembed?format=json&url=" +
                urllib.parse.quote(f"https://www.youtube.com/watch?v={video_id}", safe=""),
                timeout=timeout,
            )
            meta = json.loads(oembed.get("body") or "{}")
            result["title"] = _clean_youtube_text(meta.get("title"))
            result["author"] = _clean_youtube_text(meta.get("author_name"))
        except Exception:
            pass
        transcript = _youtube_transcript(video_id, timeout=timeout)
        if transcript:
            result["text"] = transcript
            result["ok"] = True
            result["truncated"] = len(transcript) > MAX_TEXT_CHARS
            if result["truncated"]:
                result["text"] = transcript[:MAX_TEXT_CHARS]
            if not result["title"]:
                result["title"] = f"YouTube {video_id}"
            return result
        # Tanpa transkrip publik: jangan mengarang isi video.
        result["error"] = (
            "Video YouTube terdeteksi tetapi transkrip publik tidak tersedia/diblokir. "
            "Hanya metadata judul/kanal yang nyata; isi video tidak boleh dikarang."
        )
        result["ok"] = bool(result["title"])
        return result

    try:
        page = _fetch(url, timeout=timeout)
    except urllib.error.HTTPError as exc:
        result["error"] = f"HTTP {exc.code} saat mengambil tautan (kemungkinan diblokir/paywall)."
        return result
    except urllib.error.URLError as exc:
        result["error"] = f"Tautan tidak dapat dihubungi: {exc.reason}."
        return result
    except Exception as exc:
        result["error"] = f"Gagal membaca tautan: {exc.__class__.__name__}."
        return result

    body = page.get("body") or ""
    content_type = page.get("content_type") or ""
    if not body.strip():
        result["error"] = "Halaman kosong (tidak ada teks yang bisa dibaca)."
        return result

    if "json" in content_type:
        result["kind"] = "json"
        result["title"] = url
        result["text"] = body[:MAX_TEXT_CHARS]
        result["truncated"] = len(body) > MAX_TEXT_CHARS
        result["ok"] = True
        return result
    if "html" not in content_type and "xml" not in content_type:
        result["kind"] = "text"
        result["title"] = url
        result["text"] = body[:MAX_TEXT_CHARS]
        result["truncated"] = len(body) > MAX_TEXT_CHARS
        result["ok"] = True
        return result

    parser = _TextExtractor()
    try:
        parser.feed(body)
    except Exception:
        result["error"] = "Struktur HTML tidak dapat dibaca."
        return result
    text = parser.text()
    if not text.strip():
        result["error"] = "Teks halaman kosong (kemungkinan paywall/JS-only)."
        return result
    result["title"] = html.unescape(parser.title.strip())[:300] or url
    result["text"] = text
    result["truncated"] = len(text) > MAX_TEXT_CHARS
    if result["truncated"]:
        result["text"] = text[:MAX_TEXT_CHARS]
    result["ok"] = True
    return result


def read_urls(text: str, limit: int = 3, timeout: float = 15.0) -> List[Dict[str, Any]]:
    return [read_url(url, timeout=timeout) for url in extract_urls(text, limit=limit)]


def context_block(results: List[Dict[str, Any]]) -> str:
    """Blok konteks untuk disuntik ke system prompt agen."""
    if not results:
        return ""
    lines = ["[ISI TAUTAN NYATA YANG DIBACA SAAT INI]"]
    for item in results:
        url = item.get("url") or ""
        if item.get("ok") and item.get("text"):
            lines.append(f"TAUTAN: {url}")
            if item.get("title"):
                lines.append(f"Judul: {item['title']}")
            if item.get("author"):
                lines.append(f"Kanal/Sumber: {item['author']}")
            body = str(item.get("text") or "")
            lines.append("Isi nyata (dipotong bila panjang):")
            lines.append(body)
            if item.get("truncated"):
                lines.append("(Isi dipotong karena panjang.)")
            lines.append("")
        else:
            lines.append(f"TAUTAN GAGAL DIBACA: {url}")
            lines.append(f"Alasan: {item.get('error') or 'tidak diketahui'}")
            lines.append(
                "ATURAN: sampaikan kegagalan ini dengan jujur ke user. "
                "DILARANG mengarang judul, isi, atau kesimpulan tautan tersebut."
            )
            if item.get("title"):
                lines.append(f"Metadata nyata yang tersedia: {item['title']}")
            lines.append("")
    lines.append(
        "Gunakan hanya isi di atas sebagai fakta tautan. Bila user meminta hal yang "
        "tidak ada di isi tersebut, katakan tidak tersedia."
    )
    return "\n".join(lines).strip()


def cli_main(argv: Optional[List[str]] = None) -> int:
    args = list(sys.argv[1:] if argv is None else argv)
    if not args:
        print("Pemakaian: python3 engine/url_reader.py <url> [--json]", file=sys.stderr)
        return 2
    as_json = "--json" in args
    urls = [a for a in args if not a.startswith("--")]
    results = [read_url(u) for u in urls]
    if as_json:
        print(json.dumps(results, indent=2, ensure_ascii=False))
    else:
        print(context_block(results))
    return 0 if all(r.get("ok") for r in results) else 1


if __name__ == "__main__":
    raise SystemExit(cli_main())
