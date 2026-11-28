package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoLayerMaskTest {
    @Test fun rectangleInvertDensityAndFeatherHaveContinuousCoverage() {
        val mask=PhotoLayerMask(PhotoRegion(.25f,.25f,.75f,.75f))
        assertEquals(1f,mask.coverage(.5f,.5f),0f)
        assertEquals(0f,mask.coverage(.1f,.5f),0f)
        assertEquals(1f,mask.copy(inverted=true).coverage(.1f,.5f),0f)
        assertEquals(1f,mask.copy(density=0f).coverage(.1f,.5f),0f)
        assertEquals(.6f,mask.copy(density=.4f).coverage(.1f,.5f),.0001f)
        val soft=mask.copy(feather=.1f)
        assertEquals(.5f,soft.coverage(.25f,.5f),.0001f)
        assertTrue(soft.coverage(.24f,.5f)<soft.coverage(.26f,.5f))
        assertTrue(soft.coverage(.3f,.5f,2f)>soft.coverage(.3f,.5f,1f))
    }
    @Test fun adjustmentMixKeepsAlphaAndCorrectBlendEndpoints() {
        val original=0x80102030.toInt();val adjusted=0xFFA0B0C0.toInt()
        assertEquals(original,blendPhotoAdjustment(original,adjusted,0f,PhotoBlendMode.Normal))
        assertEquals(0x80A0B0C0.toInt(),blendPhotoAdjustment(original,adjusted,1f,PhotoBlendMode.Normal))
        assertEquals(0x80586878.toInt(),blendPhotoAdjustment(original,adjusted,.5f,PhotoBlendMode.Normal))
        for(mode in PhotoBlendMode.entries)assertEquals(128,blendPhotoAdjustment(original,adjusted,.7f,mode) ushr 24)
    }
    @Test fun adjustmentDuplicationRetainsIndependentMaskAndOrder() {
        val layer=PhotoAdjustmentLayer(id="adjust")
        val mask=PhotoLayerMask(PhotoRegion(.2f,.1f,.6f,.9f),feather=.1f)
        val document=PhotoDocument(adjustmentLayers=listOf(layer),layerMasks=mapOf("adjustment:adjust" to mask))
        val duplicate=document.duplicateLayer(PhotoLayer.Adjustment(layer))
        assertEquals(2,duplicate.adjustmentLayers.size)
        assertEquals(2,duplicate.layerMasks.size)
        assertEquals(mask,duplicate.layerMasks[duplicate.layers().last().key])
        assertNotEquals(layer.id,duplicate.adjustmentLayers.last().id)
        val removed=duplicate.removeLayer(duplicate.layers().first())
        assertEquals(1,removed.adjustmentLayers.size);assertEquals(1,removed.layerMasks.size)
        assertEquals(1,document.adjustmentLayers.size)
    }
    @Test fun malformedMaskBoundsAndNonFiniteValuesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(PhotoRegion(.8f,0f,.2f,1f)) }
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(feather=Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(density=1.1f) }
    }
    @Test fun transparentMultiplyRetainsDestinationAndUnionAlpha() {
        assertEquals(0xFF0000FF.toInt(),compositePhotoMultiply(0xFF0000FF.toInt(),0))
        assertEquals(0xFF00007F.toInt(),compositePhotoMultiply(0xFF0000FF.toInt(),0x80FF0000.toInt()))
        assertEquals(0x80FF0000.toInt(),compositePhotoMultiply(0,0x80FF0000.toInt()))
    }
}
