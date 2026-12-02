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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Settings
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
import com.contentstudio.app.ui.theme.StudioBg
import com.contentstudio.app.ui.theme.StudioBorder
import com.contentstudio.app.ui.theme.StudioRadiusSmall
import com.contentstudio.app.ui.theme.StudioSurfaceElevated
import com.contentstudio.app.ui.theme.TextMuted
import com.contentstudio.app.ui.theme.TextPrimary

/** Tiga tab utama. Tidak ada tab Ekstensi / Voiceover. */
enum class StudioTab(
    val id: String,
    val title: String,
    val icon: ImageVector
) {
    BERANDA("beranda", "Beranda", Icons.Outlined.ChatBubbleOutline),
    GALERI("galeri", "Galeri", Icons.Outlined.CollectionsBookmark),
    PENGATURAN("pengaturan", "Pengaturan", Icons.Outlined.Settings)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainStudioScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    var activeTab by remember { mutableStateOf(StudioTab.BERANDA) }
    var openProject by remember { mutableStateOf<Pair<String, String>?>(null) }
    val isServiceStopped by LinuxRuntimeManager.isServiceStopped.collectAsState()

    // Bottom nav hanya sembunyi bila IME benar-benar terbuka (tinggi > 0)
    // atau saat berada di layar chat penuh. Selain itu selalu terkunci di dasar.
    val density = LocalDensity.current
    val imeHeightPx = WindowInsets.ime.getBottom(density)
    val isImeVisible = WindowInsets.isImeVisible || imeHeightPx > 0
    val showBottomNav = openProject == null && !isImeVisible

    var lastBackPressMs by remember { mutableStateOf(0L) }

    // Hierarki Back berjenjang: chat penuh -> tab utama -> Beranda -> 2x keluar.
    BackHandler {
        when {
            openProject != null -> openProject = null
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
        ) {
            AnimatedContent(
                targetState = openProject,
                transitionSpec = {
                    fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                },
                label = "projectLayer",
                modifier = Modifier
                    .fillMaxSize()
                    .background(StudioBg)
            ) { target ->
                if (target != null) {
                    ProjectChatScreen(
                        workspace = target.first,
                        project = target.second,
                        onBack = { openProject = null }
                    )
                } else {
                    AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = {
                            fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                        },
                        label = "tabLayer",
                        modifier = Modifier
                            .fillMaxSize()
                            .background(StudioBg)
                    ) { tab ->
                        when (tab) {
                            StudioTab.BERANDA -> BerandaScreen(
                                onOpenProject = { ws, proj -> openProject = ws to proj }
                            )
                            StudioTab.GALERI -> GaleriScreen()
                            StudioTab.PENGATURAN -> PengaturanScreen()
                        }
                    }
                }
            }
        }

        if (showBottomNav) {
            StudioBottomBar(
                activeTab = activeTab,
                onSelect = { activeTab = it }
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
                            .background(
                                if (isActive) StudioSurfaceElevated else StudioBg
                            )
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
