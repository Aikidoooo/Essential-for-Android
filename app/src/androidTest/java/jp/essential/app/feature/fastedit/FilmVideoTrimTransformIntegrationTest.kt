package jp.essential.app.feature.fastedit

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FilmVideoTrimTransformIntegrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun trimRotateMirrorAndFlipChangeOnlyTheOutput() = runBlocking<Unit> {
        val source = File(context.cacheDir, "lightroom-video-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=0x3060a0:s=160x90:r=24", "-t", "3",
            "-c:v", "mpeg4", "-q:v", "1", "-pix_fmt", "yuv420p", "-y", source.absolutePath))
        val original = source.readBytes()
        val media = ReferencedFile(Uri.fromFile(source), source.name, "video/mp4", ReferencedMediaType.Video,
            source.length(), 3000, 24f, 160, 90)
        var output: File? = null
        try {
            output = FastEditEngine(context).render(media,
                FastEditSettings(start = .2f, end = .7f, rotation = 1, mirror = true, flip = true, volume = 0f))
            val metadata = withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                Triple(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                )
            }
            assertEquals(90, metadata.first)
            assertEquals(160, metadata.second)
            assertTrue("トリム後の尺が想定外です: ${metadata.third}", metadata.third in 1_300..1_700)
            assertArrayEquals("元素材を書き換えない", original, source.readBytes())
        } finally {
            output?.delete()
            source.delete()
        }
    }
}
