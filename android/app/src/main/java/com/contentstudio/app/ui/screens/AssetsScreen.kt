package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioMediaFile
import com.contentstudio.app.ui.components.StudioActions
import com.contentstudio.app.ui.components.StudioScene
import com.contentstudio.app.ui.components.loadStudioProject
import com.contentstudio.app.ui.components.updateScene
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioActionProgress
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioInlineMessage
import com.contentstudio.app.ui.theme.StudioKeyError
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun AssetsScreen(
    workspace: String,
    onBack: () -> Unit,
    onOpenApiKeys: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var assets by remember { mutableStateOf<List<StudioMediaFile>>(emptyList()) }
    var scenes by remember { mutableStateOf<List<StudioScene>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var references by remember { mutableStateOf<List<com.contentstudio.app.ui.components.StudioReference>>(emptyList()) }
    var assigning by remember { mutableStateOf<StudioMediaFile?>(null) }
    var resolving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var keyError by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            val media = withContext(Dispatchers.IO) {
                LinuxRuntimeManager.fetchStudioMediaIndex(workspace)
            }
            val project = withContext(Dispatchers.IO) { loadStudioProject(workspace) }
            assets = media
            scenes = project.scenes
            references = project.references
            loaded = true
        }
    }

    LaunchedEffect(workspace) { reload() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        StudioTopBar(
            title = "Bahan",
            subtitle = "${assets.size} aset",
            onBack = onBack,
            actions = {
                StudioTextAction(
                    text = "Resolve",
                    enabled = !resolving && scenes.isNotEmpty(),
                    onClick = {
                        resolving = true
                        error = null
                        keyError = null
                        scope.launch {
                            val result = StudioActions.resolveAssets(workspace)
                            resolving = false
                            if (result.isOk) {
                                reload()
                            } else {
                                keyError = StudioActions.missingKeyProvider(result)
                                if (keyError == null) error = StudioActions.errorOf(result)
                            }
                        }
                    },
                )
            },
        )
        StudioRowDivider()
        if (references.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = DS.Space16, vertical = DS.Space8)) {
                Text(text = "REFERENSI", style = DS.TypeLabel, color = DS.TextSecondary)
                references.forEach { ref ->
                    Text(
                        text = "${ref.title.ifBlank { ref.url }}${if (ref.summary.isBlank()) "" else " · ${ref.summary}"}",
                        style = DS.TypeMeta,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            StudioRowDivider()
        }
        if (resolving) StudioActionProgress()
        if (error != null) StudioInlineMessage(text = error.orEmpty())
        if (keyError != null) StudioKeyError(
            provider = keyError.orEmpty(),
            onOpenApiKeys = onOpenApiKeys,
        )

        if (loaded && assets.isEmpty()) {
            StudioEmptyState(
                text = "Belum ada bahan.",
                actionLabel = "Kembali",
                onAction = onBack,
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(DS.Space16),
                horizontalArrangement = Arrangement.spacedBy(DS.Space12),
                verticalArrangement = Arrangement.spacedBy(DS.Space12),
            ) {
                items(assets, key = { it.relativePath.ifBlank { it.id } }) { asset ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(DS.CoverAspect)
                            .clip(DS.ShapeMedia)
                            .background(DS.BgSurface)
                            .clickable { assigning = asset },
                    ) {
                        val imageUrl = if (asset.thumbUrl.isNotBlank()) {
                            LinuxRuntimeManager.getFullThumbUrl(asset)
                        } else {
                            LinuxRuntimeManager.getFullMediaUrl(asset.streamUrl)
                        }
                        if (asset.type == "video" && imageUrl.isBlank()) {
                            Icon(
                                imageVector = Icons.Outlined.Movie,
                                contentDescription = null,
                                tint = DS.TextMuted,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(DS.IconSize),
                            )
                        } else {
                            AsyncImage(
                                model = imageUrl,
                                contentDescription = asset.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Text(
                            text = asset.name,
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

    val asset = assigning
    if (asset != null) {
        StudioSheet(onDismiss = { assigning = null }) {
            StudioSheetTitle(title = "Assign ke scene", subtitle = asset.name)
            if (scenes.isEmpty()) {
                StudioListRow(title = "Belum ada scene", onClick = null)
            }
            scenes.forEach { scene ->
                StudioListRow(
                    title = "${scene.index + 1}. ${scene.title.ifBlank { "Scene ${scene.index + 1}" }}",
                    subtitle = if (scene.visual.isBlank()) "Kosong" else scene.visual.substringAfterLast('/'),
                    onClick = {
                        val index = scene.index
                        val relative = asset.relativePath
                        assigning = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                updateScene(workspace, index, visual = relative)
                            }
                            reload()
                        }
                    },
                )
            }
        }
    }
}
