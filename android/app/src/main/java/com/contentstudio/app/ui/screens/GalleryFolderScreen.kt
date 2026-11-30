package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Icon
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import com.contentstudio.app.runtime.GalleryBranchFolder
import com.contentstudio.app.runtime.GalleryFileItem
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.theme.StudioDangerButton
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSegmentedControl
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun GalleryFolderScreen(
    project: String,
    branch: String,
    onBack: () -> Unit,
    onOpenBranch: (String, String) -> Unit,
    onPreview: (String, String, Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val tree by StudioRepository.galleryTree.collectAsState()

    LaunchedEffect(project, branch) {
        withContext(Dispatchers.IO) { StudioRepository.refreshGallery() }
    }

    val projectFolder = tree.projects.firstOrNull { it.projectId == project }
    val branches = projectFolder?.branches.orEmpty()

    if (branch.isBlank() && branches.size > 1) {
        GalleryBranchList(
            projectName = projectFolder?.projectName ?: project,
            branches = branches,
            onBack = onBack,
            onOpenBranch = { onOpenBranch(project, it) },
        )
        return
    }

    val branchFolder = branches.firstOrNull { it.branchId == branch }
        ?: branches.firstOrNull()
    GalleryBranchFiles(
        projectName = projectFolder?.projectName ?: project,
        branch = branchFolder,
        scope = scope,
        onBack = onBack,
        onPreview = onPreview,
    )
}

@Composable
private fun GalleryBranchList(
    projectName: String,
    branches: List<GalleryBranchFolder>,
    onBack: () -> Unit,
    onOpenBranch: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(title = projectName, subtitle = "Pilih cabang", onBack = onBack)
        StudioRowDivider()
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(branches, key = { it.branchId }) { branch ->
                StudioListRow(
                    title = branch.branchName,
                    subtitle = "${branch.finishedCount} hasil · ${branch.rawCount} bahan",
                    onClick = { onOpenBranch(branch.branchId) },
                )
                StudioRowDivider()
            }
        }
    }
}

@Composable
private fun GalleryBranchFiles(
    projectName: String,
    branch: GalleryBranchFolder?,
    scope: kotlinx.coroutines.CoroutineScope,
    onBack: () -> Unit,
    onPreview: (String, String, Boolean) -> Unit,
) {
    var segment by remember { mutableStateOf(0) }
    var selecting by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var deleting by remember { mutableStateOf(false) }

    val items = if (segment == 0) branch?.finished.orEmpty() else branch?.raw.orEmpty()

    fun toggle(item: GalleryFileItem) {
        if (selected.contains(item.path)) selected.remove(item.path) else selected.add(item.path)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(
            title = branch?.branchName ?: projectName,
            subtitle = projectName,
            onBack = onBack,
            actions = {
                if (selecting) {
                    StudioTextAction(
                        text = "Hapus",
                        enabled = selected.isNotEmpty() && !deleting,
                        tint = DS.AccentDanger,
                        onClick = { confirmDelete = true },
                    )
                    StudioTextAction(
                        text = "Batal",
                        onClick = {
                            selecting = false
                            selected.clear()
                        },
                    )
                } else {
                    StudioTextAction(
                        text = "Pilih",
                        enabled = items.isNotEmpty(),
                        onClick = { selecting = true },
                    )
                }
            },
        )
        StudioRowDivider()

        Box(modifier = Modifier.padding(DS.Space16)) {
            StudioSegmentedControl(
                options = listOf("Hasil Jadi", "Bahan Mentah"),
                selectedIndex = segment,
                onSelect = {
                    segment = it
                    selected.clear()
                },
            )
        }

        if (items.isEmpty()) {
            StudioEmptyState(
                text = "Folder ini masih kosong.",
                actionLabel = "Muat ulang",
                onAction = {
                    scope.launch { withContext(Dispatchers.IO) { StudioRepository.refreshGallery() } }
                },
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(DS.Space4),
                horizontalArrangement = Arrangement.spacedBy(DS.Space4),
                verticalArrangement = Arrangement.spacedBy(DS.Space4),
            ) {
                items(items, key = { it.path }) { item ->
                    val isSelected = selected.contains(item.path)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(DS.ShapeMedia)
                            .background(DS.BgSurface)
                            .clickable {
                                if (selecting) toggle(item)
                                else onPreview(item.path, item.fullPath, item.type == "video")
                            },
                    ) {
                        if (item.type == "image" || item.thumbUrl.isNotBlank()) {
                            AsyncImage(
                                model = LinuxRuntimeManager.getFullMediaUrl(
                                    item.thumbUrl.ifBlank { item.streamUrl },
                                ),
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = if (item.type == "video") Icons.Outlined.Movie else Icons.Outlined.PlayCircle,
                                contentDescription = null,
                                tint = DS.TextMuted,
                                modifier = Modifier.align(Alignment.Center).size(DS.IconSize),
                            )
                        }
                        if (selecting) {
                            Box(
                                modifier = Modifier
                                    .padding(DS.Space6)
                                    .size(DS.SelectionBoxSize)
                                    .clip(DS.ShapeInner)
                                    .background(if (isSelected) DS.TextPrimary else DS.BgCanvas)
                                    .align(Alignment.TopEnd),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = DS.TextOnLight,
                                        modifier = Modifier.size(DS.SelectionIconSize),
                                    )
                                }
                            }
                        }
                        Text(
                            text = item.name,
                            style = DS.TypeMeta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .background(DS.BgCanvas)
                                .padding(horizontal = DS.Space4, vertical = DS.Space2),
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        StudioSheet(onDismiss = { confirmDelete = false }) {
            StudioSheetTitle(title = "Hapus ${selected.size} file", subtitle = branch?.branchName.orEmpty())
            StudioDangerButton(
                text = if (deleting) "Menghapus" else "Hapus",
                enabled = !deleting,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    deleting = true
                    val paths = selected.toList()
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { StudioRepository.deleteMedia(paths) }
                        deleting = false
                        confirmDelete = false
                        if (ok) {
                            selected.clear()
                            selecting = false
                        }
                    }
                },
            )
            StudioPrimaryButton(
                text = "Batal",
                modifier = Modifier.fillMaxWidth(),
                onClick = { confirmDelete = false },
            )
        }
    }
}
