package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoMaskBrushModelTest {
    @Test fun linkedCoordinateRoundTripKeepsBrushLocation() {
        val origin=PhotoMaskTransform(.5f,.4f,.8f,-25f)
        val current=PhotoMaskTransform(.7f,.6f,.4f,80f)
        val mask=PhotoLayerMask().withLink(true,origin,1.7f)
        val sampler=PhotoMaskSampler(mask,1.7f,current)
        for(y in 0..8)for(x in 0..8) {
            val point=sampler.point(x/8f,y/8f)
            val canvas=sampler.canvasPoint(point.x,point.y)
            assertEquals(x/8f,canvas.x,.00001f);assertEquals(y/8f,canvas.y,.00001f)
        }
        assertEquals(2f,sampler.anchorScale,0f)
    }
    @Test fun brushBoundsAndDuplicatedMasksRetainIndependentHistory() {
        val stroke=PhotoMaskBrushStroke(listOf(PhotoPoint(.3f,.4f)),.1f,.6f,.8f,true)
        val image=PhotoText("文字",id="text")
        val mask=PhotoLayerMask(brushes=listOf(stroke))
        val initial=PhotoDocument(texts=listOf(image),layerMasks=mapOf("text:text" to mask))
        val duplicate=initial.duplicateLayer(PhotoLayer.Text(image))
        assertEquals(2,duplicate.layerMasks.size)
        assertEquals(listOf(stroke),duplicate.layerMasks[duplicate.layers().last().key]!!.brushes)
        val cleared=duplicate.copy(layerMasks=duplicate.layerMasks+("text:text" to mask.copy(brushes=emptyList())))
        assertEquals(1,initial.layerMasks.getValue("text:text").brushes.size)
        assertTrue(cleared.layerMasks.getValue("text:text").brushes.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskBrushStroke(emptyList(),.1f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskBrushStroke(listOf(PhotoPoint(0f,0f)),0f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoMaskBrushStroke(listOf(PhotoPoint(0f,0f)),.1f,hardness=2f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoLayerMask(brushes=List(513) { stroke }) }
    }
}