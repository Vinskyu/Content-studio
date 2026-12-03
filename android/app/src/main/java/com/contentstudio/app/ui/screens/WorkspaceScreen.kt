package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.contentstudio.app.runtime.ProjectChatStore
import com.contentstudio.app.runtime.StudioApi
import com.contentstudio.app.runtime.StudioFlow
import com.contentstudio.app.runtime.WorkspaceStore
import com.contentstudio.app.ui.theme.StudioBg
import com.contentstudio.app.ui.theme.StudioBorder
import com.contentstudio.app.ui.theme.StudioPrimary
import com.contentstudio.app.ui.theme.StudioRadius
import com.contentstudio.app.ui.theme.StudioRadiusSmall
import com.contentstudio.app.ui.theme.StudioSurface
import com.contentstudio.app.ui.theme.StudioSurfaceElevated
import com.contentstudio.app.ui.theme.TextMuted
import com.contentstudio.app.ui.theme.TextPrimary
import com.contentstudio.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class WorkspaceSegment(val label: String) {
    PROJECT("Project"),
    GALERI("Galeri"),
    ATURAN("Aturan")
}

private data class WsProject(
    val name: String,
    val date: String
)

private data class WsAnchor(
    val id: String,
    val title: String,
    val url: String,
    val transcript: String,
    val mode: String,
    val domain: String,
    val mechanics: String,
    val presentation: String
)

/**
 * LAYAR 3 — WORKSPACE (Tab 2 Bottom Nav).
 *
 * Header: pil pemilih antar-Workspace + ikon cari. Segmen flat:
 * Project | Galeri | Aturan. Semua isi terisolasi per Workspace aktif.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    segment: WorkspaceSegment,
    onSegmentChange: (WorkspaceSegment) -> Unit,
    projectFilter: String,
    onOpenProject: (workspace: String, project: String, openPublish: Boolean) -> Unit,
    onNewProjectDraft: (workspace: String) -> Unit,
    onGoHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val workspaces by WorkspaceStore.workspaces.collectAsState()
    val active by WorkspaceStore.active.collectAsState()
    val chatStates by ProjectChatStore.states.collectAsState()

    var reloadKey by remember { mutableStateOf(0) }
    val projects = remember { mutableStateListOf<WsProject>() }
    var loadingProjects by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var noteIsError by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var showNewWorkspace by remember { mutableStateOf(false) }
    var newWorkspaceName by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var menuProject by remember { mutableStateOf<WsProject?>(null) }
    var renameProject by remember { mutableStateOf<WsProject?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var deleteProject by remember { mutableStateOf<WsProject?>(null) }
    var mediaProject by remember { mutableStateOf("") }

    var rules by remember { mutableStateOf("") }
    var rulesLoading by remember { mutableStateOf(false) }
    var rulesSaving by remember { mutableStateOf(false) }
    val anchors = remember { mutableStateListOf<WsAnchor>() }
    var anchorEditing by remember { mutableStateOf<WsAnchor?>(null) }
    var showAnchorDialog by remember { mutableStateOf(false) }

    fun loadProjects() {
        val ws = active ?: return
        scope.launch {
            loadingProjects = true
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    StudioApi.getJson(StudioApi.url("/api/workspace/projects", "workspace" to ws))
                }.getOrNull()
            }
            val arr = res?.optJSONArray("projects") ?: JSONArray()
            val list = mutableListOf<WsProject>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name")
                if (name.isBlank()) continue
                val stamp = o.optString("updated_at").ifBlank { o.optString("created_at") }
                list.add(WsProject(name = name, date = stamp.take(10)))
            }
            projects.clear()
            projects.addAll(list)
            loadingProjects = false
        }
    }

    fun loadRules() {
        val ws = active ?: return
        scope.launch {
            rulesLoading = true
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    StudioApi.getJson(StudioApi.url("/api/workspace", "workspace" to ws))
                }.getOrNull()
            }
            rules = res?.optJSONObject("workspace")?.optString("rules")
                ?: res?.optString("rules").orEmpty()
            val arr = res?.optJSONArray("reference_anchors")
                ?: res?.optJSONArray("anchors") ?: JSONArray()
            anchors.clear()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                anchors.add(
                    WsAnchor(
                        id = a.optString("id"),
                        title = a.optString("source_title").ifBlank { a.optString("source_url") },
                        url = a.optString("source_url"),
                        transcript = a.optString("transcript"),
                        mode = a.optString("transcript_mode", "narasi"),
                        domain = a.optString("domain"),
                        mechanics = a.optString("mechanics"),
                        presentation = a.optString("presentation_style")
                    )
                )
            }
            rulesLoading = false
        }
    }

    LaunchedEffect(Unit) { WorkspaceStore.refresh() }
    LaunchedEffect(active, reloadKey) {
        if (active != null) {
            loadProjects()
            loadRules()
        } else {
            projects.clear()
            anchors.clear()
        }
    }
    LaunchedEffect(projectFilter) {
        if (projectFilter.isNotBlank()) mediaProject = projectFilter
    }

    fun saveRules() {
        val ws = active ?: return
        scope.launch {
            rulesSaving = true
            val res = withContext(Dispatchers.IO) {
                StudioApi.postJson(
                    "/api/workspace/rules",
                    JSONObject().put("workspace", ws).put("rules", rules),
                    30000
                )
            }
            rulesSaving = false
            note = res.optString("message").ifBlank {
                if (res.optString("status") == "ok") "Aturan Workspace disimpan." else "Gagal menyimpan Aturan."
            }
            noteIsError = res.optString("status") != "ok"
        }
    }

    if (workspaces.isEmpty()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(StudioBg)
                .statusBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Belum ada Workspace",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Text(
                text = "Buat Workspace untuk mengelompokkan Project, Aturan, dan Referensi Jangkar.",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = TextMuted,
                modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlatButton(text = "+ Buat Workspace", onClick = {
                    newWorkspaceName = ""
                    showNewWorkspace = true
                })
                FlatButton(text = "Rancang Bareng AI", primary = false, onClick = onGoHome)
            }
        }

        if (showNewWorkspace) {
            CreateWorkspaceDialog(
                value = newWorkspaceName,
                onValueChange = { newWorkspaceName = it },
                onDismiss = { showNewWorkspace = false },
                onConfirm = {
                    val name = newWorkspaceName.trim()
                    if (name.isBlank()) return@CreateWorkspaceDialog
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            StudioApi.postJson("/workspaces", JSONObject().put("name", name), 30000)
                        }
                        showNewWorkspace = false
                        if (res.optString("status") == "ok") {
                            WorkspaceStore.refresh()
                            WorkspaceStore.setActive(name)
                            reloadKey++
                        } else {
                            note = res.optString("error").ifBlank { "Gagal membuat Workspace." }
                            noteIsError = true
                        }
                    }
                }
            )
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
    ) {
        // ── Header 1 baris ────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                    .clickable { showPicker = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = active ?: "Pilih Workspace",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = "Pilih Workspace",
                    tint = TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
            Box(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clickable {
                        searchOpen = !searchOpen
                        if (!searchOpen) query = ""
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (searchOpen) Icons.Outlined.Close else Icons.Outlined.Search,
                    contentDescription = if (searchOpen) "Tutup pencarian" else "Cari Project",
                    tint = TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        if (searchOpen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    textStyle = TextStyle(fontSize = 13.sp, color = TextPrimary),
                    cursorBrush = SolidColor(StudioPrimary),
                    singleLine = true,
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) {
                                Text(text = "Cari Project…", fontSize = 13.sp, color = TextMuted)
                            }
                            inner()
                        }
                    }
                )
            }
        }

        Hairline()

        // ── Segmen flat ───────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WorkspaceSegment.values().forEach { seg ->
                LightChip(
                    text = seg.label,
                    selected = segment == seg,
                    onClick = { onSegmentChange(seg) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Hairline()

        if (note.isNotBlank() && segment == WorkspaceSegment.ATURAN) {
            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                StatusNote(note, noteIsError)
            }
        }

        when (segment) {
            WorkspaceSegment.PROJECT -> {
                val filtered = projects.filter {
                    query.isBlank() || it.name.contains(query, ignoreCase = true)
                }
                Column(modifier = Modifier.weight(1f)) {
                    if (filtered.isEmpty()) {
                        Box(modifier = Modifier.weight(1f)) {
                            EmptyState(
                                title = if (loadingProjects) "Memuat Project…" else "Belum ada Project",
                                subtitle = "Mulai Project baru dari ide bebas; nama dibuat otomatis anti-eps."
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filtered) { project ->
                                val busy = chatStates[ProjectChatStore.keyOf(active.orEmpty(), project.name)]
                                    ?.let { it.busy || it.backendRunning } == true
                                ProjectRow(
                                    project = project,
                                    busy = busy,
                                    onOpen = { onOpenProject(active.orEmpty(), project.name, false) },
                                    onMenu = { menuProject = project }
                                )
                            }
                            item { Box(modifier = Modifier.size(6.dp)) }
                        }
                    }
                    Hairline()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        FlatButton(
                            text = "+ Proyek baru",
                            onClick = { onNewProjectDraft(active.orEmpty()) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            WorkspaceSegment.GALERI -> {
                GaleriScreen(
                    fixedWorkspace = active,
                    embedded = true,
                    initialProject = mediaProject.ifBlank { projectFilter },
                    modifier = Modifier.weight(1f)
                )
            }

            WorkspaceSegment.ATURAN -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                BlockLabel("Aturan Workspace")
                                Box(modifier = Modifier.weight(1f))
                                FlatButton(
                                    text = if (rulesSaving) "Menyimpan…" else "Simpan",
                                    enabled = !rulesSaving,
                                    onClick = { saveRules() }
                                )
                            }
                            BasicTextField(
                                value = rules,
                                onValueChange = { rules = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 260.dp)
                                    .background(StudioSurface, RoundedCornerShape(StudioRadius))
                                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                                    .padding(12.dp),
                                textStyle = TextStyle(
                                    fontSize = 12.sp,
                                    color = TextPrimary,
                                    lineHeight = 18.sp
                                ),
                                cursorBrush = SolidColor(StudioPrimary),
                                decorationBox = { inner ->
                                    Box {
                                        if (rules.isEmpty()) {
                                            Text(
                                                text = if (rulesLoading) {
                                                    "Memuat Aturan…"
                                                } else {
                                                    "Tulis Aturan Workspace: gaya, batasan, penamaan, format…"
                                                },
                                                fontSize = 12.sp,
                                                lineHeight = 18.sp,
                                                color = TextMuted
                                            )
                                        }
                                        inner()
                                    }
                                }
                            )
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BlockLabel("Referensi Jangkar")
                            Box(modifier = Modifier.weight(1f))
                            FlatButton(text = "Tambah", primary = false, onClick = {
                                anchorEditing = null
                                showAnchorDialog = true
                            })
                        }
                    }
                    if (anchors.isEmpty()) {
                        item {
                            EmptyState(
                                title = "Belum ada Referensi Jangkar",
                                subtitle = "Cukup diset sekali di Workspace; otomatis diwariskan ke semua Project."
                            )
                        }
                    }
                    items(anchors) { anchor ->
                        LightCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = anchor.title.ifBlank { "(tanpa judul)" },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TextPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "Edit",
                                        fontSize = 11.sp,
                                        color = TextSecondary,
                                        modifier = Modifier.clickable {
                                            anchorEditing = anchor
                                            showAnchorDialog = true
                                        }
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Hapus Referensi Jangkar",
                                        tint = TextMuted,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable {
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        StudioApi.deleteJson(
                                                            StudioApi.url(
                                                                "/api/workspace/anchor/${StudioApi.enc(anchor.id)}",
                                                                "workspace" to active.orEmpty()
                                                            ),
                                                            JSONObject().put("workspace", active.orEmpty()),
                                                            30000
                                                        )
                                                    }
                                                    note = res.optString("message")
                                                        .ifBlank { "Referensi Jangkar dihapus." }
                                                    noteIsError = res.optString("status") != "ok"
                                                    loadRules()
                                                }
                                            }
                                    )
                                }
                                Text(
                                    text = "Domain: ${anchor.domain.ifBlank { "-" }} · " +
                                        "Mekanik: ${anchor.mechanics.ifBlank { "-" }} · " +
                                        "Penyajian: ${anchor.presentation.ifBlank { anchor.mode }}",
                                    fontSize = 10.sp,
                                    color = TextMuted,
                                    lineHeight = 14.sp
                                )
                                if (anchor.transcript.isNotBlank()) {
                                    Text(
                                        text = anchor.transcript,
                                        fontSize = 10.sp,
                                        color = TextSecondary,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                        lineHeight = 14.sp
                                    )
                                }
                            }
                        }
                    }
                    item { Box(modifier = Modifier.size(6.dp)) }
                }
            }
        }
    }

    if (showPicker) {
        WorkspacePickerSheet(
            workspaces = workspaces,
            active = active,
            onSelect = { ws ->
                if (ws.isNotBlank()) {
                    WorkspaceStore.setActive(ws)
                    reloadKey++
                }
                showPicker = false
            },
            onCreate = {
                showPicker = false
                newWorkspaceName = ""
                showNewWorkspace = true
            },
            onDismiss = { showPicker = false }
        )
    }

    if (showNewWorkspace) {
        CreateWorkspaceDialog(
            value = newWorkspaceName,
            onValueChange = { newWorkspaceName = it },
            onDismiss = { showNewWorkspace = false },
            onConfirm = {
                val name = newWorkspaceName.trim()
                if (name.isBlank()) return@CreateWorkspaceDialog
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        StudioApi.postJson("/workspaces", JSONObject().put("name", name), 30000)
                    }
                    showNewWorkspace = false
                    if (res.optString("status") == "ok") {
                        WorkspaceStore.refresh()
                        WorkspaceStore.setActive(name)
                        reloadKey++
                    } else {
                        note = res.optString("error").ifBlank { "Gagal membuat Workspace." }
                        noteIsError = true
                    }
                }
            }
        )
    }

    menuProject?.let { project ->
        ModalBottomSheet(
            onDismissRequest = { menuProject = null },
            containerColor = StudioBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                Text(
                    text = project.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                MenuRow("Ubah Nama") {
                    renameProject = project
                    renameValue = project.name
                    menuProject = null
                }
                Hairline()
                MenuRow("Media Project") {
                    mediaProject = project.name
                    onSegmentChange(WorkspaceSegment.GALERI)
                    menuProject = null
                }
                Hairline()
                MenuRow("Siap Upload") {
                    menuProject = null
                    onOpenProject(active.orEmpty(), project.name, true)
                }
                Hairline()
                MenuRow("Hapus Project", danger = true) {
                    deleteProject = project
                    menuProject = null
                }
            }
        }
    }

    renameProject?.let { project ->
        val invalid = StudioFlow.isForbiddenProjectName(renameValue)
        Dialog(
            onDismissRequest = { renameProject = null },
            properties = DialogProperties(usePlatformDefaultWidth = true)
        ) {
            Column(
                modifier = Modifier
                    .background(StudioBg, RoundedCornerShape(StudioRadius))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Ubah Nama Project",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                BasicTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                        .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                        .padding(10.dp),
                    textStyle = TextStyle(fontSize = 13.sp, color = TextPrimary),
                    cursorBrush = SolidColor(StudioPrimary),
                    singleLine = true
                )
                if (invalid) {
                    Text(
                        text = "Nama tidak boleh berpola eps otomatis. Gunakan judul sesuai topik.",
                        fontSize = 11.sp,
                        color = TextSecondary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    FlatButton(text = "Batal", primary = false, onClick = { renameProject = null })
                    Box(modifier = Modifier.size(6.dp))
                    FlatButton(
                        text = "Simpan",
                        enabled = renameValue.isNotBlank() && !invalid,
                        onClick = {
                            val newName = renameValue.trim()
                            val ws = active.orEmpty()
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    StudioApi.postJson(
                                        "/api/workspace/project/rename",
                                        JSONObject()
                                            .put("workspace", ws)
                                            .put("project", project.name)
                                            .put("new_name", newName),
                                        30000
                                    )
                                }
                                if (res.optString("status") == "ok") {
                                    note = res.optString("message").ifBlank { "Nama Project diubah." }
                                    noteIsError = false
                                    ProjectChatStore.reset(ws, project.name)
                                    renameProject = null
                                    reloadKey++
                                } else {
                                    note = res.optString("message").ifBlank {
                                        res.optString("error").ifBlank { "Gagal mengubah nama." }
                                    }
                                    noteIsError = true
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    deleteProject?.let { project ->
        Dialog(
            onDismissRequest = { deleteProject = null },
            properties = DialogProperties(usePlatformDefaultWidth = true)
        ) {
            Column(
                modifier = Modifier
                    .background(StudioBg, RoundedCornerShape(StudioRadius))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Hapus Project?",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Text(
                    text = "'${project.name}' beserta chat dan publish kit-nya akan dihapus permanen.",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = TextSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatButton(text = "Hapus", onClick = {
                        val ws = active.orEmpty()
                        val name = project.name
                        deleteProject = null
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                StudioApi.postJson(
                                    "/api/workspace/project/delete",
                                    JSONObject().put("workspace", ws).put("project", name),
                                    30000
                                )
                            }
                            if (res.optString("status") == "ok") {
                                note = res.optString("message").ifBlank { "Project dihapus." }
                                noteIsError = false
                                ProjectChatStore.reset(ws, name)
                                reloadKey++
                            } else {
                                note = res.optString("message").ifBlank {
                                    res.optString("error").ifBlank { "Gagal menghapus Project." }
                                }
                                noteIsError = true
                            }
                        }
                    })
                    FlatButton(text = "Batal", primary = false, onClick = { deleteProject = null })
                }
            }
        }
    }

    if (showAnchorDialog) {
        AnchorEditorDialog(
            existing = anchorEditing,
            onDismiss = { showAnchorDialog = false },
            onSave = { url, title, mode, transcript, domain, mechanics, presentation ->
                val ws = active.orEmpty()
                scope.launch {
                    val editing = anchorEditing
                    val res = withContext(Dispatchers.IO) {
                        if (editing == null) {
                            StudioApi.postJson(
                                "/api/workspace/anchor",
                                JSONObject()
                                    .put("workspace", ws)
                                    .put("source_url", url)
                                    .put("source_title", title)
                                    .put("transcript", transcript)
                                    .put("transcript_mode", mode)
                                    .put("domain", domain)
                                    .put("mechanics", mechanics)
                                    .put("presentation_style", presentation)
                                    .put("confirmed", true),
                                60000
                            )
                        } else {
                            StudioApi.putJson(
                                StudioApi.url(
                                    "/api/workspace/anchor/${StudioApi.enc(editing.id)}",
                                    "workspace" to ws
                                ),
                                JSONObject()
                                    .put("workspace", ws)
                                    .put("transcript", transcript)
                                    .put("transcript_mode", mode)
                                    .put("domain", domain)
                                    .put("mechanics", mechanics)
                                    .put("presentation_style", presentation)
                                    .put("confirmed", true),
                                60000
                            )
                        }
                    }
                    note = res.optString("message").ifBlank {
                        if (res.optString("status") == "ok") "Referensi Jangkar disimpan." else "Gagal menyimpan Referensi Jangkar."
                    }
                    noteIsError = res.optString("status") != "ok"
                    showAnchorDialog = false
                    loadRules()
                }
            }
        )
    }
}

@Composable
private fun ProjectRow(
    project: WsProject,
    busy: Boolean,
    onOpen: () -> Unit,
    onMenu: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StudioSurface, RoundedCornerShape(StudioRadius))
            .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
            .clickable { onOpen() }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(StudioSurfaceElevated, RoundedCornerShape(StudioRadiusSmall)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.Description,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = project.name,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (project.date.isNotBlank()) {
                    Text(text = project.date, fontSize = 10.sp, color = TextMuted)
                }
                if (busy) {
                    Text(text = "Memproses...", fontSize = 10.sp, color = TextSecondary)
                }
            }
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .clickable { onMenu() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = "Menu Project",
                tint = TextMuted,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

@Composable
private fun MenuRow(text: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        text = text,
        fontSize = 13.sp,
        color = if (danger) TextPrimary else TextPrimary,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp)
    )
}

@Composable
private fun CreateWorkspaceDialog(
    value: String,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = true)
    ) {
        Column(
            modifier = Modifier
                .background(StudioBg, RoundedCornerShape(StudioRadius))
                .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Buat Workspace Baru",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                    .padding(10.dp),
                textStyle = TextStyle(fontSize = 13.sp, color = TextPrimary),
                cursorBrush = SolidColor(StudioPrimary),
                singleLine = true,
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            Text(text = "Nama Workspace", fontSize = 13.sp, color = TextMuted)
                        }
                        inner()
                    }
                }
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FlatButton(text = "Batal", primary = false, onClick = onDismiss)
                Box(modifier = Modifier.size(6.dp))
                FlatButton(text = "Simpan", enabled = value.isNotBlank(), onClick = onConfirm)
            }
        }
    }
}

@Composable
private fun AnchorEditorDialog(
    existing: WsAnchor?,
    onDismiss: () -> Unit,
    onSave: (
        url: String,
        title: String,
        mode: String,
        transcript: String,
        domain: String,
        mechanics: String,
        presentation: String
    ) -> Unit
) {
    var url by remember { mutableStateOf(existing?.url.orEmpty()) }
    var title by remember { mutableStateOf(existing?.title.orEmpty()) }
    var mode by remember { mutableStateOf(existing?.mode?.ifBlank { "narasi" } ?: "narasi") }
    var transcript by remember { mutableStateOf(existing?.transcript.orEmpty()) }
    var domain by remember { mutableStateOf(existing?.domain.orEmpty()) }
    var mechanics by remember { mutableStateOf(existing?.mechanics.orEmpty()) }
    var presentation by remember { mutableStateOf(existing?.presentation.orEmpty()) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(StudioBg)
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (existing == null) "Tambah Referensi Jangkar" else "Edit Referensi Jangkar",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Tutup",
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Hairline()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (existing == null) {
                    AnchorField("URL Sumber", url) { url = it }
                    AnchorField("Judul Sumber", title) { title = it }
                } else {
                    Text(
                        text = existing.title.ifBlank { existing.url },
                        fontSize = 12.sp,
                        color = TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LightChip(
                        text = "Narasi",
                        selected = mode == "narasi",
                        onClick = { mode = "narasi" },
                        modifier = Modifier.weight(1f)
                    )
                    LightChip(
                        text = "Tanpa Narasi",
                        selected = mode == "tanpa_narasi",
                        onClick = { mode = "tanpa_narasi" },
                        modifier = Modifier.weight(1f)
                    )
                }
                AnchorField("Transkrip Bersih / Alur Visual", transcript, minHeight = 110) { transcript = it }
                AnchorField("Domain / Subjek Asli", domain) { domain = it }
                AnchorField("Mekanik / Cara Kerja", mechanics) { mechanics = it }
                AnchorField("Gaya Penyajian", presentation) { presentation = it }
            }
            Hairline()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.End
            ) {
                FlatButton(text = "Batal", primary = false, onClick = onDismiss)
                Box(modifier = Modifier.size(6.dp))
                FlatButton(
                    text = "Simpan",
                    enabled = if (existing == null) url.isNotBlank() || title.isNotBlank() else true,
                    onClick = {
                        onSave(url.trim(), title.trim(), mode, transcript.trim(), domain.trim(), mechanics.trim(), presentation.trim())
                    }
                )
            }
        }
    }
}

@Composable
private fun AnchorField(
    label: String,
    value: String,
    minHeight: Int = 40,
    onValueChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight.dp)
                .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                .padding(10.dp),
            textStyle = TextStyle(fontSize = 12.sp, color = TextPrimary, lineHeight = 17.sp),
            cursorBrush = SolidColor(StudioPrimary)
        )
    }
}
