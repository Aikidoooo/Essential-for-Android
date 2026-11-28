package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmSpeedCurveIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun source(): Pair<File, ReferencedFile> {
        val file = File(context.cacheDir, "film-speed-source-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context, listOf(
            "-f", "lavfi", "-i", "color=c=red:s=160x90:r=24:d=1",
            "-f", "lavfi", "-i", "color=c=blue:s=160x90:r=24:d=2",
            "-f", "lavfi", "-i", "sine=frequency=440:duration=3",
            "-filter_complex", "[0:v][1:v]concat=n=2:v=1:a=0[v]",
            "-map", "[v]", "-map", "2:a", "-t", "3",
            "-c:v", "mpeg4", "-c:a", "aac", "-pix_fmt", "yuv420p", "-y", file.absolutePath))
        return file to ReferencedFile(Uri.fromFile(file), file.name, "video/mp4", ReferencedMediaType.Video,
            file.length(), 3000, 24f, 160, 90)
    }

    private fun frame(output: File, millis: Long): Bitmap {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(output.absolutePath)
            return requireNotNull(retriever.getFrameAtTime(millis * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
        } finally { retriever.release() }
    }

    private fun isRed(bitmap: Bitmap): Boolean {
        val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        return (pixel shr 16 and 0xff) > 120 && (pixel shr 8 and 0xff) < 90 && (pixel and 0xff) < 90
    }

    private fun isBlue(bitmap: Bitmap): Boolean {
        val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        return (pixel and 0xff) > 120 && (pixel shr 16 and 0xff) < 90
    }

    @Test fun curveRetimesVideoAndKeepsAudioAtProjectDuration() = runBlocking<Unit> {
        val (source, video) = source()
        var output: File? = null
        try {
            val curve = listOf(FilmSpeedKeyframe(0, 2f), FilmSpeedKeyframe(1000, .5f))
            val project = FilmProject(listOf(FilmClip(video, FastEditSettings(speedKeyframes = curve))))
            assertEquals(4500L, project.selected.durationMillis)
            output = FilmProjectEngine(context).render(project)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(output.absolutePath)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("曲線の出力尺: $duration", duration in 4_300L..4_800L)
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            } finally { retriever.release() }
            val early = frame(output, 250)
            val middle = frame(output, 1_000)
            val late = frame(output, 3_500)
            try {
                assertTrue("2倍区間のフレームが赤でない", isRed(early))
                assertTrue("0.5倍区間のフレームが青でない", isBlue(middle))
                assertTrue("曲線末尾のフレームが青でない", isBlue(late))
            } finally { early.recycle(); middle.recycle(); late.recycle() }
        } finally {
            source.delete(); output?.delete()
        }
    }

    @Test fun projectSaveAndLoadKeepSpeedCurve() = runBlocking<Unit> {
        val (source, video) = source()
        var saved: EditorProjectEntry? = null
        try {
            val curve = listOf(FilmSpeedKeyframe(0, 2f), FilmSpeedKeyframe(1000, .5f))
            val project = FilmProject(listOf(FilmClip(video, FastEditSettings(speedKeyframes = curve))))
            saved = EditorProjectStore(context).saveFilm(project)
            val restored = requireNotNull(EditorProjectStore(context).load(saved.id).film)
            assertEquals(curve, restored.selected.settings.speedKeyframes)
            assertEquals(4500L, restored.selected.durationMillis)
        } finally {
            source.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun speedPanelAddsAndClearsTheCurve() {
        val (source, file) = FilmEditFixture.video(context)
        var settings by mutableStateOf(FastEditSettings())
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmEditWorkspace(file, settings, false, null, { settings = it }, {}, {}, {}, {})
            } } }
            compose.onNodeWithText("速度").performScrollTo().performClick()
            compose.onNodeWithTag("film-speed-curve-add").performClick()
            compose.onNodeWithTag("film-speed-curve").assertExists()
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle { assertEquals(3, settings.speedKeyframes.size) }

            compose.onNodeWithText("速度").performScrollTo().performClick()
            compose.onNodeWithTag("film-speed-curve-clear").performClick()
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            compose.runOnIdle { assertTrue(settings.speedKeyframes.isEmpty()) }
        } finally { scenario.close(); source.delete() }
    }
}
