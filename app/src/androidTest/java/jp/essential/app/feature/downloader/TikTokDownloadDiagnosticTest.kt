package jp.essential.app.feature.downloader

import android.content.Context
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 明示指定時だけ公開URLを使い、yt-dlp更新後の実保存を確認する。 */
class TikTokDownloadDiagnosticTest {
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
        names.forEach { name ->
            val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.IS_PENDING), "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), null)!!.use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertTrue(cursor.getLong(0) > 0)
                assertEquals(0, cursor.getInt(1))
            }
        }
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
        names.forEach { name ->
            val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.IS_PENDING), "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), null)!!.use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertTrue(cursor.getLong(0) > 0)
                assertEquals(0, cursor.getInt(1))
            }
        }
    }
}
