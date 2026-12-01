package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.theme.StudioChoiceRow
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioStatusDot
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun SettingsScreen(
    onBack: (() -> Unit)? = null,
    onOpenApiKeys: () -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenVoiceover: () -> Unit,
    onOpenCallHistory: () -> Unit = {},
    onOpenAgentDiagnostics: () -> Unit = {},
    onSelectTab: (com.contentstudio.app.ui.components.StudioRootTab) -> Unit = {},
) {
    val status by StudioRepository.runtimeStatus.collectAsState()
    val models by StudioRepository.modelsState.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var showRuntime by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { StudioRepository.refreshRuntime() }
        withContext(Dispatchers.IO) { StudioRepository.refreshModels() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(title = "Pengaturan", onBack = onBack)
        StudioRowDivider()

        StudioListRow(
            title = "Agen",
            subtitle = "Status provider dan model terpilih",
            onClick = onOpenAgentDiagnostics,
        )
        StudioRowDivider()
        StudioListRow(
            title = "API Keys",
            onClick = onOpenApiKeys,
        )
        StudioRowDivider()
        StudioListRow(
            title = "Runtime",
            subtitle = if (status.bridgeReady) "Aktif" else "Nonaktif",
            onClick = { showRuntime = true },
            trailing = { StudioStatusDot(done = status.bridgeReady) },
        )
        StudioRowDivider()
        StudioListRow(
            title = "Voiceover cepat",
            onClick = onOpenVoiceover,
        )
        StudioRowDivider()
        StudioListRow(
            title = "Riwayat panggilan",
            subtitle = "Agen · 100 panggilan terakhir",
            onClick = onOpenCallHistory,
        )
        StudioRowDivider()
        StudioListRow(
            title = "Ekstensi",
            onClick = onOpenExtensions,
        )
        StudioRowDivider()
        Box(modifier = Modifier.weight(1f))
        com.contentstudio.app.ui.components.StudioBottomBar(
            selected = com.contentstudio.app.ui.components.StudioRootTab.SETTINGS,
            onSelect = onSelectTab,
        )
    }

    if (showRuntime) {
        StudioSheet(onDismiss = { showRuntime = false }) {
            StudioSheetTitle(title = "Runtime")
            Column(verticalArrangement = Arrangement.spacedBy(DS.Space10)) {
                RuntimeLine("Server", if (status.serverRunning) "Berjalan" else "Berhenti")
                RuntimeLine("Bridge", if (status.bridgeReady) "Siap" else "Belum siap")
                RuntimeLine("Port", status.port.toString())
                RuntimeLine("Proyek", status.activeWorkspace.ifBlank { "—" })
                if (!status.lastError.isNullOrBlank()) {
                    RuntimeLine("Error", status.lastError.orEmpty())
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StudioStatusDot(done = status.bridgeReady)
                Text(
                    text = if (status.bridgeReady) "Terhubung" else "Terputus",
                    style = DS.TypeMeta,
                    modifier = Modifier,
                )
            }
        }
    }
}

@Composable
internal fun RuntimeLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = DS.TypeBodySmall)
        Text(text = value, style = DS.TypeMeta, maxLines = 1)
    }
}
