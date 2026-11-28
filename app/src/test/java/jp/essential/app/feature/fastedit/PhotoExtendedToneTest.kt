package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoExtendedToneTest {
    private fun gray(v:Int)=0x93000000.toInt() or (v shl 16) or (v shl 8) or v
    private fun apply(v:PhotoAdjustments,pixel:Int)=PhotoToneMapping(v).apply(pixel)
    @Test fun endpointControlsPreserveOppositeRangeAndReachBlackAndWhite() {
        assertEquals(255,apply(PhotoAdjustments(whites=1f),gray(255)) and 255)
        assertTrue((apply(PhotoAdjustments(whites=-1f),gray(255)) and 255)<210)
        assertTrue((apply(PhotoAdjustments(blacks=1f),gray(0)) and 255)>40)
        assertEquals(0,apply(PhotoAdjustments(blacks=-1f),gray(0)) and 255)
        assertEquals(gray(64),apply(PhotoAdjustments(whites=-1f),gray(64)))
        assertEquals(gray(192),apply(PhotoAdjustments(blacks=1f),gray(192)))
    }
    @Test fun vibranceProtectsNeutralAndAlreadySaturatedColors() {
        val tone=PhotoAdjustments(vibrance=1f)
        for(v in 0..255)assertEquals(gray(v),apply(tone,gray(v)))
        val strong=0x93ff0000.toInt()
        assertEquals(strong,apply(tone,strong))
        val muted=0x93908078.toInt()
        val enhanced=apply(tone,muted)
        assertTrue((enhanced ushr 16 and 255)-(enhanced and 255)>0x90-0x78)
        val neutral=apply(PhotoAdjustments(vibrance=-1f),muted)
        assertEquals(neutral ushr 16 and 255,neutral and 255)
        assertEquals(muted ushr 24,enhanced ushr 24)
    }
    @Test fun tintMovesGreenAgainstMagentaAndRejectsInvalidValues() {
        val magenta=apply(PhotoAdjustments(tint=1f),gray(128))
        assertTrue((magenta ushr 16 and 255)>128)
        assertTrue((magenta ushr 8 and 255)<128)
        val green=apply(PhotoAdjustments(tint=-1f),gray(128))
        assertTrue((green ushr 8 and 255)>128)
        assertThrows(IllegalArgumentException::class.java) { PhotoAdjustments(vibrance=Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { PhotoAdjustments(whites=2f) }
    }
}
