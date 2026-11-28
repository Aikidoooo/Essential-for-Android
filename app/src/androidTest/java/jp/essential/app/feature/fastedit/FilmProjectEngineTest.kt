package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

class FilmProjectEngineTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    @Test fun sequenceOrderAspectSilenceAndOffsetAudioReachFinalMp4() = runBlocking {
        val sources = mutableListOf<File>()
        var output: File? = null
        try {
            fun video(color: String, size: String, width: Int, height: Int): ReferencedFile {
                val file = File(context.cacheDir, "project-$color-${System.nanoTime()}.mp4").also { sources += it }
                FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=$color:s=$size:r=30", "-t", "1", "-c:v", "mpeg4", "-y", file.absolutePath))
                return ReferencedFile(Uri.fromFile(file), file.name, "video/mp4", ReferencedMediaType.Video, file.length(), 1000, 30f, width, height)
            }
            val red = video("red", "320x180", 320, 180)
            val blue = video("blue", "180x320", 180, 320)
            val audioFile = File(context.cacheDir, "project-audio-${System.nanoTime()}.wav").also { sources += it }
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "sine=frequency=880:sample_rate=48000", "-t", "2", "-y", audioFile.absolutePath))
            val audio = ReferencedFile(Uri.fromFile(audioFile), audioFile.name, "audio/wav", ReferencedMediaType.Audio, audioFile.length(), 2000)
            val sizes = sources.map { it.length() }
            val project = FilmProject(listOf(FilmClip(blue), FilmClip(red)), listOf(FilmAudioTrack(audio, offsetMillis = 600, volume = .5f)))
            output = FilmProjectEngine(context).render(project)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() in 1950..2100)
                assertEquals("180", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
                assertEquals("320", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
                val first = retriever.getFrameAtTime(200000, MediaMetadataRetriever.OPTION_CLOSEST)!!
                val last = retriever.getFrameAtTime(1500000, MediaMetadataRetriever.OPTION_CLOSEST)!!
                val early = first.getPixel(first.width / 2, first.height / 2)
                val late = last.getPixel(last.width / 2, last.height / 2)
                assertTrue(Color.blue(early) > Color.red(early) + 100)
                assertTrue(Color.red(late) > Color.blue(late) + 100)
                first.recycle(); last.recycle()
            }
            val pcm = File(context.cacheDir, "project-pcm-${System.nanoTime()}.raw").also { sources += it }
            FfmpegRunner.execute(context, listOf("-i", output.absolutePath, "-vn", "-ac", "1", "-ar", "48000", "-f", "s16le", "-y", pcm.absolutePath))
            val bytes = pcm.readBytes()
            fun rms(from: Int, to: Int): Double {
                var power = 0.0
                for (i in from until to) {
                    val sample = ((bytes[i * 2].toInt() and 255) or (bytes[i * 2 + 1].toInt() shl 8)).toShort().toDouble()
                    power += sample * sample
                }
                return sqrt(power / (to - from))
            }
            assertTrue("開始位置より前は無音", rms(4800, 19200) < 5)
            assertTrue("追加音声を混合する", rms(43200, 57600) > 400)
            FfmpegRunner.execute(context, listOf("-i", output.absolutePath, "-f", "null", "-"))
            assertEquals(sizes, sources.take(3).map { it.length() })
            assertTrue(context.cacheDir.listFiles()!!.none { it.name.startsWith("film-project-") })
        } finally { output?.delete(); sources.forEach { it.delete() } }
    }
    @Test fun splitReorderDeleteAndIndependentAudioPreserveSourceWindows() {
        val (source, file) = FilmEditFixture.video(context)
        try {
            val original = FilmProject(listOf(FilmClip(file)), listOf(FilmAudioTrack(file.copy(type = ReferencedMediaType.Audio), 500)))
            assertSame(original, original.split(20))
            assertEquals(2,original.split(50).clips.size)
            val split = original.split(1200)
            assertEquals(2, split.clips.size)
            assertEquals(original.durationMillis, split.durationMillis)
            assertEquals(.4f, split.selected.settings.start, .00001f)
            val moved = split.move(split.selectedId, 0)
            assertEquals(split.selectedId, moved.clips.first().id)
            assertEquals(original.audio, moved.audio)
            val deleted = moved.removeSelected()
            assertEquals(1, deleted.clips.size)
            assertEquals(1200L, deleted.durationMillis)
            assertSame(deleted, deleted.removeSelected())
            assertEquals(original.audio, deleted.audio)
        } finally { source.delete() }
    }

    @Test fun deletingMainClipRemovesItsOverlayAndRipplesLaterLinkedOverlays() {
        val (source, file) = FilmEditFixture.video(context)
        try {
            val first = FilmClip(file)
            val second = FilmClip(file)
            val third = FilmClip(file)
            val removedOverlay = FilmVisualLayer(
                file.copy(type = ReferencedMediaType.Image), offsetMillis = 500, linkedMainClipId = first.id)
            val laterOverlay = FilmVisualLayer(
                file.copy(type = ReferencedMediaType.Image), offsetMillis = 6_500, linkedMainClipId = third.id)
            val initial = FilmProject(
                clips = listOf(first, second, third),
                selectedId = first.id,
                visuals = listOf(removedOverlay, laterOverlay))

            val deleted = initial.removeSelected().followLinkedVisualsFrom(initial)

            assertEquals(listOf(second.id, third.id), deleted.clips.map { it.id })
            assertEquals(first.durationMillis, initial.durationMillis - deleted.durationMillis)
            assertEquals(3_500L, deleted.visuals.single().offsetMillis)
            assertEquals(third.id, deleted.visuals.single().linkedMainClipId)
            assertEquals(laterOverlay.id, deleted.visuals.single().id)
        } finally { source.delete() }
    }
}
