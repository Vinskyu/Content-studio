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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contentstudio.app.runtime.StudioApi
import com.contentstudio.app.ui.theme.StudioBg
import com.contentstudio.app.ui.theme.StudioBorder
import com.contentstudio.app.ui.theme.StudioPrimary
import com.contentstudio.app.ui.theme.StudioPrimaryText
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

/**
 * LAYAR CHAT PROJECT TERISOLASI.
 *
 * Memuat dan menyimpan chat HANYA lewat /api/workspace/chat milik Project aktif.
 * Tidak ada riwayat Beranda maupun Project lain yang dibaca.
 */
@Composable
fun ProjectChatScreen(
    workspace: String,
    project: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    var messages = remember { mutableStateListOf<UiMessage>() }
    var draft by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }
    var liveStatus by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var noteIsError by remember { mutableStateOf(false) }
    var sensitiveToken by remember { mutableStateOf("") }
    var streamHandle by remember { mutableStateOf<StudioApi.StreamHandle?>(null) }
    var showPublishKit by remember { mutableStateOf(false) }
    var kitTitle by remember { mutableStateOf("") }
    var kitDescription by remember { mutableStateOf("") }
    var kitTags by remember { mutableStateOf("") }
    var kitNote by remember { mutableStateOf("") }
    var showLinkDialog by remember { mutableStateOf(false) }

    fun loadChat() {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                StudioApi.getJson(
                    StudioApi.url(
                        "/api/workspace/chat",
                        "workspace" to workspace,
                        "project" to project
                    )
                )
            }
            val arr = res.optJSONArray("messages") ?: JSONArray()
            val loaded = mutableListOf<UiMessage>()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val content = m.optString("content")
                if (content.isBlank()) continue
                loaded.add(
                    UiMessage(
                        role = m.optString("role", "user"),
                        content = content,
                        modelLabel = m.optJSONObject("meta")?.optString("modelLabel") ?: ""
                    )
                )
            }
            messages.clear()
            messages.addAll(loaded)
        }
    }

    fun loadKit() {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                StudioApi.getJson(
                    StudioApi.url(
                        "/api/workspace/publish-kit",
                        "workspace" to workspace,
                        "project" to project
                    )
                )
            }
            val kit = res.optJSONObject("publish_kit") ?: JSONObject()
            kitTitle = kit.optString("title")
            kitDescription = kit.optString("description")
            kitTags = kit.optString("tags")
        }
    }

    LaunchedEffect(workspace, project) {
        loadChat()
        loadKit()
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content) {
        if (messages.isNotEmpty()) {
            try { listState.animateScrollToItem(messages.size - 1) } catch (_: Exception) {}
        }
    }

    fun stop() {
        scope.launch { withContext(Dispatchers.IO) { StudioApi.requestStop(workspace) } }
        streamHandle?.cancel()
        streamHandle = null
        isBusy = false
        liveStatus = ""
        note = "Proses dihentikan untuk Project ini."
        noteIsError = false
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || isBusy) return
        draft = ""
        note = ""
        noteIsError = false
        messages.add(UiMessage("user", text))
        isBusy = true
        liveStatus = "Mengirim ke agen"

        var assistantIndex = -1
        streamHandle = StudioApi.streamChat(
            message = text,
            workspace = workspace,
            project = project,
            onDelta = { delta ->
                if (assistantIndex < 0) {
                    messages.add(UiMessage("assistant", delta))
                    assistantIndex = messages.size - 1
                } else {
                    val cur = messages[assistantIndex]
                    messages[assistantIndex] = cur.copy(content = cur.content + delta)
                }
            },
            onStatus = { liveStatus = it },
            onMeta = { meta ->
                val label = meta.optString("modelLabel").ifBlank {
                    meta.optString("model").ifBlank { meta.optString("provider") }
                }
                if (label.isNotBlank() && assistantIndex >= 0) {
                    val cur = messages[assistantIndex]
                    messages[assistantIndex] = cur.copy(modelLabel = label)
                }
                val sens = meta.optJSONObject("sensitive")
                if (sens != null && sens.optString("token").isNotBlank()) {
                    sensitiveToken = sens.optString("token")
                }
            },
            onSensitive = { sens ->
                if (sens.optString("token").isNotBlank()) sensitiveToken = sens.optString("token")
            },
            onDone = { full ->
                isBusy = false
                liveStatus = ""
                if (full.trim().isEmpty() && assistantIndex >= 0) {
                    messages.removeAt(assistantIndex)
                    note = "Agen tidak mengembalikan jawaban. Periksa Blok Runtime di Pengaturan."
                    noteIsError = true
                }
                // Backend adalah sumber kebenaran chat.json Project ini.
                loadChat()
            },
            onError = { err ->
                isBusy = false
                liveStatus = ""
                if (assistantIndex >= 0 && messages[assistantIndex].content.isBlank()) {
                    messages.removeAt(assistantIndex)
                }
                note = err
                noteIsError = true
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.ArrowBack,
                    contentDescription = "Kembali",
                    tint = TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = project,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(text = "Project · $workspace", fontSize = 11.sp, color = TextMuted)
            }
            Box(
                modifier = Modifier
                    .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                    .clickable {
                        showPublishKit = !showPublishKit
                        if (showPublishKit) loadKit()
                    }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(text = "Siap Upload", fontSize = 11.sp, color = TextPrimary)
            }
        }
        Hairline()

        if (showPublishKit) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BlockLabel("Panel Siap Upload")
                KitRow("Judul", kitTitle) { clipboard.setText(AnnotatedString(kitTitle)) }
                KitRow("Deskripsi", kitDescription) { clipboard.setText(AnnotatedString(kitDescription)) }
                KitRow("Tag", kitTags) { clipboard.setText(AnnotatedString(kitTags)) }
                if (kitNote.isNotBlank()) {
                    Text(text = kitNote, fontSize = 11.sp, color = TextMuted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatButton(text = "Muat Ulang", primary = false, onClick = {
                        kitNote = "Memuat hasil terbaru…"
                        loadKit()
                        kitNote = "Panel diperbarui dari Project ini."
                    })
                    FlatButton(text = "Tutup", primary = false, onClick = { showPublishKit = false })
                }
            }
            Hairline()
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    EmptyState(
                        title = "Project kosong",
                        subtitle = "Pesan pertama Project ini sudah tersimpan. Lanjutkan instruksi produksi di sini."
                    )
                }
            }
            items(messages.size) { index ->
                val msg = messages[index]
                ChatBubble(
                    message = msg,
                    isStreaming = isBusy && index == messages.size - 1 && msg.role == "assistant"
                )
            }
            if (sensitiveToken.isNotBlank()) {
                item {
                    SensitiveCard(token = sensitiveToken, onResolved = { sensitiveToken = "" })
                }
            }
            item { Box(modifier = Modifier.size(6.dp)) }
        }

        Hairline()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioBg)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (note.isNotBlank()) StatusNote(note, noteIsError)
            if (liveStatus.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(StudioPrimary)
                    )
                    Text(
                        text = liveStatus,
                        fontSize = 11.sp,
                        color = TextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface, RoundedCornerShape(StudioRadius))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                    .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clickable { showLinkDialog = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AttachFile,
                        contentDescription = "Tambah tautan",
                        tint = TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp, max = 92.dp),
                    textStyle = TextStyle(fontSize = 14.sp, color = TextPrimary, lineHeight = 19.sp),
                    cursorBrush = SolidColor(StudioPrimary),
                    maxLines = 5,
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (draft.isEmpty()) {
                                Text(
                                    text = "Instruksi untuk Project ini…",
                                    fontSize = 13.sp,
                                    color = TextMuted
                                )
                            }
                            inner()
                        }
                    }
                )
                val canSend = draft.isNotBlank() && !isBusy
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(StudioRadiusSmall))
                        .background(
                            if (isBusy) StudioSurfaceElevated else {
                                if (canSend) StudioPrimary else StudioSurfaceElevated
                            }
                        )
                        .clickable(enabled = isBusy || canSend) {
                            if (isBusy) stop() else send()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isBusy) Icons.Outlined.Stop else Icons.Outlined.Send,
                        contentDescription = if (isBusy) "Stop" else "Kirim",
                        tint = if (isBusy) TextPrimary else StudioPrimaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    if (showLinkDialog) {
        var link by remember { mutableStateOf("") }
        SimpleInputDialog(
            title = "Tambah Tautan",
            hint = "https://…",
            value = link,
            onValueChange = { link = it },
            onDismiss = { showLinkDialog = false },
            onConfirm = {
                if (link.isNotBlank()) {
                    draft = if (draft.isBlank()) "$link\n" else "$draft\n$link\n"
                }
                showLinkDialog = false
            }
        )
    }
}

@Composable
private fun KitRow(label: String, value: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StudioBg, RoundedCornerShape(StudioRadiusSmall))
            .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, fontSize = 10.sp, color = TextMuted)
            Text(
                text = value.ifBlank { "(belum dihasilkan)" },
                fontSize = 12.sp,
                color = if (value.isBlank()) TextMuted else TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 16.sp
            )
        }
        if (value.isNotBlank()) {
            Box(
                modifier = Modifier
                    .background(StudioSurfaceElevated, RoundedCornerShape(StudioRadiusSmall))
                    .clickable { onCopy() }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text(text = "Salin", fontSize = 11.sp, color = TextPrimary)
            }
        }
    }
}
