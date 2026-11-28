package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoColorPipelineTest {
    @Test fun identityPreservesChannelsAndAlphaAtEveryIntensity() {
        val pipeline = PhotoColorPipeline(PhotoCurves(), PhotoColorMixer())
        for (channel in 0..255) {
            val pixel = (103 shl 24) or (channel shl 16) or ((255-channel) shl 8) or (channel/2)
            assertEquals(pixel, pipeline.apply(pixel))
        }
    }
    @Test fun masterAndChannelCurvesHaveIndependentPredictableResults() {
        val invert = PhotoCurve(listOf(1f,.75f,.5f,.25f,0f))
        val master = PhotoColorPipeline(PhotoCurves(rgb=invert), PhotoColorMixer())
        assertEquals(0x7FEFDFAFL, master.apply(0x7F102050).toLong() and 0xffffffffL)
        val red = PhotoColorPipeline(PhotoCurves(red=invert), PhotoColorMixer())
        assertEquals(0x7FEF2050L, red.apply(0x7F102050).toLong() and 0xffffffffL)
    }
    @Test fun redDesaturationDoesNotChangeBlueOrNeutralPixels() {
        val mixer = PhotoColorMixer(List(8) { if (it==0) PhotoColorBand(saturation=-1f) else PhotoColorBand() })
        val pipeline = PhotoColorPipeline(PhotoCurves(), mixer)
        assertEquals(0x6FFFFFFFL, pipeline.apply(0x6FFF0000).toLong() and 0xffffffffL)
        assertEquals(0x6F0000FFL, pipeline.apply(0x6F0000FF).toLong() and 0xffffffffL)
        assertEquals(0x6F808080L, pipeline.apply(0x6F808080).toLong() and 0xffffffffL)
    }
    @Test fun mixerIsContinuousAcrossRedWrapAndPreservesAlpha() {
        val mixer=PhotoColorMixer(List(8) { if(it==0) PhotoColorBand(hue=.6f,luminance=.4f) else PhotoColorBand() })
        val pipeline=PhotoColorPipeline(PhotoCurves(),mixer)
        val left=pipeline.apply(0x57FF0001);val right=pipeline.apply(0x57FF0100)
        assertEquals(0x57,left ushr 24);assertEquals(0x57,right ushr 24)
        for(shift in listOf(0,8,16))assertTrue(kotlin.math.abs((left ushr shift and 255)-(right ushr shift and 255))<5)
    }
}
