package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioApi
import com.contentstudio.app.ui.components.StudioModelPickerSheet
import com.contentstudio.app.ui.theme.StudioBg
import com.contentstudio.app.ui.theme.StudioBorder
import com.contentstudio.app.ui.theme.StudioPrimary
import com.contentstudio.app.ui.theme.StudioPrimaryText
import com.contentstudio.app.ui.theme.StudioRadius
import com.contentstudio.app.ui.theme.StudioSage
import com.contentstudio.app.ui.theme.StudioSurface
import com.contentstudio.app.ui.theme.StudioSurfaceElevated
import com.contentstudio.app.ui.theme.TextMuted
import com.contentstudio.app.ui.theme.TextPrimary
import com.contentstudio.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * TAB PENGATURAN — hanya 2 blok aktif:
 * 1) AI & API Key (semua provider + model free/BYOK, mode Auto / Manual)
 * 2) Runtime (status jujur dari /api/runtime/verify + kontrol start/restart/repair)
 *
 * Blok `Ekstensi` dan `Voiceover Cepat` dihapus total dari UI.
 */
@Composable
fun PengaturanScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val provider by ChatController.hubProvider.collectAsState()
    val model by ChatController.hubModel.collectAsState()
    val effort by ChatController.hubEffort.collectAsState()
    val isServerRunning by LinuxRuntimeManager.isServerRunning.collectAsState()
    val setupMessage by LinuxRuntimeManager.setupMessage.collectAsState()
    val setupStage by LinuxRuntimeManager.setupStage.collectAsState()
    val oauthWaiting by LinuxRuntimeManager.oauthWaiting.collectAsState()
    val oauthUrl by LinuxRuntimeManager.oauthUrl.collectAsState()

    val clipboard = LocalClipboardManager.current
    var authCode by remember { mutableStateOf("") }
    var oauthBusy by remember { mutableStateOf(false) }
    var oauthNote by remember { mutableStateOf("") }

    fun openOauthUrl(url: String) {
        if (url.isBlank()) return
        try {
            val intent = android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(url)
            ).apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(intent)
        } catch (e: Exception) {
            oauthNote = "Gagal membuka browser: ${e.message}"
        }
    }

    fun startOauth() {
        if (oauthBusy) return
        oauthBusy = true
        oauthNote = "Menyiapkan tautan login Antigravity…"
        scope.launch {
            val res = withContext(Dispatchers.IO) { LinuxRuntimeManager.startOAuthLogin() }
            oauthBusy = false
            val status = res.optString("status")
            oauthNote = when {
                status == "ok" && res.optString("auth_url").isNotBlank() ->
                    "Menunggu login. Selesaikan di browser lalu tempel kode otorisasi di bawah."
                status == "already_authenticated" -> "Sesi login sudah aktif."
                else -> res.optString("error").ifBlank { "Gagal memulai OAuth." }
            }
        }
    }

    fun submitCode() {
        val code = authCode.trim()
        if (code.isEmpty() || oauthBusy) return
        oauthBusy = true
        oauthNote = "Mengirim kode ke PTY Antigravity…"
        scope.launch {
            val res = withContext(Dispatchers.IO) { LinuxRuntimeManager.submitAuthCode(code) }
            oauthBusy = false
            val ok = res.optBoolean("authenticated", false) || res.optString("status") == "ok"
            oauthNote = if (ok) {
                authCode = ""
                "Login berhasil diverifikasi backend."
            } else {
                res.optString("error").ifBlank { "Kode belum terverifikasi." }
            }
        }
    }

    fun cancelOauth() {
        oauthNote = "Login dibatalkan."
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { LinuxRuntimeManager.cancelOAuthLogin() } }
        }
    }

    var showProviders by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var verify by remember { mutableStateOf<JSONObject?>(null) }
    var verifying by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }

    fun verifyRuntime() {
        scope.launch {
            verifying = true
            val res = withContext(Dispatchers.IO) { StudioApi.getJson("/api/runtime/verify", 30000) }
            verify = res
            verifying = false
            note = if (res.optString("status") == "ok") {
                "Status diperiksa langsung dari runtime."
            } else {
                res.optString("error").ifBlank { "Runtime belum merespons." }
            }
        }
    }

    LaunchedEffect(Unit) { verifyRuntime() }

    val isAuto = provider.equals("auto", true) || model.equals("smart-auto", true)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = "Pengaturan",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Text(text = "AI & API Key · Runtime", fontSize = 11.sp, color = TextMuted)
        }
        Hairline()

        // ── BLOK 1: AI & API KEY ─────────────────────────────────────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BlockLabel("Blok 1 · AI & API Key")
            LightCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    LightRow(
                        title = "Mode model",
                        subtitle = if (isAuto) {
                            "Auto: memilih model dengan kualitas/reasoning terbaik yang aktif."
                        } else {
                            "Manual: $provider · $model (dipatuhi, tanpa fallback diam-diam)."
                        }
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            LightChip(
                                text = "Auto",
                                selected = isAuto,
                                onClick = {
                                    ChatController.setHubSelection("auto", "smart-auto", effort)
                                    note = "Mode Auto aktif (prioritas kualitas)."
                                }
                            )
                            LightChip(
                                text = "Manual",
                                selected = !isAuto,
                                onClick = { showModelPicker = true }
                            )
                        }
                    }
                    Hairline()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showProviders = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Semua provider & model",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary
                            )
                            Text(
                                text = "Model gratis tetap tersedia · API key BYOK · kuota harian/bulanan",
                                fontSize = 11.sp,
                                color = TextMuted,
                                lineHeight = 15.sp
                            )
                        }
                        FlatButton(text = "Atur", primary = false, onClick = { showProviders = true })
                    }
                    Hairline()
                    LightRow(
                        title = "Kedalaman reasoning",
                        subtitle = "Effort: $effort"
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("low", "medium", "high").forEach { level ->
                                LightChip(
                                    text = level.replaceFirstChar { it.uppercase() },
                                    selected = effort == level,
                                    onClick = {
                                        ChatController.setHubSelection(provider, model, level)
                                        note = "Effort reasoning: $level"
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        Hairline()

        // ── BLOK 2: RUNTIME ──────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BlockLabel("Blok 2 · Runtime")
                Box(modifier = Modifier.weight(1f))
                FlatButton(
                    text = if (verifying) "Memeriksa…" else "Periksa Ulang",
                    primary = false,
                    enabled = !verifying,
                    onClick = { verifyRuntime() }
                )
            }
            LightCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    RuntimeLine(
                        title = "Server bridge",
                        ok = isServerRunning,
                        detail = if (isServerRunning) "Berjalan di 127.0.0.1" else "Tidak berjalan"
                    )
                    val binaries = verify?.optJSONObject("binaries")
                    if (binaries != null) {
                        val keys = binaries.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val obj = binaries.optJSONObject(key) ?: continue
                            Hairline()
                            RuntimeLine(
                                title = key,
                                ok = obj.optBoolean("available"),
                                detail = if (obj.optBoolean("available")) {
                                    obj.optString("path")
                                } else {
                                    "Tidak ditemukan (jangan dianggap aktif)"
                                }
                            )
                        }
                    }
                    val providers = verify?.optJSONObject("provider_cli")
                    if (providers != null) {
                        val keys = providers.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val obj = providers.optJSONObject(key) ?: continue
                            Hairline()
                            RuntimeLine(
                                title = "CLI $key",
                                ok = obj.optBoolean("available"),
                                detail = if (obj.optBoolean("available")) obj.optString("path") else "Tidak terpasang"
                            )
                        }
                    }
                    val login = verify?.optJSONObject("login")
                    if (login != null) {
                        Hairline()
                        RuntimeLine(
                            title = "Login agen",
                            ok = login.optBoolean("authenticated"),
                            detail = when {
                                !login.optBoolean("checked") -> "Belum bisa diperiksa"
                                login.optBoolean("authenticated") -> "Terverifikasi"
                                else -> "Belum login"
                            }
                        )
                    }
                    val network = verify?.optJSONObject("network")
                    if (network != null) {
                        Hairline()
                        RuntimeLine(
                            title = "Koneksi provider",
                            ok = network.optBoolean("reachable", false),
                            detail = when {
                                network.has("note") -> network.optString("note")
                                network.optBoolean("reachable") -> "Terhubung (diuji)"
                                else -> "Tidak dapat dihubungi"
                            }
                        )
                    }
                    Hairline()
                    RuntimeLine(
                        title = "Agen siap",
                        ok = verify?.optBoolean("agent_ready") ?: false,
                        detail = if (verify?.optBoolean("agent_ready") == true) {
                            "Binari agen terdeteksi"
                        } else {
                            "Binari agen belum lengkap"
                        }
                    )
                }
            }
            if (note.isNotBlank()) StatusNote(note)
            if (setupMessage.isNotBlank()) {
                StatusNote("Tahap setup $setupStage/4 · $setupMessage")
            }
            // ── OAuth Antigravity lewat PTY (tetap di layar ini) ─────────────
            LightCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Login OAuth Antigravity",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary
                    )
                    Text(
                        text = if (oauthWaiting) {
                            "Menunggu Login... proses PTY tetap hidup di background (maks 90 detik)."
                        } else {
                            "Proses login berjalan melalui PTY aktif. Tidak ada perpindahan layar."
                        },
                        fontSize = 11.sp,
                        color = TextMuted,
                        lineHeight = 15.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlatButton(
                            text = if (oauthWaiting) "Menunggu Login..." else if (oauthBusy) "Menyiapkan…" else "Login OAuth",
                            enabled = !oauthBusy,
                            onClick = { startOauth() }
                        )
                        if (oauthWaiting) {
                            FlatButton(text = "Batalkan", primary = false, onClick = { cancelOauth() })
                        }
                    }
                    if (oauthWaiting) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlatButton(
                                text = "Buka Browser",
                                primary = false,
                                enabled = oauthUrl.isNotBlank(),
                                onClick = { openOauthUrl(oauthUrl) }
                            )
                            FlatButton(
                                text = "Salin URL",
                                primary = false,
                                enabled = oauthUrl.isNotBlank(),
                                onClick = {
                                    clipboard.setText(AnnotatedString(oauthUrl))
                                    oauthNote = "URL login disalin."
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 38.dp)
                                    .background(StudioBg, RoundedCornerShape(StudioRadius))
                                    .border(0.5.dp, StudioBorder, RoundedCornerShape(StudioRadius))
                                    .padding(horizontal = 10.dp, vertical = 9.dp)
                            ) {
                                if (authCode.isEmpty()) {
                                    Text("Tempel authorization code…", fontSize = 11.sp, color = TextMuted)
                                }
                                BasicTextField(
                                    value = authCode,
                                    onValueChange = { authCode = it },
                                    singleLine = true,
                                    cursorBrush = SolidColor(StudioPrimary),
                                    textStyle = TextStyle(fontSize = 12.sp, color = TextPrimary),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            FlatButton(
                                text = "Kirim Kode",
                                enabled = authCode.isNotBlank() && !oauthBusy,
                                onClick = { submitCode() }
                            )
                        }
                    }
                    if (oauthNote.isNotBlank()) {
                        Text(text = oauthNote, fontSize = 11.sp, color = TextSecondary, lineHeight = 15.sp)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlatButton(text = "Mulai / Restart", onClick = {
                    LinuxRuntimeManager.restartServer(context)
                    note = "Runtime dimulai ulang."
                })
                FlatButton(text = "Perbaiki Runtime", primary = false, onClick = {
                    LinuxRuntimeManager.startSetup(context, forceRetry = true)
                    note = "Perbaikan runtime dimulai. Data Workspace, Library, dan API Key tidak dihapus."
                })
            }
            Text(
                text = "Status di atas dibaca langsung dari biner, login, dan koneksi nyata. " +
                    "Tidak ada indikator hijau palsu.",
                fontSize = 10.sp,
                color = TextMuted,
                lineHeight = 14.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }

    if (showProviders) {
        ProviderSettingsDialog(onDismiss = { showProviders = false })
    }
    if (showModelPicker) {
        StudioModelPickerSheet(
            onDismiss = { showModelPicker = false },
            onOpenSettings = {
                showModelPicker = false
                showProviders = true
            }
        )
    }
}

@Composable
private fun RuntimeLine(title: String, ok: Boolean, detail: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(
                    if (ok) StudioSage else StudioSurfaceElevated,
                    CircleShape
                )
                .border(0.5.dp, StudioBorder, CircleShape)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
            Text(text = detail, fontSize = 11.sp, color = TextMuted, lineHeight = 15.sp)
        }
        Text(
            text = if (ok) "Siap" else "Belum",
            fontSize = 10.sp,
            color = if (ok) StudioSage else TextSecondary
        )
    }
}
