package com.contentstudio.app.ui.components

import com.contentstudio.app.runtime.LinuxRuntimeManager
import org.json.JSONObject
import java.io.File

/** Model adegan proyek yang dipakai lintas layar stage dan kartu chat. */
data class StudioScene(
    val index: Int,
    val id: String,
    val title: String,
    val narration: String,
    val prompt: String,
    val visual: String,
    val duration: Float,
)

data class StudioProject(
    val name: String = "",
    val aspectRatio: String = "9:16",
    val stage: String = "script",
    val scenes: List<StudioScene> = emptyList(),
    val script: String = "",
    val voFile: String = "",
    val bgmFile: String = "",
    val outputFile: String = "",
    val hasProjectFile: Boolean = false,
    val references: List<StudioReference> = emptyList(),
) {
    // Referensi hanya dipakai untuk analisis pola, bukan sebagai klip hasil akhir.
    val referenceSummary: String get() = references.joinToString(" · ") { it.title }
    val scriptDone: Boolean get() = script.isNotBlank()
    val scenesDone: Boolean get() = scenes.isNotEmpty()
    val assetsDone: Boolean get() = scenes.any { it.visual.isNotBlank() }
    val voiceDone: Boolean get() = voFile.isNotBlank()
    val renderDone: Boolean get() = outputFile.isNotBlank()
}

data class StudioReference(
    val url: String,
    val title: String,
    val summary: String = "",
)

/** Membaca satu proyek beserta naskah dan status tahapnya. Panggil dari Dispatchers.IO. */
fun loadStudioProject(workspace: String): StudioProject {
    val raw = LinuxRuntimeManager.getProject(workspace).getOrNull()
    val scenes = mutableListOf<StudioScene>()
    raw?.optJSONArray("scenes")?.let { arr ->
        for (i in 0 until arr.length()) {
            val sc = arr.optJSONObject(i) ?: continue
            scenes.add(
                StudioScene(
                    index = i,
                    id = sc.optString("id", "scene_${i + 1}"),
                    title = sc.optString("title", sc.optString("beat_role", "Scene ${i + 1}")),
                    narration = sc.optString("narration", sc.optString("text", "")),
                    prompt = sc.optString("prompt", ""),
                    visual = sc.optString("visual", sc.optString("visual_file", "")),
                    duration = sc.optDouble("duration", 0.0).toFloat(),
                ),
            )
        }
    }
    val script = LinuxRuntimeManager.readWorkspaceTextFile(workspace, "scripts/main.txt")
        .getOrNull()
        .orEmpty()
    val audio = raw?.optJSONObject("audio")
    val references = mutableListOf<StudioReference>()
    raw?.optJSONArray("references")?.let { arr ->
        for (i in 0 until arr.length()) {
            val ref = arr.optJSONObject(i) ?: continue
            val url = ref.optString("url")
            if (url.isBlank()) continue
            references.add(
                StudioReference(
                    url = url,
                    title = ref.optString("title", url),
                    summary = ref.optString("dna_summary", ref.optJSONObject("dna")?.optString("mechanics_summary").orEmpty()),
                ),
            )
        }
    }
    return StudioProject(
        name = workspace,
        aspectRatio = raw?.optString("aspect_ratio", "9:16") ?: "9:16",
        stage = raw?.optString("stage", "script") ?: "script",
        scenes = scenes,
        script = script,
        voFile = audio?.optString("vo_file", "").orEmpty(),
        bgmFile = audio?.optString("bgm_file", "").orEmpty(),
        outputFile = raw?.optString("output_file", "").orEmpty(),
        hasProjectFile = raw != null,
        references = references,
    )
}

/** Menulis prompt/visual satu adegan lewat project.json. Panggil dari Dispatchers.IO. */
fun updateScene(
    workspace: String,
    index: Int,
    prompt: String? = null,
    visual: String? = null,
): Boolean {
    val project = LinuxRuntimeManager.getProject(workspace).getOrNull() ?: return false
    val scenes = project.optJSONArray("scenes") ?: return false
    val scene = scenes.optJSONObject(index) ?: return false
    if (prompt != null) scene.put("prompt", prompt)
    if (visual != null) scene.put("visual", visual)
    scenes.put(index, scene)
    project.put("scenes", scenes)
    return LinuxRuntimeManager.saveProject(workspace, project).isSuccess
}

/** Path absolut file di dalam workspace proyek. */
fun workspaceFilePath(workspace: String, relativePath: String): String {
    if (relativePath.isBlank()) return ""
    val file = LinuxRuntimeManager.getWorkspaceFile(workspace, relativePath)
    return if (file.exists()) file.absolutePath else ""
}

fun workspaceAudioFile(workspace: String, relativePath: String): File =
    LinuxRuntimeManager.getWorkspaceFile(workspace, relativePath)

/** Ringkasan status kartu chat dari langkah kerja agen. */
enum class StudioStage(val title: String) {
    SCRIPT("Naskah"),
    SCENES("Scene"),
    ASSETS("Bahan"),
    VOICE("Voiceover"),
    RENDER("Render");

    companion object {
        fun fromStep(step: String): StudioStage? {
            val text = step.lowercase()
            return when {
                text.contains("voice") || text.contains("tts") || text.contains("master") -> VOICE
                text.contains("render") -> RENDER
                text.contains("split-scenes") || text.contains("scene") && text.contains("set") -> SCENES
                text.contains("scene") || text.contains("adegan") -> SCENES
                text.contains("media") || text.contains("asset") || text.contains("bahan") ||
                    text.contains("resolve-assets") || text.contains("visual") -> ASSETS
                text.contains("script") || text.contains("naskah") -> SCRIPT
                else -> null
            }
        }
    }
}
