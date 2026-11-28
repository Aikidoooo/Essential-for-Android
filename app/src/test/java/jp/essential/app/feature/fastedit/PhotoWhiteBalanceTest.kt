package jp.essential.app.feature.fastedit

import kotlin.math.pow
import org.junit.Assert.*
import org.junit.Test

class PhotoWhiteBalanceTest {
    @Test fun linearMeansBecomeNeutralAndOtherAdjustmentsStayUnchanged() {
        val result=estimatePhotoWhiteBalance(.23,.21,.19)!!
        val red=.23*2.0.pow(result.temperature*.35+result.tint*.125)
        val green=.21*2.0.pow(-result.tint*.25)
        val blue=.19*2.0.pow(-result.temperature*.35+result.tint*.125)
        assertEquals(red,blue,.000001);assertEquals(red,green,.000001)
        val original=PhotoAdjustments(exposure=.7f,whites=.3f,brightness=.2f)
        assertEquals(original,result.applyTo(original).copy(temperature=original.temperature,tint=original.tint))
        assertEquals(PhotoWhiteBalance(0f,0f),estimatePhotoWhiteBalance(.2,.2,.2))
    }
    @Test fun invalidStatisticsHaveNoEstimateAndStrongCastsStayWithinExistingSliderLimits() {
        for(value in listOf(0.0,-1.0,Double.NaN,Double.POSITIVE_INFINITY))assertNull(estimatePhotoWhiteBalance(value,.2,.3))
        val result=estimatePhotoWhiteBalance(.9,.01,.001)!!
        assertEquals(-1f,result.temperature,0f)
        assertTrue(result.tint in -1f..1f)
    }

    @Test fun asShotResetOnlyClearsTemperatureAndTint() {
        val original=PhotoAdjustments(temperature=.72f,tint=-.41f,exposure=.6f,contrast=1.2f,saturation=1.4f)
        val reset=resetPhotoWhiteBalance(original)
        assertEquals(0f,reset.temperature,0f)
        assertEquals(0f,reset.tint,0f)
        assertEquals(original.copy(temperature=0f,tint=0f),reset)
    }

    @Test fun pointSampleDeltaAddsToCurrentValuesAndClampsOnlyWhiteBalance() {
        val original=PhotoAdjustments(temperature=.2f,tint=-.1f,exposure=.4f)
        val updated=addPhotoWhiteBalance(original,PhotoWhiteBalance(.3f,.25f))
        assertEquals(.5f,updated.temperature,.000001f)
        assertEquals(.15f,updated.tint,.000001f)
        assertEquals(.4f,updated.exposure,0f)
        val bounded=addPhotoWhiteBalance(original.copy(temperature=.9f,tint=-.9f),PhotoWhiteBalance(.3f,-.3f))
        assertEquals(1f,bounded.temperature,0f)
        assertEquals(-1f,bounded.tint,0f)
    }
}
