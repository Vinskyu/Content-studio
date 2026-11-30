package com.contentstudio.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import com.contentstudio.app.runtime.BootstrapInstaller
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.theme.ActionSolidBg
import com.contentstudio.app.ui.theme.ActionSolidText
import com.contentstudio.app.ui.theme.BgDark
import com.contentstudio.app.ui.theme.BorderSubtle
import com.contentstudio.app.ui.theme.CardHighlight
import com.contentstudio.app.ui.theme.ErrorCardBg
import com.contentstudio.app.ui.theme.ErrorCardBorder
import com.contentstudio.app.ui.theme.ErrorCardText
import com.contentstudio.app.ui.theme.ProgressBarError
import com.contentstudio.app.ui.theme.ProgressBarFill
import com.contentstudio.app.ui.theme.ProgressBarTrack
import com.contentstudio.app.ui.theme.SurfaceCard
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.TextPrimary
import com.contentstudio.app.ui.theme.TextSecondary
import java.io.File

private val DS = StudioDesignSystem

@Composable
fun SetupScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val stage by LinuxRuntimeManager.setupStage.collectAsState()
    val message by LinuxRuntimeManager.setupMessage.collectAsState()
    val logs by LinuxRuntimeManager.logs.collectAsState()
    val setupError by LinuxRuntimeManager.setupError.collectAsState()

    var showLogs by remember { mutableStateOf(false) }
    var copiedLog by remember { mutableStateOf(false) }
    val logListState = rememberLazyListState()

    val isAlreadyInstalled = remember {
        val paths = BootstrapInstaller.getPaths(context)
        BootstrapInstaller.isBootstrapInstalled(context) &&
            File(paths.prefixDir, "bin/node").exists() &&
            File(paths.prefixDir, "bin/antigravity").exists()
    }

    val progressAnim = remember { Animatable(0.05f) }
    val clampedStage = stage.coerceIn(1, 4)

    LaunchedEffect(clampedStage) {
        val startVal = ((clampedStage - 1) * 0.25f).coerceAtLeast(0.05f)
        val targetVal = if (clampedStage == 4) 1.0f else (clampedStage * 0.25f - 0.03f)
        progressAnim.snapTo(startVal)
        progressAnim.animateTo(
            targetValue = targetVal,
            animationSpec = tween(
                durationMillis = if (clampedStage == 4) 800 else 3200,
                easing = FastOutSlowInEasing
            )
        )
    }

    val currentProgress = progressAnim.value
    val displayPct = (currentProgress * 100).toInt().coerceIn(0, 100)

    val infiniteTransition = rememberInfiniteTransition(label = "setup_shimmer")
    val shimmerAlpha by infiniteTransition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "fill_shimmer"
    )

    val slidingPillFraction by infiniteTransition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sliding_pill"
    )

    LaunchedEffect(logs.size) {
        if (showLogs && logs.isNotEmpty()) {
            logListState.animateScrollToItem(logs.size - 1)
        }
    }

    val isBatteryExempt = remember {
        val pm = context.getSystemService(PowerManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm != null) {
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(DS.Space20),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(DS.ShapeInner)
                .background(SurfaceCard)
                .border(DS.DividerThickness, BorderSubtle, DS.ShapeInner)
                .padding(DS.Space20),
            verticalArrangement = Arrangement.spacedBy(DS.Space14)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "CONTENT STUDIO",
                    style = DS.TypeOnboardTitle
                )

                if (!isAlreadyInstalled) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(DS.Space8),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$displayPct%",
                            style = DS.TypeOnboardMeta
                        )
                        Box(
                            modifier = Modifier
                                .clip(DS.ShapeMicro)
                                .background(CardHighlight)
                                .border(DS.DividerThickness, BorderSubtle, DS.ShapeMicro)
                                .padding(horizontal = DS.Space8, vertical = DS.Space3)
                        ) {
                            Text(
                                text = "$clampedStage/4",
                                style = DS.TypeOnboardMetaStrong
                            )
                        }
                    }
                }
            }

            Text(
                text = if (isAlreadyInstalled) {
                    "Menyalakan layanan lokal..."
                } else {
                    "Menyiapkan lingkungan Linux lokal, Node.js, Python, dan Antigravity CLI (hanya sekali saat pemasangan pertama)."
                },
                style = DS.TypeOnboardBody
            )

            // Progress Bar Track (Flat tipis DS.Space4 #232328)
            if (isAlreadyInstalled) {
                // Mode startup cepat: indeterminate sliding pill halus
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DS.Space4)
                        .clip(DS.ShapeMicro)
                        .background(ProgressBarTrack)
                ) {
                    val trackWidth = maxWidth
                    val pillWidth = trackWidth * 0.35f
                    val xOffset = trackWidth * slidingPillFraction
                    Box(
                        modifier = Modifier
                            .offset(x = xOffset)
                            .width(pillWidth)
                            .fillMaxHeight()
                            .clip(DS.ShapeMicro)
                            .background(
                                if (setupError != null) ProgressBarError else ProgressBarFill
                            )
                    )
                }
            } else {
                // Mode instalasi pertama: meluncur mulus dari 0f via Animatable + shimmer halus
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DS.Space4)
                        .clip(DS.ShapeMicro)
                        .background(ProgressBarTrack)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(currentProgress.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .clip(DS.ShapeMicro)
                            .background(
                                if (setupError != null) {
                                    ProgressBarError
                                } else {
                                    ProgressBarFill.copy(alpha = if (currentProgress < 1f) shimmerAlpha else 1f)
                                }
                            )
                    )
                }
            }

            AnimatedContent(
                targetState = if (isAlreadyInstalled && setupError == null) "Menyalakan layanan lokal..." else message,
                transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(200)) },
                label = "setupMsgAnim"
            ) { currentMsg ->
                Text(
                    text = currentMsg,
                    style = DS.TypeOnboardBodyStrong
                )
            }

            if (setupError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(DS.ShapeInner)
                        .background(ErrorCardBg)
                        .border(DS.DividerThickness, ErrorCardBorder, DS.ShapeInner)
                        .padding(DS.Space12),
                    verticalArrangement = Arrangement.spacedBy(DS.Space6)
                ) {
                    Text(
                        text = "KENDALA SISTEM",
                        style = DS.TypeOnboardTinyDanger
                    )
                    Text(
                        text = setupError!!,
                        style = DS.TypeOnboardDangerBody
                    )
                }
            }

            // Tombol lipat log terminal
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(DS.ShapeInner)
                    .background(BgDark)
                    .border(DS.DividerThickness, BorderSubtle, DS.ShapeInner)
                    .clickable { showLogs = !showLogs }
                    .padding(horizontal = DS.Space12, vertical = DS.Space9),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Log Terminal (${logs.size} baris)",
                    style = DS.TypeOnboardCaption
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DS.Space10),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (copiedLog) "Copied" else "Copy",
                        style = DS.TypeOnboardMetaPrimary,
                        modifier = Modifier.clickable {
                            clipboardManager.setText(AnnotatedString(logs.joinToString("\n")))
                            copiedLog = true
                        }
                    )
                    Text(
                        text = if (showLogs) "Close" else "View",
                        style = DS.TypeOnboardMetaPrimary
                    )
                }
            }

            AnimatedVisibility(visible = showLogs) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DS.LogPanelHeight)
                        .clip(DS.ShapeInner)
                        .background(BgDark)
                        .border(DS.DividerThickness, BorderSubtle, DS.ShapeInner)
                        .padding(DS.Space10)
                ) {
                    LazyColumn(
                        state = logListState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(DS.Space2)
                    ) {
                        items(logs) { line ->
                            Text(
                                text = line,
                                style = DS.TypeOnboardLog
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DS.Space8)
            ) {
                if (!isBatteryExempt && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    OutlinedButton(
                        onClick = {
                            try {
                                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                context.startActivity(intent)
                            } catch (_: Exception) {}
                        },
                        modifier = Modifier.weight(1f),
                        shape = DS.ShapeInner,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                        border = ButtonDefaults.outlinedButtonBorder.copy(brush = SolidColor(BorderSubtle))
                    ) {
                        Text(
                            text = "IZINKAN BACKGROUND",
                            style = DS.TypeOnboardActionSmall
                        )
                    }
                }

                if (setupError != null) {
                    Button(
                        onClick = { LinuxRuntimeManager.startSetup(context, forceRetry = true) },
                        modifier = Modifier.weight(1f),
                        shape = DS.ShapeInner,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ActionSolidBg,
                            contentColor = ActionSolidText
                        )
                    ) {
                        Text(
                            text = "ULANGI",
                            style = DS.TypeOnboardButton
                        )
                    }
                }
            }
        }
    }
}
