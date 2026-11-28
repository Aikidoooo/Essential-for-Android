package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoCurveTest {
    @Test fun legacyFiveValuesCreateTheSameLinearInputAnchors() {
        val curve = PhotoCurve(listOf(0f, .2f, .45f, .8f, 1f))

        assertEquals(listOf(0f, .25f, .5f, .75f, 1f), curve.controlPoints.map { it.x })
        assertEquals(listOf(0f, .2f, .45f, .8f, 1f), curve.values)
        assertFalse(curve.isIdentity)
    }

    @Test fun legacyFivePointCurvesKeepTheirExistingLinearInterpolation() {
        val curve = PhotoCurve(listOf(0f, .8f, .2f, .8f, 1f))

        assertEquals(.4f, curve.sample(.125f), .00001f)
        assertEquals(.5f, curve.sample(.375f), .00001f)
    }

    @Test fun curveAddsMovesAndRemovesAnArbitraryControlPoint() {
        val original = PhotoCurve()
        val added = original.addPoint(.375f)
        val addedIndex = added.controlPoints.indexOfFirst { it.x == .375f }
        val moved = added.movePoint(addedIndex, .42f, .8f)
        val removed = moved.removePoint(moved.controlPoints.indexOfFirst { it.x == .42f })

        assertEquals(6, added.controlPoints.size)
        assertEquals(.375f, added.controlPoints[addedIndex].y, .0001f)
        assertEquals(.42f, moved.controlPoints[addedIndex].x, .0001f)
        assertEquals(.8f, moved.controlPoints[addedIndex].y, .0001f)
        assertEquals(5, removed.controlPoints.size)
        assertEquals(original, removed)
    }

    @Test fun curveKeepsInputOrderAndDoesNotRemoveEndpointAnchors() {
        val curve = PhotoCurve().addPoint(.6f)
        val moved = curve.movePoint(3, .99f, .1f)
        val left = moved.controlPoints[2]
        val middle = moved.controlPoints[3]
        val right = moved.controlPoints[4]

        assertTrue(left.x < middle.x && middle.x < right.x)
        assertEquals(0f, moved.movePoint(0, .4f, .2f).controlPoints.first().x, 0f)
        assertEquals(1f, moved.movePoint(moved.controlPoints.lastIndex, .6f, .9f).controlPoints.last().x, 0f)
        assertEquals(moved, moved.removePoint(0))
        assertEquals(moved, moved.removePoint(moved.controlPoints.lastIndex))
    }

    @Test fun shapePreservingInterpolationStaysWithinNeighborValues() {
        val curve = PhotoCurve.fromControlPoints(listOf(
            PhotoCurvePoint(0f, .1f),
            PhotoCurvePoint(.2f, .8f),
            PhotoCurvePoint(.73f, .9f),
            PhotoCurvePoint(1f, .95f)
        ))

        assertEquals(.8f, curve.sample(.2f), .00001f)
        assertTrue(curve.sample(.1f) in .1f..0.8f)
        assertTrue(curve.sample(.5f) in .8f..0.9f)
        assertTrue(curve.sample(.9f) in .9f..0.95f)
    }

    @Test fun pointCurveControlsTheRenderedLookupAtItsExactInput() {
        val input = 64f / 255f
        val curve = PhotoCurve.fromControlPoints(listOf(
            PhotoCurvePoint(0f, 0f),
            PhotoCurvePoint(input, .9f),
            PhotoCurvePoint(.8f, .2f),
            PhotoCurvePoint(1f, 1f)
        ))
        val pipeline = PhotoColorPipeline(PhotoCurves(red = curve), PhotoColorMixer())

        val result = pipeline.apply(0x7F4080C0)

        assertEquals(230, result ushr 16 and 255)
        assertEquals(128, result ushr 8 and 255)
        assertEquals(192, result and 255)
        assertEquals(0x7F, result ushr 24)
    }
}
