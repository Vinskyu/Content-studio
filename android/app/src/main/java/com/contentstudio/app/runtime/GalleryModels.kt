package com.contentstudio.app.runtime

import org.json.JSONArray
import org.json.JSONObject

/** Satu Album pada Galeri (3 tingkat). */
data class GalleryAlbum(
    val id: String,
    val title: String,
    val kind: String,
    val count: Int
)

/** Satu media galeri (Tingkat 1/2/3). */
data class GalleryItem(
    val path: String,
    val name: String,
    val bucket: String,
    val type: String,
    val ratio: String,
    val project: String,
    val workspace: String,
    val sizeBytes: Long,
    val referenced: Boolean = false,
    val exists: Boolean = true
)

/** Halaman galeri berpaginasi (default 24 item). */
data class GalleryPage(
    val albums: List<GalleryAlbum> = emptyList(),
    val items: List<GalleryItem> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = GalleryPaging.PAGE_SIZE,
    val hasMore: Boolean = false,
    val level: Int = 1
)

/** Hasil proteksi hapus dari backend. */
data class GalleryDeleteResult(
    val status: String,
    val blocked: Boolean,
    val referencedBy: List<String>,
    val deleted: List<String>,
    val message: String
)

enum class GalleryDeleteChoice { DETACH, DELETE_PERMANENT }

/** Konversi path absolut galeri menjadi path runtime (relatif root ContentStudio). */
object GalleryPaths {
    fun toRuntimePath(path: String): String {
        val norm = path.replace('\\', '/').trim()
        if (norm.isEmpty()) return ""
        for (marker in listOf("/workspaces/", "/library/")) {
            val i = norm.indexOf(marker)
            if (i >= 0) return norm.substring(i + 1)
        }
        return norm.trimStart('/')
    }
}

/** Parsing + aturan paginasi murni (JVM-testable, tanpa Android). */
object GalleryPaging {

    const val PAGE_SIZE = 24

    fun parsePage(obj: JSONObject?): GalleryPage {
        if (obj == null) return GalleryPage()
        val albums = mutableListOf<GalleryAlbum>()
        val albumArr = obj.optJSONArray("albums") ?: JSONArray()
        for (i in 0 until albumArr.length()) {
            val a = albumArr.optJSONObject(i) ?: continue
            val id = a.optString("id")
            if (id.isBlank()) continue
            albums.add(
                GalleryAlbum(
                    id = id,
                    title = a.optString("title").ifBlank { id },
                    kind = a.optString("kind"),
                    count = a.optInt("count", 0)
                )
            )
        }
        val items = mutableListOf<GalleryItem>()
        val itemArr = obj.optJSONArray("items") ?: JSONArray()
        for (i in 0 until itemArr.length()) {
            val o = itemArr.optJSONObject(i) ?: continue
            val path = o.optString("path")
            if (path.isBlank()) continue
            items.add(
                GalleryItem(
                    path = path,
                    name = o.optString("name"),
                    bucket = o.optString("bucket", "bahan_mentah"),
                    type = o.optString("type", "file"),
                    ratio = o.optString("ratio"),
                    project = o.optString("project"),
                    workspace = o.optString("workspace"),
                    sizeBytes = o.optLong("size_bytes", 0L),
                    referenced = o.optBoolean("referenced", false),
                    exists = o.optBoolean("exists", true)
                )
            )
        }
        val total = obj.optInt("total", items.size)
        val offset = obj.optInt("offset", 0)
        val limit = obj.optInt("limit", PAGE_SIZE).let { if (it <= 0) PAGE_SIZE else it }
        val hasMore = obj.optBoolean("has_more", offset + items.size < total)
        return GalleryPage(
            albums = albums,
            items = items,
            total = total,
            offset = offset,
            limit = limit,
            hasMore = hasMore,
            level = obj.optInt("level", 1)
        )
    }

    /** Offset halaman berikutnya; offset lama bila tidak ada lagi. */
    fun nextOffset(page: GalleryPage): Int =
        if (page.hasMore) page.offset + page.items.size else page.offset

    fun parseDeleteResult(obj: JSONObject?): GalleryDeleteResult {
        if (obj == null) {
            return GalleryDeleteResult("error", false, emptyList(), emptyList(), "Respons kosong")
        }
        val refs = mutableListOf<String>()
        val arr = obj.optJSONArray("referenced_by") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val ws = o.optString("workspace")
            val pj = o.optString("project")
            val label = listOf(ws, pj).filter { it.isNotBlank() }.joinToString(" / ")
            if (label.isNotBlank()) refs.add(label)
        }
        val deleted = mutableListOf<String>()
        val dArr = obj.optJSONArray("deleted") ?: JSONArray()
        for (i in 0 until dArr.length()) {
            val v = dArr.optString(i)
            if (v.isNotBlank()) deleted.add(v)
        }
        val status = obj.optString("status", "error")
        return GalleryDeleteResult(
            status = status,
            blocked = status == "blocked" || refs.isNotEmpty(),
            referencedBy = refs,
            deleted = deleted,
            message = obj.optString("message")
        )
    }

    /** Dialog proteksi hapus: kalimat tetap sesuai kontrak UI. */
    fun deletePrompt(referencedCount: Int): String =
        "Bahan ini masih dipakai di $referencedCount Project. " +
            "Lepas dari Project ini saja, atau hapus permanen?"

    fun deleteModeFor(choice: GalleryDeleteChoice): String = when (choice) {
        GalleryDeleteChoice.DETACH -> "detach"
        GalleryDeleteChoice.DELETE_PERMANENT -> "delete_permanent"
    }
}
