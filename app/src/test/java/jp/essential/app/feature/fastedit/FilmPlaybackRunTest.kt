package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class FilmPlaybackRunTest {
    @Test fun nativeAndTimelineEndNotifyOnceAndReplayStartsAnotherRun() {
        val run=FilmPlaybackRun();var notifications=0
        run.request()
        repeat(2) { if(run.finish())notifications++ }
        assertEquals(1,notifications)
        run.request()
        if(run.finish())notifications++
        assertEquals(2,notifications)
    }
    @Test fun pausedSeekAndLateEndAfterCancellationDoNotAdvance() {
        val run=FilmPlaybackRun()
        assertFalse(run.finish())
        run.request();run.cancel()
        assertFalse(run.finish())
        run.request();assertTrue(run.finish())
    }
    @Test fun oldDisposedRunCannotConsumeTheReplacementRequest() {
        val old=FilmPlaybackRun();old.request();old.cancel()
        val replacement=FilmPlaybackRun();replacement.request()
        assertFalse(old.finish());assertTrue(replacement.finish());assertFalse(replacement.finish())
    }
}
