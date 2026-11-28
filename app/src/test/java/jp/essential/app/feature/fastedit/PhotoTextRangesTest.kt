package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoTextRangesTest {
    private val red=-65536
    private val blue=-16776961

    @Test fun segmentsResolveLayerDefaultsAndRangeOverrides() {
        val text=PhotoText("abcdef",color=-1,bold=true,
            spans=listOf(PhotoTextSpan(1,3,color=red,bold=false,italic=true)))
        val segments=text.resolvedTextSegments()
        assertEquals(listOf(0 to 1,1 to 3,3 to 6),segments.map { it.start to it.end })
        assertTrue(segments[0].style.bold);assertEquals(-1,segments[0].style.color)
        assertFalse(segments[1].style.bold);assertTrue(segments[1].style.italic);assertEquals(red,segments[1].style.color)
        assertTrue(segments[2].style.bold);assertEquals(-1,segments[2].style.color)
        assertTrue(text.styleAt(0).bold);assertFalse(text.styleAt(2).bold)
    }

    @Test fun spanEditSplitsPreservesOtherOverridesAndMerges() {
        val text=PhotoText("abcdef",spans=listOf(PhotoTextSpan(0,2,bold=true)))
        val changed=text.withSpansIn(1,4) { it.copy(color=red) }
        assertEquals(listOf(0 to 1,1 to 2,2 to 4),changed.spans.map { it.start to it.end })
        assertTrue(changed.spans[0].bold==true);assertNull(changed.spans[0].color)
        assertTrue(changed.spans[1].bold==true);assertEquals(red,changed.spans[1].color)
        assertNull(changed.spans[2].bold);assertEquals(red,changed.spans[2].color)
        val widened=changed.withSpansIn(0,2) { it.copy(color=blue) }
        assertEquals(listOf(0 to 2,2 to 4),widened.spans.map { it.start to it.end })
        assertEquals(blue,widened.spans[0].color);assertEquals(red,widened.spans[1].color)
    }

    @Test fun spanEditCanReturnToLayerDefault() {
        val text=PhotoText("abcdef",color=red,bold=true,spans=listOf(PhotoTextSpan(2,4,color=blue,bold=false)))
        val cleared=text.withSpansIn(2,4) { it.copy(color=null,bold=null) }
        assertTrue(cleared.spans.isEmpty())
        assertEquals(red,cleared.styleAt(2).color);assertTrue(cleared.styleAt(2).bold)
    }

    @Test fun textEditClampsAndDropsSpans() {
        val text=PhotoText("abcdef",spans=listOf(PhotoTextSpan(0,2,bold=true),PhotoTextSpan(4,6,italic=true)))
        val shortened=text.withText("abcd")
        assertEquals(listOf(0 to 2),shortened.spans.map { it.start to it.end })
        assertTrue(shortened.withText("").spans.isEmpty())
    }

    @Test fun invalidSpansAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { PhotoTextSpan(2,2) }
        assertThrows(IllegalArgumentException::class.java) { PhotoText("abc",spans=listOf(PhotoTextSpan(1,4,bold=true))) }
        assertThrows(IllegalArgumentException::class.java) { PhotoText("abc",spans=listOf(PhotoTextSpan(2,3,bold=true),PhotoTextSpan(0,2,bold=true))) }
        assertThrows(IllegalArgumentException::class.java) { PhotoText("abc",spans=listOf(PhotoTextSpan(0,2),PhotoTextSpan(1,3,italic=true))) }
        assertThrows(IllegalArgumentException::class.java) { PhotoText("abc",spans=listOf(PhotoTextSpan(0,2))) }
    }

    @Test fun normalizeClampsDropsOverlapsAndMergesEqualStyles() {
        val normalized=normalizePhotoTextSpans(listOf(
            PhotoTextSpan(3,9,italic=true),PhotoTextSpan(0,2,bold=true),PhotoTextSpan(2,4,bold=true),
            PhotoTextSpan(6,8,italic=true)),5)
        assertEquals(listOf(0 to 4),normalized.map { it.start to it.end })
        assertTrue(normalized[0].bold==true)
    }

    @Test fun rangedDisplayTextKeepsCharacterPositions() {
        val text=PhotoText("Straße",allCaps=true)
        val display=text.rangedDisplayText()
        assertEquals(text.text.length,display.length)
        assertEquals('S',display[0]);assertEquals('E',display[5])
        assertEquals("Straße",PhotoText("Straße").rangedDisplayText())
    }
}
