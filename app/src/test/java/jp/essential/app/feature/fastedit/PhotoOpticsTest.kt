package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoOpticsTest {
    @Test fun valuesAreFiniteAndLimitedToManualSliderRange() {
        assertTrue(PhotoOptics().isIdentity)
        assertFalse(PhotoOptics(-1f,.5f,1f).isIdentity)
        for (values in listOf(
            listOf(Float.NaN,0f,0f),
            listOf(0f,Float.POSITIVE_INFINITY,0f),
            listOf(1.01f,0f,0f),
            listOf(0f,0f,-1.01f)
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                PhotoOptics(values[0],values[1],values[2])
            }
        }
    }

    @Test fun displayAndInputCoordinatesShareTheSameDistortionMap() {
        val points=listOf(
            PhotoPoint(.03f,.04f),PhotoPoint(.2f,.7f),PhotoPoint(.5f,.5f),
            PhotoPoint(.86f,.22f),PhotoPoint(.97f,.96f)
        )
        for (aspect in listOf(.2f,.55f,1f,1.5f,2.4f,4f,8f,16f)) {
            for (strength in listOf(-1f,-.6f,.4f,1f)) {
                val optics=PhotoOptics(distortion=strength)
                for (point in points) {
                    val displayed=PhotoOpticsGeometry.displayPoint(point,optics,aspect)
                    val restored=PhotoOpticsGeometry.sourcePoint(displayed,optics,aspect)
                    assertEquals("aspect=$aspect strength=$strength",point.x,restored.x,.0002f)
                    assertEquals("aspect=$aspect strength=$strength",point.y,restored.y,.0002f)
                }
            }
        }
    }

    @Test fun zeroDistortionLeavesCoordinatesAndNonfiniteAspectIsRejectedWhenActive() {
        val point=PhotoPoint(.24f,.83f)
        assertEquals(point,PhotoOpticsGeometry.displayPoint(point,PhotoOptics(),0f))
        assertThrows(IllegalArgumentException::class.java) {
            PhotoOpticsGeometry.displayPoint(point,PhotoOptics(distortion=.5f),Float.NaN)
        }
    }

    @Test fun automaticChromaticAberrationEstimatesOppositeRadialChannelOffsets() {
        val width=192
        val height=192
        val centerX=(width-1)*.5f
        val centerY=(height-1)*.5f
        val maxRadius=kotlin.math.hypot(width*.5f,height*.5f).toFloat()
        val pixels=IntArray(width*height)
        fun tone(radius:Float)=(130f+90f*kotlin.math.sin(radius*.7f)).toInt().coerceIn(24,236)
        for(y in 0 until height)for(x in 0 until width) {
            val radius=kotlin.math.hypot(x-centerX,y-centerY).toFloat()
            val weight=(radius/maxRadius).coerceIn(0f,1f)
            val red=tone(radius-2f*weight)
            val green=tone(radius)
            val blue=tone(radius+1.5f*weight)
            pixels[y*width+x]=(255 shl 24) or (red shl 16) or (green shl 8) or blue
        }
        val offsets=PhotoChromaticAberrationEstimator.estimate(pixels,width,height)
        assertTrue("red="+offsets.redPixels,offsets.redPixels>.5f)
        assertTrue("blue="+offsets.bluePixels,offsets.bluePixels<-.3f)
        assertTrue(kotlin.math.abs(offsets.redPixels)<=4f)
        assertTrue(kotlin.math.abs(offsets.bluePixels)<=4f)
    }

    @Test fun automaticChromaticAberrationLeavesAlignedGrayscaleEdgesUnshifted() {
        val width=96
        val height=80
        val pixels=IntArray(width*height)
        for(y in 0 until height)for(x in 0 until width) {
            val value=if(x>width/2)220 else 32
            pixels[y*width+x]=(255 shl 24) or (value shl 16) or (value shl 8) or value
        }
        assertEquals(PhotoChromaticOffsets(),PhotoChromaticAberrationEstimator.estimate(pixels,width,height))
    }
}
