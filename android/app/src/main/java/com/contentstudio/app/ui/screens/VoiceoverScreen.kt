package com.contentstudio.app.ui.screens

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.components.StudioProject
import com.contentstudio.app.ui.components.loadStudioProject
import com.contentstudio.app.ui.components.workspaceAudioFile
import com.contentstudio.app.ui.theme.StudioCard
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioIconButton
import com.contentstudio.app.ui.theme.StudioInlineMessage
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSecondaryButton
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextField
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

private val VOICES = listOf(
    "id-ID-ArdiNeural",
    "id-ID-GadisNeural",
    "en-US-BrianMultilingualNeural",
)

@Composable
fun VoiceoverScreen(
    workspace: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var project by remember { mutableStateOf(StudioProject(name = workspace)) }
    var text by remember { mutableStateOf("") }
    var voice by remember { mutableStateOf(VOICES.first()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showVoices by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { loadStudioProject(workspace) }
            project = loaded
            if (text.isBlank()) text = loaded.script
        }
    }

    LaunchedEffect(workspace) { reload() }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { player?.release() }
            player = null
        }
    }

    fun togglePlay() {
        val current = player
        if (current != null && playing) {
            current.pause()
            playing = false
            return
        }
        val path = com.contentstudio.app.ui.components.workspaceFilePath(workspace, project.voFile)
        if (path.isBlank()) return
        val media = current ?: MediaPlayer().also { created ->
            runCatching {
                created.setDataSource(path)
                created.prepare()
            }.onFailure {
                created.release()
                error = "Audio tidak dapat diputar"
                return
            }
            created.setOnCompletionListener { playing = false }
            player = created
        }
        media.start()
        playing = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        StudioTopBar(title = "Voiceover", onBack = onBack)
        StudioRowDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(DS.Space16),
            verticalArrangement = Arrangement.spacedBy(DS.Space12),
        ) {
            StudioListRow(
                title = "Suara",
                subtitle = voice,
                onClick = { showVoices = true },
            )

            StudioTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = "Teks voiceover",
                singleLine = false,
                minLines = 6,
                maxLines = 14,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                StudioPrimaryButton(
                    text = if (busy) "Memproses" else "Buat",
                    enabled = !busy && text.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                LinuxRuntimeManager.generateTts(workspace, text, voice)
                            }
                            busy = false
                            if (result.optString("status") == "error") {
                                error = result.optString("error", "Gagal membuat voiceover")
                            } else {
                                reload()
                                runCatching { player?.release() }
                                player = null
                                playing = false
                            }
                        }
                    },
                )
                StudioSecondaryButton(
                    text = if (busy) "Memproses" else "Mastering",
                    enabled = !busy && project.voFile.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                LinuxRuntimeManager.masterAudio(workspace, project.voFile, "podcast")
                            }
                            busy = false
                            if (result.optString("status") == "error") {
                                error = result.optString("error", "Gagal mastering audio")
                            } else {
                                reload()
                            }
                        }
                    },
                )
            }

            val voFileName = project.voFile.substringAfterLast('/')
            if (project.voFile.isNotBlank()) {
                StudioCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DS.Space10),
                    ) {
                        StudioIconButton(
                            icon = if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = if (playing) "Jeda" else "Putar",
                            onClick = { togglePlay() },
                            tint = DS.TextPrimary,
                        )
                        Text(
                            text = voFileName,
                            style = DS.TypeBodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (workspaceAudioFile(workspace, project.voFile).exists()) "Siap" else "Kosong",
                            style = DS.TypeLabel,
                        )
                    }
                }
            }

            if (error != null) {
                StudioInlineMessage(text = error.orEmpty())
            }
        }
    }

    if (showVoices) {
        StudioSheet(onDismiss = { showVoices = false }) {
            StudioSheetTitle(title = "Suara")
            VOICES.forEach { option ->
                StudioListRow(
                    title = option.substringBefore('-', option),
                    subtitle = option,
                    done = option == voice,
                    onClick = {
                        voice = option
                        showVoices = false
                    },
                )
            }
        }
    }
}
