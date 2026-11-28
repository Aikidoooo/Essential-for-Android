package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoTextParagraphTest {
    @Test fun spacingRejectsNonFiniteAndOutOfRangeValues() {
        for(value in listOf(Float.NaN,Float.POSITIVE_INFINITY,.49f,3.01f)) {
            assertThrows(IllegalArgumentException::class.java) { PhotoText("文字",lineSpacing=value) }
        }
        assertEquals(.5f,PhotoText("文字",lineSpacing=.5f).lineSpacing,0f)
        assertEquals(3f,PhotoText("文字",lineSpacing=3f).lineSpacing,0f)
    }
    @Test fun layerDuplicationPreservesParagraphStyleWithIndependentIdentity() {
        val text=PhotoText("一行\n二行",alignment=PhotoTextAlignment.Right,lineSpacing=1.8f,italic=true,allCaps=true,tracking=.25f,
            verticalPosition=PhotoTextVerticalPosition.Superscript,underline=true,strikethrough=true)
        val document=PhotoDocument(texts=listOf(text)).duplicateLayer(PhotoLayer.Text(text))
        val duplicate=document.texts.last()
        assertNotEquals(text.id,duplicate.id)
        assertEquals(text,duplicate.copy(id=text.id))
    }
    @Test fun trackingRejectsInvalidValues() {
        for(value in listOf(Float.NaN,Float.NEGATIVE_INFINITY,-.101f,1.001f)) {
            assertThrows(IllegalArgumentException::class.java) { PhotoText("文字",tracking=value) }
        }
        assertEquals(-.1f,PhotoText("文字",tracking=-.1f).tracking,0f)
        assertEquals(1f,PhotoText("文字",tracking=1f).tracking,0f)
    }
}
