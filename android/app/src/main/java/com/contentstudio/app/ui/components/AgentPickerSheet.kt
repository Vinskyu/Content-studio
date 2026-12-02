package com.contentstudio.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.contentstudio.app.runtime.AgentHubState
import com.contentstudio.app.runtime.AgentInfo
import com.contentstudio.app.runtime.AgentModel
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.ui.theme.StudioActionProgress
import com.contentstudio.app.ui.theme.StudioChoiceRow
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

/**
 * Sheet [Agent · Model] dengan SATU sakelar "Auto gratis" per proyek.
 *
 * ON: daftar model disembunyikan; hanya ringkasan model gratis per tier,
 * model yang dipakai, dan peringatan bila alternatif gratis kurang dari dua.
 * OFF: daftar penuh dengan lencana Gratis/Berbayar/Belum terbukti gratis,
 * konfirmasi sekali untuk model berbayar, dan pilihan tingkat pemikiran.
 */
@Composable
fun AgentPickerSheet(
    project: String,
    onDismiss: () -> Unit,
    onSelectionChanged: (String, String) -> Unit,
    onOpenApiKeys: () -> Unit = {},
) {
    var hub by remember { mutableStateOf(AgentHubState()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedAgent by remember { mutableStateOf(ChatController.hubProvider.value) }
    var selectedModel by remember { mutableStateOf(ChatController.hubModel.value) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf("") }
    var autoFree by remember { mutableStateOf(true) }
    var thinking by remember { mutableStateOf("auto") }
    var pendingPaid by remember { mutableStateOf<Pair<String, AgentModel>?>(null) }

    fun applyState(state: AgentHubState) {
        hub = state
        error = state.error
        autoFree = state.autoFree
        thinking = state.thinking
    }

    LaunchedEffect(project) {
        val state = withContext(Dispatchers.IO) { StudioProjectsRepository.refreshAgents(project) }
        applyState(state)
        if (project.isNotBlank()) {
            val (agent, model) = withContext(Dispatchers.IO) {
                StudioProjectsRepository.loadAgentSelection(project)
            }
            selectedAgent = agent
            selectedModel = model
        }
        loading = false
    }

    fun persist(agent: String, model: String, freeMode: Boolean, level: String,
                confirmPaid: Boolean = false, close: Boolean = false) {
        autoFree = freeMode
        thinking = level
        selectedAgent = agent
        selectedModel = model
        // Selalu sinkronkan state aktif + simpan global agar tidak kembali ke
        // Auto setelah layar ditutup atau aplikasi dimulai ulang.
        if (freeMode) {
            ChatController.setHubSelection("auto", "smart-auto", ChatController.hubEffort.value)
            onSelectionChanged("auto", "")
        } else {
            ChatController.setHubSelection(agent, model.ifBlank { "smart-auto" }, ChatController.hubEffort.value)
            onSelectionChanged(agent, model)
        }
        if (project.isNotBlank()) {
            kotlinx.coroutines.MainScope().launch(Dispatchers.IO) {
                StudioProjectsRepository.saveAgentOptions(
                    project, agent, model, freeMode, level, confirmPaid,
                )
            }
        }
        if (close) onDismiss()
    }

    fun choose(agent: String, model: AgentModel) {
        val confirmed = hub.paidConfirmed.contains("${agent}/${model.id}")
        if (model.freeClass == "paid" && !confirmed) {
            pendingPaid = agent to model
            return
        }
        persist(agent, model.id, false, thinking, close = true)
    }

    if (pendingPaid != null) {
        val (agentId, model) = pendingPaid!!
        AlertDialog(
            onDismissRequest = { pendingPaid = null },
            title = { Text("Model berbayar") },
            text = { Text("Model ini mungkin menagih ke akunmu di provider.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingPaid = null
                    persist(agentId, model.id, false, thinking, confirmPaid = true, close = true)
                }) { Text("Pakai model ini") }
            },
            dismissButton = {
                TextButton(onClick = { pendingPaid = null }) { Text("Batal") }
            },
        )
    }

    StudioSheet(onDismiss = onDismiss) {
        StudioSheetTitle(
            title = "Agent · Model",
            subtitle = if (autoFree) "Hanya model gratis yang dipilih otomatis"
            else "Pilihan manual, tanpa perpindahan otomatis",
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = "Auto gratis", style = DS.TypeLabel)
            Switch(
                checked = autoFree,
                onCheckedChange = { checked ->
                    persist(selectedAgent, selectedModel, checked, thinking)
                },
            )
        }

        StudioTextAction(
            text = if (refreshing) "Menyegarkan..." else "Segarkan daftar model",
            enabled = !refreshing,
            onClick = {
                refreshing = true
                refreshError = ""
                kotlinx.coroutines.MainScope().launch(Dispatchers.IO) {
                    val message = StudioProjectsRepository.refreshModels()
                    val state = StudioProjectsRepository.refreshAgents(project)
                    withContext(Dispatchers.Main) {
                        applyState(state)
                        if (message.isNotBlank()) refreshError = message
                        refreshing = false
                    }
                }
            },
        )
        if (refreshError.isNotBlank()) {
            Text(text = refreshError, style = DS.TypeMeta, color = DS.TextMuted)
        }
        if (loading) StudioActionProgress()
        error?.let {
            Text(text = it, style = DS.TypeMeta, color = DS.AccentDanger)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(DS.Space4),
        ) {
            if (autoFree) {
                val tiers = hub.freePerTier.entries.joinToString(", ") { "${it.key}: ${it.value}" }
                Text(
                    text = "${hub.freeReady} model gratis siap" +
                        if (tiers.isNotBlank()) " · $tiers" else "",
                    style = DS.TypeLabel,
                )
                Text(
                    text = if (selectedModel.isNotBlank())
                        "Dipakai: ${selectedAgent.ifBlank { "auto" }} · $selectedModel"
                    else "Dipakai: Auto (dipilih per tugas)",
                    style = DS.TypeMeta,
                    color = DS.TextMuted,
                )
                hub.freeWarnings.forEach { warning ->
                    Text(text = warning, style = DS.TypeMeta, color = DS.AccentDanger)
                }
                Text(
                    text = "Model berbayar dan yang belum terbukti gratis tidak pernah dipilih.",
                    style = DS.TypeMeta,
                    color = DS.TextMuted,
                )
            } else {
                StudioChoiceRow(
                    label = "Auto",
                    selected = selectedAgent == "auto",
                    onClick = { persist("auto", "", false, thinking, close = true) },
                )
                hub.agents.forEach { agent: AgentInfo ->
                    Column(modifier = Modifier.padding(top = DS.Space6)) {
                        Text(
                            text = buildString {
                                append(agent.name)
                                if (!agent.ready && !agent.isUnconfigured) append(" · belum siap")
                                if (agent.isUnconfigured) append(" · belum dikonfigurasi")
                            },
                            style = DS.TypeLabel,
                            color = if (agent.ready) DS.TextSecondary else DS.TextMuted,
                        )
                        if (agent.isUnconfigured) {
                            StudioTextAction(text = "API Keys", onClick = onOpenApiKeys)
                        } else if (agent.models.isEmpty()) {
                            Text(
                                text = "Belum ada model terverifikasi",
                                style = DS.TypeMeta,
                                color = DS.TextMuted,
                            )
                        }
                        agent.models.forEach { model: AgentModel ->
                            StudioChoiceRow(
                                label = "${model.label} · ${model.badge}",
                                selected = selectedAgent == agent.id && selectedModel == model.id,
                                onClick = { choose(agent.id, model) },
                            )
                        }
                    }
                }

                val active = hub.agents.firstOrNull { it.id == selectedAgent }
                    ?.models?.firstOrNull { it.id == selectedModel }
                if (active?.thinkingSupported == true) {
                    Text(
                        text = "Pemikiran",
                        style = DS.TypeLabel,
                        modifier = Modifier.padding(top = DS.Space8),
                    )
                    listOf(
                        "auto" to "Auto",
                        "off" to "Mati",
                        "low" to "Rendah",
                        "medium" to "Sedang",
                        "high" to "Tinggi",
                    ).forEach { (value, label) ->
                        StudioChoiceRow(
                            label = label,
                            selected = thinking == value,
                            onClick = {
                                persist(selectedAgent, selectedModel, false, value)
                            },
                        )
                    }
                }
            }
        }
    }
}
