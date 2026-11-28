package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class FilmTitleTextWidthTest {
    @Test fun widthDefaultsToCurrentLayoutAndStaysWithinSupportedRange() {
        val title=FilmTitle("既存の見出し")

        assertEquals("既定値は従来のレイアウト幅",1f,title.textWidth,0f)
        val narrow=title.copy(textWidth=.4f)
        assertEquals(.4f,narrow.textWidth,0f)
        assertEquals("幅以外の本文・尺・位置・書式を保つ",title,narrow.copy(textWidth=1f))
        assertEquals("全タイトル書式適用では幅を変えない",.4f,narrow.withAppearanceFrom(title.copy(textWidth=.8f)).textWidth,0f)

        try {
            title.copy(textWidth=FILM_TITLE_TEXT_WIDTH_MINIMUM-.01f)
            fail("下限より小さい幅は受け付けない")
        } catch (_:IllegalArgumentException) { }
    }
}
