package jp.essential.app.feature.fastedit

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PhotoHealingSolverTest {
    @Test fun constantBoundaryRemovesColorOffsetWithoutAveragingAwaySourceTexture()=runBlocking<Unit> {
        val width=21;val height=19
        val inside=BooleanArray(width*height) { i -> i%width in 2 until width-2 && i/width in 2 until height-2 }
        val mismatch=FloatArray(width*height) { -80f }
        mismatch[9*width+10]=-180f
        val correction=solvePhotoHealingCorrection(width,height,inside,mismatch)
        for(i in correction.indices)assertEquals(-80f,correction[i],.01f)
        assertEquals(180f,260f+correction[9*width+10],.01f)
    }
    @Test fun irregularDomainAndHolePreserveLinearHarmonicBoundary()=runBlocking<Unit> {
        val width=23;val height=21
        val expected=FloatArray(width*height) { i -> i%width*.4f+i/width*.3f-8f }
        val inside=BooleanArray(width*height) { i -> val x=i%width;val y=i/width;(x-11)*(x-11)+(y-10)*(y-10)<64 && !(x in 9..12 && y in 8..11) }
        val boundary=expected.copyOf();for(i in boundary.indices)if(inside[i])boundary[i]=50f
        val result=solvePhotoHealingCorrection(width,height,inside,boundary)
        for(i in result.indices)assertEquals(expected[i],result[i],.01f)
    }
    @Test fun nonSquareSamplingUsesPhysicalLaplacian()=runBlocking<Unit> {
        val width=19;val height=17;val sx=2f;val sy=1f
        val expected=FloatArray(width*height) { i -> val x=i%width*sx;val y=i/width*sy;(x*x-y*y)*.01f }
        val inside=BooleanArray(width*height) { i -> i%width in 1 until width-1 && i/width in 1 until height-1 }
        val boundary=expected.copyOf();for(i in boundary.indices)if(inside[i])boundary[i]=0f
        val result=solvePhotoHealingCorrection(width,height,inside,boundary,sx,sy)
        for(i in result.indices)assertEquals(expected[i],result[i],.01f)
    }
    @Test fun healingRequiresAnchorAndInvalidSolverBoundaryIsRejected()=runBlocking<Unit> {
        assertThrows(IllegalArgumentException::class.java) { PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.1f,-1,healing=true) }
        try { solvePhotoHealingCorrection(3,3,BooleanArray(9) { true },FloatArray(9));fail("境界を固定する必要があります") }
        catch(_:IllegalArgumentException) { }
    }
}
