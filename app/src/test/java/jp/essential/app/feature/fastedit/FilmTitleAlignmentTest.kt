package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Test

class FilmTitleAlignmentTest {
    @Test fun defaultAlignmentIsCenteredAndAlignmentIsIndependentTitleState() {
        val title=FilmTitle("一行目\n二行目",100,900,.3f,.7f,.1f,0xFF123456.toInt(),0x88000000.toInt(),true,"serif","title")

        assertEquals(FilmTitleAlignment.Center,title.alignment)
        val rightAligned=title.copy(alignment=FilmTitleAlignment.Right)
        assertEquals(title,rightAligned.copy(alignment=FilmTitleAlignment.Center))
        assertEquals("本文は維持",title.text,rightAligned.text)
        assertEquals("タイムライン範囲は維持",100L,rightAligned.startMillis)
        assertEquals("キャンバス位置は維持",.3f,rightAligned.x,0f)
    }
}
