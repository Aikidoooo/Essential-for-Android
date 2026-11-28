package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmSpeedRangeTest {
    @Test fun clipSettingsAndPitchPreservingAudioFiltersCoverAndroidSpeedLimits() {
        assertEquals(FILM_SPEED_MINIMUM, FastEditSettings(speed=FILM_SPEED_MINIMUM).speed, 0f)
        assertEquals(FILM_SPEED_MAXIMUM, FastEditSettings(speed=FILM_SPEED_MAXIMUM).speed, 0f)
        assertTrue(runCatching { FastEditSettings(speed=FILM_SPEED_MINIMUM-.001f) }.isFailure)
        assertTrue(runCatching { FastEditSettings(speed=FILM_SPEED_MAXIMUM+.001f) }.isFailure)
        assertEquals("atempo=0.5,atempo=0.5,atempo=0.5,atempo=0.800000",filmAudioSpeedFilter(.1f))
        assertEquals("atempo=2.0,atempo=2.0,atempo=2.0,atempo=1.250000",filmAudioSpeedFilter(10f))
        assertFalse(runCatching { filmAudioSpeedFilter(.099f) }.isSuccess)
        assertFalse(runCatching { filmAudioSpeedFilter(10.001f) }.isSuccess)
    }
}
