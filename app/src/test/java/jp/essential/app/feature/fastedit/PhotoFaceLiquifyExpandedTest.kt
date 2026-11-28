package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoFaceLiquifyExpandedTest {
    private fun createPatternPixels(width: Int, height: Int): IntArray = IntArray(width * height) { idx ->
        val x = idx % width
        val y = idx / width
        val r = (x * 17) and 0xFF
        val g = (y * 19) and 0xFF
        val b = ((x + y) * 11) and 0xFF
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    @Test
    fun backwardCompatibilityAndIdentityCheckCoverAll15Axes() {
        val base = PhotoFaceLiquifyEntry(landmarks = PhotoFaceLandmarks.centered())
        val settingsAlias: PhotoFaceLiquifySettings = base
        assertTrue(settingsAlias.isIdentity)
        assertTrue(settingsAlias.symmetricEyes)

        val variants = listOf(
            base.copy(faceWidth = 0.3f),
            base.copy(eyeSize = 0.3f),
            base.copy(noseWidth = 0.3f),
            base.copy(mouthWidth = 0.3f),
            base.copy(smile = 0.3f),
            base.copy(jawline = 0.3f),
            base.copy(eyeDistance = 0.3f),
            base.copy(leftEyeSize = 0.3f),
            base.copy(rightEyeSize = 0.3f),
            base.copy(foreheadHeight = 0.3f),
            base.copy(chinHeight = 0.3f),
            base.copy(upperLip = 0.3f),
            base.copy(lowerLip = 0.3f),
            base.copy(mouthHeight = 0.3f),
            base.copy(noseHeight = 0.3f),
        )
        for (variant in variants) {
            assertFalse("値が非0なら isIdentity は false になること", variant.isIdentity)
        }
        assertTrue(base.copy(symmetricEyes = false).isIdentity)
    }

    @Test
    fun allExpandedFaceParametersWarpFaceRegionWithoutTouchingCorners() {
        val w = 100
        val h = 100
        val pixels = createPatternPixels(w, h)
        val base = PhotoFaceLiquifyEntry(landmarks = PhotoFaceLandmarks.centered())

        val cases = listOf(
            base.copy(eyeDistance = 0.8f),
            base.copy(symmetricEyes = false, leftEyeSize = 0.8f),
            base.copy(symmetricEyes = false, rightEyeSize = -0.8f),
            base.copy(foreheadHeight = 0.8f),
            base.copy(chinHeight = 0.8f),
            base.copy(upperLip = 0.8f),
            base.copy(lowerLip = 0.8f),
            base.copy(mouthHeight = 0.8f),
            base.copy(noseHeight = 0.8f),
        )

        for (entry in cases) {
            val warped = applyPhotoFaceLiquifyToPixels(pixels, w, h, listOf(entry))
            assertFalse("各調整軸で画素変化が起きること: $entry", pixels.contentEquals(warped))
            assertEquals("顔領域外の左上隅は不変", pixels[0], warped[0])
            assertEquals("顔領域外の右下隅は不変", pixels[w * h - 1], warped[w * h - 1])
        }
    }

    @Test
    fun asymmetricEyeModeChangesOnlyTargetedEyeSide() {
        val w = 120
        val h = 120
        val pixels = createPatternPixels(w, h)
        val lm = PhotoFaceLandmarks.centered()
        val leftOnly = PhotoFaceLiquifyEntry(
            landmarks = lm,
            symmetricEyes = false,
            leftEyeSize = 0.85f,
            rightEyeSize = 0f,
        )
        val warped = applyPhotoFaceLiquifyToPixels(pixels, w, h, listOf(leftOnly))
        val rightEyeCenterIdx = (lm.rightEyeY * h).toInt() * w + (lm.rightEyeX * w).toInt()
        assertEquals("右目中心は変更されないこと", pixels[rightEyeCenterIdx], warped[rightEyeCenterIdx])

        // 左目周辺（中心から少しずれた位置）は変形されていること
        val leftSampleX = (lm.leftEyeX * w).toInt() + 4
        val leftSampleY = (lm.leftEyeY * h).toInt() + 2
        val leftSampleIdx = leftSampleY * w + leftSampleX
        assertNotEquals("左目周辺が変形されること", pixels[leftSampleIdx], warped[leftSampleIdx])
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeParameters() {
        PhotoFaceLiquifyEntry(foreheadHeight = 1.5f)
    }
}
