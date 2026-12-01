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
    val agentReady by LinuxRuntimeManager.agentReady.collectAsState()
    val agentStatus by LinuxRuntimeManager.agentStatus.collectAsState()

    var draft by remember { mutableStateOf("") }
    var urls = remember { mutableStateListOf<String>() }
    var projectData by remember { mutableStateOf(StudioProject(name = branch)) }
    var showStageSheet by remember { mutableStateOf(false) }
    var showAgentSheet by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(branch, project) {
        LinuxRuntimeManager.setActiveWorkspace(branch)
        projectData = withContext(Dispatchers.IO) { loadStudioProject(branch) }
        val (agent, model) = withContext(Dispatchers.IO) {
            StudioProjectsRepository.loadAgentSelection(project)
        }
        ChatController.setHubSelection(
            agent,
            model.ifBlank { "smart-auto" },
            ChatController.hubEffort.value,
        )
        ChatController.refreshSessions()
        withContext(Dispatchers.IO) { StudioProjectsRepository.refreshAgents() }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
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
        if (text.isBlank() || isStreaming || !agentReady) return
        val links = urls.toList()
        // Ke LLM hanya ringkasan DNA (bukan file video). Analisis berjalan di latar.
        val prompt = if (links.isEmpty()) {
            text
        } else {
            val summaries = links.map { link ->
                val cached = StudioProjectsRepository.cachedReference(link)
                cached?.summary?.ifBlank { null } ?: link
            }
            "$text\n\nReferensi:\n" + summaries.joinToString("\n") { "- $it" }
        }
        ChatController.sendMessage(prompt, branch)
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
        urls.clear()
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
                                if (meta.model.isNotBlank()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(DS.Space2)) {
                                        Text(
                                            text = "Model: ${meta.model}",
                                            style = DS.TypeMeta,
                                            color = DS.TextMuted,
                                        )
                                        if (meta.switchedFrom.isNotBlank()) {
                                            Text(
                                                text = "Dialihkan otomatis dari ${meta.switchedFrom}.",
                                                style = DS.TypeMeta,
                                                color = DS.AccentDanger,
                                            )
                                        }
                                        if (meta.notice.isNotBlank()) {
                                            Text(
                                                text = meta.notice,
                                                style = DS.TypeMeta,
                                                color = DS.TextMuted,
                                            )
                                        }
                                        if (meta.action == "disable_auto") {
                                            StudioTextAction(
                                                text = meta.actionLabel
                                                    .ifBlank { "Matikan Auto untuk memilih manual" },
                                                onClick = { onOpenAgentPicker() },
                                            )
                                        }
                                        if (meta.backupModel) {
                                            StudioTextAction(
                                                text = "Tingkatkan dengan model besar",
                                                onClick = {
                                                    val lastUser = messages.lastOrNull { it.isUser }?.text
                                                        ?: return@StudioTextAction
                                                    ChatController.setHubSelection(
                                                        "auto",
                                                        "smart-auto",
                                                        "high",
                                                    )
                                                    ChatController.sendMessage(lastUser, branch)
                                                },
                                            )
                                        }
                                        val requested = ChatController.hubModel.value
                                        if (requested.isNotBlank() && requested != "smart-auto" &&
                                            meta.model.isNotBlank() && requested != meta.model
                                        ) {
                                            Text(
                                                text = "Model dilaporkan berbeda dari yang diminta.",
                                                style = DS.TypeMeta,
                                                color = DS.AccentDanger,
                                            )
                                        }
                                        // M3: satu ketukan memakai model lain yang siap, tidak otomatis.
                                        if (meta.retryProvider.isNotBlank() && meta.retryModel.isNotBlank()) {
                                            StudioTextAction(
                                                text = "Ulangi dengan model lain",
                                                onClick = {
                                                    val lastUser = messages.lastOrNull { it.isUser }?.text
                                                        ?: return@StudioTextAction
                                                    ChatController.retryWithOtherModel(
                                                        lastUser,
                                                        branch,
                                                        meta.retryProvider,
                                                        meta.retryModel,
                                                    )
                                                    StudioProjectsRepository.saveAgentSelection(
                                                        project,
                                                        meta.retryProvider,
                                                        meta.retryModel,
                                                    )
                                                },
                                            )
                                        }
                                        if (meta.unclassified) {
                                            Text(
                                                text = "Model belum diklasifikasi — tidak ada model bertier dari provider siap.",
                                                style = DS.TypeMeta,
                                                color = DS.TextMuted,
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
                        onValueChange = { draft = it },
                        modifier = Modifier
                            .weight(1f)
                            .clip(DS.ShapeInput)
                            .background(DS.BgSurface)
                            .padding(horizontal = DS.Space12, vertical = DS.Space12),
                        textStyle = DS.TypeBody,
                        cursorBrush = SolidColor(DS.TextPrimary),
                        maxLines = 5,
                        enabled = agentReady,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Default,
                        ),
                        decorationBox = { inner ->
                            Box {
                                if (draft.isEmpty()) {
                                    Text(
                                        text = if (agentReady) "Pesan untuk agen proyek" else "Agen belum siap",
                                        style = DS.TypeBody,
                                        color = DS.TextMuted,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    Box(
                        modifier = Modifier
                            .size(DS.IconButtonSize)
                            .clip(DS.ShapeButton)
                            .background(if (draft.isNotBlank() && agentReady && !isStreaming) DS.TextPrimary else DS.BgElevated)
                            .clickable(enabled = draft.isNotBlank() && agentReady && !isStreaming) { send() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "Kirim",
                            tint = if (draft.isNotBlank() && agentReady) DS.TextOnLight else DS.TextMuted,
                            modifier = Modifier.size(DS.IconSize),
                        )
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
