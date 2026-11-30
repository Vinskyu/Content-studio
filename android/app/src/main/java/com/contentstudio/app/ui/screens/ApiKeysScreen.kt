package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.contentstudio.app.runtime.HubSettingsSnapshot
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioInlineMessage
import com.contentstudio.app.ui.theme.StudioListRow
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioTextField
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

private data class ProviderEntry(val id: String, val label: String)

// Hanya provider resmi. Tidak ada perantara atau router pihak ketiga.
private val PROVIDERS = listOf(
    ProviderEntry("gemini", "Gemini"),
    ProviderEntry("groq", "Groq"),
    ProviderEntry("openrouter", "OpenRouter"),
)

@Composable
fun ApiKeysScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<HubSettingsSnapshot?>(null) }
    var editing by remember { mutableStateOf<ProviderEntry?>(null) }
    var testing by remember { mutableStateOf<String?>(null) }
    var testResult by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            snapshot = withContext(Dispatchers.IO) { LinuxRuntimeManager.getHubModels() }
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        StudioTopBar(title = "API Keys", onBack = onBack)
        StudioRowDivider()

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(PROVIDERS, key = { it.id }) { provider ->
                val masked = snapshot?.keysMasked?.get(provider.id).orEmpty()
                StudioListRow(
                    title = provider.label,
                    subtitle = masked.ifBlank { "Belum diisi" },
                    done = snapshot?.configured?.get(provider.id) == true,
                    onClick = { editing = provider },
                    trailing = {
                        StudioTextAction(
                            text = if (testing == provider.id) "Menguji" else "Tes model",
                            enabled = testing == null,
                            onClick = {
                                testing = provider.id
                                testResult = null
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        com.contentstudio.app.runtime.StudioProjectsRepository.testModel(provider.id)
                                    }
                                    testing = null
                                    testResult = if (result.ok) {
                                        buildString {
                                            append("Model: ").append(result.reportedModel.ifBlank { result.requestedModel })
                                            append(" · ").append(result.latencyMs).append(" ms")
                                            if (result.resultText.isNotBlank()) append(" · \"").append(result.resultText.take(80)).append("\"")
                                            if (result.mismatch) append(" · model berbeda dari yang diminta")
                                        }
                                    } else {
                                        "Gagal: ${result.error.ifBlank { "provider tidak merespons" }}"
                                    }
                                    editing = provider
                                }
                            },
                        )
                    },
                )
                StudioRowDivider()
            }
        }
    }

    val provider = editing
    if (provider != null) {
        var key by remember(provider.id) { mutableStateOf("") }
        var baseUrl by remember(provider.id) { mutableStateOf("") }
        var modelId by remember(provider.id) { mutableStateOf("") }
        var busy by remember(provider.id) { mutableStateOf(false) }
        var message by remember(provider.id) { mutableStateOf<String?>(null) }

        StudioSheet(onDismiss = { editing = null }) {
            StudioSheetTitle(title = provider.label)
            StudioTextField(
                value = key,
                onValueChange = { key = it },
                placeholder = "API key",
            )
            if (provider.id == "custom") {
                StudioTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    placeholder = "Base URL",
                )
                StudioTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    placeholder = "Model ID",
                )
            }
            if (message != null) {
                StudioInlineMessage(text = message.orEmpty())
            }
            if (testResult != null) {
                Text(text = testResult.orEmpty(), style = DS.TypeMeta)
            }
            StudioPrimaryButton(
                text = if (busy) "Memverifikasi" else "Tes & simpan",
                enabled = key.isNotBlank() && !busy,
                modifier = Modifier.fillMaxWidth().padding(top = DS.Space4),
                onClick = {
                    busy = true
                    message = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            StudioRepository.testAndSaveProvider(
                                provider = provider.id,
                                apiKey = key,
                                baseUrl = baseUrl,
                                modelId = modelId,
                            )
                        }
                        busy = false
                        if (result.optBoolean("ok", false)) {
                            key = ""
                            editing = null
                            reload()
                        } else {
                            message = result.optString("error", "Verifikasi gagal")
                        }
                    }
                },
            )
        }
    }
}
