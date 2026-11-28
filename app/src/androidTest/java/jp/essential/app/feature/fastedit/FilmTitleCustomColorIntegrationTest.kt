package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmTitleCustomColorIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun invalidColorStaysInDraftUntilCancelAndValidColorSupportsHistoryAndProjectSave() = runBlocking<Unit> {
        val (source, file) = FilmEditFixture.video(context)
        var scenario: ActivityScenario<MainActivity>? = null
        var saved: EditorProjectEntry? = null
        try {
            val title = FilmTitle("色見本", 200L, 1800L, .35f, .6f, .1f, 0xFF445566.toInt(), 0,
                false, "serif", "custom-color-title", FilmTitleAlignment.Left, .7f)
            val initial = FilmProject(listOf(FilmClip(file)), titles = listOf(title))
            var latest = initial
            val activeScenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            scenario = activeScenario
            activeScenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) { FilmProjectWorkspace(file, {}, initial) { latest = it } }
            } }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            val invalidColorField = compose.onNodeWithTag("film-title-custom-color")
            invalidColorField.performScrollTo()
            invalidColorField.performTextClearance()
            invalidColorField.performTextInput("GG12AB")
            invalidColorField.assertTextContains("GG12AB")
            compose.onNodeWithTag("film-title-apply").assertIsNotEnabled()
            compose.onNodeWithTag("film-title-cancel").performClick()
            compose.runOnIdle { assertEquals("不正入力のCancelではProjectを変えない", initial, latest) }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            val validColorField = compose.onNodeWithTag("film-title-custom-color")
            validColorField.performScrollTo()
            validColorField.performTextClearance()
            validColorField.performTextInput("#12ABEF")
            compose.onNodeWithTag("film-title-apply").performClick()

            val applied = initial.copy(titles = listOf(title.copy(color = 0xFF12ABEF.toInt())))
            compose.runOnIdle { assertEquals("ApplyでHEX色だけを反映", applied, latest) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals("Undoで元色へ戻る", initial, latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals("RedoでHEX色を復元", applied, latest) }

            val store = EditorProjectStore(context)
            saved = store.saveFilm(latest)
            assertEquals("Project往復で色を保持", applied.titles, store.load(saved!!.id).film!!.titles)
        } finally {
            scenario?.close()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
            source.delete()
        }
    }

    @Test fun customHexColorReachesTheExistingTitlePainter() {
        val targetColor = 0xFF12ABEF.toInt()
        val title = FilmTitle("MMMM", startMillis = 0L, endMillis = 3000L, x = .5f, y = .5f, size = .18f,
            color = targetColor, id = "painter-color")
        val bitmap = Bitmap.createBitmap(800, 450, Bitmap.Config.ARGB_8888)
        try {
            FilmTitlePainter().draw(Canvas(bitmap), bitmap.width, bitmap.height, listOf(title), 1000L)
            val foundOpaquePixel = (0 until bitmap.height).any { y ->
                (0 until bitmap.width).any { x -> bitmap.getPixel(x, y) == targetColor }
            }
            assertTrue("Painterで指定した文字色を描画する", foundOpaquePixel)
        } finally {
            bitmap.recycle()
        }
    }
}
