package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmFontReferenceTest {
    private val id = "0123456789abcdef0123456789abcdef"

    @Test fun customFontKeyRoundTripsAndSystemFamiliesStayDistinct() {
        val key = filmCustomFontKey(id)
        assertEquals("custom:$id", key)
        assertEquals(id, filmCustomFontId(key))
        assertNull(filmCustomFontId("custom:not-a-hash"))
        assertNull(filmCustomFontId("custom:${id.uppercase()}"))
        assertNull(filmCustomFontId("sans-serif"))
        assertTrue(isFilmSystemFont("sans-serif"))
        assertTrue(isFilmSystemFont("serif"))
        assertTrue(isFilmSystemFont("monospace"))
        assertFalse(isFilmSystemFont("custom:$id"))
        assertThrows(IllegalArgumentException::class.java) { filmCustomFontKey("abc") }
        assertThrows(IllegalArgumentException::class.java) { filmCustomFontKey(id.uppercase()) }
    }

    @Test fun titlesAcceptOnlySystemOrHashedFontReferences() {
        assertEquals("sans-serif", FilmTitle("標準").font)
        assertEquals("custom:$id", FilmTitle("読み込み", font = "custom:$id").font)
        assertThrows(IllegalArgumentException::class.java) { FilmTitle("不正", font = "my-font.ttf") }
        assertThrows(IllegalArgumentException::class.java) { FilmTitle("不正", font = "custom:xyz") }
        assertThrows(IllegalArgumentException::class.java) { FilmTitle("長すぎ", font = "a".repeat(81)) }
    }

    @Test fun duplicateAndAppearanceCopyKeepTheCustomFontReference() {
        val title = FilmTitle("読み込み", startMillis = 0, endMillis = 3000, font = "custom:$id", size = .12f)
        val duplicate = requireNotNull(title.duplicateAfter(5000))
        assertEquals("custom:$id", duplicate.font)
        assertEquals(title.size, duplicate.size, 0f)
        val source = title.copy(font = "serif", size = .2f, bold = false)
        assertEquals("serif", title.withAppearanceFrom(source).font)
        assertEquals("custom:$id", duplicate.withAppearanceFrom(title).font)
    }
}
