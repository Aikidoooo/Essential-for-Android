package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoLayerEffectsTest {
    private fun createCenteredBoxPixels(width: Int, height: Int, boxColor: Int = 0xFFFFFFFF.toInt()): IntArray {
        val out = IntArray(width * height)
        for (y in 12 until height - 12) {
            for (x in 12 until width - 12) {
                out[y * width + x] = boxColor
            }
        }
        return out
    }

    @Test
    fun identityStyleReturnsUnchangedCopy() {
        val pixels = createCenteredBoxPixels(40, 40)
        val style = PhotoLayerEffectStyle()
        assertTrue(style.isIdentity)
        val result = applyPhotoLayerEffectsToPixels(pixels, 40, 40, style)
        assertNotSame(pixels, result)
        assertArrayEquals(pixels, result)
    }

    @Test
    fun dropShadowOuterGlowStrokeAndColorOverlayRenderExpectedRegions() {
        val w = 48
        val h = 48
        val base = createCenteredBoxPixels(w, h, 0xFF4488CC.toInt())

        // ドロップシャドウ: 右下方向（45度）に影が落ちること
        val shadowed = applyPhotoLayerEffectsToPixels(
            base,
            w,
            h,
            PhotoLayerEffectStyle(
                dropShadow = PhotoDropShadowEffect(enabled = true, angleDegrees = 45f, distancePx = 6f, blurPx = 4f, opacity = 0.8f, color = 0xFF000000.toInt()),
            ),
        )
        // 右下外側 (38, 38) には影がある、左上外側 (4, 4) は透明のまま
        assertTrue(((shadowed[38 * w + 38] ushr 24) and 0xFF) > 0)
        assertEquals(0, (shadowed[4 * w + 4] ushr 24) and 0xFF)

        // 外側光彩: 周囲に光彩が出ること
        val glowed = applyPhotoLayerEffectsToPixels(
            base,
            w,
            h,
            PhotoLayerEffectStyle(
                outerGlow = PhotoOuterGlowEffect(enabled = true, blurPx = 6f, spread = 0.3f, opacity = 0.9f, color = 0xFFFFEE88.toInt()),
            ),
        )
        assertTrue(((glowed[10 * w + 24] ushr 24) and 0xFF) > 0)

        // 外側境界線: 本体のすぐ外側1〜2pxに境界線色が付くこと
        val stroked = applyPhotoLayerEffectsToPixels(
            base,
            w,
            h,
            PhotoLayerEffectStyle(
                stroke = PhotoStrokeEffect(enabled = true, widthPx = 3f, position = PhotoStrokePosition.Outside, opacity = 1f, color = 0xFFFF0000.toInt()),
            ),
        )
        val edgeOutside = stroked[10 * w + 24]
        assertEquals(255, (edgeOutside ushr 24) and 0xFF)
        assertTrue(((edgeOutside ushr 16) and 0xFF) > 200)

        // カラーオーバーレイ: 本体中央が赤で覆われ、外側透明部は0のまま
        val overlaid = applyPhotoLayerEffectsToPixels(
            base,
            w,
            h,
            PhotoLayerEffectStyle(
                colorOverlay = PhotoColorOverlayEffect(enabled = true, color = 0xFFFF2200.toInt(), opacity = 1f),
            ),
        )
        assertEquals(0, (overlaid[0] ushr 24) and 0xFF)
        assertEquals(0xFFFF2200.toInt(), overlaid[24 * w + 24])
    }

    @Test
    fun gradientAndAllShapePresetsRenderValidPixels() {
        val spec = PhotoGradientFillSpec(
            type = PhotoGradientType.Linear,
            stops = listOf(
                PhotoGradientStop(0f, 0xFFFF0000.toInt()),
                PhotoGradientStop(1f, 0xFF0000FF.toInt()),
            ),
            angleDegrees = 0f,
        )
        val grad = renderPhotoGradientToPixels(40, 20, spec)
        assertEquals(40 * 20, grad.size)
        val leftR = (grad[10 * 40 + 1] ushr 16) and 0xFF
        val rightB = grad[10 * 40 + 38] and 0xFF
        assertTrue(leftR > 200)
        assertTrue(rightB > 200)

        for (preset in PhotoShapePreset.entries) {
            val shapePixels = renderPhotoShapeToPixels(
                width = 48,
                height = 48,
                preset = preset,
                gradient = spec,
                strokeColor = 0xFFFFFFFF.toInt(),
                strokeWidthPx = 2f,
            )
            // 少なくとも中央付近または図形内に不透明画素が存在し、角(0,0)は透明
            assertEquals(0, (shapePixels[0] ushr 24) and 0xFF)
            assertTrue(shapePixels.any { ((it ushr 24) and 0xFF) > 200 })
        }
    }

    @Test
    fun liquifyStrokesWarpOnlyInsideRadiusAcrossAllModes() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if ((x / 4 + y / 4) % 2 == 0) 0xFFEEAA33.toInt() else 0xFF223355.toInt()
        }

        val strokes = listOf(
            PhotoLiquifyStroke(PhotoLiquifyMode.Push, cx = 32f, cy = 32f, radius = 12f, strength = 0.8f, toX = 38f, toY = 32f),
            PhotoLiquifyStroke(PhotoLiquifyMode.Bloat, cx = 32f, cy = 32f, radius = 12f, strength = 0.6f),
            PhotoLiquifyStroke(PhotoLiquifyMode.Pucker, cx = 32f, cy = 32f, radius = 12f, strength = 0.6f),
            PhotoLiquifyStroke(PhotoLiquifyMode.Twirl, cx = 32f, cy = 32f, radius = 12f, strength = 0.7f),
        )
        for (stroke in strokes) {
            val warped = applyPhotoLiquifyStrokesToPixels(pixels, w, h, listOf(stroke))
            assertFalse("${stroke.mode} は中心付近を変形する必要があります", pixels.contentEquals(warped))
            assertEquals("半径外の四隅は変化しないこと", pixels[0], warped[0])
            assertEquals("半径外の四隅は変化しないこと", pixels[w * h - 1], warped[w * h - 1])
        }
    }

    @Test
    fun colorSpaceConversionsRoundTripRgbHsbCmykGrayscale() {
        val samples = listOf(
            0xFFFF0000.toInt(),
            0xFF00FF00.toInt(),
            0xFF0000FF.toInt(),
            0xFF3B82F6.toInt(),
            0x80F59E0B.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF000000.toInt(),
        )
        for (argb in samples) {
            val rgb = photoArgbToRgb(argb)
            assertEquals(argb, rgb.toArgb())

            val hsb = photoArgbToHsb(argb)
            assertEquals(argb, hsb.argb())

            val cmyk = photoArgbToCmyk(argb)
            assertEquals(argb, cmyk.toArgb())

            val cmykViaHsb = photoHsbToCmyk(hsb)
            assertEquals(cmyk.k, cmykViaHsb.k, 0.02f)
            assertEquals(argb, photoCmykToHsb(cmyk).argb())
        }

        val whiteGray = photoArgbToGrayscale(0xFFFFFFFF.toInt())
        assertEquals(1f, whiteGray.gray, 0.001f)
        assertEquals(0xFFFFFFFF.toInt(), whiteGray.toArgb())
        val blackGray = photoArgbToGrayscale(0xFF000000.toInt())
        assertEquals(0f, blackGray.gray, 0.001f)
        assertEquals(0xFF000000.toInt(), blackGray.toArgb())
    }
}
