package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoMaskColorRangeTest {
    @Test fun exactSamplesUnionAndOppositeColorsRespectRgbDistance() {
        val red=0xffff0000.toInt();val blue=0xff0000ff.toInt()
        val range=PhotoMaskColorRange(listOf(red,blue),0f,0f)
        assertEquals(1f,range.coverage(red),0f);assertEquals(1f,range.coverage(blue),0f)
        assertEquals(0f,range.coverage(0xff00ff00.toInt()),0f)
        assertEquals(0f,range.coverage(0xff800080.toInt()),0f)
    }
    @Test fun softnessInterpolatesOutsideToleranceAndMaximumToleranceCoversAllColors() {
        val range=PhotoMaskColorRange(tolerance=.1f,smoothness=.2f)
        assertEquals(1f,range.coverage(.1f,.1f,.1f),0f)
        assertEquals(.5f,range.coverage(.2f,.2f,.2f),.00001f)
        assertEquals(0f,range.coverage(.31f,.31f,.31f),0f)
        assertEquals(1f,PhotoMaskColorRange(tolerance=1f).coverage(0xffffffff.toInt()),0f)
    }
    @Test fun sampleLimitsOpaqueStorageAndFiniteParametersAreRequired() {
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskColorRange(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskColorRange(List(9) { -1 }) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskColorRange(listOf(0x80ffffff.toInt())) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskColorRange(tolerance=Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskColorRange(smoothness=.6f) }
    }
    @Test fun imageRequirementIncludesEnabledComponentsAndPreventsSilentGeometryOnlyUse() {
        val mask=PhotoLayerMask(colorRange=PhotoMaskColorRange())
        assertTrue(mask.needsColor);assertTrue(mask.needsImageSamples)
        assertThrows(IllegalArgumentException::class.java) { mask.coverage(.5f,.5f) }
        val compound=PhotoLayerMask(components=listOf(PhotoMaskComponent(mask)))
        assertTrue(compound.needsImageSamples)
        assertFalse(compound.copy(components=listOf(PhotoMaskComponent(mask.copy(enabled=false)))).needsImageSamples)
    }
}
