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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.theme.StudioDesignSystem

enum class StudioTab(
    val id: String,
    val title: String,
    val icon: ImageVector
) {
    CHAT("chat", "Chat", Icons.Outlined.AutoAwesome),
    PROJECTS("projects", "Proyek", Icons.Outlined.VideoLibrary),
    GALLERY("gallery", "Galeri", Icons.Outlined.CollectionsBookmark),
    SETTINGS("settings", "Pengaturan", Icons.Outlined.Settings)
}

/** Satu sumber kebenaran navigasi: tidak ada lagi flag lepas yang saling bertabrakan. */
sealed interface StudioNavState {
    data class Lobby(val tab: StudioTab = StudioTab.PROJECTS) : StudioNavState
    data class ProjectDetail(val name: String) : StudioNavState
    object SettingsAiKeys : StudioNavState
    object SettingsRuntime : StudioNavState
    object Extensions : StudioNavState
    object Voiceover : StudioNavState
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainStudioScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var navState by remember { mutableStateOf<StudioNavState>(StudioNavState.Lobby()) }

    val isStreaming by ChatController.isStreaming.collectAsState()
    val activeWorkspace by LinuxRuntimeManager.activeWorkspace.collectAsState()
    val isImeVisible = WindowInsets.isImeVisible

    LaunchedEffect(Unit) {
        ChatController.ensureInitialized()
        StudioRepository.bootstrap()
    }

    val lobby = navState as? StudioNavState.Lobby
    val showBottomBar = lobby != null && !isImeVisible

    var lastBackPressMs by remember { mutableStateOf(0L) }

    BackHandler {
        when (val state = navState) {
            is StudioNavState.ProjectDetail -> navState = StudioNavState.Lobby(StudioTab.PROJECTS)
            StudioNavState.SettingsAiKeys,
            StudioNavState.SettingsRuntime,
            StudioNavState.Extensions,
            StudioNavState.Voiceover -> navState = StudioNavState.Lobby(StudioTab.SETTINGS)
            is StudioNavState.Lobby -> {
                if (state.tab != StudioTab.CHAT) {
                    navState = StudioNavState.Lobby(StudioTab.CHAT)
                } else {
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
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioDesignSystem.BgCanvas)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            AnimatedContent(
                targetState = navState,
                transitionSpec = {
                    fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
                },
                label = "studioNavTransition",
                modifier = Modifier.fillMaxSize(),
            ) { state ->
                when (state) {
                    is StudioNavState.ProjectDetail -> ProjectBoardScreen(
                        workspaceName = state.name,
                        onBack = { navState = StudioNavState.Lobby(StudioTab.PROJECTS) },
                        onNavigateToVoice = { navState = StudioNavState.Voiceover },
                        onNavigateToAgent = {
                            LinuxRuntimeManager.setActiveWorkspace(state.name)
                            navState = StudioNavState.Lobby(StudioTab.CHAT)
                        },
                        modifier = Modifier
                            .navigationBarsPadding()
                            .imePadding(),
                    )

                    StudioNavState.Voiceover -> VoiceoverScreen(
                        onBack = { navState = StudioNavState.Lobby(StudioTab.SETTINGS) },
                        modifier = Modifier
                            .navigationBarsPadding()
                            .imePadding(),
                    )

                    StudioNavState.SettingsAiKeys -> SettingsAiKeysScreen(
                        onBack = { navState = StudioNavState.Lobby(StudioTab.SETTINGS) },
                        modifier = Modifier
                            .navigationBarsPadding()
                            .imePadding(),
                    )

                    StudioNavState.SettingsRuntime -> SettingsRuntimeScreen(
                        onBack = { navState = StudioNavState.Lobby(StudioTab.SETTINGS) },
                        modifier = Modifier
                            .navigationBarsPadding()
                            .imePadding(),
                    )

                    StudioNavState.Extensions -> ExtensionsScreen(
                        onMenuClick = { navState = StudioNavState.Lobby(StudioTab.SETTINGS) },
                        modifier = Modifier
                            .navigationBarsPadding()
                            .imePadding(),
                    )

                    is StudioNavState.Lobby -> LobbyContent(
                        tab = state.tab,
                        isStreaming = isStreaming,
                        activeWorkspace = activeWorkspace,
                        onSelectTab = { navState = StudioNavState.Lobby(it) },
                        onOpenProject = { navState = StudioNavState.ProjectDetail(it) },
                        onOpenBoard = {
                            if (activeWorkspace.isNotBlank()) {
                                navState = StudioNavState.ProjectDetail(activeWorkspace)
                            } else {
                                navState = StudioNavState.Lobby(StudioTab.PROJECTS)
                            }
                        },
                        onOpenSettings = { navState = StudioNavState.Lobby(StudioTab.SETTINGS) },
                        onOpenAiKeys = { navState = StudioNavState.SettingsAiKeys },
                        onOpenRuntime = { navState = StudioNavState.SettingsRuntime },
                        onOpenExtensions = { navState = StudioNavState.Extensions },
                        onOpenVoiceover = { navState = StudioNavState.Voiceover },
                    )
                }
            }
        }

        if (showBottomBar) {
            StudioBottomBar(
                activeTab = lobby?.tab ?: StudioTab.CHAT,
                onSelectTab = { navState = StudioNavState.Lobby(it) }
            )
        }
    }
}

@Composable
private fun LobbyContent(
    tab: StudioTab,
    isStreaming: Boolean,
    activeWorkspace: String,
    onSelectTab: (StudioTab) -> Unit,
    onOpenProject: (String) -> Unit,
    onOpenBoard: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAiKeys: () -> Unit,
    onOpenRuntime: () -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenVoiceover: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioDesignSystem.BgCanvas)
    ) {
        if (tab != StudioTab.CHAT && isStreaming) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .background(StudioDesignSystem.BgSurface)
                    .clickable { onSelectTab(StudioTab.CHAT) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(StudioDesignSystem.AccentBlue)
                )
                Text(
                    text = "AI Agent sedang memproses tugas. Ketuk untuk melihat",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = StudioDesignSystem.TextPrimary
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (tab) {
                StudioTab.CHAT -> ChatScreen(
                    onOpenBoard = onOpenBoard,
                    onNavigateToExtensions = { onSelectTab(StudioTab.SETTINGS) },
                    onOpenSettings = onOpenSettings,
                )
                StudioTab.PROJECTS -> WorkspaceScreen(
                    onOpenProject = onOpenProject,
                    onOpenQuickVoice = onOpenVoiceover,
                )
                StudioTab.GALLERY -> LibraryScreen()
                StudioTab.SETTINGS -> SettingsScreen(
                    onOpenAiKeys = onOpenAiKeys,
                    onOpenRuntime = onOpenRuntime,
                    onOpenExtensions = onOpenExtensions,
                    onOpenVoiceover = onOpenVoiceover,
                )
            }
        }
    }
}

@Composable
private fun StudioBottomBar(
    activeTab: StudioTab,
    onSelectTab: (StudioTab) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StudioDesignSystem.BgCanvas)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(StudioDesignSystem.DividerSubtle)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            StudioTab.values().forEach { item ->
                val isActive = activeTab == item
                val contentColor = if (isActive) StudioDesignSystem.TextPrimary else StudioDesignSystem.TextMuted

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(StudioDesignSystem.ShapeChip)
                        .clickable { onSelectTab(item) }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(StudioDesignSystem.ShapeChip)
                            .background(if (isActive) StudioDesignSystem.BgElevated else Color.Transparent)
                            .padding(horizontal = 14.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.title,
                            tint = contentColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = item.title,
                        fontSize = 11.sp,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        color = contentColor
                    )
                }
            }
        }
    }
}
