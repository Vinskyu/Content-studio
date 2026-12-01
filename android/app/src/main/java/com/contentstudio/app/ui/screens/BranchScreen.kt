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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import com.contentstudio.app.runtime.GalleryBranchFolder
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.components.StudioActions
import com.contentstudio.app.ui.components.StudioProject
import com.contentstudio.app.ui.components.StudioScene
import com.contentstudio.app.ui.components.StudioStage
import com.contentstudio.app.ui.components.loadStudioProject
import com.contentstudio.app.ui.components.workspaceFilePath
import com.contentstudio.app.ui.theme.StudioActionProgress
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioIconButton
import com.contentstudio.app.ui.theme.StudioInlineMessage
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSegmentedControl
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioStatusDot
import com.contentstudio.app.ui.theme.StudioTextField
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

private val STAGES = listOf(
    StudioStage.SCRIPT,
    StudioStage.SCENES,
    StudioStage.ASSETS,
    StudioStage.VOICE,
    StudioStage.RENDER,
)

/**
 * Layar Cabang (L5-L8): satu bar atas, segmen Chat | Papan | Hasil, dan tanpa
 * panel melayang selain sheet yang dibuka pengguna.
 */
@Composable
fun BranchScreen(
    project: String,
    branch: String,
    onBack: () -> Unit,
    onOpenStage: (StudioStage, String) -> Unit,
    onOpenAgentPicker: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onPreview: (String, String, Boolean) -> Unit,
) {
    var segment by remember { mutableStateOf(0) }
    var showMenu by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(
            title = branch,
            subtitle = project,
            onBack = onBack,
            actions = {
                StudioIconButton(
                    icon = Icons.Outlined.MoreVert,
                    contentDescription = "Menu cabang",
                    onClick = { showMenu = true },
                )
            },
        )
        StudioRowDivider()
        Box(modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space8)) {
            StudioSegmentedControl(
                options = listOf("Chat", "Papan", "Hasil"),
                selectedIndex = segment,
                onSelect = { segment = it },
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (segment) {
                0 -> ProjectChatScreen(
                    project = project,
                    branch = branch,
                    onBack = onBack,
                    onOpenStage = { stage -> onOpenStage(stage, branch) },
                    onOpenAgentPicker = onOpenAgentPicker,
                    onOpenApiKeys = onOpenApiKeys,
                    embedded = true,
                )
                1 -> BranchBoardPane(
                    project = project,
                    branch = branch,
                    onOpenStage = onOpenStage,
                    onOpenApiKeys = onOpenApiKeys,
                )
                else -> BranchResultsPane(
                    project = project,
                    branch = branch,
                    onPreview = onPreview,
                    onOpenBoard = { segment = 1 },
                )
            }
        }
    }

    if (showMenu) {
        StudioSheet(onDismiss = { showMenu = false }) {
            StudioSheetTitle(title = branch, subtitle = project)
            StudioPrimaryButton(
                text = "Buka Naskah",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    showMenu = false
                    onOpenStage(StudioStage.SCRIPT, branch)
                },
            )
            StudioPrimaryButton(
                text = "Buka Voiceover",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    showMenu = false
                    onOpenStage(StudioStage.VOICE, branch)
                },
            )
            StudioPrimaryButton(
                text = "Tutup",
                modifier = Modifier.fillMaxWidth(),
                onClick = { showMenu = false },
            )
        }
    }
}

/** Papan storyboard (L6): stepper tahap, kartu scene bergambar, satu aksi utama. */
@Composable
private fun BranchBoardPane(
    project: String,
    branch: String,
    onOpenStage: (StudioStage, String) -> Unit,
    onOpenApiKeys: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf(StudioProject(name = branch)) }
    var loaded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<StudioScene?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            data = withContext(Dispatchers.IO) { loadStudioProject(branch) }
            loaded = true
        }
    }

    LaunchedEffect(branch) { reload() }

    val next = when {
        !data.scriptDone -> StudioStage.SCRIPT
        !data.scenesDone -> StudioStage.SCENES
        !data.assetsDone -> StudioStage.ASSETS
        !data.voiceDone -> StudioStage.VOICE
        else -> StudioStage.RENDER
    }
    val nextLabel = when (next) {
        StudioStage.SCRIPT -> "Isi naskah"
        StudioStage.SCENES -> "Buat scene"
        StudioStage.ASSETS -> "Cari bahan"
        StudioStage.VOICE -> "Buat voiceover"
        StudioStage.RENDER -> "Render"
    }
    val ratio = remember(data.aspectRatio) { ratioOf(data.aspectRatio) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
    ) {
        StageStepper(
            project = data,
            onOpenStage = { stage -> onOpenStage(stage, branch) },
        )
        StudioRowDivider()

        when {
            !loaded -> Box(modifier = Modifier.weight(1f).fillMaxWidth())
            data.scenes.isEmpty() -> StudioEmptyState(
                text = "Belum ada scene di papan ini.",
                actionLabel = "Buka Naskah",
                onAction = { onOpenStage(StudioStage.SCRIPT, branch) },
            )
            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(DS.Space16),
                verticalArrangement = Arrangement.spacedBy(DS.Space12),
            ) {
                items(data.scenes, key = { it.index }) { scene ->
                    SceneCard(
                        scene = scene,
                        ratio = ratio,
                        workspace = branch,
                        onClick = { editing = scene },
                    )
                }
            }
        }

        StudioRowDivider()
        Box(modifier = Modifier.fillMaxWidth().padding(DS.Space16)) {
            StudioPrimaryButton(
                text = nextLabel,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onOpenStage(next, branch) },
            )
        }
    }

    val scene = editing
    if (scene != null) {
        var prompt by remember(scene.index) { mutableStateOf(scene.prompt) }
        StudioSheet(onDismiss = { if (!busy) editing = null }) {
            StudioSheetTitle(
                title = "Scene ${scene.index + 1}",
                subtitle = scene.visual.ifBlank { "Tanpa visual" },
            )
            StudioTextField(
                value = prompt,
                onValueChange = { prompt = it },
                placeholder = "Prompt visual",
                singleLine = false,
                minLines = 3,
                maxLines = 6,
            )
            if (busy) StudioActionProgress()
            if (error != null) StudioInlineMessage(text = error.orEmpty())
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                StudioPrimaryButton(
                    text = "Regenerate",
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            val result = StudioActions.regenerateScene(
                                workspace = branch,
                                sceneId = scene.id,
                                prompt = prompt,
                            )
                            busy = false
                            if (result.isOk) {
                                editing = null
                                reload()
                            } else {
                                error = StudioActions.errorOf(result)
                            }
                        }
                    },
                )
                StudioPrimaryButton(
                    text = "Simpan",
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        editing = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                com.contentstudio.app.ui.components.updateScene(
                                    branch,
                                    scene.index,
                                    prompt = prompt,
                                )
                            }
                            reload()
                        }
                    },
                )
            }
            if (error != null) {
                StudioPrimaryButton(
                    text = "Buka API Keys",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        editing = null
                        onOpenApiKeys()
                    },
                )
            }
        }
    }
}

@Composable
private fun StageStepper(project: StudioProject, onOpenStage: (StudioStage) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DS.Space8, vertical = DS.Space8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        STAGES.forEach { stage ->
            val done = when (stage) {
                StudioStage.SCRIPT -> project.scriptDone
                StudioStage.SCENES -> project.scenesDone
                StudioStage.ASSETS -> project.assetsDone
                StudioStage.VOICE -> project.voiceDone
                StudioStage.RENDER -> project.renderDone
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(DS.TouchTarget)
                    .clip(DS.ShapeButton)
                    .clickable { onOpenStage(stage) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                StudioStatusDot(done = done)
                Text(
                    text = stage.title,
                    style = DS.TypeMeta,
                    color = if (done) DS.TextPrimary else DS.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = DS.Space4),
                )
            }
        }
    }
}

@Composable
private fun SceneCard(
    scene: StudioScene,
    ratio: Float,
    workspace: String,
    onClick: () -> Unit,
) {
    val visualPath = remember(workspace, scene.visual) {
        workspaceFilePath(workspace, scene.visual)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DS.ShapeCard)
            .background(DS.BgSurface)
            .clickable(onClick = onClick)
            .padding(DS.Space8),
        horizontalArrangement = Arrangement.spacedBy(DS.Space10),
    ) {
        Box(
            modifier = Modifier
                .clip(DS.ShapeMedia)
                .background(DS.BgElevated)
                .aspectRatio(ratio.coerceIn(0.5f, 2f))
                .fillMaxWidth(0.42f),
            contentAlignment = Alignment.Center,
        ) {
            if (visualPath.isNotBlank()) {
                AsyncImage(
                    model = java.io.File(visualPath),
                    contentDescription = scene.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(text = "${scene.index + 1}", style = DS.TypeCoverInitial)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "${scene.index + 1}", style = DS.TypeLabel)
                Text(
                    text = scene.title.ifBlank { "Scene ${scene.index + 1}" },
                    style = DS.TypeHeader,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = DS.Space6).weight(1f),
                )
                StudioStatusDot(done = scene.visual.isNotBlank())
            }
            Text(
                text = scene.narration.ifBlank { scene.prompt }.ifBlank { "Belum ada narasi." },
                style = DS.TypeBodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = DS.Space4),
            )
            Text(
                text = if (scene.visual.isNotBlank()) "Visual siap" else "Belum ada visual",
                style = DS.TypeMeta,
                color = if (scene.visual.isNotBlank()) DS.AccentSuccess else DS.TextMuted,
                modifier = Modifier.padding(top = DS.Space4),
            )
        }
    }
}

/** Hasil cabang (L8): grid 2 kolom thumbnail besar, ketuk untuk pratinjau penuh. */
@Composable
private fun BranchResultsPane(
    project: String,
    branch: String,
    onPreview: (String, String, Boolean) -> Unit,
    onOpenBoard: () -> Unit,
) {
    val tree by StudioRepository.galleryTree.collectAsState()
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(branch) {
        withContext(Dispatchers.IO) { StudioRepository.refreshGallery() }
        loaded = true
    }

    val folder: GalleryBranchFolder? = remember(tree, project, branch) {
        val projectFolder = tree.projects.firstOrNull {
            it.projectId == project || it.projectName == project
        }
        projectFolder?.branches?.firstOrNull {
            it.branchId == branch || it.branchName == branch || it.workspace == branch
        }
    }
    val items = folder?.finished.orEmpty()

    when {
        !loaded -> Box(modifier = Modifier.fillMaxSize())
        items.isEmpty() -> StudioEmptyState(
            text = "Belum ada hasil render di cabang ini.",
            actionLabel = "Buka Papan",
            onAction = onOpenBoard,
        )
        else -> LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(DS.Space16),
            horizontalArrangement = Arrangement.spacedBy(DS.Space12),
            verticalArrangement = Arrangement.spacedBy(DS.Space12),
        ) {
            items(items, key = { it.path }) { item ->
                Column(
                    modifier = Modifier
                        .clip(DS.ShapeCard)
                        .background(DS.BgSurface)
                        .clickable {
                            onPreview(item.path, item.fullPath, item.type == "video")
                        }
                        .padding(DS.Space6),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(DS.CoverAspect)
                            .clip(DS.ShapeMedia)
                            .background(DS.BgElevated),
                    ) {
                        val thumb = item.thumbUrl.ifBlank { item.streamUrl }
                        if (thumb.isNotBlank()) {
                            AsyncImage(
                                model = LinuxRuntimeManager.getFullMediaUrl(thumb),
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Text(
                        text = item.name,
                        style = DS.TypeMeta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = DS.Space6, start = DS.Space2),
                    )
                }
            }
        }
    }
}

private fun ratioOf(aspect: String): Float = when (aspect.trim()) {
    "16:9" -> 16f / 9f
    "1:1" -> 1f
    "4:5" -> 4f / 5f
    else -> 9f / 16f
}
