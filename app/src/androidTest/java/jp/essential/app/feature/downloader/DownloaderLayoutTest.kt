package jp.essential.app.feature.downloader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Rule
import org.junit.Test

class DownloaderLayoutTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun publicUrlFieldKeepsSingleFrameWhenFocused() {
        ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) { DownloaderScreen(null, {}, {}) } } }
            val url = "https://example.com/sample"
            val field = compose.onNode(hasSetTextAction())
            val paste = compose.onNodeWithContentDescription("クリップボードから貼り付け")
            val remove = compose.onNodeWithContentDescription("URLを削除")
            var previousClip: ClipData? = null
            scenario.onActivity { activity ->
                val clipboard = activity.getSystemService(ClipboardManager::class.java)
                previousClip = clipboard.primaryClip
                clipboard.setPrimaryClip(ClipData.newPlainText("検証用URL", url))
            }
            try {
                compose.onNodeWithText("公開URL").assertExists()
                remove.assertIsNotEnabled()
                field.performClick()
                paste.assertIsEnabled().performClick()
                field.assertTextContains(url)
                remove.assertIsEnabled().performClick().assertIsNotEnabled()
                compose.onNodeWithText("公開URL").assertExists()
            } finally {
                scenario.onActivity { activity ->
                    val clipboard = activity.getSystemService(ClipboardManager::class.java)
                    when {
                        previousClip != null -> clipboard.setPrimaryClip(checkNotNull(previousClip))
                        android.os.Build.VERSION.SDK_INT >= 28 -> clipboard.clearPrimaryClip()
                        else -> clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                    }
                }
            }
            compose.waitForIdle()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "downloader-url-fixed.png").outputStream().use { output ->
                instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
            }
        }
    }

    @Test fun imageReloadButtonHasUnifiedSingleGlassSurface() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        listOf(true to "downloader-image-reload-dark.png", false to "downloader-image-reload-light.png").forEach { (dark, fileName) ->
            ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)).use { scenario ->
                scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = dark) { DownloaderScreen(null, {}, {}) } } }
                compose.onNodeWithText("画像").performClick()
                compose.waitForIdle()
                val reloadNode = compose.onNode(hasText("画像一覧を再読み込み") and hasClickAction())
                reloadNode.assertIsDisplayed()
                var minPx = 0f
                scenario.onActivity { activity ->
                    minPx = 48f * activity.resources.displayMetrics.density
                }
                val reloadBounds = reloadNode.fetchSemanticsNode().boundsInRoot
                org.junit.Assert.assertTrue("再読み込みボタンの高さが最小タッチ領域(48dp)以上に揃っている", reloadBounds.height >= minPx - 1f)
                compose.onNodeWithText("選択した0枚を保存").assertIsDisplayed()
                java.io.File(instrumentation.targetContext.getExternalFilesDir(null), fileName).outputStream().use { output ->
                    instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
                }
            }
        }
    }
}