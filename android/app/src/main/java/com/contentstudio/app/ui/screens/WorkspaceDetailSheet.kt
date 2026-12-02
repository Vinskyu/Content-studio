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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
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
import com.contentstudio.app.ui.theme.StudioRadius
import com.contentstudio.app.ui.theme.StudioRadiusSmall
import com.contentstudio.app.ui.theme.StudioSurface
import com.contentstudio.app.ui.theme.TextMuted
import com.contentstudio.app.ui.theme.TextPrimary
import com.contentstudio.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Satu Referensi Jangkar di UI. */
data class AnchorItem(
    val id: String,
    val title: String,
    val url: String,
    val transcript: String,
    val mode: String,
    val domain: String,
    val mechanics: String,
    val presentation: String
)

/**
 * Layar Aturan + Referensi Jangkar + daftar Project milik satu Workspace.
 * Semua mutasi lewat /api/workspace dan /api/workspace/anchor (backend sebagai
 * satu-satunya penulis workspace.json).
 */
@Composable
fun WorkspaceDetailSheet(
    workspace: String,
    onDismiss: () -> Unit,
    onOpenProject: (String) -> Unit,
    onUseAsTarget: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf("") }
    var anchors = remember { mutableStateListOf<AnchorItem>() }
    var projects = remember { mutableStateListOf<String>() }
    var note by remember { mutableStateOf("") }
    var noteIsError by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var editing by remember { mutableStateOf<AnchorItem?>(null) }
    var showAnchorDialog by remember { mutableStateOf(false) }

    fun load() {
        scope.launch {
            loading = true
            val ws = withContext(Dispatchers.IO) {
                StudioApi.getJson(StudioApi.url("/api/workspace", "workspace" to workspace))
            }
            rules = ws.optJSONObject("workspace")?.optString("rules")
                ?: ws.optString("rules")

            val anchorRes = withContext(Dispatchers.IO) {
                StudioApi.getJson(StudioApi.url("/api/workspace/anchor", "workspace" to workspace))
            }
            val arr = anchorRes.optJSONArray("reference_anchors")
                ?: anchorRes.optJSONArray("anchors") ?: JSONArray()
            anchors.clear()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                anchors.add(
                    AnchorItem(
                        id = a.optString("id"),
                        title = a.optString("source_title").ifBlank { a.optString("source_url") },
                        url = a.optString("source_url"),
                        transcript = a.optString("transcript"),
                        mode = a.optString("transcript_mode", "narasi"),
                        domain = a.optString("domain"),
                        mechanics = a.optString("mechanics"),
                        presentation = a.optString("presentation_style")
                    )
                )
            }

            val projRes = withContext(Dispatchers.IO) {
                StudioApi.getJson(StudioApi.url("/api/workspace/projects", "workspace" to workspace))
            }
            val projArr = projRes.optJSONArray("projects") ?: JSONArray()
            projects.clear()
            for (i in 0 until projArr.length()) {
                val p = projArr.optJSONObject(i) ?: continue
                val n = p.optString("name")
                if (n.isNotBlank()) projects.add(n)
            }
            loading = false
        }
    }

    LaunchedEffect(workspace) { load() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(StudioBg)
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = workspace,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(text = "Aturan · Referensi Jangkar · Project", fontSize = 11.sp, color = TextMuted)
                }
                FlatButton(text = "Pakai target", onClick = onUseAsTarget)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Tutup",
                        tint = TextSecondary,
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BlockLabel("Aturan Workspace")
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(StudioSurface, RoundedCornerShape(StudioRadius))
                                .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = if (loading) "Memuat…" else rules.ifBlank {
                                    "Belum ada Aturan terkunci. Rancang Workspace lewat chat Beranda."
                                },
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = if (rules.isBlank()) TextMuted else TextPrimary
                            )
                        }
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BlockLabel("Referensi Jangkar")
                        Box(modifier = Modifier.weight(1f))
                        FlatButton(
                            text = "Tambah",
                            primary = false,
                            onClick = {
                                editing = null
                                showAnchorDialog = true
                            }
                        )
                    }
                }
                if (anchors.isEmpty() && !loading) {
                    item {
                        EmptyState(
                            title = "Belum ada Referensi Jangkar",
                            subtitle = "Cukup diset sekali di Workspace; otomatis diwariskan ke semua Project."
                        )
                    }
                }
                items(anchors.size) { index ->
                    val a = anchors[index]
                    LightCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = a.title.ifBlank { "(tanpa judul)" },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = TextPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clickable { editing = a; showAnchorDialog = true },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = "Edit", fontSize = 11.sp, color = TextSecondary)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clickable {
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    StudioApi.deleteJson(
                                                        StudioApi.url(
                                                            "/api/workspace/anchor/${StudioApi.enc(a.id)}",
                                                            "workspace" to workspace
                                                        ),
                                                        JSONObject().put("workspace", workspace),
                                                        30000
                                                    )
                                                }
                                                note = res.optString("message")
                                                    .ifBlank { "Referensi Jangkar dihapus." }
                                                noteIsError = res.optString("status") != "ok"
                                                load()
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Hapus",
                                        tint = TextMuted,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            Text(
                                text = "Domain: ${a.domain.ifBlank { "-" }} · " +
                                    "Mekanik: ${a.mechanics.ifBlank { "-" }} · " +
                                    "Penyajian: ${a.presentation.ifBlank { a.mode }}",
                                fontSize = 10.sp,
                                color = TextMuted,
                                lineHeight = 14.sp
                            )
                            if (a.transcript.isNotBlank()) {
                                Text(
                                    text = a.transcript,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    color = TextSecondary,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                item {
                    BlockLabel("Project (${projects.size})")
                }
                if (projects.isEmpty() && !loading) {
                    item {
                        EmptyState(
                            title = "Belum ada Project",
                            subtitle = "Pilih target Workspace ini di Beranda lalu kirim pesan untuk membuat Project pertama."
                        )
                    }
                }
                items(projects) { proj ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(StudioBg, RoundedCornerShape(StudioRadiusSmall))
                            .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                            .clickable { onOpenProject(proj) }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = proj,
                            fontSize = 13.sp,
                            color = TextPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(text = "Buka", fontSize = 11.sp, color = TextSecondary)
                    }
                }
                item { Box(modifier = Modifier.height(12.dp)) }
            }
            Hairline()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                if (note.isNotBlank()) StatusNote(note, noteIsError)
            }
        }
    }

    if (showAnchorDialog) {
        AnchorDialog(
            workspace = workspace,
            existing = editing,
            onDismiss = { showAnchorDialog = false },
            onSaved = { message, ok ->
                showAnchorDialog = false
                note = message
                noteIsError = !ok
                load()
            }
        )
    }
}

@Composable
private fun AnchorDialog(
    workspace: String,
    existing: AnchorItem?,
    onDismiss: () -> Unit,
    onSaved: (String, Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(existing?.url ?: "") }
    var title by remember { mutableStateOf(existing?.title ?: "") }
    var transcript by remember { mutableStateOf(existing?.transcript ?: "") }
    var domain by remember { mutableStateOf(existing?.domain ?: "") }
    var mechanics by remember { mutableStateOf(existing?.mechanics ?: "") }
    var presentation by remember { mutableStateOf(existing?.presentation ?: "") }
    var noNarration by remember {
        mutableStateOf((existing?.mode ?: "narasi").equals("tanpa_narasi", true))
    }
    var saving by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(StudioBg)
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (existing == null) "Tambah Referensi Jangkar" else "Edit Referensi Jangkar",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Tutup",
                        tint = TextSecondary,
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    AnchorField("Tautan sumber (opsional)", url, { url = it }, singleLine = true)
                }
                item { AnchorField("Judul sumber", title, { title = it }, singleLine = true) }
                item {
                    AnchorField(
                        "Transkrip bersih / alur visual",
                        transcript,
                        { transcript = it },
                        minHeight = 110
                    )
                }
                item { AnchorField("Domain / subjek asli", domain, { domain = it }, singleLine = true) }
                item { AnchorField("Mekanik / cara kerja konten", mechanics, { mechanics = it }, singleLine = true) }
                item {
                    AnchorField(
                        "Gaya penyajian",
                        presentation,
                        { presentation = it },
                        placeholder = "contoh: visual proses murni / narasi voiceover"
                    )
                }
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LightChip(
                            text = "Tanpa narasi (visual murni)",
                            selected = noNarration,
                            onClick = { noNarration = true }
                        )
                        LightChip(
                            text = "Bernarasi",
                            selected = !noNarration,
                            onClick = { noNarration = false }
                        )
                    }
                }
                item { Box(modifier = Modifier.height(6.dp)) }
            }
            Hairline()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlatButton(
                    text = if (saving) "Menyimpan…" else "Simpan",
                    enabled = !saving,
                    onClick = {
                        saving = true
                        scope.launch {
                            val body = JSONObject().apply {
                                put("workspace", workspace)
                                put("source_url", url.trim())
                                put("source_title", title.trim())
                                put("transcript", transcript.trim())
                                put("transcript_mode", if (noNarration) "tanpa_narasi" else "narasi")
                                put("domain", domain.trim())
                                put("mechanics", mechanics.trim())
                                put("presentation_style", presentation.trim())
                                put("confirmed", true)
                            }
                            val res = withContext(Dispatchers.IO) {
                                if (existing == null) {
                                    StudioApi.postJson("/api/workspace/anchor", body, 30000)
                                } else {
                                    StudioApi.postJson(
                                        StudioApi.url(
                                            "/api/workspace/anchor/${StudioApi.enc(existing.id)}",
                                            "workspace" to workspace
                                        ),
                                        body,
                                        30000
                                    )
                                }
                            }
                            saving = false
                            val ok = res.optString("status") == "ok"
                            onSaved(
                                res.optString("message").ifBlank {
                                    if (ok) "Referensi Jangkar tersimpan." else "Gagal menyimpan Referensi Jangkar."
                                },
                                ok
                            )
                        }
                    }
                )
                FlatButton(text = "Batal", primary = false, onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun AnchorField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    singleLine: Boolean = false,
    minHeight: Int = 44,
    placeholder: String = ""
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .height(minHeight.dp)
                .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                .padding(10.dp),
            textStyle = TextStyle(fontSize = 13.sp, color = TextPrimary, lineHeight = 18.sp),
            cursorBrush = SolidColor(TextPrimary),
            singleLine = singleLine,
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty() && placeholder.isNotBlank()) {
                        Text(text = placeholder, fontSize = 12.sp, color = TextMuted)
                    }
                    inner()
                }
            }
        )
    }
}
