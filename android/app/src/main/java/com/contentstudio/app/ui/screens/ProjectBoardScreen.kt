package com.contentstudio.app.ui.screens

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.PatternBeat
import com.contentstudio.app.runtime.PatternItem
import com.contentstudio.app.runtime.WorkspaceFileItem
import com.contentstudio.app.ui.theme.StudioAccent
import com.contentstudio.app.ui.theme.StudioBadge
import com.contentstudio.app.ui.theme.StudioBadgeGreenBg
import com.contentstudio.app.ui.theme.StudioBadgeGreenText
import com.contentstudio.app.ui.theme.StudioBg
import com.contentstudio.app.ui.theme.StudioBorder
import com.contentstudio.app.ui.theme.StudioCard
import com.contentstudio.app.ui.theme.StudioDangerBg
import com.contentstudio.app.ui.theme.StudioDangerRed
import com.contentstudio.app.ui.theme.StudioDangerText
import com.contentstudio.app.ui.theme.StudioPrimary
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioSecondaryButton
import com.contentstudio.app.ui.theme.StudioSectionHeader
import com.contentstudio.app.ui.theme.StudioSegmentedControl
import com.contentstudio.app.ui.theme.StudioSmallButton
import com.contentstudio.app.ui.theme.StudioSurface
import com.contentstudio.app.ui.theme.StudioSurfaceElevated
import com.contentstudio.app.ui.theme.StudioTextField
import com.contentstudio.app.ui.theme.StudioTopBar
import com.contentstudio.app.ui.theme.TextMuted
import com.contentstudio.app.ui.theme.TextPrimary
import com.contentstudio.app.ui.theme.TextSecondary
import com.contentstudio.app.ui.components.StudioMediaThumbnail
import com.contentstudio.app.ui.components.StudioThinkingBlock
import com.contentstudio.app.ui.components.StudioMediaPlayerDialog
import com.contentstudio.app.ui.components.StudioMarkdownText
import androidx.compose.foundation.lazy.grid.items
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Send
import androidx.activity.compose.BackHandler
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.collectAsState
import com.contentstudio.app.ui.theme.StudioPrimaryText
import com.contentstudio.app.ui.theme.studioPipelineTransition
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class SceneItem(
    var id: String,
    var narration: String,
    var prompt: String,
    var visual: String,
    var duration: Float,
    var beatRole: String = "Beat",
)

// Stage internal board. UI merangkumnya jadi 3 tab: Ringkasan (Naskah/Voice/Aset), Scene, Render.
private const val BOARD_SCRIPT = 0
private const val BOARD_VOICE = 1
private const val BOARD_SCENE = 2
private const val BOARD_ASSETS = 3
private const val BOARD_RENDER = 4

private val BOARD_SUMMARY_STAGES = listOf("Naskah" to BOARD_SCRIPT, "Voice" to BOARD_VOICE, "Aset" to BOARD_ASSETS)
private val BOARD_MAIN_TABS = listOf("Ringkasan" to BOARD_SCRIPT, "Scene" to BOARD_SCENE, "Render" to BOARD_RENDER)
private val BOARD_SUMMARY_INDEXES = setOf(BOARD_SCRIPT, BOARD_VOICE, BOARD_ASSETS)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ProjectBoardScreen(
    workspaceName: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToVoice: (() -> Unit)? = null,
    onNavigateToAgent: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var selectedBoardTab by remember { mutableIntStateOf(BOARD_SCRIPT) }
    var showCopilotSheet by remember { mutableStateOf(false) }
    val projectMedia = remember { mutableStateListOf<com.contentstudio.app.runtime.StudioMediaFile>() }
    var selectedProjectMedia by remember { mutableStateOf<com.contentstudio.app.runtime.StudioMediaFile?>(null) }
    var assetFilter by remember { mutableStateOf("All") }
    var mediaSelectionMode by remember { mutableStateOf(false) }
    val selectedMediaPaths = remember { mutableStateListOf<String>() }
    var pendingMediaDelete by remember { mutableStateOf<List<String>>(emptyList()) }

    // Project state
    var aspectRatio by remember { mutableStateOf("9:16") }
    var projectStage by remember { mutableStateOf("script") }
    var scriptText by remember { mutableStateOf("") }
    val scenesList = remember { mutableStateListOf<SceneItem>() }

    // Audio state
    var voFile by remember { mutableStateOf<String?>(null) }
    var bgmFile by remember { mutableStateOf<String?>(null) }
    var bgmVolume by remember { mutableFloatStateOf(0.18f) }
    var autoDuck by remember { mutableStateOf(true) }

    // Render state
    var burnSubtitles by remember { mutableStateOf(true) }
    var subtitlePresetIndex by remember { mutableIntStateOf(0) } // 0: safe_916, 1: center_bold, 2: bottom_169
    val subtitlePresetOptions = listOf("Safe 9:16", "Center Bold", "Bottom 16:9")
    var gentleMotion by remember { mutableStateOf(true) }
    var resolutionIndex by remember { mutableIntStateOf(0) } // 0: 720p, 1: 1080p
    val resolutionOptions = listOf("720p Fast", "1080p HD")

    var isRendering by remember { mutableStateOf(false) }
    var renderProgress by remember { mutableIntStateOf(0) }
    var renderStep by remember { mutableStateOf("Idle") }
    var outputFile by remember { mutableStateOf<String?>(null) }
    var outputFileSize by remember { mutableStateOf(0L) }
    var renderError by remember { mutableStateOf<String?>(null) }

    // Publish Kit state
    var publishTitle by remember { mutableStateOf("") }
    var publishDescription by remember { mutableStateOf("") }
    var publishTags by remember { mutableStateOf("") }
    var isGeneratingPublishKit by remember { mutableStateOf(false) }

    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun exitMediaSelection() {
        mediaSelectionMode = false
        selectedMediaPaths.clear()
    }

    fun deleteProjectMedia(paths: List<String>) {
        if (paths.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val ok = LinuxRuntimeManager.deleteStudioMediaFiles(paths)
            val refreshed = LinuxRuntimeManager.fetchStudioMediaIndex(project = workspaceName)
            withContext(Dispatchers.Main) {
                projectMedia.clear()
                projectMedia.addAll(refreshed)
                exitMediaSelection()
                if (ok) {
                    statusMessage = "${paths.size} file dihapus"
                } else {
                    errorMessage = "Sebagian file gagal dihapus"
                }
            }
        }
    }

    // Modals
    var showFilesModal by remember { mutableStateOf(false) }
    var showLibraryPickerForScene by remember { mutableStateOf<Int?>(null) }
    var activeAudioPickingType by remember { mutableStateOf<String?>(null) } // "vo" or "bgm"

    BackHandler {
        when {
            showCopilotSheet -> showCopilotSheet = false
            showLibraryPickerForScene != null -> showLibraryPickerForScene = null
            activeAudioPickingType != null -> activeAudioPickingType = null
            selectedProjectMedia != null -> selectedProjectMedia = null
            mediaSelectionMode -> exitMediaSelection()
            else -> onBack()
        }
    }
    var showApplyPatternDialog by remember { mutableStateOf(false) }
    val availablePatterns = remember { mutableStateListOf<PatternItem>() }
    var showSavePatternDialog by remember { mutableStateOf(false) }
    var newPatternNameInput by remember { mutableStateOf("") }

    val libraryAssets = remember { mutableStateListOf<Pair<String, String>>() } // cat, name
    val rawFiles = remember { mutableStateListOf<WorkspaceFileItem>() }
    val projectAudioFiles = remember { mutableStateListOf<String>() }

    // Audio Player
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var playingAudioPath by remember { mutableStateOf<String?>(null) }

    fun stopAudio() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        playingAudioPath = null
    }

    fun playAudio(file: File) {
        if (!file.exists()) return
        if (playingAudioPath == file.absolutePath) {
            stopAudio()
            return
        }
        stopAudio()
        try {
            val mp = MediaPlayer()
            mp.setDataSource(file.absolutePath)
            mp.prepare()
            mp.start()
            mp.setOnCompletionListener { stopAudio() }
            mediaPlayer = mp
            playingAudioPath = file.absolutePath
        } catch (_: Exception) {
            stopAudio()
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopAudio() }
    }

    // Auto-clear notification timer
    LaunchedEffect(statusMessage) {
        if (statusMessage != null) {
            delay(3000)
            statusMessage = null
        }
    }

    fun loadProject() {
        scope.launch(Dispatchers.IO) {
            val res = LinuxRuntimeManager.getProject(workspaceName)
            res.onSuccess { proj ->
                withContext(Dispatchers.Main) {
                    aspectRatio = proj.optString("aspect_ratio", "9:16")
                    projectStage = proj.optString("stage", "script")
                    outputFile = if (proj.has("output_file") && !proj.isNull("output_file")) proj.optString("output_file") else null

                    // Audio
                    val audioObj = proj.optJSONObject("audio")
                    if (audioObj != null) {
                        voFile = if (audioObj.has("vo_file") && !audioObj.isNull("vo_file")) audioObj.optString("vo_file") else null
                        bgmFile = if (audioObj.has("bgm_file") && !audioObj.isNull("bgm_file")) audioObj.optString("bgm_file") else null
                        bgmVolume = audioObj.optDouble("bgm_volume", 0.18).toFloat()
                        autoDuck = audioObj.optBoolean("auto_duck", true)
                    }

                    // Scenes
                    val arr = proj.optJSONArray("scenes")
                    scenesList.clear()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val sc = arr.optJSONObject(i) ?: continue
                            scenesList.add(
                                SceneItem(
                                    id = sc.optString("id", "scene_${i + 1}"),
                                    narration = sc.optString("narration", sc.optString("text", "")),
                                    prompt = sc.optString("prompt", ""),
                                    visual = sc.optString("visual", ""),
                                    duration = sc.optDouble("duration", 4.0).toFloat(),
                                    beatRole = sc.optString("beat_role", sc.optString("title", "Beat"))
                                )
                            )
                        }
                    }

                    // Check output file size if exists
                    if (!outputFile.isNullOrBlank()) {
                        val outFile = LinuxRuntimeManager.getWorkspaceFile(workspaceName, outputFile!!)
                        if (outFile.exists()) {
                            outputFileSize = outFile.length()
                        }
                    }

                    // Publish Kit
                    val pkObj = proj.optJSONObject("publish_kit")
                    if (pkObj != null) {
                        publishTitle = pkObj.optString("title", "")
                        publishDescription = pkObj.optString("description", "")
                        publishTags = pkObj.optString("tags", "")
                    }
                    if (aspectRatio == "16:9" && subtitlePresetIndex == 0) {
                        subtitlePresetIndex = 2
                    }
                }
            }

            // Load main script text
            val scriptRes = LinuxRuntimeManager.readWorkspaceTextFile(workspaceName, "scripts/main.txt")
            scriptRes.onSuccess { text ->
                withContext(Dispatchers.Main) {
                    if (text.isNotBlank()) scriptText = text
                }
            }

            // Scan audio directory
            val wsAudioDir = File(LinuxRuntimeManager.getWorkspaceDir(workspaceName), "audio")
            val audioList = mutableListOf<String>()
            if (wsAudioDir.exists() && wsAudioDir.isDirectory) {
                wsAudioDir.listFiles()?.forEach { f ->
                    if (f.isFile && f.extension.lowercase(Locale.ROOT) in listOf("mp3", "m4a", "wav", "aac", "ogg")) {
                        audioList.add(f.name)
                    }
                }
            }
            withContext(Dispatchers.Main) {
                projectAudioFiles.clear()
                projectAudioFiles.addAll(audioList.sorted())
            }
        }
    }

    LaunchedEffect(workspaceName) {
        loadProject()
    }

    fun saveProjectData(onDone: (() -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val projObj = JSONObject().apply {
                put("name", workspaceName)
                put("aspect_ratio", aspectRatio)
                put("stage", projectStage)
                if (outputFile != null) put("output_file", outputFile)
                put("updated_at", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.format(java.util.Date()))

                val audioObj = JSONObject().apply {
                    put("vo_file", voFile)
                    put("bgm_file", bgmFile)
                    put("bgm_volume", bgmVolume.toDouble())
                    put("auto_duck", autoDuck)
                }
                put("audio", audioObj)

                val scenesArr = JSONArray()
                scenesList.forEach { sc ->
                    val scObj = JSONObject().apply {
                        put("id", sc.id)
                        put("title", sc.beatRole)
                        put("beat_role", sc.beatRole)
                        put("narration", sc.narration)
                        put("prompt", sc.prompt)
                        put("visual", sc.visual)
                        put("duration", sc.duration.toDouble())
                    }
                    scenesArr.put(scObj)
                }
                put("scenes", scenesArr)
            }

            val res = LinuxRuntimeManager.saveProject(workspaceName, projObj)
            withContext(Dispatchers.Main) {
                res.onSuccess {
                    statusMessage = "Project board saved"
                    onDone?.invoke()
                }.onFailure { err ->
                    errorMessage = err.message ?: "Failed to save project"
                }
            }
        }
    }

    fun saveScriptContent() {
        scope.launch(Dispatchers.IO) {
            val scriptsDir = File(LinuxRuntimeManager.getWorkspaceDir(workspaceName), "scripts")
            if (!scriptsDir.exists()) scriptsDir.mkdirs()
            val file = File(scriptsDir, "main.txt")
            file.writeText(scriptText)
            withContext(Dispatchers.Main) {
                statusMessage = "Script saved to scripts/main.txt"
            }
        }
    }

    fun splitScriptToScenes() {
        if (scriptText.isBlank()) {
            errorMessage = "Script is empty"
            return
        }

        val rawBlocks = scriptText.split(Regex("(?:\r?\n){2,}")).map { it.trim() }.filter { it.isNotEmpty() }
        val generatedScenes = mutableListOf<SceneItem>()

        rawBlocks.forEachIndexed { index, block ->
            val wordCount = block.split(Regex("\\s+")).filter { it.isNotEmpty() }.size
            val estDur = (wordCount * (60f / 130f)).coerceIn(3.0f, 10.0f)
            val roundedDur = (Math.round(estDur * 2.0) / 2.0).toFloat()

            val sceneId = "scene_${String.format(Locale.US, "%02d", index + 1)}"
            generatedScenes.add(
                SceneItem(
                    id = sceneId,
                    narration = block,
                    prompt = "Cinematic b-roll visualization: $block",
                    visual = "",
                    duration = roundedDur
                )
            )
        }

        scenesList.clear()
        scenesList.addAll(generatedScenes)
        saveProjectData {
            selectedBoardTab = BOARD_SCENE
            statusMessage = "Generated ${generatedScenes.size} scenes from script"
        }
    }

    // Visual Import Launcher
    var activeSceneIndexForImport by remember { mutableStateOf<Int?>(null) }
    val visualImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null && activeSceneIndexForImport != null) {
            val sceneIdx = activeSceneIndexForImport!!
            scope.launch(Dispatchers.IO) {
                val res = LinuxRuntimeManager.importFileToWorkspaceAssets(context, workspaceName, uri)
                withContext(Dispatchers.Main) {
                    res.onSuccess { relPath ->
                        if (sceneIdx in scenesList.indices) {
                            scenesList[sceneIdx] = scenesList[sceneIdx].copy(visual = relPath)
                            saveProjectData()
                            statusMessage = "Visual imported to Scene ${sceneIdx + 1}"
                        }
                    }.onFailure { err ->
                        errorMessage = "Import failed: ${err.message}"
                    }
                }
            }
        }
    }

    val batchVisualImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty() && scenesList.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                val importedPaths = mutableListOf<String>()
                for (uri in uris) {
                    val res = LinuxRuntimeManager.importFileToWorkspaceAssets(context, workspaceName, uri)
                    res.onSuccess { relPath -> importedPaths.add(relPath) }
                }
                withContext(Dispatchers.Main) {
                    if (importedPaths.isNotEmpty()) {
                        val firstEmptyIdx = scenesList.indexOfFirst { it.visual.isBlank() }
                        var targetIdx = if (firstEmptyIdx >= 0) firstEmptyIdx else 0
                        var assignedCount = 0
                        for (relPath in importedPaths) {
                            if (targetIdx in scenesList.indices) {
                                scenesList[targetIdx] = scenesList[targetIdx].copy(visual = relPath)
                                targetIdx++
                                assignedCount++
                            }
                        }
                        saveProjectData()
                        statusMessage = "$assignedCount visual diimpor & dipasangkan"
                    } else {
                        errorMessage = "Gagal mengimpor file visual"
                    }
                }
            }
        } else if (uris.isNotEmpty()) {
            errorMessage = "Buat adegan terlebih dahulu sebelum Batch Import"
        }
    }

    // Polling render status
    LaunchedEffect(isRendering) {
        while (isRendering) {
            delay(1000)
            val res = LinuxRuntimeManager.getRenderStatus(workspaceName)
            res.onSuccess { statusObj ->
                val st = statusObj.optString("status", "idle")
                renderProgress = statusObj.optInt("progress", 0)
                renderStep = statusObj.optString("step", "")

                if (st == "done") {
                    isRendering = false
                    outputFile = statusObj.optString("output_file", "")
                    outputFileSize = statusObj.optLong("size", 0L)
                    renderProgress = 100
                    statusMessage = "Render completed successfully"
                    loadProject()
                } else if (st == "error") {
                    isRendering = false
                    renderError = statusObj.optString("error", "Render failed")
                    errorMessage = renderError
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        loadProject()
    }

    val uiSyncVersion by LinuxRuntimeManager.uiSyncVersion.collectAsState()
    LaunchedEffect(uiSyncVersion) {
        if (uiSyncVersion > 0L) {
            loadProject()
        }
    }
    LaunchedEffect(selectedBoardTab) {
        if (selectedBoardTab == BOARD_ASSETS) {
            projectMedia.clear()
            projectMedia.addAll(LinuxRuntimeManager.fetchStudioMediaIndex(project = workspaceName))
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
        // TOP BAR
        StudioTopBar(
            title = workspaceName,
            subtitle = "Project Production Board",
            onBack = onBack,
            actions = {
                StudioBadge(text = aspectRatio, isAccent = true)
                Spacer(modifier = Modifier.width(4.dp))
                StudioSmallButton(
                    text = "Refresh",
                    onClick = {
                        loadProject()
                        statusMessage = "Project refreshed from disk"
                    }
                )
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(StudioSurfaceElevated)
                        .clickable { showCopilotSheet = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = "Co-Pilot",
                        tint = TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        )

        // STATUS BAR (MESSAGES)
        if (statusMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioBadgeGreenBg)
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(0.dp))
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(
                    text = statusMessage!!,
                    fontFamily = FontFamily.Default,
                    fontSize = 12.sp,
                    color = StudioBadgeGreenText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioDangerBg)
                    .border(0.5.dp, StudioBorder, RoundedCornerShape(0.dp))
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(
                    text = errorMessage!!,
                    fontFamily = FontFamily.Default,
                    fontSize = 12.sp,
                    color = StudioDangerText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Stage board: 0 Naskah, 1 Voice, 2 Scene, 3 Aset, 4 Render
        AnimatedContent(
            targetState = selectedBoardTab,
            transitionSpec = {
                studioPipelineTransition(targetState > initialState)
            },
            label = "pipelineContentTransition",
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { tabIndex ->
            when (tabIndex) {
                0 -> {
                    // STAGE 0: NASKAH
                    val words = scriptText.split(Regex("\\s+")).filter { it.isNotBlank() }.size
                    val estMin = (words / 130f)
                    val estSec = Math.round(estMin * 60)

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        StudioCard {
                            StudioSectionHeader(title = "Naskah Utama")
                            Text(
                                text = "Tulis naskah konten lengkap di bawah ini. Naskah otomatis tersimpan di scripts/main.txt.",
                                fontFamily = FontFamily.Default,
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            StudioTextField(
                                value = scriptText,
                                onValueChange = { scriptText = it },
                                placeholder = "Tulis atau tempel naskah konten di sini...",
                                singleLine = false,
                                minLines = 8,
                                maxLines = 14,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "$words words • ~$estSec sec (${String.format(Locale.US, "%.1f min", estMin)}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = TextMuted
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    StudioSecondaryButton(
                                        text = "Save Script",
                                        onClick = { saveScriptContent() },
                                        height = 36.dp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    StudioPrimaryButton(
                                        text = "Split Scenes",
                                        onClick = { splitScriptToScenes() },
                                        height = 36.dp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }

                1 -> {
                    // STAGE 1: VOICE
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // VOICEOVER TRACK
                        StudioCard {
                            StudioSectionHeader(
                                title = "Voiceover Track",
                                action = {
                                    if (onNavigateToVoice != null) {
                                        StudioSmallButton(
                                            text = "Open Voice Studio",
                                            onClick = onNavigateToVoice
                                        )
                                    }
                                }
                            )
                            Text(
                                text = "Pilih rekaman suara atau hasil TTS dari folder audio/ proyek.",
                                fontFamily = FontFamily.Default,
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioSurfaceElevated)
                                    .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "TRACK VO",
                                        fontFamily = FontFamily.Default,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextMuted
                                    )
                                    Text(
                                        text = voFile ?: "No VO attached",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        color = if (voFile != null) StudioBadgeGreenText else TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (voFile != null) {
                                        val targetFile = LinuxRuntimeManager.getWorkspaceFile(workspaceName, "audio/$voFile")
                                        val isPlaying = playingAudioPath == targetFile.absolutePath
                                        StudioSmallButton(
                                            text = if (isPlaying) "Stop" else "Play",
                                            onClick = { playAudio(targetFile) }
                                        )
                                    }
                                    StudioSmallButton(
                                        text = "Select",
                                        onClick = { activeAudioPickingType = "vo" }
                                    )
                                    if (voFile != null) {
                                        StudioSmallButton(
                                            text = "Clear",
                                            isDanger = true,
                                            onClick = {
                                                voFile = null
                                                saveProjectData()
                                            }
                                        )
                                    }
                                }
                            }

                            if (voFile != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                StudioSmallButton(
                                    text = "Match VO Duration to Scenes",
                                    onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            val res = LinuxRuntimeManager.syncVoDuration(workspaceName)
                                            withContext(Dispatchers.Main) {
                                                res.onSuccess {
                                                    statusMessage = "Scene duration synchronized with VO audio"
                                                    loadProject()
                                                }.onFailure { err ->
                                                    errorMessage = err.message ?: "Sync VO failed"
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                        }

                        // BACKGROUND MUSIC (BGM)
                        StudioCard {
                            StudioSectionHeader(title = "Background Music (BGM)")
                            Text(
                                text = "Pilih musik latar dari folder audio/ atau pustaka aset.",
                                fontFamily = FontFamily.Default,
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioSurfaceElevated)
                                    .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "TRACK BGM",
                                        fontFamily = FontFamily.Default,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextMuted
                                    )
                                    Text(
                                        text = bgmFile ?: "No BGM attached",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        color = if (bgmFile != null) StudioAccent else TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (bgmFile != null) {
                                        val targetFile = LinuxRuntimeManager.getWorkspaceFile(workspaceName, "audio/$bgmFile")
                                        val isPlaying = playingAudioPath == targetFile.absolutePath
                                        StudioSmallButton(
                                            text = if (isPlaying) "Stop" else "Play",
                                            onClick = { playAudio(targetFile) }
                                        )
                                    }
                                    StudioSmallButton(
                                        text = "Select",
                                        onClick = { activeAudioPickingType = "bgm" }
                                    )
                                    if (bgmFile != null) {
                                        StudioSmallButton(
                                            text = "Clear",
                                            isDanger = true,
                                            onClick = {
                                                bgmFile = null
                                                saveProjectData()
                                            }
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Volume presets
                            Text(
                                text = "VOLUME BGM: ${Math.round(bgmVolume * 100)}%",
                                fontFamily = FontFamily.Default,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextMuted
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(0.10f to "10%", 0.18f to "18%", 0.25f to "25%", 0.35f to "35%").forEach { (vol, label) ->
                                    val isSelected = Math.abs(bgmVolume - vol) < 0.02f
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isSelected) StudioPrimary else StudioSurfaceElevated)
                                            .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                            .clickable {
                                                bgmVolume = vol
                                                saveProjectData()
                                            }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) StudioBg else TextPrimary
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Auto-Ducking toggle
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Auto-Ducking",
                                        fontFamily = FontFamily.Default,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = "Turunkan volume BGM secara otomatis saat ada suara VO.",
                                        fontFamily = FontFamily.Default,
                                        fontSize = 11.sp,
                                        color = TextSecondary
                                    )
                                }
                                Switch(
                                    checked = autoDuck,
                                    onCheckedChange = {
                                        autoDuck = it
                                        saveProjectData()
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = StudioPrimary,
                                        checkedTrackColor = StudioAccent,
                                        uncheckedThumbColor = TextMuted,
                                        uncheckedTrackColor = StudioSurfaceElevated
                                    )
                                )
                            }
                        }
                    }
                }

                2 -> {
                    // STAGE 2: SCENE (visual)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StudioSmallButton(
                                text = "Apply Pattern",
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        val res = LinuxRuntimeManager.listPatterns()
                                        val arr = res.optJSONArray("patterns")
                                        val list = mutableListOf<PatternItem>()
                                        if (arr != null) {
                                            for (i in 0 until arr.length()) {
                                                val obj = arr.optJSONObject(i) ?: continue
                                                val bArr = obj.optJSONArray("beats")
                                                val beats = mutableListOf<PatternBeat>()
                                                if (bArr != null) {
                                                    for (j in 0 until bArr.length()) {
                                                        val b = bArr.optJSONObject(j) ?: continue
                                                        beats.add(
                                                            PatternBeat(
                                                                role = b.optString("role", "Beat"),
                                                                duration = b.optDouble("duration", 3.0).toFloat()
                                                            )
                                                        )
                                                    }
                                                }
                                                list.add(
                                                    PatternItem(
                                                        id = obj.optString("id", ""),
                                                        name = obj.optString("name", "Pola Ritme"),
                                                        aspectRatio = obj.optString("aspect_ratio", "9:16"),
                                                        beatsCount = obj.optInt("beats_count", beats.size),
                                                        totalDuration = obj.optDouble("total_duration", 0.0).toFloat(),
                                                        beats = beats
                                                    )
                                                )
                                            }
                                        }
                                        withContext(Dispatchers.Main) {
                                            availablePatterns.clear()
                                            availablePatterns.addAll(list)
                                            showApplyPatternDialog = true
                                        }
                                    }
                                }
                            )
                            StudioSmallButton(
                                text = "Save as Pattern",
                                enabled = scenesList.isNotEmpty(),
                                onClick = {
                                    newPatternNameInput = "$workspaceName Pattern"
                                    showSavePatternDialog = true
                                }
                            )
                            StudioSmallButton(
                                text = "Match VO",
                                enabled = !voFile.isNullOrBlank(),
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        val res = LinuxRuntimeManager.syncVoDuration(workspaceName)
                                        withContext(Dispatchers.Main) {
                                            res.onSuccess {
                                                statusMessage = "Scene duration synchronized with VO audio"
                                                loadProject()
                                            }.onFailure { err ->
                                                errorMessage = err.message ?: "Sync VO failed"
                                            }
                                        }
                                    }
                                }
                            )
                            StudioSmallButton(
                                text = "Ask Agent",
                                onClick = {
                                    ChatController.setDraftPrompt("Bantu susun ulang adegan dan beat_role untuk project '$workspaceName': ")
                                    onNavigateToAgent?.invoke()
                                }
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StudioSmallButton(
                                text = "Copy All Prompts",
                                enabled = scenesList.isNotEmpty(),
                                onClick = {
                                    val compiled = scenesList.mapIndexed { idx, sc ->
                                        val num = String.format(Locale.US, "%02d", idx + 1)
                                        "Scene $num: ${sc.prompt.ifBlank { sc.narration }}"
                                    }.joinToString("\n\n")
                                    clipboardManager.setText(AnnotatedString(compiled))
                                    statusMessage = "Semua prompt disalin ke clipboard"
                                },
                                modifier = Modifier.weight(1f)
                            )
                            StudioSmallButton(
                                text = "Batch Import",
                                isPrimary = true,
                                enabled = scenesList.isNotEmpty(),
                                onClick = {
                                    batchVisualImportLauncher.launch("*/*")
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            if (scenesList.isEmpty()) {
                                item {
                                    StudioCard {
                                        Text(
                                            text = "Belum ada adegan. Buka tab Script dan klik 'Split to Scenes' atau tambah adegan manual di bawah.",
                                            fontFamily = FontFamily.Default,
                                            fontSize = 12.sp,
                                            color = TextSecondary
                                        )
                                    }
                                }
                            } else {
                                itemsIndexed(scenesList) { index, scene ->
                                    StudioCard {
                                        // Header: Scene 01 + Duration + Actions
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                StudioBadge(
                                                    text = "Scene ${String.format(Locale.US, "%02d", index + 1)}",
                                                    isAccent = true
                                                )

                                                StudioTextField(
                                                    value = scene.beatRole,
                                                    onValueChange = { scene.beatRole = it },
                                                    placeholder = "Role",
                                                    singleLine = true,
                                                    modifier = Modifier.width(90.dp)
                                                )

                                                // Duration stepper
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    StudioSmallButton(
                                                        text = "-0.5s",
                                                        onClick = {
                                                            val newDur = (scene.duration - 0.5f).coerceAtLeast(1.0f)
                                                            scenesList[index] = scene.copy(duration = newDur)
                                                        }
                                                    )
                                                    Text(
                                                        text = "${String.format(Locale.US, "%.1f", scene.duration)}s",
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 11.sp,
                                                        color = TextPrimary
                                                    )
                                                    StudioSmallButton(
                                                        text = "+0.5s",
                                                        onClick = {
                                                            val newDur = (scene.duration + 0.5f).coerceAtMost(30.0f)
                                                            scenesList[index] = scene.copy(duration = newDur)
                                                        }
                                                    )
                                                }
                                            }

                                            // Reorder & Delete
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                if (index > 0) {
                                                    StudioSmallButton(
                                                        text = "Up",
                                                        onClick = {
                                                            val prev = scenesList[index - 1]
                                                            scenesList[index - 1] = scene
                                                            scenesList[index] = prev
                                                        }
                                                    )
                                                }
                                                if (index < scenesList.size - 1) {
                                                    StudioSmallButton(
                                                        text = "Down",
                                                        onClick = {
                                                            val next = scenesList[index + 1]
                                                            scenesList[index + 1] = scene
                                                            scenesList[index] = next
                                                        }
                                                    )
                                                }
                                                StudioSmallButton(
                                                    text = "Delete",
                                                    isDanger = true,
                                                    onClick = {
                                                        scenesList.removeAt(index)
                                                    }
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(8.dp))

                                        // Narration Input
                                        Text(
                                            text = "NARASI",
                                            fontFamily = FontFamily.Default,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = TextMuted
                                        )
                                        Spacer(modifier = Modifier.height(3.dp))
                                        StudioTextField(
                                            value = scene.narration,
                                            onValueChange = {
                                                scenesList[index] = scene.copy(narration = it)
                                            },
                                            placeholder = "Teks narasi untuk adegan ini...",
                                            singleLine = false,
                                            minLines = 2,
                                            maxLines = 4
                                        )

                                        Spacer(modifier = Modifier.height(8.dp))

                                        // Prompt Input + Copy Prompt
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "PROMPT VISUAL",
                                                fontFamily = FontFamily.Default,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = TextMuted
                                            )
                                            if (scene.prompt.isNotBlank()) {
                                                StudioSmallButton(
                                                    text = "Copy Prompt",
                                                    onClick = {
                                                        clipboardManager.setText(AnnotatedString(scene.prompt))
                                                        statusMessage = "Prompt copied to clipboard"
                                                    }
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(3.dp))
                                        StudioTextField(
                                            value = scene.prompt,
                                            onValueChange = {
                                                scenesList[index] = scene.copy(prompt = it)
                                            },
                                            placeholder = "Deskripsi gambar / prompt AI visual...",
                                            singleLine = false,
                                            minLines = 2,
                                            maxLines = 3
                                        )

                                        Spacer(modifier = Modifier.height(8.dp))

                                        // Visual Slot
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(StudioSurfaceElevated)
                                                .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "VISUAL SLOT",
                                                    fontFamily = FontFamily.Default,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = TextMuted
                                                )
                                                Text(
                                                    text = if (scene.visual.isNotBlank()) scene.visual else "Empty Visual",
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    color = if (scene.visual.isNotBlank()) StudioAccent else TextSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                StudioSmallButton(
                                                    text = "From Library",
                                                    onClick = {
                                                        scope.launch(Dispatchers.IO) {
                                                            val res = LinuxRuntimeManager.listLibraryAssets()
                                                            val arr = res.optJSONArray("assets")
                                                            val list = mutableListOf<Pair<String, String>>()
                                                            if (arr != null) {
                                                                for (i in 0 until arr.length()) {
                                                                    val obj = arr.optJSONObject(i) ?: continue
                                                                    val cat = obj.optString("category", "")
                                                                    val name = obj.optString("name", "")
                                                                    if (name.isNotBlank()) list.add(cat to name)
                                                                }
                                                            }
                                                            withContext(Dispatchers.Main) {
                                                                libraryAssets.clear()
                                                                libraryAssets.addAll(list)
                                                                showLibraryPickerForScene = index
                                                            }
                                                        }
                                                    }
                                                )
                                                StudioSmallButton(
                                                    text = "Import",
                                                    onClick = {
                                                        activeSceneIndexForImport = index
                                                        visualImportLauncher.launch("*/*")
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Bottom Actions: + Add Scene & Save Board
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StudioSecondaryButton(
                                text = "+ Add Scene",
                                onClick = {
                                    val nextNum = scenesList.size + 1
                                    scenesList.add(
                                        SceneItem(
                                            id = "scene_${String.format(Locale.US, "%02d", nextNum)}",
                                            narration = "",
                                            prompt = "",
                                            visual = "",
                                            duration = 4.0f
                                        )
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                            StudioPrimaryButton(
                                text = "Save Board",
                                onClick = { saveProjectData() },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                3 -> {
                    // STAGE 3: ASET (galeri media)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                    ) {
                        val filters = listOf("All", "Videos", "Images", "Audio", "Renders", "Docs")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            filters.forEach { f ->
                                val sel = assetFilter == f
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (sel) StudioSurfaceElevated else StudioBg)
                                        .clickable {
                                            assetFilter = f
                                            exitMediaSelection()
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = f,
                                        fontSize = 11.sp,
                                        color = if (sel) TextPrimary else TextMuted
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        if (mediaSelectionMode) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioSurfaceElevated)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${selectedMediaPaths.size} dipilih",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(StudioSurface)
                                            .clickable { exitMediaSelection() }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text(text = "Batal", fontSize = 11.sp, color = TextPrimary)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(StudioDangerRed)
                                            .clickable {
                                                if (selectedMediaPaths.isNotEmpty()) {
                                                    pendingMediaDelete = selectedMediaPaths.toList()
                                                }
                                            }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = "Hapus (${selectedMediaPaths.size})",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StudioBg
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        val filteredProjectMedia = projectMedia.filter { m ->
                            when (assetFilter) {
                                "Videos" -> m.type == "video"
                                "Images" -> m.type == "image"
                                "Audio" -> m.type == "audio"
                                "Renders" -> m.category == "render"
                                "Docs" -> m.type == "doc"
                                else -> m.type == "video" || m.type == "image" || m.type == "audio"
                            }
                        }

                        if (filteredProjectMedia.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (assetFilter == "Docs") "No documents found." else "No media found.",
                                    fontSize = 12.sp,
                                    color = TextMuted
                                )
                            }
                        } else if (assetFilter == "Docs") {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                contentPadding = PaddingValues(bottom = 24.dp)
                            ) {
                                items(filteredProjectMedia) { media ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(StudioSurface)
                                            .clickable { selectedProjectMedia = media }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = media.name,
                                                fontSize = 12.sp,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = media.relativePath,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 9.sp,
                                                color = TextMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = "${(media.sizeBytes / 1024L).coerceAtLeast(1L)} KB",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 9.sp,
                                            color = TextMuted
                                        )
                                    }
                                }
                            }
                        } else {
                            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                                columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 24.dp)
                            ) {
                                items(filteredProjectMedia) { media ->
                                    val isSelected = selectedMediaPaths.contains(media.relativePath)
                                    Box(
                                        modifier = Modifier
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(StudioSurface)
                                            .combinedClickable(
                                                onClick = {
                                                    if (mediaSelectionMode) {
                                                        if (isSelected) {
                                                            selectedMediaPaths.remove(media.relativePath)
                                                        } else {
                                                            selectedMediaPaths.add(media.relativePath)
                                                        }
                                                        if (selectedMediaPaths.isEmpty()) {
                                                            mediaSelectionMode = false
                                                        }
                                                    } else {
                                                        selectedProjectMedia = media
                                                    }
                                                },
                                                onLongClick = {
                                                    mediaSelectionMode = true
                                                    if (!selectedMediaPaths.contains(media.relativePath)) {
                                                        selectedMediaPaths.add(media.relativePath)
                                                    }
                                                }
                                            )
                                    ) {
                                        StudioMediaThumbnail(
                                            media = media,
                                            fullUrl = LinuxRuntimeManager.getFullThumbUrl(media),
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        if (mediaSelectionMode) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(6.dp)
                                                    .size(18.dp)
                                                    .clip(CircleShape)
                                                    .background(if (isSelected) StudioPrimary else Color(0x88000000))
                                                    .border(1.dp, if (isSelected) StudioPrimary else TextMuted, CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Check,
                                                        contentDescription = "Selected",
                                                        tint = StudioBg,
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                4 -> {
                    // STAGE 4: RENDER (export & publish kit)
                    val visualsCount = scenesList.count { it.visual.isNotBlank() }
                    val totalScenes = scenesList.size
                    val totalDuration = scenesList.sumOf { it.duration.toDouble() }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // READINESS CARD
                        StudioCard {
                            StudioSectionHeader(title = "Kesiapan Produksi")
                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(text = "Total Durasi", fontSize = 11.sp, color = TextMuted)
                                    Text(
                                        text = "${String.format(Locale.US, "%.1f", totalDuration)}s",
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary
                                    )
                                }
                                Column {
                                    Text(text = "Adegan", fontSize = 11.sp, color = TextMuted)
                                    Text(
                                        text = "$totalScenes Adegan",
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary
                                    )
                                }
                                Column {
                                    Text(text = "Visual Terpasang", fontSize = 11.sp, color = TextMuted)
                                    Text(
                                        text = "$visualsCount / $totalScenes",
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = if (visualsCount == totalScenes && totalScenes > 0) StudioBadgeGreenText else TextSecondary
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(text = "Track VO", fontSize = 11.sp, color = TextMuted)
                                    Text(
                                        text = if (voFile != null) "Siap" else "Kosong",
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (voFile != null) StudioBadgeGreenText else TextMuted
                                    )
                                }
                                Column {
                                    Text(text = "Track BGM", fontSize = 11.sp, color = TextMuted)
                                    Text(
                                        text = if (bgmFile != null) "Aktif (${Math.round(bgmVolume * 100)}%)" else "Tidak Aktif",
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (bgmFile != null) StudioAccent else TextMuted
                                    )
                                }
                                Column {
                                    Text(text = "Rasio Target", fontSize = 11.sp, color = TextMuted)
                                    Text(
                                        text = aspectRatio,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = StudioAccent
                                    )
                                }
                            }
                        }

                        // RENDER OPTIONS
                        StudioCard {
                            StudioSectionHeader(title = "Opsi Render Video")
                            Spacer(modifier = Modifier.height(6.dp))

                            // Burn-in Subtitles
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Burn-in Subtitles",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = "Tempel subtitle otomatis dari teks narasi ke video.",
                                        fontSize = 11.sp,
                                        color = TextSecondary
                                    )
                                }
                                Switch(
                                    checked = burnSubtitles,
                                    onCheckedChange = { burnSubtitles = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = StudioPrimary,
                                        checkedTrackColor = StudioAccent,
                                        uncheckedThumbColor = TextMuted,
                                        uncheckedTrackColor = StudioSurfaceElevated
                                    )
                                )
                            }

                            if (burnSubtitles) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "POSISI SUBTITLE SAFE-ZONE",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextMuted
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                StudioSegmentedControl(
                                    options = subtitlePresetOptions,
                                    selectedIndex = subtitlePresetIndex,
                                    onSelect = { subtitlePresetIndex = it }
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            // Gentle Motion
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Gentle Motion (Images)",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = "Efek slow zoom halus pada visual gambar statis.",
                                        fontSize = 11.sp,
                                        color = TextSecondary
                                    )
                                }
                                Switch(
                                    checked = gentleMotion,
                                    onCheckedChange = { gentleMotion = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = StudioPrimary,
                                        checkedTrackColor = StudioAccent,
                                        uncheckedThumbColor = TextMuted,
                                        uncheckedTrackColor = StudioSurfaceElevated
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            // Resolution control
                            Text(
                                text = "RESOLUSI OUTPUT",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextMuted
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            StudioSegmentedControl(
                                options = resolutionOptions,
                                selectedIndex = resolutionIndex,
                                onSelect = { resolutionIndex = it }
                            )
                        }

                        StudioSecondaryButton(
                            text = "Promote to DNA",
                            enabled = scenesList.isNotEmpty(),
                            onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val res = LinuxRuntimeManager.promoteWorkspaceDna(workspaceName)
                                    withContext(Dispatchers.Main) {
                                        if (res.optString("status") == "ok") {
                                            val trait = res.optString("learned_trait", "")
                                            statusMessage = "Promoted to Channel DNA: $trait"
                                        } else {
                                            errorMessage = res.optString("error", "Failed to promote to DNA")
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        // PROGRESS BAR / ACTION BUTTON
                        if (isRendering) {
                            StudioCard {
                                StudioSectionHeader(title = "Proses Render Berjalan")
                                Spacer(modifier = Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { renderProgress / 100f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = StudioAccent,
                                    trackColor = StudioSurfaceElevated
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = renderStep,
                                        fontFamily = FontFamily.Default,
                                        fontSize = 12.sp,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "$renderProgress%",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = StudioAccent
                                    )
                                }
                            }
                        } else {
                            StudioPrimaryButton(
                                text = "Render Video",
                                enabled = scenesList.isNotEmpty(),
                                onClick = {
                                    isRendering = true
                                    renderProgress = 5
                                    renderStep = "Mengirim tugas render ke FFmpeg..."
                                    renderError = null
                                    val resStr = if (resolutionIndex == 1) "1080p" else "720p"
                                    val subPresetKey = when (subtitlePresetIndex) {
                                        1 -> "center_bold"
                                        2 -> "bottom_169"
                                        else -> "safe_916"
                                    }
                                    scope.launch(Dispatchers.IO) {
                                        val res = LinuxRuntimeManager.startRender(
                                            workspace = workspaceName,
                                            burnSubtitles = burnSubtitles,
                                            motion = gentleMotion,
                                            resolution = resStr,
                                            subtitlePreset = subPresetKey
                                        )
                                        withContext(Dispatchers.Main) {
                                            res.onFailure { err ->
                                                isRendering = false
                                                errorMessage = err.message ?: "Failed to start render"
                                            }
                                        }
                                    }
                                }
                            )
                        }

                        // RESULT CARD
                        if (!outputFile.isNullOrBlank()) {
                            val targetFile = LinuxRuntimeManager.getWorkspaceFile(workspaceName, outputFile!!)
                            if (targetFile.exists()) {
                                val sizeMb = String.format(Locale.US, "%.1f MB", targetFile.length() / (1024.0 * 1024.0))
                                StudioCard {
                                    StudioSectionHeader(title = "Hasil Render Terkini")
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = targetFile.name,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = "$sizeMb • $aspectRatio • ${targetFile.parentFile?.name}/${targetFile.name}",
                                        fontFamily = FontFamily.Default,
                                        fontSize = 11.sp,
                                        color = TextSecondary
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        StudioSecondaryButton(
                                            text = "Play",
                                            onClick = {
                                                try {
                                                    val uri = FileProvider.getUriForFile(
                                                        context,
                                                        "${context.packageName}.fileprovider",
                                                        targetFile
                                                    )
                                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                                        setDataAndType(uri, "video/mp4")
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    }
                                                    context.startActivity(intent)
                                                } catch (e: Exception) {
                                                    errorMessage = "Cannot open player: ${e.message}"
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        StudioPrimaryButton(
                                            text = "Export",
                                            onClick = {
                                                val expRes = LinuxRuntimeManager.exportFileToDownloads(context, targetFile)
                                                expRes.onSuccess { path ->
                                                    statusMessage = "Exported: $path"
                                                }.onFailure { err ->
                                                    errorMessage = "Export failed: ${err.message}"
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }

                        // PUBLISH KIT
                        StudioCard {
                            StudioSectionHeader(
                                title = "Publish Kit",
                                action = {
                                    StudioSmallButton(
                                        text = if (isGeneratingPublishKit) "Generating..." else "Generate Metadata",
                                        isPrimary = true,
                                        enabled = !isGeneratingPublishKit,
                                        onClick = {
                                            isGeneratingPublishKit = true
                                            scope.launch(Dispatchers.IO) {
                                                val res = LinuxRuntimeManager.generatePublishKit(workspaceName)
                                                withContext(Dispatchers.Main) {
                                                    isGeneratingPublishKit = false
                                                    res.onSuccess { kit ->
                                                        publishTitle = kit.optString("title", "")
                                                        publishDescription = kit.optString("description", "")
                                                        publishTags = kit.optString("tags", "")
                                                        statusMessage = "Publish Kit siap disalin"
                                                    }.onFailure { err ->
                                                        errorMessage = err.message ?: "Gagal membuat Publish Kit"
                                                    }
                                                }
                                            }
                                        }
                                    )
                                }
                            )
                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Title", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
                                StudioSmallButton(
                                    text = "Copy",
                                    enabled = publishTitle.isNotBlank(),
                                    onClick = {
                                        clipboardManager.setText(AnnotatedString(publishTitle))
                                        statusMessage = "Title disalin"
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            StudioTextField(
                                value = publishTitle,
                                onValueChange = { publishTitle = it },
                                placeholder = "Judul video..."
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Description", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
                                StudioSmallButton(
                                    text = "Copy",
                                    enabled = publishDescription.isNotBlank(),
                                    onClick = {
                                        clipboardManager.setText(AnnotatedString(publishDescription))
                                        statusMessage = "Description disalin"
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            StudioTextField(
                                value = publishDescription,
                                onValueChange = { publishDescription = it },
                                placeholder = "Deskripsi video...",
                                singleLine = false,
                                minLines = 2,
                                maxLines = 4
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Tags", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
                                StudioSmallButton(
                                    text = "Copy",
                                    enabled = publishTags.isNotBlank(),
                                    onClick = {
                                        clipboardManager.setText(AnnotatedString(publishTags))
                                        statusMessage = "Tags disalin"
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            StudioTextField(
                                value = publishTags,
                                onValueChange = { publishTags = it },
                                placeholder = "#tag1 #tag2 #tag3"
                            )
                        }
                    }
                }
            }
        }

        // TAB SEGMENTED: Ringkasan | Scene | Render
        val inSummary = selectedBoardTab in BOARD_SUMMARY_INDEXES
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(StudioBg)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (inSummary) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BOARD_SUMMARY_STAGES.forEach { (label, stage) ->
                        val isSelected = selectedBoardTab == stage
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) StudioSurfaceElevated else StudioSurface)
                                .clickable { selectedBoardTab = stage }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = label,
                                fontFamily = FontFamily.Default,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) TextPrimary else TextMuted
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(StudioSurface),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BOARD_MAIN_TABS.forEach { (label, target) ->
                    val isSelected = if (target == BOARD_SCRIPT) inSummary else selectedBoardTab == target
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSelected) StudioSurfaceElevated else Color.Transparent)
                            .clickable {
                                if (target != BOARD_SCRIPT || !inSummary) selectedBoardTab = target
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontFamily = FontFamily.Default,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) TextPrimary else TextMuted
                        )
                    }
                }
            }
        }
    } // Closes Column
    if (selectedProjectMedia != null) {
        val media = selectedProjectMedia!!
        val fullUrl = LinuxRuntimeManager.getFullMediaUrl(media.streamUrl)
        StudioMediaPlayerDialog(
            media = media,
            fullUrl = fullUrl,
            onDismiss = { selectedProjectMedia = null },
            onDelete = { target ->
                selectedProjectMedia = null
                deleteProjectMedia(listOf(target.relativePath))
            }
        )
    }

    if (pendingMediaDelete.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { pendingMediaDelete = emptyList() },
            containerColor = StudioSurface,
            shape = RoundedCornerShape(10.dp),
            title = {
                Text(
                    text = "Hapus ${pendingMediaDelete.size} file?",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
            },
            text = {
                Text(
                    text = "File akan dihapus permanen dari penyimpanan proyek.",
                    fontSize = 12.sp,
                    color = TextMuted
                )
            },
            confirmButton = {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(StudioDangerRed)
                        .clickable {
                            val targets = pendingMediaDelete
                            pendingMediaDelete = emptyList()
                            deleteProjectMedia(targets)
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(text = "Hapus", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = StudioBg)
                }
            },
            dismissButton = {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(StudioSurfaceElevated)
                        .clickable { pendingMediaDelete = emptyList() }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(text = "Batal", fontSize = 12.sp, color = TextPrimary)
                }
            }
        )
    }


    // CO-PILOT MODAL BOTTOM SHEET
    if (showCopilotSheet) {
        val currentStageName = when (selectedBoardTab) {
            BOARD_SCRIPT -> "Script"
            BOARD_VOICE -> "Voice"
            BOARD_SCENE -> "Visual"
            BOARD_ASSETS -> "Assets"
            BOARD_RENDER -> "Export"
            else -> "Script"
        }
        val agentMessages by ChatController.messages.collectAsState()
        val isStreaming by ChatController.isStreaming.collectAsState()
        val thinkingEntries by ChatController.thinkingEntries.collectAsState()
        val thinkingStartMs by ChatController.thinkingStartTimeMs.collectAsState()
        var coPilotInput by remember { mutableStateOf("") }
        val sheetListState = rememberLazyListState()

        LaunchedEffect(agentMessages.size) {
            if (agentMessages.isNotEmpty()) {
                sheetListState.animateScrollToItem(agentMessages.size - 1)
            }
        }

        ModalBottomSheet(
            onDismissRequest = { showCopilotSheet = false },
            containerColor = StudioSurface,
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(vertical = 8.dp)
                        .size(width = 32.dp, height = 4.dp)
                        .background(StudioBorder, RoundedCornerShape(2.dp))
                )
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.75f)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = StudioAccent,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Co-Pilot",
                            fontFamily = FontFamily.Default,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(StudioSurfaceElevated)
                                .border(0.5.dp, StudioBorder, RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "$workspaceName • $currentStageName",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = StudioAccent
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { showCopilotSheet = false },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Close",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Messages List
                LazyColumn(
                    state = sheetListState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (agentMessages.isEmpty()) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Ask anything about this project and stage",
                                    fontFamily = FontFamily.Default,
                                    fontSize = 12.sp,
                                    color = TextSecondary
                                )
                                val suggestions = when (selectedBoardTab) {
                                    BOARD_SCRIPT -> listOf("Perbaiki hook naskah agar lebih memikat", "Potong naskah menjadi adegan singkat", "Periksa durasi kata dan tempo")
                                    BOARD_VOICE -> listOf("Rekomendasikan karakter suara TTS yang cocok", "Sinkronkan durasi adegan dengan voiceover", "Berapa rasio volume BGM yang ideal?")
                                    BOARD_SCENE -> listOf("Buat visual prompt cinematik untuk adegan ini", "Terapkan pola ritme cepat", "Tinjau variasi framing adegan")
                                    BOARD_ASSETS -> listOf("Cari stok visual pendukung untuk adegan ini", "Cek resolusi dan rasio aset agar lolos QA", "Sarankan prompt gambar untuk aset yang kurang")
                                    else -> listOf("Bantu render dengan resolusi 1080p", "Buat teks publish kit deskripsi dan tag", "Periksa safe-zone subtitle")
                                }
                                suggestions.forEach { promptSuggestion ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(StudioSurfaceElevated)
                                            .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                            .clickable {
                                                val contextualPrompt = "[Project: $workspaceName, Stage: $currentStageName]\n$promptSuggestion"
                                                ChatController.sendMessage(contextualPrompt, workspaceName)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = promptSuggestion,
                                            fontFamily = FontFamily.Default,
                                            fontSize = 11.sp,
                                            color = TextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        items(agentMessages) { msg ->
                            val isUser = msg.isUser
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.88f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isUser) StudioSurfaceElevated else StudioBg)
                                        .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                        .padding(10.dp)
                                    ) {
                                        if (isUser) {
                                            Text(
                                                text = msg.text,
                                                fontFamily = FontFamily.Default,
                                                fontSize = 12.sp,
                                                color = TextPrimary
                                            )
                                        } else {
                                            StudioMarkdownText(markdown = msg.text)
                                        }
                                    }
                            }
                        }
                    }
                }

                if (isStreaming) {
                    val lastAssistantText = agentMessages.lastOrNull { !it.isUser }?.text.orEmpty()
                    StudioThinkingBlock(
                        entries = thinkingEntries,
                        isThinking = lastAssistantText.isBlank(),
                        startTimeMs = thinkingStartMs,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Input Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StudioTextField(
                        value = coPilotInput,
                        onValueChange = { coPilotInput = it },
                        placeholder = "Tanya agen tentang tahap $currentStageName...",
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (coPilotInput.isNotBlank() && !isStreaming) StudioPrimary else StudioSurfaceElevated)
                            .clickable(enabled = coPilotInput.isNotBlank() && !isStreaming) {
                                val promptToSend = "[Project: $workspaceName, Stage: $currentStageName]\n" + coPilotInput.trim()
                                ChatController.sendMessage(promptToSend, workspaceName)
                                coPilotInput = ""
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Send,
                            contentDescription = "Send",
                            tint = if (coPilotInput.isNotBlank() && !isStreaming) StudioPrimaryText else TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
} // Closes outer Box

    // ── MODAL: RAW FILES MANAGER ─────────────────────────────────────────────
    if (showFilesModal) {
        AlertDialog(
            onDismissRequest = { showFilesModal = false },
            containerColor = StudioSurface,
            shape = RoundedCornerShape(10.dp),
            title = {
                Text(
                    text = "Workspace Files: $workspaceName",
                    fontFamily = FontFamily.Default,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (rawFiles.isEmpty()) {
                        Text(
                            text = "Tidak ada file di folder proyek.",
                            fontFamily = FontFamily.Default,
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    } else {
                        rawFiles.forEach { fileItem ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioSurfaceElevated)
                                    .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = fileItem.name,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = fileItem.relPath,
                                        fontFamily = FontFamily.Default,
                                        fontSize = 10.sp,
                                        color = TextMuted
                                    )
                                }
                                val f = LinuxRuntimeManager.getWorkspaceFile(workspaceName, fileItem.relPath)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    StudioSmallButton(
                                        text = "Export",
                                        onClick = {
                                            val exp = LinuxRuntimeManager.exportFileToDownloads(context, f)
                                            exp.onSuccess { statusMessage = "Exported: $it" }
                                                .onFailure { errorMessage = "Export failed: ${it.message}" }
                                        }
                                    )
                                    StudioSmallButton(
                                        text = "Delete",
                                        isDanger = true,
                                        onClick = {
                                            f.delete()
                                            rawFiles.remove(fileItem)
                                            statusMessage = "File deleted"
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                StudioSecondaryButton(
                    text = "Close",
                    onClick = { showFilesModal = false },
                    height = 36.dp
                )
            }
        )
    }

    // ── MODAL: LIBRARY ASSET PICKER FOR SCENE ─────────────────────────────────
    if (showLibraryPickerForScene != null) {
        val targetSceneIdx = showLibraryPickerForScene!!
        AlertDialog(
            onDismissRequest = { showLibraryPickerForScene = null },
            containerColor = StudioSurface,
            shape = RoundedCornerShape(10.dp),
            title = {
                Text(
                    text = "Select Asset from Global Library",
                    fontFamily = FontFamily.Default,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (libraryAssets.isEmpty()) {
                        Text(
                            text = "Pustaka aset kosong. Impor aset di tab Library terlebih dahulu.",
                            fontFamily = FontFamily.Default,
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    } else {
                        libraryAssets.forEach { (cat, assetName) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioSurfaceElevated)
                                    .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                    .clickable {
                                        scope.launch(Dispatchers.IO) {
                                            val res = LinuxRuntimeManager.copyLibraryAssetToWorkspace(cat, assetName, workspaceName)
                                            withContext(Dispatchers.Main) {
                                                if (res.optString("status") == "ok") {
                                                    val finalCopiedName = res.optString("copied", res.optString("filename", assetName))
                                                    val rel = "assets/$finalCopiedName"
                                                    if (targetSceneIdx in scenesList.indices) {
                                                        scenesList[targetSceneIdx] = scenesList[targetSceneIdx].copy(visual = rel)
                                                        saveProjectData()
                                                        statusMessage = "Attached $finalCopiedName to Scene ${targetSceneIdx + 1}"
                                                    }
                                                }
                                                showLibraryPickerForScene = null
                                            }
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = assetName,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                StudioBadge(text = cat.uppercase())
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                StudioSecondaryButton(
                    text = "Cancel",
                    onClick = { showLibraryPickerForScene = null },
                    height = 36.dp
                )
            }
        )
    }

    // ── MODAL: AUDIO TRACK SELECTOR (VO or BGM) ───────────────────────────────
    if (activeAudioPickingType != null) {
        val pickingType = activeAudioPickingType!!
        AlertDialog(
            onDismissRequest = { activeAudioPickingType = null },
            containerColor = StudioSurface,
            shape = RoundedCornerShape(10.dp),
            title = {
                Text(
                    text = if (pickingType == "vo") "Pilih File Voiceover" else "Pilih File BGM",
                    fontFamily = FontFamily.Default,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (projectAudioFiles.isEmpty()) {
                        Text(
                            text = "Tidak ada file audio di folder audio/ proyek. Rekam VO atau impor lagu terlebih dahulu.",
                            fontFamily = FontFamily.Default,
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    } else {
                        projectAudioFiles.forEach { audioFileName ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioSurfaceElevated)
                                    .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                    .clickable {
                                        if (pickingType == "vo") {
                                            voFile = audioFileName
                                        } else {
                                            bgmFile = audioFileName
                                        }
                                        saveProjectData()
                                        activeAudioPickingType = null
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = audioFileName,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                StudioSecondaryButton(
                    text = "Cancel",
                    onClick = { activeAudioPickingType = null },
                    height = 36.dp
                )
            }
        )
    }

    // DIALOG: APPLY PATTERN
    if (showApplyPatternDialog) {
        AlertDialog(
            onDismissRequest = { showApplyPatternDialog = false },
            containerColor = StudioSurface,
            shape = RoundedCornerShape(8.dp),
            title = {
                Text(
                    text = "Apply Living Pattern",
                    fontFamily = FontFamily.Default,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 350.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (availablePatterns.isEmpty()) {
                        Text(
                            text = "No patterns available",
                            fontFamily = FontFamily.Default,
                            fontSize = 12.sp,
                            color = TextMuted
                        )
                    } else {
                        availablePatterns.forEach { pat ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(StudioSurfaceElevated)
                                    .border(0.5.dp, StudioBorder, RoundedCornerShape(6.dp))
                                    .clickable {
                                        showApplyPatternDialog = false
                                        scope.launch(Dispatchers.IO) {
                                            val res = LinuxRuntimeManager.applyPattern(workspaceName, pat.id)
                                            withContext(Dispatchers.Main) {
                                                res.onSuccess {
                                                    statusMessage = "Pattern '${pat.name}' applied"
                                                    loadProject()
                                                }.onFailure { err ->
                                                    errorMessage = err.message ?: "Failed to apply pattern"
                                                }
                                            }
                                        }
                                    }
                                    .padding(10.dp)
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = pat.name,
                                            fontFamily = FontFamily.Default,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
                                        )
                                        StudioBadge(text = pat.aspectRatio)
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "${pat.beatsCount} Beats • ${pat.totalDuration}s",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = TextSecondary
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = pat.beats.joinToString(" → ") { "${it.role} (${it.duration}s)" },
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = TextMuted
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                StudioSmallButton(
                    text = "Close",
                    onClick = { showApplyPatternDialog = false }
                )
            }
        )
    }

    // DIALOG: SAVE AS PATTERN
    if (showSavePatternDialog) {
        AlertDialog(
            onDismissRequest = { showSavePatternDialog = false },
            containerColor = StudioSurface,
            shape = RoundedCornerShape(8.dp),
            title = {
                Text(
                    text = "Save as Pattern",
                    fontFamily = FontFamily.Default,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Extract rhythm and beats from this project into a reusable living pattern (narration and visuals will be stripped).",
                        fontFamily = FontFamily.Default,
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                    StudioTextField(
                        value = newPatternNameInput,
                        onValueChange = { newPatternNameInput = it },
                        placeholder = "Pattern Name",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                StudioPrimaryButton(
                    text = "Save",
                    height = 36.dp,
                    onClick = {
                        val name = newPatternNameInput.trim()
                        if (name.isBlank()) return@StudioPrimaryButton
                        showSavePatternDialog = false
                        scope.launch(Dispatchers.IO) {
                            val res = LinuxRuntimeManager.saveWorkspaceAsPattern(workspaceName, name)
                            withContext(Dispatchers.Main) {
                                if (res.optString("status") == "ok") {
                                    statusMessage = "Pattern '$name' saved successfully"
                                } else {
                                    errorMessage = res.optString("error", "Failed to save pattern")
                                }
                            }
                        }
                    }
                )
            },
            dismissButton = {
                StudioSmallButton(
                    text = "Cancel",
                    onClick = { showSavePatternDialog = false }
                )
            }
        )
    }
}
