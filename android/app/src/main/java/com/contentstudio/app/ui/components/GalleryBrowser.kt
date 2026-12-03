package com.contentstudio.app.ui.components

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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.contentstudio.app.runtime.GalleryAlbum
import com.contentstudio.app.runtime.GalleryDeleteChoice
import com.contentstudio.app.runtime.GalleryItem
import com.contentstudio.app.runtime.GalleryPaging
import com.contentstudio.app.runtime.GalleryPaths
import com.contentstudio.app.runtime.MediaExporter
import com.contentstudio.app.runtime.StudioApi
import com.contentstudio.app.runtime.WorkspaceStore
import com.contentstudio.app.ui.screens.BlockLabel
import com.contentstudio.app.ui.screens.EmptyState
import com.contentstudio.app.ui.screens.FlatButton
import com.contentstudio.app.ui.screens.Hairline
import com.contentstudio.app.ui.screens.LightCard
import com.contentstudio.app.ui.screens.LightChip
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

/** 3 tingkat galeri: Umum, Workspace, Media Project. */
enum class GalleryLevel { GLOBAL, WORKSPACE, PROJECT }

/**
 * Galeri 3 tingkat dengan Album, paginasi 24 item, reuse bahan tanpa duplikasi
 * file, dan proteksi hapus (detach vs delete_permanent).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryBrowser(
    level: GalleryLevel,
    workspace: String = "",
    project: String = "",
    initialProject: String = "",
    embedded: Boolean = false,
    pickMode: Boolean = false,
    onPick: ((GalleryItem) -> Unit)? = null,
    onReused: ((workspace: String, project: String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val workspaces by WorkspaceStore.workspaces.collectAsState()

    val items = remember { mutableStateListOf<GalleryItem>() }
    var albums by remember { mutableStateOf<List<GalleryAlbum>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    var offset by remember { mutableStateOf(0) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }

    var album by remember { mutableStateOf("") }
    var typeFilter by remember { mutableStateOf("") }
    var ratioFilter by remember { mutableStateOf("") }
    var projectFilter by remember { mutableStateOf(initialProject) }

    var preview by remember { mutableStateOf<GalleryItem?>(null) }
    var actionItem by remember { mutableStateOf<GalleryItem?>(null) }
    var reuseItem by remember { mutableStateOf<GalleryItem?>(null) }
    var reuseWorkspace by remember { mutableStateOf("") }
    var reuseProjects by remember { mutableStateOf<List<String>>(emptyList()) }
    var reuseProject by remember { mutableStateOf("") }
    var reuseNote by remember { mutableStateOf("") }
    var deleteItem by remember { mutableStateOf<GalleryItem?>(null) }
    var deleteRefs by remember { mutableStateOf<List<String>>(emptyList()) }
    var deleteBusy by remember { mutableStateOf(false) }

    fun listUrl(off: Int): String = when (level) {
        GalleryLevel.GLOBAL -> StudioApi.url(
            "/api/gallery/global",
            "album" to album,
            "kind" to "all",
            "type" to typeFilter,
            "ratio" to ratioFilter,
            "offset" to off.toString(),
            "limit" to GalleryPaging.PAGE_SIZE.toString()
        )
        GalleryLevel.WORKSPACE -> StudioApi.url(
            "/api/workspace/gallery",
            "workspace" to workspace,
            "album" to album,
            "kind" to "all",
            "project" to projectFilter,
            "type" to typeFilter,
            "ratio" to ratioFilter,
            "offset" to off.toString(),
            "limit" to GalleryPaging.PAGE_SIZE.toString()
        )
        GalleryLevel.PROJECT -> StudioApi.url(
            "/api/workspace/project/media",
            "workspace" to workspace,
            "project" to project
        )
    }

    fun load(reset: Boolean) {
        if (!reset && (loading || loadingMore || !hasMore)) return
        scope.launch {
            if (reset) {
                loading = true
                note = ""
            } else {
                loadingMore = true
            }
            val start = if (reset) 0 else offset
            val res = withContext(Dispatchers.IO) {
                runCatching { StudioApi.getJson(listUrl(start), 40000) }.getOrNull()
            }
            val page = GalleryPaging.parsePage(res)
            if (reset) {
                albums = page.albums
                items.clear()
                offset = 0
            }
            val fresh = page.items.filter { candidate -> items.none { it.path == candidate.path } }
            items.addAll(fresh)
            total = page.total
            offset = page.offset + page.items.size
            hasMore = page.hasMore && page.items.isNotEmpty() && level != GalleryLevel.PROJECT
            if (res == null) {
                note = "Gagal memuat galeri. Periksa Blok Runtime di Pengaturan."
            }
            loading = false
            loadingMore = false
        }
    }

    LaunchedEffect(album, typeFilter, ratioFilter, projectFilter, workspace, project) {
        load(true)
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= items.size - 4 && hasMore && !loading && !loadingMore && items.isNotEmpty()
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) load(false)
    }

    fun requestDelete(item: GalleryItem) {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    StudioApi.getJson(
                        StudioApi.url(
                            "/api/gallery/references",
                            "path" to item.path
                        ),
                        30000
                    )
                }.getOrNull()
            }
            val arr = res?.optJSONArray("referenced_by") ?: JSONArray()
            val refs = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ws = o.optString("workspace")
                val pj = o.optString("project")
                if (!(ws == workspace && pj == project)) {
                    refs.add(listOf(ws, pj).filter { it.isNotBlank() }.joinToString(" / "))
                }
            }
            deleteRefs = refs
            deleteItem = item
        }
    }

    fun performDelete(item: GalleryItem, choice: GalleryDeleteChoice) {
        scope.launch {
            deleteBusy = true
            val body = JSONObject()
                .put("paths", JSONArray().put(item.path))
                .put("workspace", workspace)
                .put("project", project)
                .put("mode", GalleryPaging.deleteModeFor(choice))
            val res = withContext(Dispatchers.IO) {
                StudioApi.deleteJson("/api/gallery/media", body, 40000)
            }
            val result = GalleryPaging.parseDeleteResult(res)
            deleteBusy = false
            deleteItem = null
            note = when {
                result.blocked -> "${item.name}: masih dipakai di ${result.referencedBy.size} Project lain."
                result.deleted.isNotEmpty() -> "Media dihapus permanen."
                choice == GalleryDeleteChoice.DETACH -> "Bahan dilepas dari Project ini."
                else -> "Tidak ada perubahan pada media."
            }
            load(true)
        }
    }

    fun openReuse(item: GalleryItem) {
        reuseItem = item
        reuseNote = ""
        reuseWorkspace = workspace.ifBlank { WorkspaceStore.activeOrFirst().orEmpty() }
        reuseProject = ""
        reuseProjects = emptyList()
    }

    LaunchedEffect(reuseWorkspace) {
        if (reuseWorkspace.isBlank()) {
            reuseProjects = emptyList()
            return@LaunchedEffect
        }
        val res = withContext(Dispatchers.IO) {
            runCatching {
                StudioApi.getJson(
                    StudioApi.url("/api/workspace/projects", "workspace" to reuseWorkspace)
                )
            }.getOrNull()
        }
        val arr = res?.optJSONArray("projects") ?: JSONArray()
        val names = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val name = arr.optJSONObject(i)?.optString("name").orEmpty()
            if (name.isNotBlank()) names.add(name)
        }
        reuseProjects = names
        if (reuseProject !in names) reuseProject = names.firstOrNull().orEmpty()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
            .then(if (embedded) Modifier else Modifier.statusBarsPadding())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when (level) {
                        GalleryLevel.GLOBAL -> "Galeri Umum"
                        GalleryLevel.WORKSPACE -> "Galeri Workspace"
                        GalleryLevel.PROJECT -> "Media Project"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Text(
                    text = when (level) {
                        GalleryLevel.GLOBAL -> "Lintas semua Workspace · $total media"
                        GalleryLevel.WORKSPACE -> "$workspace · $total media"
                        GalleryLevel.PROJECT -> "$project · $total media & bahan"
                    },
                    fontSize = 11.sp,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (pickMode) "Pilih" else "Muat Ulang",
                fontSize = 11.sp,
                color = TextSecondary,
                modifier = Modifier.clickable { load(true) }
            )
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                LightChip(
                    text = "Semua (${albums.sumOf { it.count }})",
                    selected = album.isBlank(),
                    onClick = { album = "" }
                )
            }
            items(albums.size) { index ->
                val a = albums[index]
                LightChip(
                    text = "${a.title} (${a.count})",
                    selected = album == a.id,
                    onClick = { album = if (album == a.id) "" else a.id }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "" to "Semua",
                "video" to "Video",
                "image" to "Gambar",
                "audio" to "Audio"
            ).forEach { pair ->
                LightChip(
                    text = pair.second,
                    selected = typeFilter == pair.first,
                    onClick = { typeFilter = pair.first },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("16:9", "9:16", "1:1", "4:5").forEach { r ->
                LightChip(
                    text = r,
                    selected = ratioFilter == r,
                    onClick = { ratioFilter = if (ratioFilter == r) "" else r }
                )
            }
        }

        if (note.isNotBlank()) {
            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text(text = note, fontSize = 11.sp, color = TextMuted, lineHeight = 16.sp)
            }
        }
        Hairline()

        if (items.isEmpty()) {
            Box(modifier = Modifier.weight(1f)) {
                EmptyState(
                    title = if (loading) "Memuat media…" else "Belum ada media",
                    subtitle = when (level) {
                        GalleryLevel.GLOBAL -> "Hasil produksi semua Workspace akan muncul di sini."
                        GalleryLevel.WORKSPACE -> "Media Workspace ini akan muncul otomatis."
                        GalleryLevel.PROJECT -> "Project ini belum punya media atau bahan yang ditempel."
                    }
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items.size) { index ->
                    val item = items[index]
                    GalleryCell(
                        item = item,
                        onClick = {
                            if (pickMode && onPick != null) onPick(item) else preview = item
                        },
                        onMenu = { actionItem = item }
                    )
                }
                if (loadingMore) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "Memuat…", fontSize = 11.sp, color = TextMuted)
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text(
                text = if (total > items.size) "${items.size} dari $total media" else "",
                fontSize = 10.sp,
                color = TextMuted
            )
        }
    }

    actionItem?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { actionItem = null },
            containerColor = StudioBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                Text(
                    text = item.name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
                GalleryActionRow(if (item.type == "video") "Putar" else "Pratinjau") {
                    actionItem = null
                    preview = item
                }
                Hairline()
                if (pickMode && onPick != null) {
                    GalleryActionRow("Tempelkan ke Project") {
                        actionItem = null
                        onPick(item)
                    }
                } else {
                    GalleryActionRow("Pakai di Project") {
                        actionItem = null
                        openReuse(item)
                    }
                }
                Hairline()
                GalleryActionRow("Simpan ke Galeri HP") {
                    actionItem = null
                    scope.launch {
                        val name = item.name.ifBlank { "contentstudio_media" }
                        val mime = when (item.type) {
                            "video" -> "video/mp4"
                            "audio" -> "audio/mpeg"
                            else -> "image/jpeg"
                        }
                        val msg = withContext(Dispatchers.IO) {
                            MediaExporter.save(
                                context,
                                GalleryPaths.toRuntimePath(item.path),
                                name,
                                mime,
                                item.type == "video"
                            )
                        }
                        note = msg
                    }
                }
                Hairline()
                GalleryActionRow("Hapus") {
                    actionItem = null
                    requestDelete(item)
                }
            }
        }
    }

    reuseItem?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { reuseItem = null },
            containerColor = StudioBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BlockLabel("Pakai di Project")
                Text(
                    text = "${item.name} — referensi bahan tanpa menyalin file.",
                    fontSize = 12.sp,
                    color = TextSecondary,
                    lineHeight = 17.sp
                )
                Text(text = "Workspace tujuan", fontSize = 11.sp, color = TextMuted)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(workspaces.size) { index ->
                        val ws = workspaces[index]
                        LightChip(
                            text = ws,
                            selected = reuseWorkspace == ws,
                            onClick = { reuseWorkspace = ws }
                        )
                    }
                }
                Text(text = "Project tujuan", fontSize = 11.sp, color = TextMuted)
                if (reuseProjects.isEmpty()) {
                    Text(
                        text = "Workspace ini belum punya Project.",
                        fontSize = 11.sp,
                        color = TextMuted
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(reuseProjects.size) { index ->
                            val pj = reuseProjects[index]
                            LightChip(
                                text = pj,
                                selected = reuseProject == pj,
                                onClick = { reuseProject = pj }
                            )
                        }
                    }
                }
                if (reuseNote.isNotBlank()) {
                    Text(text = reuseNote, fontSize = 11.sp, color = TextMuted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatButton(
                        text = "Tempelkan",
                        enabled = reuseProject.isNotBlank() && !reuseWorkspace.isBlank(),
                        onClick = {
                            val targetWs = reuseWorkspace
                            val targetProject = reuseProject
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    StudioApi.postJson(
                                        "/api/gallery/reuse",
                                        JSONObject()
                                            .put("source_path", item.path)
                                            .put("target_workspace", targetWs)
                                            .put("target_project", targetProject),
                                        40000
                                    )
                                }
                                if (res.optString("status") == "ok") {
                                    reuseNote = res.optString("message")
                                        .ifBlank { "Bahan ditempelkan ke Project." }
                                    note = "Bahan dipakai di $targetProject (tanpa duplikasi file)."
                                    onReused?.invoke(targetWs, targetProject)
                                    load(true)
                                } else {
                                    reuseNote = res.optString("message")
                                        .ifBlank { res.optString("error").ifBlank { "Gagal memakai bahan." } }
                                }
                            }
                        }
                    )
                    FlatButton(text = "Tutup", primary = false, onClick = { reuseItem = null })
                }
            }
        }
    }

    deleteItem?.let { item ->
        Dialog(
            onDismissRequest = { if (!deleteBusy) deleteItem = null },
            properties = DialogProperties(usePlatformDefaultWidth = true)
        ) {
            Column(
                modifier = Modifier
                    .background(StudioBg, RoundedCornerShape(StudioRadius))
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Hapus Media",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Text(
                    text = if (deleteRefs.isEmpty()) {
                        "Hapus '${item.name}' secara permanen?"
                    } else {
                        GalleryPaging.deletePrompt(deleteRefs.size)
                    },
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = TextSecondary
                )
                if (deleteRefs.isNotEmpty()) {
                    Text(
                        text = deleteRefs.take(4).joinToString(" · "),
                        fontSize = 10.sp,
                        color = TextMuted,
                        lineHeight = 14.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (deleteRefs.isNotEmpty()) {
                        FlatButton(
                            text = "Lepas dari Project ini",
                            primary = false,
                            enabled = !deleteBusy,
                            onClick = { performDelete(item, GalleryDeleteChoice.DETACH) }
                        )
                    }
                    FlatButton(
                        text = "Hapus Permanen",
                        enabled = !deleteBusy,
                        onClick = { performDelete(item, GalleryDeleteChoice.DELETE_PERMANENT) }
                    )
                    FlatButton(
                        text = "Batal",
                        primary = false,
                        enabled = !deleteBusy,
                        onClick = { deleteItem = null }
                    )
                }
            }
        }
    }

    preview?.let { item ->
        GalleryPreviewDialog(item = item, onDismiss = { preview = null })
    }
}

@Composable
private fun GalleryActionRow(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        fontSize = 13.sp,
        color = TextPrimary,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp)
    )
}

@Composable
private fun GalleryCell(
    item: GalleryItem,
    onClick: () -> Unit,
    onMenu: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StudioSurface, RoundedCornerShape(StudioRadius))
            .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
            .clickable { onClick() }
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
                "image", "video" -> {
                    AsyncImage(
                        model = StudioApi.mediaUrl(GalleryPaths.toRuntimePath(item.path), thumb = true),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (item.type == "video") {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = TextPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                "audio" -> Text(text = "AUDIO", fontSize = 10.sp, color = TextMuted)
                else -> Text(text = "FILE", fontSize = 10.sp, color = TextMuted)
            }
        }
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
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
                        item.workspace.takeIf { it.isNotBlank() },
                        item.ratio.takeIf { it.isNotBlank() }
                    ).joinToString(" · ").ifBlank {
                        if (item.referenced) "Referensi bahan" else item.type
                    },
                    fontSize = 10.sp,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "⋯",
                fontSize = 14.sp,
                color = TextMuted,
                modifier = Modifier
                    .clickable { onMenu() }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun GalleryPreviewDialog(item: GalleryItem, onDismiss: () -> Unit) {
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            try { videoView?.stopPlayback() } catch (_: Exception) {}
            videoView = null
        }
    }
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
                        model = StudioApi.mediaUrl(GalleryPaths.toRuntimePath(item.path), thumb = false),
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                    "video" -> AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoPath(StudioApi.mediaUrl(GalleryPaths.toRuntimePath(item.path), thumb = false))
                                setOnPreparedListener {
                                    it.isLooping = false
                                    start()
                                }
                            }.also { videoView = it }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                    )
                    else -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.name,
                            fontSize = 12.sp,
                            color = Color(0xFFE2E5EB)
                        )
                        Text(
                            text = "Pratinjau tidak tersedia untuk tipe ini",
                            fontSize = 11.sp,
                            color = Color(0xFF9AA0AC)
                        )
                    }
                }
            }
        }
    }
}
