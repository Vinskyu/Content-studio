package com.contentstudio.app.runtime

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.net.HttpURLConnection
import java.net.URL

/** Menyimpan hasil jadi dari runtime lokal ke Galeri HP lewat MediaStore. */
object MediaExporter {

    fun save(
        context: Context,
        relativePath: String,
        displayName: String,
        mime: String,
        isVideo: Boolean
    ): String {
        if (relativePath.isBlank()) return "Belum ada media hasil jadi untuk disimpan."
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(StudioApi.mediaUrl(relativePath, thumb = false)).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 90000
            if (conn.responseCode !in 200..299) {
                return "Gagal mengunduh media (${conn.responseCode})."
            }
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        if (isVideo) "Movies/ContentStudio" else "Pictures/ContentStudio"
                    )
                }
            }
            val uri = context.contentResolver.insert(collection, values)
                ?: return "Galeri HP menolak penyimpanan."
            val stream = context.contentResolver.openOutputStream(uri)
                ?: return "Gagal membuka berkas tujuan."
            stream.use { out ->
                conn.inputStream.use { input -> input.copyTo(out) }
            }
            "Tersimpan di Galeri HP."
        } catch (e: Exception) {
            e.message ?: "Gagal menyimpan ke Galeri HP."
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
