package com.contentstudio.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.WorkspaceStore
import com.contentstudio.app.ui.theme.StudioBg
import com.contentstudio.app.ui.theme.StudioBorder
import com.contentstudio.app.ui.theme.StudioRadiusSmall
import com.contentstudio.app.ui.theme.StudioSurfaceElevated
import com.contentstudio.app.ui.theme.TextMuted
import com.contentstudio.app.ui.theme.TextPrimary

/** Tiga tab utama Bottom Nav. Tidak ada tab Ekstensi / Voiceover. */
enum class StudioTab(
    val id: String,
    val title: String,
    val icon: ImageVector
) {
    BERANDA("beranda", "Beranda", Icons.Outlined.Home),
    WORKSPACE("workspace", "Workspace", Icons.Outlined.GridView),
    GALERI("galeri", "Galeri", Icons.Outlined.CollectionsBookmark)
}

/** Lapisan penuh di atas Bottom Nav (Layar 2 / Layar 4 / Pengaturan). */
sealed class StudioOverlay {
    object None : StudioOverlay()
    data class Research(val initial: String?) : StudioOverlay()
    data class Project(
        val workspace: String,
        val project: String,
        val draft: Boolean = false,
        val autoSend: String = "",
        val openPublish: Boolean = false
    ) : StudioOverlay()
    data class ProjectMedia(val workspace: String, val project: String) : StudioOverlay()
    object Settings : StudioOverlay()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainStudioScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    var activeTab by remember { mutableStateOf(StudioTab.BERANDA) }
    var overlay by remember { mutableStateOf<StudioOverlay>(StudioOverlay.None) }
    var wsSegment by remember { mutableStateOf(WorkspaceSegment.PROJECT) }
    var wsFilter by remember { mutableStateOf("") }
    val isServiceStopped by LinuxRuntimeManager.isServiceStopped.collectAsState()

    // Bottom nav sembunyi di Layar 2, Layar 4, Pengaturan, dan saat keyboard muncul.
    val density = LocalDensity.current
    val imeHeightPx = WindowInsets.ime.getBottom(density)
    val isImeVisible = WindowInsets.isImeVisible || imeHeightPx > 0
    val showBottomNav = overlay is StudioOverlay.None && !isImeVisible

    var lastBackPressMs by remember { mutableStateOf(0L) }

    BackHandler {
        when {
            overlay is StudioOverlay.Research -> overlay = StudioOverlay.None
            overlay is StudioOverlay.Project -> overlay = StudioOverlay.None
            overlay is StudioOverlay.ProjectMedia -> overlay = StudioOverlay.None
            overlay is StudioOverlay.Settings -> overlay = StudioOverlay.None
            activeTab != StudioTab.BERANDA -> activeTab = StudioTab.BERANDA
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        // Banner datar + Nyalakan Ulang setelah HENTIKAN dari notifikasi.
        if (isServiceStopped) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurfaceElevated)
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Layanan lokal berhenti",
                    fontSize = 12.sp,
                    color = TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                FlatButton(
                    text = "Nyalakan Ulang",
                    primary = true,
                    onClick = { LinuxRuntimeManager.restartService(context) }
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(StudioBorder)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(StudioBg)
        ) {
            when (val layer = overlay) {
                is StudioOverlay.Research -> ResearchScreen(
                    initialMessage = layer.initial,
                    onBack = { overlay = StudioOverlay.None },
                    onOpenWorkspace = { name ->
                        WorkspaceStore.setActive(name)
                        wsSegment = WorkspaceSegment.PROJECT
                        wsFilter = ""
                        activeTab = StudioTab.WORKSPACE
                        overlay = StudioOverlay.None
                    }
                )

                is StudioOverlay.Project -> ProjectChatScreen(
                    workspace = layer.workspace,
                    project = layer.project,
                    draft = layer.draft,
                    autoSend = layer.autoSend,
                    openPublish = layer.openPublish,
                    onBack = { overlay = StudioOverlay.None },
                    onDraftCreated = { created, firstMessage ->
                        overlay = layer.copy(
                            project = created,
                            draft = false,
                            autoSend = firstMessage,
                            openPublish = false
                        )
                    },
                    onMenuAction = { action ->
                        when (action) {
                            "media_project" -> {
                                overlay = StudioOverlay.ProjectMedia(layer.workspace, layer.project)
                            }
                            "gallery_workspace" -> {
                                wsFilter = ""
                                wsSegment = WorkspaceSegment.GALERI
                                activeTab = StudioTab.WORKSPACE
                                overlay = StudioOverlay.None
                            }
                            "gallery_umum" -> {
                                activeTab = StudioTab.GALERI
                                overlay = StudioOverlay.None
                            }
                            "rules", "anchors" -> {
                                wsSegment = WorkspaceSegment.ATURAN
                                activeTab = StudioTab.WORKSPACE
                                overlay = StudioOverlay.None
                            }
                            "ai", "runtime" -> overlay = StudioOverlay.Settings
                        }
                    }
                )

                is StudioOverlay.ProjectMedia -> ProjectMediaScreen(
                    workspace = layer.workspace,
                    project = layer.project,
                    onBack = {
                        overlay = StudioOverlay.Project(
                            workspace = layer.workspace,
                            project = layer.project
                        )
                    }
                )

                is StudioOverlay.Settings -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(StudioBg)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clickable { overlay = StudioOverlay.None },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ArrowBack,
                                contentDescription = "Kembali",
                                tint = TextPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = "Pengaturan",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                    }
                    Hairline()
                    Box(modifier = Modifier.weight(1f)) {
                        PengaturanScreen()
                    }
                }

                StudioOverlay.None -> when (activeTab) {
                    StudioTab.BERANDA -> BerandaScreen(
                        onStartResearch = { message ->
                            overlay = StudioOverlay.Research(message)
                        },
                        onOpenProduction = { workspace, project ->
                            WorkspaceStore.setActive(workspace)
                            wsSegment = WorkspaceSegment.PROJECT
                            wsFilter = ""
                            overlay = StudioOverlay.Project(workspace, project)
                        },
                        onOpenSettings = { overlay = StudioOverlay.Settings }
                    )

                    StudioTab.WORKSPACE -> WorkspaceScreen(
                        segment = wsSegment,
                        onSegmentChange = { wsSegment = it },
                        projectFilter = wsFilter,
                        onOpenProject = { workspace, project, openPublish ->
                            overlay = StudioOverlay.Project(
                                workspace = workspace,
                                project = project,
                                openPublish = openPublish
                            )
                        },
                        onNewProjectDraft = { workspace ->
                            overlay = StudioOverlay.Project(
                                workspace = workspace,
                                project = "",
                                draft = true
                            )
                        },
                        onGoHome = {
                            wsSegment = WorkspaceSegment.PROJECT
                            wsFilter = ""
                            activeTab = StudioTab.BERANDA
                        }
                    )

                    StudioTab.GALERI -> GaleriScreen()
                }
            }
        }

        if (showBottomNav) {
            StudioBottomBar(
                activeTab = activeTab,
                onSelect = { tab ->
                    if (tab == StudioTab.WORKSPACE) {
                        if (wsSegment == WorkspaceSegment.GALERI) wsFilter = ""
                    }
                    activeTab = tab
                }
            )
        }
    }
}

@Composable
private fun StudioBottomBar(
    activeTab: StudioTab,
    onSelect: (StudioTab) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(StudioBg)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(StudioBorder)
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
            StudioTab.values().forEach { tab ->
                val isActive = activeTab == tab
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(StudioRadiusSmall))
                        .clickable { onSelect(tab) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(StudioRadiusSmall))
                            .background(if (isActive) StudioSurfaceElevated else StudioBg)
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.title,
                            tint = if (isActive) TextPrimary else TextMuted,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Text(
                        text = tab.title,
                        fontSize = 10.sp,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isActive) TextPrimary else TextMuted
                    )
                }
            }
        }
    }
}
