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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Stop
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
import androidx.compose.runtime.rememberCoroutineScope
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
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.runtime.StudioRepository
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
 * Beranda Chat-First (Tab 1): hanya mengelola Workspace (bukan Project).
 * Kotak chat di bagian bawah punya pemilih target Workspace; memilih satu
 * Workspace langsung membuat Project baru di dalamnya lalu membuka ruang chat
 * project tersebut. Pilihan "Tanpa Workspace" memulai sesi perancangan
 * Workspace baru lewat Kartu Usulan.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(
    onSelectTab: (StudioRootTab) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenProject: (String, String, Int) -> Unit,
    onOpenChat: (prompt: String, workspace: String, format: String) -> Unit = { _, _, _ -> },
    onOpenApiKeys: () -> Unit = {},
    onOpenWorkspace: (workspaceId: String) -> Unit = {},
    onOpenWorkspaceChat: (workspace: String, projectId: String, title: String, prompt: String) -> Unit =
        { _, _, _, _ -> },
    onCreateWorkspaceProject: (workspace: String, title: String) -> Map<String, Any?> = { ws, title ->
        val body = StudioProjectsRepository.createWorkspaceProject(ws, title)
        mapOf(
            "status" to body.optString("status"),
            "error" to body.optString("error"),
            "id" to (body.optJSONObject("project")?.optString("id") ?: ""),
        )
    },
) {
    val context = LocalContext.current
    val workspaces by StudioProjectsRepository.workspaces.collectAsState()
    val runtimeStatus by StudioRepository.runtimeStatus.collectAsState()
    val hubProvider by ChatController.hubProvider.collectAsState()
    val hubModel by ChatController.hubModel.collectAsState()
    val isStreaming by ChatController.isStreaming.collectAsState()
    val setupError by LinuxRuntimeManager.setupError.collectAsState()
    val imeVisible = WindowInsets.isImeVisible
    val uiScope = rememberCoroutineScope()

    var draftText by remember { mutableStateOf(LocalStore.loadHomeDraft(context)) }
    var targetWorkspaceId by remember { mutableStateOf("") }
    var selectedFormat by remember { mutableStateOf("9:16") }
    var showAgentSheet by remember { mutableStateOf(false) }
    var showTargetSheet by remember { mutableStateOf(false) }
    var showFormatSheet by remember { mutableStateOf(false) }
    var showCreateWorkspace by remember { mutableStateOf(false) }
    var newWorkspaceName by remember { mutableStateOf("") }
    var newWorkspaceNiche by remember { mutableStateOf("") }
    var newWorkspaceStyle by remember { mutableStateOf("") }
    var createWorkspaceError by remember { mutableStateOf("") }
    var creatingWorkspace by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf("") }
    var preparingProject by remember { mutableStateOf(false) }
    var kiloAcked by remember { mutableStateOf(LocalStore.isKiloNoticeAcked(context)) }
    var lastSendClickMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            StudioRepository.refreshRuntime()
            StudioProjectsRepository.refreshWorkspaces()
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
        if (hubProvider.isNotBlank() && hubProvider.lowercase() != "auto" &&
            hubModel.isNotBlank() && hubModel != "smart-auto"
        ) {
            "$providerLabel · ${hubModel.take(22)}"
        } else {
            providerLabel
        }
    }

    val targetWorkspace: StudioWorkspace? =
        workspaces.firstOrNull { it.id == targetWorkspaceId }
    val targetLabel = targetWorkspace?.name ?: "Tanpa Workspace (Buat Workspace Baru)"

    fun triggerSend() {
        val clean = draftText.trim()
        if (clean.isEmpty() || isStreaming || preparingProject) return
        val now = System.currentTimeMillis()
        if (now - lastSendClickMs < 400L) return
        lastSendClickMs = now
        sendError = ""
        if (!kiloAcked && (hubProvider == "auto" || hubProvider == "kilo")) {
            LocalStore.ackKiloNotice(context)
            kiloAcked = true
        }
        LocalStore.saveHomeDraft(context, "")
        draftText = ""
        val workspaceId = targetWorkspaceId
        if (workspaceId.isBlank()) {
            // Sesi perancangan Workspace baru: agen menyusun Kartu Usulan.
            onOpenChat(clean, "", selectedFormat)
            return
        }
        val title = clean.lineSequence().firstOrNull()?.trim().orEmpty().take(70)
            .ifBlank { "Project baru" }
        preparingProject = true
        uiScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    onCreateWorkspaceProject(workspaceId, title)
                } catch (e: Exception) {
                    mapOf("status" to "error", "error" to (e.message ?: "Project gagal dibuat"))
                }
            }
            preparingProject = false
            if (result["status"] == "ok") {
                val newId = result["id"]?.toString().orEmpty()
                withContext(Dispatchers.IO) { StudioProjectsRepository.refreshWorkspaces() }
                onOpenWorkspaceChat(workspaceId, newId, title, clean)
            } else {
                sendError = result["error"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Project gagal dibuat di workspace ini."
                draftText = clean
                LocalStore.saveHomeDraft(context, clean)
            }
        }
    }

    val statusDotColor = when {
        setupError != null -> DS.AccentDanger
        runtimeStatus.bridgeReady -> DS.AccentSuccess
        else -> DS.StatusGray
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
            // Bar Atas (56dp): Kiri = ContentStudio; Kanan = Pil status & agen aktif
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DS.TopBarHeight)
                    .background(DS.BgSurface)
                    .padding(horizontal = DS.Space16, vertical = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(text = "ContentStudio", style = DS.TypeTitle, color = DS.TextPrimary)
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
                    Text(text = activeProviderLabel, style = DS.TypeMeta, color = DS.TextPrimary)
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "Pilih Agen",
                        tint = DS.TextMuted,
                        modifier = Modifier.size(DS.IconSizeSmall),
                    )
                }
            }
            StudioRowDivider()

            Text(
                text = "WORKSPACE",
                style = DS.TypeLabel,
                color = DS.TextMuted,
                modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space6),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DS.TouchTarget)
                    .testTag("home_create_workspace")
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
                Text(text = "+ Buat Workspace", style = DS.TypeHeader, color = DS.TextPrimary)
                Text(text = "Identitas & aturan", style = DS.TypeMeta, color = DS.TextMuted)
            }
            StudioRowDivider()

            if (workspaces.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(DS.Space16),
                ) {
                    Text(
                        text = "Belum ada workspace. Buat Workspace (identitas, niche, gaya) lalu " +
                            "tambahkan Project di dalamnya. Atau tulis ide di kotak chat bawah untuk " +
                            "meminta agen merancang Workspace baru.",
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
                    items(workspaces, key = { it.id }) { ws ->
                        HomeWorkspaceRow(ws) { onOpenWorkspace(ws.id) }
                        StudioRowDivider()
                    }
                }
            }

            // Kotak Chat Cepat (Light Mode, maxLines = 5 internal scroll)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(DS.Space16)
                    .testTag("home_chat_card")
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

                if (sendError.isNotBlank()) {
                    Text(text = sendError, style = DS.TypeMeta, color = DS.AccentDanger)
                }

                // Baris kontrol bawah dalam kartu
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DS.Space6),
                    ) {
                        HomeControlPill(
                            label = targetLabel,
                            tag = "home_target_picker",
                            modifier = Modifier.weight(1f, fill = false),
                            onClick = { showTargetSheet = true },
                        )
                        HomeControlPill(
                            label = selectedFormat,
                            onClick = { showFormatSheet = true },
                        )
                    }

                    val canSend = draftText.isNotBlank() && !isStreaming && !preparingProject
                    Box(
                        modifier = Modifier
                            .size(DS.TouchTarget)
                            .testTag(if (isStreaming) "home_stop_button" else "home_send_button")
                            .semantics {
                                contentDescription = if (isStreaming) "Hentikan" else "Kirim"
                            }
                            .clip(DS.ShapeButton)
                            .background(if (canSend || isStreaming) DS.Accent else DS.BgElevated)
                            .clickable(enabled = canSend || isStreaming) {
                                if (isStreaming) ChatController.stopStreaming() else triggerSend()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isStreaming) Icons.Outlined.Stop else Icons.Outlined.ArrowUpward,
                            contentDescription = if (isStreaming) "Hentikan" else "Kirim",
                            tint = if (canSend || isStreaming) DS.TextOnLight else DS.StatusGray,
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
                subtitle = "Workspace menyimpan identitas, niche, gaya bahasa, dan aturan permanen. " +
                    "Project dibuat di dalamnya.",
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
                    .testTag("home_create_workspace_confirm")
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
                        uiScope.launch {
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
                                if (createdId.isNotBlank()) targetWorkspaceId = createdId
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
            project = "",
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

    if (showTargetSheet) {
        StudioSheet(onDismiss = { showTargetSheet = false }) {
            StudioSheetTitle(
                title = "Target tujuan",
                subtitle = "Pilih Workspace: pesan langsung menjadi Project baru di dalamnya. " +
                    "Tanpa Workspace: agen merancang Workspace baru.",
            )
            StudioChoiceRow(
                label = "Tanpa Workspace (Buat Workspace Baru)",
                selected = targetWorkspaceId.isBlank(),
                onClick = {
                    targetWorkspaceId = ""
                    showTargetSheet = false
                },
            )
            workspaces.forEach { ws ->
                StudioChoiceRow(
                    label = "${ws.name} · ${ws.projects.size} project",
                    selected = targetWorkspaceId == ws.id,
                    onClick = {
                        targetWorkspaceId = ws.id
                        showTargetSheet = false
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
}

@Composable
private fun HomeControlPill(
    label: String,
    tag: String = "",
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = DS.TouchTarget)
            .then(if (tag.isBlank()) Modifier else Modifier.testTag(tag))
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
private fun HomeWorkspaceRow(
    workspace: StudioWorkspace,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DS.RowHeight)
            .background(DS.BgSurface)
            .testTag("home_workspace_row_${workspace.id}")
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space16, vertical = DS.Space10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = workspace.name,
                style = DS.TypeHeader,
                color = DS.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    if (workspace.niche.isNotBlank()) append(workspace.niche).append(" · ")
                    append(workspace.projects.size).append(" project")
                    append(" · ").append(workspace.finalCount).append(" hasil")
                },
                style = DS.TypeMeta,
                color = DS.TextMuted,
                maxLines = 1,
            )
        }
        Text(text = "Buka", style = DS.TypeMeta, color = DS.TextSecondary)
    }
}
