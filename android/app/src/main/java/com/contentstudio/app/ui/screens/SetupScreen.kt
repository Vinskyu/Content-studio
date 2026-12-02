package com.contentstudio.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.theme.StudioDesignSystem

private val DS = StudioDesignSystem

@Composable
fun SetupScreen(
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val message by LinuxRuntimeManager.setupMessage.collectAsState()
    val progress by LinuxRuntimeManager.setupProgress.collectAsState()
    val progressText by LinuxRuntimeManager.setupProgressText.collectAsState()
    val runtimeOk by LinuxRuntimeManager.runtimeCheckedOk.collectAsState()
    val coreOk by LinuxRuntimeManager.coreCheckedOk.collectAsState()
    val logs by LinuxRuntimeManager.logs.collectAsState()
    val setupError by LinuxRuntimeManager.setupError.collectAsState()
    var showLogs by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DS.BgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = DS.Space24),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(DS.ShapeCard)
                .background(DS.BgSurface)
                .border(1.dp, DS.DividerSubtle, DS.ShapeCard)
                .padding(DS.Space20),
            verticalArrangement = Arrangement.spacedBy(DS.Space16),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(DS.Space4)) {
                Text(
                    text = "Menyiapkan ContentStudio",
                    style = DS.TypeTitle,
                    color = DS.TextPrimary,
                )
                Text(
                    text = message.ifBlank { "Memeriksa komponen inti..." },
                    style = DS.TypeBodySmall,
                    color = DS.TextMuted,
                )
            }

            // 2 baris checklist nyata
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(DS.ShapeInner)
                    .background(DS.BgCanvas)
                    .border(1.dp, DS.DividerSubtle, DS.ShapeInner)
                    .padding(DS.Space12),
                verticalArrangement = Arrangement.spacedBy(DS.Space10),
            ) {
                SetupCheckRow(
                    label = "Runtime Linux & Python",
                    done = runtimeOk,
                    hasError = setupError != null && !runtimeOk,
                )
                SetupCheckRow(
                    label = "Paket Inti studio-core",
                    done = coreOk,
                    hasError = setupError != null && runtimeOk && !coreOk,
                )
            }

            // 1 progress bar nyata (% & MB)
            Column(verticalArrangement = Arrangement.spacedBy(DS.Space6)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DS.ProgressHeight)
                        .clip(DS.ShapeMicro)
                        .background(DS.BgElevated),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                            .background(if (setupError != null) DS.AccentDanger else DS.Accent),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (setupError != null) "Terhenti" else "Progres",
                        style = DS.TypeMeta,
                        color = if (setupError != null) DS.AccentDanger else DS.TextMuted,
                    )
                    Text(
                        text = progressText,
                        style = DS.TypeMeta,
                        color = DS.TextPrimary,
                    )
                }
            }

            if (setupError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(DS.ShapeInner)
                        .background(DS.DangerSurface)
                        .border(1.dp, DS.DividerSubtle, DS.ShapeInner)
                        .padding(DS.Space12),
                    verticalArrangement = Arrangement.spacedBy(DS.Space10),
                ) {
                    Text(
                        text = setupError.orEmpty(),
                        style = DS.TypeBodySmall,
                        color = DS.AccentDanger,
                    )
                    Button(
                        onClick = {
                            if (onRetry != null) {
                                onRetry()
                            } else {
                                LinuxRuntimeManager.startSetup(context, forceRetry = true)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = DS.TouchTarget),
                        shape = DS.ShapeButton,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DS.Accent,
                            contentColor = DS.TextOnLight,
                        ),
                    ) {
                        Text(text = "Coba lagi", style = DS.TypeHeader, color = DS.TextOnLight)
                    }
                }
            }

            // 1 tautan tertutup "Lihat log teknis"
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DS.TouchTarget)
                    .clickable { showLogs = !showLogs },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = if (showLogs) "Sembunyikan log teknis" else "Lihat log teknis",
                    style = DS.TypeMeta,
                    color = DS.TextMuted,
                )
            }

            AnimatedVisibility(visible = showLogs) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DS.LogPanelHeight)
                        .clip(DS.ShapeInner)
                        .background(DS.BgCanvas)
                        .border(1.dp, DS.DividerSubtle, DS.ShapeInner)
                        .padding(DS.Space8),
                    verticalArrangement = Arrangement.spacedBy(DS.Space4),
                ) {
                    items(logs) { line ->
                        Text(
                            text = line,
                            style = DS.TypeMeta,
                            color = DS.TextSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupCheckRow(
    label: String,
    done: Boolean,
    hasError: Boolean,
) {
    val dotColor = when {
        done -> DS.AccentSuccess
        hasError -> DS.AccentDanger
        else -> DS.StatusGray
    }
    val statusText = when {
        done -> "Siap"
        hasError -> "Gagal"
        else -> "Menunggu"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "$label: $statusText" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DS.Space8),
        ) {
            Box(
                modifier = Modifier
                    .size(DS.DotSize)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(text = label, style = DS.TypeBodySmall, color = DS.TextPrimary)
        }
        Text(text = statusText, style = DS.TypeMeta, color = dotColor)
    }
}
