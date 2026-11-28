package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmReverseClockTest {
    @Test fun previewClockRunsFromWindowEndToStartOnlyWhenReversed() {
        val settings = FastEditSettings(start = .25f, end = .75f, speed = 2f)
        assertEquals(2000L, filmPreviewSourceMillis(settings, 8000, 1000, 1000))
        assertEquals(6000L, filmPreviewSourceMillis(settings, 8000, 1000, 1000, reverse = true))
        assertEquals(5000L, filmPreviewSourceMillis(settings, 8000, 1000, 1500, reverse = true))
        assertEquals(2000L, filmPreviewSourceMillis(settings, 8000, 1000, 9000, reverse = true))
        assertEquals(6000L, filmPreviewSourceMillis(settings, 8000, 1000, 0, reverse = true))
    }

    @Test fun reverseAudioAutomationMovesTheSourceClockBackwards() {
        val fade = FilmSourceFade(1000, 5000, 1000, 1000)
        val reversed = filmAudioAutomationFilter(emptyList(), 1000, 2f, fade, reverseSourceEndMillis = 5000)
        assertTrue(reversed.contains("5.000000000-t*2.000000000"))
        // 逆再生でも同じ素材フェードを使い、出力時刻から素材時刻を引く。
        assertEquals("", filmAudioAutomationFilter(emptyList(), 1000, 2f, FilmSourceFade(0, 5000)))
        val forward = filmAudioAutomationFilter(emptyList(), 1000, 2f, fade)
        assertTrue(forward.contains("t*2.000000000+1.000000000"))
    }
}
