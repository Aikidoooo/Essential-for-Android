package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Videodesk 独自拡張（空クリップ保存復元／実動画書き出し・開始／終了境界トランジション）の実端末結合テスト。
 */
@RunWith(AndroidJUnit4::class)
class VideodeskParityIntegrationTest {

    @Test
    fun blankClipPersistsRestoresAndRendersColoredFrames() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EditorProjectStore(context)
        val engine = FilmProjectEngine(context)
        val blankClip = createFilmBlankClip(
            durationMs = 1500L,
            colorHex = "#1E64FF",
            ratio = FilmCanvasRatio.Landscape,
        )
        val project = FilmProject(
            clips = listOf(blankClip),
            selectedId = blankClip.id,
            exportSettings = FilmExportSettings(canvasRatio = FilmCanvasRatio.Landscape),
        )
        var entryId: String? = null
        var rendered: File? = null
        try {
            val saved = store.saveFilm(project)
            entryId = saved.id
            val restored = requireNotNull(store.load(saved.id).film)
            assertEquals(1, restored.clips.size)
            val restoredClip = restored.clips.single()
            assertEquals(FILM_BLANK_CLIP_MIME_TYPE, restoredClip.file.mimeType)
            assertTrue(restoredClip.file.uri.toString().contains("1E64FF"))

            rendered = engine.render(restored)
            assertTrue(rendered.exists() && rendered.length() > 0L)
            val midFrame = readVideoFrame(rendered, 750_000L)
            try {
                val pixel = midFrame.getPixel(midFrame.width / 2, midFrame.height / 2)
                assertTrue(
                    "空クリップの青色が動画フレームへ書き出されること: r=${Color.red(pixel)} g=${Color.green(pixel)} b=${Color.blue(pixel)}",
                    Color.blue(pixel) > Color.red(pixel) + 120,
                )
            } finally {
                midFrame.recycle()
            }
        } finally {
            rendered?.delete()
            entryId?.let { File(context.filesDir, "fast-edit-projects/$it").deleteRecursively() }
        }
    }

    @Test
    fun introAndOutroTransitionsAffectExportedBoundaryFrames() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (source, media) = FilmEditFixture.video(context)
        val engine = FilmProjectEngine(context)
        val clip = FilmClip(
            file = media,
            settings = FastEditSettings(end = 1f, brightness = -0.35f),
        )
        val project = FilmProject(
            clips = listOf(clip),
            selectedId = clip.id,
            introTransition = FilmTransition.FlashWhite,
            introTransitionSec = 0.6f,
            outroTransition = FilmTransition.Dissolve,
            outroTransitionSec = 0.6f,
        )
        var output: File? = null
        try {
            output = engine.render(project)
            assertTrue(output.exists() && output.length() > 0L)
            val startFrame = readVideoFrame(output, 20_000L)
            val midFrame = readVideoFrame(output, 1_000_000L)
            val endFrame = readVideoFrame(output, (project.durationMillis - 40L) * 1000L)
            try {
                val startLuma = centerLuma(startFrame)
                val midLuma = centerLuma(midFrame)
                val endLuma = centerLuma(endFrame)
                assertTrue(
                    "開始ホワイトフラッシュが中間フレームより十分明るいこと (start=$startLuma, mid=$midLuma)",
                    startLuma > midLuma + 40.0,
                )
                assertTrue(
                    "終了ディゾルブが中間フレームより暗いこと (mid=$midLuma, end=$endLuma)",
                    endLuma < midLuma - 15.0,
                )
            } finally {
                startFrame.recycle()
                midFrame.recycle()
                endFrame.recycle()
            }
        } finally {
            output?.delete()
            source.delete()
        }
    }

    @Test
    fun videoColorMixerSavesRestoresAndRendersPixels() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EditorProjectStore(context)
        val engine = FilmProjectEngine(context)
        val mixer = PhotoColorMixer(
            bands = List(8) { index ->
                if (index == 0) PhotoColorBand(hue = 1f, saturation = 0.5f, luminance = 0.2f) else PhotoColorBand()
            },
        )
        val clip = createFilmBlankClip(
            durationMs = 1200L,
            colorHex = "#FF2020",
            ratio = FilmCanvasRatio.Landscape,
        ).copy(
            settings = FastEditSettings(end = 1f, mixer = mixer),
        )
        val project = FilmProject(
            clips = listOf(clip),
            selectedId = clip.id,
            exportSettings = FilmExportSettings(canvasRatio = FilmCanvasRatio.Landscape),
        )
        var entryId: String? = null
        var rendered: File? = null
        try {
            val saved = store.saveFilm(project)
            entryId = saved.id
            val restored = requireNotNull(store.load(saved.id).film)
            val restoredBand = restored.clips.single().settings.mixer.bands[0]
            assertEquals(1f, restoredBand.hue, 0.001f)
            assertEquals(0.5f, restoredBand.saturation, 0.001f)
            assertEquals(0.2f, restoredBand.luminance, 0.001f)

            rendered = engine.render(restored)
            assertTrue(rendered.exists() && rendered.length() > 0L)
            val frame = readVideoFrame(rendered, 600_000L)
            try {
                val pixel = frame.getPixel(frame.width / 2, frame.height / 2)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                assertTrue(
                    "動画カラーミックスの赤色相回転でG/B成分が増加すること: r=$r g=$g b=$b",
                    g > 80 || b > 80 || r < 200,
                )
            } finally {
                frame.recycle()
            }
        } finally {
            rendered?.delete()
            entryId?.let { File(context.filesDir, "fast-edit-projects/$it").deleteRecursively() }
        }
    }

    private fun readVideoFrame(video: File, timeUs: Long): Bitmap {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(video.absolutePath)
            val frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            assertNotNull("動画フレームを取得できること ($timeUs us)", frame)
            return frame!!
        } finally {
            retriever.release()
        }
    }

    private fun centerLuma(bmp: Bitmap): Double {
        var total = 0.0
        var count = 0
        val y0 = bmp.height / 3
        val y1 = bmp.height * 2 / 3
        val x0 = bmp.width / 3
        val x1 = bmp.width * 2 / 3
        for (y in y0 until y1 step 4) {
            for (x in x0 until x1 step 4) {
                val c = bmp.getPixel(x, y)
                total += 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
                count++
            }
        }
        return total / count.coerceAtLeast(1)
    }
}
