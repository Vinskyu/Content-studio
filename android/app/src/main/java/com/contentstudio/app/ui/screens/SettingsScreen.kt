package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.components.StudioBottomBar
import com.contentstudio.app.ui.components.StudioRootTab
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioStatusDot
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

@Composable
fun SettingsScreen(
    onBack: (() -> Unit)? = null,
    onOpenApiKeys: () -> Unit,
    onOpenCallHistory: () -> Unit = {},
    onOpenAgentDiagnostics: () -> Unit = {},
    onSelectTab: (StudioRootTab) -> Unit = {},
) {
    val context = LocalContext.current
    val status by StudioRepository.runtimeStatus.collectAsState()
    val coreSha by LinuxRuntimeManager.coreSha256.collectAsState()
    var showRuntime by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { StudioRepository.refreshRuntime() }
        withContext(Dispatchers.IO) { StudioRepository.refreshModels() }
    }

    Scaffold(
        containerColor = DS.BgCanvas,
        bottomBar = {
            StudioBottomBar(
                selected = StudioRootTab.SETTINGS,
                onSelect = onSelectTab,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .background(DS.BgCanvas),
        ) {
            StudioTopBar(title = "Pengaturan", onBack = onBack)
            StudioRowDivider()

            StudioListRow(
                title = "Agen & Model",
                subtitle = "Status provider utama, opsional CLI, dan tes nyata",
                onClick = onOpenAgentDiagnostics,
            )
            StudioRowDivider()
            StudioListRow(
                title = "API Keys",
                subtitle = "Kunci gratis tanpa kartu kredit dan Cloudflare ACCOUNT_ID:TOKEN",
                onClick = onOpenApiKeys,
            )
            StudioRowDivider()
            StudioListRow(
                title = "Runtime & Penyimpanan",
                subtitle = if (status.bridgeReady) "Aktif" else "Nonaktif",
                onClick = { showRuntime = true },
                trailing = { StudioStatusDot(done = status.bridgeReady) },
            )
            StudioRowDivider()
            StudioListRow(
                title = "Riwayat Panggilan",
                subtitle = "100 panggilan terakhir (kunci tersensor)",
                onClick = onOpenCallHistory,
            )
            StudioRowDivider()
            Box(modifier = Modifier.weight(1f))
        }
    }

    if (showRuntime) {
        StudioSheet(onDismiss = { showRuntime = false }) {
            StudioSheetTitle(title = "Runtime & Penyimpanan")
            Column(verticalArrangement = Arrangement.spacedBy(DS.Space10)) {
                RuntimeLine("Status /health", if (status.bridgeReady) "Aktif" else "Terputus")
                RuntimeLine("Server lokal", if (status.serverRunning) "Berjalan" else "Berhenti")
                RuntimeLine("Port", status.port.toString())
                RuntimeLine("core_sha256", if (coreSha.isNotBlank()) coreSha.take(16) else "—")
                if (!status.lastError.isNullOrBlank()) {
                    RuntimeLine("Error", status.lastError.orEmpty())
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = DS.Space8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                StudioStatusDot(done = status.bridgeReady)
                Text(
                    text = if (status.bridgeReady) "Terhubung" else "Terputus",
                    style = DS.TypeMeta,
                )
            }
            Button(
                onClick = {
                    showRuntime = false
                    LinuxRuntimeManager.startSetup(context, forceRetry = true)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = DS.Space12)
                    .heightIn(min = DS.TouchTarget),
                shape = DS.ShapeButton,
                colors = ButtonDefaults.buttonColors(
                    containerColor = DS.Accent,
                    contentColor = DS.TextOnLight,
                ),
            ) {
                Text(
                    text = "Perbaiki / Unduh Ulang Runtime",
                    style = DS.TypeHeader,
                    color = DS.TextOnLight,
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
