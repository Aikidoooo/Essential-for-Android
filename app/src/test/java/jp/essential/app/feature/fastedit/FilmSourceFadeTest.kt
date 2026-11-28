package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmSourceFadeTest {
    @Test fun sourceClockKeepsEndpointsMidpointsAndOutsideValues() {
        val fade=FilmSourceFade(500,2500,1000,1000)
        assertEquals(0f,fade.gain(500.0),0f);assertEquals(.5f,fade.gain(1000.0),0f)
        assertEquals(1f,fade.gain(1500.0),0f);assertEquals(.5f,fade.gain(2000.0),0f)
        assertEquals(0f,fade.gain(2500.0),0f);assertEquals(0f,fade.gain(0.0),0f)
    }
    @Test fun excessiveDurationsNormalizeTogetherAndZeroSidesHoldUnity() {
        val fade=FilmSourceFade(0,1000,2000,2000)
        assertEquals(500L,fade.incoming);assertEquals(500L,fade.outgoing)
        assertEquals(1f,fade.gain(500.0),0f)
        val empty=FilmSourceFade(1000,2000)
        assertFalse(empty.active);assertEquals(1f,empty.gain(0.0),0f);assertEquals(1f,empty.gain(3000.0),0f)
    }
    @Test fun audioExpressionKeepsExplicitSampleClockAndSourceOffset() {
        val fade=FilmSourceFade(500,2500,1000,1000)
        val result=filmAudioAutomationFilter(emptyList(),1000,2f,fade)
        assertTrue(result.startsWith("asetpts=N/SR/TB,"));assertTrue(result.contains("t*2.000000000+1.000000000"))
        assertTrue(result.contains("min("));assertTrue(result.contains("clip("));assertTrue(result.contains("val(1)"))
        assertEquals("",filmAudioAutomationFilter(emptyList(),1000,2f,FilmSourceFade(0,3000)))
    }
    @Test fun invalidWindowsAndUnequalLinkedFadesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { FilmSourceFade(-1,1000) }
        assertThrows(IllegalArgumentException::class.java) { FilmSourceFade(1000,1000) }
        assertThrows(IllegalArgumentException::class.java) { FilmSourceFade(0,1000,-1) }
        assertThrows(IllegalArgumentException::class.java) { FilmClipFades(FilmSourceFade(0,1000),null) }
        assertEquals(null,FilmClipFades().audio)
    }
}
