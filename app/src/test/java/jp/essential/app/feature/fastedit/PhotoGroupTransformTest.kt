package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoGroupTransformTest {
    @Test fun firstTransformAndClearingRetainLegacyLinkedMaskCoordinates() {
        val group=PhotoLayerGroup();val key="group:${group.id}";val aspect=1.5f
        val mask=PhotoLayerMask(PhotoRegion(.2f,.2f,.8f,.8f),linked=true,
            origin=PhotoMaskTransform(.4f,.45f,.8f,10f),pose=PhotoMaskTransform(.5f,.5f,1f,-5f))
        val document=PhotoDocument(groups=listOf(group),layerMasks=mapOf(key to mask))
        assertNull(PhotoLayer.Group(group).maskTransform(aspect))
        assertSame(document,document.withGroupTransform(key,null,aspect))
        val point=PhotoPoint(.45f,.4f);val anchor=PhotoMaskSampler(mask,aspect).point(point.x,point.y)
        val transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.6f,.55f,1f,12f))
        val changed=document.withGroupTransform(key,transform,aspect)
        val moved=transform.plane(aspect).point(point)
        val frame=PhotoLayer.Group(changed.groups.single()).maskTransform(aspect)
        val actual=PhotoMaskSampler(changed.layerMasks.getValue(key),aspect,frame).point(moved.x,moved.y)
        assertEquals(anchor.x,actual.x,.000002f);assertEquals(anchor.y,actual.y,.000002f)
        val cleared=changed.withGroupTransform(key,null,aspect)
        val restored=PhotoMaskSampler(cleared.layerMasks.getValue(key),aspect).point(point.x,point.y)
        assertEquals(anchor.x,restored.x,.000002f);assertEquals(anchor.y,restored.y,.000002f)
    }
    @Test fun unlinkedMasksAndChildrenAreNotChangedByGroupTransform() {
        val group=PhotoLayerGroup();val key="group:${group.id}";val stroke=PhotoStroke(listOf(PhotoPoint(.3f,.4f)),.1f,-1)
        val mask=PhotoLayerMask(PhotoRegion(.2f,.2f,.8f,.8f))
        val document=PhotoDocument(groups=listOf(group),strokes=listOf(stroke),parentGroups=mapOf("stroke:${stroke.id}" to key),layerMasks=mapOf(key to mask))
        val transformed=document.withGroupTransform(key,PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.6f,.6f,1f,0f)),1f)
        assertSame(document.strokes,transformed.strokes);assertSame(document.layerMasks,transformed.layerMasks);assertSame(document.parentGroups,transformed.parentGroups)
        assertSame(transformed,transformed.ungroupLayer(key))
    }
}
