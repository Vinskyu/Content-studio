package com.contentstudio.app.ui.screens

import android.content.Intent
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.contentstudio.app.runtime.LinuxRuntimeManager
import com.contentstudio.app.ui.theme.StudioDangerButton
import com.contentstudio.app.ui.theme.StudioDesignSystem
import com.contentstudio.app.ui.theme.StudioIconButton
import com.contentstudio.app.ui.theme.StudioPrimaryButton
import com.contentstudio.app.ui.theme.StudioSheet
import com.contentstudio.app.ui.theme.StudioSheetTitle
import com.contentstudio.app.ui.theme.StudioTextAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.contentstudio.app.runtime.StudioRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DS = StudioDesignSystem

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
    val file = remember(workspace, path, fullPath) {
        if (fullPath.isNotBlank()) java.io.File(fullPath) else LinuxRuntimeManager.getWorkspaceFile(workspace, path)
    }
    val absolute = remember(file) { if (file.exists()) file.absolutePath else "" }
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
            Text(
                text = path.substringAfterLast('/'),
                style = DS.TypeBodySmall,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            if (absolute.isBlank()) {
                Text(text = "File tidak ditemukan.", style = DS.TypeBodySmall)
            } else if (isVideo) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoPath(absolute)
                            val controller = MediaController(ctx)
                            controller.setAnchorView(this)
                            setMediaController(controller)
                            setOnPreparedListener { it.isLooping = false }
                            start()
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                AsyncImage(
                    model = absolute,
                    contentDescription = path.substringAfterLast('/'),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DS.Space16),
            horizontalArrangement = Arrangement.spacedBy(DS.Space12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioTextAction(
                text = "Simpan",
                tint = DS.TextPrimary,
                enabled = file.exists(),
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            LinuxRuntimeManager.exportFileToDownloads(context, file)
                        }
                    }
                },
            )
            StudioTextAction(
                text = "Bagikan",
                tint = DS.TextPrimary,
                enabled = file.exists(),
                onClick = {
                    if (file.exists()) {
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
                },
            )
            Box(modifier = Modifier.weight(1f))
            StudioTextAction(
                text = "Hapus",
                tint = DS.AccentDanger,
                enabled = file.exists(),
                onClick = { confirmDelete = true },
            )
        }
    }

    if (confirmDelete) {
        StudioSheet(onDismiss = { confirmDelete = false }) {
            StudioSheetTitle(
                title = "Hapus file",
                subtitle = path.substringAfterLast('/'),
            )
            StudioDangerButton(
                text = if (deleting) "Menghapus" else "Hapus",
                enabled = !deleting,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    deleting = true
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            StudioRepository.deleteMedia(listOf(path))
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
