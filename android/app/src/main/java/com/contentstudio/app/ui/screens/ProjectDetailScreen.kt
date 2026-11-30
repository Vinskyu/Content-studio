package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.contentstudio.app.ui.components.StudioProject
import com.contentstudio.app.ui.components.StudioStage
import com.contentstudio.app.ui.components.loadStudioProject
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun ProjectDetailScreen(
    workspace: String,
    onBack: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenStage: (StudioStage) -> Unit,
) {
    var project by remember { mutableStateOf(StudioProject(name = workspace)) }

    LaunchedEffect(workspace) {
        project = withContext(Dispatchers.IO) { loadStudioProject(workspace) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(
            title = workspace,
            subtitle = project.aspectRatio,
            onBack = onBack,
        )
        StudioRowDivider()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            StudioListRow(
                title = "Chat proyek",
                onClick = onOpenChat,
            )
            StudioRowDivider()
            StudioListRow(
                title = "Naskah",
                done = project.scriptDone,
                onClick = { onOpenStage(StudioStage.SCRIPT) },
            )
            StudioRowDivider()
            StudioListRow(
                title = "Scene",
                done = project.scenesDone,
                onClick = { onOpenStage(StudioStage.SCENES) },
            )
            StudioRowDivider()
            StudioListRow(
                title = "Bahan",
                done = project.assetsDone,
                onClick = { onOpenStage(StudioStage.ASSETS) },
            )
            StudioRowDivider()
            StudioListRow(
                title = "Voiceover",
                done = project.voiceDone,
                onClick = { onOpenStage(StudioStage.VOICE) },
            )
            StudioRowDivider()
            StudioListRow(
                title = "Render",
                done = project.renderDone,
                onClick = { onOpenStage(StudioStage.RENDER) },
            )
            StudioRowDivider()
        }
    }
}

