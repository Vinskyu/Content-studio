package com.contentstudio.app.runtime

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Klien HTTP tipis untuk endpoint V3.7 studio-bridge.
 *
 * Semua data Workspace / Project / Referensi Jangkar / chat / galeri / stop
 * berasal dari backend (engine/workspace_anchor.py). UI tidak menulis file
 * sendiri dan tidak menyimpan salinan konteks.
 */
object StudioApi {

    private const val BASE = LinuxRuntimeManager.BRIDGE_BASE_URL

    fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** Bangun URL dengan query string yang sudah di-encode. */
    fun url(path: String, vararg params: Pair<String, String>): String {
        if (params.isEmpty()) return path
        val q = params.joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }
        return "$path?$q"
    }

    private fun open(path: String, method: String, body: String?, timeoutMs: Int): HttpURLConnection {
        val conn = URL("$BASE$path").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 6000
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("Accept", "application/json")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
        }
        return conn
    }

    private fun readText(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader()?.use { it.readText() } ?: ""
    }

    fun getJson(path: String, timeoutMs: Int = 25000): JSONObject {
        val conn = open(path, "GET", null, timeoutMs)
        return try {
            val text = readText(conn)
            if (text.isBlank()) JSONObject().put("status", "error").put("error", "Respons kosong")
            else JSONObject(text)
        } catch (e: Exception) {
            JSONObject().put("status", "error").put("error", e.message ?: "Gagal menghubungi runtime")
        } finally {
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }

    fun deleteJson(path: String, body: JSONObject = JSONObject(), timeoutMs: Int = 30000): JSONObject {
        val conn = open(path, "DELETE", body.toString(), timeoutMs)
        return try {
            val text = readText(conn)
            if (text.isBlank()) JSONObject().put("status", "error").put("error", "Respons kosong")
            else JSONObject(text)
        } catch (e: Exception) {
            JSONObject().put("status", "error").put("error", e.message ?: "Gagal menghubungi runtime")
        } finally {
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }

    fun putJson(
        path: String,
        body: JSONObject = JSONObject(),
        timeoutMs: Int = 90000
    ): JSONObject {
        val conn = open(path, "PUT", body.toString(), timeoutMs)
        return try {
            val text = readText(conn)
            if (text.isBlank()) JSONObject().put("status", "error").put("error", "Respons kosong")
            else JSONObject(text)
        } catch (e: Exception) {
            JSONObject().put("status", "error").put("error", e.message ?: "Gagal menghubungi runtime")
        } finally {
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }

    fun postJson(
        path: String,
        body: JSONObject = JSONObject(),
        timeoutMs: Int = 90000
    ): JSONObject {
        val conn = open(path, "POST", body.toString(), timeoutMs)
        return try {
            val text = readText(conn)
            if (text.isBlank()) JSONObject().put("status", "error").put("error", "Respons kosong")
            else JSONObject(text)
        } catch (e: Exception) {
            JSONObject().put("status", "error").put("error", e.message ?: "Gagal menghubungi runtime")
        } finally {
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }

    /** Stop nyata: tandai backend + putus stream yang sedang berjalan. */
    fun requestStop(scope: String): JSONObject {
        val body = JSONObject().put("scope", scope.ifBlank { "default" })
        return postJson("/api/run/stop", body, timeoutMs = 20000)
    }

    /** URL media untuk Coil / VideoView (relatif terhadap root ContentStudio). */
    fun mediaUrl(relativePath: String, thumb: Boolean): String {
        val clean = relativePath.trimStart('/')
        val endpoint = if (thumb) "/api/media/thumb" else "/api/media/stream"
        return "$BASE$endpoint?path=${enc(clean)}"
    }

    class StreamHandle internal constructor(
        private val conn: HttpURLConnection,
        private val worker: Thread
    ) {
        /** Hentikan pembacaan stream; proses agen dihentikan lewat /api/run/stop. */
        fun cancel() {
            try { conn.disconnect() } catch (_: Exception) {}
            try { worker.interrupt() } catch (_: Exception) {}
        }
    }

    /**
     * Kirim pesan ke agen dan alirkan progres nyata (tanpa timeout 20 detik).
     * `workspace`/`project` menentukan isolasi sesi; kosong = sesi Beranda.
     */
    fun streamChat(
        message: String,
        workspace: String = "",
        project: String = "",
        onDelta: (String) -> Unit,
        onStatus: (String) -> Unit,
        onMeta: (JSONObject) -> Unit,
        onSensitive: (JSONObject) -> Unit,
        onDone: (String) -> Unit,
        onError: (String) -> Unit
    ): StreamHandle {
        val body = JSONObject().apply {
            put("message", message)
            put("hub", true)
            put("provider", "auto")
            put("mode", "director")
            if (workspace.isNotBlank()) put("workspace", workspace)
            if (project.isNotBlank()) put("project", project)
        }
        val conn = open("/chat", "POST", body.toString(), timeoutMs = 900000)
        val worker = Thread {
            val builder = StringBuilder()
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    onError(runtimeErrorMessage(err, code))
                    return@Thread
                }
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (true) {
                        line = try { reader.readLine() } catch (e: Exception) {
                            if (Thread.currentThread().isInterrupted) return@Thread
                            onError(e.message ?: "Koneksi terputus")
                            return@Thread
                        }
                        if (line == null) break
                        if (!line.startsWith("data:")) continue
                        val payload = line.removePrefix("data:").trim()
                        if (payload.isEmpty()) continue
                        val event = BridgePayload.parseDataLine(payload) ?: continue
                        val obj = event.raw
                        when (event.type) {
                            "delta" -> {
                                val text = obj.optString("text")
                                if (text.isNotEmpty()) {
                                    builder.append(text)
                                    onDelta(text)
                                }
                            }
                            "status" -> onStatus(obj.optString("text"))
                            "meta" -> onMeta(obj)
                            "error" -> onError(obj.optString("text").ifBlank { "Agen gagal memproses" })
                            "done" -> { /* penutup; teks final dikirim setelah loop */ }
                        }
                        val sensitive = obj.optJSONObject("sensitive")
                        if (sensitive != null) onSensitive(sensitive)
                    }
                }
                onDone(builder.toString())
            } catch (e: Exception) {
                if (!Thread.currentThread().isInterrupted) {
                    onError(e.message ?: "Koneksi ke agen terputus")
                }
            } finally {
                try { conn.disconnect() } catch (_: Exception) {}
            }
        }.apply { isDaemon = true }
        worker.start()
        return StreamHandle(conn, worker)
    }

    private fun runtimeErrorMessage(raw: String, code: Int): String =
        BridgePayload.errorMessage(raw, code)
}
