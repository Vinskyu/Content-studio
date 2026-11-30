package com.contentstudio.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.components.StudioProject
import com.contentstudio.app.ui.components.loadStudioProject
import com.contentstudio.app.ui.theme.StudioCard
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioInlineMessage
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioProgressBar
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

private val RATIOS = listOf("9:16", "16:9", "1:1", "4:5")
private val SUBTITLES = listOf("Aktif", "Nonaktif")

@Composable
fun RenderScreen(
    workspace: String,
    onBack: () -> Unit,
    onPreview: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var project by remember { mutableStateOf(StudioProject(name = workspace)) }
    var ratio by remember { mutableStateOf("9:16") }
    var subtitleIndex by remember { mutableStateOf(0) }
    var rendering by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var showRatio by remember { mutableStateOf(false) }
    var showSubtitle by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { loadStudioProject(workspace) }
            project = loaded
            ratio = loaded.aspectRatio.ifBlank { "9:16" }
        }
    }

    LaunchedEffect(workspace) { reload() }

    LaunchedEffect(rendering) {
        while (rendering) {
            delay(1200)
            val status = withContext(Dispatchers.IO) {
                LinuxRuntimeManager.getRenderStatus(workspace).getOrNull()
            }
            if (status != null) {
                val state = status.optString("status", "idle")
                progress = status.optInt("progress", progress)
                if (state == "done") {
                    rendering = false
                    progress = 100
                    reload()
                } else if (state == "error") {
                    rendering = false
                    error = status.optString("error", "Render gagal")
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(title = "Render", onBack = onBack)
        StudioRowDivider()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DS.Space16),
            verticalArrangement = Arrangement.spacedBy(DS.Space12),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                RenderChip(
                    label = ratio,
                    modifier = Modifier.weight(1f),
                    onClick = { showRatio = true },
                )
                RenderChip(
                    label = SUBTITLES[subtitleIndex],
                    modifier = Modifier.weight(1f),
                    onClick = { showSubtitle = true },
                )
            }

            StudioPrimaryButton(
                text = if (rendering) "Merender ${progress}%" else "Render",
                enabled = !rendering && project.scenesDone,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    rendering = true
                    progress = 0
                    error = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            LinuxRuntimeManager.startRender(
                                workspace = workspace,
                                burnSubtitles = subtitleIndex == 0,
                                motion = false,
                                resolution = "1080p",
                                subtitlePreset = if (ratio == "16:9") "safe_169" else "safe_916",
                                ratio = ratio,
                            )
                        }
                        result.onFailure { error = it.message ?: "Render gagal" }
                    }
                },
            )

            if (rendering) {
                StudioProgressBar(progress = progress / 100f)
            }

            if (error != null) {
                StudioInlineMessage(text = error.orEmpty())
            }

            if (project.outputFile.isNotBlank()) {
                StudioCard {
                    Text(
                        text = project.outputFile.substringAfterLast('/'),
                        style = DS.TypeBodySmall,
                        maxLines = 1,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = DS.Space10),
                        horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                    ) {
                        StudioTextAction(
                            text = "Putar",
                            onClick = { onPreview(project.outputFile, true) },
                        )
                        StudioTextAction(
                            text = "Simpan",
                            onClick = {
                                scope.launch {
                                    val file = LinuxRuntimeManager.getWorkspaceFile(workspace, project.outputFile)
                                    val saved = withContext(Dispatchers.IO) {
                                        LinuxRuntimeManager.exportFileToDownloads(context, file)
                                    }
                                    if (saved.isFailure) error = "Gagal menyimpan hasil"
                                }
                            },
                        )
                        StudioTextAction(
                            text = "Bagikan",
                            onClick = {
                                val file = LinuxRuntimeManager.getWorkspaceFile(workspace, project.outputFile)
                                if (file.exists()) {
                                    val uri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        file,
                                    )
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = LinuxRuntimeManager.getMimeType(file.name)
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(intent, "Bagikan"))
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showRatio) {
        StudioSheet(onDismiss = { showRatio = false }) {
            StudioSheetTitle(title = "Rasio")
            RATIOS.forEach { option ->
                StudioListRow(
                    title = option,
                    done = option == ratio,
                    onClick = {
                        ratio = option
                        showRatio = false
                    },
                )
            }
        }
    }

    if (showSubtitle) {
        StudioSheet(onDismiss = { showSubtitle = false }) {
            StudioSheetTitle(title = "Subtitle")
            SUBTITLES.forEachIndexed { index, option ->
                StudioListRow(
                    title = option,
                    done = index == subtitleIndex,
                    onClick = {
                        subtitleIndex = index
                        showSubtitle = false
                    },
                )
            }
        }
    }
}

@Composable
private fun RenderChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(DS.ButtonHeight)
            .clip(DS.ShapeInput)
            .background(DS.BgSurface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = DS.TypeButton)
    }
}
