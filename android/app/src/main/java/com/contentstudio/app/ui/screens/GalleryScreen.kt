package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.contentstudio.app.runtime.GalleryFile
import com.contentstudio.app.runtime.GalleryProjectFolder
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.components.StudioBottomBar
import com.contentstudio.app.ui.components.StudioCover
import com.contentstudio.app.ui.components.StudioFilterChip
import com.contentstudio.app.ui.components.StudioRootTab
import com.contentstudio.app.ui.components.StudioSkeletonGrid
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

/**
 * Galeri global (L9) tingkat 1: kartu folder per Proyek dengan mosaik 2-4
 * thumbnail, jumlah hasil/bahan, dan chip filter niche. Tingkat yang hanya
 * berisi satu cabang dilewati.
 */
@Composable
fun GalleryScreen(
    onSelectTab: (StudioRootTab) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenProject: (String, String) -> Unit,
    onOpenFile: (workspace: String, path: String, fullPath: String, isVideo: Boolean) -> Unit =
        { _, _, _, _ -> },
) {
    val tree by StudioRepository.galleryTree.collectAsState()
    val workspaces by StudioProjectsRepository.workspaces.collectAsState()
    var nicheFilter by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var selectedWorkspace by remember { mutableStateOf("") }
    var workspaceFiles by remember { mutableStateOf<List<GalleryFile>>(emptyList()) }
    var filesLoading by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            StudioRepository.refreshGallery()
            StudioProjectsRepository.refreshWorkspaces()
        }
        loaded = true
    }

    LaunchedEffect(selectedWorkspace) {
        if (selectedWorkspace.isBlank()) {
            workspaceFiles = emptyList()
            return@LaunchedEffect
        }
        filesLoading = true
        workspaceFiles = withContext(Dispatchers.IO) {
            StudioProjectsRepository.workspaceGallery(selectedWorkspace)
        }
        filesLoading = false
    }

    val niches = tree.projects.map { it.niche }.filter { it.isNotBlank() }.distinct()
    val projects = if (nicheFilter.isBlank()) tree.projects else
        tree.projects.filter { it.niche == nicheFilter }

    Scaffold(
        containerColor = DS.BgCanvas,
        bottomBar = {
            StudioBottomBar(selected = StudioRootTab.GALLERY, onSelect = onSelectTab)
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .background(DS.BgCanvas),
        ) {
            StudioTopBar(
                title = "Galeri",
                subtitle = if (tree.projects.isEmpty()) "Belum ada hasil" else
                    "${tree.projects.size} proyek",
                actions = {
                    StudioTextAction(
                        text = "Muat ulang",
                        onClick = {
                            kotlinx.coroutines.MainScope().launchReload()
                        },
                    )
                },
            )

            if (workspaces.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = DS.Space16, vertical = DS.Space8),
                    horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                ) {
                    item {
                        StudioFilterChip(
                            label = "Semua workspace",
                            selected = selectedWorkspace.isBlank(),
                            onClick = { selectedWorkspace = "" },
                        )
                    }
                    items(workspaces, key = { it.id }) { ws ->
                        StudioFilterChip(
                            label = "${ws.name} · ${ws.finalCount}",
                            selected = selectedWorkspace == ws.id,
                            onClick = {
                                selectedWorkspace = if (selectedWorkspace == ws.id) "" else ws.id
                            },
                        )
                    }
                }
            }

            if (niches.isNotEmpty() && selectedWorkspace.isBlank()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = DS.Space16, vertical = DS.Space8),
                    horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                ) {
                    item {
                        StudioFilterChip(
                            label = "Semua",
                            selected = nicheFilter.isBlank(),
                            onClick = { nicheFilter = "" },
                        )
                    }
                    items(niches, key = { it }) { niche ->
                        StudioFilterChip(
                            label = niche,
                            selected = nicheFilter == niche,
                            onClick = { nicheFilter = if (nicheFilter == niche) "" else niche },
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            ) {
                when {
                    !loaded -> StudioSkeletonGrid()
                    selectedWorkspace.isNotBlank() && filesLoading -> StudioSkeletonGrid()
                    selectedWorkspace.isNotBlank() && workspaceFiles.isEmpty() -> StudioEmptyState(
                        text = "Workspace ini belum punya hasil jadi di folder final.",
                        actionLabel = "Buka Beranda",
                        onAction = { onSelectTab(StudioRootTab.PROJECTS) },
                    )
                    selectedWorkspace.isNotBlank() -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(DS.Space16),
                        verticalArrangement = Arrangement.spacedBy(DS.Space8),
                    ) {
                        items(workspaceFiles, key = { it.path }) { file ->
                            GalleryFileRow(file) {
                                onOpenFile(
                                    file.workspace,
                                    file.name,
                                    file.path,
                                    isVideoFile(file.name),
                                )
                            }
                        }
                    }
                    projects.isEmpty() -> StudioEmptyState(
                        text = "Belum ada hasil render atau bahan.",
                        actionLabel = "Buka Beranda",
                        onAction = { onSelectTab(StudioRootTab.PROJECTS) },
                    )
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(DS.Space16),
                        horizontalArrangement = Arrangement.spacedBy(DS.Space12),
                        verticalArrangement = Arrangement.spacedBy(DS.Space12),
                    ) {
                        items(projects, key = { it.projectId }) { project ->
                            GalleryFolderCard(project) { openGalleryProject(project, onOpenProject) }
                        }
                        if (projects.size == 1) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = "Ketuk folder untuk melihat hasil.",
                                    style = DS.TypeMeta,
                                    color = DS.TextMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Lewati tingkat yang hanya punya satu isi. */
internal fun openGalleryProject(
    project: GalleryProjectFolder,
    onOpenBranch: (String, String) -> Unit,
) {
    val branches = project.branches
    when {
        branches.size == 1 -> onOpenBranch(project.projectId, branches.first().branchId)
        else -> onOpenBranch(project.projectId, "")
    }
}

@Composable
private fun GalleryFileRow(file: GalleryFile, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DS.ShapeCard)
            .background(DS.BgSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space12, vertical = DS.Space10),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.name,
                style = DS.TypeHeader,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (file.project.isBlank()) file.workspace else file.project,
                style = DS.TypeMeta,
                color = DS.TextMuted,
                maxLines = 1,
            )
        }
        Text(text = "Buka", style = DS.TypeMeta, color = DS.TextSecondary)
    }
}

private fun isVideoFile(name: String): Boolean {
    val lower = name.lowercase()
    return listOf(".mp4", ".mov", ".mkv", ".webm", ".avi").any { lower.endsWith(it) }
}

@Composable
private fun GalleryFolderCard(project: GalleryProjectFolder, onClick: () -> Unit) {
    val thumbs = remember(project) {
        val list = project.branches.map { it.coverThumb }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)
        if (list.isNotEmpty()) list
        else (project.finished.take(4).map { it.thumbUrl.ifBlank { it.streamUrl } })
            .filter { it.isNotBlank() }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DS.ShapeCard)
            .background(DS.BgSurface)
            .clickable(onClick = onClick)
            .padding(DS.Space6),
    ) {
        GalleryMosaic(thumbs = thumbs, initial = project.projectName)
        Text(
            text = project.projectName,
            style = DS.TypeHeader,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = DS.Space8, start = DS.Space2, end = DS.Space2),
        )
        Text(
            text = "${project.finishedCount} hasil · ${project.rawCount} bahan",
            style = DS.TypeMeta,
            maxLines = 1,
            modifier = Modifier.padding(top = DS.Space2, start = DS.Space2, end = DS.Space2),
        )
        if (project.niche.isNotBlank()) {
            Text(
                text = project.niche,
                style = DS.TypeLabel,
                color = DS.TextSecondary,
                maxLines = 1,
                modifier = Modifier.padding(DS.Space2),
            )
        }
        Box(modifier = Modifier.padding(bottom = DS.Space2))
    }
}

@Composable
private fun GalleryMosaic(thumbs: List<String>, initial: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(DS.CoverAspect)
            .clip(DS.ShapeCard)
            .background(DS.BgElevated),
    ) {
        when {
            thumbs.isEmpty() -> StudioCover(
                imageUrl = null,
                initial = initial,
                modifier = Modifier.fillMaxSize(),
            )
            thumbs.size == 1 -> AsyncImage(
                model = LinuxRuntimeManager.getFullMediaUrl(thumbs.first()),
                contentDescription = initial,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            thumbs.size == 2 -> Row(Modifier.fillMaxSize()) {
                thumbs.forEach { thumb ->
                    AsyncImage(
                        model = LinuxRuntimeManager.getFullMediaUrl(thumb),
                        contentDescription = initial,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(1.dp),
                    )
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f)) {
                    AsyncImage(
                        model = LinuxRuntimeManager.getFullMediaUrl(thumbs[0]),
                        contentDescription = initial,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(1.dp),
                    )
                    AsyncImage(
                        model = LinuxRuntimeManager.getFullMediaUrl(thumbs[1]),
                        contentDescription = initial,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(1.dp),
                    )
                }
                Row(Modifier.weight(1f)) {
                    AsyncImage(
                        model = LinuxRuntimeManager.getFullMediaUrl(thumbs[2]),
                        contentDescription = initial,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(1.dp),
                    )
                    AsyncImage(
                        model = LinuxRuntimeManager.getFullMediaUrl(
                            thumbs.getOrElse(3) { thumbs[2] },
                        ),
                        contentDescription = initial,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(1.dp),
                    )
                }
            }
        }
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchReload() {
    launch { withContext(Dispatchers.IO) { StudioRepository.refreshGallery() } }
}
