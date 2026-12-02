package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.ui.components.AgentPickerSheet
import com.contentstudio.app.ui.components.StudioMarkdownText
import com.contentstudio.app.ui.components.StudioProject
import com.contentstudio.app.ui.components.StudioStage
import com.contentstudio.app.ui.components.extractUrls
import com.contentstudio.app.ui.components.loadStudioProject
import com.contentstudio.app.ui.theme.StudioActionProgress
import com.contentstudio.app.ui.theme.StudioCard
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioIconButton
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioStatusDot
import com.contentstudio.app.ui.theme.StudioTextAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun ProjectChatScreen(
    project: String,
    branch: String,
    projectId: String = "",
    initialPrompt: String = "",
    onBack: () -> Unit,
    onOpenStage: (StudioStage) -> Unit,
    onOpenAgentPicker: () -> Unit,
    onOpenApiKeys: () -> Unit = {},
    embedded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages by ChatController.messages.collectAsState()
    val isStreaming by ChatController.isStreaming.collectAsState()
    val thinking by ChatController.thinkingEntries.collectAsState()
    val liveStatus by ChatController.liveStatus.collectAsState()
    val slowAction by ChatController.slowActionState.collectAsState()
    val agentReady by LinuxRuntimeManager.agentReady.collectAsState()
    val agentStatus by LinuxRuntimeManager.agentStatus.collectAsState()

    var draft by remember(branch) { mutableStateOf(com.contentstudio.app.runtime.LocalStore.loadChatDraft(context, branch)) }
    var urls = remember { mutableStateListOf<String>() }
    var projectData by remember { mutableStateOf(StudioProject(name = branch)) }
    var showStageSheet by remember { mutableStateOf(false) }
    var showAgentSheet by remember { mutableStateOf(false) }
    var initialSent by remember(initialPrompt) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val isAtBottom by remember {
        androidx.compose.runtime.derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            last == null || last.index >= (info.totalItemsCount - 2).coerceAtLeast(0)
        }
    }

    LaunchedEffect(branch, project) {
        LinuxRuntimeManager.setActiveWorkspace(branch)
        projectData = withContext(Dispatchers.IO) { loadStudioProject(branch) }
        // Pilihan model eksplisit milik project menang; selain itu pertahankan
        // pilihan global (jangan reset ke Auto saat layar dibuka ulang).
        val (agent, model) = withContext(Dispatchers.IO) {
            StudioProjectsRepository.loadAgentSelection(project)
        }
        if (agent.isNotBlank() && agent != "auto") {
            ChatController.setHubSelection(
                agent,
                model.ifBlank { "smart-auto" },
                ChatController.hubEffort.value,
                persist = false,
            )
        }
        ChatController.ensureInitialized()
        // Chat TERISOLASI per project: muat chat.json project ini saja.
        if (projectId.isNotBlank()) {
            ChatController.openProjectChat(branch, projectId)
        } else {
            ChatController.refreshSessions()
        }
        withContext(Dispatchers.IO) { StudioProjectsRepository.refreshAgents() }
    }

    LaunchedEffect(initialPrompt) {
        val cleanInit = initialPrompt.trim()
        if (cleanInit.isNotBlank() && !initialSent) {
            initialSent = true
            ChatController.sendMessage(cleanInit, branch, projectId = projectId)
        }
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty() && isAtBottom) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    // Status antrean inline di chat (tanpa dialog) + tombol Batal.
    var queueMessage by remember { mutableStateOf("") }
    LaunchedEffect(branch) {
        while (true) {
            val status = withContext(Dispatchers.IO) { StudioProjectsRepository.queueStatus() }
            queueMessage = status.message
            kotlinx.coroutines.delay(5_000)
        }
    }

    fun send() {
        val text = draft.trim()
        if (text.isBlank() || isStreaming) return
        val links = urls.toList()
        val prompt = if (links.isEmpty()) {
            text
        } else {
            val summaries = links.map { link ->
                val cached = StudioProjectsRepository.cachedReference(link)
                cached?.summary?.ifBlank { null } ?: link
            }
            "$text\n\nReferensi:\n" + summaries.joinToString("\n") { "- $it" }
        }
        if (ChatController.sendMessage(prompt, branch, projectId = projectId)) {
            if (links.isNotEmpty()) {
                scope.launch {
                    val jobId = withContext(Dispatchers.IO) {
                        StudioProjectsRepository.startReferenceJob(links, branch, projectData.aspectRatio)
                    }
                    if (jobId.isNotBlank()) {
                        withContext(Dispatchers.IO) { StudioProjectsRepository.awaitReferenceJob(jobId, 45_000L) }
                    }
                }
            }
            draft = ""
            com.contentstudio.app.runtime.LocalStore.saveChatDraft(context, branch, "")
            urls.clear()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        // Bar atas milik layar Cabang saat tertanam (L5), jadi tidak digambar ulang.
        if (!embedded) Column(modifier = Modifier.fillMaxWidth().background(DS.BgCanvas)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DS.Space8, vertical = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DS.Space2),
            ) {
                StudioIconButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Kembali",
                    onClick = onBack,
                )
                Text(
                    text = project,
                    style = DS.TypeTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .clip(DS.ShapeButton)
                        .background(DS.BgSurface)
                        .clickable { showStageSheet = true }
                        .padding(horizontal = DS.Space10, vertical = DS.Space6),
                ) {
                    Text(
                        text = if (projectData.stage.isBlank()) "Tahap" else projectData.stage.replaceFirstChar { it.uppercase() },
                        style = DS.TypeMeta,
                        color = DS.TextSecondary,
                    )
                }
            }
            StudioRowDivider()
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(DS.Space16),
            verticalArrangement = Arrangement.spacedBy(DS.Space12),
        ) {
            if (messages.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(DS.Space10)) {
                        Text(
                            text = "Mulai dari naskah, atau minta agen menyusun alurnya.",
                            style = DS.TypeBodySmall,
                        )
                        StageCards(projectData, onOpenStage)
                    }
                }
            }
            itemsIndexed(messages, key = { _, item -> item.id }) { index, message ->
                if (message.isUser) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = DS.BubbleMaxWidth)
                                .clip(DS.ShapeCard)
                                .background(DS.BgElevated)
                                .padding(horizontal = DS.Space12, vertical = DS.Space10),
                        ) {
                            Text(text = message.text, style = DS.TypeBody)
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(DS.Space8)) {
                        if (message.text.isNotBlank()) StudioMarkdownText(text = message.text)
                        if (message.isStreaming) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = liveStatus.ifBlank { "Agen bekerja…" },
                                    style = DS.TypeMeta,
                                    color = DS.TextSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                StudioTextAction(text = "Stop", onClick = { ChatController.stopStreaming() })
                            }
                            StudioActionProgress()
                        } else {
                            StageCards(projectData, onOpenStage)
                            message.hubMeta?.let { meta ->
                                if (meta.model.isNotBlank() || meta.provider.isNotBlank()) {
                                    val latText = if (meta.latencyMs > 0) "${meta.latencyMs}ms" else "${message.processDurationMs}ms"
                                    val provLabel = meta.actualProvider.ifBlank { meta.provider }.ifBlank { "auto" }
                                    val modelLabel = meta.actualModel.ifBlank { meta.model }.ifBlank { "default" }
                                    val modeLabel = if (meta.mode == "manual") "Manual" else "Auto"
                                    val metaLine = buildString {
                                        append(modeLabel)
                                        if (meta.routingReason.isNotBlank()) append(" · ").append(meta.routingReason)
                                        append(" · ").append(provLabel).append(" · ").append(modelLabel)
                                        append(" · ").append(latText)
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(DS.Space10),
                                    ) {
                                        Text(
                                            text = metaLine,
                                            style = DS.TypeMeta,
                                            color = DS.TextMuted,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        StudioTextAction(
                                            text = "Salin",
                                            onClick = {
                                                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Balasan AI", message.text))
                                                android.widget.Toast.makeText(context, "Disalin", android.widget.Toast.LENGTH_SHORT).show()
                                            },
                                        )
                                        if (meta.retryProvider.isNotBlank() && meta.retryModel.isNotBlank()) {
                                            StudioTextAction(
                                                text = "Ulangi model lain",
                                                onClick = {
                                                    val lastUser = messages.lastOrNull { it.isUser }?.text
                                                        ?: return@StudioTextAction
                                                    ChatController.retryWithOtherModel(
                                                        lastUser,
                                                        branch,
                                                        meta.retryProvider,
                                                        meta.retryModel,
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            val suggestion = message.suggestions.firstOrNull()
                            if (!suggestion.isNullOrBlank()) {
                                Box(
                                    modifier = Modifier
                                        .clip(DS.ShapeButton)
                                        .background(DS.BgSurface)
                                        .clickable {
                                            ChatController.sendMessage(suggestion, branch)
                                        }
                                        .padding(horizontal = DS.Space10, vertical = DS.Space6),
                                ) {
                                    Text(text = suggestion, style = DS.TypeMeta)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!isAtBottom && messages.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DS.Space16, vertical = DS.Space4),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .clip(DS.ShapeButton)
                        .background(DS.BgSurface)
                        .clickable {
                            scope.launch { listState.animateScrollToItem(messages.lastIndex) }
                        }
                        .padding(horizontal = DS.Space12, vertical = DS.Space6),
                ) {
                    Text(text = "Ke bawah", style = DS.TypeMeta, color = DS.TextPrimary)
                }
            }
        }

        slowAction?.let { slow ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DS.BgSurface)
                    .padding(horizontal = DS.Space16, vertical = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                Text(
                    text = slow.message,
                    style = DS.TypeMeta,
                    color = DS.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (slow.isStalledPartial) {
                    StudioTextAction(
                        text = "Lanjutkan",
                        onClick = { ChatController.sendMessage("Lanjutkan jawaban sebelumnya.", branch) },
                    )
                    StudioTextAction(
                        text = "Ulangi model lain",
                        onClick = { showAgentSheet = true },
                    )
                } else if (slow.canSwitchModel) {
                    StudioTextAction(
                        text = "Ganti Model Cepat",
                        onClick = {
                            ChatController.stopStreaming()
                            showAgentSheet = true
                        },
                    )
                } else {
                    StudioTextAction(
                        text = "Hentikan",
                        onClick = { ChatController.stopStreaming() },
                    )
                }
            }
        }

        if (queueMessage.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DS.BgSurface)
                    .padding(horizontal = DS.Space16, vertical = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                Text(
                    text = queueMessage,
                    style = DS.TypeMeta,
                    color = DS.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                StudioTextAction(
                    text = "Batal",
                    onClick = {
                        queueMessage = ""
                        scope.launch(Dispatchers.IO) { StudioProjectsRepository.cancelQueue() }
                    },
                )
            }
        }

        // Kartu usulan workspace: hanya tersimpan setelah Konfirmasi & Simpan.
        ChatController.workspaceProposal.collectAsState().value?.let { pending ->
            WorkspaceProposalCard(
                proposal = pending,
                project = branch,
                onDismiss = { ChatController.dismissWorkspaceProposal() },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DS.BgCanvas)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            StudioRowDivider()
            Column(modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space8)) {
                // Chip [Agent · Model]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(DS.ShapeButton)
                            .background(DS.BgSurface)
                            .clickable { showAgentSheet = true }
                            .padding(horizontal = DS.Space10, vertical = DS.Space6),
                    ) {
                        Text(
                            text = "${ChatController.hubProvider.value.replaceFirstChar { it.uppercase() }} · ${ChatController.hubModel.value}",
                            style = DS.TypeMeta,
                            color = DS.TextSecondary,
                        )
                    }
                    if (!agentReady) {
                        Text(
                            text = agentStatus.ifBlank { "Agen belum siap" },
                            style = DS.TypeMeta,
                            color = DS.AccentDanger,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (urls.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = DS.Space6),
                        horizontalArrangement = Arrangement.spacedBy(DS.Space6),
                    ) {
                        urls.forEach { url ->
                            Row(
                                modifier = Modifier
                                    .clip(DS.ShapeInner)
                                    .background(DS.BgSurface)
                                    .padding(start = DS.Space8, end = DS.Space4, top = DS.Space2, bottom = DS.Space2),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = url.removePrefix("https://").take(28),
                                    style = DS.TypeMeta,
                                    maxLines = 1,
                                )
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Hapus tautan",
                                    tint = DS.TextMuted,
                                    modifier = Modifier
                                        .size(DS.IconSizeSmall)
                                        .clickable { urls.remove(url) },
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = DS.Space8),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                ) {
                    StudioIconButton(
                        icon = Icons.Outlined.AttachFile,
                        contentDescription = "Lampirkan tautan",
                        onClick = {
                            val found = extractUrls(draft).filterNot { urls.contains(it) }
                            found.take(3 - urls.size).forEach { urls.add(it) }
                        },
                    )
                    BasicTextField(
                        value = draft,
                        onValueChange = {
                            draft = it
                            com.contentstudio.app.runtime.LocalStore.saveChatDraft(context, branch, it)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .clip(DS.ShapeInput)
                            .background(DS.BgSurface)
                            .padding(horizontal = DS.Space12, vertical = DS.Space12),
                        textStyle = DS.TypeBody.copy(color = DS.TextPrimary),
                        cursorBrush = SolidColor(DS.TextPrimary),
                        maxLines = 5,
                        enabled = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Default,
                        ),
                        decorationBox = { inner ->
                            Box {
                                if (draft.isEmpty()) {
                                    Text(
                                        text = "Tulis pesan untuk agen...",
                                        style = DS.TypeBody,
                                        color = DS.TextMuted,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    if (isStreaming) {
                        Box(
                            modifier = Modifier
                                .size(DS.TouchTarget)
                                .clip(DS.ShapeButton)
                                .background(DS.AccentDanger)
                                .clickable { ChatController.stopStreaming() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Hentikan",
                                tint = DS.TextOnLight,
                                modifier = Modifier.size(DS.IconSize),
                            )
                        }
                    } else {
                        val canSend = draft.isNotBlank()
                        Box(
                            modifier = Modifier
                                .size(DS.TouchTarget)
                                .clip(DS.ShapeButton)
                                .background(if (canSend) DS.Accent else DS.BgElevated)
                                .clickable(enabled = canSend) { send() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Send,
                                contentDescription = "Kirim",
                                tint = if (canSend) DS.TextOnLight else DS.StatusGray,
                                modifier = Modifier.size(DS.IconSize),
                            )
                        }
                    }
                }
                if (!agentReady) {
                    StudioTextAction(
                        text = "Coba lagi",
                        onClick = { LinuxRuntimeManager.prepareAgentHub(context, forceRetry = true) },
                    )
                }
                Box(modifier = Modifier.size(DS.Space6))
            }
        }
    }

    if (showStageSheet) {
        StudioSheet(onDismiss = { showStageSheet = false }) {
            StudioSheetTitle(title = "Tahap proyek", subtitle = branch)
            StudioStage.entries.forEach { stage ->
                val done = when (stage) {
                    StudioStage.SCRIPT -> projectData.scriptDone
                    StudioStage.SCENES -> projectData.scenesDone
                    StudioStage.ASSETS -> projectData.assetsDone
                    StudioStage.VOICE -> projectData.voiceDone
                    StudioStage.RENDER -> projectData.renderDone
                }
                StudioListRow(
                    title = stage.title,
                    done = done,
                    onClick = {
                        showStageSheet = false
                        onOpenStage(stage)
                    },
                )
                StudioRowDivider()
            }
        }
    }

    if (showAgentSheet) {
        AgentPickerSheet(
            project = project,
            onDismiss = { showAgentSheet = false },
            onSelectionChanged = { _, _ -> },
            onOpenApiKeys = {
                showAgentSheet = false
                onOpenApiKeys()
            },
        )
    }

    // Peringatan data satu kali untuk provider yang mencatat prompt (Kilo).
    val dataWarning by ChatController.dataWarning.collectAsState()
    dataWarning?.let { (provider, text) ->
        StudioSheet(onDismiss = { ChatController.clearDataWarning() }) {
            StudioSheetTitle(title = "Peringatan data", subtitle = provider)
            Text(
                text = text,
                style = DS.TypeBody,
                color = DS.TextSecondary,
                modifier = Modifier.padding(top = DS.Space6),
            )
            StudioTextAction(
                text = "Mengerti",
                onClick = { ChatController.clearDataWarning() },
                modifier = Modifier.padding(top = DS.Space10, bottom = DS.Space6),
            )
        }
    }
}

@Composable
private fun WorkspaceProposalCard(
    proposal: com.contentstudio.app.runtime.WorkspaceProposalData,
    project: String,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(proposal) }
    var editing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val fields = listOf(
        "ID workspace (folder)" to (draft.workspace to { v: String -> draft = draft.copy(workspace = v) }),
        "Nama" to (draft.name to { v: String -> draft = draft.copy(name = v) }),
        "Niche" to (draft.niche to { v: String -> draft = draft.copy(niche = v) }),
        "Target audiens" to (draft.targetAudience to { v: String -> draft = draft.copy(targetAudience = v) }),
        "Gaya bahasa" to (draft.style to { v: String -> draft = draft.copy(style = v) }),
        "Rasio" to (draft.aspectRatio to { v: String -> draft = draft.copy(aspectRatio = v) }),
        "Larangan gaya" to (draft.forbiddenStyles to { v: String -> draft = draft.copy(forbiddenStyles = v) }),
        "Aturan penamaan" to (draft.namingRule to { v: String -> draft = draft.copy(namingRule = v) }),
        "Aturan lain" to (draft.rules to { v: String -> draft = draft.copy(rules = v) }),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DS.Space12, vertical = DS.Space6)
            .clip(DS.ShapeCard)
            .background(DS.BgSurface)
            .padding(DS.Space12),
        verticalArrangement = Arrangement.spacedBy(DS.Space8),
    ) {
        Text(
            text = if (draft.isNew) "Usulan Workspace Baru" else "Usulan Perubahan Workspace",
            style = DS.TypeHeader,
        )
        Text(
            text = "Belum tersimpan. Tinjau, edit bila perlu, lalu konfirmasi.",
            style = DS.TypeMeta,
            color = DS.TextMuted,
        )
        fields.forEach { (label, pair) ->
            val (value, onChange) = pair
            if (editing) {
                Column(verticalArrangement = Arrangement.spacedBy(DS.Space2)) {
                    Text(text = label, style = DS.TypeMeta, color = DS.TextMuted)
                    BasicTextField(
                        value = value,
                        onValueChange = onChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(DS.ShapeInner)
                            .background(DS.BgCanvas)
                            .padding(DS.Space8),
                        textStyle = DS.TypeBody.copy(color = DS.TextPrimary),
                        cursorBrush = SolidColor(DS.TextPrimary),
                        maxLines = 3,
                    )
                }
            } else if (value.isNotBlank()) {
                Text(text = "$label: $value", style = DS.TypeBodySmall)
            }
        }
        if (status.isNotBlank()) {
            Text(text = status, style = DS.TypeMeta, color = DS.TextSecondary)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DS.Space12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioTextAction(
                text = if (busy) "Menyimpan..." else "Konfirmasi & Simpan",
                onClick = {
                    if (busy) return@StudioTextAction
                    busy = true
                    ChatController.confirmWorkspaceProposal(project, draft) { ok, message ->
                        busy = false
                        status = message
                        if (ok) editing = false
                    }
                },
            )
            StudioTextAction(
                text = if (editing) "Simpan revisi" else "Revisi",
                onClick = {
                    if (busy) return@StudioTextAction
                    if (!editing) {
                        editing = true
                        return@StudioTextAction
                    }
                    busy = true
                    ChatController.reviseWorkspaceProposal(project, draft) { ok, message ->
                        busy = false
                        status = message
                        if (ok) editing = false
                    }
                },
            )
            StudioTextAction(text = "Tutup", onClick = onDismiss)
        }
    }
}

@Composable
private fun StageCards(project: StudioProject, onOpenStage: (StudioStage) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(DS.Space6)) {
        StudioStage.entries.forEach { stage ->
            val done = when (stage) {
                StudioStage.SCRIPT -> project.scriptDone
                StudioStage.SCENES -> project.scenesDone
                StudioStage.ASSETS -> project.assetsDone
                StudioStage.VOICE -> project.voiceDone
                StudioStage.RENDER -> project.renderDone
            }
            StudioCard(
                onClick = { onOpenStage(stage) },
                padding = DS.Space10,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DS.Space8)) {
                    StudioStatusDot(done = done)
                    Text(text = stage.title, style = DS.TypeHeader, modifier = Modifier.weight(1f))
                    Text(text = if (done) "Selesai" else "Buka", style = DS.TypeMeta, color = DS.TextMuted)
                }
            }
        }
    }
}
