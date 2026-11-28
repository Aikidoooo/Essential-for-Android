package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoExportOptionsTest {
    @Test fun pngRemainsTheDefaultAndJpegMapsToImageMime() {
        assertEquals(PhotoExportFormat.Png, PhotoExportOptions().format)
        assertEquals("png", PhotoExportOptions().format.extension)
        assertEquals("image/png", PhotoExportOptions().format.mimeType)
        assertEquals("jpg", PhotoExportFormat.Jpeg.extension)
        assertEquals("image/jpeg", PhotoExportFormat.Jpeg.mimeType)
    }

    @Test fun qualityIncludesBothHelpBoundariesAndRejectsValuesOutsideThem() {
        assertTrue(PhotoExportOptions(quality = 10).quality in PhotoExportOptions.QUALITY_RANGE)
        assertTrue(PhotoExportOptions(quality = 100).quality in PhotoExportOptions.QUALITY_RANGE)
        assertFalse(9 in PhotoExportOptions.QUALITY_RANGE)
        assertFalse(101 in PhotoExportOptions.QUALITY_RANGE)
        try {
            PhotoExportOptions(quality = 9)
            throw AssertionError("品質9は拒否される必要があります")
        } catch (_: IllegalArgumentException) {
            // 許容範囲外の値を拒否する。
        }
    }
}
