package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.LocalStore
import com.contentstudio.app.runtime.ProjectSummary
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.runtime.WorkspaceProject
import com.contentstudio.app.runtime.StudioWorkspace
import com.contentstudio.app.ui.components.AgentPickerSheet
import com.contentstudio.app.ui.components.StudioBottomBar
import com.contentstudio.app.ui.components.StudioRootTab
import com.contentstudio.app.ui.theme.StudioChoiceRow
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem
private val FORMAT_OPTIONS = listOf("9:16", "16:9", "Naskah", "Audio")

/**
 * Beranda Chat-First (Tab 1): Bar atas dengan pil status/agen nyata,
 * kotak chat cepat (maxLines = 5, scroll internal), dan daftar channel/proyek
 * dari cache lokal tanpa kartu besar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(
    onSelectTab: (StudioRootTab) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenProject: (String, String, Int) -> Unit,
    onOpenChat: (prompt: String, workspace: String, format: String) -> Unit = { _, _, _ -> },
    onOpenApiKeys: () -> Unit = {},
    onOpenWorkspaceProject: (workspace: String, projectId: String, title: String) -> Unit =
        { _, _, _ -> },
) {
    val context = LocalContext.current
    val projects by StudioProjectsRepository.projects.collectAsState()
    val workspaces by StudioProjectsRepository.workspaces.collectAsState()
    val runtimeStatus by StudioRepository.runtimeStatus.collectAsState()
    val hubProvider by ChatController.hubProvider.collectAsState()
    val hubModel by ChatController.hubModel.collectAsState()
    val setupError by LinuxRuntimeManager.setupError.collectAsState()
    val imeVisible = WindowInsets.isImeVisible

    var draftText by remember { mutableStateOf(LocalStore.loadHomeDraft(context)) }
    var selectedTarget by remember { mutableStateOf("Bebas") }
    var selectedFormat by remember { mutableStateOf("9:16") }
    var showAgentSheet by remember { mutableStateOf(false) }
    var showChannelSheet by remember { mutableStateOf(false) }
    var showFormatSheet by remember { mutableStateOf(false) }
    var selectedWorkspaceId by remember { mutableStateOf("") }
    var showCreateProject by remember { mutableStateOf(false) }
    var showCreateWorkspace by remember { mutableStateOf(false) }
    var newWorkspaceName by remember { mutableStateOf("") }
    var newWorkspaceNiche by remember { mutableStateOf("") }
    var newWorkspaceStyle by remember { mutableStateOf("") }
    var createWorkspaceError by remember { mutableStateOf("") }
    var creatingWorkspace by remember { mutableStateOf(false) }
    var newProjectTitle by remember { mutableStateOf("") }
    var createProjectError by remember { mutableStateOf("") }
    var creatingProject by remember { mutableStateOf(false) }
    var kiloAcked by remember { mutableStateOf(LocalStore.isKiloNoticeAcked(context)) }
    var lastSendClickMs by remember { mutableLongStateOf(0L) }
    var isSending by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            StudioRepository.refreshRuntime()
            StudioProjectsRepository.refreshProjects()
            val list = StudioProjectsRepository.refreshWorkspaces()
            if (selectedWorkspaceId.isBlank()) {
                selectedWorkspaceId = list.firstOrNull()?.id ?: ""
            }
        }
    }

    val activeProviderLabel = remember(hubProvider, hubModel) {
        val providerLabel = when (hubProvider.lowercase()) {
            "", "auto" -> "Auto"
            "groq" -> "Groq"
            "gemini" -> "Gemini"
            "openrouter" -> "OpenRouter"
            "cloudflare" -> "Cloudflare"
            "kilo" -> "Kilo"
            "nvidia" -> "NVIDIA"
            "cohere" -> "Cohere"
            "antigravity" -> "Antigravity"
            else -> hubProvider
        }
        // Mode manual: tampilkan model yang benar-benar aktif, bukan hanya provider.
        if (hubProvider.isNotBlank() && hubProvider.lowercase() != "auto" &&
            hubModel.isNotBlank() && hubModel != "smart-auto"
        ) {
            "$providerLabel · ${hubModel.take(22)}"
        } else {
            providerLabel
        }
    }

    val activeWorkspace = workspaces.firstOrNull { it.id == selectedWorkspaceId }
    val workspaceProjects: List<WorkspaceProject> = activeWorkspace?.projects.orEmpty()

    val statusDotColor = when {
        setupError != null -> DS.AccentDanger
        runtimeStatus.bridgeReady -> DS.AccentSuccess
        else -> DS.StatusGray
    }

    fun triggerSend() {
        val clean = draftText.trim()
        if (clean.isEmpty() || isSending) return
        val now = System.currentTimeMillis()
        if (now - lastSendClickMs < 400L) return
        lastSendClickMs = now
        isSending = true
        if (!kiloAcked && (hubProvider == "auto" || hubProvider == "kilo")) {
            LocalStore.ackKiloNotice(context)
            kiloAcked = true
        }
        LocalStore.saveHomeDraft(context, "")
        draftText = ""
        val workspace = if (selectedTarget == "Bebas") "" else selectedTarget
        onOpenChat(clean, workspace, selectedFormat)
    }

    Scaffold(
        containerColor = DS.BgCanvas,
        bottomBar = {
            if (!imeVisible) {
                StudioBottomBar(selected = StudioRootTab.PROJECTS, onSelect = onSelectTab)
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .background(DS.BgCanvas),
        ) {
            // Bar Atas (56dp): Kiri = ContentStudio; Kanan = Pil status & pemilih Agen aktif
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DS.TopBarHeight)
                    .background(DS.BgSurface)
                    .padding(horizontal = DS.Space16, vertical = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "ContentStudio",
                    style = DS.TypeTitle,
                    color = DS.TextPrimary,
                )
                Row(
                    modifier = Modifier
                        .testTag("home_agent_pill")
                        .heightIn(min = DS.TouchTarget)
                        .clip(DS.ShapeButton)
                        .background(DS.BgCanvas)
                        .border(1.dp, DS.DividerSubtle, DS.ShapeButton)
                        .clickable { showAgentSheet = true }
                        .padding(horizontal = DS.Space12),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DS.Space6),
                ) {
                    Box(
                        modifier = Modifier
                            .size(DS.DotSize)
                            .clip(CircleShape)
                            .background(statusDotColor),
                    )
                    Text(
                        text = activeProviderLabel,
                        style = DS.TypeMeta,
                        color = DS.TextPrimary,
                    )
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "Pilih Agen",
                        tint = DS.TextMuted,
                        modifier = Modifier.size(DS.IconSizeSmall),
                    )
                }
            }
            StudioRowDivider()

            // Workspace induk (setiap workspace punya banyak project sendiri)
            Text(
                text = "WORKSPACE",
                style = DS.TypeLabel,
                color = DS.TextMuted,
                modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space6),
            )
            if (workspaces.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = DS.Space16,
                        vertical = DS.Space4,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                ) {
                    items(workspaces, key = { it.id }) { ws ->
                        HomeControlPill(
                            label = "${ws.name} (${ws.projects.size})",
                            selected = ws.id == selectedWorkspaceId,
                            onClick = { selectedWorkspaceId = ws.id },
                        )
                    }
                }
            }
            StudioRowDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DS.TouchTarget)
                    .clickable {
                        newWorkspaceName = ""
                        newWorkspaceNiche = ""
                        newWorkspaceStyle = ""
                        createWorkspaceError = ""
                        showCreateWorkspace = true
                    }
                    .padding(horizontal = DS.Space16, vertical = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(text = "Workspace baru", style = DS.TypeHeader, color = DS.TextPrimary)
                Text(text = "Buat", style = DS.TypeMeta, color = DS.TextSecondary)
            }
            StudioRowDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DS.TouchTarget)
                    .clickable {
                        newProjectTitle = ""
                        createProjectError = ""
                        showCreateProject = true
                    }
                    .padding(horizontal = DS.Space16, vertical = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Project baru di ${activeWorkspace?.name ?: "workspace ini"}",
                    style = DS.TypeBodySmall,
                    color = DS.TextSecondary,
                )
                Text(text = "Tambah", style = DS.TypeMeta, color = DS.TextSecondary)
            }
            StudioRowDivider()

            if (workspaceProjects.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(DS.Space16),
                ) {
                    Text(
                        text = if (workspaces.isEmpty()) {
                            "Belum ada workspace. Mulai dengan membuat Workspace (identitas, niche, gaya), lalu tambahkan Project di dalamnya."
                        } else {
                            "Workspace ini belum punya project. Tambahkan project baru untuk topik nyata."
                        },
                        style = DS.TypeBodySmall,
                        color = DS.TextMuted,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    items(workspaceProjects, key = { it.id }) { project ->
                        HomeWorkspaceProjectRow(project) {
                            onOpenWorkspaceProject(
                                project.workspace.ifBlank { selectedWorkspaceId },
                                project.id,
                                project.title,
                            )
                        }
                        StudioRowDivider()
                    }
                }
            }
            // Kotak Chat Cepat (Light Mode, maxLines = 5 internal scroll)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(DS.Space16)
                    .clip(DS.ShapeCard)
                    .background(DS.BgSurface)
                    .border(1.dp, DS.DividerSubtle, DS.ShapeCard)
                    .padding(DS.Space12),
                verticalArrangement = Arrangement.spacedBy(DS.Space10),
            ) {
                if (!kiloAcked && (hubProvider.isBlank() || hubProvider == "auto" || hubProvider == "kilo")) {
                    Text(
                        text = "Mode anonim Kilo aktif sebelum kunci diisi: jangan kirim data sensitif atau rahasia.",
                        style = DS.TypeMeta,
                        color = DS.TextMuted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(DS.ShapeInner)
                            .background(DS.BgCanvas)
                            .padding(DS.Space8),
                    )
                }

                BasicTextField(
                    value = draftText,
                    onValueChange = {
                        draftText = it
                        LocalStore.saveHomeDraft(context, it)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp, max = 128.dp)
                        .testTag("home_chat_input"),
                    textStyle = DS.TypeBody.copy(color = DS.TextPrimary),
                    cursorBrush = SolidColor(DS.Accent),
                    maxLines = 5,
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = DS.Space4),
                        ) {
                            if (draftText.isEmpty()) {
                                Text(
                                    text = "Tulis ide konten atau perintah...",
                                    style = DS.TypeBody,
                                    color = DS.TextMuted,
                                )
                            }
                            innerTextField()
                        }
                    },
                )

                // Baris kontrol bawah dalam kartu
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DS.Space6),
                    ) {
                        HomeControlPill(
                            label = selectedTarget,
                            onClick = { showChannelSheet = true },
                        )
                        HomeControlPill(
                            label = selectedFormat,
                            onClick = { showFormatSheet = true },
                        )
                    }

                    val canSend = draftText.isNotBlank() && !isSending
                    Box(
                        modifier = Modifier
                            .size(DS.TouchTarget)
                            .testTag("home_send_button")
                            .semantics { contentDescription = "Kirim" }
                            .clip(DS.ShapeButton)
                            .background(if (canSend) DS.Accent else DS.BgElevated)
                            .clickable(enabled = canSend) { triggerSend() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowUpward,
                            contentDescription = "Kirim",
                            tint = if (canSend) DS.TextOnLight else DS.StatusGray,
                            modifier = Modifier.size(DS.IconSize),
                        )
                    }
                }
            }

        }
    }

    if (showCreateWorkspace) {
        StudioSheet(onDismiss = { showCreateWorkspace = false }) {
            StudioSheetTitle(
                title = "Workspace baru",
                subtitle = "Workspace menyimpan identitas, niche, gaya bahasa, dan aturan permanen. "
                    + "Project dibuat di dalamnya.",
            )
            listOf(
                Triple("Nama workspace", newWorkspaceName, { v: String -> newWorkspaceName = v }),
                Triple("Niche", newWorkspaceNiche, { v: String -> newWorkspaceNiche = v }),
                Triple("Gaya bahasa / tone", newWorkspaceStyle, { v: String -> newWorkspaceStyle = v }),
            ).forEach { (label, value, onChange) ->
                Column(verticalArrangement = Arrangement.spacedBy(DS.Space4)) {
                    Text(text = label, style = DS.TypeMeta, color = DS.TextMuted)
                    BasicTextField(
                        value = value,
                        onValueChange = onChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(DS.ShapeInner)
                            .background(DS.BgCanvas)
                            .padding(DS.Space12),
                        textStyle = DS.TypeBody.copy(color = DS.TextPrimary),
                        cursorBrush = SolidColor(DS.Accent),
                        singleLine = true,
                        decorationBox = { inner -> Box { inner() } },
                    )
                }
            }
            if (createWorkspaceError.isNotBlank()) {
                Text(text = createWorkspaceError, style = DS.TypeMeta, color = DS.AccentDanger)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DS.TouchTarget)
                    .clip(DS.ShapeButton)
                    .background(if (creatingWorkspace) DS.BgElevated else DS.Accent)
                    .clickable(enabled = !creatingWorkspace) {
                        val name = newWorkspaceName.trim()
                        if (name.isEmpty()) {
                            createWorkspaceError = "Nama workspace belum diisi."
                            return@clickable
                        }
                        creatingWorkspace = true
                        createWorkspaceError = ""
                        kotlinx.coroutines.MainScope().launch {
                            val res = withContext(Dispatchers.IO) {
                                StudioProjectsRepository.createWorkspace(
                                    name,
                                    newWorkspaceNiche.trim(),
                                    newWorkspaceStyle.trim(),
                                    selectedFormat,
                                )
                            }
                            creatingWorkspace = false
                            if (res.optString("status") == "ok") {
                                val createdId = res.optJSONObject("workspace")?.optString("id") ?: ""
                                StudioProjectsRepository.refreshWorkspaces()
                                if (createdId.isNotBlank()) selectedWorkspaceId = createdId
                                showCreateWorkspace = false
                            } else {
                                createWorkspaceError = res.optString("error", "Workspace gagal dibuat")
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (creatingWorkspace) "Membuat..." else "Buat workspace",
                    style = DS.TypeBody,
                    color = if (creatingWorkspace) DS.TextMuted else DS.TextOnLight,
                )
            }
        }
    }

    if (showAgentSheet) {
        AgentPickerSheet(
            project = if (selectedTarget == "Bebas") "" else selectedTarget,
            onDismiss = { showAgentSheet = false },
            onSelectionChanged = { provider, model ->
                ChatController.setHubSelection(provider, model, ChatController.hubEffort.value)
                showAgentSheet = false
            },
            onOpenApiKeys = {
                showAgentSheet = false
                onOpenApiKeys()
            },
        )
    }

    if (showChannelSheet) {
        StudioSheet(onDismiss = { showChannelSheet = false }) {
            StudioSheetTitle(title = "Target Konten")
            StudioChoiceRow(
                label = "Bebas (Inbox)",
                selected = selectedTarget == "Bebas",
                onClick = {
                    selectedTarget = "Bebas"
                    showChannelSheet = false
                },
            )
            projects.forEach { proj ->
                StudioChoiceRow(
                    label = proj.name,
                    selected = selectedTarget == proj.name,
                    onClick = {
                        selectedTarget = proj.name
                        showChannelSheet = false
                    },
                )
            }
        }
    }

    if (showFormatSheet) {
        StudioSheet(onDismiss = { showFormatSheet = false }) {
            StudioSheetTitle(title = "Format Konten")
            FORMAT_OPTIONS.forEach { fmt ->
                StudioChoiceRow(
                    label = fmt,
                    selected = selectedFormat == fmt,
                    onClick = {
                        selectedFormat = fmt
                        showFormatSheet = false
                    },
                )
            }
        }
    }

    if (showCreateProject) {
        StudioSheet(onDismiss = { showCreateProject = false }) {
            StudioSheetTitle(
                title = "Project baru",
                subtitle = "Satu workspace bisa punya banyak project. Judul memakai topik nyata, bukan label Eps.",
            )
            BasicTextField(
                value = newProjectTitle,
                onValueChange = { newProjectTitle = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("new_project_title")
                    .clip(DS.ShapeInner)
                    .background(DS.BgCanvas)
                    .padding(DS.Space12),
                textStyle = DS.TypeBody.copy(color = DS.TextPrimary),
                cursorBrush = SolidColor(DS.Accent),
                singleLine = true,
                decorationBox = { inner ->
                    Box {
                        if (newProjectTitle.isEmpty()) {
                            Text("Judul project", style = DS.TypeBody, color = DS.TextMuted)
                        }
                        inner()
                    }
                },
            )
            if (createProjectError.isNotBlank()) {
                Text(text = createProjectError, style = DS.TypeMeta, color = DS.AccentDanger)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DS.TouchTarget)
                    .clip(DS.ShapeButton)
                    .background(if (creatingProject) DS.BgElevated else DS.Accent)
                    .clickable(enabled = !creatingProject) {
                        val title = newProjectTitle.trim()
                        if (title.isEmpty()) {
                            createProjectError = "Judul project belum diisi."
                            return@clickable
                        }
                        creatingProject = true
                        createProjectError = ""
                        kotlinx.coroutines.MainScope().launch {
                            val wsName = selectedWorkspaceId
                            if (wsName.isBlank()) {
                                creatingProject = false
                                createProjectError =
                                    "Buat workspace terlebih dahulu, lalu tambahkan project di dalamnya."
                                return@launch
                            }
                            val res = withContext(Dispatchers.IO) {
                                StudioProjectsRepository.createWorkspaceProject(wsName, title, selectedFormat)
                            }
                            creatingProject = false
                            if (res.optString("status") == "ok") {
                                StudioProjectsRepository.refreshWorkspaces()
                                selectedWorkspaceId = wsName
                                showCreateProject = false
                                newProjectTitle = ""
                            } else {
                                createProjectError = res.optString("error", "Project gagal dibuat")
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (creatingProject) "Membuat..." else "Buat project",
                    style = DS.TypeBody,
                    color = if (creatingProject) DS.TextMuted else DS.TextOnLight,
                )
            }
        }
    }
}

@Composable
private fun HomeControlPill(
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = DS.TouchTarget)
            .clip(DS.ShapeButton)
            .background(if (selected) DS.TextPrimary else DS.BgCanvas)
            .border(1.dp, DS.DividerSubtle, DS.ShapeButton)
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space10),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = DS.TypeMeta,
            color = if (selected) DS.TextOnLight else DS.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeWorkspaceProjectRow(
    project: WorkspaceProject,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DS.RowHeight)
            .background(DS.BgSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space16, vertical = DS.Space10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = project.title,
                style = DS.TypeHeader,
                color = DS.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    append(project.statusLabel)
                    append(" · ").append(project.rawCount).append(" bahan")
                    append(" · ").append(project.finalCount).append(" hasil")
                    if (project.model.isNotBlank()) append(" · ").append(project.model)
                },
                style = DS.TypeMeta,
                color = DS.TextMuted,
                maxLines = 1,
            )
        }
        Text(text = "Buka", style = DS.TypeMeta, color = DS.TextSecondary)
    }
}

@Composable
private fun HomeProjectFlatRow(
    project: ProjectSummary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DS.RowHeight)
            .background(DS.BgSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space16, vertical = DS.Space10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = project.name,
                style = DS.TypeHeader,
                color = DS.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildString {
                if (project.niche.isNotBlank()) append(project.niche).append(" · ")
                append(project.progressLabel)
            }
            Text(
                text = sub,
                style = DS.TypeMeta,
                color = DS.TextMuted,
                maxLines = 1,
            )
        }
        Text(
            text = "Buka",
            style = DS.TypeMeta,
            color = DS.TextSecondary,
        )
    }
}
