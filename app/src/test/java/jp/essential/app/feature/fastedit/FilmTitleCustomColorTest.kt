package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FilmTitleCustomColorTest {
    @Test fun parserAcceptsSixDigitHexWithOptionalPrefixAndUsesOpaqueAlpha() {
        assertEquals(0xFF12ABEF.toInt(), parseFilmTitleHexColor("12abef"))
        assertEquals(0xFF12ABEF.toInt(), parseFilmTitleHexColor("#12ABEF"))
        assertEquals("12ABEF", filmTitleColorHex(0x8012ABEF.toInt()))
    }

    @Test fun parserRejectsIncompleteOrInvalidHexValues() {
        listOf("", "#", "ABC", "12ABF", "FF12ABEF", "GG12AB", "##12AB").forEach { value ->
            assertNull("拒否する入力: $value", parseFilmTitleHexColor(value))
        }
    }
}
