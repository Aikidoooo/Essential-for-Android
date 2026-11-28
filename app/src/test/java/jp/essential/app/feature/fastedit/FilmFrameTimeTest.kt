package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmFrameTimeTest {
    @Test fun repeatedStepsUseFrameGridWithoutRoundingDrift() {
        var position=0L
        for(index in 1L..59L) {
            position=filmStepFrame(position,1,60,1000)
            assertEquals(filmFrameMillis(index,60),position)
        }
        assertEquals(position,filmStepFrame(position,1,60,1000))
        for(index in 58L downTo 0L) {
            position=filmStepFrame(position,-1,60,1000)
            assertEquals(filmFrameMillis(index,60),position)
        }
        assertEquals(0L,filmStepFrame(0,-1,60,1000))
        assertEquals(983L,filmStepFrame(995,-1,60,1000))
        assertEquals(995L,filmStepFrame(995,1,60,1000))
        assertEquals("00:00:01:00",filmFrameTime(1000,60))
        assertEquals("00:00:00:03",filmFrameTime(50,60))
    }

    @Test fun trimMinimumTracksSpeedAndOnlyChangedEdgesSnap() {
        assertEquals(5L,filmMinimumSourceFrame(.25f,60))
        assertEquals(167L,filmMinimumSourceFrame(4f,24))
        val baseline=FastEditSettings(start=.123f,end=.9f,speed=1f)
        val snapped=filmSnapTrim(baseline.copy(end=.734f),baseline,1000,30)
        assertEquals(baseline.start,snapped.start,0f)
        assertEquals(.7333333f,snapped.end,.00001f)
        val tiny=baseline.copy(start=.5f,end=.501f)
        val result=filmSnapTrim(tiny,tiny.copy(start=.49f),1000,30)
        assertTrue(result.end>result.start)
        assertThrows(IllegalArgumentException::class.java) { filmMinimumSourceFrame(Float.NaN,30) }
        assertThrows(IllegalArgumentException::class.java) { filmFrameTime(1,0) }
    }
}
