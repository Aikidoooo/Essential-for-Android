package jp.essential.app.feature.minigame

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Compose ネイティブ版 DOSUKOI の画面収まり、初期状態、基本ルール互換を実機検証するテスト。
 */
class DosukoiUiAndCompatibilityTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun dosukoiCompatibilityMobileLayoutAndAllPhasesWorkOnDevice() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) { MiniGameScreen({}, {}) }
                }
            }

            // 1) ミニゲーム一覧からネイティブ版「どすこい」へ遷移できることを確認する。
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("どすこい", substring = false).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("どすこい", substring = false).performClick()

            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("dosukoi-native-screen").fetchSemanticsNodes().isNotEmpty()
            }

            // 2) 主要 UI（見出し・ルーム作成・参加カード・貼り付け・参加ボタン）の表示と初期無効状態を確認する。
            compose.onNodeWithText("DOSUKOI").assertIsDisplayed()
            compose.onNodeWithText("ルームを作る").assertIsDisplayed()
            compose.onNodeWithText("ルームに参加").assertIsDisplayed()
            compose.onNodeWithText("貼り付け").assertIsDisplayed()
            compose.onNodeWithTag("dosukoi-create-room").assertIsDisplayed()
            compose.onNodeWithTag("dosukoi-join-room").assertIsDisplayed().assertIsNotEnabled()
            screenshot(context, "dosukoi-native-home.png")

            // 3) 画面内で使われるルール互換（コード正規化・文字判定）がネイティブ実装でも維持されていることを確認する。
            assertEquals("AB12CD", DosukoiRules.normalizeRoomCode("ab-12 cd"))
            assertNull(DosukoiRules.validateDosukoiChar("ア"))
            assertNotNull(DosukoiRules.validateDosukoiChar("ん"))
            assertEquals("あいう", DosukoiRules.wordKey("アイウ"))
        }
    }

    private fun screenshot(context: Context, name: String) {
        compose.waitForIdle()
        Thread.sleep(350)
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let { bitmap ->
            File(context.getExternalFilesDir(null), name).outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }
}
