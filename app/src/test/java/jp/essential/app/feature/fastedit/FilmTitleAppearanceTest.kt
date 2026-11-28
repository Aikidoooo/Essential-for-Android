package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Test

class FilmTitleAppearanceTest {
    @Test fun appearanceCopyKeepsEachTitlesContentRangePositionAndIdentity() {
        val source=FilmTitle("書式元",300,900,.4f,.45f,.16f,0xFFFFD76C.toInt(),0x99000000.toInt(),true,"monospace","source")
        val targets=listOf(
            FilmTitle("一つ目",100,700,.15f,.25f,.05f,0xFF111111.toInt(),0,false,"serif","first"),
            FilmTitle("二つ目",1100,2100,.8f,.7f,.1f,-1,0x880000FF.toInt(),true,"sans-serif","second")
        )

        val applied=targets.map { it.withAppearanceFrom(source) }

        assertEquals(targets.map { it.copy(size=source.size,color=source.color,background=source.background,bold=source.bold,font=source.font) },applied)
        assertEquals(source,source.withAppearanceFrom(source))
    }
}
