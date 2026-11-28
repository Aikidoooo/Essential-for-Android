package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Rule
import org.junit.Test
import java.io.File

class EditorGlassPanelTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun capture(name: String) {
        compose.waitForIdle()
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun photoPanelsMenuAndDismissRemainUsable() {
        val (source, file) = PhotoEditFixture.file(context)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = false) { PhotoEditWorkspace(file, {}, {}) } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("色調補正", "効果", "テキスト追加", "レイヤー")) {
                compose.onNodeWithContentDescription(label).performScrollTo().performClick()
                compose.onNodeWithTag("editor-tool-sheet").assertIsDisplayed()
                if (label == "効果") capture("photo-effect-glass-20261024.png")
                pressBack()
                compose.onNodeWithTag("editor-tool-sheet").assertDoesNotExist()
            }
            compose.onNodeWithContentDescription("書き出し").performClick()
            compose.onNodeWithTag("photo-save-png").assertIsDisplayed()
            pressBack()
            compose.onNodeWithContentDescription("その他").performClick()
            compose.onNodeWithText("元画像と比較").assertIsDisplayed()
            capture("photo-menu-glass-20261024.png")
            pressBack()
            compose.onNodeWithText("元画像と比較").assertDoesNotExist()
        } finally { scenario.close(); source.delete() }
    }
    @Test fun filmPanelsAndAdditionalAudioUseTheSameFrame() {
        val (source, file) = FilmEditFixture.video(context)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) { FilmProjectWorkspace(file, {}) } } }
            for (label in listOf("トリミング", "オーディオ", "調整", "音声 0")) {
                compose.onNodeWithContentDescription(label).performScrollTo().performClick()
                compose.onNodeWithTag("editor-tool-sheet").assertIsDisplayed()
                if (label == "調整") capture("film-adjust-glass-20261024.png")
                pressBack()
                compose.onNodeWithTag("editor-tool-sheet").assertDoesNotExist()
            }
        } finally { scenario.close(); source.delete() }
    }
}
