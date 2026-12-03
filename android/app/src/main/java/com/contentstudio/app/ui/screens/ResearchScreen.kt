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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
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
import com.contentstudio.app.runtime.WorkspaceStore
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
 * LAYAR 2 — CHAT RISET & BUAT WORKSPACE.
 *
 * Percakapan terisolasi `/api/home/chat` (0 kebocoran ke Project). Agen dapat
 * mengeluarkan Kartu Usulan Workspace; konfirmasi lewat
 * `/api/workspace/proposal` + `/api/workspace/proposal/confirm`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResearchScreen(
    initialMessage: String?,
    onBack: () -> Unit,
    onOpenWorkspace: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    val messages = remember { mutableStateListOf<UiMessage>() }
    val statusLog = remember { mutableStateListOf<String>() }

    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var liveStatus by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var noteIsError by remember { mutableStateOf(false) }
    var proposal by remember { mutableStateOf<JSONObject?>(null) }
    var proposalName by remember { mutableStateOf("") }
    var createdWorkspace by remember { mutableStateOf<String?>(null) }
    var sensitiveToken by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var expandProgress by remember { mutableStateOf(false) }
    var streamHandle by remember { mutableStateOf<StudioApi.StreamHandle?>(null) }
    var firstMessage by remember { mutableStateOf(initialMessage) }

    fun loadHistory() {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { StudioApi.getJson("/api/home/chat") }.getOrNull()
            } ?: return@launch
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

    fun stop() {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { StudioApi.requestStop("default") }
            }
        }
        streamHandle?.cancel()
        streamHandle = null
        busy = false
        liveStatus = ""
        note = "Proses dihentikan. Agen berhenti pada langkah berikutnya."
        noteIsError = false
    }

    fun send(text: String) {
        val message = text.trim()
        if (message.isEmpty() || busy) return
        draft = ""
        note = ""
        noteIsError = false
        statusLog.clear()
        messages.add(UiMessage("user", message))
        busy = true
        liveStatus = "Menyiapkan agen"

        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    StudioApi.postJson(
                        "/api/home/chat",
                        JSONObject().put("role", "user").put("content", message),
                        20000
                    )
                }
            }
            var assistantIndex = -1
            streamHandle = StudioApi.streamChat(
                message = message,
                onDelta = { delta ->
                    if (assistantIndex < 0) {
                        messages.add(UiMessage("assistant", delta))
                        assistantIndex = messages.size - 1
                    } else {
                        val cur = messages[assistantIndex]
                        messages[assistantIndex] = cur.copy(content = cur.content + delta)
                    }
                },
                onStatus = { status ->
                    liveStatus = status
                    if (status.isNotBlank() && statusLog.lastOrNull() != status) statusLog.add(status)
                },
                onMeta = { meta ->
                    val label = meta.optString("modelLabel").ifBlank {
                        meta.optString("model").ifBlank { meta.optString("provider") }
                    }
                    val sens = meta.optJSONObject("sensitive")
                    if (sens != null && sens.optString("token").isNotBlank()) {
                        sensitiveToken = sens.optString("token")
                    }
                    if (label.isNotBlank() && assistantIndex >= 0) {
                        val cur = messages[assistantIndex]
                        messages[assistantIndex] = cur.copy(modelLabel = label)
                    }
                },
                onSensitive = { sens ->
                    if (sens.optString("token").isNotBlank()) sensitiveToken = sens.optString("token")
                },
                onDone = { full ->
                    busy = false
                    liveStatus = ""
                    val finalText = full.trim()
                    if (finalText.isEmpty()) {
                        if (assistantIndex >= 0) messages.removeAt(assistantIndex)
                        note = "Agen tidak mengembalikan jawaban. Periksa Blok Runtime di Pengaturan."
                        noteIsError = true
                    } else {
                        val parsed = extractWorkspaceProposal(finalText)
                        if (parsed != null) {
                            proposal = parsed
                            proposalName = parsed.optString("workspace").ifBlank { "Workspace Baru" }
                        }
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    StudioApi.postJson(
                                        "/api/home/chat",
                                        JSONObject().put("role", "assistant").put("content", finalText),
                                        20000
                                    )
                                }
                            }
                        }
                    }
                },
                onError = { err ->
                    busy = false
                    liveStatus = ""
                    if (assistantIndex >= 0 && messages[assistantIndex].content.isBlank()) {
                        messages.removeAt(assistantIndex)
                    }
                    note = err
                    noteIsError = true
                }
            )
        }
    }

    fun confirmProposal() {
        val current = proposal ?: return
        val name = proposalName.trim()
        if (name.isBlank()) {
            note = "Nama Workspace wajib diisi."
            noteIsError = true
            return
        }
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                StudioApi.postJson(
                    "/api/workspace/proposal",
                    JSONObject().put("workspace", name).put("proposal", current),
                    30000
                )
            }
            if (saved.optString("status") != "ok") {
                note = saved.optString("error").ifBlank {
                    saved.optString("message").ifBlank { "Gagal menyimpan proposal." }
                }
                noteIsError = true
                return@launch
            }
            val confirmed = withContext(Dispatchers.IO) {
                StudioApi.postJson(
                    "/api/workspace/proposal/confirm",
                    JSONObject().put("workspace", name),
                    30000
                )
            }
            if (confirmed.optString("status") == "ok") {
                proposal = null
                createdWorkspace = name
                note = "Workspace '$name' dibuat (Aturan + Referensi Jangkar terkunci)."
                noteIsError = false
                WorkspaceStore.refresh()
                WorkspaceStore.setActive(name)
            } else {
                note = confirmed.optString("error").ifBlank {
                    confirmed.optString("message").ifBlank { "Konfirmasi gagal." }
                }
                noteIsError = true
            }
        }
    }

    LaunchedEffect(Unit) {
        loadHistory()
        firstMessage?.let { pending ->
            firstMessage = null
            send(pending)
        }
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content) {
        if (messages.isNotEmpty()) {
            try { listState.animateScrollToItem(messages.size - 1) } catch (_: Exception) {}
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .imePadding()
    ) {
        // ── Header 1 baris ────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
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
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Kembali ke Beranda",
                    tint = TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                    .clickable { showHistory = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "Riset Ide",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = "Riwayat sesi riset",
                    tint = TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clickable { showHistory = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.History,
                    contentDescription = "Riwayat sesi riset",
                    tint = TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Hairline()

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty() && !busy) {
                item {
                    EmptyState(
                        title = "Mulai riset",
                        subtitle = "Ceritakan ide, tautkan referensi, atau minta agen merancang Workspace baru untukmu."
                    )
                }
            }
            items(messages.size) { index ->
                val msg = messages[index]
                ChatBubble(
                    message = msg,
                    isStreaming = busy && index == messages.size - 1 && msg.role == "assistant",
                    onCopy = if (msg.role == "assistant") {
                        { clipboard.setText(AnnotatedString(msg.content)) }
                    } else null
                )
            }
            proposal?.let { p ->
                item {
                    WorkspaceProposalCard(
                        proposal = p,
                        name = proposalName,
                        onNameChange = { proposalName = it },
                        onConfirm = { confirmProposal() },
                        onRevisi = {
                            proposal = null
                            note = "Usulan ditolak. Jelaskan revisinya lewat chat."
                            noteIsError = false
                        }
                    )
                }
            }
            createdWorkspace?.let { name ->
                item {
                    LightCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BlockLabel("Workspace Siap")
                            Text(
                                text = "Workspace '$name' sudah tersimpan dengan Aturan dan Referensi Jangkar.",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = TextSecondary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FlatButton(text = "Buka Workspace", onClick = { onOpenWorkspace(name) })
                                FlatButton(
                                    text = "Lanjut Riset",
                                    primary = false,
                                    onClick = { createdWorkspace = null }
                                )
                            }
                        }
                    }
                }
            }
            if (sensitiveToken.isNotBlank()) {
                item {
                    SensitiveCard(token = sensitiveToken, onResolved = { sensitiveToken = "" })
                }
            }
            item { Box(modifier = Modifier.size(6.dp)) }
        }

        // ── Baris progres agen (bisa dibuka-tutup) ────────────────────────
        if (busy || statusLog.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expandProgress = !expandProgress }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (expandProgress) {
                            Icons.Outlined.KeyboardArrowDown
                        } else {
                            Icons.Outlined.KeyboardArrowRight
                        },
                        contentDescription = if (expandProgress) "Tutup progres" else "Buka progres",
                        tint = TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Progres agen",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextSecondary
                    )
                    Text(
                        text = liveStatus.ifBlank { statusLog.lastOrNull() ?: "Selesai" },
                        fontSize = 11.sp,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (busy) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(StudioPrimary)
                        )
                    }
                }
                if (expandProgress && statusLog.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                            .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        statusLog.forEach { line ->
                            Text(text = "• $line", fontSize = 10.sp, lineHeight = 15.sp, color = TextMuted)
                        }
                    }
                }
            }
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
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "Lampiran atau tautan",
                        tint = TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp, max = 100.dp),
                    textStyle = TextStyle(fontSize = 14.sp, color = TextPrimary, lineHeight = 19.sp),
                    cursorBrush = SolidColor(StudioPrimary),
                    maxLines = 6,
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (draft.isEmpty()) {
                                Text(
                                    text = "Tulis ide riset, konsep, atau tautan referensi…",
                                    fontSize = 13.sp,
                                    color = TextMuted
                                )
                            }
                            inner()
                        }
                    }
                )
                val canSend = draft.isNotBlank() && !busy
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(StudioRadiusSmall))
                        .background(
                            if (busy) StudioSurfaceElevated else {
                                if (canSend) StudioPrimary else StudioSurfaceElevated
                            }
                        )
                        .clickable(enabled = busy || canSend) {
                            if (busy) stop() else send(draft)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (busy) Icons.Outlined.Stop else Icons.Outlined.ArrowUpward,
                        contentDescription = if (busy) "Stop" else "Kirim",
                        tint = if (busy) TextPrimary else StudioPrimaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    if (showHistory) {
        ModalBottomSheet(
            onDismissRequest = { showHistory = false },
            containerColor = StudioBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                Text(
                    text = "Riwayat Sesi Riset",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                Text(
                    text = "Sesi Beranda terisolasi dari semua Project dan Workspace.",
                    fontSize = 11.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
                val prompts = messages.filter { it.role == "user" }
                if (prompts.isEmpty()) {
                    EmptyState(title = "Belum ada riwayat", subtitle = "Kirim ide pertama untuk memulai.")
                }
                prompts.forEachIndexed { index, msg ->
                    Hairline()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                clipboard.setText(AnnotatedString(msg.content))
                                showHistory = false
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = (index + 1).toString().padStart(2, '0'),
                            fontSize = 10.sp,
                            color = TextMuted
                        )
                        Text(
                            text = msg.content,
                            fontSize = 12.sp,
                            color = TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 17.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text(text = "Salin", fontSize = 10.sp, color = TextSecondary)
                    }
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
private fun WorkspaceProposalCard(
    proposal: JSONObject,
    name: String,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onRevisi: () -> Unit
) {
    val anchors = proposal.optJSONArray("reference_anchors") ?: JSONArray()
    LightCard(modifier = Modifier.fillMaxWidth(), background = StudioBg) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BlockLabel("Kartu Usulan Workspace")
            Text(
                text = "Periksa Aturan dan Referensi Jangkar sebelum disimpan permanen.",
                fontSize = 11.sp,
                color = TextMuted,
                lineHeight = 16.sp
            )
            Text(
                text = "Nama Workspace",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = TextSecondary
            )
            BasicTextField(
                value = name,
                onValueChange = onNameChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                    .padding(10.dp),
                textStyle = TextStyle(fontSize = 13.sp, color = TextPrimary),
                cursorBrush = SolidColor(StudioPrimary),
                singleLine = true
            )
            Text(
                text = "Aturan",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = TextSecondary
            )
            Text(
                text = proposal.optString("rules").ifBlank { "(belum ada aturan)" },
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = TextPrimary
            )
            if (anchors.length() > 0) {
                Text(
                    text = "Referensi Jangkar (${anchors.length()})",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextSecondary
                )
                for (i in 0 until anchors.length()) {
                    val a = anchors.optJSONObject(i) ?: continue
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = a.optString("source_title").ifBlank { a.optString("source_url") },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Domain: ${a.optString("domain").ifBlank { "-" }} · " +
                                "Mekanik: ${a.optString("mechanics").ifBlank { "-" }} · " +
                                "Penyajian: ${a.optString("presentation_style").ifBlank { a.optString("transcript_mode") }}",
                            fontSize = 10.sp,
                            color = TextMuted,
                            lineHeight = 14.sp
                        )
                        if (a.optString("transcript").isNotBlank()) {
                            Text(
                                text = a.optString("transcript"),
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlatButton(text = "Buat Workspace", onClick = onConfirm)
                FlatButton(text = "Revisi", primary = false, onClick = onRevisi)
            }
        }
    }
}
