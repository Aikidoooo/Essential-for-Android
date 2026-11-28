package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class PhotoParametricCurveTest {
    @Test fun identityCurvePreservesEveryInputAndEndpoints() {
        val curve=PhotoParametricCurve()

        for(step in 0..100) {
            val input=step/100f
            assertEquals(input,curve.sample(input),0f)
        }
        assertTrue(curve.isIdentity)
    }

    @Test fun fourRegionsMoveTheirTonalAnchorAndKeepBlackAndWhiteFixed() {
        val curve=PhotoParametricCurve(shadows=.5f,darks=-.25f,lights=.75f,highlights=-.5f)

        assertEquals(0f,curve.sample(0f),0f)
        assertEquals(1f,curve.sample(1f),0f)
        assertEquals(.28f,curve.sample(.2f),.00001f)
        assertEquals(.36f,curve.sample(.4f),.00001f)
        assertEquals(.72f,curve.sample(.6f),.00001f)
        assertEquals(.72f,curve.sample(.8f),.00001f)
        assertFalse(curve.isIdentity)
    }

    @Test fun parametricCurveIsAppliedAfterPointCurvesAndPreservesAlpha() {
        val parameter=PhotoParametricCurve(lights=.5f)
        val curve=PhotoCurve.fromControlPoints(listOf(PhotoCurvePoint(0f,0f),PhotoCurvePoint(.6f,.5f),PhotoCurvePoint(1f,1f)))
        val pipeline=PhotoColorPipeline(PhotoCurves(rgb=curve,parametric=parameter),PhotoColorMixer())
        val result=pipeline.apply(0x7F999999)
        val expected=(parameter.sample(curve.sample(153/255f))*255).roundToInt()

        assertEquals(expected,result ushr 16 and 255)
        assertEquals(expected,result ushr 8 and 255)
        assertEquals(expected,result and 255)
        assertEquals(0x7F,result ushr 24)
    }

    @Test fun outOfRangeValuesAreClampedAndInvalidRegionsAreRejected() {
        val adjusted=PhotoParametricCurve().withValue(2,4f)

        assertEquals(1f,adjusted.lights,0f)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { adjusted.value(4) }
    }
}
