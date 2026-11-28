package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

class FilmVignetteGrainIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun flatVideo(): Pair<File, ReferencedFile> {
        val file = File(context.cacheDir, "film-effects-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=0x808080:s=160x90:r=24", "-t", "1",
            "-c:v", "mpeg4", "-q:v", "1", "-pix_fmt", "yuv420p", "-y", file.absolutePath))
        return file to ReferencedFile(Uri.fromFile(file), file.name, "video/mp4", ReferencedMediaType.Video,
            file.length(), 1000, 24f, 160, 90)
    }

    private fun frame(file: File): Bitmap = withMetadataRetriever { retriever ->
        retriever.setDataSource(file.absolutePath)
        retriever.getFrameAtTime(400_000, MediaMetadataRetriever.OPTION_CLOSEST) ?: error("フレームを取得できませんでした")
    }

    private fun luma(pixel: Int) = .299 * Color.red(pixel) + .587 * Color.green(pixel) + .114 * Color.blue(pixel)

    private fun analyze(bitmap: Bitmap): Triple<Double, Double, Double> {
        try {
            val center = luma(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2))
            val corners = listOf(6 to 6, bitmap.width - 7 to 6, 6 to bitmap.height - 7, bitmap.width - 7 to bitmap.height - 7)
                .map { (x, y) -> luma(bitmap.getPixel(x, y)) }.average()
            val patch = mutableListOf<Double>()
            for (y in bitmap.height / 2 - 10..bitmap.height / 2 + 10) for (x in bitmap.width / 2 - 10..bitmap.width / 2 + 10) {
                patch += luma(bitmap.getPixel(x, y))
            }
            val mean = patch.average()
            val deviation = sqrt(patch.sumOf { (it - mean) * (it - mean) } / patch.size)
            return Triple(center, corners, deviation)
        } finally { bitmap.recycle() }
    }

    @Test fun exportAppliesVignetteAndGrainWithoutChangingTheSource() = runBlocking<Unit> {
        val (source, media) = flatVideo()
        val outputs = mutableListOf<File>()
        try {
            val original = source.readBytes()
            val plain = FastEditEngine(context).render(media, FastEditSettings(volume = 0f)).also(outputs::add)
            val vignetted = FastEditEngine(context).render(media, FastEditSettings(volume = 0f, vignette = 1f)).also(outputs::add)
            val grained = FastEditEngine(context).render(media, FastEditSettings(volume = 0f, grain = 1f)).also(outputs::add)
            val (plainCenter, plainCorners, plainDeviation) = analyze(frame(plain))
            val (vignetteCenter, vignetteCorners, _) = analyze(frame(vignetted))
            val (_, _, grainDeviation) = analyze(frame(grained))
            assertTrue("周辺光量で中心まで暗くなっています: $plainCenter -> $vignetteCenter", vignetteCenter > plainCenter - 12)
            assertTrue("周辺光量で四隅が暗くなっていません: $plainCorners -> $vignetteCorners", vignetteCorners < plainCorners - 30)
            assertTrue("粒子が平坦面に付いていません: $plainDeviation / $grainDeviation", grainDeviation > plainDeviation + 2.0)
            FfmpegRunner.execute(context, listOf("-v", "error", "-i", grained.absolutePath, "-f", "null", "-"))
            assertArrayEquals("元素材を書き換えない", original, source.readBytes())
        } finally {
            outputs.forEach(File::delete)
            source.delete()
        }
    }

    @Test fun effectsSurviveProjectReloadAndRejectOutOfRangeValues() {
        val (source, media) = flatVideo()
        var saved: EditorProjectEntry? = null
        try {
            assertThrows(IllegalArgumentException::class.java) { FastEditSettings(vignette = -.1f) }
            assertThrows(IllegalArgumentException::class.java) { FastEditSettings(grain = 1.1f) }
            val project = FilmProject(listOf(FilmClip(media, FastEditSettings(volume = 0f, vignette = .8f, grain = .4f))))
            runBlocking {
                saved = EditorProjectStore(context).saveFilm(project)
                val restored = EditorProjectStore(context).load(saved!!.id).film!!
                assertEquals(.8f, restored.selected.settings.vignette, 0f)
                assertEquals(.4f, restored.selected.settings.grain, 0f)
            }
        } finally {
            source.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun previewVignetteFollowsTheExportedFrameWithinTheDocumentedTolerance() = runBlocking<Unit> {
        val (source, media) = flatVideo()
        val settings = FastEditSettings(volume = 0f, vignette = 1f)
        val output = FastEditEngine(context).render(media, settings)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmEditWorkspace(media, settings, false, null, {}, {}, {}, {}, {},
                    timelineAssets = FilmTimelineAssets(), requestedPosition = 400L)
            } } }
            compose.waitUntil(10_000) {
                runCatching { compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription) == "映像を表示中" }.getOrDefault(false)
            }
            val expected = frame(output)
            try {
                val bounds = compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().boundsInWindow
                val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                try {
                    fun previewLuma(x: Float, y: Float) = luma(shot.getPixel((bounds.left + bounds.width * x).toInt(), (bounds.top + bounds.height * y).toInt()))
                    val expectedCenter = luma(expected.getPixel(expected.width / 2, expected.height / 2))
                    val expectedCorner = listOf(6 to 6, expected.width - 7 to 6, 6 to expected.height - 7, expected.width - 7 to expected.height - 7)
                        .map { (x, y) -> luma(expected.getPixel(x, y)) }.average()
                    val actualCenter = previewLuma(.5f, .5f)
                    val actualCorner = listOf(.03f to .03f, .97f to .03f, .03f to .97f, .97f to .97f).map { (x, y) -> previewLuma(x, y) }.average()
                    android.util.Log.i("FilmEffects", "vignette preview center=$actualCenter/$expectedCenter corner=$actualCorner/$expectedCorner")
                    assertTrue("プレビューでも中心が四隅より明るい必要があります", actualCenter > actualCorner + 20)
                    assertTrue("中心のプレビュー差が許容25を超えました: $actualCenter/$expectedCenter", abs(actualCenter - expectedCenter) <= 25)
                    assertTrue("四隅のプレビュー差が許容35を超えました: $actualCorner/$expectedCorner", abs(actualCorner - expectedCorner) <= 35)
                } finally { shot.recycle() }
            } finally { expected.recycle() }
            FfmpegRunner.execute(context, listOf("-v", "error", "-i", output.absolutePath, "-f", "null", "-"))
        } finally {
            scenario.close()
            source.delete()
            output.delete()
        }
    }
}
