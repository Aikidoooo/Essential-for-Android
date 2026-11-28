package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoEditReplayTest {
    @Test fun beginsAtOriginalAndEndsAtCurrentWithoutDuplicateFrames() {
        val first = PhotoDocument(all = PhotoAdjustments(exposure = .15f))
        val middle = PhotoDocument(all = PhotoAdjustments(exposure = .4f))
        val current = PhotoDocument(all = PhotoAdjustments(exposure = .8f))
            .createNamedVersion("保存版", 20L)

        val steps = PhotoEditReplay.steps(current, listOf(first, middle, middle))

        assertEquals(PhotoDocument(), steps.first())
        assertEquals(current.copy(versions = emptyList()), steps.last())
        assertEquals(steps.size, steps.distinct().size)
        assertNotEquals(steps.first(), steps.last())
    }

    @Test fun capsReplayAtSixStepsAndKeepsEndpoints() {
        val history = (1..10).map { amount ->
            PhotoDocument(all = PhotoAdjustments(exposure = amount / 12f))
        }
        val current = PhotoDocument(all = PhotoAdjustments(exposure = 1f))

        val steps = PhotoEditReplay.steps(current, history)

        assertEquals(PhotoEditReplay.MAX_STEPS, steps.size)
        assertEquals(PhotoDocument(), steps.first())
        assertEquals(current, steps.last())
        assertTrue(steps.zipWithNext().all { (left, right) -> left != right })
    }

    @Test fun unchangedPhotoHasNoShareableReplay() {
        assertEquals(1, PhotoEditReplay.steps(PhotoDocument(), emptyList()).size)
    }
}
