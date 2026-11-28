package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoRegionalSelectionTest {
    @Test fun clearingSelectionFreezesOldRegionalAndCutoutIndependently() {
        val original=PhotoDocument(selection=PhotoRegion(.13f,.17f,.81f,.89f),subject=PhotoAdjustments(brightness=.2f),removeBackground=true)
        val cleared=original.copy(selection=null).preservePhotoEditRegionsFrom(original)
        assertTrue(cleared.regionalCaptured);assertTrue(cleared.cutoutCaptured)
        assertEquals(original.selection,cleared.regionalRectangle)
        val adjustment=PhotoAdjustments(exposure=.25f)
        val edited=cleared.withPhotoRegionalAdjustments(PhotoTarget.Background,adjustment)
        assertEquals(cleared.copy(background=adjustment),edited)
        assertFalse(original.regionalCaptured)
        assertFalse(PhotoDocument().copy(selectionMask=PhotoLayerMask()).preservePhotoRegionalFrom(PhotoDocument()).regionalCaptured)
    }
    @Test fun explicitRetargetAndGlobalAdjustmentKeepDifferentResponsibilities() {
        val original=PhotoDocument(selectionMask=PhotoLayerMask()).capturePhotoRegionalSelection()
        val changed=original.copy(selectionMask=null,selection=PhotoRegion(0f,0f,.5f,1f))
        val global=changed.withPhotoRegionalAdjustments(PhotoTarget.All,PhotoAdjustments(exposure=.5f))
        assertEquals(original.regionalMask,global.regionalMask)
        val retargeted=changed.withPhotoRegionalAdjustments(PhotoTarget.Background,PhotoAdjustments(exposure=-.5f))
        assertEquals(changed.selection,retargeted.regionalRectangle);assertNull(retargeted.regionalMask)
        assertNull(PhotoDocument().capturePhotoRegionalSelection().regionalRectangle)
    }
}
