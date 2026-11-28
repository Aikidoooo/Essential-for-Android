package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3デスクの追加修正（ブラシ属性・座標変換・静止画フィルタ・遷移）の回帰検証。 */
class DeskBugFixRegressionTest {

    @Test
    fun photoStrokeAcceptsCustomBrushParameters() {
        val stroke = PhotoStroke(
            points = listOf(PhotoPoint(0.2f, 0.3f), PhotoPoint(0.6f, 0.7f)),
            width = 0.05f,
            color = 0xFF112233.toInt(),
            hardness = 0.25f,
            roundness = 0.4f,
            angle = -45f,
        )
        assertEquals(0.25f, stroke.hardness, 0.0001f)
        assertEquals(0.4f, stroke.roundness, 0.0001f)
        assertEquals(-45f, stroke.angle, 0.0001f)
    }

    @Test
    fun displayGeometryDisplayIntoMatchesDisplayPoint() {
        val document = PhotoDocument(
            crop = PhotoRegion(0.1f, 0.15f, 0.85f, 0.9f),
            rotation = 1,
            mirror = true,
            flip = false,
            straighten = 6f,
        )
        val geometry = PhotoDisplayGeometry(document, 16f / 9f)
        val out = FloatArray(2)
        val samples = listOf(PhotoPoint(0.25f, 0.35f), PhotoPoint(0.75f, 0.6f), PhotoPoint(0.5f, 0.5f))
        samples.forEach { pt ->
            val expected = geometry.display(pt)
            geometry.displayInto(pt.x, pt.y, out)
            assertEquals(expected.x, out[0], 1e-5f)
            assertEquals(expected.y, out[1], 1e-5f)
        }
    }

    @Test
    fun linearGradientMaskRespectsDisplayPointMapperWhenRotated() {
        val mask = PhotoLinearGradientMask(startX = 0f, startY = 0.5f, endX = 1f, endY = 0.5f)
        val document = PhotoDocument(rotation = 1)
        val sourceAspect = 1f
        val displayAspect = photoGeometryOutputAspect(document, sourceAspect)
        val geometry = PhotoDisplayGeometry(document, sourceAspect)
        val mapped = computeLinearGradientMaskArray(mask, 8, 8, displayAspect) { nx, ny, out ->
            geometry.displayInto(nx, ny, out)
        }
        val topLeft = mapped[0]
        val bottomLeft = mapped[7 * 8]
        assertNotEquals(topLeft, bottomLeft, 0.2f)
    }

    @Test
    fun radialGradientMaskInvertedCoverageStaysBounded() {
        val mask = PhotoRadialGradientMask(centerX = 0.5f, centerY = 0.5f, radiusX = 0.25f, radiusY = 0.25f, inverted = true)
        val arr = computeRadialGradientMaskArray(mask, 16, 16)
        assertTrue(arr.all { it in 0f..1f })
        assertTrue(arr[0] > arr[8 * 16 + 8])
    }

    @Test
    fun crossZoomAppliesScaleMotionAndStillFilterIncludesColorAndEffects() {
        val midIn = filmTransitionTransform(FilmTransition.CrossZoom, incoming = true, progress = 0.6f)
        val midOut = filmTransitionTransform(FilmTransition.CrossZoom, incoming = false, progress = 0.6f)
        assertTrue(midIn.scale > 1.0f)
        assertTrue(midOut.scale > 1.0f)

        val settings = FastEditSettings(
            vignette = 0.4f,
            grading = PhotoColorGrading(global = PhotoGrade(hue = 45f, saturation = 0.4f, luminance = 0f)),
            manualCrop = FilmManualCrop(left = 0.1f, top = 0.1f, right = 0.9f, bottom = 0.9f),
        )
        val stillFilter = buildFastEditFilter(settings, hasAlphaSource = true, isVideo = false)
        assertTrue(stillFilter.contains("vignette="))
        assertTrue(stillFilter.contains("crop="))
        assertTrue(stillFilter.contains("geq="))
    }
}
