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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.HomeSendPlan
import com.contentstudio.app.runtime.StudioApi
import com.contentstudio.app.runtime.StudioFlow
import com.contentstudio.app.runtime.WorkspaceStore
import com.contentstudio.app.ui.components.StudioModelPickerSheet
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
import org.json.JSONObject

/** Satu baris pesan di layar chat (Riset atau Project). */
data class UiMessage(
    val role: String,
    val content: String,
    val modelLabel: String = ""
)

/**
 * LAYAR 1 — BERANDA (pola hero prompt AI generator).
 *
 * Header satu baris: pil pemilih Workspace + 1 ikon bulat Pengaturan.
 * Tengah: judul + 1 kotak prompt utama (lampiran, pil model, kirim).
 * Cabang kirim tegas lewat [StudioFlow.planHomeSend]:
 *  - Tanpa Workspace -> Layar 2 (Chat Riset),
 *  - <Workspace>     -> POST /api/workspace/bridge -> Layar 4 (Chat Produksi).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BerandaScreen(
    onStartResearch: (String) -> Unit,
    onOpenProduction: (workspace: String, project: String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val workspaces by WorkspaceStore.workspaces.collectAsState()
    val provider by ChatController.hubProvider.collectAsState()
    val model by ChatController.hubModel.collectAsState()

    var target by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var noteIsError by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var showNewWorkspace by remember { mutableStateOf(false) }
    var newWorkspaceName by remember { mutableStateOf("") }
    var showModelPicker by remember { mutableStateOf(false) }
    var showLinkDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { WorkspaceStore.refresh() }
    LaunchedEffect(workspaces, target) {
        val t = target ?: return@LaunchedEffect
        if (t !in workspaces) target = null
    }

    fun send() {
        val plan = StudioFlow.planHomeSend(target, draft) ?: return
        if (busy) return
        note = ""
        noteIsError = false
        when (plan) {
            is HomeSendPlan.Research -> {
                draft = ""
                onStartResearch(plan.text)
            }
            is HomeSendPlan.Production -> {
                busy = true
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        StudioApi.postJson(
                            "/api/workspace/bridge",
                            JSONObject()
                                .put("workspace", plan.workspace)
                                .put("content", plan.text),
                            90000
                        )
                    }
                    busy = false
                    val project = res.optString("project")
                    if (res.optString("status") == "ok" && project.isNotBlank()) {
                        draft = ""
                        WorkspaceStore.setActive(plan.workspace)
                        onOpenProduction(plan.workspace, project)
                    } else {
                        note = res.optString("error").ifBlank {
                            res.optString("message").ifBlank { "Gagal membuat Project di Workspace ini." }
                        }
                        noteIsError = true
                    }
                }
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
        // ── Header 1 baris ────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                    text = target ?: "Tanpa Workspace",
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
                    .clip(CircleShape)
                    .background(StudioSurface)
                    .border(0.5.dp, StudioBorder, CircleShape)
                    .clickable { onOpenSettings() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Pengaturan",
                    tint = TextPrimary,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        // ── Hero prompt ───────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(top = 26.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Mau buat konten apa?",
                fontSize = 23.sp,
                lineHeight = 29.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Text(
                text = if (target == null) {
                    "Riset ide, bedah referensi, lalu rancang Workspace baru bersama agen."
                } else {
                    "Pesan ini langsung membuat Project baru di $target dengan Aturan dan Referensi Jangkar Workspace."
                },
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = TextSecondary
            )

            // Kotak Prompt Utama
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface, RoundedCornerShape(StudioRadius))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                    .padding(start = 12.dp, end = 10.dp, top = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 88.dp, max = 180.dp),
                    textStyle = TextStyle(fontSize = 14.sp, color = TextPrimary, lineHeight = 20.sp),
                    cursorBrush = SolidColor(StudioPrimary),
                    maxLines = 8,
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) {
                                Text(
                                    text = StudioFlow.homePlaceholder(target),
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = TextMuted
                                )
                            }
                            inner()
                        }
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // [+] lampiran / tautan
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(StudioSurfaceElevated)
                            .clickable { showLinkDialog = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = "Lampiran atau tautan",
                            tint = TextSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Box(modifier = Modifier.weight(1f))
                    // Pil model Otomatis / Manual
                    Box(
                        modifier = Modifier
                            .background(StudioSurfaceElevated, RoundedCornerShape(StudioRadiusSmall))
                            .clickable { showModelPicker = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (provider == "auto") "Otomatis" else model.ifBlank { "Manual" },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // Tombol kirim [↑]
                    val canSend = draft.isNotBlank() && !busy
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(StudioRadiusSmall))
                            .background(if (canSend) StudioPrimary else StudioSurfaceElevated)
                            .clickable(enabled = canSend) { send() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowUpward,
                            contentDescription = "Kirim",
                            tint = if (canSend) StudioPrimaryText else TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (note.isNotBlank()) {
                StatusNote(note, noteIsError)
            }
            if (busy) {
                Text(
                    text = "Membuat Project baru…",
                    fontSize = 11.sp,
                    color = TextMuted
                )
            }
        }
    }

    if (showPicker) {
        WorkspacePickerSheet(
            workspaces = workspaces,
            active = target,
            onSelect = { value ->
                target = value.ifBlank { null }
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
                            WorkspaceStore.refresh()
                            WorkspaceStore.setActive(name)
                            target = name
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

    if (showModelPicker) {
        StudioModelPickerSheet(onDismiss = { showModelPicker = false })
    }
}

/** Bottom sheet daftar Workspace + tombol Buat Workspace Baru. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspacePickerSheet(
    workspaces: List<String>,
    active: String?,
    onSelect: (String) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = StudioBg
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 10.dp)
        ) {
            Text(
                text = "Pilih Workspace",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            PickerRow(
                title = "Tanpa Workspace",
                subtitle = "Riset, diskusi, dan rancang Workspace",
                selected = active == null,
                onClick = { onSelect("") }
            )
            workspaces.forEach { ws ->
                Hairline()
                PickerRow(
                    title = ws,
                    subtitle = "Buat Project baru di Workspace ini",
                    selected = active == ws,
                    onClick = { onSelect(ws) }
                )
            }
            Hairline()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onCreate() }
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
                contentDescription = "Aktif",
                tint = StudioPrimary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** Gelembung chat bersama untuk Layar 2 dan Layar 4. */
@Composable
fun ChatBubble(
    message: UiMessage,
    isStreaming: Boolean = false,
    onCopy: (() -> Unit)? = null
) {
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
        if (!isUser) {
            Row(
                modifier = Modifier.padding(top = 3.dp, start = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (message.modelLabel.isNotBlank()) {
                    Text(
                        text = "Model: ${message.modelLabel}",
                        fontSize = 10.sp,
                        color = TextMuted
                    )
                }
                if (onCopy != null && message.content.isNotBlank()) {
                    Text(
                        text = "Salin",
                        fontSize = 10.sp,
                        color = TextSecondary,
                        modifier = Modifier.clickable { onCopy() }
                    )
                }
            }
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
