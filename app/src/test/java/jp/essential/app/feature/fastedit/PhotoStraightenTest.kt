package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoStraightenTest {
    @Test fun ratiosFitCurrentCropAndRespectQuarterTurns() {
        val square=photoAspectCrop(PhotoRegion(),2f,1f,0)
        assertEquals(PhotoRegion(.25f,0f,.75f,1f),square)
        val portrait=photoAspectCrop(PhotoRegion(),2f,2f,1)
        assertEquals(.25f,portrait.right-portrait.left,.00001f)
        assertEquals(1f,portrait.bottom-portrait.top,.00001f)
        assertThrows(IllegalArgumentException::class.java) { photoAspectCrop(PhotoRegion(),0f,1f,0) }
    }
    @Test fun correctionKeepsCenterAndMapsAllCornersInsideSource() {
        for(aspect in listOf(.5f,1f,2f))for(angle in listOf(-45f,-12f,0f,20f,45f))for(rotation in 0..3) {
            val document=PhotoDocument(straighten=angle,rotation=rotation,mirror=true,crop=PhotoRegion(.1f,.2f,.9f,.8f))
            val center=photoSourcePoint(PhotoPoint(.5f,.5f),document,aspect)
            assertEquals(.5f,center.x,.00001f);assertEquals(.5f,center.y,.00001f)
            for(point in listOf(PhotoPoint(0f,0f),PhotoPoint(1f,0f),PhotoPoint(0f,1f),PhotoPoint(1f,1f))) {
                val source=photoSourcePoint(point,document,aspect)
                assertTrue(source.x in .09999f.. .90001f);assertTrue(source.y in .19999f.. .80001f)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { PhotoDocument(straighten=46f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoDocument(straighten=Float.NaN) }
    }
    @Test fun autoStraightenFindsPositiveAndNegativeHorizonAngles() {
        for (angle in listOf(-8.0, 6.5)) {
            val (width, height, pixels) = tiltedHorizon(angle)
            val correction = photoAutoStraightenCorrection(width, height, pixels)
            assertNotNull(correction)
            assertEquals(-angle.toFloat(), correction!!, .65f)
        }
    }
    @Test fun autoStraightenSkipsBlankAndVerticalEdges() {
        val width = 320
        val height = 240
        val blank = IntArray(width * height) { 0xFF303030.toInt() }
        assertNull(photoAutoStraightenCorrection(width, height, blank))
        val vertical = blank.copyOf()
        for (y in 20 until height - 20) for (x in 158..162) vertical[y * width + x] = 0xFFFFFFFF.toInt()
        assertNull(photoAutoStraightenCorrection(width, height, vertical))
    }
    @Test fun autoStraightenMapsMirroredAxesBackToGeometryAngle() {
        val (width, height, mirrored) = tiltedHorizon(-6.5)
        val (sameWidth, sameHeight, flipped) = tiltedHorizon(-6.5)
        val (bothWidth, bothHeight, bothFlipped) = tiltedHorizon(6.5)
        assertEquals(-6.5f, photoAutoStraightenCorrection(width, height, mirrored, mirror=true)!!, .65f)
        assertEquals(-6.5f, photoAutoStraightenCorrection(sameWidth, sameHeight, flipped, flip=true)!!, .65f)
        assertEquals(-6.5f, photoAutoStraightenCorrection(bothWidth, bothHeight, bothFlipped, mirror=true, flip=true)!!, .65f)
    }
    private fun tiltedHorizon(angleDegrees: Double): Triple<Int, Int, IntArray> {
        val width = 320
        val height = 240
        val pixels = IntArray(width * height) { 0xFF303030.toInt() }
        val slope = kotlin.math.tan(Math.toRadians(angleDegrees))
        for (x in 12 until width - 12) {
            val center = (height / 2.0 + slope * (x - width / 2.0)).toInt()
            for (offset in -3..3) pixels[(center + offset) * width + x] = 0xFFF0F0F0.toInt()
        }
        return Triple(width, height, pixels)
    }
}
