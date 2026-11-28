package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.pressBack
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmProjectWorkspaceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    @Test fun reorderSplitAudioAndProjectUndoStayConnected() {
        val (source, file) = FilmEditFixture.video(context)
        val first = FilmClip(file.copy(name = "クリップ A"))
        val second = FilmClip(file.copy(name = "クリップ B"))
        val initial = FilmProject(listOf(first, second), listOf(FilmAudioTrack(file.copy(type = ReferencedMediaType.Audio))))
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmProjectWorkspace(file, {}, initial) { latest = it }
            } } }
            compose.onNodeWithContentDescription("置き換え").assertExists()
            compose.onNodeWithContentDescription("後へ移動").performClick()
            compose.runOnIdle { assertEquals(first.id, latest.clips.last().id) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial.clips, latest.clips) }
            compose.onNodeWithTag("film-timeline").performTouchInput {
                swipe(Offset(width * .75f, height * .32f), Offset(width * .52f, height * .32f), 700)
            }
            compose.onNodeWithContentDescription("分割").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(3, latest.clips.size); assertEquals(6000L, latest.durationMillis) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial.clips, latest.clips) }
            compose.onNodeWithContentDescription("音声 1").performClick()
            compose.onNodeWithTag("film-audio-volume").performSemanticsAction(SemanticsActions.SetProgress) { it(.3f) }
            compose.runOnIdle { assertEquals(.3f, latest.audio.single().volume, .02f) }
            compose.onNodeWithTag("film-audio-offset").performSemanticsAction(SemanticsActions.SetProgress) { it(1000f) }
            compose.runOnIdle { assertEquals(1000L, latest.audio.single().offsetMillis) }
            compose.onNodeWithText("この形式はプレビューできません").assertDoesNotExist()
            compose.onNodeWithContentDescription("再生").assertIsEnabled()
            pressBack()
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(0L, latest.audio.single().offsetMillis); assertEquals(.3f, latest.audio.single().volume, .02f) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(1000L, latest.audio.single().offsetMillis) }
            scenario.onActivity { it.window.decorView.requestLayout(); it.window.decorView.invalidate() }
            compose.waitForIdle()
            val bitmap = compose.onNodeWithTag("film-edit-workspace").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null), "film-project-glass-20261024.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        } finally { scenario.close(); source.delete() }
    }
    @Test fun playbackAdvancesToNextClipAtTrimmedEnd() {
        val (source, file) = FilmEditFixture.video(context)
        val first = FilmClip(file, FastEditSettings(end = .2f))
        val second = FilmClip(file, FastEditSettings(start = .5f, end = .7f))
        val initial = FilmProject(listOf(first, second))
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmProjectWorkspace(file, {}, initial) { latest = it }
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("再生").fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
            compose.mainClock.autoAdvance = false
            compose.onNodeWithContentDescription("再生").performClick()
            repeat(35) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(40) }
            compose.mainClock.autoAdvance = true
            compose.waitUntil(8000) { latest.selectedId == second.id }
            compose.runOnIdle { assertEquals(second.id, latest.selectedId) }
            compose.onNodeWithText("この形式はプレビューできません").assertDoesNotExist()
        } finally { compose.mainClock.autoAdvance = true; scenario.close(); source.delete() }
    }

    @Test fun stabilizationCanBeReviewedThroughTheFinalProjectPreview() {
        val (source, file) = FilmEditFixture.video(context)
        val originalBytes = source.readBytes()
        val initial = FilmProject(listOf(FilmClip(file, FastEditSettings(videoStabilization = true))))
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmProjectWorkspace(file, {}, initial)
            } } }
            compose.onNodeWithContentDescription("編集結果を確認").assertIsEnabled().performClick()
            compose.waitUntil(30_000) {
                compose.onAllNodesWithText("Videodesk", substring = false).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription("Videodesk").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("編集へ戻る", substring = false).assertIsDisplayed()
            compose.onNodeWithText("Videodesk", substring = false).assertIsDisplayed()
            compose.onNodeWithTag("film-final-preview-video").assertIsDisplayed()
            compose.onNodeWithText("この形式は端末で再生できません。書き出し後のMP4で確認してください").assertDoesNotExist()
            assertArrayEquals("最終結果プレビューで元動画を変更しない", originalBytes, source.readBytes())
        } finally { scenario.close(); source.delete() }
    }
}
