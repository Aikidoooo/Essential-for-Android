package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmEffectsTest {
    @Test fun vignetteFilterIsEmptyAtZeroAndUsesTheSharedMaximumAngle() {
        assertEquals("", filmVignetteFilter(0f))
        assertEquals("vignette=angle=0.392699", filmVignetteFilter(.5f))
        assertEquals("vignette=angle=0.785398", filmVignetteFilter(1f))
        assertThrows(IllegalArgumentException::class.java) { filmVignetteFilter(-.1f) }
        assertThrows(IllegalArgumentException::class.java) { filmVignetteFilter(1.1f) }
    }

    @Test fun grainFilterIsEmptyAtZeroAndKeepsTheExportStrengthBounded() {
        assertEquals("", filmGrainFilter(0f))
        assertEquals("noise=alls=10:allf=t+u", filmGrainFilter(.25f))
        assertEquals("noise=alls=40:allf=t+u", filmGrainFilter(1f))
        assertThrows(IllegalArgumentException::class.java) { filmGrainFilter(-.1f) }
        assertThrows(IllegalArgumentException::class.java) { filmGrainFilter(1.1f) }
    }

    @Test fun previewFalloffKeepsCenterAndDarkensEdgesByTheConfiguredAmount() {
        assertEquals(1f, filmVignetteFactor(0f, 1f), 0f)
        assertEquals(1f, filmVignetteFactor(.35f, 1f), 0f)
        assertEquals(1f, filmVignetteFactor(1f, 0f), 0f)
        assertEquals(.5f, filmVignetteFactor(.6f, 1f), .0001f)
        assertEquals(0f, filmVignetteFactor(.85f, 1f), 0f)
        assertEquals(0f, filmVignetteFactor(2f, 1f), 0f)
        assertTrue(filmVignetteFactor(1f, .5f) > filmVignetteFactor(1f, 1f))
    }

    @Test fun settingsRejectOutOfRangeEffectsAndKeepDefaultsNeutral() {
        assertEquals(0f, FastEditSettings().vignette, 0f)
        assertEquals(0f, FastEditSettings().grain, 0f)
        assertThrows(IllegalArgumentException::class.java) { FastEditSettings(vignette = -.01f) }
        assertThrows(IllegalArgumentException::class.java) { FastEditSettings(vignette = 1.01f) }
        assertThrows(IllegalArgumentException::class.java) { FastEditSettings(grain = -.01f) }
        assertThrows(IllegalArgumentException::class.java) { FastEditSettings(grain = 1.01f) }
    }
}
