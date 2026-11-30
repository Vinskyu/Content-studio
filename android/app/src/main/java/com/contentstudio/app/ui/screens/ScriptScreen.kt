package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.components.StudioActions
import com.contentstudio.app.ui.theme.StudioActionProgress
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioInlineMessage
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun ScriptScreen(
    workspace: String,
    onBack: () -> Unit,
    onOpenScenes: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var script by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(workspace) {
        val text = withContext(Dispatchers.IO) {
            LinuxRuntimeManager.readWorkspaceTextFile(workspace, "scripts/main.txt").getOrNull()
        }
        script = text.orEmpty()
        loaded = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        StudioTopBar(
            title = "Naskah",
            onBack = onBack,
            actions = {
                StudioTextAction(
                    text = "Pecah scene",
                    enabled = script.isNotBlank() && !busy,
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            val saved = StudioActions.saveScript(workspace, script)
                            if (!saved.isOk) {
                                busy = false
                                error = StudioActions.errorOf(saved)
                                return@launch
                            }
                            val split = StudioActions.splitScenes(workspace)
                            busy = false
                            if (split.isOk) {
                                onOpenScenes()
                            } else {
                                error = StudioActions.errorOf(split)
                            }
                        }
                    },
                )
            },
        )
        StudioRowDivider()
        if (busy) StudioActionProgress()
        if (error != null) StudioInlineMessage(text = error.orEmpty())

        if (loaded && script.isBlank()) {
            Text(
                text = "Naskah masih kosong.",
                style = DS.TypeBodySmall,
                modifier = Modifier.padding(DS.Space16),
            )
        }

        BasicTextField(
            value = script,
            onValueChange = { script = it },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(DS.Space16),
            textStyle = DS.TypeBody,
            cursorBrush = SolidColor(DS.TextPrimary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(DS.ShapeInput)
                        .background(DS.BgSurface)
                        .padding(DS.Space16),
                ) {
                    if (script.isEmpty()) {
                        Text(text = "Naskah", style = DS.TypeBody, color = DS.TextMuted)
                    }
                    inner()
                }
            },
        )
    }
}
