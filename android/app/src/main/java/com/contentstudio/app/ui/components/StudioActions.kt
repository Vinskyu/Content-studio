package com.contentstudio.app.ui.components

import com.contentstudio.app.runtime.StudioApiClient
import com.contentstudio.app.runtime.StudioApiResponse
import org.json.JSONObject

/**
 * Panggilan langsung ke endpoint aksi studio (F1). Tidak ada jalur lewat chat.
 */
object StudioActions {

    fun errorOf(response: StudioApiResponse): String =
        response.body.optString("error").ifBlank {
            response.body.optString("message").ifBlank { "Aksi gagal" }
        }

    /** Provider yang kuncinya kosong, atau null bila galat bukan soal kunci. */
    fun missingKeyProvider(response: StudioApiResponse): String? =
        if (response.body.optString("code") == "missing_api_key") {
            response.body.optString("provider").ifBlank { null }
        } else {
            null
        }

    suspend fun saveScript(workspace: String, text: String): StudioApiResponse =
        StudioApiClient.put(
            path = "/workspaces/$workspace/script",
            payload = JSONObject().put("text", text),
            timeoutMs = 60_000,
        )

    suspend fun splitScenes(workspace: String): StudioApiResponse =
        StudioApiClient.post(
            path = "/workspaces/$workspace/script/split-scenes",
            payload = JSONObject(),
            timeoutMs = 120_000,
        )

    suspend fun regenerateScene(
        workspace: String,
        sceneId: String,
        prompt: String,
    ): StudioApiResponse =
        StudioApiClient.post(
            path = "/workspaces/$workspace/scenes/$sceneId/regenerate",
            payload = JSONObject().put("prompt", prompt),
            timeoutMs = 180_000,
        )

    suspend fun resolveAssets(workspace: String, force: Boolean = false): StudioApiResponse =
        StudioApiClient.post(
            path = "/workspaces/$workspace/assets/resolve",
            payload = JSONObject().put("force", force),
            timeoutMs = 300_000,
        )
}
