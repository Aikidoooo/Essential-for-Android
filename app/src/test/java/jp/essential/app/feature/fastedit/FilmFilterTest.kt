package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmFilterTest {
    @Test fun presetParametersScaleLinearlyAndStayNeutralAtZeroIntensity() {
        assertEquals(FilmYuvLook(1f, 0f, 0f), filmYuvLook(FilmFilterPreset.Original, 100f))
        assertEquals(FilmYuvLook(1f, 0f, 0f), filmYuvLook(FilmFilterPreset.Warm, 0f))
        assertEquals(FilmYuvLook(1f, 0f, 0f), filmYuvLook(FilmFilterPreset.Cool, 0f))
        assertEquals(FilmYuvLook(1.175f, 0f, 0f), filmYuvLook(FilmFilterPreset.Colorful, 50f))
        assertEquals(FilmYuvLook(1f, -4f, 1.5f), filmYuvLook(FilmFilterPreset.Warm, 50f))
        assertEquals(FilmYuvLook(1f, 4f, -1.5f), filmYuvLook(FilmFilterPreset.Cool, 50f))
    }

    @Test fun colorMatrixChangesOnlyTheRequestedLookAndKeepsAlpha() {
        val original = filmPreviewColorMatrix(0f, 1f)
        val colorful = filmPreviewColorMatrix(0f, 1f, filterPreset = FilmFilterPreset.Colorful, filterIntensity = 100f)
        val warm = filmPreviewColorMatrix(0f, 1f, filterPreset = FilmFilterPreset.Warm, filterIntensity = 100f)
        val cool = filmPreviewColorMatrix(0f, 1f, filterPreset = FilmFilterPreset.Cool, filterIntensity = 100f)
        assertFalse(original.contentEquals(colorful))
        assertTrue(warm[4] > 0f)
        assertTrue(warm[14] < 0f)
        assertTrue(cool[4] < 0f)
        assertTrue(cool[14] > 0f)
        assertEquals(1f, original[18], 0f)
        assertEquals(1f, warm[18], 0f)
        assertEquals(1f, cool[18], 0f)
        assertEquals(0f, filmPreviewColorMatrix(0f, 1f, filterPreset = FilmFilterPreset.Warm)[4], 0f)
    }

    @Test fun settingsRejectIntensityOutsideDocumentedRange() {
        assertThrows(IllegalArgumentException::class.java) { FastEditSettings(filterIntensity = -1f) }
        assertThrows(IllegalArgumentException::class.java) { FastEditSettings(filterIntensity = 101f) }
        assertThrows(IllegalArgumentException::class.java) { filmYuvLook(FilmFilterPreset.Warm, Float.NaN) }
    }
}
