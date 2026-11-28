package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoStrokeTransformTest {
    private val stroke=PhotoStroke(listOf(PhotoPoint(.3f,.35f),PhotoPoint(.65f,.6f)),.08f,-1,cloneSource=PhotoPoint(.1f,.2f),cloneHardness=.4f)
    @Test fun poseMapsReferenceCornersAndKeepsSourceDataAndNoOp() {
        for(aspect in listOf(.6f,1f,1.5f)) {
            val geometry=PhotoStrokeGeometry(stroke,aspect)
            assertSame(stroke,geometry.withPose(geometry.initial))
            val warp=PhotoWarp(listOf(PhotoPoint(.1f,.1f),PhotoPoint(1f,-.1f),PhotoPoint(.9f,1f),PhotoPoint(-.1f,.9f)),geometry.aspect)
            val pose=geometry.initial.copy(x=.55f,y=.48f,scale=geometry.initial.scale*1.3f,rotation=27f,warp=warp)
            val changed=geometry.withPose(pose)
            assertSame(stroke.points,changed.points);assertEquals(stroke.cloneSource,changed.cloneSource);assertEquals(stroke.width,changed.width,0f)
            val b=geometry.bounds
            val original=listOf(PhotoPoint(b.left,b.top),PhotoPoint(b.right,b.top),PhotoPoint(b.right,b.bottom),PhotoPoint(b.left,b.bottom))
            val expected=pose.corners(aspect,geometry.aspect)
            original.forEachIndexed { index,point ->
                val actual=changed.transform!!.plane(aspect).point(point)
                assertEquals(expected[index].x,actual.x,.000002f);assertEquals(expected[index].y,actual.y,.000002f)
            }
            val edited=changed.copy(width=.3f,cloneHardness=.8f)
            val reopened=PhotoStrokeGeometry(edited,aspect)
            assertEquals(geometry.bounds,reopened.bounds);assertEquals(pose,reopened.initial)
            assertSame(edited,reopened.withPose(reopened.initial))
        }
    }
    @Test fun linkedMaskKeepsItsOriginalCoordinatesThroughFreezeAndRelink() {
        val aspect=1.5f;val geometry=PhotoStrokeGeometry(stroke,aspect)
        val pose=geometry.initial.copy(x=.6f,rotation=18f,warp=PhotoWarp(listOf(PhotoPoint(.1f,0f),PhotoPoint(.9f,.1f),PhotoPoint(1.1f,1f),PhotoPoint(0f,.9f)),geometry.aspect))
        val transformed=geometry.withPose(pose)
        val frame=PhotoLayer.Stroke(transformed).maskTransform(aspect)!!
        val mask=PhotoLayerMask(PhotoRegion(.2f,.2f,.8f,.8f)).withLink(true,PhotoLayer.Stroke(stroke).maskTransform(aspect)!!,aspect)
        val frozen=mask.withLink(false,frame,aspect);val relinked=frozen.withLink(true,frame,aspect)
        val point=PhotoPoint(.4f,.4f);val moved=transformed.transform!!.plane(aspect).point(point)
        for(value in listOf(mask,frozen,relinked)) {
            val actual=PhotoMaskSampler(value,aspect,frame).point(moved.x,moved.y)
            assertEquals(point.x,actual.x,.000002f);assertEquals(point.y,actual.y,.000002f)
        }
    }
    @Test fun malformedReferenceBoundsAndPoseAreRejected() {
        val pose=PhotoLayerPose(.5f,.5f,.4f,0f)
        assertThrows(IllegalArgumentException::class.java) { PhotoStrokeTransform(PhotoRegion(.4f,.4f,.4f,.8f),pose) }
        assertThrows(IllegalArgumentException::class.java) { PhotoStrokeTransform(PhotoRegion(),pose.copy(scale=0f)) }
        assertThrows(IllegalArgumentException::class.java) { PhotoStrokeTransform(PhotoRegion(),pose.copy(x=Float.NaN)) }
        assertThrows(IllegalArgumentException::class.java) { PhotoStrokeTransform(PhotoRegion(),pose.copy(x=2e6f)) }
    }
}
