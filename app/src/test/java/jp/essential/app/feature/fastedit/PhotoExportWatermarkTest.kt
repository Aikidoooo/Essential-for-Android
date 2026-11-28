package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoExportWatermarkTest {
    @Test fun placementContainsNineNormalizedAnchors() {
        assertEquals(9, PhotoWatermarkPlacement.entries.size)
        assertEquals(setOf(0f, .5f, 1f), PhotoWatermarkPlacement.entries.map { it.horizontal }.toSet())
        assertEquals(setOf(0f, .5f, 1f), PhotoWatermarkPlacement.entries.map { it.vertical }.toSet())
        assertTrue(PhotoWatermarkPlacement.entries.all { it.label.isNotBlank() })
    }

    @Test fun opacityBoundariesAndDefaultExportRemainValid() {
        assertEquals(0, PhotoExportWatermark("Essential", opacityPercent=0).opacityPercent)
        assertEquals(100, PhotoExportWatermark("Essential", opacityPercent=100).opacityPercent)
        assertFalse(PhotoExportOptions().watermark != null)
        assertInvalid { PhotoExportWatermark("Essential", opacityPercent=-1) }
        assertInvalid { PhotoExportWatermark("Essential", opacityPercent=101) }
        val defaults=PhotoExportWatermark("Essential")
        assertEquals(-1,defaults.colorArgb)
        assertEquals(6,defaults.sizePercent)
        assertFalse(defaults.bold);assertFalse(defaults.italic)
        assertEquals(0f,defaults.rotationDegrees,0f)
        assertTrue(defaults.shadow)
        assertEquals(0,defaults.offsetXPercent);assertEquals(0,defaults.offsetYPercent)
        assertInvalid { PhotoExportWatermark("Essential", sizePercent=0) }
        assertInvalid { PhotoExportWatermark("Essential", sizePercent=21) }
        assertInvalid { PhotoExportWatermark("Essential", rotationDegrees=Float.NaN) }
        assertInvalid { PhotoExportWatermark("Essential", rotationDegrees=46f) }
        assertInvalid { PhotoExportWatermark("Essential", offsetXPercent=51) }
        assertInvalid { PhotoExportWatermark("Essential", offsetYPercent=-51) }
    }

    @Test fun textMustBeNonblankPrintableAndBounded() {
        assertEquals(PhotoExportWatermark.MAX_TEXT_LENGTH,PhotoExportWatermark("x".repeat(PhotoExportWatermark.MAX_TEXT_LENGTH)).text.length)
        assertInvalid { PhotoExportWatermark(" ") }
        assertInvalid { PhotoExportWatermark("x".repeat(PhotoExportWatermark.MAX_TEXT_LENGTH+1)) }
        assertInvalid { PhotoExportWatermark("line\nbreak") }
    }

    private fun assertInvalid(block: () -> Unit) {
        try {
            block()
            throw AssertionError("範囲外の透かし設定を拒否する必要があります")
        } catch (_: IllegalArgumentException) {
            // 不正な設定値はモデル境界で拒否する。
        }
    }
}
