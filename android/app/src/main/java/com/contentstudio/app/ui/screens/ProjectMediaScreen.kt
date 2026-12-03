package com.contentstudio.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.contentstudio.app.runtime.GalleryItem
import com.contentstudio.app.runtime.StudioApi
import com.contentstudio.app.ui.components.GalleryBrowser
import com.contentstudio.app.ui.components.GalleryLevel
import com.contentstudio.app.ui.theme.StudioBg
import com.contentstudio.app.ui.theme.TextMuted
import com.contentstudio.app.ui.theme.TextPrimary
import com.contentstudio.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * TINGKAT 3 — Media Project (Sheet Menu `Media Project` di Layar 4).
 * Menampilkan media milik Project + referensi bahan, dengan tombol
 * `+ Ambil Bahan dari Galeri` (Workspace/Umum) yang menempelkan bahan
 * sebagai referensi tanpa menyalin file.
 */
@Composable
fun ProjectMediaScreen(
    workspace: String,
    project: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) } // 0 Project, 1 Workspace, 2 Umum
    var pickMode by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf("") }

    fun attach(item: GalleryItem) {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                StudioApi.postJson(
                    "/api/gallery/reuse",
                    JSONObject()
                        .put("source_path", item.path)
                        .put("target_workspace", workspace)
                        .put("target_project", project),
                    40000
                )
            }
            note = if (res.optString("status") == "ok") {
                res.optString("message").ifBlank { "Bahan ditempelkan ke Project ini." }
            } else {
                res.optString("message")
                    .ifBlank { res.optString("error").ifBlank { "Gagal menempelkan bahan." } }
            }
            pickMode = false
            tab = 0
            reloadKey++
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBg)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Kembali",
                    tint = TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Media Project",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Text(
                    text = "$project · $workspace",
                    fontSize = 11.sp,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LightChip(
                text = "Project",
                selected = tab == 0 && !pickMode,
                onClick = {
                    tab = 0
                    pickMode = false
                },
                modifier = Modifier.weight(1f)
            )
            LightChip(
                text = "Galeri Workspace",
                selected = tab == 1 || (pickMode && tab != 2),
                onClick = {
                    tab = 1
                    pickMode = false
                },
                modifier = Modifier.weight(1f)
            )
            LightChip(
                text = "Galeri Umum",
                selected = tab == 2,
                onClick = {
                    tab = 2
                    pickMode = false
                },
                modifier = Modifier.weight(1f)
            )
        }

        if (note.isNotBlank()) {
            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                Text(text = note, fontSize = 11.sp, color = TextSecondary, lineHeight = 16.sp)
            }
        }
        Hairline()

        Box(modifier = Modifier.weight(1f)) {
            key(reloadKey, tab, pickMode) {
                when {
                    pickMode -> GalleryBrowser(
                        level = if (tab == 2) GalleryLevel.GLOBAL else GalleryLevel.WORKSPACE,
                        workspace = workspace,
                        embedded = true,
                        pickMode = true,
                        onPick = { attach(it) },
                        modifier = Modifier.fillMaxSize()
                    )
                    tab == 0 -> GalleryBrowser(
                        level = GalleryLevel.PROJECT,
                        workspace = workspace,
                        project = project,
                        embedded = true,
                        onReused = { _, _ -> reloadKey++ },
                        modifier = Modifier.fillMaxSize()
                    )
                    tab == 1 -> GalleryBrowser(
                        level = GalleryLevel.WORKSPACE,
                        workspace = workspace,
                        embedded = true,
                        onReused = { _, _ -> reloadKey++ },
                        modifier = Modifier.fillMaxSize()
                    )
                    else -> GalleryBrowser(
                        level = GalleryLevel.GLOBAL,
                        embedded = true,
                        onReused = { _, _ -> reloadKey++ },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        Hairline()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            FlatButton(
                text = if (pickMode) "Batal Pilih Bahan" else "+ Ambil Bahan dari Galeri",
                primary = !pickMode,
                onClick = {
                    if (pickMode) {
                        pickMode = false
                    } else {
                        if (tab == 0) tab = 1
                        pickMode = true
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
