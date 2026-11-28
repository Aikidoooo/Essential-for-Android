package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoColorValueTest {
    @Test fun knownHsvVectorsAndAllGrayBytesRoundTrip() {
        assertEquals(0xFFFF0000.toInt(),PhotoColorValue(0f,1f,1f).argb())
        assertEquals(0xFF00FF00.toInt(),PhotoColorValue(120f,1f,1f).argb())
        assertEquals(0x800000FF.toInt(),PhotoColorValue(240f,1f,1f,.5f).argb())
        assertEquals(0xFFFF0000.toInt(),PhotoColorValue(360f,1f,1f).argb())
        for(value in 0..255) {
            val color=0x93000000.toInt() or (value shl 16) or (value shl 8) or value
            assertEquals(color,PhotoColorValue.fromArgb(color).argb())
        }
        val random=java.util.Random(19)
        repeat(500) { val color=random.nextInt();assertEquals(color,PhotoColorValue.fromArgb(color).argb()) }
    }
    @Test fun hexPreservesAlphaAndRejectsIncompleteOrMalformedValues() {
        assertEquals(0xFF123ABC.toInt(),photoParseColorHex(" #123abc "))
        assertEquals(0x8044CCAA.toInt(),photoParseColorHex("#8044CCAA"))
        assertEquals("#8044CCAA",photoColorHex(0x8044CCAA.toInt()))
        assertEquals(0,photoParseColorHex("00000000"))
        listOf("","#12","#1234567","#GG0000","##123456","-123456").forEach { assertNull(photoParseColorHex(it)) }
    }
    @Test fun samplingEdgesAndValidationAreExplicit() {
        assertEquals(0,photoPixelIndex(-1f,8));assertEquals(7,photoPixelIndex(1f,8));assertEquals(4,photoPixelIndex(.5f,8))
        assertEquals(0,photoPixelIndex(1f,1))
        assertThrows(IllegalArgumentException::class.java) { photoPixelIndex(Float.NaN,8) }
        assertThrows(IllegalArgumentException::class.java) { PhotoColorValue(361f,1f,1f) }
        assertThrows(IllegalArgumentException::class.java) { PhotoColorValue(1f,Float.NaN,1f) }
    }
}
