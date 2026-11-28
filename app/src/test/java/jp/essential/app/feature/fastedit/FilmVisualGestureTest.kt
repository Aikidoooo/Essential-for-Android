package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class FilmVisualGestureTest {
    @Test fun followsFingerSnapsToFramesAndReversesFromTheOriginalPosition() {
        val forward=filmVisualOffset(500,3000,6000,.5f,30,80f)
        val backward=filmVisualOffset(500,3000,6000,.5f,30,-80f)

        assertTrue(forward>500)
        assertTrue(backward<500)
        val frame=forward/(1000f/30f)
        assertEquals(frame.roundToInt().toFloat(),frame,.02f)
    }

    @Test fun clampsTheWholeLayerToTheProjectTimeline() {
        assertEquals(0L,filmVisualOffset(500,3000,6000,.1f,30,-10000f))
        assertEquals(3000L,filmVisualOffset(500,3000,6000,.1f,30,10000f))
        assertEquals(0L,filmVisualOffset(500,3000,2000,.1f,30,10000f))
    }
}
