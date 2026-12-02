package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.contentstudio.app.runtime.GalleryFile
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.runtime.StudioWorkspace
import com.contentstudio.app.runtime.WorkspaceProject
import com.contentstudio.app.ui.components.StudioFilterChip
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

private val GALLERY_FILTERS = listOf(
    "final" to "Hasil Jadi",
    "raw" to "Bahan Mentah",
    "per_project" to "Per Project",
)

/**
 * Layar satu Workspace: Tab `Project` (daftar project nyata + buat project baru)
 * dan Tab `Galeri` yang hanya berisi file milik workspace ini.
 */
@Composable
fun WorkspaceScreen(
    workspace: StudioWorkspace?,
    workspaceId: String,
    onBack: () -> Unit,
    onOpenProjectChat: (workspace: String, projectId: String, title: String) -> Unit = { _, _, _ -> },
    onOpenFile: (workspace: String, path: String, fullPath: String, isVideo: Boolean) -> Unit =
        { _, _, _, _ -> },
    onCreateProject: (workspace: String, title: String, aspectRatio: String) -> Map<String, Any?> =
        { ws, title, ratio ->
            val body = StudioProjectsRepository.createWorkspaceProject(ws, title, ratio)
            mapOf(
                "status" to body.optString("status"),
                "error" to body.optString("error"),
                "id" to (body.optJSONObject("project")?.optString("id") ?: ""),
            )
        },
    loadGallery: (workspace: String, kind: String) -> List<GalleryFile> =
        { ws, kind -> StudioProjectsRepository.workspaceGallery(ws, kind) },
    deleteGalleryFile: (workspace: String, path: String) -> Boolean = { ws, path ->
        StudioProjectsRepository.deleteGalleryFile(ws, path).optString("status") == "ok"
    },
) {
    var tab by remember { mutableIntStateOf(0) }
    var galleryFilter by remember { mutableStateOf("final") }
    var galleryItems by remember { mutableStateOf<List<GalleryFile>>(emptyList()) }
    var galleryTick by remember { mutableIntStateOf(0) }
    var galleryError by remember { mutableStateOf("") }
    var showNewProject by remember { mutableStateOf(false) }
    var newProjectTitle by remember { mutableStateOf("") }
    var newProjectError by remember { mutableStateOf("") }
    var creatingProject by remember { mutableStateOf(false) }

    val effectiveId = workspace?.id ?: workspaceId
    val projects = workspace?.projects.orEmpty()
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(effectiveId, galleryFilter, galleryTick) {
        if (effectiveId.isBlank()) return@LaunchedEffect
        val kind = if (galleryFilter == "per_project") "all" else galleryFilter
        galleryError = ""
        galleryItems = withContext(Dispatchers.IO) {
            try {
                loadGallery(effectiveId, kind)
            } catch (e: Exception) {
                galleryError = e.message ?: "Gagal membaca galeri workspace"
                emptyList()
            }
        }
    }

    fun openCreateProject() {
        newProjectTitle = ""
        newProjectError = ""
        showNewProject = true
    }

    Scaffold(containerColor = DS.BgCanvas) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .background(DS.BgCanvas),
        ) {
            StudioTopBar(
                title = workspace?.name?.takeIf { it.isNotBlank() } ?: "Workspace",
                subtitle = listOfNotNull(
                    workspace?.niche?.takeIf { it.isNotBlank() },
                    "${projects.size} project",
                    "${projects.sumOf { it.finalCount }} hasil",
                ).joinToString(" · "),
                onBack = onBack,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DS.BgSurface),
                horizontalArrangement = Arrangement.spacedBy(DS.Space4),
            ) {
                WorkspaceTab(
                    label = "Project",
                    selected = tab == 0,
                    tag = "ws_tab_projects",
                    modifier = Modifier.weight(1f),
                    onClick = { tab = 0 },
                )
                WorkspaceTab(
                    label = "Galeri",
                    selected = tab == 1,
                    tag = "ws_tab_gallery",
                    modifier = Modifier.weight(1f),
                    onClick = { tab = 1 },
                )
            }
            StudioRowDivider()

            if (tab == 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = DS.TouchTarget)
                        .testTag("ws_new_project")
                        .clickable { openCreateProject() }
                        .padding(horizontal = DS.Space16, vertical = DS.Space10),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(text = "+ Project Baru", style = DS.TypeHeader, color = DS.TextPrimary)
                    Text(
                        text = workspace?.niche?.takeIf { it.isNotBlank() } ?: "Di workspace ini",
                        style = DS.TypeMeta,
                        color = DS.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StudioRowDivider()

                if (projects.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        StudioEmptyState(
                            text = "Workspace ini belum punya project. Buat project baru untuk mulai " +
                                "produksi nyata; setiap project punya ruang chat sendiri.",
                            actionLabel = "Buat Project",
                            onAction = { openCreateProject() },
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        items(projects, key = { it.id }) { project ->
                            WorkspaceProjectRow(project) {
                                onOpenProjectChat(effectiveId, project.id, project.title)
                            }
                            StudioRowDivider()
                        }
                    }
                }
            } else {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = DS.Space16, vertical = DS.Space8),
                    horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                ) {
                    items(GALLERY_FILTERS, key = { it.first }) { (key, label) ->
                        StudioFilterChip(
                            label = label,
                            selected = galleryFilter == key,
                            onClick = { galleryFilter = key },
                        )
                    }
                }
                StudioRowDivider()

                val visible = remember(galleryItems, galleryFilter) {
                    if (galleryFilter == "per_project") galleryItems else
                        galleryItems.filter { it.kind == galleryFilter || it.kind.startsWith("legacy") }
                }

                if (visible.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        StudioEmptyState(
                            text = if (galleryFilter == "raw") {
                                "Belum ada bahan mentah di workspace ini."
                            } else {
                                "Belum ada hasil jadi di folder final workspace ini."
                            },
                            actionLabel = "Muat Ulang",
                            onAction = { galleryTick += 1 },
                        )
                    }
                } else {
                    val rows = remember(visible, projects) { buildGalleryRows(visible, projects) }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = DS.Space16),
                    ) {
                        items(rows, key = { it.key }) { row ->
                            if (row.file == null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(DS.BgElevated)
                                        .padding(horizontal = DS.Space16, vertical = DS.Space8),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = row.title,
                                        style = DS.TypeMeta,
                                        color = DS.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    StudioTextAction(
                                        text = "Buka project",
                                        onClick = {
                                            onOpenProjectChat(effectiveId, row.projectId, row.title)
                                        },
                                    )
                                }
                            } else {
                                val file = row.file
                                WorkspaceGalleryRow(
                                    file = file,
                                    projectTitle = row.title,
                                    onOpen = {
                                        onOpenFile(
                                            effectiveId,
                                            file.name,
                                            file.path,
                                            isVideoByName(file.name),
                                        )
                                    },
                                    onOpenProject = {
                                        onOpenProjectChat(effectiveId, file.project, row.title)
                                    },
                                    onDelete = {
                                        uiScope.launch {
                                            val ok = withContext(Dispatchers.IO) {
                                                deleteGalleryFile(effectiveId, file.path)
                                            }
                                            if (ok) {
                                                galleryItems =
                                                    galleryItems.filterNot { it.path == file.path }
                                            } else {
                                                galleryError = "File gagal dihapus."
                                            }
                                        }
                                    },
                                )
                                StudioRowDivider()
                            }
                        }
                    }
                }
                if (galleryError.isNotBlank()) {
                    Text(
                        text = galleryError,
                        style = DS.TypeMeta,
                        color = DS.AccentDanger,
                        modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space6),
                    )
                }
            }
        }
    }

    if (showNewProject) {
        StudioSheet(onDismiss = { showNewProject = false }) {
            StudioSheetTitle(
                title = "Project baru",
                subtitle = "Project hidup di dalam workspace ini dan punya ruang chat terisolasi sendiri.",
            )
            BasicTextField(
                value = newProjectTitle,
                onValueChange = { newProjectTitle = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ws_new_project_title")
                    .clip(DS.ShapeInner)
                    .background(DS.BgCanvas)
                    .border(1.dp, DS.DividerSubtle, DS.ShapeInner)
                    .padding(DS.Space12),
                textStyle = DS.TypeBody.copy(color = DS.TextPrimary),
                cursorBrush = SolidColor(DS.Accent),
                singleLine = true,
                decorationBox = { inner ->
                    Box {
                        if (newProjectTitle.isEmpty()) {
                            Text("Judul project", style = DS.TypeBody, color = DS.TextMuted)
                        }
                        inner()
                    }
                },
            )
            if (newProjectError.isNotBlank()) {
                Text(text = newProjectError, style = DS.TypeMeta, color = DS.AccentDanger)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DS.TouchTarget)
                    .testTag("ws_create_project_confirm")
                    .clip(DS.ShapeButton)
                    .background(if (creatingProject) DS.BgElevated else DS.Accent)
                    .clickable(enabled = !creatingProject) {
                        val title = newProjectTitle.trim()
                        if (title.isEmpty()) {
                            newProjectError = "Judul project belum diisi."
                            return@clickable
                        }
                        creatingProject = true
                        newProjectError = ""
                        uiScope.launch {
                            val result = withContext(Dispatchers.IO) {
                                try {
                                    onCreateProject(
                                        effectiveId,
                                        title,
                                        workspace?.aspectRatio?.takeIf { it.isNotBlank() } ?: "9:16",
                                    )
                                } catch (e: Exception) {
                                    mapOf("status" to "error", "error" to (e.message ?: "Gagal"))
                                }
                            }
                            creatingProject = false
                            if (result["status"] == "ok") {
                                val newId = result["id"]?.toString().orEmpty()
                                withContext(Dispatchers.IO) { StudioProjectsRepository.refreshWorkspaces() }
                                showNewProject = false
                                if (newId.isNotBlank()) onOpenProjectChat(effectiveId, newId, title)
                            } else {
                                newProjectError = result["error"]?.toString()
                                    ?.takeIf { it.isNotBlank() } ?: "Project gagal dibuat"
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (creatingProject) "Membuat..." else "Buat project",
                    style = DS.TypeBody,
                    color = if (creatingProject) DS.TextMuted else DS.TextOnLight,
                )
            }
        }
    }
}

@Composable
private fun WorkspaceTab(
    label: String,
    selected: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .testTag(tag)
            .height(DS.TouchTarget)
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space16),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = DS.TypeHeader,
            color = if (selected) DS.TextPrimary else DS.TextMuted,
        )
        Box(
            modifier = Modifier
                .padding(top = DS.Space4)
                .height(DS.TabIndicatorHeight)
                .fillMaxWidth()
                .background(if (selected) DS.Accent else DS.BgSurface),
        )
    }
}

@Composable
private fun WorkspaceProjectRow(
    project: WorkspaceProject,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DS.RowHeight)
            .background(DS.BgSurface)
            .testTag("ws_project_row_${project.id}")
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space16, vertical = DS.Space10),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = project.title,
                style = DS.TypeHeader,
                color = DS.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${project.statusLabel} · ${project.rawCount} bahan · ${project.finalCount} hasil",
                style = DS.TypeMeta,
                color = DS.TextMuted,
                maxLines = 1,
            )
        }
        Text(text = "Chat", style = DS.TypeMeta, color = DS.TextSecondary)
    }
}

private data class GalleryRow(
    val key: String,
    val projectId: String,
    val title: String,
    val file: GalleryFile?,
)

private fun buildGalleryRows(
    files: List<GalleryFile>,
    projects: List<WorkspaceProject>,
): List<GalleryRow> {
    val rows = mutableListOf<GalleryRow>()
    files.groupBy { it.project }.forEach { (projectId, projectFiles) ->
        val title = projectFiles.firstOrNull()?.projectTitle?.takeIf { it.isNotBlank() }
            ?: projects.firstOrNull { it.id == projectId }?.title
            ?: projectId
        rows.add(GalleryRow(key = "header_$projectId", projectId = projectId, title = title, file = null))
        projectFiles.forEach { file ->
            rows.add(
                GalleryRow(
                    key = "file_${file.path}",
                    projectId = projectId,
                    title = title,
                    file = file,
                ),
            )
        }
    }
    return rows
}

private fun isVideoByName(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".webm") ||
        lower.endsWith(".mkv") || lower.endsWith(".m4v")
}

@Composable
private fun WorkspaceGalleryRow(
    file: GalleryFile,
    projectTitle: String,
    onOpen: () -> Unit,
    onOpenProject: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DS.BgSurface)
            .padding(horizontal = DS.Space16, vertical = DS.Space8),
        verticalArrangement = Arrangement.spacedBy(DS.Space4),
    ) {
        Text(
            text = file.name,
            style = DS.TypeBodySmall,
            color = DS.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (projectTitle.isNotBlank() && file.kind != "final") {
            Text(text = projectTitle, style = DS.TypeMeta, color = DS.TextMuted, maxLines = 1)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(DS.Space8)) {
            StudioTextAction(text = "Buka", onClick = onOpen)
            StudioTextAction(text = "Project", onClick = onOpenProject)
            StudioTextAction(text = "Hapus", onClick = onDelete, tint = DS.AccentDanger)
        }
    }
}
