package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import jp.essential.app.feature.files.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class FastEditInstrumentedTest {
    @Test fun rendersImageVideoAndAudioWithoutChangingSources() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "fast-edit-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val engine = FastEditEngine(context)
            val image = File(directory, "source.png")
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=red:s=160x120", "-frames:v", "1", "-y", image.path))
            val original = image.readBytes()
            val output = engine.render(ReferencedFile(Uri.fromFile(image), image.name, "image/png", ReferencedMediaType.Image, image.length()), FastEditSettings(rotation = 1, brightness = .1f, saturation = .5f))
            try {
                val bitmap = BitmapFactory.decodeFile(output.path)
                assertEquals(120, bitmap.width); assertEquals(160, bitmap.height); bitmap.recycle()
                assertArrayEquals(original, image.readBytes())
            } finally { output.delete() }
            val video = File(directory, "source.mp4")
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "testsrc2=s=160x120:r=15", "-f", "lavfi", "-i", "sine=frequency=440", "-t", "2", "-c:v", "mpeg4", "-c:a", "aac", "-y", video.path))
            val reference = ReferencedFile(Uri.fromFile(video), video.name, "video/mp4", ReferencedMediaType.Video, video.length(), 2000)
            val edited = engine.render(reference, FastEditSettings(start = .25f, end = .75f, rotation = 1, volume = 0f))
            try { MediaMetadataRetriever().use {
                it.setDataSource(edited.path)
                assertEquals("120", it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
                assertEquals("160", it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
                assertNull(it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                assertTrue(it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() in 900..1200)
            } } finally { edited.delete() }
            val audio = engine.render(reference.copy(type = ReferencedMediaType.Audio), FastEditSettings(start = .25f, end = .75f, volume = .5f))
            try { MediaMetadataRetriever().use {
                it.setDataSource(audio.path)
                assertEquals("yes", it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                assertNull(it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
            } } finally { audio.delete() }
        } finally { directory.deleteRecursively() }
    }
}
