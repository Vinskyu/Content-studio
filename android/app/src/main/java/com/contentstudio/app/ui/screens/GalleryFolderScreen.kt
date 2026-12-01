package com.contentstudio.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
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
import com.contentstudio.app.ui.components.StudioFilterChip
import com.contentstudio.app.ui.components.StudioSkeletonGrid
import com.contentstudio.app.ui.theme.StudioDangerButton
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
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

/**
 * Galeri dalam proyek (L9): chip Cabang, segmen Hasil Jadi | Bahan Mentah, lalu
 * grid 2 kolom thumbnail besar tanpa dipotong jadi kotak kecil. Tekan lama
 * mengaktifkan mode pilih; hapus massal hanya di folder yang sedang dibuka.
 */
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
    var loaded by remember { mutableStateOf(false) }
    var segment by remember { mutableStateOf(0) }
    var selecting by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }

    LaunchedEffect(project, branch) {
        withContext(Dispatchers.IO) { StudioRepository.refreshGallery() }
        loaded = true
    }

    val projectFolder = tree.projects.firstOrNull {
        it.projectId == project || it.projectName == project
    }
    val branches = projectFolder?.branches.orEmpty()
    val active: GalleryBranchFolder? = remember(branches, branch) {
        branches.firstOrNull {
            it.branchId == branch || it.branchName == branch || it.workspace == branch
        } ?: branches.firstOrNull()
    }
    val items = if (segment == 0) active?.finished.orEmpty() else active?.raw.orEmpty()

    fun toggle(item: GalleryFileItem) {
        if (selected.contains(item.path)) selected.remove(item.path) else selected.add(item.path)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(
            title = projectFolder?.projectName ?: project,
            subtitle = active?.branchName ?: "Galeri",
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
                }
            },
        )
        StudioRowDivider()

        if (branches.size > 1) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = DS.Space16, vertical = DS.Space8),
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                items(branches, key = { it.branchId }) { item ->
                    StudioFilterChip(
                        label = item.branchName,
                        selected = item.branchId == active?.branchId,
                        onClick = {
                            selected.clear()
                            selecting = false
                            onOpenBranch(project, item.branchId)
                        },
                    )
                }
            }
        }

        Box(modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space4)) {
            StudioSegmentedControl(
                options = listOf("Hasil Jadi", "Bahan Mentah"),
                selectedIndex = segment,
                onSelect = {
                    segment = it
                    selected.clear()
                    selecting = false
                },
            )
        }

        when {
            !loaded -> StudioSkeletonGrid()
            items.isEmpty() -> StudioEmptyState(
                text = "Folder ini masih kosong.",
                actionLabel = "Muat ulang",
                onAction = {
                    scope.launch {
                        withContext(Dispatchers.IO) { StudioRepository.refreshGallery() }
                    }
                },
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(DS.Space16),
                horizontalArrangement = Arrangement.spacedBy(DS.Space12),
                verticalArrangement = Arrangement.spacedBy(DS.Space12),
            ) {
                items(items, key = { it.path }) { item ->
                    GalleryTile(
                        item = item,
                        selected = selected.contains(item.path),
                        selecting = selecting,
                        onClick = {
                            if (selecting) toggle(item) else
                                onPreview(item.path, item.fullPath, item.type == "video")
                        },
                        onLongClick = {
                            selecting = true
                            toggle(item)
                        },
                    )
                }
            }
        }
    }

    if (confirmDelete) {
        StudioSheet(onDismiss = { confirmDelete = false }) {
            StudioSheetTitle(
                title = "Hapus ${selected.size} file",
                subtitle = active?.branchName.orEmpty(),
            )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryTile(
    item: GalleryFileItem,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DS.ShapeCard)
            .background(if (selected) DS.BgPressed else DS.BgSurface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(DS.Space6),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(DS.CoverAspect)
                .clip(DS.ShapeMedia)
                .background(DS.BgElevated),
            contentAlignment = Alignment.Center,
        ) {
            val thumb = item.thumbUrl.ifBlank { if (item.type == "image") item.streamUrl else "" }
            if (thumb.isNotBlank()) {
                AsyncImage(
                    model = LinuxRuntimeManager.getFullMediaUrl(thumb),
                    contentDescription = item.name,
                    // Rasio asli dipertahankan: letterbox, bukan potong kotak kecil.
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = if (item.type == "video") Icons.Outlined.Movie
                    else Icons.Outlined.PlayCircle,
                    contentDescription = null,
                    tint = DS.TextMuted,
                    modifier = Modifier.size(DS.IconSize),
                )
            }
            if (selecting) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(DS.Space6)
                        .size(DS.SelectionBoxSize)
                        .clip(DS.ShapeInner)
                        .background(if (selected) DS.TextPrimary else DS.BgCanvas),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = DS.TextOnLight,
                            modifier = Modifier.size(DS.SelectionIconSize),
                        )
                    }
                }
            }
        }
        Text(
            text = item.name,
            style = DS.TypeMeta,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = DS.Space6, start = DS.Space2, end = DS.Space2),
        )
    }
}
