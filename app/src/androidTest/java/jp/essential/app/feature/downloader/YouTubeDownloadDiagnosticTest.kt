package jp.essential.app.feature.downloader

import android.content.ContentUris
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * YouTube URL の実機ダウンロードと MediaStore 保存を検証する診断・結合テスト。
 * `-e youtube_url <URL>` を渡した場合のみ実通信を実行する。
 */
class YouTubeDownloadDiagnosticTest {
    @Test fun downloadsYouTubeVideoWhenUrlProvided() = runBlocking {
        val url = InstrumentationRegistry.getArguments().getString("youtube_url").orEmpty()
        assumeTrue(YouTubeRequestPolicy.isYouTubeUrl(url))
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 必要時は noBackupFilesDir/filesDir 内の更新済み yt-dlp を除去し、初期同梱状態からの自動復旧を検証する。
        if (InstrumentationRegistry.getArguments().getString("reset_ytdlp") == "1") {
            listOf(context.noBackupFilesDir, context.filesDir).forEach { root ->
                File(root, "youtubedl-android/packages/yt-dlp").deleteRecursively()
                File(root, "youtubedl-android/yt-dlp").deleteRecursively()
            }
        }

        val states = mutableListOf<DownloadState>()
        val result = YtDlpDownloadEngine(context).download(
            DownloaderSelection(url, DownloadMediaType.Video),
        ) { states += it }
        assertTrue(
            "YouTubeダウンロード成功すべき: states=$states err=${result.exceptionOrNull()?.message}",
            result.isSuccess,
        )
        assertFalse(states.filterIsInstance<DownloadState.Failed>().any { it.message.contains("Instagram") })

        val name = result.getOrThrow().single()
        val idCol = MediaStore.MediaColumns._ID
        val sizeCol = MediaStore.MediaColumns.SIZE
        val displayCol = MediaStore.MediaColumns.DISPLAY_NAME
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        context.contentResolver.query(
            collection,
            arrayOf(idCol, sizeCol),
            "$displayCol = ?",
            arrayOf(name),
            null,
        )!!.use { cursor ->
            assertTrue("MediaStore に保存された動画が見つかるべき", cursor.moveToFirst())
            assertTrue("ファイルサイズは 0 より大きいはず", cursor.getLong(1) > 0)
            val id = cursor.getLong(0)
            val savedUri = ContentUris.withAppendedId(collection, id)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, savedUri, null)
                val videoMimes = (0 until extractor.trackCount)
                    .mapNotNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.lowercase() }
                    .filter { it.startsWith("video/") }
                assertTrue("映像トラックが存在するはず: $videoMimes", videoMimes.isNotEmpty())
                assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC, videoMimes.first())
            } finally {
                extractor.release()
            }
            // テスト用に作成した動画が端末ライブラリに残らないよう後始末する（keep_file=1 の場合は残す）。
            if (InstrumentationRegistry.getArguments().getString("keep_file") != "1") {
                runCatching { context.contentResolver.delete(savedUri, null, null) }
            }
        }
        Unit
    }
}
