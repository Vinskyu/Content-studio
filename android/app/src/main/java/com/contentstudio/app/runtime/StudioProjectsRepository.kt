package com.contentstudio.app.runtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Ringkasan satu Proyek induk (bukan Cabang). */
data class ProjectSummary(
    val name: String,
    val niche: String = "",
    val rules: String = "",
    val references: List<ReferenceItem> = emptyList(),
    val branchCount: Int = 1,
    val legacy: Boolean = false,
    val progressLabel: String = "Naskah · 1 dari 5",
    val progressDone: Int = 0,
    val branchNames: List<String> = emptyList(),
)

data class BranchSummary(
    val workspace: String,
    val branch: String,
    val parent: String = "",
    val niche: String = "",
    val legacy: Boolean = false,
    val progressLabel: String = "Naskah · 1 dari 5",
)

data class ReferenceItem(
    val url: String,
    val title: String = "",
    val summary: String = "",
)

data class IdeaBrief(
    val title: String,
    val platform: String,
    val format: String,
    val aspectRatio: String,
    val duration: String,
    val style: String,
    val points: List<String>,
    val niche: String = "",
    val idea: String = "",
    val references: List<ReferenceItem> = emptyList(),
    val model: String = "",
    val automatic: Boolean = false,
)

data class IdeaBriefResult(
    val brief: IdeaBrief,
    val suggestion: String,
    val sameNicheProject: String = "",
    val referenceUrls: List<String> = emptyList(),
)

data class AgentModel(
    val id: String,
    val label: String,
    val freeClass: String = "unproven",
    val freeLabel: String = "",
    val suspect: Boolean = false,
    val paidForAccount: Boolean = false,
    val thinkingSupported: Boolean = false,
) {
    /** Lencana jujur: Gratis / Berbayar / Belum terbukti gratis + penanda. */
    val badge: String
        get() {
            val base = freeLabel.ifBlank {
                if (freeClass == "paid") "Berbayar" else "Belum terbukti gratis"
            }
            return when {
                paidForAccount -> "$base · ditagih akun ini"
                suspect -> "$base · perlu dicurigai"
                else -> base
            }
        }
}

data class AgentInfo(
    val id: String,
    val name: String,
    val ready: Boolean,
    val models: List<AgentModel>,
    val quotaLabel: String = "",
    val quotaRemaining: Int? = null,
    val quotaStatus: String = "",
) {
    /** Provider tanpa kunci: status kuota "unconfigured" dari Agent Hub. */
    val isUnconfigured: Boolean get() = quotaStatus.equals("unconfigured", ignoreCase = true)
}

data class AgentHubState(
    val agents: List<AgentInfo> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val lastSync: String = "",
    val autoFree: Boolean = true,
    val thinking: String = "auto",
    val freeReady: Int = 0,
    val freePerTier: Map<String, Int> = emptyMap(),
    val freeWarnings: List<String> = emptyList(),
    val paidConfirmed: List<String> = emptyList(),
) {
    fun strongestReady(): Pair<AgentInfo, AgentModel>? {
        for (agent in agents) {
            if (!agent.ready) continue
            val model = agent.models.firstOrNull() ?: continue
            return agent to model
        }
        return null
    }
}

data class CallHistoryEntry(
    val at: String = "",
    val provider: String = "",
    val model: String = "",
    val taskType: String = "",
    val tokens: Int = 0,
    val status: String = "",
    val latencyMs: Int = 0,
    val reason: String = "",
)

data class AgentDiagnostic(
    val id: String,
    val name: String,
    val status: String,
    val ready: Boolean,
    val models: Int,
    val configured: Boolean = false,
)

data class AgentDiagnostics(
    val providers: List<AgentDiagnostic> = emptyList(),
    val chosenReason: String = "",
    val text: String = "",
    val error: String? = null,
)

data class QueueState(
    val message: String = "",
    val waiting: Int = 0,
)

data class TestModelResult(
    val ok: Boolean,
    val provider: String,
    val requestedModel: String,
    val reportedModel: String,
    val latencyMs: Long,
    val resultText: String = "",
    val error: String = "",
) {
    val mismatch: Boolean
        get() = ok && requestedModel.isNotBlank() && reportedModel.isNotBlank() &&
            requestedModel != reportedModel
}

data class ReferenceJobState(
    val id: String,
    val state: String,
    val items: List<ReferenceItem> = emptyList(),
    val errors: List<String> = emptyList(),
    val canUpdateYtdlp: Boolean = false,
)

/** Satu Project nyata di dalam Workspace (workspaces/<ws>/projects/<id>). */
data class WorkspaceProject(
    val id: String,
    val workspace: String,
    val title: String,
    val status: String = "draft",
    val model: String = "",
    val aspectRatio: String = "9:16",
    val rawCount: Int = 0,
    val finalCount: Int = 0,
    val finalFiles: List<String> = emptyList(),
) {
    val statusLabel: String
        get() = when (status) {
            "selesai" -> "Selesai"
            "proses" -> "Proses"
            else -> "Draf"
        }
}

/** Workspace induk: identitas + daftar project nyata. */
data class StudioWorkspace(
    val id: String,
    val name: String,
    val niche: String = "",
    val style: String = "",
    val aspectRatio: String = "9:16",
    val projects: List<WorkspaceProject> = emptyList(),
) {
    val finalCount: Int get() = projects.sumOf { it.finalCount }
}

/** Satu giliran chat nyata dari chat.json project (terisolasi per project). */
data class ProjectChatEntry(
    val isUser: Boolean,
    val content: String,
    val at: String = "",
)

/** Usulan identitas workspace dari agen; belum tersimpan sampai dikonfirmasi. */
data class WorkspaceProposal(
    val workspace: String = "",
    val name: String = "",
    val niche: String = "",
    val targetAudience: String = "",
    val style: String = "",
    val aspectRatio: String = "9:16",
    val forbiddenStyles: String = "",
    val namingRule: String = "",
    val rules: String = "",
    val isNew: Boolean = true,
)

data class GalleryFile(
    val workspace: String,
    val project: String,
    val projectTitle: String = "",
    val name: String,
    val path: String,
    val kind: String = "final",
)

/** Draf ide lokal yang belum diterima menjadi proyek. */
data class IdeaDraft(
    val id: String,
    val text: String,
    val urls: List<String> = emptyList(),
    val projectHint: String = "",
)

data class ProjectIdea(
    val text: String,
    val urls: List<String> = emptyList(),
)

/**
 * SSOT Proyek/Cabang/Agent Hub. Semua data berasal dari engine lewat HTTP;
 * kartu di UI tidak menyimpan salinan sendiri.
 */
object StudioProjectsRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _projects = MutableStateFlow<List<ProjectSummary>>(emptyList())
    val projects: StateFlow<List<ProjectSummary>> = _projects.asStateFlow()

    private val _niches = MutableStateFlow<List<String>>(emptyList())
    val niches: StateFlow<List<String>> = _niches.asStateFlow()

    private val _workspaces = MutableStateFlow<List<StudioWorkspace>>(emptyList())
    val workspaces: StateFlow<List<StudioWorkspace>> = _workspaces.asStateFlow()

    private val _branches = MutableStateFlow<Map<String, List<BranchSummary>>>(emptyMap())
    val branches: StateFlow<Map<String, List<BranchSummary>>> = _branches.asStateFlow()

    private val _agents = MutableStateFlow(AgentHubState())
    val agents: StateFlow<AgentHubState> = _agents.asStateFlow()

    private val _drafts = MutableStateFlow<List<IdeaDraft>>(emptyList())
    val drafts: StateFlow<List<IdeaDraft>> = _drafts.asStateFlow()

    fun refreshProjects(): List<ProjectSummary> {
        val res = StudioApiClient.getBlocking("/api/projects")
        val arr = res.optJSONArray("projects") ?: return _projects.value
        val list = mutableListOf<ProjectSummary>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val refsArr = obj.optJSONArray("references")
            val refs = mutableListOf<ReferenceItem>()
            if (refsArr != null) {
                for (r in 0 until refsArr.length()) {
                    val ro = refsArr.optJSONObject(r) ?: continue
                    val url = ro.optString("url")
                    if (url.isBlank()) continue
                    refs.add(
                        ReferenceItem(
                            url = url,
                            title = ro.optString("title", url),
                            summary = ro.optString("dna_summary"),
                        ),
                    )
                }
            }
            val branchesArr = obj.optJSONArray("branches")
            val branchNames = mutableListOf<String>()
            if (branchesArr != null) {
                for (b in 0 until branchesArr.length()) {
                    val bo = branchesArr.optJSONObject(b) ?: continue
                    branchNames.add(bo.optString("branch", bo.optString("workspace")))
                }
            }
            val progress = obj.optJSONObject("progress")
            list.add(
                ProjectSummary(
                    name = obj.optString("name", obj.optString("project_id")),
                    niche = obj.optString("niche"),
                    rules = obj.optString("rules"),
                    references = refs,
                    branchCount = obj.optInt("branch_count", 1),
                    legacy = obj.optBoolean("legacy", false),
                    progressLabel = progress?.optString("label") ?: "Naskah · 1 dari 5",
                    progressDone = progress?.optInt("done", 0) ?: 0,
                    branchNames = branchNames,
                ),
            )
        }
        _projects.value = list
        val niches = res.optJSONArray("niches")
        _niches.value = buildList {
            if (niches != null) {
                for (i in 0 until niches.length()) {
                    val n = niches.optString(i)
                    if (n.isNotBlank()) add(n)
                }
            }
        }
        return list
    }

    /** Workspace -> daftar project nyata dari disk (bukan asumsi UI). */
    fun refreshWorkspaces(): List<StudioWorkspace> {
        val res = StudioApiClient.getBlocking("/api/workspaces")
        val arr = res.optJSONArray("workspaces") ?: return _workspaces.value
        val list = mutableListOf<StudioWorkspace>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val projectsArr = obj.optJSONArray("projects")
            val projects = mutableListOf<WorkspaceProject>()
            if (projectsArr != null) {
                for (p in 0 until projectsArr.length()) {
                    val po = projectsArr.optJSONObject(p) ?: continue
                    val filesArr = po.optJSONArray("final_files")
                    val files = mutableListOf<String>()
                    if (filesArr != null) {
                        for (f in 0 until filesArr.length()) files.add(filesArr.optString(f))
                    }
                    projects.add(
                        WorkspaceProject(
                            id = po.optString("id", po.optString("project_id")),
                            workspace = obj.optString("id"),
                            title = po.optString("title", po.optString("id")),
                            status = po.optString("status", "draft"),
                            model = po.optString("model"),
                            aspectRatio = po.optString("aspect_ratio", "9:16"),
                            rawCount = po.optInt("raw_count", 0),
                            finalCount = po.optInt("final_count", 0),
                            finalFiles = files,
                        ),
                    )
                }
            }
            list.add(
                StudioWorkspace(
                    id = obj.optString("id"),
                    name = obj.optString("name", obj.optString("id")),
                    niche = obj.optString("niche"),
                    style = obj.optString("style"),
                    aspectRatio = obj.optString("aspect_ratio", "9:16"),
                    projects = projects,
                ),
            )
        }
        _workspaces.value = list
        return list
    }

    /** Buat project baru di dalam workspace; hasil nyata dari bridge. */
    fun createWorkspaceProject(workspace: String, title: String, aspectRatio: String = "9:16"): JSONObject {
        val res = StudioApiClient.postBlocking(
            "/api/workspaces/$workspace/projects",
            JSONObject().put("title", title).put("aspect_ratio", aspectRatio),
        )
        if (res.isOk) {
            refreshWorkspaces()
            scope.launch { refreshProjects() }
        }
        return res.body
    }

    /** Galeri satu Workspace. kind: final (default), raw, atau all. */
    fun workspaceGallery(workspace: String, kind: String = "final"): List<GalleryFile> {
        val res = StudioApiClient.getBlocking(
            "/api/workspaces/$workspace/gallery?kind=$kind",
            timeoutMs = 30_000,
        )
        val arr = res.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<GalleryFile>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                GalleryFile(
                    workspace = obj.optString("workspace", workspace),
                    project = obj.optString("project"),
                    projectTitle = obj.optString("project_title"),
                    name = obj.optString("name"),
                    path = obj.optString("path"),
                    kind = obj.optString("kind", "final"),
                ),
            )
        }
        return out
    }

    /** Hapus satu file galeri milik workspace ini (ditolak server bila di luar). */
    fun deleteGalleryFile(workspace: String, path: String): JSONObject {
        val res = StudioApiClient.postBlocking(
            "/api/workspaces/$workspace/gallery/delete",
            JSONObject().put("path", path),
        )
        return res.body
    }

    /** Workspace baru dibuat user dari Beranda (bukan project). */
    fun createWorkspace(
        name: String,
        niche: String = "",
        style: String = "",
        aspectRatio: String = "9:16",
    ): JSONObject {
        val res = StudioApiClient.postBlocking(
            "/api/workspaces",
            JSONObject()
                .put("name", name)
                .put("niche", niche)
                .put("style", style)
                .put("aspect_ratio", aspectRatio),
        )
        if (res.isOk) refreshWorkspaces()
        return res.body
    }

    /** Riwayat chat satu project saja, dibaca dari chat.json di disk. */
    fun loadProjectChat(workspace: String, projectId: String): List<ProjectChatEntry> {
        if (workspace.isBlank() || projectId.isBlank()) return emptyList()
        val res = StudioApiClient.getBlocking(
            "/api/workspaces/$workspace/projects/$projectId/chat",
            timeoutMs = 30_000,
        )
        val arr = res.optJSONArray("messages") ?: return emptyList()
        val out = mutableListOf<ProjectChatEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                ProjectChatEntry(
                    isUser = obj.optString("role") != "assistant",
                    content = obj.optString("content"),
                    at = obj.optString("at"),
                ),
            )
        }
        return out
    }

    private fun proposalJson(proposal: WorkspaceProposal): JSONObject {
        fun list(text: String): org.json.JSONArray {
            val arr = org.json.JSONArray()
            text.split(',', ';', '\n').map { it.trim() }
                .filter { it.isNotBlank() }
                .forEach { arr.put(it) }
            return arr
        }
        return JSONObject()
            .put("name", proposal.name)
            .put("niche", proposal.niche)
            .put("target_audience", proposal.targetAudience)
            .put("style", proposal.style)
            .put("aspect_ratio", proposal.aspectRatio)
            .put("forbidden_styles", list(proposal.forbiddenStyles))
            .put("naming_rule", proposal.namingRule)
            .put("rules", list(proposal.rules))
    }

    /** Revisi: hanya draf usulan yang disimpan, workspace.json belum berubah. */
    fun saveWorkspaceProposalRevision(workspace: String, proposal: WorkspaceProposal): JSONObject {
        val payload = JSONObject().put("fields", proposalJson(proposal))
        return StudioApiClient.postBlocking("/api/workspaces/$workspace/proposal", payload).body
    }

    /** Konfirmasi user: satu-satunya jalur yang benar-benar menulis workspace.json. */
    fun applyWorkspaceProposal(workspace: String, proposal: WorkspaceProposal): JSONObject {
        val payload = JSONObject().put("fields", proposalJson(proposal))
        val res = StudioApiClient.postBlocking(
            "/api/workspaces/$workspace/proposal/apply",
            payload,
        )
        if (res.isOk) refreshWorkspaces()
        return res.body
    }

    fun loadBranches(project: String): List<BranchSummary> {
        val res = StudioApiClient.getBlocking("/workspaces/$project/branches")
        val arr = res.optJSONArray("branches") ?: return _branches.value[project].orEmpty()
        val list = mutableListOf<BranchSummary>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            list.add(
                BranchSummary(
                    workspace = obj.optString("workspace"),
                    branch = obj.optString("branch", obj.optString("workspace")),
                    parent = obj.optString("parent"),
                    niche = obj.optString("niche"),
                    legacy = obj.optBoolean("legacy", false),
                    progressLabel = obj.optJSONObject("progress")?.optString("label")
                        ?: "Naskah · 1 dari 5",
                ),
            )
        }
        _branches.value = _branches.value + (project to list)
        return list
    }

    fun createBranch(project: String, name: String): JSONObject {
        val res = StudioApiClient.postBlocking(
            "/workspaces/$project/branches",
            JSONObject().put("name", name),
        )
        if (res.isOk) scope.launch { refreshProjects() }
        return res.body
    }

    fun updateProject(
        project: String,
        niche: String? = null,
        rules: String? = null,
        references: List<String>? = null,
    ): JSONObject {
        val payload = JSONObject()
        if (niche != null) payload.put("niche", niche)
        if (rules != null) payload.put("rules", rules)
        if (references != null) {
            val arr = org.json.JSONArray()
            references.forEach { arr.put(it) }
            payload.put("references", arr)
        }
        val res = StudioApiClient.putBlocking("/api/projects/$project", payload)
        if (res.isOk) scope.launch { refreshProjects() }
        return res.body
    }

    fun deleteProject(project: String, includeBranches: Boolean = true): JSONObject {
        val payload = JSONObject().put("include_branches", includeBranches)
        val res = StudioApiClient.requestBlocking("DELETE", "/api/projects/$project", payload)
        if (res.isOk) {
            _projects.value = _projects.value.filterNot { it.name == project }
            scope.launch { refreshProjects() }
        }
        return res.body
    }

    fun deleteBranch(workspace: String, project: String): Boolean {
        val res = StudioApiClient.deleteBlocking("/workspaces/$workspace")
        if (res.isOk) {
            _branches.value = _branches.value + (project to
                _branches.value[project].orEmpty().filterNot { it.workspace == workspace })
            scope.launch { refreshProjects() }
        }
        return res.isOk
    }

    fun ideaBrief(idea: String, urls: List<String> = emptyList(), niche: String = ""): IdeaBriefResult {
        val arr = org.json.JSONArray()
        urls.forEach { arr.put(it) }
        val res = StudioApiClient.postBlocking(
            "/api/ideas/brief",
            JSONObject().put("idea", idea).put("urls", arr).put("niche", niche),
            60_000,
        )
        val obj = res.optJSONObject("brief")
            ?: return IdeaBriefResult(
                brief = IdeaBrief("", "", "", "", "", "", emptyList()),
                suggestion = res.error.ifBlank { "Brief tidak dapat dibuat" }.take(180),
            )
        val pointsArr = obj.optJSONArray("points")
        val points = mutableListOf<String>()
        if (pointsArr != null) {
            for (i in 0 until pointsArr.length()) points.add(pointsArr.optString(i))
        }
        val refsArr = obj.optJSONArray("references")
        val refs = mutableListOf<ReferenceItem>()
        if (refsArr != null) {
            for (i in 0 until refsArr.length()) {
                val ro = refsArr.optJSONObject(i) ?: continue
                refs.add(
                    ReferenceItem(
                        url = ro.optString("url"),
                        title = ro.optString("title", ro.optString("url")),
                        summary = ro.optString("summary"),
                    ),
                )
            }
        }
        val urlsArr = res.optJSONArray("reference_urls")
        val outUrls = mutableListOf<String>()
        if (urlsArr != null) {
            for (i in 0 until urlsArr.length()) outUrls.add(urlsArr.optString(i))
        }
        return IdeaBriefResult(
            brief = IdeaBrief(
                title = obj.optString("title"),
                platform = obj.optString("platform"),
                format = obj.optString("format"),
                aspectRatio = obj.optString("aspect_ratio", "9:16"),
                duration = obj.optString("duration"),
                style = obj.optString("style"),
                points = points,
                niche = obj.optString("niche"),
                idea = obj.optString("idea", idea),
                references = refs,
                model = obj.optString("model"),
                automatic = obj.optBoolean("automatic", false) || res.optBoolean("automatic", false),
            ),
            suggestion = res.optString("suggestion"),
            sameNicheProject = res.optString("same_niche_project"),
            referenceUrls = outUrls,
        )
    }

    fun acceptBrief(
        brief: IdeaBrief,
        projectId: String? = null,
        projectName: String? = null,
        niche: String = "",
    ): JSONObject {
        val refs = org.json.JSONArray()
        brief.references.forEach { refs.put(JSONObject().put("url", it.url).put("title", it.title)) }
        val payload = JSONObject().apply {
            put("idea", brief.idea)
            put("brief", brief.toJson())
            put("niche", niche.ifBlank { brief.niche })
            put("references", refs)
            if (!projectId.isNullOrBlank()) put("project_id", projectId)
            if (!projectName.isNullOrBlank()) put("project_name", projectName)
        }
        val res = StudioApiClient.postBlocking("/api/ideas/accept", payload, 60_000)
        if (res.isOk) {
            scope.launch { refreshProjects() }
        }
        return res.body
    }

    private fun IdeaBrief.toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("platform", platform)
        put("format", format)
        put("aspect_ratio", aspectRatio)
        put("duration", duration)
        put("style", style)
        put("niche", niche)
        put("idea", idea)
        val arr = org.json.JSONArray()
        points.forEach { arr.put(it) }
        put("points", arr)
    }

    fun refreshAgents(project: String = ""): AgentHubState {
        _agents.value = _agents.value.copy(loading = true, error = null)
        val path = if (project.isBlank()) "/api/agents" else
            "/api/agents?project=" + java.net.URLEncoder.encode(project, "UTF-8")
        val res = StudioApiClient.getBlocking(path, 60_000)
        val arr = res.optJSONArray("agents")
        if (arr == null) {
            val next = _agents.value.copy(
                loading = false,
                error = res.error.ifBlank { "Agent Hub tidak dapat dimuat" },
            )
            _agents.value = next
            return next
        }
        val list = mutableListOf<AgentInfo>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val modelsArr = obj.optJSONArray("models")
            val models = mutableListOf<AgentModel>()
            if (modelsArr != null) {
                for (m in 0 until modelsArr.length()) {
                    val mo = modelsArr.optJSONObject(m) ?: continue
                    models.add(
                        AgentModel(
                            id = mo.optString("id"),
                            label = mo.optString("label", mo.optString("id")),
                            freeClass = mo.optString("free", "unproven"),
                            freeLabel = mo.optString("freeLabel", ""),
                            suspect = mo.optBoolean("suspect", false),
                            paidForAccount = mo.optBoolean("paidForAccount", false),
                            thinkingSupported = mo.optBoolean("thinking", false),
                        )
                    )
                }
            }
            val quota = obj.optJSONObject("quota")
            list.add(
                AgentInfo(
                    id = obj.optString("id"),
                    name = obj.optString("name", obj.optString("id")),
                    ready = obj.optBoolean("ready", false),
                    models = models,
                    quotaLabel = quota?.optString("label").orEmpty(),
                    quotaRemaining = if (quota != null && !quota.isNull("remaining")) quota.optInt("remaining") else null,
                    quotaStatus = quota?.optString("status").orEmpty(),
                ),
            )
        }
        val summary = res.optJSONObject("freeSummary")
        val tiersObj = summary?.optJSONObject("perTier")
        val tiers = mutableMapOf<String, Int>()
        tiersObj?.keys()?.forEach { key -> tiers[key] = tiersObj.optInt(key, 0) }
        val warnings = mutableListOf<String>()
        summary?.optJSONArray("warnings")?.let { arr ->
            for (i in 0 until arr.length()) warnings.add(arr.optString(i))
        }
        val paidConfirmed = mutableListOf<String>()
        res.optJSONArray("paidConfirmed")?.let { arr ->
            for (i in 0 until arr.length()) paidConfirmed.add(arr.optString(i))
        }
        val next = AgentHubState(
            agents = list,
            loading = false,
            error = null,
            lastSync = res.optString("last_sync"),
            autoFree = res.optBoolean("autoFree", true),
            thinking = res.optString("thinking", "auto"),
            freeReady = summary?.optInt("ready", 0) ?: 0,
            freePerTier = tiers,
            freeWarnings = warnings,
            paidConfirmed = paidConfirmed,
        )
        _agents.value = next
        return next
    }

    /** K5: status tiap provider + alasan model terpilih, siap disalin. */
    fun agentDiagnostics(project: String = ""): AgentDiagnostics {
        val path = if (project.isBlank()) "/api/agent/diagnostics" else
            "/api/agent/diagnostics?project=" +
                java.net.URLEncoder.encode(project, "UTF-8")
        val res = StudioApiClient.getBlocking(path, 40_000)
        val arr = res.optJSONArray("providers")
        if (arr == null) {
            return AgentDiagnostics(
                error = res.error.ifBlank { "Diagnosa tidak dapat dimuat" },
            )
        }
        val rows = mutableListOf<AgentDiagnostic>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            rows.add(
                AgentDiagnostic(
                    id = obj.optString("id"),
                    name = obj.optString("name", obj.optString("id")),
                    status = obj.optString("status"),
                    ready = obj.optBoolean("ready", false),
                    models = obj.optInt("models", 0),
                ),
            )
        }
        return AgentDiagnostics(
            providers = rows,
            chosenReason = res.optString("chosenReason"),
            text = res.optString("text"),
        )
    }

    /** 100 panggilan model terakhir; tidak pernah memuat kunci API. */
    fun callHistory(): List<CallHistoryEntry> {
        val res = StudioApiClient.getBlocking("/api/agent/history", 30_000)
        val arr = res.optJSONArray("entries") ?: return emptyList()
        val out = mutableListOf<CallHistoryEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(
                CallHistoryEntry(
                    at = obj.optString("at"),
                    provider = obj.optString("provider"),
                    model = obj.optString("model"),
                    taskType = obj.optString("task_type"),
                    tokens = obj.optInt("tokens"),
                    status = obj.optString("status"),
                    latencyMs = obj.optInt("latency_ms"),
                    reason = obj.optString("reason"),
                ),
            )
        }
        return out
    }

    fun callHistorySummary(): String {
        val res = StudioApiClient.getBlocking("/api/agent/history/summary", 30_000)
        return res.optString("summary")
    }

    /** Status antrean tunda: pesan inline di chat + jumlah item menunggu. */
    fun queueStatus(): QueueState {
        val res = StudioApiClient.getBlocking("/api/agent/queue", 20_000)
        if (!res.isOk) return QueueState()
        return QueueState(
            message = res.optString("message"),
            waiting = res.optInt("waiting"),
        )
    }

    fun cancelQueue(): Int {
        val res = StudioApiClient.postBlocking("/api/agent/queue/cancel", JSONObject(), 30_000)
        return if (res.isOk) res.optInt("cancelled") else 0
    }

    /** Dipanggil foreground service: kirim tepat satu panggilan bila sudah waktunya. */
    fun drainQueue(): Boolean {
        val res = StudioApiClient.postBlocking("/api/agent/queue/drain", JSONObject(), 240_000)
        return res.isOk && res.optInt("sent") == 1
    }

    /** Tombol Segarkan di sheet Agent · Model: ambil ulang daftar /models. */
    fun refreshModels(): String {
        val res = StudioApiClient.postBlocking("/api/models/refresh", JSONObject(), 120_000)
        return if (res.isOk) "" else res.error.ifBlank { "Daftar model gagal disegarkan" }
    }

    fun loadAgentSelection(project: String): Pair<String, String> {
        val res = StudioApiClient.getBlocking("/api/projects/$project/agent")
        val sel = res.optJSONObject("selection") ?: return "auto" to ""
        return sel.optString("agent", "auto") to sel.optString("model")
    }

    fun saveAgentSelection(project: String, agent: String, model: String): JSONObject {
        val res = StudioApiClient.postBlocking(
            "/api/projects/$project/agent",
            JSONObject().put("agent", agent).put("model", model),
        )
        return res.body
    }

    /** Sakelar Auto gratis + tingkat pemikiran, tersimpan per proyek. */
    fun saveAgentOptions(
        project: String,
        agent: String,
        model: String,
        autoFree: Boolean,
        thinking: String,
        confirmPaid: Boolean = false,
    ): JSONObject {
        val payload = JSONObject()
            .put("agent", agent)
            .put("model", model)
            .put("auto_free", autoFree)
            .put("thinking", thinking)
        if (confirmPaid) payload.put("confirm_paid", true)
        val res = StudioApiClient.postBlocking("/api/projects/$project/agent", payload)
        return res.body
    }

    fun testModel(provider: String, model: String = ""): TestModelResult {
        val res = StudioApiClient.postBlocking(
            "/api/settings/providers/test-model",
            JSONObject().put("provider", provider).put("model", model),
            60_000,
        )
        return TestModelResult(
            ok = res.body.optBoolean("ok", false),
            provider = res.body.optString("provider", provider),
            requestedModel = res.body.optString("requested_model", model),
            reportedModel = res.body.optString("model"),
            latencyMs = res.body.optLong("latency_ms", 0L),
            resultText = res.body.optString("reply"),
            error = res.body.optString("error"),
        )
    }

    /** Ringkasan DNA yang sudah di-cache untuk satu tautan (tanpa unduh ulang). */
    fun cachedReference(url: String): ReferenceItem? {
        val res = StudioApiClient.getBlocking(
            "/api/references/cache?url=${java.net.URLEncoder.encode(url, "UTF-8")}",
        )
        if (!res.body.optBoolean("cached", false)) return null
        val dna = res.optJSONObject("dna") ?: return null
        return ReferenceItem(
            url = url,
            title = dna.optString("title", url),
            summary = res.optString("summary"),
        )
    }

    fun startReferenceJob(urls: List<String>, project: String = "", aspectRatio: String = "9:16"): String {
        val arr = org.json.JSONArray()
        urls.forEach { arr.put(it) }
        val res = StudioApiClient.postBlocking(
            "/api/references/resolve",
            JSONObject().put("urls", arr).put("project", project).put("aspect_ratio", aspectRatio),
        )
        return res.optString("job_id")
    }

    suspend fun awaitReferenceJob(
        jobId: String,
        timeoutMs: Long = 45_000L,
        onProgress: (ReferenceJobState) -> Unit = {},
    ): ReferenceJobState = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = ReferenceJobState(jobId, "running")
        while (System.currentTimeMillis() < deadline) {
            val res = StudioApiClient.getBlocking("/api/references/$jobId")
            val state = res.optString("state", "running")
            val items = mutableListOf<ReferenceItem>()
            val results = res.optJSONArray("results")
            if (results != null) {
                for (i in 0 until results.length()) {
                    val ro = results.optJSONObject(i) ?: continue
                    val dna = ro.optJSONObject("dna")
                    items.add(
                        ReferenceItem(
                            url = ro.optString("url"),
                            title = dna?.optString("title").orEmpty().ifBlank { ro.optString("url") },
                            summary = ro.optString("summary"),
                        ),
                    )
                }
            }
            val errors = mutableListOf<String>()
            var canUpdate = false
            val errArr = res.optJSONArray("errors")
            if (errArr != null) {
                for (i in 0 until errArr.length()) {
                    val eo = errArr.optJSONObject(i) ?: continue
                    errors.add(eo.optString("error"))
                    if (eo.optBoolean("can_update_ytdlp", false)) canUpdate = true
                }
            }
            last = ReferenceJobState(jobId, state, items, errors, canUpdate)
            onProgress(last)
            if (state in listOf("done", "error", "cancelled")) return@withContext last
            delay(700)
        }
        last.copy(state = "timeout")
    }

    fun cancelReferenceJob(jobId: String) {
        if (jobId.isBlank()) return
        scope.launch {
            StudioApiClient.postBlocking("/api/references/$jobId/cancel", JSONObject())
        }
    }

    fun updateYtdlp(): JSONObject =
        StudioApiClient.postBlocking("/media/update-ytdlp", JSONObject(), 120_000).body

    // ── Draf lokal ───────────────────────────────────────────────────────────

    fun addDraft(text: String, urls: List<String> = emptyList(), projectHint: String = ""): IdeaDraft {
        val draft = IdeaDraft(
            id = "draft_${System.currentTimeMillis()}",
            text = text.trim(),
            urls = urls,
            projectHint = projectHint,
        )
        _drafts.value = _drafts.value + draft
        return draft
    }

    fun removeDraft(id: String) {
        _drafts.value = _drafts.value.filterNot { it.id == id }
    }

    fun dismissDraft(id: String) = removeDraft(id)
}
