package jp.essential.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * ミニゲーム一覧からの New Password 削除と設定画面（テーマ切替・単一ガラスキャッシュクリア）のUI統合検証。
 */
@RunWith(AndroidJUnit4::class)
class MiniGameAndSettingsUiTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun saveShot(name: String) {
        compose.waitForIdle()
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        try {
            File(context.getExternalFilesDir(null), name).outputStream().use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun miniGameMenuExcludesNewPassword() {
        ActivityScenario.launch<MainActivity>(
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_FEATURE, "mini_game"),
        ).use {
            compose.waitUntil(10_000) {
                runCatching {
                    compose.onAllNodesWithText("Pocket Tetris").fetchSemanticsNodes().isNotEmpty()
                }.getOrDefault(false)
            }
            compose.onNodeWithTag("game-menu-card-New Password").assertDoesNotExist()
            compose.onAllNodesWithText("New Password").assertCountEquals(0)
            compose.onNodeWithTag("game-menu-card-Pocket Tetris").assertIsDisplayed()
            compose.onNodeWithTag("game-menu-card-Block Blast").assertExists()
            saveShot("minigame-menu-after.png")
        }
    }

    @Test
    fun settingsShowsCleanThemeToggleAndCacheClearCard() {
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            compose.onNodeWithContentDescription("プロフィール").performClick()
            compose.onNodeWithText("設定").performClick()
            compose.waitUntil(8_000) {
                runCatching {
                    compose.onAllNodesWithTag("settings-theme-toggle").fetchSemanticsNodes().isNotEmpty()
                }.getOrDefault(false)
            }
            val toggle = compose.onNodeWithTag("settings-theme-toggle")
            val original = toggle.fetchSemanticsNode().config[SemanticsProperties.ToggleableState]
            try {
                if (original == ToggleableState.On) {
                    toggle.performClick()
                    compose.waitForIdle()
                }
                saveShot("settings-theme-light-after.png")
                toggle.performClick()
                compose.waitForIdle()
                saveShot("settings-theme-dark-after.png")
                compose.onNodeWithTag("settings-segment-管理").performClick()
                compose.waitForIdle()
                compose.onNodeWithText("キャッシュ").assertIsDisplayed()
                compose.onNodeWithText("キャッシュをクリア").assertIsDisplayed()
                saveShot("settings-cache-after.png")
            } finally {
                if (compose.onAllNodesWithTag("settings-theme-toggle").fetchSemanticsNodes().isEmpty()) {
                    compose.onNodeWithTag("settings-segment-すべて").performClick()
                    compose.waitForIdle()
                }
                val restored = compose.onNodeWithTag("settings-theme-toggle")
                    .fetchSemanticsNode().config[SemanticsProperties.ToggleableState]
                if (restored != original) {
                    compose.onNodeWithTag("settings-theme-toggle").performClick()
                    compose.waitForIdle()
                }
            }
        }
    }
}
