package jp.essential.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemMotionTest {
    @Test fun virtualGpuUsesLightweightGlassWhilePhysicalPixelKeepsBackdrop() {
        assertTrue(usesLightweightGlass("ranchu", "generic"))
        assertTrue(usesLightweightGlass("goldfish", "generic"))
        assertTrue(usesLightweightGlass("generic", "sdk_gphone64_x86_64"))
        assertFalse(usesLightweightGlass("tangorpro", "tangorpro"))
        assertFalse(usesLightweightGlass("tokay", "tokay"))
    }

    @Test fun motionScaleFollowsSystemAndDisablesWithAccessibilityMotionReduction() {
        assertEquals(0f, normalizeSystemMotionScale(false, 1f), 0f)
        assertEquals(0f, normalizeSystemMotionScale(true, 0f), 0f)
        assertEquals(0f, normalizeSystemMotionScale(true, Float.NaN), 0f)
        assertEquals(.5f, normalizeSystemMotionScale(true, .5f), 0f)
        assertEquals(10f, normalizeSystemMotionScale(true, 12f), 0f)
    }

    @Test fun durationAndSpringSpeedUseTheSameSystemScale() {
        assertEquals(0, scaledMotionDurationMillis(420, 0f))
        assertEquals(210, scaledMotionDurationMillis(420, .5f))
        assertEquals(840, scaledMotionDurationMillis(420, 2f))
        assertEquals(4_200, scaledMotionDurationMillis(420, 12f))
        assertEquals(2_600f, scaledSpringStiffness(650f, .5f), .1f)
        assertEquals(162.5f, scaledSpringStiffness(650f, 2f), .1f)
    }
}
