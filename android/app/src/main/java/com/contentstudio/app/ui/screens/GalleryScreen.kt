package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import com.contentstudio.app.runtime.GalleryProjectFolder
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun GalleryScreen(
    onSelectTab: (StudioTab) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProject: (String, String) -> Unit,
) {
    val tree by StudioRepository.galleryTree.collectAsState()
    var nicheFilter by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { StudioRepository.refreshGallery() }
    }

    val niches = tree.projects.map { it.niche }.filter { it.isNotBlank() }.distinct()
    val projects = if (nicheFilter.isBlank()) tree.projects else tree.projects.filter { it.niche == nicheFilter }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTabHeader(
            selectedTab = StudioTab.GALLERY,
            onSelectTab = onSelectTab,
            onOpenSettings = onOpenSettings,
        )

        if (niches.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = DS.Space16,
                    vertical = DS.Space8,
                ),
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                item {
                    GalleryChip(label = "Semua", selected = nicheFilter.isBlank()) { nicheFilter = "" }
                }
                items(niches, key = { it }) { niche ->
                    GalleryChip(label = niche, selected = nicheFilter == niche) {
                        nicheFilter = if (nicheFilter == niche) "" else niche
                    }
                }
            }
        }

        if (projects.isEmpty()) {
            StudioEmptyState(
                text = "Belum ada hasil.",
                actionLabel = "Buka proyek",
                onAction = { onSelectTab(StudioTab.PROJECTS) },
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(projects, key = { it.projectId }) { project ->
                    StudioListRow(
                        title = project.projectName,
                        subtitle = buildString {
                            if (project.niche.isNotBlank()) append(project.niche).append(" · ")
                            append("${project.branches.size} cabang · ${project.finishedCount} hasil")
                        },
                        onClick = { openGalleryProject(project, onOpenProject) },
                    )
                    StudioRowDivider()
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
private fun GalleryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(DS.ShapeButton)
            .background(if (selected) DS.TextPrimary else DS.BgSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = DS.Space12, vertical = DS.Space6),
    ) {
        Text(
            text = label,
            style = DS.TypeMeta,
            color = if (selected) DS.TextOnLight else DS.TextSecondary,
        )
    }
}
