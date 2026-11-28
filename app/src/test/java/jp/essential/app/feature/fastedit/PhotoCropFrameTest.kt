package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoCropFrameTest {
    @Test fun freeCropKeepsGrabOffsetAndMovementReversesAtEdges() {
        val region=PhotoRegion(.2f,.3f,.7f,.8f);val origin=PhotoPoint(.69f,.79f)
        val corner=dragPhotoCropFrame(region,2,origin,PhotoPoint(.79f,.89f),1.5f,0,null)
        assertEquals(.8f,corner.right,.00001f);assertEquals(.9f,corner.bottom,.00001f)
        val moved=dragPhotoCropFrame(region,-1,PhotoPoint(.4f,.5f),PhotoPoint(20f,-20f),1.5f,0,1f)
        assertEquals(1f,moved.right,0f);assertEquals(0f,moved.top,0f)
        assertEquals(.5f,moved.right-moved.left,.00001f)
        assertEquals(region,dragPhotoCropFrame(region,-1,origin,origin,1.5f,0,null))
    }
    @Test fun lockedCornerProjectsInPhysicalCoordinatesAndClampsWithoutChangingRatio() {
        val region=PhotoRegion(.2f,.1f,.6f,.9f);val origin=PhotoPoint(.6f,.9f)
        val moved=dragPhotoCropFrame(region,2,origin,PhotoPoint(.8f,1f),2f,0,1f)
        assertEquals(.2f,moved.left,0f);assertEquals(.1f,moved.top,0f)
        assertEquals(.65f,moved.right,.00001f);assertEquals(1f,moved.bottom,.00001f)
        assertEquals(1f,(moved.right-moved.left)*2/(moved.bottom-moved.top),.00001f)
        val restored=dragPhotoCropFrame(region,2,origin,origin,2f,0,1f)
        assertEquals(region.right,restored.right,.00001f);assertEquals(region.bottom,restored.bottom,.00001f)
    }
    @Test fun everyLockedHandleKeepsRotatedOutputRatioForCrossingAndBoundaryDrags() {
        val aspect=1.5f;val ratio=16f/9;val region=photoAspectCrop(PhotoRegion(.1f,.15f,.9f,.85f),aspect,ratio,1)
        val handles=photoMaskFrameHandles(region)
        for(index in handles.indices)for(target in listOf(PhotoPoint(-10f,10f),PhotoPoint(10f,-10f),handles[index])) {
            val result=dragPhotoCropFrame(region,index,handles[index],target,aspect,1,ratio)
            assertTrue(result.left>=-.000001 && result.top>=-.000001 && result.right<=1.000001 && result.bottom<=1.000001)
            assertTrue(result.right>result.left && result.bottom>result.top)
            assertEquals(ratio,(result.bottom-result.top)/((result.right-result.left)*aspect),.0002f)
        }
    }
    @Test fun lockedEdgesKeepOppositeEdgeAndPerpendicularCenter() {
        val region=PhotoRegion(.2f,.2f,.6f,.6f)
        val top=dragPhotoCropFrame(region,4,PhotoPoint(.4f,.2f),PhotoPoint(.7f,.1f),1f,0,1f)
        assertEquals(.6f,top.bottom,0f);assertEquals(.4f,(top.left+top.right)/2,.00001f)
        assertEquals(.1f,top.top,.00001f);assertEquals(.15f,top.left,.00001f)
        val right=dragPhotoCropFrame(region,5,PhotoPoint(.6f,.4f),PhotoPoint(.8f,.8f),1f,0,1f)
        assertEquals(.2f,right.left,0f);assertEquals(.4f,(right.top+right.bottom)/2,.00001f)
        assertThrows(IllegalArgumentException::class.java) { dragPhotoCropFrame(region,0,PhotoPoint(0f,0f),PhotoPoint(0f,0f),1f,0,Float.NaN) }
    }
}
