package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmSequenceUpgradeTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun speedDuplicationGlobalSeekAndUndoRemainConnected() {
        val (source, file) = FilmEditFixture.video(context)
        val first = FilmClip(file)
        var latest = FilmProject(listOf(first))
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmProjectWorkspace(file, {}, latest) { latest = it }
            } } }
            compose.onNodeWithContentDescription("速度").performScrollTo().performClick()
            compose.onNodeWithTag("film-speed-slider").performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle { assertEquals(1500L, latest.durationMillis); assertEquals(2f, latest.selected.settings.speed) }
            compose.onNodeWithContentDescription("複製").performClick()
            compose.runOnIdle { assertEquals(2, latest.clips.size); assertEquals(3000L, latest.durationMillis); assertNotEquals(first.id, latest.selectedId) }
            compose.onNodeWithTag("film-project-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(500f) }
            compose.runOnIdle { assertEquals(first.id, latest.selectedId) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(1, latest.clips.size); assertEquals(1500L, latest.durationMillis) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(3000L, latest.durationMillis) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(1500L, latest.durationMillis) }
            compose.onNodeWithContentDescription("音声を分離").performScrollTo().performClick()
            compose.waitUntil(8000) { latest.audio.size == 1 }
            compose.runOnIdle {
                assertEquals(0f, latest.selected.settings.volume)
                assertEquals(2f, latest.audio.single().speed)
                assertEquals(0L, latest.audio.single().offsetMillis)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertTrue(latest.audio.isEmpty()); assertEquals(1f, latest.selected.settings.volume) }
            val bitmap = compose.onNodeWithTag("film-edit-workspace").captureToImage()
            val androidBitmap = bitmap.asAndroidBitmap()
            File(context.getExternalFilesDir(null), "film-sequence-20261025.png").outputStream().use {
                androidBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally { scenario.close(); source.delete() }
    }

    @Test fun speedChangesRealExportDurationAndPreservesSource() = runBlocking {
        val (source, file) = FilmEditFixture.video(context)
        val originalSize = source.length()
        try {
            for (speed in listOf(.5f, 2f)) {
                val project = FilmProject(listOf(FilmClip(file, FastEditSettings(start = .2f, end = .8f, speed = speed)))).extractSelectedAudio()
                val output = FilmProjectEngine(context).render(project)
                try {
                    withMetadataRetriever { retriever ->
                        retriever.setDataSource(output.absolutePath)
                        val actual = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                        assertTrue("速度=$speed、長さ=$actual", kotlin.math.abs(actual - project.durationMillis) < 150)
                        assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                    }
                    FfmpegRunner.execute(context, listOf("-i", output.absolutePath, "-f", "null", "-"))
                } finally { output.delete() }
            }
            assertEquals(originalSize, source.length())
        } finally { source.delete() }
    }
}
