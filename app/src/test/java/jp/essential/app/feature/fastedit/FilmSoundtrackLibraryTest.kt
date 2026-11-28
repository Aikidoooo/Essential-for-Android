package jp.essential.app.feature.fastedit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmSoundtrackLibraryTest {
    @Test
    fun durationFiltersHaveExactAdjacentBoundaries() {
        assertTrue(FilmSoundtrackDurationFilter.Under15.includes(14_999L))
        assertFalse(FilmSoundtrackDurationFilter.Under15.includes(15_000L))
        assertTrue(FilmSoundtrackDurationFilter.From15To30.includes(15_000L))
        assertFalse(FilmSoundtrackDurationFilter.From15To30.includes(30_000L))
        assertTrue(FilmSoundtrackDurationFilter.From30To60.includes(30_000L))
        assertFalse(FilmSoundtrackDurationFilter.From30To60.includes(60_000L))
        assertTrue(FilmSoundtrackDurationFilter.Over60.includes(60_000L))
    }
}
