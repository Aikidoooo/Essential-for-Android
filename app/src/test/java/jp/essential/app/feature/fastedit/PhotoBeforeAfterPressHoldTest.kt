package jp.essential.app.feature.fastedit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoBeforeAfterPressHoldTest {
    @Test fun pressComparisonOnlyStartsOnReadyUnobstructedViewCanvas() {
        assertTrue(photoBeforeAfterPressEnabled(isViewMode=true,isBusy=false,hasSource=true,isPreviewCurrent=true,isPinnedComparison=false,hasOverlay=false))
        assertFalse(photoBeforeAfterPressEnabled(isViewMode=false,isBusy=false,hasSource=true,isPreviewCurrent=true,isPinnedComparison=false,hasOverlay=false))
        assertFalse(photoBeforeAfterPressEnabled(isViewMode=true,isBusy=true,hasSource=true,isPreviewCurrent=true,isPinnedComparison=false,hasOverlay=false))
        assertFalse(photoBeforeAfterPressEnabled(isViewMode=true,isBusy=false,hasSource=false,isPreviewCurrent=true,isPinnedComparison=false,hasOverlay=false))
        assertFalse(photoBeforeAfterPressEnabled(isViewMode=true,isBusy=false,hasSource=true,isPreviewCurrent=false,isPinnedComparison=false,hasOverlay=false))
        assertFalse(photoBeforeAfterPressEnabled(isViewMode=true,isBusy=false,hasSource=true,isPreviewCurrent=true,isPinnedComparison=true,hasOverlay=false))
        assertFalse(photoBeforeAfterPressEnabled(isViewMode=true,isBusy=false,hasSource=true,isPreviewCurrent=true,isPinnedComparison=false,hasOverlay=true))
    }

    @Test fun heldComparisonIsTemporaryAndPreservesPinnedComparison() {
        assertFalse(photoBeforeAfterShowsOriginal(isPinnedComparison=false,isHeld=false))
        assertTrue(photoBeforeAfterShowsOriginal(isPinnedComparison=false,isHeld=true))
        assertTrue(photoBeforeAfterShowsOriginal(isPinnedComparison=true,isHeld=false))
        assertTrue(photoBeforeAfterShowsOriginal(isPinnedComparison=true,isHeld=true))
    }
}
