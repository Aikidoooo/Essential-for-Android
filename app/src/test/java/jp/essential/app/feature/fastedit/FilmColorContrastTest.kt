package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmColorContrastTest {
    @Test fun neutralKeepsEveryLumaAndZeroFlattensToTheLimitedRangeMidpoint() {
        for(value in 0..255) {
            assertEquals(value.toFloat(),filmAdjustedLuma(value.toFloat(),0f,1f),0f)
            assertEquals(125.5f,filmAdjustedLuma(value.toFloat(),0f,0f),0f)
        }
    }
    @Test fun contrastExpandsAroundMidpointBeforeBrightnessAndClipsAtEightBits() {
        assertEquals(125.5f,filmAdjustedLuma(125.5f,0f,2f),0f)
        assertTrue(filmAdjustedLuma(64f,0f,2f)<64f)
        assertTrue(filmAdjustedLuma(192f,0f,2f)>192f)
        assertEquals(0f,filmAdjustedLuma(16f,-.5f,2f),0f)
        assertEquals(255f,filmAdjustedLuma(235f,.5f,2f),0f)
    }
    @Test fun settingsRejectInvalidContrast() {
        for(value in listOf(-.1f,2.1f,Float.NaN,Float.POSITIVE_INFINITY)) {
            assertTrue(runCatching { FastEditSettings(contrast=value) }.isFailure)
        }
    }
    @Test fun tonalZonesOnlyAffectTheirOwnLumaBand() {
        val shadow=filmAdjustedLuma(64f,0f,1f,shadows=1f)-64f
        val mid=filmAdjustedLuma(64f,0f,1f,midtones=1f)-64f
        val high=filmAdjustedLuma(64f,0f,1f,highlights=1f)-64f
        assertTrue(shadow>mid);assertTrue(mid>high)
        val brightShadow=filmAdjustedLuma(192f,0f,1f,shadows=1f)-192f
        val brightMid=filmAdjustedLuma(192f,0f,1f,midtones=1f)-192f
        val brightHigh=filmAdjustedLuma(192f,0f,1f,highlights=1f)-192f
        assertTrue(brightHigh>brightMid);assertTrue(brightMid>brightShadow)
        assertEquals(128f+32f,filmAdjustedLuma(128f,0f,1f,midtones=1f),.5f)
    }
    @Test fun negativeTonalZonesDarkenAndStayInRange() {
        assertTrue(filmAdjustedLuma(64f,0f,1f,shadows=-1f)<64f)
        assertTrue(filmAdjustedLuma(192f,0f,1f,highlights=-1f)<192f)
        assertEquals(0f,filmAdjustedLuma(16f,0f,1f,shadows=-1f),0f)
        assertEquals(255f,filmAdjustedLuma(235f,0f,1f,highlights=1f),0f)
    }
    @Test fun settingsRejectOutOfRangeTonalZones() {
        for(value in listOf(-1.1f,1.1f,Float.NaN,Float.POSITIVE_INFINITY)) {
            assertTrue(runCatching { FastEditSettings(shadows=value) }.isFailure)
            assertTrue(runCatching { FastEditSettings(midtones=value) }.isFailure)
            assertTrue(runCatching { FastEditSettings(highlights=value) }.isFailure)
        }
    }
    @Test fun lumaExpressionKeepsNeutralOutputAndAddsStoredToneTerms() {
        assertEquals("val+0.0000",filmLumaExpression(FastEditSettings()))
        assertEquals("val+127.5000",filmLumaExpression(FastEditSettings(brightness=.5f)))
        val expression=filmLumaExpression(FastEditSettings(shadows=.5f,midtones=-.25f,highlights=1f))
        assertTrue(expression.contains("st(0,clip("))
        assertTrue(expression.contains("ld(0)"))
        assertTrue(expression.contains("32.0000*(1-ld(0)/255)*(1-ld(0)/255)"))
        assertTrue(expression.contains("-8.0000*4*"))
        assertTrue(expression.contains("64.0000*(ld(0)/255)*(ld(0)/255)"))
    }
}
