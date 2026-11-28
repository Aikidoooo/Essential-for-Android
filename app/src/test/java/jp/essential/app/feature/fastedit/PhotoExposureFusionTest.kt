package jp.essential.app.feature.fastedit

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.pow
import kotlin.math.roundToInt

class PhotoExposureFusionTest {
    @Test fun suppressesMovedObjectWhileRecoveringStaticClippedHighlight() {
        val frames = listOf(
            PhotoBracketFrame(0f, intArrayOf(0x606060, 0xc8c8c8, 0xffffff)),
            PhotoBracketFrame(-1f, intArrayOf(0x929292, 0x444444, 0xe7e7e7)),
        )
        val anchor = fusePhotoExposureBracket(listOf(frames.first(), PhotoBracketFrame(
            -1f, intArrayOf(0, 0, 0xe7e7e7),
        )))
        val blended = fusePhotoExposureBracket(frames, suppressGhosting = false)
        val deghosted = fusePhotoExposureBracket(frames)
        assertArrayEquals(anchor, deghosted, .001f)
        org.junit.Assert.assertTrue(blended[0] > deghosted[0] + .15f)
        org.junit.Assert.assertTrue(blended[3] < deghosted[3] - .10f)
        org.junit.Assert.assertTrue(deghosted[6] > 1.5f)
    }

    @Test fun alignsDifferentExposuresAndDoesNotWrapPixelsAcrossEdges() {
        val width = 40
        val height = 32
        val random = kotlin.random.Random(123)
        val scene = FloatArray(width * height) { .025f + random.nextFloat() * .62f }
        val highlight = 12 * width + 12
        scene[highlight] = 1.65f
        fun pixel(value: Float): Int {
            val signal = value.coerceIn(0f, 1f)
            val encoded = if (signal <= .0031308f) 12.92f * signal else 1.055f * signal.pow(1f / 2.4f) - .055f
            return (encoded * 255).roundToInt() * 0x010101
        }
        val reference = PhotoBracketFrame(0f, IntArray(scene.size) { pixel(scene[it]) })
        val shifted = PhotoBracketFrame(-1f, IntArray(scene.size) { index ->
            val x = index % width - 3
            val y = index / width + 2
            if (x in 0 until width && y in 0 until height) pixel(scene[y * width + x] * .5f) else 0
        })
        val result = fusePhotoExposureBracket(listOf(reference, shifted), width, maximumShift = 5)
        for (index in scene.indices) {
            assertEquals("画素$index", scene[index], result[index * 3], .016f)
        }
        assertEquals(1.65f, result[highlight * 3], .016f)
    }

    @Test fun reconstructsShadowsAndHighlightsFromDifferentExposures() {
        fun channel(linear: Float): Int {
            val signal = linear.coerceIn(0f, 1f)
            val srgb = if (signal <= .0031308f) 12.92f * signal else 1.055f * signal.pow(1f / 2.4f) - .055f
            return (srgb * 255).roundToInt()
        }
        val scene = floatArrayOf(1.8f, .45f, .003f, 0f, .18f, .7f)
        val frames = listOf(-2f, 0f, 2f).map { ev ->
            val gain = 2f.pow(ev)
            PhotoBracketFrame(ev, IntArray(2) { index ->
                val offset = index * 3
                (channel(scene[offset] * gain) shl 16) or
                    (channel(scene[offset + 1] * gain) shl 8) or channel(scene[offset + 2] * gain)
            })
        }
        assertArrayEquals(scene, fusePhotoExposureBracket(frames), .012f)
        assertEquals(4f, fusePhotoExposureBracket(listOf(
            PhotoBracketFrame(-2f, intArrayOf(0xffffff)), PhotoBracketFrame(0f, intArrayOf(0xffffff)),
        )).first(), 0f)
    }

    @Test fun calculatesHdrBracketIndicesWithinCameraRange() {
        val brackets = photoHdrBracketExposureIndices(-12..12, 1f / 3f, 0, deltaEv = 2f)
        assertEquals(3, brackets.size)
        assertEquals(-6, brackets[0].first)
        assertEquals(-2f, brackets[0].second, .01f)
        assertEquals(0, brackets[1].first)
        assertEquals(6, brackets[2].first)
        assertEquals(2f, brackets[2].second, .01f)
        // レンジ端ではクランプされ重複が除かれる
        val clamped = photoHdrBracketExposureIndices(-4..4, 0.5f, -4, deltaEv = 2f)
        assertEquals(listOf(-4, 0), clamped.map { it.first })
        // 露出補正非対応では空
        assertEquals(emptyList<Pair<Int, Float>>(), photoHdrBracketExposureIndices(0..0, 0.5f, 0))
    }

    @Test fun toneMapsLinearHdrAboveOneWithoutClippingHighlights() {
        // 0.05(暗部), 0.5(中間), 1.5(ハイライト), 3.0(ピーク) がすべて階調差を保つこと
        val linear = floatArrayOf(
            0.05f, 0.05f, 0.05f,
            0.50f, 0.50f, 0.50f,
            1.50f, 1.50f, 1.50f,
            3.00f, 3.00f, 3.00f,
        )
        val pixels = toneMapFusedHdrToPixels(linear, 4)
        val r = pixels.map { (it ushr 16) and 255 }
        org.junit.Assert.assertTrue("暗部 < 中間 < ハイライト < ピーク の単調増加を保つ: $r",
            r[0] in 40..90 && r[0] < r[1] && r[1] < r[2] && r[2] < r[3] && r[3] == 255)
    }

    @Test fun alignsRotatedAndShiftedExposureBracket() {
        val width = 48
        val height = 40
        val cx = (width - 1) * 0.5f
        val cy = (height - 1) * 0.5f
        val random = kotlin.random.Random(456)
        val scene = FloatArray(width * height) { .04f + random.nextFloat() * .55f }
        val highlight = 20 * width + 24
        scene[highlight] = 1.75f
        fun pixel(value: Float): Int {
            val signal = value.coerceIn(0f, 1f)
            val encoded = if (signal <= .0031308f) 12.92f * signal else 1.055f * signal.pow(1f / 2.4f) - .055f
            return (encoded * 255).roundToInt() * 0x010101
        }
        val reference = PhotoBracketFrame(0f, IntArray(scene.size) { pixel(scene[it]) })
        // 候補フレームを -1.5度回転・(dx=-2, dy=1)ずらして生成
        val rad = Math.toRadians(-1.5)
        val cosA = kotlin.math.cos(rad).toFloat()
        val sinA = kotlin.math.sin(rad).toFloat()
        val rotated = PhotoBracketFrame(-1f, IntArray(scene.size) { index ->
            val x = index % width - 2
            val y = index / width + 1
            val rx = x - cx
            val ry = y - cy
            val ox = (rx * cosA - ry * sinA + cx).roundToInt()
            val oy = (rx * sinA + ry * cosA + cy).roundToInt()
            if (ox in 0 until width && oy in 0 until height) pixel(scene[oy * width + ox] * .5f) else 0
        })
        val fused = fusePhotoExposureBracket(
            listOf(reference, rotated),
            width = width,
            maximumShift = 4,
            suppressGhosting = false,
            maximumRotationDeg = 2f,
        )
        assertEquals(1.75f, fused[highlight * 3], .06f)
    }

    @Test fun roundTrips32BitFloatLinearDngAboveOne() {
        val linear = floatArrayOf(
            0.003f, 0.25f, 1.85f,
            3.25f, 0.0f, 0.99f,
        )
        val dng = encodeLinearRgbTo32BitDng(linear, width = 2, height = 1)
        val decoded = decodeLinearRgbFrom32BitDng(dng)
        org.junit.Assert.assertNotNull(decoded)
        assertEquals(2, decoded!!.first)
        assertEquals(1, decoded.second)
        assertArrayEquals(linear, decoded.third, 0f)
    }
}
