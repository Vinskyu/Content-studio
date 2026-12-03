package com.contentstudio.app

import com.contentstudio.app.runtime.GalleryDeleteChoice
import com.contentstudio.app.runtime.GalleryPaths
import com.contentstudio.app.runtime.GalleryPaging
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tes kontrak Galeri 3 Tingkat: Album, paginasi, reuse path, proteksi hapus. */
class GalleryContractTest {

    private fun page(level: Int, total: Int, returned: Int, offset: Int, hasMore: Boolean): JSONObject {
        val albums = """
            [
              {"id":"semua_hasil_jadi","title":"Semua Hasil Jadi","kind":"hasil_jadi","count":3},
              {"id":"semua_bahan_mentah","title":"Semua Bahan Mentah","kind":"bahan_mentah","count":5},
              {"id":"workspace:kanal","title":"kanal","kind":"workspace","count":8},
              {"id":"project:ProyekA","title":"ProyekA","kind":"project","count":2}
            ]
        """.trimIndent()
        val items = (0 until returned).joinToString(",") { i ->
            """{"path":"/data/ContentStudio/workspaces/kanal/projects/ProyekA/assets/klip_$i.mp4","name":"klip_$i.mp4","bucket":"bahan_mentah","type":"video","ratio":"9:16","project":"ProyekA","workspace":"kanal","size_bytes":1024}"""
        }
        return JSONObject(
            """{"status":"ok","level":$level,"albums":$albums,"items":[$items],"total":$total,"offset":$offset,"limit":24,"has_more":$hasMore}"""
        )
    }

    @Test
    fun albumTigaTingkatTerparsing() {
        val parsed = GalleryPaging.parsePage(page(2, 8, 2, 0, true))
        assertEquals(2, parsed.level)
        assertEquals(4, parsed.albums.size)
        assertEquals("semua_hasil_jadi", parsed.albums[0].id)
        assertEquals(3, parsed.albums[0].count)
        assertEquals("project:ProyekA", parsed.albums[3].id)
        assertEquals(8, parsed.total)
        assertEquals(2, parsed.items.size)
        assertEquals("kanal", parsed.items[0].workspace)
    }

    @Test
    fun paginasiOffsetBertambahDanBerhenti() {
        val first = GalleryPaging.parsePage(page(1, 8, 24, 0, true))
        assertEquals(24, GalleryPaging.nextOffset(first))
        val last = GalleryPaging.parsePage(page(1, 8, 8, 24, false))
        assertEquals(24, GalleryPaging.nextOffset(last))
        assertFalse(last.hasMore)
    }

    @Test
    fun paginasiDefault24DanHasMoreDihitung() {
        val raw = JSONObject(
            """{"status":"ok","items":[{"path":"/a.jpg","name":"a.jpg"}],"total":30,"offset":0}"""
        )
        val parsed = GalleryPaging.parsePage(raw)
        assertEquals(24, parsed.limit)
        assertTrue(parsed.hasMore)
        assertEquals(30, parsed.total)
    }

    @Test
    fun responsKosongTetapAman() {
        val parsed = GalleryPaging.parsePage(null)
        assertEquals(0, parsed.total)
        assertTrue(parsed.items.isEmpty())
        assertTrue(parsed.albums.isEmpty())
        assertFalse(parsed.hasMore)
    }

    @Test
    fun dialogProteksiHapusSesuaiKontrak() {
        assertEquals(
            "Bahan ini masih dipakai di 2 Project. Lepas dari Project ini saja, atau hapus permanen?",
            GalleryPaging.deletePrompt(2)
        )
        assertEquals("detach", GalleryPaging.deleteModeFor(GalleryDeleteChoice.DETACH))
        assertEquals(
            "delete_permanent",
            GalleryPaging.deleteModeFor(GalleryDeleteChoice.DELETE_PERMANENT)
        )
    }

    @Test
    fun hasilHapusBlockedMembawaReferencedBy() {
        val raw = JSONObject(
            """{"status":"blocked","blocked":[{"path":"/a.mp4","referenced_by":[
                {"workspace":"kanal","project":"ProyekB"},
                {"workspace":"lain","project":"ProyekC"}]}],
               "referenced_by":[{"workspace":"kanal","project":"ProyekB"},
                                {"workspace":"lain","project":"ProyekC"}],
               "deleted":[]}"""
        )
        val result = GalleryPaging.parseDeleteResult(raw)
        assertTrue(result.blocked)
        assertEquals(2, result.referencedBy.size)
        assertEquals("kanal / ProyekB", result.referencedBy[0])
        assertTrue(result.deleted.isEmpty())
    }

    @Test
    fun hasilHapusPermanenMembawaDaftarDeleted() {
        val raw = JSONObject(
            """{"status":"ok","blocked":[],"referenced_by":[],"deleted":["/a.mp4"]}"""
        )
        val result = GalleryPaging.parseDeleteResult(raw)
        assertFalse(result.blocked)
        assertEquals(1, result.deleted.size)
        assertEquals("/a.mp4", result.deleted[0])
    }

    @Test
    fun pathAbsolutDikonversiKeRuntime() {
        assertEquals(
            "workspaces/kanal/projects/A/assets/klip.mp4",
            GalleryPaths.toRuntimePath("/data/user/0/app/files/home/workspaces/kanal/projects/A/assets/klip.mp4")
        )
        assertEquals(
            "library/media/raw/bersama.jpg",
            GalleryPaths.toRuntimePath("/sdcard/ContentStudio/library/media/raw/bersama.jpg")
        )
        assertEquals("", GalleryPaths.toRuntimePath(""))
    }
}
