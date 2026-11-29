package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.HubSettingsSnapshot
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.theme.StudioDesignSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val AI_SECTION_HINT = "Kelola provider cloud, fallback otomatis, dan tingkat berpikir model."

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    onOpenAiKeys: () -> Unit = {},
    onOpenRuntime: () -> Unit = {},
    onOpenExtensions: () -> Unit = {},
    onOpenVoiceover: () -> Unit = {},
) {
    val models by StudioRepository.modelsState.collectAsState()
    val isServerRunning by LinuxRuntimeManager.isServerRunning.collectAsState()
    val configuredCount = models.configuredProviders.size

    LaunchedEffect(Unit) {
        StudioRepository.refreshModels()
        StudioRepository.refreshRuntime()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioDesignSystem.BgCanvas)
    ) {
        SettingsHeader(title = "Pengaturan", subtitle = "v3.8")

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SettingsMenuRow(
                title = "AI & API Keys",
                subtitle = if (configuredCount > 0) {
                    "$configuredCount provider terverifikasi · ${models.activeLabel}"
                } else {
                    "Gunakan key sendiri untuk model cloud"
                },
                onClick = onOpenAiKeys,
            )
            SettingsMenuRow(
                title = "Runtime & Sistem",
                subtitle = if (isServerRunning) "Engine aktif · port ${LinuxRuntimeManager.BRIDGE_PORT}" else "Engine terhenti",
                onClick = onOpenRuntime,
            )
            SettingsMenuRow(
                title = "Ekstensi",
                subtitle = "Skills, MCP, dan media engine",
                onClick = onOpenExtensions,
            )
            SettingsMenuRow(
                title = "Voiceover",
                subtitle = "Generator suara AI dan mastering audio",
                onClick = onOpenVoiceover,
            )
        }
    }
}

@Composable
fun SettingsAiKeysScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val models by StudioRepository.modelsState.collectAsState()

    var snapshot by remember { mutableStateOf<HubSettingsSnapshot?>(null) }
    var effort by remember { mutableStateOf(ChatController.hubEffort.value) }
    var autoFallback by remember { mutableStateOf(true) }
    val keyInputs = remember { mutableStateMapOf<String, String>() }
    val testStatus = remember { mutableStateMapOf<String, String>() }
    val testingProvider = remember { mutableStateMapOf<String, Boolean>() }

    var customBaseUrlInput by remember { mutableStateOf("") }
    var customModelInput by remember { mutableStateOf("") }
    var customKeyInput by remember { mutableStateOf("") }

    fun loadSettings() {
        scope.launch {
            val snap = withContext(Dispatchers.IO) { LinuxRuntimeManager.getHubSettings() }
            if (snap != null) {
                snapshot = snap
                effort = snap.effort
                autoFallback = snap.autoFallback
                customBaseUrlInput = snap.customBaseUrl
                customModelInput = snap.customModel
            }
        }
    }

    LaunchedEffect(Unit) { loadSettings() }

    fun saveRouting(newEffort: String, newFallback: Boolean) {
        effort = newEffort
        autoFallback = newFallback
        ChatController.setHubEffort(newEffort)
        scope.launch(Dispatchers.IO) {
            val payload = JSONObject().apply {
                put("active_provider", ChatController.hubProvider.value)
                put("active_model", ChatController.hubModel.value)
                put("reasoning_effort", newEffort)
                put("auto_fallback", newFallback)
            }
            LinuxRuntimeManager.saveHubSettings(payload)
        }
    }

    fun testAndSaveProvider(providerId: String) {
        val inputKey = keyInputs[providerId]?.trim().orEmpty()
        val existingMasked = snapshot?.keysMasked?.get(providerId).orEmpty()
        if (inputKey.isBlank() && existingMasked.isBlank()) {
            testStatus[providerId] = "Masukkan API key terlebih dahulu"
            return
        }
        testingProvider[providerId] = true
        testStatus[providerId] = "Memverifikasi koneksi..."
        scope.launch {
            val res = StudioRepository.testAndSaveProvider(providerId, inputKey)
            val ok = res.optBoolean("ok", false)
            if (ok) {
                val count = res.optJSONArray("models")?.length() ?: res.optInt("count", 0)
                if (inputKey.isNotBlank()) {
                    val payload = JSONObject().apply {
                        put("keys", JSONObject().apply { put(providerId, inputKey) })
                    }
                    withContext(Dispatchers.IO) { LinuxRuntimeManager.saveHubSettings(payload) }
                }
                testStatus[providerId] = "Terverifikasi · $count model"
                keyInputs[providerId] = ""
                loadSettings()
                StudioRepository.refreshModels()
            } else {
                testStatus[providerId] = res.optString("error", "Verifikasi gagal")
            }
            testingProvider[providerId] = false
        }
    }

    fun testAndSaveCustom() {
        if (customBaseUrlInput.isBlank()) {
            testStatus["custom"] = "Masukkan Base URL endpoint"
            return
        }
        testingProvider["custom"] = true
        testStatus["custom"] = "Memverifikasi endpoint..."
        scope.launch {
            val res = StudioRepository.testAndSaveProvider(
                provider = "custom",
                apiKey = customKeyInput,
                baseUrl = customBaseUrlInput,
                modelId = customModelInput,
            )
            if (res.optBoolean("ok", false)) {
                val payload = JSONObject().apply {
                    put(
                        "custom",
                        JSONObject().apply {
                            put("base_url", customBaseUrlInput.trim())
                            put("model", customModelInput.trim())
                            if (customKeyInput.isNotBlank()) put("api_key", customKeyInput.trim())
                        },
                    )
                }
                withContext(Dispatchers.IO) { LinuxRuntimeManager.saveHubSettings(payload) }
                testStatus["custom"] = "Endpoint terhubung"
                customKeyInput = ""
                loadSettings()
                StudioRepository.refreshModels()
            } else {
                testStatus["custom"] = res.optString("error", "Koneksi endpoint gagal")
            }
            testingProvider["custom"] = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioDesignSystem.BgCanvas)
    ) {
        SettingsHeader(title = "AI & API Keys", subtitle = models.activeLabel, onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = AI_SECTION_HINT,
                fontSize = 12.sp,
                color = StudioDesignSystem.TextSecondary,
            )

            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Fallback Otomatis",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = StudioDesignSystem.TextPrimary,
                        )
                        Text(
                            text = "Pindah provider saat kuota habis",
                            fontSize = 11.sp,
                            color = StudioDesignSystem.TextMuted,
                        )
                    }
                    Switch(
                        checked = autoFallback,
                        onCheckedChange = { saveRouting(effort, it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = StudioDesignSystem.BgCanvas,
                            checkedTrackColor = StudioDesignSystem.AccentSuccess,
                            uncheckedThumbColor = StudioDesignSystem.TextMuted,
                            uncheckedTrackColor = StudioDesignSystem.BgElevated,
                        ),
                    )
                }

                SettingsDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Tingkat Berpikir",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = StudioDesignSystem.TextPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("low" to "Rendah", "medium" to "Sedang", "high" to "Tinggi").forEach { (key, label) ->
                            val selected = effort == key
                            Box(
                                modifier = Modifier
                                    .clip(StudioDesignSystem.ShapeChip)
                                    .background(if (selected) StudioDesignSystem.BgElevated else Color.Transparent)
                                    .clickable { saveRouting(key, autoFallback) }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) StudioDesignSystem.TextPrimary else StudioDesignSystem.TextMuted,
                                )
                            }
                        }
                    }
                }
            }

            ProviderCardItem(
                title = "Google Gemini",
                hint = "AIzaSy...",
                maskedKey = snapshot?.keysMasked?.get("gemini").orEmpty(),
                currentInput = keyInputs["gemini"].orEmpty(),
                onInputChange = { keyInputs["gemini"] = it },
                statusText = testStatus["gemini"],
                isTesting = testingProvider["gemini"] == true,
                onTestAndSave = { testAndSaveProvider("gemini") },
            )

            ProviderCardItem(
                title = "Groq Cloud",
                hint = "gsk_...",
                maskedKey = snapshot?.keysMasked?.get("groq").orEmpty(),
                currentInput = keyInputs["groq"].orEmpty(),
                onInputChange = { keyInputs["groq"] = it },
                statusText = testStatus["groq"],
                isTesting = testingProvider["groq"] == true,
                onTestAndSave = { testAndSaveProvider("groq") },
            )

            ProviderCardItem(
                title = "OpenRouter",
                hint = "sk-or-v1-...",
                maskedKey = snapshot?.keysMasked?.get("openrouter").orEmpty(),
                currentInput = keyInputs["openrouter"].orEmpty(),
                onInputChange = { keyInputs["openrouter"] = it },
                statusText = testStatus["openrouter"],
                isTesting = testingProvider["openrouter"] == true,
                onTestAndSave = { testAndSaveProvider("openrouter") },
            )

            SettingsCard {
                Text(
                    text = "Custom OpenAI-Compatible",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StudioDesignSystem.TextPrimary,
                )
                InputFieldClean(
                    label = "Base URL",
                    value = customBaseUrlInput,
                    placeholder = "https://api.openai.com/v1",
                    onValueChange = { customBaseUrlInput = it },
                )
                InputFieldClean(
                    label = "Model ID",
                    value = customModelInput,
                    placeholder = "model-terverifikasi",
                    onValueChange = { customModelInput = it },
                )
                InputFieldClean(
                    label = "API Key",
                    value = customKeyInput,
                    placeholder = snapshot?.customKeyMasked?.ifBlank { "sk-..." } ?: "sk-...",
                    isPassword = true,
                    onValueChange = { customKeyInput = it },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val status = testStatus["custom"]
                    if (!status.isNullOrBlank()) {
                        Text(
                            text = status,
                            fontSize = 11.sp,
                            color = if (status.contains("gagal") || status.contains("Masukkan")) {
                                StudioDesignSystem.AccentDanger
                            } else {
                                StudioDesignSystem.AccentSuccess
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    TestSaveButton(isTesting = testingProvider["custom"] == true, onClick = { testAndSaveCustom() })
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
fun SettingsRuntimeScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val isServerRunning by LinuxRuntimeManager.isServerRunning.collectAsState()
    val runtime by StudioRepository.runtimeStatus.collectAsState()

    LaunchedEffect(Unit) { StudioRepository.refreshRuntime() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioDesignSystem.BgCanvas)
    ) {
        SettingsHeader(title = "Runtime & Sistem", subtitle = "Bridge lokal", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isServerRunning) StudioDesignSystem.AccentSuccess
                                    else StudioDesignSystem.AccentDanger
                                )
                        )
                        Column {
                            Text(
                                text = if (isServerRunning) "Engine Studio Aktif" else "Engine Terhenti",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = StudioDesignSystem.TextPrimary,
                            )
                            Text(
                                text = "Port ${runtime.port} · Linux daemon",
                                fontSize = 11.sp,
                                color = StudioDesignSystem.TextMuted,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(StudioDesignSystem.ShapeButton)
                            .background(StudioDesignSystem.BgElevated)
                            .clickable { LinuxRuntimeManager.restartServer(context) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = "Mulai Ulang",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = StudioDesignSystem.TextPrimary,
                        )
                    }
                }
            }

            SettingsCard {
                Text(
                    text = "Workspace Aktif",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StudioDesignSystem.TextPrimary,
                )
                Text(
                    text = runtime.activeWorkspace.ifBlank { "Belum ada proyek aktif" },
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = StudioDesignSystem.TextSecondary,
                )
            }

            SettingsCard {
                Text(
                    text = "Pemeliharaan",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StudioDesignSystem.TextPrimary,
                )
                Text(
                    text = "Mulai ulang bridge bila perintah AI tidak merespons. Data proyek tidak terhapus.",
                    fontSize = 11.sp,
                    color = StudioDesignSystem.TextMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(StudioDesignSystem.ShapeButton)
                            .background(StudioDesignSystem.BgElevated)
                            .clickable { StudioRepository.refreshAll() }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = "Segarkan Data",
                            fontSize = 12.sp,
                            color = StudioDesignSystem.TextPrimary,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

// ── Building blocks ──────────────────────────────────────────────────────────

@Composable
private fun SettingsHeader(
    title: String,
    subtitle: String,
    onBack: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .background(StudioDesignSystem.BgCanvas)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = if (onBack == null) 16.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowBack,
                            contentDescription = "Kembali",
                            tint = StudioDesignSystem.TextPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StudioDesignSystem.TextPrimary,
                )
            }
            Text(
                text = subtitle,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = StudioDesignSystem.TextMuted,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(StudioDesignSystem.DividerSubtle)
        )
    }
}

@Composable
private fun SettingsMenuRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(StudioDesignSystem.ShapeCard)
            .background(StudioDesignSystem.BgSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = StudioDesignSystem.TextPrimary,
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = StudioDesignSystem.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = StudioDesignSystem.TextMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(StudioDesignSystem.ShapeCard)
            .background(StudioDesignSystem.BgSurface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

@Composable
private fun SettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(StudioDesignSystem.DividerSubtle)
    )
}

@Composable
private fun TestSaveButton(isTesting: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(StudioDesignSystem.ShapeButton)
            .background(StudioDesignSystem.BgElevated)
            .clickable(enabled = !isTesting, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        if (isTesting) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = StudioDesignSystem.TextPrimary,
            )
        } else {
            Text(
                text = "Tes & Simpan",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = StudioDesignSystem.TextPrimary,
            )
        }
    }
}

@Composable
private fun ProviderCardItem(
    title: String,
    hint: String,
    maskedKey: String,
    currentInput: String,
    onInputChange: (String) -> Unit,
    statusText: String?,
    isTesting: Boolean,
    onTestAndSave: () -> Unit,
) {
    var showPassword by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(StudioDesignSystem.ShapeCard)
            .background(StudioDesignSystem.BgSurface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = StudioDesignSystem.TextPrimary,
            )
            if (maskedKey.isNotBlank()) {
                Text(
                    text = "Tersimpan",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = StudioDesignSystem.AccentSuccess,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(StudioDesignSystem.ShapeInput)
                .background(StudioDesignSystem.BgCanvas)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = currentInput,
                    onValueChange = onInputChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = StudioDesignSystem.TextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(StudioDesignSystem.TextPrimary),
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (currentInput.isEmpty()) {
                            Text(
                                text = maskedKey.ifBlank { hint },
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = StudioDesignSystem.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    },
                )
                IconButton(onClick = { showPassword = !showPassword }, modifier = Modifier.size(24.dp)) {
                    Icon(
                        imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = "Tampilkan key",
                        tint = StudioDesignSystem.TextMuted,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (!statusText.isNullOrBlank()) {
                Text(
                    text = statusText,
                    fontSize = 11.sp,
                    color = if (statusText.contains("gagal") || statusText.contains("Masukkan")) {
                        StudioDesignSystem.AccentDanger
                    } else {
                        StudioDesignSystem.AccentSuccess
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.width(4.dp))
            }
            TestSaveButton(isTesting = isTesting, onClick = onTestAndSave)
        }
    }
}

@Composable
private fun InputFieldClean(
    label: String,
    value: String,
    placeholder: String,
    isPassword: Boolean = false,
    onValueChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, fontSize = 11.sp, color = StudioDesignSystem.TextMuted)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(StudioDesignSystem.ShapeInput)
                .background(StudioDesignSystem.BgCanvas)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = StudioDesignSystem.TextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(StudioDesignSystem.TextPrimary),
                visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = StudioDesignSystem.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                },
            )
        }
    }
}
