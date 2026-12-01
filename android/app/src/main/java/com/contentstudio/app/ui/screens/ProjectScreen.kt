package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.runtime.BranchSummary
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.ProjectSummary
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.components.StudioCover
import com.contentstudio.app.ui.components.StudioMediaCard
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextField
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

/**
 * Proyek induk (L4): sampul + judul + niche, lalu grid kartu Cabang dengan
 * kartu "Cabang baru". Proyek satu cabang langsung dibuka di navigasi.
 */
@Composable
fun ProjectScreen(
    project: String,
    onBack: () -> Unit,
    onOpenBranch: (String) -> Unit,
    onOpenIdea: (String, List<String>) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val allProjects by StudioProjectsRepository.projects.collectAsState()
    val gallery by StudioRepository.galleryTree.collectAsState()
    var detail by remember { mutableStateOf<ProjectSummary?>(null) }
    var branches by remember { mutableStateOf<List<BranchSummary>>(emptyList()) }
    var showAddBranch by remember { mutableStateOf(false) }
    var branchName by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(project, allProjects) {
        detail = allProjects.firstOrNull { it.name == project }
        branches = withContext(Dispatchers.IO) { StudioProjectsRepository.loadBranches(project) }
        withContext(Dispatchers.IO) { StudioRepository.refreshGallery() }
    }

    val folder = gallery.projects.firstOrNull { it.projectId == project }
    val covers: Map<String, String> = remember(gallery) {
        folder?.branches?.associate { branch ->
            branch.branchId to if (branch.coverThumb.isBlank()) "" else
                LinuxRuntimeManager.getFullMediaUrl(branch.coverThumb)
        }.orEmpty()
    }
    val cover = folder?.coverThumb?.takeIf { it.isNotBlank() }?.let {
        LinuxRuntimeManager.getFullMediaUrl(it)
    }.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(
            title = detail?.name ?: project,
            subtitle = detail?.niche?.ifBlank { "Proyek" } ?: "Proyek",
            onBack = onBack,
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(DS.Space16),
            horizontalArrangement = Arrangement.spacedBy(DS.Space12),
            verticalArrangement = Arrangement.spacedBy(DS.Space12),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    StudioCover(
                        imageUrl = cover,
                        initial = detail?.name ?: project,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f),
                        contentDescription = detail?.name ?: project,
                    )
                    Text(
                        text = detail?.name ?: project,
                        style = DS.TypeTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = DS.Space12),
                    )
                    Text(
                        text = buildString {
                            append(detail?.niche?.ifBlank { "Tanpa niche" } ?: "Tanpa niche")
                            append(" · ")
                            append("${branches.size} cabang")
                            if (!detail?.progressLabel.isNullOrBlank()) {
                                append(" · ").append(detail?.progressLabel)
                            }
                        },
                        style = DS.TypeMeta,
                        modifier = Modifier.padding(top = DS.Space4),
                    )
                }
            }

            item {
                NewBranchCard { showAddBranch = true }
            }

            items(branches, key = { it.workspace }) { branch ->
                StudioMediaCard(
                    imageUrl = covers[branch.branch],
                    initial = branch.branch,
                    title = branch.branch,
                    subtitle = branch.progressLabel,
                    aspectRatio = DS.CoverAspect,
                    onClick = { onOpenBranch(branch.workspace) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (branches.isEmpty() && detail == null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "Proyek ini belum bisa dimuat. Coba kembali lalu buka ulang.",
                        style = DS.TypeBodySmall,
                    )
                }
            }
        }
    }

    if (showAddBranch) {
        StudioSheet(onDismiss = { showAddBranch = false }) {
            StudioSheetTitle(
                title = "Cabang baru",
                subtitle = "Mewarisi niche, aturan, dan referensi induk",
            )
            StudioTextField(
                value = branchName,
                onValueChange = { branchName = it },
                placeholder = "Nama cabang",
            )
            StudioPrimaryButton(
                text = if (saving) "Membuat" else "Buat cabang",
                enabled = branchName.isNotBlank() && !saving,
                modifier = Modifier.fillMaxWidth().padding(top = DS.Space4),
                onClick = {
                    saving = true
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            StudioProjectsRepository.createBranch(project, branchName.trim())
                        }
                        saving = false
                        if (res.optString("status") != "error") {
                            val created = branchName.trim()
                            branchName = ""
                            showAddBranch = false
                            branches = withContext(Dispatchers.IO) {
                                StudioProjectsRepository.loadBranches(project)
                            }
                            branches.firstOrNull {
                                it.branch.equals(created, ignoreCase = true)
                            }?.let { onOpenBranch(it.workspace) }
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun NewBranchCard(onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DS.ShapeCard)
            .background(DS.BgSurface)
            .aspectRatio(DS.CoverAspect)
            .clickable(onClick = onClick)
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
                contentDescription = "Cabang baru",
                tint = DS.TextPrimary,
                modifier = Modifier.size(DS.IconSize),
            )
        }
        Text(
            text = "Cabang baru",
            style = DS.TypeHeader,
            modifier = Modifier.padding(top = DS.Space10),
        )
    }
}
