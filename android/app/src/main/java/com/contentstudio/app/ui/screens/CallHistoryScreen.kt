package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.contentstudio.app.runtime.CallHistoryEntry
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

/**
 * Pengaturan → Agen → Riwayat panggilan: 100 panggilan terakhir.
 * Kunci API tidak pernah ditampilkan maupun disalin.
 */
@Composable
fun CallHistoryScreen(onBack: () -> Unit) {
    var entries by remember { mutableStateOf<List<CallHistoryEntry>>(emptyList()) }
    var summary by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) { StudioProjectsRepository.callHistory() }
        entries = loaded
        summary = withContext(Dispatchers.IO) { StudioProjectsRepository.callHistorySummary() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(title = "Riwayat panggilan", onBack = onBack)
        StudioRowDivider()
        StudioTextAction(
            text = if (copied) "Ringkasan disalin" else "Salin ringkasan teks",
            modifier = Modifier.padding(horizontal = DS.Space8),
            onClick = {
                clipboard.setText(AnnotatedString(summary))
                copied = true
            },
        )
        StudioRowDivider()
        if (entries.isEmpty()) {
            Text(
                text = "Belum ada panggilan model.",
                style = DS.TypeMeta,
                color = DS.TextMuted,
                modifier = Modifier.padding(DS.Space16),
            )
        }
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
            items(entries) { entry ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DS.Space16, vertical = DS.Space10),
                    verticalArrangement = Arrangement.spacedBy(DS.Space2),
                ) {
                    Text(
                        text = listOf(entry.provider, entry.model).filter { it.isNotBlank() }
                            .joinToString(" · "),
                        style = DS.TypeLabel,
                    )
                    Text(
                        text = buildString {
                            append(entry.at)
                            if (entry.taskType.isNotBlank()) append(" · ${entry.taskType}")
                            append(" · ${entry.tokens} token")
                            append(" · ${entry.status}")
                            append(" · ${entry.latencyMs} ms")
                        },
                        style = DS.TypeMeta,
                        color = DS.TextSecondary,
                    )
                    if (entry.reason.isNotBlank()) {
                        Text(text = entry.reason, style = DS.TypeMeta, color = DS.TextMuted)
                    }
                }
                StudioRowDivider()
            }
        }
    }
}
