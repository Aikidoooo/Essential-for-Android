package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoMaskLuminanceTest {
    @Test fun encodedRgbIndicatorKeepsKnownPrimaryAndGreyValues() {
        assertEquals(.2126f,photoMaskLuminanceValue(0xffff0000.toInt()),.00001f)
        assertEquals(.7152f,photoMaskLuminanceValue(0xff00ff00.toInt()),.00001f)
        assertEquals(.0722f,photoMaskLuminanceValue(0xff0000ff.toInt()),.00001f)
        assertEquals(128/255f,photoMaskLuminanceValue(0x80808080.toInt()),.00001f)
    }
    @Test fun hardIntervalIncludesEndpointsAndRejectsOutsideValues() {
        val range=PhotoMaskLuminance(.2f,.8f,0f)
        for(value in listOf(.2f,.5f,.8f))assertEquals(1f,range.coverage(value),0f)
        for(value in listOf(0f,.199f,.801f,1f))assertEquals(0f,range.coverage(value),0f)
        val point=PhotoMaskLuminance(.5f,.5f,0f)
        assertEquals(1f,point.coverage(.5f),0f);assertEquals(0f,point.coverage(.499f),0f)
    }
    @Test fun smoothEndsHaveHalfCoverageAndFullIntervalDoesNotDarkenEdges() {
        val range=PhotoMaskLuminance(.2f,.8f,.2f)
        assertEquals(.5f,range.coverage(.1f),.00001f);assertEquals(.5f,range.coverage(.9f),.00001f)
        assertEquals(1f,range.coverage(.5f),0f);assertEquals(0f,range.coverage(0f),0f)
        assertEquals(1f,PhotoMaskLuminance().coverage(0f),0f);assertEquals(1f,PhotoMaskLuminance().coverage(1f),0f)
    }
    @Test fun invalidParametersAndGeometryOnlyEvaluationAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskLuminance(.8f,.2f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskLuminance(smoothness=Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskLuminance(-.1f) }
        val mask=PhotoLayerMask(luminance=PhotoMaskLuminance())
        assertTrue(mask.needsLuminance)
        assertThrows(IllegalArgumentException::class.java) { mask.coverage(.5f,.5f) }
        val component=PhotoMaskComponent(mask.copy(enabled=false))
        assertFalse(PhotoLayerMask(components=listOf(component)).needsLuminance)
    }
}
