package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoPolygonTest {
    private val triangle=listOf(PhotoPoint(.1f,.1f),PhotoPoint(.9f,.1f),PhotoPoint(.1f,.9f))
    @Test fun triangleConcavityWindingAndRepeatedVerticesUseEvenOddCoverage() {
        val mask=PhotoLayerMask(polygon=triangle)
        assertEquals(1f,mask.coverage(.2f,.2f),0f);assertEquals(0f,mask.coverage(.8f,.8f),0f)
        assertEquals(1f,mask.coverage(.5f,.5f),0f)
        for(x in 0..10)for(y in 0..10)assertEquals(mask.coverage(x/10f,y/10f),mask.copy(polygon=triangle.reversed()+triangle.last()).coverage(x/10f,y/10f),0f)
        val concave=listOf(PhotoPoint(.1f,.1f),PhotoPoint(.9f,.1f),PhotoPoint(.9f,.4f),PhotoPoint(.4f,.4f),PhotoPoint(.4f,.9f),PhotoPoint(.1f,.9f))
        assertEquals(0f,PhotoLayerMask(polygon=concave).coverage(.7f,.7f),0f)
        assertEquals(1f,PhotoLayerMask(polygon=concave).coverage(.2f,.7f),0f)
    }
    @Test fun featherDensityInverseAndLinkedTranslationShareExistingMaskRules() {
        val mask=PhotoLayerMask(polygon=triangle,feather=.05f)
        assertEquals(.5f,mask.coverage(.5f,.1f,2f),.0001f)
        assertTrue(mask.coverage(.5f,.12f,2f)>.5f);assertTrue(mask.coverage(.5f,.08f,2f)<.5f)
        assertEquals(.25f,mask.copy(feather=0f,density=.75f).coverage(.8f,.8f),0f)
        assertEquals(1f,mask.copy(feather=0f,inverted=true).coverage(.8f,.8f),0f)
        val origin=PhotoMaskTransform(.5f,.5f,1f,0f);val current=origin.copy(x=.75f)
        val linked=PhotoMaskSampler(mask.copy(feather=0f,linked=true,origin=origin,pose=origin),1f,current)
        assertEquals(1f,linked.coverage(.45f,.2f),0f);assertEquals(0f,linked.coverage(.2f,.2f),0f)
    }
    @Test fun polygonLimitsRejectMalformedShapesAndLegacyRectangleStillWorks() {
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(polygon=triangle.take(2)) }
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(polygon=List(129) { triangle[it%3] }) }
        val legacy=PhotoLayerMask(PhotoRegion(.2f,.2f,.6f,.6f))
        assertEquals(1f,legacy.coverage(.3f,.3f),0f);assertEquals(0f,legacy.coverage(.8f,.8f),0f)
    }
}
