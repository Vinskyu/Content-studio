package com.contentstudio.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.contentstudio.app.runtime.ChatController
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.components.StudioRootTab
import com.contentstudio.app.ui.components.StudioStage
import com.contentstudio.app.ui.theme.StudioDesignSystem

private val DS = StudioDesignSystem

/** Satu sumber kebenaran navigasi: tab induk dan layar anak di satu tumpukan. */
sealed interface StudioNavState {
    data class Tab(val tab: StudioRootTab) : StudioNavState
    data class Project(val name: String) : StudioNavState
    data class Branch(val project: String, val branch: String) : StudioNavState
    data class ChatRoom(
        val project: String,
        val branch: String,
        val initialPrompt: String = "",
        val format: String = "",
        val projectId: String = "",
    ) : StudioNavState
    data class Script(val name: String) : StudioNavState
    data class Scenes(val name: String) : StudioNavState
    data class Assets(val name: String) : StudioNavState
    data class Render(val name: String) : StudioNavState
    data class Voiceover(val name: String) : StudioNavState
    data class Folder(val project: String, val branch: String) : StudioNavState
    data class Workspace(val id: String) : StudioNavState
    data class Preview(
        val workspace: String,
        val path: String,
        val fullPath: String,
        val isVideo: Boolean,
    ) : StudioNavState
    data object ApiKeys : StudioNavState
    data object CallHistory : StudioNavState
    data object AgentDiagnostics : StudioNavState
}

@Composable
fun MainStudioScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val stack = remember {
        mutableStateListOf<StudioNavState>(StudioNavState.Tab(StudioRootTab.PROJECTS))
    }
    var lastBackPressMs by remember { mutableStateOf(0L) }
    val activeWorkspace by LinuxRuntimeManager.activeWorkspace.collectAsState()

    LaunchedEffect(Unit) {
        ChatController.ensureInitialized()
        com.contentstudio.app.runtime.StudioRepository.bootstrap()
        com.contentstudio.app.runtime.StudioProjectsRepository.refreshProjects()
    }

    fun open(state: StudioNavState) {
        stack.add(state)
    }

    fun openTab(tab: StudioRootTab) {
        stack.clear()
        stack.add(StudioNavState.Tab(tab))
    }

    fun openBranch(project: String, branch: String) {
        LinuxRuntimeManager.setActiveWorkspace(branch)
        open(StudioNavState.Branch(project, branch))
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
            stack.last() != StudioNavState.Tab(StudioRootTab.PROJECTS) ->
                openTab(StudioRootTab.PROJECTS)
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
                    StudioRootTab.PROJECTS -> ProjectsScreen(
                        onSelectTab = { openTab(it) },
                        onOpenSettings = { openTab(StudioRootTab.SETTINGS) },
                        onOpenProject = { project, branch, branchCount ->
                            if (branchCount <= 1) {
                                openBranch(project, branch.ifBlank { project })
                            } else {
                                open(StudioNavState.Project(project))
                            }
                        },
                        onOpenChat = { prompt, workspace, format ->
                            val targetName = workspace.ifBlank { "Ruang Chat" }
                            open(StudioNavState.ChatRoom(targetName, workspace, prompt, format))
                        },
                        onOpenApiKeys = { open(StudioNavState.ApiKeys) },
                        onOpenWorkspace = { workspaceId -> open(StudioNavState.Workspace(workspaceId)) },
                        onOpenWorkspaceChat = { workspace, projectId, title, prompt ->
                            LinuxRuntimeManager.setActiveWorkspace(workspace)
                            open(
                                StudioNavState.ChatRoom(
                                    project = title,
                                    branch = workspace,
                                    initialPrompt = prompt,
                                    projectId = projectId,
                                ),
                            )
                        },
                    )

                    StudioRootTab.GALLERY -> GalleryScreen(
                        onSelectTab = { openTab(it) },
                        onOpenSettings = { openTab(StudioRootTab.SETTINGS) },
                        onOpenProject = { project, branch ->
                            open(StudioNavState.Folder(project, branch))
                        },
                        onOpenFile = { workspace, path, fullPath, isVideo ->
                            open(StudioNavState.Preview(workspace, path, fullPath, isVideo))
                        },
                    )

                    StudioRootTab.SETTINGS -> SettingsScreen(
                        onBack = null,
                        onOpenApiKeys = { open(StudioNavState.ApiKeys) },
                        onOpenCallHistory = { open(StudioNavState.CallHistory) },
                        onOpenAgentDiagnostics = { open(StudioNavState.AgentDiagnostics) },
                        onSelectTab = { openTab(it) },
                    )
                }

                is StudioNavState.Workspace -> {
                    val workspaces by com.contentstudio.app.runtime.StudioProjectsRepository.workspaces
                        .collectAsState()
                    WorkspaceScreen(
                        workspace = workspaces.firstOrNull { it.id == state.id },
                        workspaceId = state.id,
                        onBack = { stack.removeAt(stack.lastIndex) },
                        onOpenProjectChat = { workspace, projectId, title ->
                            LinuxRuntimeManager.setActiveWorkspace(workspace)
                            open(
                                StudioNavState.ChatRoom(
                                    project = title,
                                    branch = workspace,
                                    projectId = projectId,
                                ),
                            )
                        },
                        onOpenFile = { workspace, path, fullPath, isVideo ->
                            open(StudioNavState.Preview(workspace, path, fullPath, isVideo))
                        },
                    )
                }

                is StudioNavState.Project -> ProjectScreen(
                    project = state.name,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onOpenBranch = { branch -> openBranch(state.name, branch) },
                )

                is StudioNavState.Branch -> BranchScreen(
                    project = state.project,
                    branch = state.branch,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onOpenStage = { stage, workspace -> openStage(stage, workspace) },
                    onOpenAgentPicker = { open(StudioNavState.Project(state.project)) },
                    onOpenApiKeys = { open(StudioNavState.ApiKeys) },
                    onPreview = { path, fullPath, isVideo ->
                        open(StudioNavState.Preview(state.branch, path, fullPath, isVideo))
                    },
                )

                is StudioNavState.ChatRoom -> ProjectChatScreen(
                    project = state.project,
                    branch = state.branch,
                    projectId = state.projectId,
                    initialPrompt = state.initialPrompt,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onOpenStage = { stage -> openStage(stage, state.branch) },
                    onOpenAgentPicker = { open(StudioNavState.AgentDiagnostics) },
                    onOpenApiKeys = { open(StudioNavState.ApiKeys) },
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
                    branch = state.branch,
                    onBack = { stack.removeAt(stack.lastIndex) },
                    onOpenBranch = { project, branch ->
                        open(StudioNavState.Folder(project, branch))
                    },
                    onPreview = { path, fullPath, isVideo ->
                        open(
                            StudioNavState.Preview(
                                state.branch.ifBlank { state.project },
                                path,
                                fullPath,
                                isVideo,
                            ),
                        )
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

                StudioNavState.ApiKeys -> ApiKeysScreen(
                    onBack = { stack.removeAt(stack.lastIndex) },
                )

                StudioNavState.CallHistory -> CallHistoryScreen(
                    onBack = { stack.removeAt(stack.lastIndex) },
                )

                StudioNavState.AgentDiagnostics -> AgentDiagnosticsScreen(
                    project = activeWorkspace,
                    onBack = { stack.removeAt(stack.lastIndex) },
                )
            }
        }
    }
}
