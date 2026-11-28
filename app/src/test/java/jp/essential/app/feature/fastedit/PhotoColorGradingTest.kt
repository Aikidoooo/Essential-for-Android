package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class PhotoColorGradingTest {
    @Test fun neutralIsExactAndColoredGradesPreserveAlphaAndFavorTonalRanges() {
        val neutral=PhotoGradingPipeline(PhotoColorGrading(shadows=PhotoGrade(240f)))
        for(pixel in listOf(0,0x80123456.toInt(),-1,0xFF000000.toInt()))assertEquals(pixel,neutral.apply(pixel))
        val pipeline=PhotoGradingPipeline(PhotoColorGrading(shadows=PhotoGrade(0f,.7f),highlights=PhotoGrade(240f,.7f)))
        val dark=pipeline.apply(0x80404040.toInt());val light=pipeline.apply(0x80BFBFBF.toInt())
        assertEquals(128,dark ushr 24);assertEquals(128,light ushr 24)
        assertTrue((dark ushr 16 and 255)>(dark and 255));assertTrue((light and 255)>(light ushr 16 and 255))
        for(level in 1..254) {
            val previous=pipeline.apply(-0x1000000 or ((level-1)*0x010101));val current=pipeline.apply(-0x1000000 or (level*0x010101))
            for(shift in listOf(0,8,16))assertTrue(abs((previous ushr shift and 255)-(current ushr shift and 255))<=4)
        }
    }
    @Test fun balanceBlendingAndGlobalLuminanceChangeSharedPipeline() {
        val grading=PhotoColorGrading(shadows=PhotoGrade(0f,1f),highlights=PhotoGrade(240f,1f))
        val pixel=0xFF808080.toInt()
        val a=PhotoGradingPipeline(grading.copy(balance=-1f)).apply(pixel)
        val b=PhotoGradingPipeline(grading.copy(balance=1f)).apply(pixel)
        assertTrue((a ushr 16 and 255)>(b ushr 16 and 255))
        assertNotEquals(PhotoGradingPipeline(grading.copy(blending=0f)).apply(0xFF606060.toInt()),PhotoGradingPipeline(grading.copy(blending=1f)).apply(0xFF606060.toInt()))
        val adjustments=PhotoAdjustments(grading=PhotoColorGrading(global=PhotoGrade(luminance=.5f)))
        assertTrue(adjustments.hasToneChanges);assertTrue((PhotoToneMapping(adjustments).apply(pixel) and 255)>128)
        assertThrows(IllegalArgumentException::class.java) { PhotoGrade(saturation=Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { PhotoColorGrading(balance=2f) }
    }
}
