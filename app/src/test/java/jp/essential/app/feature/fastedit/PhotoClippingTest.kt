package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoClippingTest {
    private val base=PhotoText("基底",id="base")
    private val upper=PhotoText("上層",id="upper")
    private val adjustment=PhotoAdjustmentLayer(id="adjustment")
    @Test fun adjacentMixedLayersShareBaseAndReleaseWithoutRebindingAfterDeletion() {
        val document=PhotoDocument(texts=listOf(base,upper),adjustmentLayers=listOf(adjustment))
            .clipLayer("text:upper",true).clipLayer("adjustment:adjustment",true)
        assertEquals(listOf(listOf("text:base","text:upper","adjustment:adjustment")),document.clippingGroups().map { group -> group.map { it.key } })
        val removed=document.removeLayer(PhotoLayer.Text(base))
        assertTrue(removed.clippedLayers.isEmpty())
        assertEquals(2,removed.clippingGroups().size)
        assertFalse(document.canClipLayer("text:base"))
        assertFalse(document.clipLayer("text:upper",false).isLayerClipped("text:upper"))
    }
    @Test fun reorderDuplicateAndUnsupportedBaseKeepDeterministicGroups() {
        val document=PhotoDocument(texts=listOf(base,upper)).clipLayer("text:upper",true)
        val duplicate=document.duplicateLayer(PhotoLayer.Text(upper))
        assertEquals(3,duplicate.clippingGroups().single().size)
        assertTrue(duplicate.texts.last().id!=upper.id)
        val reordered=document.moveLayer("text:upper",-1)
        assertFalse(reordered.isLayerClipped("text:upper"))
        assertEquals(2,reordered.clippingGroups().size)
        val unsupported=PhotoDocument(texts=listOf(upper),adjustmentLayers=listOf(adjustment),layerOrder=listOf("adjustment:adjustment","text:upper"))
        assertEquals(unsupported,unsupported.clipLayer("text:upper",true))
    }
    @Test fun clippedCompositingPreservesBaseAlphaAcrossStackAndAllModes() {
        val basePixel=0x406080a0
        for(mode in PhotoBlendMode.entries) {
            val mixed=compositePhotoClipped(basePixel,0x80c04020.toInt(),mode)
            assertEquals(64,mixed ushr 24)
            assertEquals(64,compositePhotoClipped(mixed,0xffabcdef.toInt(),mode) ushr 24)
        }
        assertEquals(0,compositePhotoClipped(0,0xffff0000.toInt(),PhotoBlendMode.Normal))
        assertEquals(basePixel,compositePhotoClipped(basePixel,0x00ffffff,PhotoBlendMode.Normal))
        assertEquals(0x40c04020,compositePhotoClipped(basePixel,0xffc04020.toInt(),PhotoBlendMode.Normal))
        assertEquals(basePixel,compositePhotoClipped(basePixel,0x00c04020,PhotoBlendMode.Dissolve))
        assertEquals(0x40c04020,compositePhotoClipped(basePixel,0xffc04020.toInt(),PhotoBlendMode.Dissolve))
    }
}
