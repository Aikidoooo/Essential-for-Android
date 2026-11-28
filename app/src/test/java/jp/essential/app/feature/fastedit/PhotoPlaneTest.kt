package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoPlaneTest {
    private fun near(a:PhotoPoint,b:PhotoPoint) { assertEquals(a.x,b.x,.00001f);assertEquals(a.y,b.y,.00001f) }
    @Test fun arbitraryConvexQuadCornersAndInteriorRoundTripAcrossAspectRatios() {
        val corners=listOf(PhotoPoint(.1f,.2f),PhotoPoint(.9f,-.1f),PhotoPoint(1.2f,1.1f),PhotoPoint(-.2f,.8f))
        for(aspect in listOf(.5f,1f,2f)) {
            val warp=PhotoWarp(corners,aspect);val plane=warp.unitPlane()
            for(index in 0..3)near(corners[index],plane.point(PhotoWarp.UnitCorners[index]))
            val inverse=plane.inverse()
            for(x in 0..10)for(y in 0..10) {
                val point=PhotoPoint(x/10f,y/10f);near(point,inverse.point(plane.point(point)))
            }
            val identity=PhotoWarp(PhotoWarp.UnitCorners,aspect).localPlane(1.7f)
            near(PhotoPoint(.3f,-.2f),identity.point(PhotoPoint(.3f,-.2f)))
        }
    }
    @Test fun matrixCompositionUsesSourceAspectAndRejectsCollapsedQuads() {
        val first=PhotoPlane.affine(.3f,.6f,.8f,35f,1.7f)
        val second=PhotoPlane.affine(.7f,.2f,.4f,-17f,1.7f)
        val point=PhotoPoint(.2f,.8f)
        near(point,first.inverse().point(first.point(point)))
        near(first.point(second.point(point)),(first*second).point(point))
        assertThrows(IllegalArgumentException::class.java) { PhotoWarp(listOf(PhotoPoint(0f,0f),PhotoPoint(1f,1f),PhotoPoint(1f,0f),PhotoPoint(0f,1f)),1f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoPlane(List(9) { 0.0 }).inverse() }
    }
}
