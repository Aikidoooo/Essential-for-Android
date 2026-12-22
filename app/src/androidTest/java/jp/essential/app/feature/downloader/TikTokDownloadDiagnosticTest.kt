package jp.essential.app.feature.downloader

import android.content.ContentUris
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 明示指定時だけ公開URLを使い、yt-dlp更新後の実保存を確認する。 */
class TikTokDownloadDiagnosticTest {
    private fun assertSavedVideoIsH264(context: Context, displayName: String) {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.IS_PENDING),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(displayName),
            null,
        )!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.getLong(1) > 0)
            assertEquals(0, cursor.getInt(2))
            val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                val videoMimes = (0 until extractor.trackCount)
                    .mapNotNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.lowercase() }
                    .filter { it.startsWith("video/") }
                assertTrue(videoMimes.isNotEmpty())
                assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC, videoMimes.first())
            } finally {
                extractor.release()
            }
        }
    }

    @Test fun downloadAfterStableUpdate() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("verify_tiktok") == "true")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val update = YtDlpUpdateManager(context).updateStable().getOrThrow()
        println("yt-dlp: ${update.previousVersion} -> ${update.currentVersion}")
        var state: DownloadState = DownloadState.Idle
        val names = YtDlpDownloadEngine(context).download(
            DownloaderSelection("https://lite.tiktok.com/t/ZSguu7ptE/", DownloadMediaType.Video),
        ) { state = it }.getOrThrow()
        assertTrue(state is DownloadState.Completed)
        assertTrue(names.isNotEmpty())
        names.forEach { assertSavedVideoIsH264(context, it) }
    }

    @Test fun standardTikTokUrlWithoutQueryDownloadsWithoutWatermark() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("verify_tiktok") == "true")
        val context = ApplicationProvider.getApplicationContext<Context>()
        var state: DownloadState = DownloadState.Idle
        val names = YtDlpDownloadEngine(context).download(
            DownloaderSelection("https://www.tiktok.com/@do.piano0/video/7699090430746545428", DownloadMediaType.Video),
        ) { state = it }.getOrThrow()
        assertTrue(state is DownloadState.Completed)
        assertTrue(names.isNotEmpty())
        names.forEach { assertSavedVideoIsH264(context, it) }
    }

    @Test fun customTikTokUrlDownloadsAsH264() = runBlocking {
        val url = InstrumentationRegistry.getArguments().getString("tiktok_url").orEmpty()
        assumeTrue(TikTokRequestPolicy.isTikTokUrl(url))
        val context = ApplicationProvider.getApplicationContext<Context>()
        var state: DownloadState = DownloadState.Idle
        val names = YtDlpDownloadEngine(context).download(
            DownloaderSelection(url, DownloadMediaType.Video),
        ) { state = it }.getOrThrow()
        assertTrue(state is DownloadState.Completed)
        assertTrue(names.isNotEmpty())
        names.forEach {
            println("SAVED_TIKTOK: $it")
            assertSavedVideoIsH264(context, it)
        }
    }
}
