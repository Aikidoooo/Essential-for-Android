package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoSelectedStrokeTest {
    @Test fun paintEraseAndCloneKeepCapturedSelectionWhenCurrentSelectionChanges() {
        val shape=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f),feather=.05f,outputInverted=true)
        val original=PhotoDocument(selectionMask=shape)
        for(stroke in listOf(PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.1f,-1),
            PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.1f,-1,erase=true),
            PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.1f,-1,cloneSource=PhotoPoint(.2f,.2f)))) {
            val painted=original.appendSelectedStroke(stroke)
            val cleared=painted.applyPhotoSelection(PhotoSelectionCommand.Clear)
            assertEquals(shape,cleared.layerMasks["stroke:${stroke.id}"])
            assertTrue(original.strokes.isEmpty());assertTrue(original.layerMasks.isEmpty())
        }
        val plain=PhotoDocument().appendSelectedStroke(PhotoStroke(emptyList(),.1f,-1))
        assertTrue(plain.layerMasks.isEmpty())
    }
}
