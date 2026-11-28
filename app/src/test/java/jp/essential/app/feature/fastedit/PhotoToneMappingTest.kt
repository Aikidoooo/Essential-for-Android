package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoToneMappingTest {
    private fun gray(value: Int) = (0x93000000.toInt()) or (value shl 16) or (value shl 8) or value
    @Test fun neutralPreservesEveryChannelAndAlpha() {
        val tone = PhotoToneMapping(PhotoAdjustments())
        for (value in 0..255) assertEquals(gray(value), tone.apply(gray(value)))
    }
    @Test fun exposureUsesLinearLightStops() {
        val pixel = gray(128)
        val brighter = PhotoToneMapping(PhotoAdjustments(exposure = 1f)).apply(pixel)
        val darker = PhotoToneMapping(PhotoAdjustments(exposure = -1f)).apply(pixel)
        assertTrue((brighter and 255) in 175..177)
        assertTrue((darker and 255) in 91..93)
        assertEquals(pixel ushr 24, brighter ushr 24)
    }
    @Test fun temperatureMovesRedAndBlueInOppositeDirections() {
        val warm = PhotoToneMapping(PhotoAdjustments(temperature = 1f)).apply(gray(128))
        val cool = PhotoToneMapping(PhotoAdjustments(temperature = -1f)).apply(gray(128))
        assertTrue((warm ushr 16 and 255) > 128); assertTrue((warm and 255) < 128)
        assertTrue((cool ushr 16 and 255) < 128); assertTrue((cool and 255) > 128)
    }
    @Test fun highlightsAndShadowsStayInTheirLuminanceRanges() {
        val shadows = PhotoToneMapping(PhotoAdjustments(shadows = 1f))
        val highlights = PhotoToneMapping(PhotoAdjustments(highlights = -1f))
        assertTrue((shadows.apply(gray(40)) and 255) > 55)
        assertTrue(kotlin.math.abs((shadows.apply(gray(220)) and 255) - 220) <= 1)
        assertTrue((highlights.apply(gray(220)) and 255) < 190)
        assertTrue(kotlin.math.abs((highlights.apply(gray(40)) and 255) - 40) <= 1)
    }
}
