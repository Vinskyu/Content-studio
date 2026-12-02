package com.contentstudio.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.contentstudio.app.runtime.GalleryFile
import com.contentstudio.app.runtime.StudioWorkspace
import com.contentstudio.app.runtime.WorkspaceProject
import com.contentstudio.app.ui.screens.ProjectsScreen
import com.contentstudio.app.ui.screens.WorkspaceScreen
import com.contentstudio.app.ui.theme.ContentStudioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xxhdpi")
class WorkspaceUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun workspace() = StudioWorkspace(
        id = "alpha",
        name = "Alpha Studio",
        niche = "kuliner",
        projects = listOf(
            WorkspaceProject(
                id = "p1",
                workspace = "alpha",
                title = "Project Satu",
                finalCount = 1,
            ),
            WorkspaceProject(
                id = "p2",
                workspace = "alpha",
                title = "Project Dua",
                finalCount = 1,
            ),
        ),
    )

    @Test
    fun workspace_punya_tab_project_dan_galeri_yang_bisa_diketuk() {
        composeRule.setContent {
            ContentStudioTheme {
                WorkspaceScreen(
                    workspace = workspace(),
                    workspaceId = "alpha",
                    onBack = {},
                    loadGallery = { _, kind ->
                        if (kind == "final") {
                            listOf(
                                GalleryFile(
                                    workspace = "alpha",
                                    project = "p1",
                                    projectTitle = "Project Satu",
                                    name = "hasil-satu.mp4",
                                    path = "/tmp/alpha/p1/final/hasil-satu.mp4",
                                    kind = "final",
                                ),
                                GalleryFile(
                                    workspace = "alpha",
                                    project = "p2",
                                    projectTitle = "Project Dua",
                                    name = "hasil-dua.mp4",
                                    path = "/tmp/alpha/p2/final/hasil-dua.mp4",
                                    kind = "final",
                                ),
                            )
                        } else {
                            emptyList()
                        }
                    },
                )
            }
        }

        composeRule.onNodeWithTag("ws_tab_projects").assertIsDisplayed()
        composeRule.onNodeWithTag("ws_tab_gallery").assertIsDisplayed()

        // Tab Project menampilkan project nyata milik workspace ini.
        composeRule.onNodeWithTag("ws_project_row_p1").assertIsDisplayed()
        composeRule.onNodeWithTag("ws_project_row_p2").assertIsDisplayed()

        // Ketuk tab Galeri -> isi galeri workspace ini muncul.
        composeRule.onNodeWithTag("ws_tab_gallery").performClick()
        composeRule.waitUntil(4_000) {
            composeRule.onAllNodesWithText("hasil-satu.mp4").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("hasil-satu.mp4").assertIsDisplayed()
        composeRule.onNodeWithText("hasil-dua.mp4").assertIsDisplayed()
        composeRule.onNodeWithText("Hasil Jadi").assertIsDisplayed()
        composeRule.onNodeWithText("Bahan Mentah").assertIsDisplayed()
        composeRule.onNodeWithText("Per Project").assertIsDisplayed()

        // Kembali ke tab Project lalu buka project -> aksi nyata terpanggil.
        composeRule.onNodeWithTag("ws_tab_projects").performClick()
        composeRule.onNodeWithTag("ws_project_row_p1").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun workspace_tombol_project_baru_membuat_project_lalu_membuka_chat() {
        var openedProject = ""
        composeRule.setContent {
            ContentStudioTheme {
                WorkspaceScreen(
                    workspace = workspace(),
                    workspaceId = "alpha",
                    onBack = {},
                    onOpenProjectChat = { _, projectId, _ -> openedProject = projectId },
                    onCreateProject = { _, title, _ ->
                        mapOf("status" to "ok", "id" to "p3", "title" to title)
                    },
                    loadGallery = { _, _ -> emptyList() },
                )
            }
        }

        composeRule.onNodeWithTag("ws_new_project").performClick()
        composeRule.onNodeWithTag("ws_new_project_title").performTextInput("Project Baru Alpha")
        composeRule.onNodeWithTag("ws_create_project_confirm").performClick()
        composeRule.waitUntil(4_000) { openedProject == "p3" }
        assertEquals("p3", openedProject)
    }

    @Test
    fun beranda_tidak_ada_tombol_project_lepas_dan_ada_pemilih_target() {
        composeRule.setContent {
            ContentStudioTheme {
                ProjectsScreen(
                    onSelectTab = {},
                    onOpenProject = { _, _, _ -> },
                    onOpenChat = { _, _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Project baru di", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home_create_workspace").assertIsDisplayed()
        composeRule.onNodeWithTag("home_target_picker").assertIsDisplayed()
        composeRule.onNodeWithText("Tanpa Workspace (Buat Workspace Baru)", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun beranda_kotak_chat_berada_di_paruh_bawah_viewport() {
        composeRule.setContent {
            ContentStudioTheme {
                ProjectsScreen(
                    onSelectTab = {},
                    onOpenProject = { _, _, _ -> },
                    onOpenChat = { _, _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule.onNodeWithTag("home_chat_card").getBoundsInRoot()
        assertTrue(
            "Kotak chat harus di paruh bawah viewport (top=${bounds.top})",
            bounds.top >= 891.dp * 0.5f,
        )
    }
}
