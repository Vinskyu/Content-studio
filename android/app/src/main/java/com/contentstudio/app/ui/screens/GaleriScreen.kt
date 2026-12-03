package com.contentstudio.app.ui.screens

import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PlayArrow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.contentstudio.app.runtime.StudioApi
import com.contentstudio.app.ui.theme.StudioBg
import com.contentstudio.app.ui.theme.StudioBorder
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

data class GalleryItem(
    val name: String,
    val relativePath: String,
    val workspaceRelativePath: String,
    val bucket: String,
    val type: String,
    val ratio: String,
    val project: String
)

/**
 * TAB GALERI — terisolasi per Workspace.
 * Hasil Jadi vs Bahan Mentah, filter jenis/project/rasio, 0 file sampah internal.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GaleriScreen(
    fixedWorkspace: String? = null,
    embedded: Boolean = false,
    initialProject: String = "",
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()

    var workspaces by remember { mutableStateOf<List<String>>(emptyList()) }
    var workspace by remember { mutableStateOf(fixedWorkspace.orEmpty()) }
    var kind by remember { mutableStateOf("hasil_jadi") }
    var typeFilter by remember { mutableStateOf("") }
    var projectFilter by remember { mutableStateOf("") }
    var ratioFilter by remember { mutableStateOf("") }
    var items = remember { mutableStateListOf<GalleryItem>() }
    var projects by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var showWorkspacePicker by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<GalleryItem?>(null) }
    var confirmDelete by remember { mutableStateOf<GalleryItem?>(null) }

    fun loadWorkspaces() {
        val fixed = fixedWorkspace
        if (fixed != null) {
            workspaces = listOf(fixed)
            workspace = fixed
            return
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) { StudioApi.getJson("/workspaces") }
            val arr = res.optJSONArray("workspaces")
            val names = mutableListOf<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val n = arr.optJSONObject(i)?.optString("name") ?: ""
                    if (n.isNotBlank()) names.add(n)
                }
            }
            workspaces = names
            if (workspace.isBlank() && names.isNotEmpty()) workspace = names.first()
        }
    }

    fun loadProjects() {
        if (workspace.isBlank()) return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                StudioApi.getJson(StudioApi.url("/api/workspace/projects", "workspace" to workspace))
            }
            val arr = res.optJSONArray("projects") ?: JSONArray()
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val n = arr.optJSONObject(i)?.optString("name") ?: ""
                if (n.isNotBlank()) list.add(n)
            }
            projects = list
        }
    }

    fun loadItems() {
        if (workspace.isBlank()) return
        scope.launch {
            loading = true
            var path = StudioApi.url(
                "/api/workspace/gallery",
                "workspace" to workspace,
                "kind" to kind
            )
            if (typeFilter.isNotBlank()) path += "&type=${StudioApi.enc(typeFilter)}"
            if (projectFilter.isNotBlank()) path += "&project=${StudioApi.enc(projectFilter)}"
            if (ratioFilter.isNotBlank()) path += "&ratio=${StudioApi.enc(ratioFilter)}"
            val res = withContext(Dispatchers.IO) { StudioApi.getJson(path, 40000) }
            val arr = res.optJSONArray("items") ?: JSONArray()
            val list = mutableListOf<GalleryItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val rel = o.optString("relative_path")
                if (rel.isBlank()) continue
                list.add(
                    GalleryItem(
                        name = o.optString("name"),
                        relativePath = o.optString("path"),
                        workspaceRelativePath = "workspaces/$workspace/$rel",
                        bucket = o.optString("bucket"),
                        type = o.optString("type", "file"),
                        ratio = o.optString("ratio"),
                        project = o.optString("project")
                    )
                )
            }
            items.clear()
            items.addAll(list)
            note = if (arr.length() == 0) "" else "${arr.length()} media"
            loading = false
        }
    }

    LaunchedEffect(Unit) { loadWorkspaces() }
    LaunchedEffect(fixedWorkspace) {
        if (!fixedWorkspace.isNullOrBlank()) workspace = fixedWorkspace
    }
    LaunchedEffect(workspace) {
        projectFilter = initialProject
        loadProjects()
        loadItems()
    }
    LaunchedEffect(kind, typeFilter, projectFilter, ratioFilter) { loadItems() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
            .then(if (embedded) Modifier else Modifier.statusBarsPadding())
    ) {
        if (!embedded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Galeri",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                    Text(
                        text = if (workspace.isBlank()) "Pilih Workspace" else "Workspace: $workspace",
                        fontSize = 11.sp,
                        color = TextMuted
                    )
                }
                Box(
                    modifier = Modifier
                        .background(StudioSurface, RoundedCornerShape(StudioRadiusSmall))
                        .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadiusSmall))
                        .clickable { showWorkspacePicker = true }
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
                            text = workspace.ifBlank { "Pilih" },
                            fontSize = 12.sp,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Hairline()
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LightChip(
                text = "Hasil Jadi",
                selected = kind == "hasil_jadi",
                onClick = { kind = "hasil_jadi" },
                modifier = Modifier.weight(1f)
            )
            LightChip(
                text = "Bahan Mentah",
                selected = kind == "bahan_mentah",
                onClick = { kind = "bahan_mentah" },
                modifier = Modifier.weight(1f)
            )
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                LightChip(text = "Semua jenis", selected = typeFilter.isBlank(), onClick = { typeFilter = "" })
            }
            item { LightChip(text = "Video", selected = typeFilter == "video", onClick = { typeFilter = "video" }) }
            item { LightChip(text = "Gambar", selected = typeFilter == "image", onClick = { typeFilter = "image" }) }
            item { LightChip(text = "Audio", selected = typeFilter == "audio", onClick = { typeFilter = "audio" }) }
            item {
                LightChip(
                    text = if (projectFilter.isBlank()) "Semua Project" else projectFilter,
                    selected = projectFilter.isNotBlank(),
                    onClick = { projectFilter = "" }
                )
            }
            item {
                LightChip(
                    text = if (ratioFilter.isBlank()) "Semua rasio" else ratioFilter,
                    selected = ratioFilter.isNotBlank(),
                    onClick = { ratioFilter = "" }
                )
            }
        }

        if (projects.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(projects.size) { idx ->
                    val p = projects[idx]
                    LightChip(
                        text = p,
                        selected = projectFilter == p,
                        onClick = {
                            projectFilter = if (projectFilter == p) "" else p
                        }
                    )
                }
            }
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("16:9", "9:16", "1:1", "4:5").forEach { r ->
                item {
                    LightChip(
                        text = r,
                        selected = ratioFilter == r,
                        onClick = {
                            ratioFilter = if (ratioFilter == r) "" else r
                        }
                    )
                }
            }
        }
        Hairline()

        if (items.isEmpty()) {
            Box(modifier = Modifier.weight(1f)) {
                EmptyState(
                    title = if (loading) "Memuat galeri…" else "Belum ada media",
                    subtitle = if (workspace.isBlank()) {
                        "Buat Workspace dulu di Beranda."
                    } else {
                        "Hasil produksi Workspace ini akan muncul otomatis di sini."
                    }
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items.size) { index ->
                    val item = items[index]
                    GalleryCell(item = item, onOpen = { preview = item })
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            if (note.isNotBlank()) {
                Text(text = note, fontSize = 10.sp, color = TextMuted)
            }
        }
    }

    if (showWorkspacePicker) {
        ModalBottomSheet(
            onDismissRequest = { showWorkspacePicker = false },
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
                workspaces.forEach { ws ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                workspace = ws
                                showWorkspacePicker = false
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = ws,
                            fontSize = 13.sp,
                            color = TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        if (ws == workspace) {
                            Text(text = "Aktif", fontSize = 11.sp, color = TextSecondary)
                        }
                    }
                    Hairline()
                }
                if (workspaces.isEmpty()) {
                    EmptyState(title = "Belum ada Workspace", subtitle = "Buat lewat Beranda.")
                }
            }
        }
    }

    preview?.let { item ->
        GalleryPreview(
            item = item,
            onDismiss = { preview = null },
            onDelete = {
                preview = null
                confirmDelete = item
            }
        )
    }

    confirmDelete?.let { item ->
        Dialog(
            onDismissRequest = { confirmDelete = null },
            properties = DialogProperties(usePlatformDefaultWidth = true)
        ) {
            Column(
                modifier = Modifier
                    .background(StudioBg, RoundedCornerShape(StudioRadius))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(text = "Hapus media ini?", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text(text = item.name, fontSize = 12.sp, color = TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatButton(text = "Hapus", onClick = {
                        confirmDelete = null
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                StudioApi.postJson(
                                    "/api/media/delete",
                                    JSONObject().put(
                                        "paths",
                                        JSONArray().put(item.workspaceRelativePath)
                                    ),
                                    30000
                                )
                            }
                            val deletedCount = res.optJSONArray("deleted")?.length() ?: 0
                            val ok = res.optBoolean("ok") || deletedCount > 0
                            note = if (ok) "Media dihapus." else {
                                res.optString("error").ifBlank { "Gagal menghapus media." }
                            }
                            loadItems()
                        }
                    })
                    FlatButton(text = "Batal", primary = false, onClick = { confirmDelete = null })
                }
            }
        }
    }
}

@Composable
private fun GalleryCell(item: GalleryItem, onOpen: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StudioSurface, RoundedCornerShape(StudioRadius))
            .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
            .clickable { onOpen() }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.35f)
                .clip(RoundedCornerShape(topStart = StudioRadius, topEnd = StudioRadius))
                .background(StudioSurfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            when (item.type) {
                "image" -> AsyncImage(
                    model = StudioApi.mediaUrl(item.workspaceRelativePath, thumb = true),
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                "video" -> {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(26.dp)
                    )
                    AsyncImage(
                        model = StudioApi.mediaUrl(item.workspaceRelativePath, thumb = true),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                "audio" -> Text(text = "AUDIO", fontSize = 10.sp, color = TextMuted)
                else -> Text(text = "FILE", fontSize = 10.sp, color = TextMuted)
            }
        }
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)) {
            Text(
                text = item.name,
                fontSize = 11.sp,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = listOfNotNull(
                    item.project.takeIf { it.isNotBlank() },
                    item.ratio.takeIf { it.isNotBlank() }
                ).joinToString(" · ").ifBlank { item.type },
                fontSize = 10.sp,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun GalleryPreview(
    item: GalleryItem,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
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
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = item.name,
                    fontSize = 13.sp,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clickable { onDelete() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Hapus",
                        tint = TextSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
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
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF111318)),
                contentAlignment = Alignment.Center
            ) {
                when (item.type) {
                    "image" -> AsyncImage(
                        model = StudioApi.mediaUrl(item.workspaceRelativePath, thumb = false),
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                    "video" -> AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoPath(StudioApi.mediaUrl(item.workspaceRelativePath, thumb = false))
                                setOnPreparedListener { it.isLooping = false; start() }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(280.dp)
                    )
                    else -> Text(
                        text = "Pratinjau tidak tersedia untuk tipe ini",
                        fontSize = 12.sp,
                        color = Color(0xFFE2E5EB)
                    )
                }
            }
        }
    }
}
