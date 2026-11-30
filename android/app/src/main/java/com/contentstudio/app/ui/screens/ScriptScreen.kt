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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.theme.StudioDesignSystem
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
    onOpenChat: () -> Unit,
) {
    var script by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }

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
                    enabled = script.isNotBlank(),
                    onClick = {
                        val prompt = buildString {
                            append("Pecah naskah menjadi adegan untuk proyek ")
                            append(workspace)
                            append(".\n\n")
                            append(script)
                        }
                        if (ChatController.sendMessage(prompt, workspace)) onOpenChat()
                    },
                )
            },
        )
        StudioRowDivider()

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
