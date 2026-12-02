package com.contentstudio.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.contentstudio.app.runtime.AgentDiagnostics
import com.contentstudio.app.runtime.BootstrapInstaller
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.AgentDiagnostic
import com.contentstudio.app.runtime.StudioProjectsRepository
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioStatusDot
import com.contentstudio.app.ui.theme.StudioTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val DS = StudioDesignSystem

private val DEFAULT_PROVIDER_ROWS = listOf(
    AgentDiagnostic(id = "groq", name = "Groq", ready = false, configured = false, status = "Belum ada kunci", models = 0),
    AgentDiagnostic(id = "gemini", name = "Gemini API", ready = false, configured = false, status = "Belum ada kunci", models = 0),
    AgentDiagnostic(id = "openrouter", name = "OpenRouter", ready = false, configured = false, status = "Belum ada kunci", models = 0),
    AgentDiagnostic(id = "cloudflare", name = "Cloudflare Workers AI", ready = false, configured = false, status = "Belum ada kunci", models = 0),
    AgentDiagnostic(id = "kilo", name = "Kilo Gateway", ready = false, configured = true, status = "Gratis tanpa kunci", models = 0),
    AgentDiagnostic(id = "nvidia", name = "NVIDIA NIM", ready = false, configured = false, status = "Opsional", models = 0),
    AgentDiagnostic(id = "cohere", name = "Cohere", ready = false, configured = false, status = "Opsional", models = 0),
    AgentDiagnostic(id = "antigravity", name = "Antigravity CLI", ready = false, configured = false, status = "Belum Terpasang", models = 0),
)

/**
 * Pengaturan -> Agen & Model: menampilkan 8 provider resmi (utama gratis +
 * opsional termasuk Antigravity CLI dengan status jujur, catatan ToS, dan Tes Nyata).
 */
@Composable
fun AgentDiagnosticsScreen(
    project: String = "",
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(AgentDiagnostics(providers = DEFAULT_PROVIDER_ROWS)) }
    var loading by remember { mutableStateOf(false) }
    var testNotice by remember { mutableStateOf("") }
    var agyBusy by remember { mutableStateOf(false) }

    fun localAntigravityStatus(): String {
        return try {
            val paths = BootstrapInstaller.getPaths(context)
            val binExists = File(paths.prefixDir, "bin/antigravity").exists()
            val markerExists = File(paths.homeDir, ".antigravity_auth_ok").exists()
            when {
                !binExists -> "Belum Terpasang"
                !markerExists -> "Belum Login"
                else -> "Siap"
            }
        } catch (_: Exception) {
            "Belum Terpasang"
        }
    }

    fun mergeWithDefaults(fetched: AgentDiagnostics): AgentDiagnostics {
        val byId = fetched.providers.associateBy { it.id.lowercase() }
        val merged = DEFAULT_PROVIDER_ROWS.map { def ->
            val found = byId[def.id.lowercase()]
            if (def.id == "antigravity") {
                val st = found?.status?.takeIf { it.isNotBlank() } ?: localAntigravityStatus()
                (found ?: def).copy(name = "Antigravity CLI", status = st)
            } else {
                found ?: def
            }
        }
        return fetched.copy(providers = merged)
    }

    fun reload() {
        scope.launch {
            loading = true
            val fetched = withContext(Dispatchers.IO) {
                StudioProjectsRepository.agentDiagnostics(project)
            }
            state = mergeWithDefaults(fetched)
            loading = false
        }
    }

    LaunchedEffect(project) {
        state = mergeWithDefaults(AgentDiagnostics())
        reload()
    }

    val primaryIds = setOf("groq", "gemini", "openrouter", "cloudflare", "kilo")
    val primaryRows = state.providers.filter { it.id.lowercase() in primaryIds }
    val optionalRows = state.providers.filter { it.id.lowercase() !in primaryIds }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        StudioTopBar(title = "Agen & Model", subtitle = "8 provider resmi", onBack = onBack)
        StudioRowDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            if (loading) {
                Text(
                    text = "Memeriksa status provider nyata...",
                    style = DS.TypeMeta,
                    color = DS.TextMuted,
                    modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space8),
                )
            }
            if (testNotice.isNotBlank()) {
                Text(
                    text = testNotice,
                    style = DS.TypeBodySmall,
                    color = DS.TextPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DS.BgSurface)
                        .padding(horizontal = DS.Space16, vertical = DS.Space10),
                )
                StudioRowDivider()
            }

            SectionHeader("PROVIDER UTAMA GRATIS")
            primaryRows.forEach { row ->
                ProviderDiagItem(
                    row = row,
                    onRealTest = {
                        scope.launch {
                            testNotice = "Menguji ${row.name}..."
                            val ok = withContext(Dispatchers.IO) {
                                StudioRepository.refreshRuntime()
                                val res = LinuxRuntimeManager.testProviderModel(row.id, "")
                                res
                            }
                            testNotice = ok
                            reload()
                        }
                    },
                )
                StudioRowDivider()
            }

            SectionHeader("OPSIONAL (API & CLI)")
            optionalRows.forEach { row ->
                if (row.id.lowercase() == "antigravity") {
                    AntigravityOptionalRow(
                        row = row,
                        busy = agyBusy,
                        onInstall = {
                            agyBusy = true
                            testNotice = "Memasang Antigravity CLI..."
                            LinuxRuntimeManager.installAntigravityCliManual(context) { ok, msg ->
                                agyBusy = false
                                testNotice = msg
                                if (ok) reload()
                            }
                        },
                        onLogin = {
                            agyBusy = true
                            testNotice = "Memulai OAuth Antigravity..."
                            scope.launch(Dispatchers.IO) {
                                val res = LinuxRuntimeManager.startAntigravityAuth()
                                withContext(Dispatchers.Main) {
                                    agyBusy = false
                                    val url = res.optString("auth_url", "")
                                    if (url.isNotBlank()) {
                                        LinuxRuntimeManager.openUrlInCustomTab(context, url)
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("OAuth URL", url))
                                        testNotice = "Tautan login dibuka di Chrome Custom Tabs dan disalin."
                                    } else {
                                        testNotice = res.optString("error", "Gagal memulai login Antigravity.")
                                    }
                                    reload()
                                }
                            }
                        },
                        onRealTest = {
                            scope.launch {
                                testNotice = "Menguji Antigravity CLI..."
                                val msg = withContext(Dispatchers.IO) {
                                    LinuxRuntimeManager.testProviderModel("antigravity", "default")
                                }
                                testNotice = msg
                                reload()
                            }
                        },
                    )
                } else {
                    ProviderDiagItem(
                        row = row,
                        onRealTest = {
                            scope.launch {
                                testNotice = "Menguji ${row.name}..."
                                val msg = withContext(Dispatchers.IO) {
                                    LinuxRuntimeManager.testProviderModel(row.id, "")
                                }
                                testNotice = msg
                                reload()
                            }
                        },
                    )
                }
                StudioRowDivider()
            }

            Column(modifier = Modifier.padding(DS.Space16)) {
                Text(text = "MODEL TERPILIH", style = DS.TypeLabel, color = DS.TextMuted)
                Text(
                    text = state.chosenReason.ifBlank { "Auto memilih provider gratis tercepat yang siap." },
                    style = DS.TypeBodySmall,
                    color = DS.TextPrimary,
                    modifier = Modifier.padding(top = DS.Space4),
                )
            }
        }

        Column(modifier = Modifier.padding(DS.Space16)) {
            StudioPrimaryButton(
                text = "Salin diagnosa",
                onClick = {
                    val summary = buildString {
                        state.providers.forEach {
                            appendLine("${it.name}: ${it.status} (${it.models} model)")
                        }
                        if (state.chosenReason.isNotBlank()) {
                            appendLine("Pilihan: ${state.chosenReason}")
                        }
                    }.trim()
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Diagnosa Agen", summary))
                    Toast.makeText(context, "Diagnosa disalin", Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = DS.TypeLabel,
        color = DS.TextMuted,
        modifier = Modifier.padding(horizontal = DS.Space16, vertical = DS.Space10),
    )
}

@Composable
private fun ProviderDiagItem(
    row: AgentDiagnostic,
    onRealTest: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(DS.BgSurface)
            .padding(horizontal = DS.Space16, vertical = DS.Space12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DS.Space8),
    ) {
        StudioStatusDot(done = row.ready)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = row.name, style = DS.TypeHeader, color = DS.TextPrimary)
            Text(
                text = "${row.status} · ${row.models} model",
                style = DS.TypeMeta,
                color = DS.TextMuted,
            )
        }
        OutlinedButton(
            onClick = onRealTest,
            modifier = Modifier.heightIn(min = DS.TouchTarget),
            shape = DS.ShapeButton,
        ) {
            Text(text = "Tes Nyata", style = DS.TypeMeta, color = DS.TextPrimary)
        }
    }
}

@Composable
private fun AntigravityOptionalRow(
    row: AgentDiagnostic,
    busy: Boolean,
    onInstall: () -> Unit,
    onLogin: () -> Unit,
    onRealTest: () -> Unit,
) {
    val installed = !row.status.equals("Belum Terpasang", ignoreCase = true)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DS.BgSurface)
            .padding(horizontal = DS.Space16, vertical = DS.Space12),
        verticalArrangement = Arrangement.spacedBy(DS.Space8),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DS.Space8),
        ) {
            StudioStatusDot(done = row.ready)
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Antigravity CLI (Opsional)", style = DS.TypeHeader, color = DS.TextPrimary)
                Text(text = row.status, style = DS.TypeMeta, color = DS.TextMuted)
            }
        }
        Text(
            text = "Catatan ToS: penggunaan akun CLI pihak ketiga memiliki risiko kebijakan akun pihak ketiga.",
            style = DS.TypeMeta,
            color = DS.TextMuted,
            modifier = Modifier
                .fillMaxWidth()
                .clip(DS.ShapeInner)
                .background(DS.BgCanvas)
                .border(1.dp, DS.DividerSubtle, DS.ShapeInner)
                .padding(DS.Space8),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DS.Space8),
        ) {
            if (!installed) {
                OutlinedButton(
                    onClick = onInstall,
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = DS.TouchTarget),
                    shape = DS.ShapeButton,
                ) {
                    Text("Pasang", style = DS.TypeMeta, color = DS.TextPrimary)
                }
            } else {
                OutlinedButton(
                    onClick = onLogin,
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = DS.TouchTarget),
                    shape = DS.ShapeButton,
                ) {
                    Text("Login", style = DS.TypeMeta, color = DS.TextPrimary)
                }
            }
            OutlinedButton(
                onClick = onRealTest,
                enabled = !busy,
                modifier = Modifier.heightIn(min = DS.TouchTarget),
                shape = DS.ShapeButton,
            ) {
                Text("Tes Nyata", style = DS.TypeMeta, color = DS.TextPrimary)
            }
        }
    }
}
