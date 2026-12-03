package com.contentstudio.app.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Keputusan cabang Layar 1 (Beranda) saat pesan pertama dikirim.
 * `Research` = target Tanpa Workspace, `Production` = target Workspace aktif.
 */
sealed class HomeSendPlan {
    data class Research(val text: String) : HomeSendPlan()
    data class Production(val workspace: String, val text: String) : HomeSendPlan()
}

/**
 * Logika murni (JVM-testable) untuk alur 4 layar Tahap B:
 * cabang kirim Layar 1, penamaan Project anti-`eps`, dan Mode Draf Project.
 */
object StudioFlow {

    /** Target kosong = "Tanpa Workspace". */
    const val NO_WORKSPACE = ""

    private val EP_PATTERN =
        Regex("(?i)(?:^|[\\s_\\-])(?:eps|episode|ep)\\.?\\s*\\d*")

    fun normalizeTarget(target: String?): String = target?.trim().orEmpty()

    /**
     * Cabang tegas Layar 1. Null bila pesan kosong (tombol Kirim tidak melakukan apa pun).
     */
    fun planHomeSend(target: String?, rawText: String): HomeSendPlan? {
        val text = rawText.trim()
        if (text.isEmpty()) return null
        val ws = normalizeTarget(target)
        return if (ws.isEmpty()) HomeSendPlan.Research(text) else HomeSendPlan.Production(ws, text)
    }

    fun homePlaceholder(target: String?): String {
        val ws = normalizeTarget(target)
        return if (ws.isEmpty()) {
            "Tulis ide riset atau konsep Workspace baru..."
        } else {
            "Buat proyek baru di $ws..."
        }
    }

    /** Nama Project dengan pola `eps` otomatis selalu ditolak. */
    fun isForbiddenProjectName(name: String): Boolean =
        name.isNotBlank() && EP_PATTERN.containsMatchIn(name)

    /**
     * Nama Project nyata dari topik pesan pertama (anti-`eps`, anti-URL, maks 40 karakter).
     */
    fun draftProjectName(prompt: String): String {
        val noUrl = prompt.replace(Regex("(?i)https?://\\S+"), " ")
        val firstLine = noUrl.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        var name = firstLine
            .replace(EP_PATTERN, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.', ',', ':', ';', '-', '—', '"', '\'')
        if (name.length > 40) name = name.take(40).trim()
        if (isForbiddenProjectName(name)) name = EP_PATTERN.replace(name, " ").trim()
        return name.ifBlank { "Proyek Baru" }
    }
}

/**
 * Mode Draf Layar 4: belum ada satu pun tulisan ke disk sampai pesan pertama dikirim.
 * `writes` kosong membuktikan klik `[X]` (batal) tidak meninggalkan folder sampah.
 */
class ProjectDraftSession(val workspace: String) {

    var committedProject: String? = null
        private set

    private val _writes = mutableListOf<String>()

    /** Jejak permintaan tulis; kosong = 0 folder/file dibuat. */
    val writes: List<String> get() = _writes.toList()

    fun cancel() {
        // Sengaja tidak melakukan apa pun: Mode Draf tidak pernah menulis.
    }

    fun commit(firstMessage: String): String? {
        committedProject?.let { return it }
        val text = firstMessage.trim()
        if (text.isEmpty()) return null
        val name = StudioFlow.draftProjectName(text)
        _writes.add("project-create:$name")
        committedProject = name
        return name
    }
}

/**
 * Daftar Workspace + Workspace aktif yang dipakai bersama Layar 1 dan Layar 3.
 * Isi selalu berasal dari backend (`GET /workspaces`).
 */
object WorkspaceStore {

    private val _workspaces = MutableStateFlow<List<String>>(emptyList())
    val workspaces: StateFlow<List<String>> = _workspaces.asStateFlow()

    private val _active = MutableStateFlow<String?>(null)
    val active: StateFlow<String?> = _active.asStateFlow()

    fun setActive(name: String?) {
        _active.value = normalize(name)
    }

    fun activeOrFirst(): String? = _active.value ?: _workspaces.value.firstOrNull()

    suspend fun refresh() {
        val res = withContext(Dispatchers.IO) { StudioApi.getJson("/workspaces") }
        val arr = res.optJSONArray("workspaces")
        val names = mutableListOf<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val n = arr.optJSONObject(i)?.optString("name") ?: ""
                if (n.isNotBlank()) names.add(n)
            }
        }
        _workspaces.value = names
        val current = _active.value
        if (current == null || current !in names) {
            _active.value = names.firstOrNull()
        }
    }

    fun updateLocal(names: List<String>, active: String? = null) {
        _workspaces.value = names
        if (active != null) _active.value = normalize(active)
    }

    private fun normalize(name: String?): String? =
        name?.trim()?.takeIf { it.isNotBlank() }
}
