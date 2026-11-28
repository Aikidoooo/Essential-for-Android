package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoEllipseMaskTest {
    @Test fun ellipseHasCurvedCornersAndPreservesRectangleDefault() {
        val rectangle=PhotoLayerMask(PhotoRegion(.2f,.25f,.8f,.75f))
        val ellipse=rectangle.copy(shape=PhotoMaskShape.Ellipse)
        assertEquals(1f,ellipse.coverage(.5f,.5f),0f)
        assertEquals(1f,ellipse.coverage(.8f,.5f),.00001f)
        assertEquals(0f,ellipse.coverage(.21f,.26f),0f)
        assertEquals(1f,rectangle.coverage(.21f,.26f),0f)
        assertEquals(0f,ellipse.coverage(.9f,.5f),0f)
    }
    @Test fun featherAndInverseDensityKeepPhysicalAspectAndBounds() {
        val ellipse=PhotoLayerMask(PhotoRegion(.25f,0f,.75f,1f),feather=.05f,shape=PhotoMaskShape.Ellipse)
        assertEquals(.5f,ellipse.coverage(.75f,.5f,2f),.00001f)
        assertEquals(ellipse.coverage(.74f,.5f,2f),ellipse.coverage(.5f,.98f,2f),.00001f)
        assertEquals(.25f,ellipse.copy(feather=0f,density=.75f).coverage(.9f,.9f),0f)
        assertEquals(1f,ellipse.copy(feather=0f,inverted=true).coverage(.9f,.9f),0f)
        assertEquals(1f,ellipse.copy(enabled=false).coverage(.9f,.9f),0f)
    }
    @Test fun linkedRotationAndPolygonOverrideUseSameAnchor() {
        val origin=PhotoMaskTransform(.5f,.5f,1f,0f)
        val ellipse=PhotoLayerMask(PhotoRegion(.1f,.3f,.5f,.7f),shape=PhotoMaskShape.Ellipse,linked=true,origin=origin,pose=origin)
        val sampler=PhotoMaskSampler(ellipse,2f,origin.copy(rotation=90f))
        assertEquals(1f,sampler.coverage(.5f,.1f),0f);assertEquals(0f,sampler.coverage(.3f,.5f),0f)
        val polygon=ellipse.copy(linked=false,origin=null,pose=null,polygon=listOf(PhotoPoint(0f,0f),PhotoPoint(1f,0f),PhotoPoint(0f,1f)))
        assertEquals(1f,polygon.coverage(.1f,.1f),0f)
    }
}
