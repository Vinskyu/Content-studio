package com.contentstudio.app.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Hasil panggilan API yang selalu aman dibaca.
 * Tidak pernah melempar exception; kegagalan dikembalikan sebagai status error.
 */
data class StudioApiResponse(
    val status: Int,
    val body: JSONObject,
) {
    val isOk: Boolean get() = status in 200..299 && body.optString("status", "ok") != "error"
    val error: String
        get() = body.optString("error", if (isOk) "" else "Koneksi ke engine lokal gagal")

    fun optString(key: String, fallback: String = ""): String = body.optString(key, fallback)
    fun optInt(key: String, fallback: Int = 0): Int = body.optInt(key, fallback)
    fun optBoolean(key: String, fallback: Boolean = false): Boolean = body.optBoolean(key, fallback)
    fun optJSONObject(key: String): JSONObject? = body.optJSONObject(key)
    fun optJSONArray(key: String): JSONArray? = body.optJSONArray(key)

    companion object {
        fun failure(message: String): StudioApiResponse = StudioApiResponse(
            status = 0,
            body = JSONObject().apply {
                put("status", "error")
                put("error", message)
            },
        )
    }
}

/**
 * Satu-satunya tempat HTTP/SSE ke bridge lokal.
 * Semua I/O dibungkus try-catch dan menghasilkan JSON error yang aman.
 */
object StudioApiClient {

    private fun baseUrl(): String = LinuxRuntimeManager.BRIDGE_BASE_URL

    private fun execute(
        method: String,
        path: String,
        payload: String? = null,
        timeoutMs: Int = 25_000,
    ): StudioApiResponse {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(baseUrl() + path)
            val c = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 6_000
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                if (payload != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            conn = c
            if (payload != null) {
                OutputStreamWriter(c.outputStream, Charsets.UTF_8).use { it.write(payload) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }
            val body = try {
                if (text.isNullOrBlank()) JSONObject() else JSONObject(text)
            } catch (_: Exception) {
                JSONObject().apply { put("raw", text.orEmpty().take(2_000)) }
            }
            if (body.optString("error").isBlank() && code !in 200..299) {
                body.put("error", "HTTP $code")
            }
            StudioApiResponse(status = code, body = body)
        } catch (e: Exception) {
            StudioApiResponse.failure(e.message ?: "Koneksi ke engine lokal gagal")
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    // ── Blocking (dipanggil dari Dispatchers.IO oleh repository/UI) ───────────

    fun getBlocking(path: String, timeoutMs: Int = 25_000): StudioApiResponse =
        execute("GET", path, null, timeoutMs)

    fun postBlocking(path: String, payload: JSONObject, timeoutMs: Int = 45_000): StudioApiResponse =
        execute("POST", path, payload.toString(), timeoutMs)

    fun putBlocking(path: String, payload: JSONObject, timeoutMs: Int = 45_000): StudioApiResponse =
        execute("PUT", path, payload.toString(), timeoutMs)

    fun deleteBlocking(path: String, timeoutMs: Int = 45_000): StudioApiResponse =
        execute("DELETE", path, null, timeoutMs)

    /** DELETE dengan body JSON (untuk konfirmasi hapus berisi jumlah). */
    fun requestBlocking(
        method: String,
        path: String,
        payload: JSONObject? = null,
        timeoutMs: Int = 45_000,
    ): StudioApiResponse = execute(method, path, payload?.toString(), timeoutMs)

    // ── Suspend (dipakai langsung dari Composable/ViewModel) ─────────────────

    suspend fun get(path: String, timeoutMs: Int = 25_000): StudioApiResponse =
        withContext(Dispatchers.IO) { getBlocking(path, timeoutMs) }

    suspend fun post(
        path: String,
        payload: JSONObject,
        timeoutMs: Int = 45_000,
    ): StudioApiResponse = withContext(Dispatchers.IO) {
        postBlocking(path, payload, timeoutMs)
    }

    suspend fun put(
        path: String,
        payload: JSONObject,
        timeoutMs: Int = 45_000,
    ): StudioApiResponse = withContext(Dispatchers.IO) {
        putBlocking(path, payload, timeoutMs)
    }

    suspend fun delete(path: String, timeoutMs: Int = 45_000): StudioApiResponse =
        withContext(Dispatchers.IO) { deleteBlocking(path, timeoutMs) }

    /** URL absolut untuk streaming media (tidak melakukan request). */
    fun absoluteUrl(path: String): String {
        if (path.isBlank()) return ""
        return if (path.startsWith("http")) path else baseUrl() + path
    }
}
