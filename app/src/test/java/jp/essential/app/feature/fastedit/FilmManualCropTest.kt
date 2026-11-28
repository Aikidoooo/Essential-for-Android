package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmManualCropTest {
    @Test fun effectShortSideUsesRotationCropAndEvenDimensions() {
        val crop = FilmManualCrop(right = .5f, bottom = .75f)
        assertEquals(360, filmEffectShortSide(1920, 720, 1, crop))
        assertEquals(540, filmEffectShortSide(1920, 720, 0, crop))
        assertEquals(48, filmEffectShortSide(65, 49, 0, FilmManualCrop()))
        assertEquals(720, filmEffectShortSide(0, 0, 0, crop))
    }

    @Test fun previewEdgesFollowExportPixelRounding() {
        val crop = FilmManualCrop(.125f, .25f, .875f, 1f)
        assertEquals(listOf(134f / 1080, 480f / 1920, 944f / 1080, 1f), crop.previewEdges(1080, 1920))
        assertEquals(listOf(.125f, .25f, .875f, 1f), crop.previewEdges(0, 0))
    }

    @Test fun fullFrameAddsNoCropFilter() {
        assertNull(filmManualCropFilter(FilmManualCrop()))
        assertEquals(FilmManualCrop(), FastEditSettings().manualCrop)
    }

    @Test fun cropRoundsToEvenPixelsAndKeepsEvenOffsets() {
        val crop = FilmManualCrop(.125f, .25f, .875f, 1f)
        assertEquals(
            "crop=w='max(2,2*trunc(iw*0.75/2))':h='max(2,2*trunc(ih*0.75/2))':" +
                "x='min(iw-ow,2*trunc(iw*0.125/2))':y='min(ih-oh,2*trunc(ih*0.25/2))'",
            filmManualCropFilter(crop),
        )
        // 1080x1920の入力では810x1440、左上は134,480へ偶数丸めされる。
        assertEquals(810, croppedEven(1080, .75f))
        assertEquals(1440, croppedEven(1920, .75f))
        assertEquals(134, croppedEven(1080, .125f))
        assertEquals(480, croppedEven(1920, .25f))
    }

    @Test fun minimumCropKeepsAtLeastTwoPixels() {
        val filter = filmManualCropFilter(FilmManualCrop(.45f, .45f, .5f, .5f))
        assertTrue(filter!!.contains("w='max(2,2*trunc(iw*0.05/2))'"))
        assertTrue(filter.contains("h='max(2,2*trunc(ih*0.05/2))'"))
        // 2px幅の素材でも負の座標を出さず、最低2pxを確保する。
        assertEquals(2, croppedEven(2, .05f))
    }

    @Test fun minimumCropAtFrameEdgesKeepsAcceptedBoundsDuringZoomAndPan() {
        val edge = .95f + 0.0000005f
        val crop = FilmManualCrop(left = edge, top = edge, zoom = 4f, panX = 1f, panY = -1f)
        val normalized = crop.normalized()
        assertEquals(edge, normalized.left, 0f)
        assertEquals(edge, normalized.top, 0f)
        assertEquals(1f, normalized.right, 0f)
        assertEquals(1f, normalized.bottom, 0f)
        assertEquals(listOf(edge, edge, 1f, 1f), crop.previewEdges(0, 0))
        assertTrue(filmManualCropFilter(crop)!!.startsWith("crop="))
    }

    @Test fun cropRejectsOutOfRangeInvertedAndTooNarrowRegions() {
        val invalid = listOf<() -> FilmManualCrop>(
            { FilmManualCrop(right = 1.2f) },
            { FilmManualCrop(left = -.1f) },
            { FilmManualCrop(top = .8f, bottom = .7f) },
            { FilmManualCrop(left = .9f, right = .94f) },
            { FilmManualCrop(left = Float.NaN) },
            { FilmManualCrop(bottom = Float.POSITIVE_INFINITY) },
        )
        for (build in invalid) {
            assertThrows(IllegalArgumentException::class.java) { build() }
        }
    }

    /** FFmpegの`max(2,2*trunc(size*ratio/2))`と同じ偶数丸め。 */
    private fun croppedEven(size: Int, ratio: Float): Int =
        maxOf(2, 2 * kotlin.math.truncate(size * ratio / 2f).toInt())
}
