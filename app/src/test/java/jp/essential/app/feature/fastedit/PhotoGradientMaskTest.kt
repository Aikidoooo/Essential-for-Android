package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoGradientMaskTest {
    @Test
    fun linearGradientCoverageFollowsEndpointsFeatherInvertAndVisibility() {
        val linear = PhotoLinearGradientMask(
            startX = 0f,
            startY = 0.5f,
            endX = 1f,
            endY = 0.5f,
            feather = 1f,
        )
        assertEquals(1f, computeLinearGradientCoverage(linear, 0f, 0.5f), 0.001f)
        assertEquals(0.5f, computeLinearGradientCoverage(linear, 0.5f, 0.5f), 0.001f)
        assertEquals(0f, computeLinearGradientCoverage(linear, 1f, 0.5f), 0.001f)
        // 単調減少であること
        val c1 = computeLinearGradientCoverage(linear, 0.25f, 0.5f)
        val c2 = computeLinearGradientCoverage(linear, 0.75f, 0.5f)
        assertTrue(c1 > 0.5f && c2 < 0.5f && c1 > c2)

        // 反転時は 1 - normal
        val inverted = linear.copy(inverted = true)
        assertEquals(0f, computeLinearGradientCoverage(inverted, 0f, 0.5f), 0.001f)
        assertEquals(1f, computeLinearGradientCoverage(inverted, 1f, 0.5f), 0.001f)
        assertEquals(1f - c1, computeLinearGradientCoverage(inverted, 0.25f, 0.5f), 0.001f)

        // feather = 0 は中点でくっきり切り替わる
        val sharp = linear.copy(feather = 0f)
        assertEquals(1f, computeLinearGradientCoverage(sharp, 0.49f, 0.5f), 0.001f)
        assertEquals(0f, computeLinearGradientCoverage(sharp, 0.51f, 0.5f), 0.001f)

        // 非表示は 0f
        assertEquals(0f, computeLinearGradientCoverage(linear.copy(visible = false), 0f, 0.5f), 0.001f)
    }

    @Test
    fun radialGradientCoverageRespectsRadiusRotationFeatherAndInvert() {
        val radial = PhotoRadialGradientMask(
            centerX = 0.5f,
            centerY = 0.5f,
            radiusX = 0.4f,
            radiusY = 0.2f,
            rotationDeg = 0f,
            feather = 0.5f,
        )
        assertEquals(1f, computeRadialGradientCoverage(radial, 0.5f, 0.5f), 0.001f)
        assertEquals(0f, computeRadialGradientCoverage(radial, 0.5f, 0.8f), 0.001f)
        // 横軸方向には radiusX=0.4 の範囲内（0.7f は中心から 0.2 で半径の半分）なので 1f
        assertEquals(1f, computeRadialGradientCoverage(radial, 0.7f, 0.5f), 0.001f)
        // 縦軸方向には radiusY=0.2 なので 0.65f は減衰区間 (0..1)
        val edge = computeRadialGradientCoverage(radial, 0.5f, 0.65f)
        assertTrue(edge in 0.01f..0.99f)

        // 90度回転すると長軸・短軸が入れ替わる
        val rotated = radial.copy(rotationDeg = 90f)
        assertEquals(0f, computeRadialGradientCoverage(rotated, 0.8f, 0.5f), 0.001f)
        assertTrue(computeRadialGradientCoverage(rotated, 0.5f, 0.8f) > 0f)

        // 反転と非表示
        val inverted = radial.copy(inverted = true)
        assertEquals(0f, computeRadialGradientCoverage(inverted, 0.5f, 0.5f), 0.001f)
        assertEquals(1f, computeRadialGradientCoverage(inverted, 0.5f, 0.8f), 0.001f)
        assertEquals(0f, computeRadialGradientCoverage(radial.copy(visible = false), 0.5f, 0.5f), 0.001f)
    }

    @Test
    fun maskPixelGenerationAndLocalAdjustmentApplyOnlyCoveredRegion() {
        val w = 16
        val h = 16
        val linear = PhotoLinearGradientMask(
            startX = 0f,
            startY = 0.5f,
            endX = 1f,
            endY = 0.5f,
            feather = 0f,
            adjustments = PhotoMaskAdjustments(exposure = 1.0f, saturation = 1.5f),
        )
        val maskPixels = generateLinearGradientMaskPixels(linear, w, h)
        assertEquals(w * h, maskPixels.size)
        // 左端は白(255)、右端は黒(0)
        assertEquals(255, (maskPixels[0] ushr 16) and 0xFF)
        assertEquals(0, (maskPixels[w - 1] ushr 16) and 0xFF)

        val radial = PhotoRadialGradientMask(centerX = 0.5f, centerY = 0.5f, radiusX = 0.25f, radiusY = 0.25f, feather = 0.5f)
        val radialPixels = generateRadialGradientMaskPixels(radial, w, h)
        assertEquals(255, (radialPixels[(h / 2) * w + (w / 2)] ushr 16) and 0xFF)
        assertEquals(0, (radialPixels[0] ushr 16) and 0xFF)

        val source = IntArray(w * h) { 0xFF406080.toInt() }
        val edited = source.copyOf()
        val coverage = computeLinearGradientMaskArray(linear, w, h)
        applyPhotoGradientMaskToPixels(edited, w, h, coverage, linear.adjustments)

        // 左側（カバレッジ 1）は明るくなり、右側（カバレッジ 0）は元のまま
        assertFalse(source[0] == edited[0])
        assertTrue(((edited[0] ushr 16) and 0xFF) > ((source[0] ushr 16) and 0xFF))
        assertEquals(source[w - 1], edited[w - 1])
    }

    @Test
    fun maskModelsValidateParameterBoundaries() {
        assertTrue(PhotoMaskAdjustments().isIdentity)
        assertEquals(PhotoGradientMaskKind.entries.size, 2)

        assertInvalid { PhotoMaskAdjustments(exposure = 3.5f) }
        assertInvalid { PhotoMaskAdjustments(contrast = -0.1f) }
        assertInvalid { PhotoMaskAdjustments(blur = 1.5f) }
        assertInvalid { PhotoLinearGradientMask(feather = -0.1f) }
        assertInvalid { PhotoRadialGradientMask(radiusX = 0f) }
        assertInvalid { PhotoRadialGradientMask(rotationDeg = Float.NaN) }
    }

    private fun assertInvalid(block: () -> Unit) {
        try {
            block()
            throw AssertionError("範囲外のグラデーションマスク設定が許可されました")
        } catch (_: IllegalArgumentException) {
            // 境界チェックが正常に機能した
        }
    }
}
