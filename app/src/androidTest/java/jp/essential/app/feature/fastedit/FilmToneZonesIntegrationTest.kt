package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FilmToneZonesIntegrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun grayVideo(): Pair<File, ReferencedFile> {
        val file = File(context.cacheDir, "film-tone-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=0x808080:s=160x90:r=24", "-t", "1",
            "-c:v", "mpeg4", "-q:v", "1", "-pix_fmt", "yuv420p", "-y", file.absolutePath))
        return file to ReferencedFile(Uri.fromFile(file), file.name, "video/mp4", ReferencedMediaType.Video,
            file.length(), 1000, 24f, 160, 90)
    }

    private fun centerLuma(file: File): Double = withMetadataRetriever { retriever ->
        retriever.setDataSource(file.absolutePath)
        val frame = retriever.getFrameAtTime(400_000, MediaMetadataRetriever.OPTION_CLOSEST)
            ?: error("フレームを取得できませんでした")
        try {
            val pixel = frame.getPixel(frame.width / 2, frame.height / 2)
            .299 * Color.red(pixel) + .587 * Color.green(pixel) + .114 * Color.blue(pixel)
        } finally { frame.recycle() }
    }

    @Test fun shadowsMidtonesAndHighlightsChangeRenderedPixels() = runBlocking<Unit> {
        val (source, media) = grayVideo()
        val outputs = mutableListOf<File>()
        try {
            val original = source.readBytes()
            val base = FastEditEngine(context).render(media, FastEditSettings(volume = 0f)).also(outputs::add)
            val baseLuma = centerLuma(base)
            val values = mutableMapOf<String, Double>()
            for ((name, settings) in listOf(
                "shadows" to FastEditSettings(volume = 0f, shadows = 1f),
                "midtones" to FastEditSettings(volume = 0f, midtones = 1f),
                "highlights" to FastEditSettings(volume = 0f, highlights = 1f)
            )) {
                val output = FastEditEngine(context).render(media, settings).also(outputs::add)
                values[name] = centerLuma(output) - baseLuma
            }
            values.forEach { (name, delta) ->
                assertTrue("${name}の+1で画素が明るくなっていません: $delta", delta > 2.0)
            }
            assertTrue("中間調の+1が最も強い必要があります: $values", values.getValue("midtones") > values.getValue("shadows"))
            assertTrue("中間調の+1が最も強い必要があります: $values", values.getValue("midtones") > values.getValue("highlights"))

            val dark = FastEditEngine(context).render(media, FastEditSettings(volume = 0f, shadows = -1f)).also(outputs::add)
            val darkMid = FastEditEngine(context).render(media, FastEditSettings(volume = 0f, midtones = -1f)).also(outputs::add)
            assertTrue("shadow -1で暗くなっていません", centerLuma(dark) < baseLuma - 2.0)
            assertTrue("midtone -1で暗くなっていません", centerLuma(darkMid) < baseLuma - 2.0)
            assertArrayEquals("元素材を書き換えない", original, source.readBytes())
        } finally {
            outputs.forEach(File::delete)
            source.delete()
        }
    }

    @Test fun toneZonesSurviveProjectReload() = runBlocking<Unit> {
        val (source, media) = grayVideo()
        var saved: EditorProjectEntry? = null
        try {
            val project = FilmProject(listOf(FilmClip(media, FastEditSettings(volume = 0f, shadows = .4f, midtones = -.3f, highlights = .6f))))
            saved = EditorProjectStore(context).saveFilm(project)
            val restored = EditorProjectStore(context).load(saved!!.id).film!!.selected.settings
            assertTrue(restored.shadows == .4f && restored.midtones == -.3f && restored.highlights == .6f)
        } finally {
            source.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
