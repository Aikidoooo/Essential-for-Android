package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmAudioEnhancementTest {
    @Test fun disabledIsNeutralInTheFilterGraph() {
        assertEquals("", filmAudioEnhancementFilter(FilmAudioEnhancement()))
    }

    @Test fun enabledFiltersFollowTheSelectedStrength() {
        val filter = filmAudioEnhancementFilter(FilmAudioEnhancement(enabled = true, clarity = .5f, noiseReduction = .5f))
        assertTrue(filter.startsWith("afftdn=nr=15.00:nf=-50:tn=1"))
        assertTrue(filter.contains("highpass=f=80"))
        assertTrue(filter.endsWith("equalizer=f=3000:t=q:w=1:g=2.00"))
        assertTrue(filmAudioEnhancementFilter(FilmAudioEnhancement(enabled = true, noiseReduction = 1f)).contains("nr=24.00"))
    }

    @Test fun strengthsRejectNonFiniteAndOutOfRangeValues() {
        assertThrows(IllegalArgumentException::class.java) { FilmAudioEnhancement(clarity = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { FilmAudioEnhancement(noiseReduction = 1.1f) }
    }
}
