package com.contentstudio.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.components.StudioStage
import com.contentstudio.app.ui.theme.StudioHeaderDivider
import com.contentstudio.app.ui.theme.StudioIconButton
import com.contentstudio.app.ui.theme.StudioDesignSystem

private val DS = StudioDesignSystem

enum class StudioTab(val label: String) {
    CHAT("Chat"),
    PROJECTS("Proyek"),
    GALLERY("Galeri"),
}

/** Satu sumber kebenaran navigasi: tab utama dan layar anak di satu tumpukan. */
sealed interface StudioNavState {
    data class Tab(val tab: StudioTab) : StudioNavState
    data class Project(val name: String) : StudioNavState
    data class Script(val name: String) : StudioNavState
    data class Scenes(val name: String) : StudioNavState
    data class Assets(val name: String) : StudioNavState
    data class Render(val name: String) : StudioNavState
    data class Voiceover(val name: String) : StudioNavState
    data class Folder(val project: String) : StudioNavState
    data class Preview(
        val workspace: String,
        val path: String,
        val fullPath: String,
        val isVideo: Boolean,
    ) : StudioNavState
    data object Settings : StudioNavState
    data object ApiKeys : StudioNavState
    data object Extensions : StudioNavState
}

@Composable
fun MainStudioScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val stack = remember { mutableStateListOf<StudioNavState>(StudioNavState.Tab(StudioTab.CHAT)) }
    var lastBackPressMs by remember { mutableStateOf(0L) }
    val activeWorkspace by LinuxRuntimeManager.activeWorkspace.collectAsState()

    LaunchedEffect(Unit) {
        ChatController.ensureInitialized()
        com.contentstudio.app.runtime.StudioRepository.bootstrap()
    }

    fun open(state: StudioNavState) {
        stack.add(state)
    }

    fun openTab(tab: StudioTab) {
        stack.clear()
        stack.add(StudioNavState.Tab(tab))
    }

    fun openChatFor(project: String) {
        LinuxRuntimeManager.setActiveWorkspace(project)
        openTab(StudioTab.CHAT)
    }

    fun openStage(stage: StudioStage, project: String) {
        if (project.isBlank()) return
        val target = when (stage) {
            StudioStage.SCRIPT -> StudioNavState.Script(project)
            StudioStage.SCENES -> StudioNavState.Scenes(project)
            StudioStage.ASSETS -> StudioNavState.Assets(project)
            StudioStage.VOICE -> StudioNavState.Voiceover(project)
            StudioStage.RENDER -> StudioNavState.Render(project)
        }
        open(target)
    }

    BackHandler {
        when {
            stack.size > 1 -> stack.removeAt(stack.lastIndex)
            stack.last() is StudioNavState.Tab && (stack.last() as StudioNavState.Tab).tab != StudioTab.CHAT ->
                openTab(StudioTab.CHAT)
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2000L) {
                    (context as? android.app.Activity)?.finish()
                } else {
                    lastBackPressMs = now
                    Toast.makeText(context, "Tekan sekali lagi untuk keluar", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        AnimatedContent(
            targetState = stack.last(),
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
            label = "studioNav",
            modifier = Modifier.fillMaxSize(),
        ) { state ->
            when (state) {
                is StudioNavState.Tab -> when (state.tab) {
                    StudioTab.CHAT -> ChatScreen(
                        onSelectTab = { openTab(it) },
                        onOpenSettings = { open(StudioNavState.Settings) },
                        onOpenStage = { stage, project -> openStage(stage, project) },
                    )
                    StudioTab.PROJECTS -> ProjectsScreen(
                        onSelectTab = { openTab(it) },
                        onOpenSettings = { open(StudioNavState.Settings) },
                        onOpenProject = { open(StudioNavState.Project(it)) },
                    )
                    StudioTab.GALLERY -> GalleryScreen(
                        onSelectTab = { openTab(it) },
                        onOpenSettings = { open(StudioNavState.Settings) },
                        onOpenFolder = { open(StudioNavState.Folder(it)) },
                    )
                }

                is StudioNavState.Project -> ProjectDetailScreen(
                    workspace = state.name,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onOpenChat = { openChatFor(state.name) },
                    onOpenStage = { stage -> openStage(stage, state.name) },
                )

                is StudioNavState.Script -> ScriptScreen(
                    workspace = state.name,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onOpenScenes = { open(StudioNavState.Scenes(state.name)) },
                )

                is StudioNavState.Scenes -> ScenesScreen(
                    workspace = state.name,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onOpenApiKeys = { open(StudioNavState.ApiKeys) },
                )

                is StudioNavState.Assets -> AssetsScreen(
                    workspace = state.name,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onOpenApiKeys = { open(StudioNavState.ApiKeys) },
                )

                is StudioNavState.Render -> RenderScreen(
                    workspace = state.name,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onPreview = { path, isVideo ->
                        open(StudioNavState.Preview(state.name, path, "", isVideo))
                    },
                )

                is StudioNavState.Voiceover -> VoiceoverScreen(
                    workspace = state.name,
                    onBack = { stack.removeAt(stack.lastIndex) },
                )

                is StudioNavState.Folder -> GalleryFolderScreen(
                    project = state.project,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onPreview = { path, fullPath, isVideo ->
                        open(StudioNavState.Preview(state.project, path, fullPath, isVideo))
                    },
                )

                is StudioNavState.Preview -> PreviewScreen(
                    workspace = state.workspace,
                    path = state.path,
                    fullPath = state.fullPath,
                    isVideo = state.isVideo,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onDeleted = { stack.removeAt(stack.lastIndex) },
                )

                StudioNavState.Settings -> SettingsScreen(
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onOpenApiKeys = { open(StudioNavState.ApiKeys) },
                    onOpenExtensions = { open(StudioNavState.Extensions) },
                    onOpenVoiceover = {
                        open(
                            StudioNavState.Voiceover(activeWorkspace.ifBlank {
                                com.contentstudio.app.runtime.StudioRepository.workspaces.value
                                    .firstOrNull()?.name.orEmpty()
                            }),
                        )
                    },
                )

                StudioNavState.ApiKeys -> ApiKeysScreen(
                    onBack = { stack.removeAt(stack.lastIndex) },
                )

                StudioNavState.Extensions -> ExtensionsScreen(
                    onBack = { stack.removeAt(stack.lastIndex) },
                )
            }
        }
    }
}

/**
 * Bar atas bersama untuk tiga tab utama: judul, pemilih model (khusus Chat),
 * tab Chat | Proyek | Galeri, dan ikon Pengaturan.
 */
@Composable
internal fun StudioTabHeader(
    title: String,
    selectedTab: StudioTab,
    onSelectTab: (StudioTab) -> Unit,
    onOpenSettings: () -> Unit,
    modelLabel: String? = null,
    onOpenModel: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxWidth().background(DS.BgCanvas)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(DS.TopBarHeight)
                .padding(horizontal = DS.Space16),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DS.Space8),
        ) {
            Text(
                text = title,
                style = DS.TypeTitle,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (modelLabel != null && onOpenModel != null) {
                Row(
                    modifier = Modifier
                        .clip(DS.ShapeButton)
                        .background(DS.BgSurface)
                        .clickable(onClick = onOpenModel)
                        .padding(horizontal = DS.Space10, vertical = DS.Space6),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DS.Space2),
                ) {
                    Text(
                        text = modelLabel,
                        style = DS.TypeMeta,
                        color = DS.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Outlined.ExpandMore,
                        contentDescription = "Pilih model",
                        tint = DS.TextMuted,
                        modifier = Modifier.size(DS.IconSizeSmall),
                    )
                }
            }
            if (action != null) action()
            StudioIconButton(
                icon = Icons.Outlined.Settings,
                contentDescription = "Pengaturan",
                onClick = onOpenSettings,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(DS.TabStripHeight)
                .padding(horizontal = DS.Space16),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DS.Space20),
        ) {
            StudioTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                Column(
                    modifier = Modifier
                        .height(DS.TabStripHeight)
                        .clickable { onSelectTab(tab) },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = tab.label,
                        style = if (selected) DS.TypeTab.copy(color = DS.TextPrimary) else DS.TypeTab,
                    )
                    Spacer(modifier = Modifier.height(DS.Space4))
                    Box(
                        modifier = Modifier
                            .width(DS.TabIndicatorWidth)
                            .height(DS.TabIndicatorHeight)
                            .background(if (selected) DS.TextPrimary else DS.BgCanvas),
                    )
                }
            }
        }
        StudioHeaderDivider()
    }
}
