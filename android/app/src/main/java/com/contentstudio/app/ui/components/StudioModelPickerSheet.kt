package com.contentstudio.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.theme.StudioChoiceRow
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val DS = StudioDesignSystem

/** Satu model dari katalog Agent Hub beserta lencana kejujurannya. */
private data class AgentModelRow(
    val id: String,
    val label: String,
    val freeLabel: String,
    val paid: Boolean,
    val suspect: Boolean,
    val paidForAccount: Boolean,
    val thinking: Boolean,
)

private data class AgentRow(
    val id: String,
    val label: String,
    val configured: Boolean,
    val models: List<AgentModelRow>,
)

private fun parseAgents(catalog: JSONObject?): List<AgentRow> {
    val out = mutableListOf<AgentRow>()
    val arr = catalog?.optJSONArray("agents") ?: return out
    for (i in 0 until arr.length()) {
        val agent = arr.optJSONObject(i) ?: continue
        val models = mutableListOf<AgentModelRow>()
        val modelArr = agent.optJSONArray("models")
        if (modelArr != null) {
            for (j in 0 until modelArr.length()) {
                val m = modelArr.optJSONObject(j) ?: continue
                val id = m.optString("id")
                if (id.isBlank()) continue
                models.add(
                    AgentModelRow(
                        id = id,
                        label = m.optString("label").ifBlank { id },
                        freeLabel = m.optString("freeLabel"),
                        paid = m.optString("free") == "paid",
                        suspect = m.optBoolean("suspect", false),
                        paidForAccount = m.optBoolean("paidForAccount", false),
                        thinking = m.optBoolean("thinking", false),
                    )
                )
            }
        }
        out.add(
            AgentRow(
                id = agent.optString("id"),
                label = agent.optString("label").ifBlank { agent.optString("id") },
                configured = agent.optBoolean("configured", false),
                models = models,
            )
        )
    }
    return out
}

private fun badge(model: AgentModelRow): String {
    val base = model.freeLabel.ifBlank {
        if (model.paid) "Berbayar" else "Belum terbukti gratis"
    }
    return when {
        model.paidForAccount -> "$base · ditagih akun ini"
        model.suspect -> "$base · perlu dicurigai"
        else -> base
    }
}

/**
 * Sheet Agent · Model dengan SATU sakelar "Auto gratis" per proyek.
 *
 * ON: daftar model disembunyikan, hanya ringkasan gratis per tier + model aktif.
 * OFF: daftar penuh dengan lencana; model berbayar minta konfirmasi sekali dan
 * aplikasi tidak pernah menyediakan aksi saldo/billing.
 */
@Composable
fun StudioModelPickerSheet(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit = {},
    project: String = "",
) {
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<JSONObject?>(null) }
    var autoFree by remember { mutableStateOf(true) }
    var thinking by remember { mutableStateOf("auto") }
    var selectedAgent by remember { mutableStateOf(ChatController.hubProvider.value) }
    var selectedModel by remember { mutableStateOf(ChatController.hubModel.value) }
    var pendingPaid by remember { mutableStateOf<Pair<String, AgentModelRow>?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(project) {
        val loaded = withContext(Dispatchers.IO) { LinuxRuntimeManager.getAgentCatalog(project) }
        catalog = loaded
        if (loaded != null) {
            autoFree = loaded.optBoolean("autoFree", true)
            thinking = loaded.optString("thinking", "auto")
            val summary = loaded.optJSONObject("freeSummary")
            val current = summary?.optJSONObject("current")
            if (current != null) {
                selectedAgent = current.optString("agent", "auto")
                selectedModel = current.optString("model", "")
            }
        }
    }

    fun save(patch: JSONObject, close: Boolean) {
        if (saving) return
        saving = true
        scope.launch {
            if (project.isNotBlank()) {
                withContext(Dispatchers.IO) {
                    LinuxRuntimeManager.saveProjectAgent(project, patch)
                }
            }
            if (patch.has("agent") && patch.has("model") && !patch.optBoolean("auto_free", true)) {
                ChatController.setHubSelection(patch.optString("agent"), patch.optString("model"),
                    ChatController.hubEffort.value)
            }
            saving = false
            if (close) onDismiss()
        }
    }

    val agents = remember(catalog) { parseAgents(catalog) }
    val models = remember(catalog) {
        agents.associate { agent -> agent.id to agent.models }
    }
    val freeSummary = catalog?.optJSONObject("freeSummary")
    val freeTiers = freeSummary?.optJSONObject("perTier")
    val warnings = freeSummary?.optJSONArray("warnings")
    val activeThinkingSupported = models[selectedAgent]
        ?.firstOrNull { it.id == selectedModel }?.thinking == true

    if (pendingPaid != null) {
        val (agentId, model) = pendingPaid!!
        AlertDialog(
            onDismissRequest = { pendingPaid = null },
            title = { Text("Model berbayar") },
            text = { Text("Model ini mungkin menagih ke akunmu di provider.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingPaid = null
                    save(
                        JSONObject().apply {
                            put("agent", agentId)
                            put("model", model.id)
                            put("auto_free", false)
                            put("confirm_paid", true)
                        },
                        close = true,
                    )
                }) { Text("Pakai model ini") }
            },
            dismissButton = {
                TextButton(onClick = { pendingPaid = null }) { Text("Batal") }
            },
        )
    }

    StudioSheet(onDismiss = onDismiss) {
        StudioSheetTitle(title = "Agent · Model")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = DS.SheetMaxHeight)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(DS.Space6),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Auto gratis", style = DS.TypeLabel)
                    Text(
                        text = "Hanya model gratis yang dipilih otomatis.",
                        style = DS.TypeMeta,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = autoFree,
                    onCheckedChange = { checked ->
                        autoFree = checked
                        save(
                            JSONObject().apply {
                                put("auto_free", checked)
                                put("thinking", thinking)
                            },
                            close = false,
                        )
                    },
                )
            }

            if (autoFree) {
                val ready = freeSummary?.optInt("ready", 0) ?: 0
                val parts = mutableListOf<String>()
                if (freeTiers != null) {
                    freeTiers.keys().forEach { tier ->
                        parts.add("$tier: ${freeTiers.optInt(tier, 0)}")
                    }
                }
                Text(
                    text = "$ready model gratis siap" +
                        if (parts.isNotEmpty()) " · ${parts.joinToString(", ")}" else "",
                    style = DS.TypeLabel,
                )
                Text(
                    text = if (selectedModel.isNotBlank()) {
                        "Dipakai: ${selectedAgent.ifBlank { "auto" }} · $selectedModel"
                    } else {
                        "Dipakai: Auto (dipilih per tugas)"
                    },
                    style = DS.TypeMeta,
                )
                if (warnings != null) {
                    for (i in 0 until warnings.length()) {
                        Text(
                            text = warnings.optString(i),
                            style = DS.TypeMeta,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                Text(
                    text = "Pilih manual. Tidak ada perpindahan otomatis.",
                    style = DS.TypeMeta,
                )
                StudioChoiceRow(
                    label = "Auto",
                    selected = selectedAgent == "auto",
                    onClick = {
                        selectedAgent = "auto"
                        selectedModel = ""
                        save(
                            JSONObject().apply {
                                put("agent", "auto")
                                put("model", "")
                                put("auto_free", false)
                            },
                            close = true,
                        )
                    },
                )
                agents.filter { it.configured }.forEach { agent ->
                    Text(
                        text = agent.label,
                        style = DS.TypeLabel,
                        modifier = Modifier.padding(top = DS.Space8, bottom = DS.Space2),
                    )
                    agent.models.forEach { model ->
                        StudioChoiceRow(
                            label = "${model.label} · ${badge(model)}",
                            selected = selectedAgent == agent.id && selectedModel == model.id,
                            onClick = {
                                val confirmed = catalog?.optJSONArray("paidConfirmed")
                                    ?.let { arr ->
                                        (0 until arr.length()).any {
                                            arr.optString(it) == "${agent.id}/${model.id}"
                                        }
                                    } ?: false
                                if (model.paid && !confirmed) {
                                    pendingPaid = agent.id to model
                                } else {
                                    selectedAgent = agent.id
                                    selectedModel = model.id
                                    save(
                                        JSONObject().apply {
                                            put("agent", agent.id)
                                            put("model", model.id)
                                            put("auto_free", false)
                                            put("thinking", thinking)
                                        },
                                        close = true,
                                    )
                                }
                            },
                        )
                    }
                    if (agent.models.isEmpty()) {
                        Text(text = "Belum ada model", style = DS.TypeMeta)
                    }
                }

                if (activeThinkingSupported) {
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
                    ).distinctBy { it.first }.forEach { (value, label) ->
                        StudioChoiceRow(
                            label = label,
                            selected = thinking == value,
                            onClick = {
                                thinking = value
                                save(
                                    JSONObject().apply {
                                        put("thinking", value)
                                        put("auto_free", false)
                                    },
                                    close = false,
                                )
                            },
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
        )
    }
}
