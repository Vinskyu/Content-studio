package com.contentstudio.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
 * Sheet [Agent · Model]: Auto di atas, lalu agen dengan model terverifikasi.
 * Pilihan disimpan per proyek ke project.json.
 */
@Composable
fun AgentPickerSheet(
    project: String,
    onDismiss: () -> Unit,
    onSelectionChanged: (String, String) -> Unit,
    onOpenApiKeys: () -> Unit = {},
) {
    var agents by remember { mutableStateOf<List<AgentInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedAgent by remember { mutableStateOf(ChatController.hubProvider.value) }
    var selectedModel by remember { mutableStateOf(ChatController.hubModel.value) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf("") }

    LaunchedEffect(project) {
        val state = withContext(Dispatchers.IO) { StudioProjectsRepository.refreshAgents() }
        agents = state.agents
        error = state.error
        if (project.isNotBlank()) {
            val (agent, model) = withContext(Dispatchers.IO) {
                StudioProjectsRepository.loadAgentSelection(project)
            }
            selectedAgent = agent
            selectedModel = model
        }
        loading = false
    }

    fun choose(agent: String, model: String) {
        selectedAgent = agent
        selectedModel = model
        ChatController.setHubSelection(agent, model, ChatController.hubEffort.value)
        onSelectionChanged(agent, model)
        if (project.isNotBlank()) {
            kotlinx.coroutines.MainScope().launch(Dispatchers.IO) {
                StudioProjectsRepository.saveAgentSelection(project, agent, model)
            }
        }
    }

    StudioSheet(onDismiss = onDismiss) {
        StudioSheetTitle(title = "Agent · Model", subtitle = "Auto memakai model kuat untuk Brief & naskah")
        StudioTextAction(
            text = if (refreshing) "Menyegarkan..." else "Segarkan daftar model",
            enabled = !refreshing,
            onClick = {
                refreshing = true
                refreshError = ""
                kotlinx.coroutines.MainScope().launch(Dispatchers.IO) {
                    val message = StudioProjectsRepository.refreshModels()
                    val state = StudioProjectsRepository.refreshAgents()
                    withContext(Dispatchers.Main) {
                        agents = state.agents
                        if (message.isNotBlank()) refreshError = message
                        refreshing = false
                    }
                }
            },
        )
        if (refreshError.isNotBlank()) {
            Text(text = refreshError, style = DS.TypeMeta, color = DS.TextMuted)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(DS.Space4),
        ) {
            StudioChoiceRow(
                label = "Auto",
                selected = selectedAgent == "auto",
                onClick = { choose("auto", "") },
            )
            if (loading) StudioActionProgress()
            error?.let {
                Text(text = it, style = DS.TypeMeta, color = DS.AccentDanger)
            }
            agents.forEach { agent ->
                Column(modifier = Modifier.padding(top = DS.Space6)) {
                    Text(
                        text = buildString {
                            append(agent.name)
                            if (!agent.ready && !agent.isUnconfigured) append(" · belum siap")
                            agent.quotaRemaining?.let { append(" · sisa $it") }
                            if (agent.quotaLabel.isNotBlank()) append(" · ${agent.quotaLabel}")
                        },
                        style = DS.TypeLabel,
                        color = if (agent.ready) DS.TextSecondary else DS.TextMuted,
                    )
                    if (agent.isUnconfigured) {
                        Text(
                            text = "belum dikonfigurasi",
                            style = DS.TypeMeta,
                            color = DS.TextMuted,
                        )
                        StudioTextAction(text = "API Keys", onClick = onOpenApiKeys)
                    } else if (agent.models.isEmpty()) {
                        Text(text = "Belum ada model terverifikasi", style = DS.TypeMeta, color = DS.TextMuted)
                    }
                    agent.models.forEach { model: AgentModel ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            StudioChoiceRow(
                                label = model.label,
                                selected = selectedAgent == agent.id && selectedModel == model.id,
                                onClick = { choose(agent.id, model.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}
