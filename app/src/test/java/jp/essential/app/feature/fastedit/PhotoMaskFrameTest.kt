package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoMaskFrameTest {
    private val region=PhotoRegion(.2f,.3f,.7f,.8f)
    @Test fun movementPreservesSizeClampsEdgesAndReversesFromBaseline() {
        val origin=PhotoPoint(.45f,.55f)
        val moved=dragPhotoMaskFrame(region,-1,origin,PhotoPoint(.55f,.6f))
        assertEquals(.3f,moved.left,.00001f);assertEquals(.35f,moved.top,.00001f)
        assertEquals(.5f,moved.right-moved.left,.00001f)
        val edge=dragPhotoMaskFrame(region,-1,origin,PhotoPoint(100f,-100f))
        assertEquals(.5f,edge.left,.00001f);assertEquals(1f,edge.right,0f);assertEquals(0f,edge.top,0f)
        assertEquals(region,dragPhotoMaskFrame(region,-1,origin,origin))
    }
    @Test fun cornerAndEdgeKeepOppositeAnchorAndDoNotInvertAtCrossing() {
        val corner=dragPhotoMaskFrame(region,2,PhotoPoint(.7f,.8f),PhotoPoint(.9f,.95f))
        assertEquals(region.left,corner.left,0f);assertEquals(region.top,corner.top,0f)
        assertEquals(.9f,corner.right,.00001f);assertEquals(.95f,corner.bottom,.00001f)
        val edge=dragPhotoMaskFrame(region,4,PhotoPoint(.45f,.3f),PhotoPoint(.7f,.9f))
        assertEquals(region.left,edge.left,0f);assertEquals(region.right,edge.right,0f)
        assertEquals(.005f,edge.bottom-edge.top,.00001f)
        assertEquals(region,dragPhotoMaskFrame(region,4,PhotoPoint(.45f,.3f),PhotoPoint(.45f,.3f)))
    }
    @Test fun allHandlesAndThinSavedFramesStayValid() {
        assertEquals(8,photoMaskFrameHandles(region).size)
        val thin=PhotoRegion(.5f,.5f,.5001f,.5001f)
        for(handle in -1..7) {
            val value=dragPhotoMaskFrame(thin,handle,PhotoPoint(.5f,.5f),PhotoPoint(-100f,100f))
            assertTrue(value.left>=0 && value.top>=0 && value.right<=1 && value.bottom<=1)
            assertTrue(value.right>value.left && value.bottom>value.top)
        }
    }
}
