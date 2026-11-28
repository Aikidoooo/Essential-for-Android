package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoColorMixerTargetTest {
    @Test fun hueWeightsInterpolateAcrossNeighboringBandsAndWrapAtRed() {
        val orangeBoundary = photoColorMixerWeights(15f)
        assertEquals(.5f, orangeBoundary[0], .0001f)
        assertEquals(.5f, orangeBoundary[1], .0001f)
        assertEquals(1f, orangeBoundary.sum(), .0001f)

        val redBoundary = photoColorMixerWeights(345f)
        assertEquals(.5f, redBoundary[0], .0001f)
        assertEquals(.5f, redBoundary[7], .0001f)
        assertEquals(1f, redBoundary.sum(), .0001f)
    }

    @Test fun eachParameterChangesOnlyItsOwnNearbyBands() {
        val hue = PhotoColorMixer().adjustAtHue(142f, PhotoMixerParameter.Hue, .4f)
        val saturation = PhotoColorMixer().adjustAtHue(142f, PhotoMixerParameter.Saturation, .4f)
        val luminance = PhotoColorMixer().adjustAtHue(142f, PhotoMixerParameter.Luminance, -.3f)

        assertEquals(.4f, effective(hue, 142f, PhotoMixerParameter.Hue), .001f)
        assertEquals(.4f, effective(saturation, 142f, PhotoMixerParameter.Saturation), .001f)
        assertEquals(-.3f, effective(luminance, 142f, PhotoMixerParameter.Luminance), .001f)
        assertNotEquals(hue, saturation)
        assertNotEquals(saturation, luminance)
        assertTrue(hue.bands[3].hue > 0f && hue.bands[4].hue > 0f)
        assertTrue(hue.bands.withIndex().filter { it.index !in 3..4 }.all { it.value == PhotoColorBand() })
    }

    @Test fun reverseDragContinuesFromCurrentMixerValueAndClampsAtLimits() {
        val starting = PhotoColorMixer().adjustAtHue(142f, PhotoMixerParameter.Hue, .5f)
        val reversed = starting.adjustAtHue(142f, PhotoMixerParameter.Hue, -.2f)
        val maximum = PhotoColorMixer().adjustAtHue(142f, PhotoMixerParameter.Saturation, 2f)
        val minimum = maximum.adjustAtHue(142f, PhotoMixerParameter.Saturation, -4f)

        assertEquals(.3f, effective(reversed, 142f, PhotoMixerParameter.Hue), .001f)
        assertEquals(1f, effective(maximum, 142f, PhotoMixerParameter.Saturation), .001f)
        assertEquals(-1f, effective(minimum, 142f, PhotoMixerParameter.Saturation), .001f)
    }

    @Test fun targetDragRespondsToEitherAxisAndClampsByCanvasSize() {
        assertEquals(1f, photoColorMixerTargetDelta(50f, 0f, PhotoMixerDragAxis.Horizontal, 100f, 200f), .0001f)
        assertEquals(-1f, photoColorMixerTargetDelta(-50f, 0f, PhotoMixerDragAxis.Horizontal, 100f, 200f), .0001f)
        assertEquals(1f, photoColorMixerTargetDelta(0f, -100f, PhotoMixerDragAxis.Vertical, 100f, 200f), .0001f)
        assertEquals(-1f, photoColorMixerTargetDelta(0f, 100f, PhotoMixerDragAxis.Vertical, 100f, 200f), .0001f)
        assertEquals(2f, photoColorMixerTargetDelta(200f, 0f, PhotoMixerDragAxis.Horizontal, 100f, 200f), .0001f)
        assertEquals(0f, photoColorMixerTargetDelta(20f, 20f, PhotoMixerDragAxis.Horizontal, 0f, 200f), .0001f)
    }

    private fun effective(mixer: PhotoColorMixer, hue: Float, parameter: PhotoMixerParameter): Float {
        val weights = photoColorMixerWeights(hue)
        val total = weights.sum()
        val values = mixer.bands.map { band -> when (parameter) {
            PhotoMixerParameter.Hue -> band.hue
            PhotoMixerParameter.Saturation -> band.saturation
            PhotoMixerParameter.Luminance -> band.luminance
        } }
        return weights.indices.sumOf { (weights[it] * values[it]).toDouble() }.toFloat() / total
    }
}
