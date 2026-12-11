package jp.essential.app.feature.downloader

import org.junit.Assert.*
import org.junit.Test

class VideoDownloadPolicyTest {
    @Test fun twitterPrefersDirectMp4AndUsesStrictVideoOnlyFallback() {
        val value = VideoDownloadPolicy.format(DownloaderSelection("https://x.com/user/status/123", DownloadMediaType.Video), true)
        assertTrue(value.startsWith("b[height<=?1080][fps<=?60][ext=mp4][protocol=https]/"))
        assertFalse(value.contains("bv*"))
        assertTrue(value.contains(",ba)"))
    }

    @Test fun otherSitesRetainSeparateHighQualityStreams() {
        val selection = DownloaderSelection("https://youtube.com/watch?v=test", DownloadMediaType.Video)
        assertTrue(VideoDownloadPolicy.format(selection, true).startsWith("(bv"))
        assertTrue(VideoDownloadPolicy.format(selection, false).contains("+ba"))
        assertFalse(VideoDownloadPolicy.isTwitter("https://x.com.example.org/status/1"))
    }

    @Test fun tiktokPrefersCombinedMp4BeforeSeparateStreamsAndExcludesWatermarks() {
        val selection = DownloaderSelection("https://www.tiktok.com/@user/video/1234567890", DownloadMediaType.Video)
        val value = VideoDownloadPolicy.format(selection, true)
        assertTrue(value.startsWith("b[height<=?1080][fps<=?60][ext=mp4][format_id!*=download][format_note!*=?watermark]/bv"))
        assertTrue(value.contains("bv[height<=?1080][fps<=?60][ext=mp4][format_id!*=download][format_note!*=?watermark],ba[format_id!*=download]"))
        assertFalse(value.startsWith("(bv"))
        val audio = VideoDownloadPolicy.audioFormat("https://lite.tiktok.com/t/ZSguu7ptE/")
        assertTrue(audio.contains("[format_id!*=download][format_note!*=?watermark]"))
    }

    @Test fun instagramPrefersCombinedMp4BeforeSeparateStreams() {
        val selection = DownloaderSelection("https://www.instagram.com/reel/ABC123/", DownloadMediaType.Video)
        val value = VideoDownloadPolicy.format(selection, true)
        assertTrue(value.startsWith("b[height<=?1080][fps<=?60][ext=mp4]/bv"))
        assertTrue(value.contains("bv[height<=?1080][fps<=?60][ext=mp4],ba"))
        assertFalse(value.startsWith("(bv"))
    }

    @Test fun formatSortPrioritizesH264Codec() {
        assertEquals("vcodec:h264", VideoDownloadPolicy.formatSort())
    }
}
