package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmSpeedCurveTest {
    private val keys = listOf(FilmSpeedKeyframe(0, 1f), FilmSpeedKeyframe(1000, 2f), FilmSpeedKeyframe(2000, .5f))

    @Test fun segmentsAccumulateRoundedOutputDurations() {
        val segments = filmSpeedSegments(0, 3000, keys, 1f)
        assertEquals(3, segments.size)
        assertEquals(listOf(0L, 1000L, 1500L), segments.map { it.outputStartMillis })
        assertEquals(listOf(1000L, 500L, 2000L), segments.map { it.outputDurationMillis })
        assertEquals(3500L, segments.last().outputEndMillis)
        assertEquals(3500L, filmSpeedOutputDuration(0, 3000, keys, 1f))
        assertTrue(filmSpeedSegments(0, 3000, emptyList(), 2f).single().outputDurationMillis == 1500L)
    }

    @Test fun sourceAndLocalClocksRoundTripAcrossSegments() {
        val windows = listOf(0L, 250L, 999L, 1000L, 1200L, 1500L, 2000L, 3499L, 3500L)
        windows.forEach { local ->
            val source = filmSpeedSourceAtLocal(0, 3000, keys, 1f, local)
            val back = filmSpeedLocalAtSource(0, 3000, keys, 1f, source)
            assertTrue("local=$local source=$source back=$back", kotlin.math.abs(back - local) <= 1L)
        }
        assertEquals(1000L, filmSpeedSourceAtLocal(0, 3000, keys, 1f, 1000))
        assertEquals(0L, filmSpeedLocalAtSource(0, 3000, keys, 1f, 0))
        assertEquals(3500L, filmSpeedLocalAtSource(0, 3000, keys, 1f, 3000))
        assertEquals(2f, filmSpeedAtSource(0, 3000, keys, 1f, 1500), 0f)
        assertEquals(.5f, filmSpeedAtSource(0, 3000, keys, 1f, 2500), 0f)
    }

    @Test fun trimWindowClampsKeysOutsideTheVisibleRange() {
        val trimmed = filmSpeedSegments(1000, 3000, keys, 1f)
        assertEquals(listOf(1000L, 2000L), trimmed.map { it.startMillis })
        assertEquals(500L, trimmed.first().outputDurationMillis)
        assertEquals(2000L, trimmed.last().outputDurationMillis)
        assertEquals(1000L, filmSpeedSourceAtLocal(1000, 3000, keys, 1f, 0))
        assertEquals(3000L, filmSpeedSourceAtLocal(1000, 3000, keys, 1f, 2500))
    }

    @Test fun expressionsUseTheSameSegmentBoundariesAsTheTimeline() {
        val segments = filmSpeedSegments(0, 3000, keys, 1f)
        val setpts = filmSpeedSetptsExpression(0, segments)
        assertTrue(setpts, setpts.startsWith("setpts=PTS-STARTPTS,setpts='("))
        assertTrue(setpts, setpts.contains("/2.000000000"))
        assertTrue(setpts, setpts.contains("/0.500000000"))
        val sourceClock = filmSpeedSourceTimeExpression(segments)
        assertTrue(sourceClock, sourceClock.contains("*2.000000000"))
        assertTrue(sourceClock, sourceClock.contains("if(lt(t,1.000000000)"))
        assertThrows(IllegalArgumentException::class.java) { filmSpeedSegments(0, 3000, listOf(FilmSpeedKeyframe(0, 0f)), 1f) }
        assertThrows(IllegalArgumentException::class.java) { filmSpeedSegments(0, 3000, listOf(FilmSpeedKeyframe(-1, 1f)), 1f) }
    }

    @Test fun settingsValidateKeyOrderingAndCount() {
        assertEquals(3, FastEditSettings(speedKeyframes = keys).speedKeyframes.size)
        assertThrows(IllegalArgumentException::class.java) {
            FastEditSettings(speedKeyframes = listOf(FilmSpeedKeyframe(1000, 1f), FilmSpeedKeyframe(500, 2f)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            FastEditSettings(speedKeyframes = (0..FILM_SPEED_KEYFRAME_MAXIMUM).map { FilmSpeedKeyframe(it * 100L, 1f) })
        }
        val initial = defaultFilmSpeedKeyframes(0, 3000, 1f)
        assertEquals(3, initial.size)
        assertEquals(.5f, initial[1].speed, 0f)
        assertEquals(2f, initial[2].speed, 0f)
    }

    @Test fun speedCurvePresetsGenerateValidKeyframesWithAndWithoutSmoothing() {
        assertEquals(7, FilmSpeedCurvePreset.entries.size)
        FilmSpeedCurvePreset.entries.forEach { preset ->
            assertTrue(preset.label.isNotBlank())
            val stepped = generateSpeedCurveKeyframes(preset, smooth = false)
            val smoothed = generateSpeedCurveKeyframes(preset, smooth = true)
            listOf(stepped, smoothed).forEach { curve ->
                assertTrue(curve.isNotEmpty() && curve.size <= FILM_SPEED_KEYFRAME_MAXIMUM)
                assertTrue(curve.zipWithNext().all { (a, b) -> a.sourceMillis < b.sourceMillis })
                val settings = FastEditSettings(speedKeyframes = curve)
                val segments = filmSpeedSegments(0L, 3000L, settings.speedKeyframes, 1f)
                assertTrue(segments.isNotEmpty())
            }
            if (preset != FilmSpeedCurvePreset.Uniform) {
                assertTrue("${preset.name} smooth=${smoothed.size} stepped=${stepped.size}", smoothed.size >= stepped.size)
            }
        }
        val uniform = generateSpeedCurveKeyframes(FilmSpeedCurvePreset.Uniform, smooth = true)
        assertEquals(listOf(FilmSpeedKeyframe(0L, 1f)), uniform)
    }
}
