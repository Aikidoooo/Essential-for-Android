package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoParentGeometryTest {
    private fun near(expected:PhotoPoint,actual:PhotoPoint) {
        assertEquals(expected.x,actual.x,.00001f);assertEquals(expected.y,actual.y,.00001f)
    }
    @Test fun nestedProjectionAndCroppedMirroredDisplayRoundTrip() {
        val aspect=1.5f
        val outer=PhotoLayerGroup(id="outer",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.6f,.4f,.8f,24f)))
        val inner=PhotoLayerGroup(id="inner",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.45f,.55f,1.1f,-13f,
            PhotoWarp(listOf(PhotoPoint(.1f,.05f),PhotoPoint(.85f,.15f),PhotoPoint(1f,.9f),PhotoPoint(0f,1f)),aspect))))
        val document=PhotoDocument(texts=listOf(PhotoText("文字",id="child")),groups=listOf(outer,inner),parentGroups=mapOf("text:child" to "group:inner","group:inner" to "group:outer"),
            crop=PhotoRegion(.1f,.15f,.9f,.85f),mirror=true,rotation=1)
        val plane=document.parentPlane("text:child",aspect)
        val geometry=PhotoDisplayGeometry(document,aspect,plane)
        val root=PhotoDisplayGeometry(document,aspect)
        for(point in listOf(PhotoPoint(.2f,.3f),PhotoPoint(.8f,.7f),PhotoPoint(-.2f,1.2f))) {
            val expected=outer.transform!!.plane(aspect).point(inner.transform!!.plane(aspect).point(point))
            near(expected,plane.point(point));near(root.display(expected),geometry.display(point))
            near(point,geometry.source(geometry.display(point)))
        }
        assertEquals(PhotoPlane.Identity,document.parentPlane("group:outer",aspect))
    }
    @Test fun localPointerSimilarityRetainsPivotAndSupportsReversal() {
        val pose=PhotoLayerPose(.4f,.5f,.5f,12f)
        val previous=listOf(PhotoPoint(.2f,.5f),PhotoPoint(.6f,.5f))
        val current=listOf(PhotoPoint(.5f,.1f),PhotoPoint(.5f,.9f))
        val moved=transformPhotoLayerPointers(pose,previous,current,2f)
        assertEquals(.5f,moved.x,.00001f);assertEquals(.5f,moved.y,.00001f)
        assertEquals(.5f,moved.scale,.00001f);assertEquals(102f,moved.rotation,.00001f)
        val restored=transformPhotoLayerPointers(moved,current,previous,2f)
        near(PhotoPoint(pose.x,pose.y),PhotoPoint(restored.x,restored.y))
        assertEquals(pose.rotation,restored.rotation,.00001f)
        val translated=transformPhotoLayerPointers(pose,listOf(PhotoPoint(.2f,.3f)),listOf(PhotoPoint(.3f,.2f)),2f)
        near(PhotoPoint(.5f,.4f),PhotoPoint(translated.x,translated.y))
    }
}
