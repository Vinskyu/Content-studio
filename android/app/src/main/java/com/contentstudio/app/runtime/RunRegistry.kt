package com.contentstudio.app.runtime

import org.json.JSONObject

/**
 * Registry status proses latar belakang per pasangan (workspace, project).
 *
 * Sengaja bebas API Android agar bisa diuji langsung di JVM
 * (`./gradlew testDebugUnitTest`), dan defensif: JSON rusak tidak pernah
 * melempar exception ke Main/UI thread.
 */
object RunRegistry {

    data class RunState(
        val workspace: String,
        val project: String,
        val running: Boolean,
        val state: String,
        val label: String,
        val startedAt: Long,
    ) {
        val key: String get() = keyOf(workspace, project)
    }

    fun keyOf(workspace: String, project: String): String =
        "${workspace.trim()}\u0000${project.trim()}"

    fun stopped(workspace: String, project: String): RunState = RunState(
        workspace = workspace.trim(),
        project = project.trim(),
        running = false,
        state = "stopped",
        label = "",
        startedAt = 0L,
    )

    /**
     * Parsing `GET /api/run/status`.
     *
     * Bila ada array `runs`, HANYA entri dengan (workspace, project) yang sama
     * yang dianggap milik layar ini. Project lain tidak boleh terlihat berjalan
     * di sini (anti balasan nyasar).
     */
    fun parseRunStatus(raw: String, workspace: String, project: String): RunState {
        if (raw.isBlank()) return stopped(workspace, project)
        return try {
            val obj = JSONObject(raw)
            val ws = workspace.trim()
            val proj = project.trim()
            val runs = obj.optJSONArray("runs")
            if (runs != null) {
                for (i in 0 until runs.length()) {
                    val run = runs.optJSONObject(i) ?: continue
                    val runWs = run.optString("workspace").trim()
                    val runProj = run.optString("project").trim()
                    if (runWs == ws && runProj == proj) {
                        val active = run.optBoolean("active", true)
                        return RunState(
                            workspace = runWs,
                            project = runProj,
                            running = active,
                            state = if (active) "running" else "stopped",
                            label = run.optString("label"),
                            startedAt = run.optLong("started_at", 0L),
                        )
                    }
                }
                return stopped(workspace, project)
            }
            val running = obj.optBoolean("running", false)
            val state = obj.optString("state").ifBlank { if (running) "running" else "stopped" }
            RunState(
                workspace = workspace.trim(),
                project = project.trim(),
                running = running,
                state = state,
                label = obj.optString("label"),
                startedAt = 0L,
            )
        } catch (_: Exception) {
            stopped(workspace, project)
        }
    }
}
