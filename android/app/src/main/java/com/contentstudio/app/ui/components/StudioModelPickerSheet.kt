package com.contentstudio.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.HubSettingsSnapshot
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.theme.StudioChoiceRow
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import com.contentstudio.app.ui.theme.StudioDesignSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val DS = StudioDesignSystem

/** Pemilih model aktif: Auto atau model BYOK yang sudah terverifikasi. */
@Composable
fun StudioModelPickerSheet(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<HubSettingsSnapshot?>(null) }
    var saving by remember { mutableStateOf(false) }
    val activeProvider = ChatController.hubProvider.value
    val activeModel = ChatController.hubModel.value

    LaunchedEffect(Unit) {
        snapshot = withContext(Dispatchers.IO) { LinuxRuntimeManager.getHubModels() }
    }

    fun select(provider: String, model: String) {
        if (saving) return
        saving = true
        ChatController.setHubSelection(provider, model, ChatController.hubEffort.value)
        scope.launch {
            withContext(Dispatchers.IO) {
                LinuxRuntimeManager.saveHubSettings(
                    JSONObject().apply {
                        put("active_provider", provider)
                        put("active_model", model)
                        put("reasoning_effort", ChatController.hubEffort.value)
                        put("auto_fallback", true)
                    },
                )
            }
            saving = false
            onDismiss()
        }
    }

    StudioSheet(onDismiss = onDismiss) {
        StudioSheetTitle(title = "Model")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = DS.SheetMaxHeight)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(DS.Space6),
        ) {
            StudioChoiceRow(
                label = "Auto",
                selected = activeProvider == "auto",
                onClick = { select("auto", "smart-auto") },
            )
            val providers = snapshot?.providers.orEmpty()
                .filter { it.id in VERIFIED_PROVIDERS && it.configured }
            providers.forEach { provider ->
                Text(
                    text = provider.label.ifBlank { provider.id },
                    style = DS.TypeLabel,
                    modifier = Modifier.padding(top = DS.Space8, bottom = DS.Space2),
                )
                provider.models.forEach { model ->
                    StudioChoiceRow(
                        label = model.label.ifBlank { model.id },
                        selected = activeProvider == provider.id && activeModel == model.id,
                        onClick = { select(provider.id, model.id) },
                    )
                }
                if (provider.models.isEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Belum ada model",
                            style = DS.TypeMeta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        StudioTextAction(
            text = "API Keys",
            onClick = {
                onDismiss()
                onOpenSettings()
            },
            tint = DS.TextSecondary,
        )
    }
}

private val VERIFIED_PROVIDERS = setOf("antigravity", "gemini", "groq", "openrouter", "custom")

