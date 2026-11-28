package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmAudioKeyframesTest {
    @Test fun interpolationUsesSourceTimeAndHoldsEndpointValues() {
        val linear=listOf(FilmAudioKeyframe(500,.25f),FilmAudioKeyframe(1500,1.25f))
        assertEquals(.25f,filmAudioKeyframeGain(linear,-100.0),0f)
        assertEquals(.5f,filmAudioKeyframeGain(linear,750.0),.00001f)
        assertEquals(1.25f,filmAudioKeyframeGain(linear,3000.0),0f)
        val smooth=linear.mapIndexed { index,point -> if(index==0)point.copy(curve=FilmAudioCurve.Smooth) else point }
        assertEquals(.40625f,filmAudioKeyframeGain(smooth,750.0),.00001f)
        val hold=linear.mapIndexed { index,point -> if(index==0)point.copy(curve=FilmAudioCurve.Hold) else point }
        assertEquals(.25f,filmAudioKeyframeGain(hold,1499.9),0f)
        assertEquals(1.25f,filmAudioKeyframeGain(hold,1500.0),0f)
        assertEquals(1f,filmAudioKeyframeGain(emptyList(),1000.0),0f)
    }
    @Test fun automationRequiresFiniteGainsAndAnExplicitLocalSampleClock() {
        assertThrows(IllegalArgumentException::class.java) { FilmAudioKeyframe(-1) }
        assertThrows(IllegalArgumentException::class.java) { FilmAudioKeyframe(0,Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { FilmAudioKeyframe(0,2.1f) }
        assertEquals("",filmAudioAutomationFilter(emptyList(),500,2f))
        val filter=filmAudioAutomationFilter(listOf(FilmAudioKeyframe(500,.5f),FilmAudioKeyframe(1500,1f)),500,2f)
        assertTrue(filter.startsWith("asetpts=N/SR/TB,"));assertTrue(filter.contains("t*2.000000000+0.500000000"))
        assertTrue(filter.contains("val(0)"));assertTrue(filter.contains("val(1)"))
    }
}
