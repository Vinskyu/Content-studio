package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.runtime.WorkspaceSummary
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun ProjectsScreen(
    onSelectTab: (StudioTab) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProject: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val workspaces by StudioRepository.workspaces.collectAsState()
    var showCreate by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { StudioRepository.refreshWorkspaces() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        StudioTabHeader(
            title = "Proyek",
            selectedTab = StudioTab.PROJECTS,
            onSelectTab = onSelectTab,
            onOpenSettings = onOpenSettings,
            action = {
                StudioTextAction(text = "Baru", onClick = { showCreate = true })
            },
        )

        if (workspaces.isEmpty()) {
            StudioEmptyState(
                text = "Belum ada proyek.",
                actionLabel = "Buat proyek",
                onAction = { showCreate = true },
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(workspaces, key = { it.name }) { workspace ->
                    StudioListRow(
                        title = workspace.name,
                        subtitle = stageLabel(workspace),
                        onClick = { onOpenProject(workspace.name) },
                    )
                    StudioRowDivider()
                }
            }
        }
    }

    if (showCreate) {
        StudioSheet(onDismiss = { showCreate = false }) {
            StudioSheetTitle(title = "Proyek baru")
            StudioTextField(
                value = newName,
                onValueChange = { newName = it },
                placeholder = "Nama proyek",
            )
            StudioPrimaryButton(
                text = if (creating) "Membuat" else "Buat",
                enabled = newName.isNotBlank() && !creating,
                onClick = {
                    creating = true
                    val name = newName.trim()
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            StudioRepository.createWorkspace(name)
                        }
                        creating = false
                        if (result.optString("status") != "error") {
                            newName = ""
                            showCreate = false
                            onOpenProject(name)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = DS.Space4),
            )
        }
    }
}

internal fun stageLabel(workspace: WorkspaceSummary): String = when (workspace.stage) {
    "script" -> "Naskah"
    "scenes", "scene" -> "Scene"
    "assets", "media", "bahan" -> "Bahan"
    "voice", "voiceover", "audio" -> "Voiceover"
    "render", "rendering", "done" -> "Render"
    else -> workspace.stage.replaceFirstChar { it.uppercase() }
}
