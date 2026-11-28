package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

class EditorSymmetryTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun center(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center.x
    private fun icon(label: String) = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot.center.x
    private fun capture(name: String) {
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun panel(axis: Float, apply: String) {
        val sheetBounds = compose.onNodeWithTag("editor-tool-sheet").fetchSemanticsNode().boundsInRoot
        assertEquals("axis=$axis sheet=$sheetBounds title=${center("editor-panel-title")}", axis, center("editor-panel-title"), 1.5f)
        val left = compose.onNodeWithTag("editor-cancel").fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithTag(apply).fetchSemanticsNode().boundsInRoot
        assertEquals(left.width, right.width, 1.5f)
        assertEquals(left.height, right.height, 1.5f)
        assertEquals(axis, (left.center.x + right.center.x) / 2f, 1.5f)
    }
    @Test fun photoHeaderAndPanelShareTheCenterAxis() {
        val (source, file) = PhotoEditFixture.file(context)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = false) { PhotoEditWorkspace(file, {}, {}) } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            val axis = center("photo-edit-workspace")
            val labels = listOf("編集を閉じる", "元に戻す", "やり直す", "書き出し", "自動補正", "写真情報", "その他")
            for (i in 0..2) assertEquals(axis, (icon(labels[i]) + icon(labels[6 - i])) / 2f, 1.5f)
            assertEquals(axis, icon("書き出し"), 1.5f)
            capture("fast-edit-symmetry-photo-20261024.png")
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            panel(axis, "photo-apply")
            capture("fast-edit-symmetry-photo-panel-20261024.png")
        } finally { scenario.close(); source.delete() }
    }
    @Test fun filmHeaderPlaybackAndPanelShareTheCenterAxis() {
        val (source, file) = FilmEditFixture.video(context)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) { FilmProjectWorkspace(file, {}) } } }
            val axis = center("film-edit-workspace")
            assertEquals(axis, (icon("編集を閉じる") + center("film-export")) / 2f, 1.5f)
            assertEquals(axis, (icon("プレビューを拡大") + icon("編集結果を確認")) / 2f, 1.5f)
            assertEquals(axis, icon("再生"), 1.5f)
            assertEquals(axis, (icon("1フレーム戻る") + icon("1フレーム進む")) / 2f, 1.5f)
            capture("fast-edit-symmetry-film-20261024.png")
            compose.onNodeWithContentDescription("調整").performScrollTo().performClick()
            panel(axis, "film-apply-adjustment")
            capture("fast-edit-symmetry-film-panel-20261024.png")
        } finally { scenario.close(); source.delete() }
    }
}
