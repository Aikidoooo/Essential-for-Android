package jp.essential.app.feature.downloader

import android.content.Context
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class InstagramDownloadDiagnosticTest {
    @Test fun savesPublicReel() = runBlocking {
        val url = InstrumentationRegistry.getArguments().getString("instagram_url").orEmpty()
        assumeTrue(InstagramRequestPolicy.isInstagramUrl(url))
        val context = ApplicationProvider.getApplicationContext<Context>()
        var state: DownloadState = DownloadState.Idle
        val names = YtDlpDownloadEngine(context).download(
            DownloaderSelection(url, DownloadMediaType.Video),
        ) { state = it }.getOrThrow()
        assertTrue(state is DownloadState.Completed)
        val name = names.single()
        assertTrue(name.endsWith(".mp4"))
        val size = MediaStore.MediaColumns.SIZE
        val displayName = MediaStore.MediaColumns.DISPLAY_NAME
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(size),
            "$displayName = ?",
            arrayOf(name),
            null,
        )!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.getLong(0) > 0)
        }
    }
}
