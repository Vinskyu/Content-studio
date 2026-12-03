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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Stop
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contentstudio.app.runtime.MediaExporter
import com.contentstudio.app.runtime.ProjectChatStore
import com.contentstudio.app.runtime.RunRegistry
import com.contentstudio.app.runtime.StudioApi
import com.contentstudio.app.runtime.StudioFlow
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * LAYAR 4 — CHAT PRODUKSI PROJECT (isolasi ketat per Project).
 *
 * Header: [X] kembali, pil `<Nama Project> v` (Sheet Menu Project), [>] Pratinjau.
 * Mode Draf: `project` kosong -> belum ada tulisan ke disk; pesan pertama membuat
 * Project nyata (nama dari topik, anti-eps) lalu langsung memprosesnya.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectChatScreen(
    workspace: String,
    project: String,
    draft: Boolean = false,
    autoSend: String = "",
    openPublish: Boolean = false,
    onBack: () -> Unit,
    onDraftCreated: (project: String, firstMessage: String) -> Unit,
    onMenuAction: (action: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    val isDraft = draft && project.isBlank()
    val store by ProjectChatStore.states.collectAsState()
    val chat = if (isDraft) {
        ProjectChatStore.ChatState()
    } else {
        store[ProjectChatStore.keyOf(workspace, project)] ?: ProjectChatStore.ChatState()
    }
    val messages = chat.messages
    val isBusy = chat.busy
    val liveStatus = chat.liveStatus
    val note = chat.note
    val noteIsError = chat.noteIsError
    val sensitiveToken = chat.sensitiveToken

    val draftMessages = remember { mutableStateListOf<UiMessage>() }
    val statusLog = remember { mutableStateListOf<String>() }

    var draftInput by remember { mutableStateOf("") }
    var draftBusy by remember { mutableStateOf(false) }
    var draftNote by remember { mutableStateOf("") }
    var draftNoteIsError by remember { mutableStateOf(false) }
    var streamAssistantIndex by remember { mutableStateOf(-1) }
    var showMenu by remember { mutableStateOf(false) }
    var showPublish by remember { mutableStateOf(openPublish) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var expandProgress by remember { mutableStateOf(false) }
    val mediaRefs = remember { mutableStateListOf<ReferencedMedia>() }
    var kitTitle by remember { mutableStateOf("") }
    var kitDescription by remember { mutableStateOf("") }
    var kitTags by remember { mutableStateOf("") }
    var mediaName by remember { mutableStateOf("") }
    var mediaPath by remember { mutableStateOf("") }
    var mediaIsVideo by remember { mutableStateOf(false) }
    var exportNote by remember { mutableStateOf("") }
    var showDetail by remember { mutableStateOf(true) }

    fun loadChat() {
        if (isDraft) return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    StudioApi.getJson(
                        StudioApi.url(
                            "/api/workspace/chat",
                            "workspace" to workspace,
                            "project" to project
                        )
                    )
                }.getOrNull()
            }
            val arr = res?.optJSONArray("messages") ?: JSONArray()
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
            ProjectChatStore.update(workspace, project) {
                it.copy(messages = loaded)
            }
        }
    }

    fun loadRefs() {
        if (project.isBlank()) return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    StudioApi.getJson(
                        StudioApi.url(
                            "/api/workspace/project/media",
                            "workspace" to workspace,
                            "project" to project
                        ),
                        40000
                    )
                }.getOrNull()
            }
            val arr = res?.optJSONArray("references") ?: JSONArray()
            val list = mutableListOf<ReferencedMedia>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val path = o.optString("path")
                if (path.isBlank()) continue
                list.add(
                    ReferencedMedia(
                        name = o.optString("name").ifBlank { path.substringAfterLast('/') },
                        path = path,
                        type = o.optString("type", "file")
                    )
                )
            }
            mediaRefs.clear()
            mediaRefs.addAll(list)
        }
    }

    fun detachRef(ref: ReferencedMedia) {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    StudioApi.deleteJson(
                        "/api/gallery/media",
                        JSONObject()
                            .put("paths", JSONArray().put(ref.path))
                            .put("workspace", workspace)
                            .put("project", project)
                            .put("mode", "detach"),
                        30000
                    )
                }
            }
            loadRefs()
            loadChat()
        }
    }

    fun loadPublish() {
        if (project.isBlank()) return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    StudioApi.getJson(
                        StudioApi.url(
                            "/api/workspace/publish-kit",
                            "workspace" to workspace,
                            "project" to project
                        )
                    )
                }.getOrNull()
            }
            val kit = res?.optJSONObject("publish_kit") ?: JSONObject()
            kitTitle = kit.optString("title")
            kitDescription = kit.optString("description")
            kitTags = kit.optString("tags")

            val gallery = withContext(Dispatchers.IO) {
                runCatching {
                    StudioApi.getJson(
                        StudioApi.url(
                            "/api/workspace/gallery",
                            "workspace" to workspace,
                            "kind" to "hasil_jadi",
                            "project" to project
                        ),
                        40000
                    )
                }.getOrNull()
            }
            val first = gallery?.optJSONArray("items")?.optJSONObject(0)
            if (first != null) {
                val rel = first.optString("relative_path")
                mediaName = first.optString("name")
                mediaPath = if (rel.isBlank()) "" else "workspaces/$workspace/$rel"
                mediaIsVideo = first.optString("type") == "video"
            }
        }
    }

    fun stop() {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { StudioApi.requestStop(workspace) }
            }
        }
        ProjectChatStore.cancelHandle(workspace, project)
        ProjectChatStore.update(workspace, project) {
            it.copy(
                busy = false,
                backendRunning = false,
                liveStatus = "",
                note = "Proses dihentikan untuk Project ini.",
                noteIsError = false,
            )
        }
    }

    fun streamMessage(text: String, appendUserBubble: Boolean) {
        if (project.isBlank()) return
        statusLog.clear()
        if (appendUserBubble) {
            ProjectChatStore.update(workspace, project) { st ->
                st.copy(
                    messages = st.messages + UiMessage("user", text),
                    busy = true,
                    liveStatus = "Mengirim ke agen",
                    note = "",
                    noteIsError = false,
                )
            }
        } else {
            ProjectChatStore.update(workspace, project) {
                it.copy(busy = true, liveStatus = "Mengirim ke agen", note = "", noteIsError = false)
            }
        }
        streamAssistantIndex = ProjectChatStore.get(workspace, project).messages.lastIndex
        try {
            val handle = StudioApi.streamChat(
                message = text,
                workspace = workspace,
                project = project,
                onDelta = { delta ->
                    if (delta.isNotEmpty()) {
                        ProjectChatStore.update(workspace, project) { st ->
                            val list = st.messages.toMutableList()
                            val idx = if (streamAssistantIndex in list.indices) {
                                streamAssistantIndex
                            } else {
                                list.indexOfLast { it.role == "assistant" }
                            }
                            if (idx >= 0) {
                                list[idx] = list[idx].copy(content = list[idx].content + delta)
                            } else {
                                list.add(UiMessage("assistant", delta))
                                streamAssistantIndex = list.lastIndex
                            }
                            st.copy(messages = list)
                        }
                    }
                },
                onStatus = { status ->
                    ProjectChatStore.update(workspace, project) { it.copy(liveStatus = status) }
                    if (status.isNotBlank() && statusLog.lastOrNull() != status) statusLog.add(status)
                },
                onMeta = { meta ->
                    val label = meta.optString("modelLabel").ifBlank {
                        meta.optString("model").ifBlank { meta.optString("provider") }
                    }
                    val sens = meta.optJSONObject("sensitive")
                    ProjectChatStore.update(workspace, project) { st ->
                        st.copy(
                            modelLabel = label.ifBlank { st.modelLabel },
                            sensitiveToken = sens?.optString("token").orEmpty().ifBlank { st.sensitiveToken },
                        )
                    }
                },
                onSensitive = { sens ->
                    val token = sens.optString("token")
                    if (token.isNotBlank()) {
                        ProjectChatStore.update(workspace, project) { it.copy(sensitiveToken = token) }
                    }
                },
                onDone = { full ->
                    ProjectChatStore.update(workspace, project) {
                        it.copy(
                            busy = false,
                            liveStatus = "",
                            note = if (full.trim().isEmpty()) {
                                "Agen tidak mengembalikan jawaban. Periksa Blok Runtime di Pengaturan."
                            } else {
                                it.note
                            },
                            noteIsError = full.trim().isEmpty(),
                        )
                    }
                    loadChat()
                    loadPublish()
                },
                onError = { err ->
                    streamAssistantIndex = -1
                    ProjectChatStore.update(workspace, project) {
                        it.copy(
                            busy = false,
                            liveStatus = "",
                            note = err.ifBlank { "Agen gagal memproses permintaan." },
                            noteIsError = true,
                        )
                    }
                }
            )
            ProjectChatStore.attachHandle(workspace, project, handle)
        } catch (e: Exception) {
            ProjectChatStore.update(workspace, project) {
                it.copy(
                    busy = false,
                    liveStatus = "",
                    note = e.message ?: "Gagal menghubungi engine lokal.",
                    noteIsError = true,
                )
            }
        }
    }

    fun send(text: String) {
        val message = text.trim()
        if (message.isEmpty() || isBusy) return
        draftInput = ""
        streamMessage(message, appendUserBubble = true)
    }

    /** Mode Draf: Project nyata baru dibuat saat pesan pertama dikirim. */
    fun sendDraft() {
        val message = draftInput.trim()
        if (message.isEmpty() || draftBusy) return
        draftNote = ""
        draftNoteIsError = false
        draftBusy = true
        draftMessages.add(UiMessage("user", message))
        draftInput = ""
        scope.launch {
            val base = StudioFlow.draftProjectName(message)
            var projectName = base
            var created: JSONObject? = null
            var attempt = 0
            while (attempt < 3 && created == null) {
                val res = withContext(Dispatchers.IO) {
                    StudioApi.postJson(
                        "/api/workspace/projects",
                        JSONObject().put("workspace", workspace).put("project", projectName),
                        30000
                    )
                }
                if (res.optString("status") == "ok") {
                    created = res
                } else {
                    val msg = res.optString("message").ifBlank { res.optString("error") }
                    if (msg.contains("sudah ada", ignoreCase = true)) {
                        attempt++
                        projectName = "$base ${attempt + 1}"
                    } else {
                        draftBusy = false
                        draftNote = msg.ifBlank { "Gagal membuat Project." }
                        draftNoteIsError = true
                        return@launch
                    }
                }
            }
            draftBusy = false
            val name = created?.optString("project").orEmpty().ifBlank { projectName }
            if (created != null) onDraftCreated(name, message)
        }
    }

    LaunchedEffect(workspace, project) {
        if (!isDraft) {
            loadChat()
            loadPublish()
            loadRefs()
            if (openPublish) showPublish = true
            while (true) {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        StudioApi.getJson(
                            StudioApi.url(
                                "/api/run/status",
                                "workspace" to workspace,
                                "project" to project
                            ),
                            8000
                        ).toString()
                    }.getOrNull()
                }
                val snapshot = RunRegistry.parseRunStatus(res ?: "", workspace, project)
                val wasRunning = ProjectChatStore.get(workspace, project).backendRunning
                ProjectChatStore.update(workspace, project) {
                    it.copy(
                        backendRunning = snapshot.running,
                        liveStatus = if (snapshot.running && !it.busy) {
                            "Agen masih bekerja di background…"
                        } else {
                            it.liveStatus
                        },
                    )
                }
                if (wasRunning && !snapshot.running) {
                    loadChat()
                    loadPublish()
                }
                delay(2500)
            }
        }
    }

    LaunchedEffect(autoSend) {
        if (autoSend.isNotBlank() && project.isNotBlank()) {
            streamMessage(autoSend, appendUserBubble = true)
        }
    }

    val shownMessages = if (isDraft) draftMessages else messages
    val shownBusy = if (isDraft) draftBusy else isBusy

    LaunchedEffect(shownMessages.size, shownMessages.lastOrNull()?.content) {
        if (shownMessages.isNotEmpty()) {
            try { listState.animateScrollToItem(shownMessages.size - 1) } catch (_: Exception) {}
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
                    contentDescription = "Kembali ke Workspace",
                    tint = TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                    .clickable { showMenu = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = if (isDraft) "Proyek Baru" else project,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = "Menu Project",
                    tint = TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clickable(enabled = !isDraft) { showPublish = !showPublish },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowRight,
                    contentDescription = "Pratinjau & Siap Upload",
                    tint = if (isDraft) TextMuted else TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Hairline()

        if (showPublish && !isDraft) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BlockLabel("Pratinjau & Siap Upload")
                    Box(modifier = Modifier.weight(1f))
                    Text(
                        text = "Tutup",
                        fontSize = 11.sp,
                        color = TextSecondary,
                        modifier = Modifier.clickable { showPublish = false }
                    )
                }
                KitRow("Judul", kitTitle) { clipboard.setText(AnnotatedString(kitTitle)) }
                KitRow("Deskripsi", kitDescription) { clipboard.setText(AnnotatedString(kitDescription)) }
                KitRow("Tag", kitTags) { clipboard.setText(AnnotatedString(kitTags)) }
                Text(
                    text = if (mediaName.isBlank()) "Belum ada media hasil jadi." else "Media: $mediaName",
                    fontSize = 11.sp,
                    color = TextMuted
                )
                if (exportNote.isNotBlank()) {
                    Text(text = exportNote, fontSize = 11.sp, color = TextMuted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatButton(
                        text = "Simpan ke Galeri HP",
                        enabled = mediaPath.isNotBlank(),
                        onClick = {
                            exportNote = "Menyimpan ke Galeri HP…"
                            scope.launch {
                                val name = mediaName.ifBlank { "contentstudio.mp4" }
                                val mime = if (mediaIsVideo) "video/mp4" else "image/jpeg"
                                exportNote = withContext(Dispatchers.IO) {
                                    MediaExporter.save(context, mediaPath, name, mime, mediaIsVideo)
                                }
                            }
                        }
                    )
                    FlatButton(text = "Muat Ulang", primary = false, onClick = {
                        exportNote = ""
                        loadPublish()
                    })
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
            if (shownMessages.isEmpty()) {
                item {
                    EmptyState(
                        title = if (isDraft) "Proyek baru" else "Project kosong",
                        subtitle = if (isDraft) {
                            "Tulis instruksi pertama. Project nyata baru dibuat saat pesan dikirim — batal dengan X tidak meninggalkan folder."
                        } else {
                            "Lanjutkan instruksi produksi di sini. Aturan dan Referensi Jangkar Workspace otomatis dipakai."
                        }
                    )
                }
            }
            items(shownMessages.size) { index ->
                val msg = shownMessages[index]
                ChatBubble(
                    message = msg,
                    isStreaming = shownBusy && index == shownMessages.size - 1 && msg.role == "assistant",
                    onCopy = if (msg.role == "assistant") {
                        { clipboard.setText(AnnotatedString(msg.content)) }
                    } else null
                )
            }
            if (!isDraft && sensitiveToken.isNotBlank()) {
                item {
                    SensitiveCard(token = sensitiveToken, onResolved = {
                        ProjectChatStore.update(workspace, project) { it.copy(sensitiveToken = "") }
                    })
                }
            }
            if (!isDraft && (kitTitle.isNotBlank() || mediaName.isNotBlank())) {
                item {
                    LightCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                BlockLabel("Kartu Konten")
                                Box(modifier = Modifier.weight(1f))
                                Text(
                                    text = "Detail",
                                    fontSize = 11.sp,
                                    fontWeight = if (showDetail) FontWeight.Medium else FontWeight.Normal,
                                    color = if (showDetail) TextPrimary else TextMuted,
                                    modifier = Modifier.clickable { showDetail = true }
                                )
                                Box(modifier = Modifier.size(10.dp))
                                Text(
                                    text = "Pratinjau",
                                    fontSize = 11.sp,
                                    fontWeight = if (!showDetail) FontWeight.Medium else FontWeight.Normal,
                                    color = if (!showDetail) TextPrimary else TextMuted,
                                    modifier = Modifier.clickable { showDetail = false }
                                )
                            }
                            if (showDetail) {
                                Text(
                                    text = kitTitle.ifBlank { mediaName.ifBlank { "Hasil jadi Project ini" } },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = TextPrimary,
                                    lineHeight = 17.sp
                                )
                                if (kitDescription.isNotBlank()) {
                                    Text(
                                        text = kitDescription,
                                        fontSize = 11.sp,
                                        color = TextSecondary,
                                        lineHeight = 16.sp,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else {
                                Text(
                                    text = if (mediaName.isBlank()) {
                                        "Pratinjau tersedia setelah media hasil jadi dibuat."
                                    } else {
                                        "Pratinjau: $mediaName"
                                    },
                                    fontSize = 11.sp,
                                    color = TextSecondary,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }
            }
            item { Box(modifier = Modifier.size(6.dp)) }
        }

        // ── Baris progres langkah/tool ────────────────────────────────────
        if (shownBusy || statusLog.isNotEmpty()) {
            val statusText = if (isDraft) {
                if (draftBusy) "Membuat Project baru…" else ""
            } else {
                liveStatus
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp)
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
                        text = "Progres langkah",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextSecondary
                    )
                    Text(
                        text = statusText.ifBlank { statusLog.lastOrNull() ?: "Selesai" },
                        fontSize = 11.sp,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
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
            val shownNote = if (isDraft) draftNote else note
            val shownNoteIsError = if (isDraft) draftNoteIsError else noteIsError
            if (shownNote.isNotBlank()) StatusNote(shownNote, shownNoteIsError)
            if (mediaRefs.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(mediaRefs.size) { index ->
                        val ref = mediaRefs[index]
                        Row(
                            modifier = Modifier
                                .background(StudioSurfaceElevated, RoundedCornerShape(StudioRadiusSmall))
                                .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                                .padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = ref.name,
                                fontSize = 10.sp,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "x",
                                fontSize = 10.sp,
                                color = TextMuted,
                                modifier = Modifier
                                    .clickable { detachRef(ref) }
                                    .padding(horizontal = 4.dp)
                            )
                        }
                    }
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
                        .clickable { showAttachSheet = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "Lampiran, tautan, atau bahan galeri",
                        tint = TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                BasicTextField(
                    value = draftInput,
                    onValueChange = { draftInput = it },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp, max = 100.dp),
                    textStyle = TextStyle(fontSize = 14.sp, color = TextPrimary, lineHeight = 19.sp),
                    cursorBrush = SolidColor(StudioPrimary),
                    maxLines = 6,
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (draftInput.isEmpty()) {
                                Text(
                                    text = "Instruksi produksi untuk Project ini…",
                                    fontSize = 13.sp,
                                    color = TextMuted
                                )
                            }
                            inner()
                        }
                    }
                )
                val canSend = draftInput.isNotBlank() && !shownBusy
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(StudioRadiusSmall))
                        .background(
                            if (shownBusy) StudioSurfaceElevated else {
                                if (canSend) StudioPrimary else StudioSurfaceElevated
                            }
                        )
                        .clickable(enabled = shownBusy || canSend) {
                            when {
                                shownBusy && !isDraft -> stop()
                                isDraft -> sendDraft()
                                else -> send(draftInput)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (shownBusy && !isDraft) {
                            Icons.Outlined.Stop
                        } else {
                            Icons.Outlined.ArrowUpward
                        },
                        contentDescription = if (shownBusy && !isDraft) "Stop" else "Kirim",
                        tint = if (shownBusy && !isDraft) TextPrimary else StudioPrimaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }

    if (showMenu) {
        ModalBottomSheet(
            onDismissRequest = { showMenu = false },
            containerColor = StudioBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                Text(
                    text = if (isDraft) "Proyek Baru" else project,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                ProjectMenuRow("Siap Upload", enabled = !isDraft) {
                    showMenu = false
                    showPublish = true
                    loadPublish()
                }
                Hairline()
                ProjectMenuRow("Media Project", enabled = !isDraft) {
                    showMenu = false
                    onMenuAction("media_project")
                }
                Hairline()
                ProjectMenuRow("Galeri Workspace") {
                    showMenu = false
                    onMenuAction("gallery_workspace")
                }
                Hairline()
                ProjectMenuRow("Galeri Umum") {
                    showMenu = false
                    onMenuAction("gallery_umum")
                }
                Hairline()
                ProjectMenuRow("Aturan Workspace") {
                    showMenu = false
                    onMenuAction("rules")
                }
                Hairline()
                ProjectMenuRow("Referensi Jangkar") {
                    showMenu = false
                    onMenuAction("anchors")
                }
                Hairline()
                ProjectMenuRow("AI & API Key") {
                    showMenu = false
                    onMenuAction("ai")
                }
                Hairline()
                ProjectMenuRow("Status Runtime") {
                    showMenu = false
                    onMenuAction("runtime")
                }
            }
        }
    }

    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            containerColor = StudioBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                Text(
                    text = "Lampiran & Bahan",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                ProjectMenuRow("Tambah Tautan Referensi") {
                    showAttachSheet = false
                    showLinkDialog = true
                }
                Hairline()
                ProjectMenuRow("Ambil Bahan dari Galeri") {
                    showAttachSheet = false
                    onMenuAction("media_project")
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
                    draftInput = if (draftInput.isBlank()) "$link\n" else "$draftInput\n$link\n"
                }
                showLinkDialog = false
            }
        )
    }
}

private data class ReferencedMedia(
    val name: String,
    val path: String,
    val type: String
)

@Composable
private fun ProjectMenuRow(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text = text,
        fontSize = 13.sp,
        color = if (enabled) TextPrimary else TextMuted,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp)
    )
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
            Text(
                text = "Salin",
                fontSize = 11.sp,
                color = TextPrimary,
                modifier = Modifier
                    .background(StudioSurfaceElevated, RoundedCornerShape(StudioRadiusSmall))
                    .clickable { onCopy() }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
    }
}
