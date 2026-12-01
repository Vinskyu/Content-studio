package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.ProjectSummary
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.components.StudioBottomBar
import com.contentstudio.app.ui.components.StudioCover
import com.contentstudio.app.ui.components.StudioFilterChip
import com.contentstudio.app.ui.components.StudioMediaCard
import com.contentstudio.app.ui.components.StudioRootTab
import com.contentstudio.app.ui.components.StudioSkeletonGrid
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.MainScope

private val DS = StudioDesignSystem

/**
 * Beranda Proyek (L2): grid 2 kolom kartu besar dengan sampul, judul, niche,
 * dan bilah progres. Kartu pertama selalu "Konten baru" (L3).
 */
@Composable
fun ProjectsScreen(
    onSelectTab: (StudioRootTab) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenProject: (String, String, Int) -> Unit,
    onOpenIdea: (String, List<String>, String, String) -> Unit,
) {
    val projects by StudioProjectsRepository.projects.collectAsState()
    val niches by StudioProjectsRepository.niches.collectAsState()
    val gallery by StudioRepository.galleryTree.collectAsState()
    val agentReady by LinuxRuntimeManager.agentReady.collectAsState()
    val agentStatus by LinuxRuntimeManager.agentStatus.collectAsState()
    val setupError by LinuxRuntimeManager.setupError.collectAsState()
    val context = LocalContext.current

    var nicheFilter by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            StudioProjectsRepository.refreshProjects()
            StudioRepository.refreshGallery()
        }
        loaded = true
    }

    val covers: Map<String, String> = remember(gallery) {
        gallery.projects.associate { folder ->
            folder.projectId to if (folder.coverThumb.isBlank()) "" else
                LinuxRuntimeManager.getFullMediaUrl(folder.coverThumb)
        }
    }

    val shown = if (nicheFilter.isBlank()) projects else projects.filter { it.niche == nicheFilter }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(
            title = "Proyek",
            subtitle = if (projects.isEmpty()) "Belum ada proyek" else "${projects.size} proyek",
            onBack = null,
            actions = {
                if (!agentReady) {
                    StudioTextAction(
                        text = "Agen",
                        onClick = { onSelectTab(StudioRootTab.SETTINGS) },
                    )
                }
            },
        )

        if (!agentReady && (agentStatus.isNotBlank() || setupError != null)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DS.BgSurface)
                    .padding(horizontal = DS.Space16, vertical = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                Text(
                    text = setupError ?: agentStatus,
                    style = DS.TypeMeta,
                    color = DS.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                StudioTextAction(
                    text = "Coba lagi",
                    onClick = { LinuxRuntimeManager.prepareAgentHub(context, forceRetry = true) },
                )
            }
        }

        if (niches.isNotEmpty()) {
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

        if (!loaded) {
            StudioSkeletonGrid()
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(DS.Space16),
                horizontalArrangement = Arrangement.spacedBy(DS.Space12),
                verticalArrangement = Arrangement.spacedBy(DS.Space12),
            ) {
                item {
                    NewContentCard { onOpenIdea("", emptyList(), "", "") }
                }
                if (shown.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        StudioEmptyState(
                            text = "Belum ada proyek. Mulai dari Konten baru.",
                            actionLabel = "Muat ulang",
                            onAction = {
                                MainScope().launch {
                                    withContext(Dispatchers.IO) {
                                        StudioProjectsRepository.refreshProjects()
                                    }
                                }
                            },
                        )
                    }
                }
                items(shown, key = { it.name }) { project ->
                    ProjectCard(
                        project = project,
                        cover = covers[project.name].orEmpty(),
                        onClick = {
                            onOpenProject(
                                project.name,
                                project.branchNames.firstOrNull().orEmpty(),
                                project.branchCount,
                            )
                        },
                    )
                }
            }
        }

        StudioBottomBar(selected = StudioRootTab.PROJECTS, onSelect = onSelectTab)
    }
}

@Composable
private fun NewContentCard(onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(DS.ShapeCard)
            .background(DS.BgSurface)
            .clickable(onClick = onClick)
            .aspectRatio(DS.CoverAspect)
            .fillMaxWidth()
            .padding(DS.Space12),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .clip(DS.ShapeCard)
                .background(DS.AccentSoft)
                .size(DS.TouchTarget),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = "Konten baru",
                tint = DS.TextPrimary,
                modifier = Modifier.size(DS.IconSize),
            )
        }
        Text(
            text = "Konten baru",
            style = DS.TypeHeader,
            modifier = Modifier.padding(top = DS.Space10),
        )
        Text(
            text = "Ide ke brief",
            style = DS.TypeMeta,
            modifier = Modifier.padding(top = DS.Space2),
        )
        Box(modifier = Modifier.fillMaxWidth().padding(DS.Space2))
    }
}

@Composable
private fun ProjectCard(project: ProjectSummary, cover: String, onClick: () -> Unit) {
    val subtitle = buildString {
        if (project.niche.isNotBlank()) append(project.niche).append(" · ")
        append("${project.branchCount} cabang")
    }
    StudioMediaCard(
        imageUrl = cover,
        initial = project.name,
        title = project.name,
        subtitle = subtitle,
        aspectRatio = DS.CoverAspect,
        progress = (project.progressDone / 5f),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    )
}
