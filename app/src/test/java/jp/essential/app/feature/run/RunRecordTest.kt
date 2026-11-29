package jp.essential.app.feature.run

import org.junit.Assert.assertEquals
import org.junit.Test

class RunRecordTest {
    @Test fun counterIgnoresInitialValueRestartAndDayChange() {
        val counter = RunCounter()
        assertEquals(0L, counter.accept(1000, "2026-10-24"))
        assertEquals(12L, counter.accept(1012, "2026-10-24"))
        assertEquals(0L, counter.accept(1012, "2026-10-24"))
        assertEquals(0L, counter.accept(3, "2026-10-24"))
        assertEquals(2L, counter.accept(5, "2026-10-24"))
        assertEquals(0L, counter.accept(20, "2026-10-25"))
        assertEquals(4L, counter.accept(24, "2026-10-25"))
    }
    @Test fun counterAcceptsOfflineDeltaFromPersistedAnchor() {
        val counter = RunCounter(previous = 1000L, previousDate = "2026-10-24")
        assertEquals(150L, counter.accept(1150L, "2026-10-24"))
        assertEquals(1150L, counter.lastTotal)
        assertEquals("2026-10-24", counter.lastDate)
        assertEquals(0L, counter.accept(25L, "2026-10-24"))
        assertEquals(0L, counter.accept(40L, "2026-10-25"))
        assertEquals(5L, counter.accept(45L, "2026-10-25"))
    }
    @Test fun estimateAccumulatesWithoutChangingExistingMemo() {
        val record = RunRecord("2026-10-24", memo = "公園").addSteps(1000, 70.0, 60.0)
        assertEquals(1000L, record.steps)
        assertEquals(700.0, record.distanceMeters, 0.001)
        assertEquals(21.0, record.calories, 0.001)
        assertEquals("公園", record.memo)
        assertEquals(1500.0, record.addSteps(1000, 80.0, 60.0).distanceMeters, 0.001)
    }
}
