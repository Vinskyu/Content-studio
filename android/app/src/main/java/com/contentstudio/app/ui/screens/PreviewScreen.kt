package com.contentstudio.app.ui.screens

import android.content.Intent
import android.widget.MediaController
import androidx.compose.foundation.ExperimentalFoundationApi
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.runtime.StudioRepository
import com.contentstudio.app.ui.theme.StudioDangerButton
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioIconButton
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioRowDivider
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

/**
 * Pratinjau layar penuh (L10): geser kiri/kanan antar file di folder yang sama,
 * cubit untuk zoom gambar, kontrol pemutar video, dan aksi Simpan/Bagikan/Hapus
 * di bar bawah tipis.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PreviewScreen(
    workspace: String,
    path: String,
    fullPath: String,
    isVideo: Boolean,
    onBack: () -> Unit,
    onDeleted: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initialFile = remember(workspace, path, fullPath) {
        if (fullPath.isNotBlank()) java.io.File(fullPath)
        else LinuxRuntimeManager.getWorkspaceFile(workspace, path)
    }
    // Folder yang sama: daftar file untuk geser kiri/kanan.
    val siblings = remember(initialFile) {
        val parent = initialFile.parentFile
        val list = parent?.listFiles()
            ?.filter { it.isFile && isPreviewable(it.name) }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()
        if (list.isEmpty()) listOf(initialFile) else list
    }
    val startIndex = remember(siblings) {
        siblings.indexOfFirst { it.absolutePath == initialFile.absolutePath }.coerceAtLeast(0)
    }
    val pager = rememberPagerState(initialPage = startIndex) { siblings.size.coerceAtLeast(1) }
    val current: java.io.File = siblings.getOrElse(pager.currentPage) { initialFile }
    val currentIsVideo = isVideoFile(current.name)
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DS.BgCanvas),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = DS.Space8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "Kembali",
                onClick = onBack,
                tint = DS.TextPrimary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = current.name,
                    style = DS.TypeBodySmall,
                    maxLines = 1,
                )
                Text(
                    text = "${pager.currentPage + 1} dari ${siblings.size}",
                    style = DS.TypeMeta,
                )
            }
        }

        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { page ->
            val file = siblings.getOrElse(page) { initialFile }
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                if (!file.exists()) {
                    Text(text = "File tidak ditemukan.", style = DS.TypeBodySmall)
                } else if (isVideoFile(file.name)) {
                    VideoPage(file)
                } else {
                    ZoomableImage(file)
                }
            }
        }

        StudioRowDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = DS.Space16, vertical = DS.Space10),
            horizontalArrangement = Arrangement.spacedBy(DS.Space12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioTextAction(
                text = "Simpan",
                tint = DS.TextPrimary,
                enabled = current.exists(),
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            LinuxRuntimeManager.exportFileToDownloads(context, current)
                        }
                    }
                },
            )
            StudioTextAction(
                text = "Bagikan",
                tint = DS.TextPrimary,
                enabled = current.exists(),
                onClick = { shareFile(context, current) },
            )
            Box(modifier = Modifier.weight(1f))
            StudioTextAction(
                text = "Hapus",
                tint = DS.AccentDanger,
                enabled = current.exists(),
                onClick = { confirmDelete = true },
            )
        }
    }

    if (confirmDelete) {
        StudioSheet(onDismiss = { confirmDelete = false }) {
            StudioSheetTitle(
                title = "Hapus file",
                subtitle = current.name,
            )
            StudioDangerButton(
                text = if (deleting) "Menghapus" else "Hapus",
                enabled = !deleting,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    deleting = true
                    val relative = current.absolutePath
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            StudioRepository.deleteMedia(listOf(mediaPathFor(workspace, relative)))
                        }
                        deleting = false
                        confirmDelete = false
                        if (ok) onDeleted()
                    }
                },
            )
            StudioPrimaryButton(
                text = "Batal",
                modifier = Modifier.fillMaxWidth(),
                onClick = { confirmDelete = false },
            )
        }
    }
}

@Composable
private fun ZoomableImage(file: java.io.File) {
    var scale by remember { mutableStateOf(1f) }
    var offsetX by remember { mutableStateOf(0f) }
    var offsetY by remember { mutableStateOf(0f) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(file.absolutePath) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    if (scale > 1f) {
                        offsetX += pan.x
                        offsetY += pan.y
                    } else {
                        offsetX = 0f
                        offsetY = 0f
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = file,
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offsetX,
                    translationY = offsetY,
                ),
        )
    }
}

@Composable
private fun VideoPage(file: java.io.File) {
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                setVideoPath(file.absolutePath)
                val controller = MediaController(ctx)
                controller.setAnchorView(this)
                setMediaController(controller)
                setOnPreparedListener { it.isLooping = false }
                start()
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

private fun isPreviewable(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".webm") ||
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
        lower.endsWith(".webp")
}

private fun isVideoFile(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".webm")
}

/** Path relatif terhadap akar studio untuk endpoint hapus media. */
private fun mediaPathFor(workspace: String, absolutePath: String): String {
    val marker = "/workspaces/"
    val idx = absolutePath.indexOf(marker)
    return if (idx >= 0) {
        "workspaces/" + absolutePath.substring(idx + marker.length)
    } else {
        absolutePath
    }
}

private fun shareFile(context: android.content.Context, file: java.io.File) {
    if (!file.exists()) return
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = LinuxRuntimeManager.getMimeType(file.name)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Bagikan"))
}
