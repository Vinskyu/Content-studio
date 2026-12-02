package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import com.contentstudio.app.runtime.HubSettingsSnapshot
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioProjectsRepository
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

private data class ApiProviderEntry(
    val id: String,
    val label: String,
    val keyHint: String,
    val freeNoCard: Boolean,
)

private val API_KEY_PROVIDERS = listOf(
    ApiProviderEntry("groq", "Groq", "gsk_...", true),
    ApiProviderEntry("gemini", "Gemini API", "AIza...", true),
    ApiProviderEntry("openrouter", "OpenRouter (:free)", "sk-or-v1-...", true),
    ApiProviderEntry("cloudflare", "Cloudflare Workers AI", "ACCOUNT_ID:TOKEN", true),
    ApiProviderEntry("nvidia", "NVIDIA NIM", "nvapi-...", false),
    ApiProviderEntry("cohere", "Cohere", "API key Cohere", false),
)

@Composable
fun ApiKeysScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<HubSettingsSnapshot?>(null) }
    var editing by remember { mutableStateOf<ApiProviderEntry?>(null) }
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
            .background(DS.BgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        StudioTopBar(title = "API Keys", subtitle = "Kunci provider resmi", onBack = onBack)
        StudioRowDivider()

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(API_KEY_PROVIDERS, key = { it.id }) { provider ->
                val masked = snapshot?.keysMasked?.get(provider.id).orEmpty()
                val freeTag = if (provider.freeNoCard) "100% Gratis tanpa kartu kredit" else "Opsional"
                val subtitle = buildString {
                    append(if (masked.isBlank()) "Format: ${provider.keyHint}" else masked)
                    append(" · ")
                    append(freeTag)
                }
                StudioListRow(
                    title = provider.label,
                    subtitle = subtitle,
                    done = snapshot?.configured?.get(provider.id) == true,
                    onClick = { editing = provider },
                    trailing = {
                        StudioTextAction(
                            text = if (testing == provider.id) "Menguji" else "Uji Kunci",
                            enabled = testing == null,
                            onClick = {
                                testing = provider.id
                                testResult = null
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        StudioProjectsRepository.testModel(provider.id)
                                    }
                                    testing = null
                                    testResult = if (result.ok) {
                                        buildString {
                                            append("Model: ").append(result.reportedModel.ifBlank { result.requestedModel })
                                            append(" · ").append(result.latencyMs).append(" ms")
                                            if (result.resultText.isNotBlank()) append(" · \"").append(result.resultText.take(80)).append("\"")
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
        var busy by remember(provider.id) { mutableStateOf(false) }
        var message by remember(provider.id) { mutableStateOf<String?>(null) }

        StudioSheet(onDismiss = { editing = null }) {
            StudioSheetTitle(title = provider.label)
            Text(
                text = "Petunjuk format: ${provider.keyHint}" +
                    if (provider.freeNoCard) " (100% Gratis tanpa kartu kredit)" else "",
                style = DS.TypeMeta,
                color = DS.TextMuted,
            )
            StudioTextField(
                value = key,
                onValueChange = { key = it },
                placeholder = provider.keyHint,
            )
            if (message != null) {
                StudioInlineMessage(text = message.orEmpty())
            }
            if (testResult != null) {
                Text(text = testResult.orEmpty(), style = DS.TypeMeta, color = DS.TextSecondary)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = DS.Space4),
                horizontalArrangement = Arrangement.spacedBy(DS.Space8),
            ) {
                StudioPrimaryButton(
                    text = if (busy) "Memverifikasi" else "Uji Kunci & Simpan",
                    enabled = key.isNotBlank() && !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        busy = true
                        message = null
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                val payload = org.json.JSONObject().put(
                                    "keys",
                                    org.json.JSONObject().put(provider.id, key.trim()),
                                )
                                LinuxRuntimeManager.saveHubSettings(payload).optString("status") == "ok"
                            }
                            busy = false
                            if (ok) {
                                reload()
                                StudioRepository.refreshModels()
                                editing = null
                            } else {
                                message = "Kunci tidak diterima atau gagal diverifikasi ke server."
                            }
                        }
                    },
                )
            }
        }
    }
}
