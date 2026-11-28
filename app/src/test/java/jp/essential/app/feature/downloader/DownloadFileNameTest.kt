package jp.essential.app.feature.downloader

import org.junit.Assert.*
import org.junit.Test

class DownloadFileNameTest {
    @Test fun leadingDotsNeverCreateHiddenMedia() {
        assertEquals("_piano_trending-7699090430746545428.mp4", DownloadFileName.sanitize("..._piano_trending-7699090430746545428.mp4"))
        assertEquals("clip.mp4", DownloadFileName.sanitize("  ... clip.mp4  "))
        assertEquals("", DownloadFileName.sanitize(" ... "))
        assertEquals("clip.mp4", DownloadFileName.sanitize(" . . clip.mp4"))
    }
    @Test fun japaneseTitleAndExtensionArePreserved() {
        assertEquals("Essential_日本語の動画.mp4", DownloadFileName.sanitize("Essential_日本語の動画.mp4"))
        val longName = DownloadFileName.sanitize("Essential_" + "題名".repeat(100) + ".mp4")
        assertTrue(longName.endsWith(".mp4"))
        assertTrue(longName.toByteArray(Charsets.UTF_8).size <= 220)
    }
    @Test fun normalNamesAndExtensionsArePreserved() {
        assertEquals("Essential-video_1.mp4", DownloadFileName.sanitize("Essential-video_1.mp4"))
        assertFalse(DownloadFileName.sanitize("../clip.mp4").contains('/'))
    }
}
