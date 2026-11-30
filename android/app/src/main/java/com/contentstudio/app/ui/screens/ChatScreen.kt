package com.contentstudio.app.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.FileProvider
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.components.ChatStageCardView
import com.contentstudio.app.ui.components.StudioMarkdownText
import com.contentstudio.app.ui.components.StudioModelPickerSheet
import com.contentstudio.app.ui.components.StudioStage
import com.contentstudio.app.ui.components.StudioThinkingBlock
import com.contentstudio.app.ui.components.buildChatCards
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioIconButton
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private val DS = StudioDesignSystem

@Composable
fun ChatScreen(
    onSelectTab: (StudioTab) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenStage: (StudioStage, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages by ChatController.messages.collectAsState()
    val isStreaming by ChatController.isStreaming.collectAsState()
    val liveStatus by ChatController.liveStatus.collectAsState()
    val thinkingEntries by ChatController.thinkingEntries.collectAsState()
    val workspace by LinuxRuntimeManager.activeWorkspace.collectAsState()
    val attachments by ChatController.pendingAttachments.collectAsState()
    val models by StudioRepository.modelsState.collectAsState()

    var draft by rememberSaveable { mutableStateOf("") }
    var showModelSheet by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showProjectSheet by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }

    fun importUri(uri: android.net.Uri) {
        scope.launch {
            val uploaded = withContext(Dispatchers.IO) {
                LinuxRuntimeManager.uploadHubAttachment(context, uri)
            }
            if (!uploaded.isNullOrBlank()) ChatController.addAttachment(uploaded)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let(::importUri) }

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(::importUri) }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview(),
    ) { bitmap: Bitmap? ->
        if (bitmap != null) {
            val file = File(context.cacheDir, "capture_${System.currentTimeMillis()}.jpg")
            runCatching {
                FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                importUri(uri)
            }
        }
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.text) {
        if (messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTabHeader(
            title = workspace.ifBlank { "Chat" },
            selectedTab = StudioTab.CHAT,
            onSelectTab = onSelectTab,
            onOpenSettings = onOpenSettings,
            modelLabel = models.activeLabel,
            onOpenModel = { showModelSheet = true },
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = DS.Space16,
                end = DS.Space16,
                top = DS.Space16,
                bottom = DS.Space16,
            ),
            verticalArrangement = Arrangement.spacedBy(DS.Space16),
        ) {
            if (messages.isEmpty() && !isStreaming) {
                item {
                    StudioEmptyState(
                        text = "Belum ada percakapan.",
                        actionLabel = "Mulai",
                        onAction = { focusRequester.requestFocus() },
                    )
                }
            }
            itemsIndexed(messages, key = { _, item -> item.id }) { index, message ->
                if (message.isUser) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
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
                    Column(verticalArrangement = Arrangement.spacedBy(DS.Space10)) {
                        if (message.text.isNotBlank()) {
                            StudioMarkdownText(text = message.text)
                        }
                        if (message.isStreaming) {
                            StudioThinkingBlock(
                                entries = thinkingEntries,
                                liveStatus = liveStatus,
                            )
                        }
                        val cards = remember(message.id, message.actionPlan, message.processSteps) {
                            buildChatCards(message)
                        }
                        cards.forEach { card ->
                            ChatStageCardView(
                                card = card,
                                onOpen = { onOpenStage(card.stage, workspace) },
                                onApprove = if (card.pendingApproval) {
                                    { ChatController.approveActionPlan(index, workspace) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DS.BgCanvas)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DS.Space16),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(DS.Space6)) {
                    if (attachments.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = DS.Space6),
                            horizontalArrangement = Arrangement.spacedBy(DS.Space6),
                        ) {
                            attachments.take(3).forEach { path ->
                                Row(
                                    modifier = Modifier
                                        .clip(DS.ShapeInner)
                                        .background(DS.BgSurface)
                                        .padding(start = DS.Space8, end = DS.Space4, top = DS.Space2, bottom = DS.Space2),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(DS.Space4),
                                ) {
                                    Text(
                                        text = path.substringAfterLast('/'),
                                        style = DS.TypeMeta,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = DS.AttachmentChipMaxWidth),
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Hapus lampiran",
                                        tint = DS.TextMuted,
                                        modifier = Modifier
                                            .size(DS.IconSizeSmall)
                                            .clickable { ChatController.removeAttachment(path) },
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                    ) {
                        StudioIconButton(
                            icon = Icons.Outlined.AttachFile,
                            contentDescription = "Lampiran",
                            onClick = { showAttachSheet = true },
                        )
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester)
                                .clip(DS.ShapeInput)
                                .background(DS.BgSurface)
                                .padding(horizontal = DS.Space12, vertical = DS.Space12),
                            textStyle = DS.TypeBody,
                            cursorBrush = SolidColor(DS.TextPrimary),
                            maxLines = 5,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Default,
                            ),
                            decorationBox = { inner ->
                                Box {
                                    if (draft.isEmpty()) {
                                        Text(text = "Pesan", style = DS.TypeBody, color = DS.TextMuted)
                                    }
                                    inner()
                                }
                            },
                        )
                        Box(
                            modifier = Modifier
                                .size(DS.IconButtonSize)
                                .clip(DS.ShapeButton)
                                .background(if (draft.isNotBlank() && !isStreaming) DS.TextPrimary else DS.BgElevated)
                                .clickable(enabled = draft.isNotBlank() && !isStreaming) {
                                    if (ChatController.sendMessage(draft, workspace)) draft = ""
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Send,
                                contentDescription = "Kirim",
                                tint = if (draft.isNotBlank() && !isStreaming) DS.TextOnLight else DS.TextMuted,
                                modifier = Modifier.size(DS.IconSize),
                            )
                        }
                    }
                    Box(modifier = Modifier.size(DS.Space8))
                }
            }
        }
    }

    if (showModelSheet) {
        StudioModelPickerSheet(
            onDismiss = { showModelSheet = false },
            onOpenSettings = onOpenSettings,
        )
    }

    if (showAttachSheet) {
        StudioSheet(onDismiss = { showAttachSheet = false }) {
            StudioSheetTitle(title = "Lampiran")
            StudioListRow(
                title = "Kamera",
                onClick = {
                    showAttachSheet = false
                    cameraLauncher.launch(null)
                },
                trailing = {
                    Icon(
                        imageVector = Icons.Outlined.PhotoCamera,
                        contentDescription = null,
                        tint = DS.TextMuted,
                        modifier = Modifier.size(DS.IconSize),
                    )
                },
            )
            StudioListRow(
                title = "Galeri",
                onClick = {
                    showAttachSheet = false
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                    )
                },
                trailing = {
                    Icon(
                        imageVector = Icons.Outlined.PhotoLibrary,
                        contentDescription = null,
                        tint = DS.TextMuted,
                        modifier = Modifier.size(DS.IconSize),
                    )
                },
            )
            StudioListRow(
                title = "File",
                onClick = {
                    showAttachSheet = false
                    fileLauncher.launch(arrayOf("*/*"))
                },
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.InsertDriveFile,
                        contentDescription = null,
                        tint = DS.TextMuted,
                        modifier = Modifier.size(DS.IconSize),
                    )
                },
            )
            StudioListRow(
                title = "Dari proyek",
                onClick = {
                    showAttachSheet = false
                    showProjectSheet = true
                },
                trailing = {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = DS.TextMuted,
                        modifier = Modifier.size(DS.IconSize),
                    )
                },
            )
        }
    }

    if (showProjectSheet) {
        var items by remember { mutableStateOf<List<String>>(emptyList()) }
        LaunchedEffect(Unit) {
            items = withContext(Dispatchers.IO) {
                LinuxRuntimeManager.getProjectContextItems(context, workspace)
            }
        }
        StudioSheet(onDismiss = { showProjectSheet = false }) {
            StudioSheetTitle(title = "Dari proyek", subtitle = workspace.ifBlank { "Tanpa proyek" })
            items.forEach { item ->
                StudioListRow(
                    title = item,
                    onClick = {
                        ChatController.addAttachment(item)
                        showProjectSheet = false
                    },
                )
            }
            if (items.isEmpty()) {
                StudioListRow(title = "Belum ada bahan", onClick = null)
            }
        }
    }
}

