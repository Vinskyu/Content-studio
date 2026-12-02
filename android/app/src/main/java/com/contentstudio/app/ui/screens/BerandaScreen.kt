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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

/** Satu baris pesan di layar chat (Beranda atau Project). */
data class UiMessage(
    val role: String,
    val content: String,
    val modelLabel: String = ""
)

/**
 * TAB BERANDA — chat-first sebagai jembatan.
 *
 * Target `Tanpa Workspace` memakai /api/home/chat. Target `<Workspace>` memanggil
 * /api/workspace/bridge (membuat 1 Project baru) lalu berpindah ke chat Project.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BerandaScreen(
    onOpenProject: (workspace: String, project: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var workspaces by remember { mutableStateOf<List<String>>(emptyList()) }
    var target by remember { mutableStateOf<String?>(null) } // null = Tanpa Workspace
    var messages = remember { mutableStateListOf<UiMessage>() }
    var draft by remember { mutableStateOf("") }
    var liveStatus by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var noteIsError by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var showNewWorkspace by remember { mutableStateOf(false) }
    var newWorkspaceName by remember { mutableStateOf("") }
    var showLinkDialog by remember { mutableStateOf(false) }
    var linkInput by remember { mutableStateOf("") }
    var detailWorkspace by remember { mutableStateOf<String?>(null) }
    var proposal by remember { mutableStateOf<JSONObject?>(null) }
    var proposalName by remember { mutableStateOf("") }
    var pendingProposalRaw by remember { mutableStateOf("") }
    var streamHandle by remember { mutableStateOf<StudioApi.StreamHandle?>(null) }
    var sensitiveToken by remember { mutableStateOf("") }

    fun refreshWorkspaces() {
        scope.launch {
            val res = withContext(Dispatchers.IO) { StudioApi.getJson("/workspaces") }
            val arr = res.optJSONArray("workspaces")
            val names = mutableListOf<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val n = item.optString("name")
                    if (n.isNotBlank()) names.add(n)
                }
            }
            workspaces = names
        }
    }

    fun loadHomeChat() {
        scope.launch {
            val res = withContext(Dispatchers.IO) { StudioApi.getJson("/api/home/chat") }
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

    LaunchedEffect(Unit) {
        refreshWorkspaces()
        loadHomeChat()
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content) {
        if (messages.isNotEmpty()) {
            try { listState.animateScrollToItem(messages.size - 1) } catch (_: Exception) {}
        }
    }

    fun stop() {
        val scopeName = target ?: "default"
        scope.launch {
            withContext(Dispatchers.IO) { StudioApi.requestStop(scopeName) }
        }
        streamHandle?.cancel()
        streamHandle = null
        isBusy = false
        liveStatus = ""
        note = "Proses dihentikan. Agen berhenti pada langkah berikutnya."
        noteIsError = false
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || isBusy) return
        val currentTarget = target
        draft = ""
        note = ""
        noteIsError = false

        if (currentTarget == null) {
            messages.add(UiMessage("user", text))
            isBusy = true
            liveStatus = "Menyiapkan agen"
            scope.launch {
                withContext(Dispatchers.IO) {
                    StudioApi.postJson(
                        "/api/home/chat",
                        JSONObject().put("role", "user").put("content", text),
                        20000
                    )
                }
                var assistantIndex = -1
                streamHandle = StudioApi.streamChat(
                    message = text,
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
                        isBusy = false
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
                                pendingProposalRaw = finalText
                            }
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    StudioApi.postJson(
                                        "/api/home/chat",
                                        JSONObject().put("role", "assistant").put("content", finalText),
                                        20000
                                    )
                                }
                            }
                        }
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
            return
        }

        // Target Workspace: jembatan membuat 1 Project baru + chat terisolasi.
        isBusy = true
        liveStatus = "Membuat Project di $currentTarget"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                StudioApi.postJson(
                    "/api/workspace/bridge",
                    JSONObject().put("workspace", currentTarget).put("content", text),
                    60000
                )
            }
            isBusy = false
            liveStatus = ""
            val project = res.optString("project")
            if (res.optString("status") == "ok" && project.isNotBlank()) {
                onOpenProject(currentTarget, project)
            } else {
                note = res.optString("error").ifBlank {
                    res.optString("message").ifBlank { "Gagal membuat Project di Workspace ini." }
                }
                noteIsError = true
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .imePadding()
    ) {
        // ── Area atas: akses cepat Workspace + Project ────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Beranda",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Text(
                    text = if (target == null) "Sesi tanpa Workspace" else "Workspace: $target",
                    fontSize = 11.sp,
                    color = TextMuted
                )
            }
            Box(
                modifier = Modifier
                    .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                    .clickable { showPicker = true }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = TextPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = target ?: "Tanpa Workspace",
                        fontSize = 12.sp,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.size(width = 108.dp, height = 16.dp)
                    )
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        Hairline()

        if (workspaces.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(workspaces) { ws ->
                    LightChip(
                        text = ws,
                        selected = target == ws,
                        onClick = { detailWorkspace = ws }
                    )
                }
            }
            Hairline()
        }

        // ── Area chat ────────────────────────────────────────────────────────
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
                        title = "Mulai dari sini",
                        subtitle = "Riset, bedah kreatif, atau rancang Workspace baru. " +
                            "Pilih target Workspace di atas untuk langsung membuat Project."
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
                    SensitiveCard(
                        token = sensitiveToken,
                        onResolved = { sensitiveToken = "" }
                    )
                }
            }
            if (proposal != null) {
                item {
                    ProposalCard(
                        proposal = proposal!!,
                        name = proposalName,
                        onNameChange = { proposalName = it },
                        onApprove = {
                            val body = JSONObject().put("workspace", proposalName.trim())
                                .put("proposal", proposal!!)
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    StudioApi.postJson("/api/workspace/proposal", body, 30000)
                                }
                                if (saved.optString("status") != "ok") {
                                    note = saved.optString("error").ifBlank { "Gagal menyimpan proposal." }
                                    noteIsError = true
                                } else {
                                    val conf = withContext(Dispatchers.IO) {
                                        StudioApi.postJson(
                                            "/api/workspace/proposal/confirm",
                                            JSONObject().put("workspace", proposalName.trim()),
                                            30000
                                        )
                                    }
                                    if (conf.optString("status") == "ok") {
                                        note = "Workspace '${proposalName.trim()}' disimpan (Aturan + Referensi Jangkar terkunci)."
                                        noteIsError = false
                                        proposal = null
                                        pendingProposalRaw = ""
                                        refreshWorkspaces()
                                    } else {
                                        note = conf.optString("error").ifBlank { "Konfirmasi gagal." }
                                        noteIsError = true
                                    }
                                }
                            }
                        },
                        onReject = {
                            proposal = null
                            pendingProposalRaw = ""
                            note = "Usulan Workspace ditolak. Silakan revisi lewat chat."
                            noteIsError = false
                        }
                    )
                }
            }
            item { Box(modifier = Modifier.size(6.dp)) }
        }

        // ── Zona jempol: bar target + input + kirim/stop ──────────────────────
        Hairline()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioBg)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (note.isNotBlank()) {
                StatusNote(note, noteIsError)
            }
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                        .clickable { showPicker = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Target: ${target ?: "Tanpa Workspace"}",
                        fontSize = 11.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (target != null) {
                    Text(
                        text = "Pesan ini membuat Project baru",
                        fontSize = 10.sp,
                        color = TextMuted,
                        maxLines = 1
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
                        contentDescription = "Tambah tautan referensi",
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
                                    text = "Tulis pesan, tautan referensi, atau ide…",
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

    if (showPicker) {
        ModalBottomSheet(
            onDismissRequest = { showPicker = false },
            containerColor = StudioBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 10.dp)
            ) {
                Text(
                    text = "Target Workspace",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                PickerRow(
                    title = "Tanpa Workspace",
                    subtitle = "Riset, diskusi, dan rancang Workspace",
                    selected = target == null,
                    onClick = {
                        target = null
                        showPicker = false
                    }
                )
                workspaces.forEach { ws ->
                    Hairline()
                    PickerRow(
                        title = ws,
                        subtitle = "Buat Project baru di Workspace ini",
                        selected = target == ws,
                        onClick = {
                            target = ws
                            showPicker = false
                        }
                    )
                }
                Hairline()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showPicker = false
                            showNewWorkspace = true
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        tint = TextPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Buat Workspace Baru",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary
                    )
                }
            }
        }
    }

    if (showNewWorkspace) {
        SimpleInputDialog(
            title = "Buat Workspace Baru",
            hint = "Nama Workspace",
            value = newWorkspaceName,
            onValueChange = { newWorkspaceName = it },
            onDismiss = {
                showNewWorkspace = false
                newWorkspaceName = ""
            },
            onConfirm = {
                val name = newWorkspaceName.trim()
                if (name.isNotBlank()) {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            StudioApi.postJson("/workspaces", JSONObject().put("name", name), 30000)
                        }
                        showNewWorkspace = false
                        newWorkspaceName = ""
                        if (res.optString("status") == "ok") {
                            target = name
                            refreshWorkspaces()
                            note = "Workspace '$name' dibuat. Pesan berikutnya membuat Project pertama."
                            noteIsError = false
                        } else {
                            note = res.optString("error").ifBlank { "Gagal membuat Workspace." }
                            noteIsError = true
                        }
                    }
                }
            }
        )
    }

    if (showLinkDialog) {
        SimpleInputDialog(
            title = "Tambah Tautan",
            hint = "https://…",
            value = linkInput,
            onValueChange = { linkInput = it },
            onDismiss = {
                showLinkDialog = false
                linkInput = ""
            },
            onConfirm = {
                val link = linkInput.trim()
                if (link.isNotBlank()) {
                    draft = if (draft.isBlank()) "$link\n" else "$draft\n$link\n"
                }
                showLinkDialog = false
                linkInput = ""
            }
        )
    }

    detailWorkspace?.let { ws ->
        WorkspaceDetailSheet(
            workspace = ws,
            onDismiss = { detailWorkspace = null },
            onOpenProject = { proj ->
                detailWorkspace = null
                onOpenProject(ws, proj)
            },
            onUseAsTarget = {
                target = ws
                detailWorkspace = null
            }
        )
    }
}

@Composable
private fun PickerRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
            Text(text = subtitle, fontSize = 11.sp, color = TextMuted, lineHeight = 15.sp)
        }
        if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = "Target aktif",
                tint = StudioPrimary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun ChatBubble(message: UiMessage, isStreaming: Boolean = false) {
    val isUser = message.role == "user"
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(if (isUser) 0.86f else 0.95f)
                .background(
                    if (isUser) StudioSurfaceElevated else StudioSurface,
                    RoundedCornerShape(StudioRadius)
                )
                .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = message.content.ifBlank { if (isStreaming) "…" else "" },
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = TextPrimary
            )
        }
        if (!isUser && message.modelLabel.isNotBlank()) {
            Text(
                text = "Model: ${message.modelLabel}",
                fontSize = 10.sp,
                color = TextMuted,
                modifier = Modifier.padding(top = 3.dp, start = 2.dp)
            )
        }
    }
}

@Composable
fun SensitiveCard(token: String, onResolved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    LightCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BlockLabel("Konfirmasi Konten Sensitif")
            Text(
                text = "Agen berhenti sebelum memproses materi sensitif. Setujui untuk eksekusi penuh.",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = TextSecondary
            )
            if (status.isNotBlank()) {
                Text(text = status, fontSize = 11.sp, color = TextMuted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlatButton(text = "Setujui", onClick = {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            StudioApi.postJson(
                                "/api/sensitive/confirm",
                                JSONObject().put("token", token).put("approved", true),
                                20000
                            )
                        }
                        status = res.optString("message").ifBlank {
                            if (res.optString("status") == "ok") "Disetujui." else "Gagal menyetujui."
                        }
                        if (res.optBoolean("allowed", false)) onResolved()
                    }
                })
                FlatButton(text = "Tolak", primary = false, onClick = {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            StudioApi.postJson(
                                "/api/sensitive/confirm",
                                JSONObject().put("token", token).put("approved", false),
                                20000
                            )
                        }
                        status = res.optString("message").ifBlank { "Ditolak." }
                        onResolved()
                    }
                })
            }
        }
    }
}

@Composable
private fun ProposalCard(
    proposal: JSONObject,
    name: String,
    onNameChange: (String) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit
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
                    text = "Referensi Jangkar",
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
                FlatButton(text = "Setujui & Simpan", onClick = onApprove)
                FlatButton(text = "Tolak / Revisi", primary = false, onClick = onReject)
            }
        }
    }
}

@Composable
fun SimpleInputDialog(
    title: String,
    hint: String,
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
            Text(text = title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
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
                            Text(text = hint, fontSize = 13.sp, color = TextMuted)
                        }
                        inner()
                    }
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text(text = "Batal", fontSize = 12.sp, color = TextSecondary)
                }
                TextButton(onClick = onConfirm) {
                    Text(text = "Simpan", fontSize = 12.sp, color = TextPrimary)
                }
            }
        }
    }
}

/**
 * Ekstrak `[WORKSPACE_PROPOSAL] {...}` dari jawaban agen.
 * Mengembalikan null bila tidak ada / JSON tidak valid (tidak mengarang).
 */
fun extractWorkspaceProposal(text: String): JSONObject? {
    val marker = text.indexOf("[WORKSPACE_PROPOSAL]")
    if (marker < 0) return null
    val start = text.indexOf('{', marker)
    if (start < 0) return null
    var depth = 0
    var inString = false
    var escaped = false
    for (i in start until text.length) {
        val c = text[i]
        if (inString) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
            continue
        }
        when (c) {
            '"' -> inString = true
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) {
                    return try {
                        JSONObject(text.substring(start, i + 1))
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }
    }
    return null
}
