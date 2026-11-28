package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmScaleTest {
    @Test fun fitKeepsTheWholeFrameAndPadsWithBlack() {
        assertEquals("scale=160:90:force_original_aspect_ratio=decrease,pad=160:90:(ow-iw)/2:(oh-ih)/2",
            filmScaleFilter(160, 90, FilmScaleMode.Fit))
        assertThrows(IllegalArgumentException::class.java) { filmScaleFilter(0, 90, FilmScaleMode.Fit) }
    }

    @Test fun fillCoversTheCanvasAndCropsTheOverflow() {
        assertEquals("scale=160:90:force_original_aspect_ratio=increase,crop=160:90",
            filmScaleFilter(160, 90, FilmScaleMode.Fill))
    }

    @Test fun previewFrameContainOrCoverTheCanvas() {
        val fit = filmScalePreviewFrame(160f, 90f, 9f / 16f, FilmScaleMode.Fit)
        assertEquals(50.625f, fit.width, .001f)
        assertEquals(90f, fit.height, .001f)
        val fill = filmScalePreviewFrame(160f, 90f, 9f / 16f, FilmScaleMode.Fill)
        assertEquals(160f, fill.width, .001f)
        assertEquals(160f * 16f / 9f, fill.height, .01f)
        assertTrue(fill.width > fit.width && fill.height > fit.height)
        val same = filmScalePreviewFrame(160f, 90f, 16f / 9f, FilmScaleMode.Fill)
        assertEquals(160f, same.width, .001f)
        assertEquals(90f, same.height, .001f)
        assertEquals(same, filmScalePreviewFrame(160f, 90f, 16f / 9f, FilmScaleMode.Fit))
        assertThrows(IllegalArgumentException::class.java) { filmScalePreviewFrame(0f, 90f, 1f, FilmScaleMode.Fit) }
    }

    @Test fun settingsDefaultToFitAndCopyKeepsTheMode() {
        assertEquals(FilmScaleMode.Fit, FastEditSettings().scaleMode)
        val fill = FastEditSettings(scaleMode = FilmScaleMode.Fill)
        assertEquals(FilmScaleMode.Fill, fill.copy(brightness = .2f, speed = 2f).scaleMode)
        assertEquals(FilmScaleMode.Fit, FastEditSettings().copy(scaleMode = FilmScaleMode.Fill).copy(scaleMode = FilmScaleMode.Fit).scaleMode)
    }

    @Test fun manualCrop2dValidatesPanZoomStraightenAndBuildsFilters() {
        val identity = FilmManualCrop()
        assertTrue(identity.normalized().isIdentityGeometry)
        assertNull(filmManualCropFilter(identity))

        assertThrows(IllegalArgumentException::class.java) { FilmManualCrop(straightenDeg = 46f) }
        assertThrows(IllegalArgumentException::class.java) { FilmManualCrop(panX = -1.1f) }
        assertThrows(IllegalArgumentException::class.java) { FilmManualCrop(panY = 1.1f) }
        assertThrows(IllegalArgumentException::class.java) { FilmManualCrop(zoom = 0.8f) }
        assertThrows(IllegalArgumentException::class.java) { FilmManualCrop(zoom = 4.5f) }

        val zoomed = FilmManualCrop(zoom = 2f, panX = 1f, panY = -1f)
        val normalized = zoomed.normalized()
        assertEquals(0.5f, normalized.right - normalized.left, 0.001f)
        assertEquals(0.5f, normalized.bottom - normalized.top, 0.001f)
        assertEquals(0.5f, normalized.left, 0.001f)
        assertEquals(0.0f, normalized.top, 0.001f)
        val zoomFilter = filmManualCropFilter(zoomed)!!
        assertTrue(zoomFilter.startsWith("crop="))

        val tilted = FilmManualCrop(straightenDeg = 15f, zoom = 1.5f)
        val tiltedFilter = filmManualCropFilter(tilted)!!
        assertTrue(tiltedFilter.contains("crop="))
        assertTrue(tiltedFilter.contains("rotate="))
    }
}
