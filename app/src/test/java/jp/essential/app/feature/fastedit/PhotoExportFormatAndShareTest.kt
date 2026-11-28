package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PhotoExportFormatAndShareTest {
    @Test fun formatsExposeExtensionMimeAndLabel() {
        assertEquals("png", PhotoExportFormat.Png.extension)
        assertEquals("image/png", PhotoExportFormat.Png.mimeType)
        assertEquals("jpg", PhotoExportFormat.Jpeg.extension)
        assertEquals("image/jpeg", PhotoExportFormat.Jpeg.mimeType)
        assertEquals("tif", PhotoExportFormat.Tiff.extension)
        assertEquals("image/tiff", PhotoExportFormat.Tiff.mimeType)
        assertEquals("avif", PhotoExportFormat.Avif.extension)
        assertEquals("image/avif", PhotoExportFormat.Avif.mimeType)
        assertEquals(PhotoExportFormat.entries.size, PhotoExportFormat.entries.map { it.label }.toSet().size)
    }

    @Test fun longSidePresetsAndValidation() {
        assertEquals(4096, PhotoExportOptions().longSide)
        assertEquals(listOf(1024, 2048, 4096), PhotoExportOptions.LONG_SIDE_PRESETS)
        assertEquals(512, PhotoExportOptions(longSide = 512).longSide)
        assertEquals(4096, PhotoExportOptions(longSide = 4096).longSide)
        assertThrows(IllegalArgumentException::class.java) { PhotoExportOptions(longSide = 511) }
        assertThrows(IllegalArgumentException::class.java) { PhotoExportOptions(longSide = 4097) }
        assertThrows(IllegalArgumentException::class.java) { PhotoExportOptions(quality = 9) }
        assertThrows(IllegalArgumentException::class.java) { PhotoExportOptions(quality = 101) }
        assertEquals(20, PhotoExportOptions().avifCrf)
        assertEquals(60, PhotoExportOptions(quality = 10).avifCrf)
        assertEquals(15, PhotoExportOptions(quality = 100).avifCrf)
    }

    @Test fun shareTargetFollowsFormatAndAnimation() {
        assertEquals(PhotoShareTarget("image/png", "PhotoEdit"), photoShareTarget(PhotoExportFormat.Png, false))
        assertEquals(PhotoShareTarget("image/jpeg", "PhotoEdit"), photoShareTarget(PhotoExportFormat.Jpeg, false))
        assertEquals(PhotoShareTarget("image/tiff", "PhotoEdit"), photoShareTarget(PhotoExportFormat.Tiff, false))
        assertEquals(PhotoShareTarget("video/mp4", "PhotoReplay"), photoShareTarget(PhotoExportFormat.Png, true))
    }
}
