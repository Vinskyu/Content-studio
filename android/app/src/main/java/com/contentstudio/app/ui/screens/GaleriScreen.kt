package com.contentstudio.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.contentstudio.app.ui.components.GalleryBrowser
import com.contentstudio.app.ui.components.GalleryLevel

/**
 * TAB 3 — Galeri Umum (Tingkat 1) atau Galeri Workspace (Tingkat 2) bila
 * dipanggil dari segmen `Galeri` di Layar 3.
 */
@Composable
fun GaleriScreen(
    fixedWorkspace: String? = null,
    embedded: Boolean = false,
    initialProject: String = "",
    modifier: Modifier = Modifier
) {
    if (fixedWorkspace != null) {
        GalleryBrowser(
            level = GalleryLevel.WORKSPACE,
            workspace = fixedWorkspace,
            initialProject = initialProject,
            embedded = embedded,
            modifier = modifier
        )
    } else {
        GalleryBrowser(
            level = GalleryLevel.GLOBAL,
            embedded = embedded,
            modifier = modifier
        )
    }
}
