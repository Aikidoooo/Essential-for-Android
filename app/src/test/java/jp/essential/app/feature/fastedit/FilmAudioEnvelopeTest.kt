package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmAudioEnvelopeTest {
    @Test fun neutralAndLinearFadesHaveDefinedBoundaries() {
        val neutral=FilmAudioEnvelope(2000,0,0)
        assertEquals(1f,neutral.gain(0),0f);assertEquals(1f,neutral.gain(1999),0f)
        assertEquals(0f,neutral.gain(-1),0f);assertEquals(0f,neutral.gain(2000),0f)
        assertEquals("",neutral.filters())
        val fade=FilmAudioEnvelope(2000,400,600)
        assertEquals(0f,fade.gain(0),0f);assertEquals(.5f,fade.gain(200),0f)
        assertEquals(1f,fade.gain(1000),0f);assertEquals(.5f,fade.gain(1700),0f)
        assertTrue(fade.filters().contains("ns=19200"))
        assertTrue(fade.filters().contains("ss=67200:ns=28800"))
    }
    @Test fun shortenedRangesScaleBothEndsWithoutOverlap() {
        val fade=FilmAudioEnvelope(1000,1000,3000)
        assertEquals(250L,fade.fadeInMillis);assertEquals(750L,fade.fadeOutMillis)
        assertEquals(1f,fade.gain(250),0f)
        assertEquals(.5f,fade.gain(625),0f)
        val empty=FilmAudioEnvelope(0,1000,1000)
        assertEquals(0f,empty.gain(0),0f);assertEquals("",empty.filters())
    }
    @Test fun invalidDurationsAreRejectedAndLongRequestsStayBounded() {
        assertThrows(IllegalArgumentException::class.java) { FilmAudioEnvelope(-1,0,0) }
        assertThrows(IllegalArgumentException::class.java) { FilmAudioEnvelope(1000,-1,0) }
        val huge=FilmAudioEnvelope(3000,Long.MAX_VALUE,Long.MAX_VALUE)
        assertEquals(3000L,huge.fadeInMillis+huge.fadeOutMillis)
    }
}
