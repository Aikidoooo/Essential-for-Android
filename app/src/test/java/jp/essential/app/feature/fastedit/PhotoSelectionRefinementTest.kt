package jp.essential.app.feature.fastedit

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoSelectionRefinementTest {
    @Test fun expandAndContractRespectCanvasBoundary()=runBlocking<Unit> {
        val seed=ByteArray(25).also { it[12]=255.toByte() }
        val expanded=refinePhotoCoverage(seed,5,5,1,PhotoSelectionRefinementOperation.Expand)
        val expected=ByteArray(25)
        for(y in 1..3)for(x in 1..3)expected[y*5+x]=255.toByte()
        assertArrayEquals(expected,expanded)
        assertEquals("入力alphaを変更しない",255,seed[12].toInt() and 255)

        val contracted=refinePhotoCoverage(ByteArray(25){255.toByte()},5,5,1,PhotoSelectionRefinementOperation.Contract)
        for(y in 0 until 5)for(x in 0 until 5)
            assertEquals("縮小の境界 ($x,$y)",if(x in 1..3 && y in 1..3)255 else 0,contracted[y*5+x].toInt() and 255)
    }

    @Test fun featherUsesCanvasOutsideAsTransparentCoverage()=runBlocking<Unit> {
        val blurred=refinePhotoCoverage(ByteArray(81){255.toByte()},9,9,1,PhotoSelectionRefinementOperation.Feather)
        assertEquals(255,blurred[4*9+4].toInt() and 255)
        assertEquals(170,blurred[4].toInt() and 255)
        assertEquals(113,blurred[0].toInt() and 255)
    }

    @Test fun smoothRemovesIsolatedNoiseAndBorderExtractsAnEdgeRing()=runBlocking<Unit> {
        val isolated=ByteArray(49).also { it[24]=255.toByte() }
        val smoothed=refinePhotoCoverage(isolated,7,7,1,PhotoSelectionRefinementOperation.Smooth)
        assertEquals(0,smoothed[24].toInt() and 255)

        val border=refinePhotoCoverage(ByteArray(49){255.toByte()},7,7,1,PhotoSelectionRefinementOperation.Border)
        assertEquals(255,border[3].toInt() and 255)
        assertEquals(0,border[3*7+3].toInt() and 255)
    }
}
