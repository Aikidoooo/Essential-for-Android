package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoSelectionTransformTest {
    @Test fun transformMovesResizesAndRotatesOnlySelectionCoverage() {
        val aspect = 1.6f
        val mask = PhotoLayerMask(PhotoRegion(.2f, .25f, .55f, .75f), feather = .02f)
        val transform = PhotoSelectionTransform(.12f, -.08f, 1.35f, .72f, 31f)
        val changed = mask.transformSelection(transform, aspect)
        val before = PhotoMaskSampler(mask, aspect)
        val after = PhotoMaskSampler(changed, aspect)
        val points = listOf(PhotoPoint(.3f, .35f), PhotoPoint(.48f, .5f), PhotoPoint(.5f, .7f))

        points.forEach { point ->
            val moved = transform.plane(aspect).point(point)
            assertEquals(before.coverage(point.x, point.y), after.coverage(moved.x, moved.y), .00002f)
        }
        assertEquals(mask.region, changed.region)
        assertFalse(changed.linked)
        assertNotNull(changed.origin?.plane)
        assertNotNull(changed.pose?.plane)
    }

    @Test fun consecutiveTransformsComposeFromTheCurrentSelectionPose() {
        val aspect = 2f
        val original = PhotoLayerMask(PhotoRegion(.18f, .2f, .62f, .8f), shape = PhotoMaskShape.Ellipse)
        val first = PhotoSelectionTransform(.08f, .04f, 1.2f, .9f, -17f)
        val second = PhotoSelectionTransform(-.03f, .11f, .7f, 1.15f, 42f)
        val changed = original.transformSelection(first, aspect).transformSelection(second, aspect)
        val before = PhotoMaskSampler(original, aspect)
        val after = PhotoMaskSampler(changed, aspect)

        for (point in listOf(PhotoPoint(.3f, .4f), PhotoPoint(.42f, .5f), PhotoPoint(.55f, .62f))) {
            val mapped = second.plane(aspect).point(first.plane(aspect).point(point))
            assertEquals(before.coverage(point.x, point.y), after.coverage(mapped.x, mapped.y), .00003f)
        }
    }

    @Test fun transformPreservesMaskDefinitionAndIdentityIsNoOp() {
        val component = PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.1f, .1f, .3f, .4f), shape = PhotoMaskShape.Ellipse))
        val original = PhotoLayerMask(PhotoRegion(.2f, .2f, .9f, .8f), feather = .04f, density = .8f,
            polygon = listOf(PhotoPoint(.2f, .2f), PhotoPoint(.7f, .25f), PhotoPoint(.6f, .8f)), components = listOf(component), outputInverted = true)
        assertSame(original, original.transformSelection(PhotoSelectionTransform(), 1.4f))

        val changed = original.transformSelection(PhotoSelectionTransform(offsetX = .1f, scaleX = 1.1f), 1.4f)
        assertEquals(original.region, changed.region)
        assertEquals(original.feather, changed.feather)
        assertEquals(original.density, changed.density)
        assertEquals(original.polygon, changed.polygon)
        assertEquals(original.components, changed.components)
        assertEquals(original.outputInverted, changed.outputInverted)
    }

    @Test fun existingIndependentMaskPoseIsComposedRatherThanDiscarded() {
        val aspect = 1.2f
        val origin = PhotoMaskTransform(.35f, .4f, .8f, 12f, PhotoPlane.affine(.35f, .4f, .8f, 12f, aspect))
        val pose = PhotoMaskTransform(.6f, .55f, 1.1f, -8f, PhotoPlane.affine(.6f, .55f, 1.1f, -8f, aspect))
        val original = PhotoLayerMask(PhotoRegion(.2f, .15f, .7f, .75f), origin = origin, pose = pose)
        val transform = PhotoSelectionTransform(-.04f, .06f, .85f, 1.2f, 23f)
        val changed = original.transformSelection(transform, aspect)
        val before = PhotoMaskSampler(original, aspect)
        val after = PhotoMaskSampler(changed, aspect)

        for (point in listOf(PhotoPoint(.4f, .3f), PhotoPoint(.55f, .5f), PhotoPoint(.65f, .65f))) {
            val mapped = transform.plane(aspect).point(point)
            assertEquals(before.coverage(point.x, point.y), after.coverage(mapped.x, mapped.y), .00003f)
        }
    }

    @Test fun gestureKeepsItsFocusAndReversesFromTheCurrentTransform() {
        val aspect = 1.8f
        val start = PhotoSelectionTransform(offsetX = .08f, offsetY = -.04f, scaleX = 1.2f, scaleY = .72f, rotation = 12f)
        val focus = PhotoPoint(.38f, .57f)
        val before = start.plane(aspect).point(focus)
        val changed = start.applyGesture(380f, 285f, 18f, -9f, 1.25f, 16f, 1000, 500, aspect)
        val after = changed.plane(aspect).point(focus)
        assertEquals("焦点はパン量だけ移動", before.x + .018f, after.x, .00001f)
        assertEquals("焦点はパン量だけ移動", before.y - .018f, after.y, .00001f)
        assertEquals(1.5f, changed.scaleX, .00001f)
        assertEquals(.9f, changed.scaleY, .00001f)
        assertEquals(28f, changed.rotation, .00001f)

        val reversed = changed.applyGesture(380f, 285f, -18f, 9f, .8f, -16f, 1000, 500, aspect)
        assertEquals("逆操作は現在値から戻る", start.scaleX, reversed.scaleX, .00001f)
        assertEquals(start.scaleY, reversed.scaleY, .00001f)
        assertEquals(start.rotation, reversed.rotation, .00001f)
        val reversedFocus = reversed.plane(aspect).point(focus)
        assertEquals(before.x, reversedFocus.x, .00002f)
        assertEquals(before.y, reversedFocus.y, .00002f)
    }
}
