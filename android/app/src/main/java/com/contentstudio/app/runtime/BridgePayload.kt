package com.contentstudio.app.runtime

import org.json.JSONObject

/**
 * Parser defensif untuk payload SSE studio-bridge.
 *
 * Semua jalur kirim pesan (`/chat`, `/api/home/chat`, `/api/workspace/...`)
 * memakai fungsi ini supaya satu baris JSON rusak tidak pernah menjadi
 * uncaught exception di UI thread.
 */
object BridgePayload {

    data class Event(
        val type: String,
        val text: String,
        val raw: JSONObject,
    )

    /** `data: {...}` -> Event, atau null untuk keep-alive/JSON rusak. */
    fun parseDataLine(payload: String): Event? {
        val clean = payload.trim()
        if (clean.isEmpty() || clean.startsWith(":")) return null
        return try {
            val obj = JSONObject(clean)
            Event(
                type = obj.optString("type"),
                text = obj.optString("text"),
                raw = obj,
            )
        } catch (_: Exception) {
            null
        }
    }

    /** Pesan error jujur dari body HTTP mentah (JSON / teks / kosong). */
    fun errorMessage(raw: String, code: Int): String {
        if (raw.isBlank()) return "HTTP $code"
        return try {
            val obj = JSONObject(raw)
            obj.optString("error")
                .ifBlank { obj.optString("message") }
                .ifBlank { obj.optString("detail") }
                .ifBlank { "HTTP $code" }
        } catch (_: Exception) {
            val clean = raw.trim()
            if (clean.isEmpty()) "HTTP $code" else clean.take(200)
        }
    }
}
