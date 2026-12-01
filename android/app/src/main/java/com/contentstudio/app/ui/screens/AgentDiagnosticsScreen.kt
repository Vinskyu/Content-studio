package com.contentstudio.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.contentstudio.app.runtime.AgentDiagnostics
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioEmptyState
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioStatusDot
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

/**
 * K5: Pengaturan -> Agen. Status tiap provider (siap, belum login, tanpa kunci,
 * limit sampai HH.MM), alasan model terpilih, dan tombol Salin diagnosa.
 */
@Composable
fun AgentDiagnosticsScreen(
    project: String = "",
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(AgentDiagnostics()) }
    var loading by remember { mutableStateOf(true) }

    fun reload() {
        scope.launch {
            loading = true
            state = withContext(Dispatchers.IO) {
                StudioProjectsRepository.agentDiagnostics(project)
            }
            loading = false
        }
    }

    LaunchedEffect(project) { reload() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(title = "Agen", subtitle = "Status provider", onBack = onBack)
        StudioRowDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            if (loading) {
                Column(modifier = Modifier.padding(DS.Space16)) {
                    Text(text = "Memeriksa provider…", style = DS.TypeBodySmall)
                }
            } else if (state.error != null || state.providers.isEmpty()) {
                StudioEmptyState(
                    text = state.error ?: "Diagnosa belum tersedia.",
                    actionLabel = "Coba lagi",
                    onAction = { reload() },
                )
            } else {
                state.providers.forEach { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = DS.Space16, vertical = DS.Space12),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                    ) {
                        StudioStatusDot(done = row.ready)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = row.name, style = DS.TypeHeader)
                            Text(
                                text = "${row.status} · ${row.models} model",
                                style = DS.TypeMeta,
                            )
                        }
                    }
                    StudioRowDivider()
                }

                Column(modifier = Modifier.padding(DS.Space16)) {
                    Text(text = "MODEL TERPILIH", style = DS.TypeLabel)
                    Text(
                        text = state.chosenReason.ifBlank { "Belum ada pilihan." },
                        style = DS.TypeBodySmall,
                        modifier = Modifier.padding(top = DS.Space4),
                    )
                }
            }
        }

        StudioRowDivider()
        Column(modifier = Modifier.padding(DS.Space16)) {
            StudioPrimaryButton(
                text = "Salin diagnosa",
                enabled = state.text.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                        as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Diagnosa agen", state.text))
                    Toast.makeText(context, "Diagnosa disalin", Toast.LENGTH_SHORT).show()
                },
            )
            StudioPrimaryButton(
                text = "Periksa ulang",
                modifier = Modifier.fillMaxWidth().padding(top = DS.Space8),
                onClick = { reload() },
            )
        }
    }
}
