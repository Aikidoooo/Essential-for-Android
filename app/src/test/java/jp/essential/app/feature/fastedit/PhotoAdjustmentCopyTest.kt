package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoAdjustmentCopyTest {
    @Test fun copiesSelectedGroupsAndKeepsDestinationRegionalAndLayerState() {
        val source = PhotoDocument(
            all = PhotoAdjustments(exposure = .65f, temperature = .3f, grain = .4f),
            subject = PhotoAdjustments(shadows = .2f),
            optics = PhotoOptics(distortion = .25f),
            selection = PhotoRegion(.1f, .2f, .7f, .8f),
            removeBackground = true
        )
        val destination = PhotoDocument(
            all = PhotoAdjustments(exposure = -.2f, saturation = .4f, grain = .1f),
            background = PhotoAdjustments(highlights = -.3f),
            optics = PhotoOptics(vignette = -.4f),
            regionalCaptured = true,
            regionalRectangle = PhotoRegion(.3f, .2f, .8f, .9f),
            removeBackground = true
        )
        val clipboard = PhotoAdjustmentClipboard(
            source.all,
            source.optics,
            setOf(PhotoAdjustmentCopyGroup.Light, PhotoAdjustmentCopyGroup.Effects, PhotoAdjustmentCopyGroup.Optics)
        )

        val copied = PhotoAdjustmentCopy.apply(
            destination,
            clipboard,
            setOf(PhotoAdjustmentCopyGroup.Light, PhotoAdjustmentCopyGroup.Effects)
        )

        assertEquals(source.all.exposure, copied.all.exposure, 0f)
        assertEquals(destination.all.saturation, copied.all.saturation, 0f)
        assertEquals(source.all.grain, copied.all.grain, 0f)
        assertEquals(destination.optics, copied.optics)
        assertEquals(destination.background, copied.background)
        assertEquals(destination.regionalRectangle, copied.regionalRectangle)
        assertEquals(destination.regionalCaptured, copied.regionalCaptured)
        assertEquals(destination.removeBackground, copied.removeBackground)
    }

    @Test fun modifiedPresetOnlyIncludesChangedGroupsAndDefaultOmitsOptics() {
        val source = PhotoDocument(
            all = PhotoAdjustments(details = PhotoDetailSettings(sharpening = .5f)),
            optics = PhotoOptics(removeChromaticAberration = true)
        )

        assertEquals(setOf(PhotoAdjustmentCopyGroup.Details, PhotoAdjustmentCopyGroup.Optics), PhotoAdjustmentCopy.modifiedGroups(source))
        assertFalse(PhotoAdjustmentCopyGroup.Optics in PhotoAdjustmentCopy.defaultGroups)
        assertTrue(PhotoAdjustmentCopyGroup.Details in PhotoAdjustmentCopy.defaultGroups)
    }

    @Test fun modifiedPresetIncludesChangedSecondaryValuesEvenWhenTheirAmountIsZero() {
        val source = PhotoDocument(
            all = PhotoAdjustments(
                effects = PhotoEffects(grainSize = .82f),
                details = PhotoDetailSettings(colorDetail = .73f)
            )
        )

        val modified = PhotoAdjustmentCopy.modifiedGroups(source)

        assertTrue(PhotoAdjustmentCopyGroup.Effects in modified)
        assertTrue(PhotoAdjustmentCopyGroup.Details in modified)
    }
}
