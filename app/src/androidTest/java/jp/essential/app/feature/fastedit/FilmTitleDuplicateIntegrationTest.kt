package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmTitleDuplicateIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun duplicateDraftCanCancelThenApplyUndoRedoAndProjectRoundTrip() = runBlocking<Unit> {
        val (source, file) = FilmEditFixture.video(context)
        var scenario: ActivityScenario<MainActivity>? = null
        var saved: EditorProjectEntry? = null
        try {
            val original = FilmTitle(
                text = "元タイトル",
                startMillis = 250L,
                endMillis = 1250L,
                x = .23f,
                y = .71f,
                size = .12f,
                color = 0xFFFFD76C.toInt(),
                background = 0x99000000.toInt(),
                bold = false,
                font = "serif",
                id = "original-title",
                alignment = FilmTitleAlignment.Right,
                textWidth = .55f
            )
            val initial = FilmProject(listOf(FilmClip(file)), titles = listOf(original))
            var latest = initial
            val activeScenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            scenario = activeScenario
            activeScenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) { FilmProjectWorkspace(file, {}, initial) { latest = it } }
            } }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-duplicate").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-1").assertExists()
            compose.onNodeWithTag("film-title-cancel").performClick()
            compose.runOnIdle { assertEquals("CancelではProjectを変更しない", initial, latest) }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-duplicate").performScrollTo().performClick()
            val duplicatedTitleText = compose.onNodeWithTag("film-title-text")
            duplicatedTitleText.performScrollTo()
            duplicatedTitleText.performTextClearance()
            duplicatedTitleText.performTextInput("複製後のタイトル")
            compose.onNodeWithTag("film-title-apply").performClick()

            val expectedDuplicate = original.duplicateAfter(initial.durationMillis)!!.copy(text = "複製後のタイトル")
            var applied: FilmProject? = null
            compose.runOnIdle {
                assertEquals("元タイトルと複製の2件", 2, latest.titles.size)
                assertEquals("元タイトルは不変", original, latest.titles[0])
                val actualDuplicate = latest.titles[1]
                assertTrue("複製IDは元と異なる", original.id != actualDuplicate.id)
                assertEquals("本文以外の外観・範囲・位置を保つ", expectedDuplicate.copy(id = actualDuplicate.id), actualDuplicate)
                assertEquals("複製は元タイトル終了時刻から始まる", original.endMillis, actualDuplicate.startMillis)
                applied = latest
            }

            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals("Undoで複製前へ戻る", initial, latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals("Redoで複製を復元", applied, latest) }

            val store = EditorProjectStore(context)
            saved = store.saveFilm(latest)
            assertEquals("Project往復で複製を保持", applied!!.titles, store.load(saved!!.id).film!!.titles)
        } finally {
            scenario?.close()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
            source.delete()
        }
    }

    @Test fun duplicateButtonIsDisabledWhenTitleReachesProjectEnd() {
        val (source, file) = FilmEditFixture.video(context)
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            val initial = FilmProject(listOf(FilmClip(file)), titles = listOf(
                FilmTitle("末尾のタイトル", startMillis = 1000L, endMillis = 3000L, id = "end-title")
            ))
            val activeScenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            scenario = activeScenario
            activeScenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) { FilmProjectWorkspace(file, {}, initial) {} }
            } }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-duplicate").performScrollTo().assertIsNotEnabled()
        } finally {
            scenario?.close()
            source.delete()
        }
    }

    @Test fun duplicateButtonIsDisabledAtTheTitleLimit() {
        val (source, file) = FilmEditFixture.video(context)
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            val titles = (0 until 31).map { index ->
                FilmTitle("画面外$index", startMillis = 3500L, endMillis = 3600L, id = "limit-title-$index")
            } + FilmTitle("選択タイトル", startMillis = 100L, endMillis = 200L, id = "limit-title-selected")
            val initial = FilmProject(listOf(FilmClip(file)), titles = titles)
            val activeScenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            scenario = activeScenario
            activeScenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) { FilmProjectWorkspace(file, {}, initial) {} }
            } }

            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-duplicate").performScrollTo().assertIsNotEnabled()
        } finally {
            scenario?.close()
            source.delete()
        }
    }

    @Test fun duplicateRendersOnlyDuringItsNewTimelineRange() {
        val original = FilmTitle("DUPLICATE", startMillis = 250L, endMillis = 1250L,
            x = .5f, y = .5f, size = .1f, color = Color.WHITE, id = "render-source")
        val duplicate = original.duplicateAfter(timelineDurationMillis = 3000L)!!

        assertFalse("元の終了位置では元タイトルを描かない", hasVisibleTitlePixels(original, original.endMillis))
        assertTrue("複製の開始位置では表示する", hasVisibleTitlePixels(duplicate, duplicate.startMillis))
        assertFalse("複製の終了位置では表示しない", hasVisibleTitlePixels(duplicate, duplicate.endMillis))
    }

    private fun hasVisibleTitlePixels(title: FilmTitle, positionMillis: Long): Boolean {
        val bitmap = Bitmap.createBitmap(800, 450, Bitmap.Config.ARGB_8888)
        return try {
            FilmTitlePainter().draw(Canvas(bitmap), bitmap.width, bitmap.height, listOf(title), positionMillis)
            (0 until bitmap.height).any { y ->
                (0 until bitmap.width).any { x -> Color.alpha(bitmap.getPixel(x, y)) > 200 }
            }
        } finally {
            bitmap.recycle()
        }
    }
}
