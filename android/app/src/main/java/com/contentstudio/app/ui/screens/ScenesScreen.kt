package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.ui.components.StudioActions
import com.contentstudio.app.ui.components.StudioScene
import com.contentstudio.app.ui.components.loadStudioProject
import com.contentstudio.app.ui.components.updateScene
import com.contentstudio.app.ui.theme.StudioCard
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioActionProgress
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioInlineMessage
import com.contentstudio.app.ui.theme.StudioKeyError
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioStatusDot
import com.contentstudio.app.ui.theme.StudioTextField
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun ScenesScreen(
    workspace: String,
    onBack: () -> Unit,
    onOpenApiKeys: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var scenes by remember { mutableStateOf<List<StudioScene>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<StudioScene?>(null) }

    fun reload() {
        scope.launch {
            val project = withContext(Dispatchers.IO) { loadStudioProject(workspace) }
            scenes = project.scenes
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
        StudioTopBar(title = "Scene", onBack = onBack)
        StudioRowDivider()

        if (loaded && scenes.isEmpty()) {
            StudioEmptyState(
                text = "Belum ada scene.",
                actionLabel = "Kembali",
                onAction = onBack,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(DS.Space16),
                verticalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                items(scenes, key = { it.index }) { scene ->
                    StudioCard(onClick = { editing = scene }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                        ) {
                            StudioStatusDot(done = scene.visual.isNotBlank())
                            Text(
                                text = "${scene.index + 1}",
                                style = DS.TypeLabel,
                            )
                            Text(
                                text = scene.title.ifBlank { "Scene ${scene.index + 1}" },
                                style = DS.TypeHeader,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${scene.duration.toInt()}s",
                                style = DS.TypeMeta,
                            )
                        }
                        if (scene.narration.isNotBlank()) {
                            Text(
                                text = scene.narration,
                                style = DS.TypeBodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = DS.Space6),
                            )
                        }
                    }
                }
            }
        }
    }

    val scene = editing
    if (scene != null) {
        var prompt by remember(scene.index) { mutableStateOf(scene.prompt) }
        var busy by remember(scene.index) { mutableStateOf(false) }
        var error by remember(scene.index) { mutableStateOf<String?>(null) }
        var keyError by remember(scene.index) { mutableStateOf<String?>(null) }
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
            if (keyError != null) StudioKeyError(
                provider = keyError.orEmpty(),
                onOpenApiKeys = onOpenApiKeys,
            )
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
                        keyError = null
                        scope.launch {
                            val result = StudioActions.regenerateScene(
                                workspace = workspace,
                                sceneId = scene.id,
                                prompt = prompt,
                            )
                            busy = false
                            if (result.isOk) {
                                editing = null
                                reload()
                            } else {
                                keyError = StudioActions.missingKeyProvider(result)
                                if (keyError == null) error = StudioActions.errorOf(result)
                            }
                        }
                    },
                )
                StudioPrimaryButton(
                    text = "Simpan",
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val index = scene.index
                        editing = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                updateScene(workspace, index, prompt = prompt)
                            }
                            reload()
                        }
                    },
                )
            }
        }
    }
}
