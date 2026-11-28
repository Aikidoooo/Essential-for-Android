package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoWarpGestureTest {
    private val start=PhotoLayerPose(.5f,.5f,.6f,0f)
    private fun target(dx:Float,dy:Float):PhotoPoint {
        val point=start.corners(1f,1f)[0]
        return PhotoPoint(point.x+dx*start.scale,point.y+dy*start.scale)
    }
    @Test fun threeModesHaveDistinctCornerConstraintsAndNoOpKeepsOriginal() {
        val corner=start.corners(1f,1f)[0]
        assertSame(start,photoWarpCornerPose(start,0,corner,1f,1f,PhotoTransformMode.Distort))
        val distorted=photoWarpCornerPose(start,0,target(.1f,.15f),1f,1f,PhotoTransformMode.Distort).warp!!
        assertEquals(.1f,distorted.corners[0].x,.00001f);assertEquals(.15f,distorted.corners[0].y,.00001f)
        assertEquals(PhotoWarp.UnitCorners.drop(1),distorted.corners.drop(1))
        val perspective=photoWarpCornerPose(start,0,target(.1f,.15f),1f,1f,PhotoTransformMode.Perspective,PhotoWarpAxis.Horizontal).warp!!
        assertEquals(.1f,perspective.corners[0].x,.00001f);assertEquals(.9f,perspective.corners[1].x,.00001f)
        assertEquals(0f,perspective.corners[0].y,0f)
        val skew=photoWarpCornerPose(start,0,target(.1f,.15f),1f,1f,PhotoTransformMode.Skew,PhotoWarpAxis.Vertical).warp!!
        assertEquals(.15f,skew.corners[0].y,.00001f);assertEquals(1.15f,skew.corners[3].y,.00001f)
        assertEquals(0f,skew.corners[0].x,0f)
    }
    @Test fun invalidCrossingStaysConvexAndReversalUsesAbsoluteStartWhileUniformMotionKeepsWarp() {
        val clamped=photoWarpCornerPose(start,0,target(2f,2f),1f,1f,PhotoTransformMode.Distort)
        assertNotNull(clamped.warp)
        assertTrue(clamped.warp!!.corners[0].x<1f)
        val reversed=photoWarpCornerPose(start,0,target(-.1f,-.1f),1f,1f,PhotoTransformMode.Distort)
        assertEquals(-.1f,reversed.warp!!.corners[0].x,.00001f)
        val moved=transformPhotoLayer(reversed,PhotoPoint(.5f,.5f),PhotoPoint(.6f,.7f),1.1f,20f,1f)
        assertEquals(reversed.warp,moved.warp)
    }
}
