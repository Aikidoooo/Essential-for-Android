package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoGroupGeometryTest {
    @Test fun emptyGroupUsesAStableIdentityCanvasFrame() {
        val group=PhotoLayerGroup(id="empty")
        val document=PhotoDocument(groups=listOf(group))
        val bounds=PhotoGroupGeometry.bounds(document,"group:empty",4f/3)
        assertEquals(PhotoRegion(),bounds)
        val transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(0f,0f,1f,0f)).initial(bounds)
        assertEquals(PhotoPoint(.25f,.75f),transform.plane(4f/3).point(PhotoPoint(.25f,.75f)))
    }

    @Test fun strokeBoundsAndIdentityPoseKeepContentInPlace() {
        val stroke=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.12f,-1)
        val group=PhotoLayerGroup(id="g")
        val key="group:g"
        val document=PhotoDocument(strokes=listOf(stroke),groups=listOf(group),parentGroups=mapOf("stroke:${stroke.id}" to key))
        val aspect=4f/3;val bounds=PhotoGroupGeometry.bounds(document,key,aspect)
        val expected=PhotoStrokeGeometry(stroke,aspect).initial.corners(aspect,PhotoStrokeGeometry(stroke,aspect).aspect)
        assertEquals(expected.minOf { it.x },bounds.left,.00001f);assertEquals(expected.maxOf { it.x },bounds.right,.00001f)
        assertEquals(expected.minOf { it.y },bounds.top,.00001f);assertEquals(expected.maxOf { it.y },bounds.bottom,.00001f)
        val transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(0f,0f,1f,0f)).initial(bounds)
        val plane=transform.plane(aspect)
        for(point in expected) {
            val actual=plane.point(point)
            assertEquals(point.x,actual.x,.00001f);assertEquals(point.y,actual.y,.00001f)
        }
    }
    @Test fun nestedGroupBoundsFollowItsProjectiveTransform() {
        val inner=PhotoLayerGroup(id="inner",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.6f,.4f,.5f,15f,
            PhotoWarp(listOf(PhotoPoint(.1f,.1f),PhotoPoint(.9f,0f),PhotoPoint(1f,.9f),PhotoPoint(0f,1f)),4f/3))))
        val outer=PhotoLayerGroup(id="outer")
        val stroke=PhotoStroke(listOf(PhotoPoint(.25f,.3f),PhotoPoint(.75f,.7f)),.02f,-1)
        val document=PhotoDocument(strokes=listOf(stroke),groups=listOf(inner,outer),parentGroups=mapOf("stroke:${stroke.id}" to "group:inner","group:inner" to "group:outer"))
        val aspect=4f/3;val child=PhotoStrokeGeometry(stroke,aspect).initial.corners(aspect,PhotoStrokeGeometry(stroke,aspect).aspect)
        val projected=child.map(inner.transform!!.plane(aspect)::point)
        val bounds=PhotoGroupGeometry.bounds(document,"group:outer",aspect)
        assertEquals(projected.minOf { it.x },bounds.left,.00001f);assertEquals(projected.maxOf { it.x },bounds.right,.00001f)
        assertEquals(projected.minOf { it.y },bounds.top,.00001f);assertEquals(projected.maxOf { it.y },bounds.bottom,.00001f)
    }
}
