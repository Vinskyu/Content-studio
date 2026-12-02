package com.contentstudio.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.contentstudio.app.ui.screens.AgentDiagnosticsScreen
import com.contentstudio.app.ui.screens.ApiKeysScreen
import com.contentstudio.app.ui.screens.GalleryScreen
import com.contentstudio.app.ui.screens.ProjectsScreen
import com.contentstudio.app.ui.screens.SettingsScreen
import com.contentstudio.app.ui.theme.ContentStudioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xxhdpi")
class Milestone1UiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun beranda_chatInputVisible_sendDisabledWhenEmpty_noError_and_20LinesKeepSendInViewport() {
        composeRule.setContent {
            ContentStudioTheme {
                ProjectsScreen(
                    onSelectTab = {},
                    onOpenProject = { _, _, _ -> },
                    onOpenChat = { _, _, _ -> },
                )
            }
        }

        composeRule.onNodeWithTag("home_chat_input").assertIsDisplayed()
        val inputBounds = composeRule.onNodeWithTag("home_chat_input").getBoundsInRoot()
        assertTrue("TextField height must be > 0", (inputBounds.bottom - inputBounds.top) > 0.dp)
        assertTrue("TextField must be inside viewport", inputBounds.bottom <= 891.dp)

        composeRule.onNodeWithTag("home_send_button").assertIsDisplayed()
        composeRule.onNodeWithTag("home_send_button").assertIsNotEnabled()
        composeRule.onNodeWithText("Ide tidak boleh kosong", substring = true).assertDoesNotExist()

        val twentyLines = (1..20).joinToString("\n") { "Baris ide ke-$it untuk pengujian panjang" }
        composeRule.onNodeWithTag("home_chat_input").performTextInput(twentyLines)
        composeRule.waitForIdle()

        val sendBounds = composeRule.onNodeWithTag("home_send_button").getBoundsInRoot()
        composeRule.onNodeWithTag("home_send_button").assertIsEnabled()
        assertTrue(
            "Send button must remain inside viewport after 20-line paste (bottom=${sendBounds.bottom})",
            sendBounds.bottom <= 891.dp,
        )
    }

    @Test
    fun gallery_emptyState_bottomBarLockedAtBottom15Percent() {
        composeRule.setContent {
            ContentStudioTheme {
                GalleryScreen(
                    onSelectTab = {},
                    onOpenProject = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val bottomBar = composeRule.onNodeWithTag("bottom_bar")
        bottomBar.assertIsDisplayed()
        val bounds = bottomBar.getBoundsInRoot()
        assertTrue(
            "Bottom bar top (${bounds.top}) must be in bottom 15% of 891dp viewport",
            bounds.top >= 891.dp * 0.85f,
        )
        assertTrue(
            "Bottom bar bottom (${bounds.bottom}) must be near bottom of viewport",
            bounds.bottom >= 880.dp,
        )
    }

    @Test
    fun settings_agen_showsAll8ProvidersIncludingAntigravityOptional() {
        composeRule.setContent {
            ContentStudioTheme {
                AgentDiagnosticsScreen(onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Groq").assertIsDisplayed()
        composeRule.onNodeWithText("Gemini API").assertIsDisplayed()
        composeRule.onNodeWithText("OpenRouter").assertIsDisplayed()
        composeRule.onNodeWithText("Cloudflare Workers AI").assertIsDisplayed()
        composeRule.onNodeWithText("Kilo Gateway").assertIsDisplayed()
        composeRule.onNodeWithText("NVIDIA NIM").assertIsDisplayed()
        composeRule.onNodeWithText("Cohere").assertIsDisplayed()
        composeRule.onNodeWithText("Antigravity CLI (Opsional)").assertIsDisplayed()
    }

    @Test
    fun settings_apiKeys_showsCloudflareAccountIdTokenHint() {
        composeRule.setContent {
            ContentStudioTheme {
                ApiKeysScreen(onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Cloudflare Workers AI").assertIsDisplayed()
        composeRule.onNodeWithText("ACCOUNT_ID:TOKEN", substring = true).assertIsDisplayed()
    }

    @Test
    fun settings_removesDeadMenusExtensionsAndQuickVoiceover() {
        composeRule.setContent {
            ContentStudioTheme {
                SettingsScreen(
                    onOpenApiKeys = {},
                    onOpenCallHistory = {},
                    onOpenAgentDiagnostics = {},
                    onSelectTab = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Agen & Model").assertIsDisplayed()
        composeRule.onNodeWithText("API Keys").assertIsDisplayed()
        composeRule.onNodeWithText("Runtime & Penyimpanan").assertIsDisplayed()
        composeRule.onNodeWithText("Riwayat Panggilan").assertIsDisplayed()
        composeRule.onNodeWithText("Ekstensi").assertDoesNotExist()
        composeRule.onNodeWithText("Voiceover cepat").assertDoesNotExist()
    }

    @Test
    fun beranda_rapidDoubleTapSend_triggersOnlyOnce() {
        val sendCount = AtomicInteger(0)
        composeRule.setContent {
            ContentStudioTheme {
                ProjectsScreen(
                    onSelectTab = {},
                    onOpenProject = { _, _, _ -> },
                    onOpenChat = { _, _, _ -> sendCount.incrementAndGet() },
                )
            }
        }

        composeRule.onNodeWithTag("home_chat_input").performTextInput("Buat konsep video pendek")
        composeRule.waitForIdle()

        val sendBtn = composeRule.onNodeWithTag("home_send_button")
        sendBtn.performClick()
        sendBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(1, sendCount.get())
    }
}
