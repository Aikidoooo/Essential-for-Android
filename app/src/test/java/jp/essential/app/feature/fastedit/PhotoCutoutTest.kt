package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoCutoutTest {
    @Test fun explicitCaptureIsIndependentAndReapplyingUsesCurrentSelection() {
        val left=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f),density=.6f)
        val first=PhotoDocument(selectionMask=left).capturePhotoCutout()
        val changed=first.copy(selectionMask=PhotoLayerMask())
        assertEquals(left,changed.cutoutMask)
        assertTrue(changed.cutoutCaptured)
        assertEquals(PhotoLayerMask(),changed.capturePhotoCutout().cutoutMask)
        assertNull(PhotoDocument().capturePhotoCutout().cutoutMask)
    }
    @Test fun legacySelectionIsFrozenOnlyWhenSelectionChangesAndUndoCanKeepOriginal() {
        val region=PhotoRegion(0f,0f,.5f,1f)
        val original=PhotoDocument(selection=region,removeBackground=true)
        assertSame(original,original.preservePhotoCutoutFrom(original))
        val cleared=original.copy(selection=null).preservePhotoCutoutFrom(original)
        assertEquals(PhotoLayerMask(region),cleared.cutoutMask)
        assertTrue(cleared.cutoutCaptured);assertFalse(original.cutoutCaptured)
        assertTrue(cleared.cutoutLegacyRectangle)
        assertTrue(original.capturePhotoCutout().cutoutLegacyRectangle)
        assertFalse(cleared.copy(selectionMask=PhotoLayerMask()).capturePhotoCutout().cutoutLegacyRectangle)
        val disabled=original.copy(selection=null,removeBackground=false).preservePhotoCutoutFrom(original)
        assertFalse(disabled.cutoutCaptured)
    }
}
