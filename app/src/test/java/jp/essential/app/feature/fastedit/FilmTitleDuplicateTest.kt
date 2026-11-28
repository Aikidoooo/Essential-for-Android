package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmTitleDuplicateTest {
    @Test fun duplicateUsesTheOriginalAppearanceAndStartsAtItsEnd() {
        val original = FilmTitle(
            text = "元タイトル",
            startMillis = 250L,
            endMillis = 1250L,
            x = .23f,
            y = .71f,
            size = .12f,
            color = 0xFFFFD76C.toInt(),
            background = 0x99000000.toInt(),
            bold = false,
            font = "serif",
            id = "original-title",
            alignment = FilmTitleAlignment.Right,
            textWidth = .55f
        )

        val duplicate = original.duplicateAfter(timelineDurationMillis = 3000L)!!

        assertEquals("複製は元タイトルの終了時刻から始まる", original.endMillis, duplicate.startMillis)
        assertEquals("元と同じ長さを持つ", 2250L, duplicate.endMillis)
        assertTrue("Project内で区別できるIDを割り当てる", duplicate.id != original.id)
        assertEquals("本文と外観をすべて保持する", original.copy(
            id = duplicate.id,
            startMillis = 1250L,
            endMillis = 2250L
        ), duplicate)
    }

    @Test fun duplicateDurationIsClampedToProjectEnd() {
        val original = FilmTitle("末尾近く", startMillis = 1700L, endMillis = 2900L, id = "near-end")

        val duplicate = original.duplicateAfter(timelineDurationMillis = 3000L)!!

        assertEquals(2900L, duplicate.startMillis)
        assertEquals("プロジェクト末尾を超えない", 3000L, duplicate.endMillis)
    }

    @Test fun duplicateIsUnavailableWhenNoTimelineRemains() {
        val original = FilmTitle("末尾", startMillis = 1000L, endMillis = 3000L, id = "at-end")

        assertNull(original.duplicateAfter(timelineDurationMillis = 3000L))
        assertNull(original.duplicateAfter(timelineDurationMillis = 2500L))
    }
}
