package jp.essential.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.AppIconManager
import jp.essential.app.AppLauncherIcon
import jp.essential.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

/** 下部タブの Health 化、ダーク背景の真っ黒化、テーマ独立のアプリアイコン切替を検証する。 */
class MainTabAndIconSettingsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun bottomTabHealthPureBlackDarkAndIndependentLauncherIcon() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        val originalDark = prefs.getBoolean("dark_theme", true)
        val originalIcon = prefs.getString("launcher_icon_style", null)
        val originalDesign = prefs.getString("app_icon_style", null)
        try {
            // 既定のダーク背景（#000000）を検証するため一時的にデフォルト＋ダークへ設定
            prefs.edit()
                .putBoolean("dark_theme", true)
                .putString("app_icon_style", "default")
                .putString("launcher_icon_style", AppLauncherIcon.Dark.id)
                .commit()

            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
                compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("ホーム").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("機能一覧").assertDoesNotExist()
                compose.onNodeWithText("ホーム").assertDoesNotExist()
                compose.onNodeWithText("Chat").assertDoesNotExist()
                compose.onNodeWithText("天気").assertDoesNotExist()
                compose.onNodeWithContentDescription("天気").assertIsDisplayed()
                compose.onNodeWithContentDescription("Health").assertIsDisplayed()
                Thread.sleep(700)
                capture(context, "main-home-pure-black.png")

                // 下部タブの Health を開く（概要のみ・共有/ブラウズ廃止）
                compose.onNodeWithContentDescription("Health").performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText("概要").fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodesWithText("概要").onFirst().assertIsDisplayed()
                compose.onNodeWithText("共有").assertDoesNotExist()
                compose.onNodeWithText("ブラウズ").assertDoesNotExist()
                Thread.sleep(700)
                capture(context, "main-tab-health-dark.png")

                // プロフィール → 設定 → Health 欄 & アプリアイコン切替
                compose.onNodeWithContentDescription("プロフィール").performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText("設定").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("設定").performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText("ダークテーマ").fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("health-settings-card"))
                compose.onNodeWithTag("health-settings-card").assertIsDisplayed()
                Thread.sleep(400)
                capture(context, "settings-health-card-dark.png")
                compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("launcher-icon-settings-card"))
                compose.onNodeWithTag("launcher-icon-settings-card").assertIsDisplayed()
                compose.onNodeWithTag("launcher-icon-option-light").performClick()
                compose.waitForIdle()
                assertEquals(AppLauncherIcon.Light, AppIconManager.loadLauncherIcon(context))
                Thread.sleep(500)
                capture(context, "settings-launcher-icon-dark.png")

                // テーマをライト→ダークへ切り替えてもアプリアイコン設定は変わらないこと
                compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("settings-theme-toggle"))
                compose.onNodeWithTag("settings-theme-toggle").performClick()
                compose.waitForIdle()
                assertEquals(AppLauncherIcon.Light, AppIconManager.loadLauncherIcon(context))
                Thread.sleep(600)
                capture(context, "settings-launcher-icon-light.png")
            }
        } finally {
            prefs.edit().apply {
                putBoolean("dark_theme", originalDark)
                if (originalIcon != null) putString("launcher_icon_style", originalIcon) else remove("launcher_icon_style")
                if (originalDesign != null) putString("app_icon_style", originalDesign) else remove("app_icon_style")
                commit()
            }
            AppIconManager.syncLauncherAppearance(context, AppIconManager.loadLauncherIcon(context))
        }
    }

    private fun capture(context: Context, name: String) {
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), name).outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
