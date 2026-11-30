package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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
    onOpenFolder: (String) -> Unit,
) {
    val tree by StudioRepository.galleryTree.collectAsState()

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { StudioRepository.refreshGallery() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTabHeader(
            title = "Galeri",
            selectedTab = StudioTab.GALLERY,
            onSelectTab = onSelectTab,
            onOpenSettings = onOpenSettings,
        )

        if (tree.projects.isEmpty()) {
            StudioEmptyState(
                text = "Belum ada hasil.",
                actionLabel = "Buka proyek",
                onAction = { onSelectTab(StudioTab.PROJECTS) },
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(tree.projects, key = { it.projectName }) { folder ->
                    StudioListRow(
                        title = folder.projectName,
                        subtitle = "${folder.finishedCount} hasil · ${folder.rawCount} bahan",
                        onClick = { onOpenFolder(folder.projectName) },
                    )
                    StudioRowDivider()
                }
            }
        }
    }
}
