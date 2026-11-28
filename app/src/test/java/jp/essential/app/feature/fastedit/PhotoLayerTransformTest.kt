package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoLayerTransformTest {
    @Test fun coordinateRoundTripRemainsContinuousOutsideEveryOrientation() {
        for(rotation in 0..3)for(mirror in listOf(false,true))for(flip in listOf(false,true))for(angle in listOf(-30f,0f,25f)) {
            val document=PhotoDocument(crop=PhotoRegion(.2f,.1f,.9f,.8f),rotation=rotation,mirror=mirror,flip=flip,straighten=angle)
            val geometry=PhotoDisplayGeometry(document,2f)
            for(point in listOf(PhotoPoint(-.5f,1.5f),PhotoPoint(.5f,.5f),PhotoPoint(1.8f,-.7f))) {
                val roundTrip=geometry.display(geometry.source(point))
                assertEquals(point.x,roundTrip.x,.00001f);assertEquals(point.y,roundTrip.y,.00001f)
            }
            assertEquals(if(mirror xor flip)-1f else 1f,geometry.rotationDirection,0f)
        }
    }
    @Test fun gestureUsesPixelAspectPivotAndActualClampedScale() {
        val pose=PhotoLayerPose(.7f,.5f,.5f,0f)
        val rotated=transformPhotoLayer(pose,PhotoPoint(.5f,.5f),PhotoPoint(.6f,.4f),1.5f,90f,2f)
        assertEquals(.6f,rotated.x,.00001f);assertEquals(1f,rotated.y,.00001f)
        assertEquals(.75f,rotated.scale,.00001f);assertEquals(90f,rotated.rotation,.00001f)
        val inverse=transformPhotoLayer(rotated,PhotoPoint(.6f,.4f),PhotoPoint(.5f,.5f),1/1.5f,-90f,2f)
        assertEquals(pose.x,inverse.x,.00001f);assertEquals(pose.y,inverse.y,.00001f)
        val clamped=transformPhotoLayer(pose.copy(scale=2f),PhotoPoint(.5f,.5f),PhotoPoint(.5f,.5f),10f,0f,2f)
        assertEquals(pose.x,clamped.x,0f);assertEquals(2f,clamped.scale,0f)
        val corners=pose.corners(2f,1f)
        assertEquals(.5f,corners[1].x-corners[0].x,.00001f)
        assertEquals(1f,corners[2].y-corners[1].y,.00001f)
        assertThrows(IllegalArgumentException::class.java) { transformPhotoLayer(pose,PhotoPoint(0f,0f),PhotoPoint(0f,0f),0f,0f,2f) }
    }
    @Test fun cornerKeepsOppositeAnchorAndReturnsToStartWithoutAccumulation() {
        val start=PhotoLayerPose(.5f,.5f,.2f,0f)
        val corners=start.corners(2f,1f);val anchor=corners[2]
        val expanded=photoCornerPose(start,anchor,corners[0],PhotoPoint(.3f,.1f),2f)
        assertEquals(.3f,expanded.scale,.00001f)
        assertEquals(.45f,expanded.x,.00001f);assertEquals(.4f,expanded.y,.00001f)
        val fixed=expanded.corners(2f,1f)[2]
        assertEquals(anchor.x,fixed.x,.00001f);assertEquals(anchor.y,fixed.y,.00001f)
        val returned=photoCornerPose(start,anchor,corners[0],corners[0],2f)
        assertEquals(start.scale,returned.scale,.00001f);assertEquals(start.x,returned.x,.00001f);assertEquals(start.y,returned.y,.00001f)
        val limited=photoCornerPose(start,anchor,corners[0],PhotoPoint(-100f,-100f),2f)
        assertEquals(2f,limited.scale,0f)
        val limitedAnchor=limited.corners(2f,1f)[2]
        assertEquals(anchor.x,limitedAnchor.x,.00001f);assertEquals(anchor.y,limitedAnchor.y,.00001f)
    }
}
