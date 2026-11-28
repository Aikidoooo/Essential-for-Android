package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FilmUnifiedTimelineTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun oneTimelineTrimsSpeedAdjustedSourceAndUndoesWholeGesture() {
        val (source, file) = FilmEditFixture.video(context)
        val first = FilmClip(file, FastEditSettings(start = .2f, end = .8f, speed = 2f))
        val second = FilmClip(file.copy(name = "次のクリップ"))
        val initial = FilmProject(listOf(first, second))
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmProjectWorkspace(file, {}, initial) { latest = it }
            } } }
            compose.onAllNodesWithTag("film-timeline").assertCountEquals(1)
            compose.onNodeWithTag("film-sequence-timeline").assertIsDisplayed()
            compose.onNodeWithTag("film-trim-start").performTouchInput {
                down(center)
                moveBy(Offset(75f, 0f), 150)
                moveBy(Offset(-25f, 0f), 150)
                up()
            }
            compose.runOnIdle {
                assertEquals(first.id, latest.selectedId)
                assertTrue("指を戻しても範囲が連続的に変わる", latest.selected.settings.start > .2f)
                assertEquals(.8f, latest.selected.settings.end, .0001f)
                assertTrue(latest.durationMillis < initial.durationMillis)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial.clips, latest.clips) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertTrue(latest.selected.settings.start > .2f) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.onNodeWithTag("film-project-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(800f) }
            compose.onNodeWithTag("film-trim-end").performTouchInput {
                swipe(center, center + Offset(-50f, 0f), 300)
            }
            compose.runOnIdle {
                assertEquals(.2f, latest.selected.settings.start, .0001f)
                assertTrue(latest.selected.settings.end < .8f)
                assertEquals(initial.clips[1], latest.clips[1])
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial.clips, latest.clips) }
            compose.onNodeWithTag("film-project-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(1200f) }
            compose.runOnIdle { assertEquals(second.id, latest.selectedId) }
            compose.onAllNodesWithTag("film-timeline").assertCountEquals(1)
            assertTrue(source.exists())
        } finally { scenario.close(); source.delete() }
    }
}