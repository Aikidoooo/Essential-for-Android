package jp.essential.app.feature.fastedit

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoMagicWandTest {
    @Test fun selectsOnlyTheFourConnectedPixelsWithinTheRgbTolerance() = runBlocking<Unit> {
        val red = 0xffff0000.toInt()
        val nearRed = 0xfffd0200.toInt()
        val blue = 0xff0000ff.toInt()
        val pixels = intArrayOf(
            red, nearRed, blue, red, red,
            red, red, blue, red, red,
            blue, blue, blue, blue, blue
        )
        val selected = photoMagicWandAlpha(5, 3, pixels, 0, 0, .02f)
        assertArrayEquals(byteArrayOf(-1, -1, 0, 0, 0, -1, -1, 0, 0, 0, 0, 0, 0, 0, 0), selected)
        val separateRegion = photoMagicWandAlpha(5, 3, pixels, 3, 0, 0f)
        assertArrayEquals(byteArrayOf(0, 0, 0, -1, -1, 0, 0, 0, -1, -1, 0, 0, 0, 0, 0), separateRegion)
    }

    @Test fun excludesTransparentPixelsAndRejectsAnInvisibleSeed() = runBlocking<Unit> {
        val pixels = intArrayOf(0xffff0000.toInt(), 0x00ff0000, 0xffff0000.toInt())
        assertArrayEquals(byteArrayOf(-1, 0, 0), photoMagicWandAlpha(3, 1, pixels, 0, 0, 0f))
        try {
            photoMagicWandAlpha(3, 1, pixels, 1, 0, 0f)
            throw AssertionError("透明画素は選択できない")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun repeatedAddAndSubtractTapsKeepTheExistingSelection() {
        val base=PhotoLayerMask(PhotoRegion(.05f,.1f,.35f,.65f))
        val area=PhotoLayerMask(PhotoRegion(.55f,.25f,.85f,.75f))
        val added=mergePhotoMagicWandSelection(base,area,PhotoMaskOperation.Add)
        assertEquals(1f,added.coverage(.2f,.4f),0f)
        assertEquals(1f,added.coverage(.7f,.5f),0f)
        assertEquals(0f,added.coverage(.45f,.5f),0f)
        val removed=mergePhotoMagicWandSelection(added,area,PhotoMaskOperation.Subtract)
        assertEquals(1f,removed.coverage(.2f,.4f),0f)
        assertEquals(0f,removed.coverage(.7f,.5f),0f)
    }

    @Test fun addingOrSubtractingFromAnInvertedCompositePreservesVisibleCoverage() {
        val first=PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.5f,.2f,.9f,.8f)))
        val cutout=PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.6f,.3f,.8f,.7f)),PhotoMaskOperation.Subtract)
        val current=PhotoLayerMask(PhotoRegion(.1f,.1f,.4f,.9f),components=listOf(first,cutout),outputInverted=true)
        val area=PhotoLayerMask(PhotoRegion(.2f,.4f,.3f,.65f))
        for(operation in listOf(PhotoMaskOperation.Add,PhotoMaskOperation.Subtract)) {
            val merged=mergePhotoMagicWandSelection(current,area,operation)
            for(x in 0..20)for(y in 0..20) {
                val u=x/20f;val v=y/20f
                val expected=combinePhotoMaskCoverage(current.coverage(u,v),area.coverage(u,v),operation)
                assertEquals("反転済み選択 $operation at $u,$v",expected,merged.coverage(u,v),.00001f)
            }
        }
    }
}
