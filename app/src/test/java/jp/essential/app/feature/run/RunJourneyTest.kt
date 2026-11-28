package jp.essential.app.feature.run

import kotlin.math.PI
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

class RunJourneyTest {
    private val prefectures = (1..47).map { RunPrefecture(it, "県$it", 100.0) }
    private fun metersFor(area: Double) = sqrt(4 * PI * area) * 1000

    @Test fun startsInTokyoAndUsesCircumferenceArea() {
        val journey = RunJourney().advance(metersFor(25.0), prefectures)
        assertEquals(13, journey.currentId)
        assertEquals(25.0, journey.areaKm2, .000001)
        assertEquals(.25, journey.fraction(prefectures), .000001)
        assertTrue(journey.completed.isEmpty())
    }
    @Test fun splittingDistanceDoesNotChangeAward() {
        val whole = RunJourney().advance(30000.0, prefectures)
        var split = RunJourney()
        repeat(300) { split = split.advance(100.0, prefectures) }
        assertEquals(whole.areaKm2, split.areaKm2, .000001)
        assertEquals(whole.completed, split.completed)
    }
    @Test fun cannotLeaveUnfinishedPrefectureOrJumpAcrossJapan() {
        val initial = RunJourney()
        assertEquals(initial, initial.move(14, prefectures))
        val completed = initial.advance(metersFor(100.0), prefectures)
        assertEquals(completed, completed.move(47, prefectures))
        assertEquals(14, completed.move(14, prefectures).currentId)
    }
    @Test fun surplusCarriesOverAndCompletedAreaIsNeverSpentTwice() {
        val tokyo = RunJourney().advance(metersFor(150.0), prefectures)
        assertEquals(setOf(13), tokyo.completed)
        val kanagawa = tokyo.move(14, prefectures)
        assertEquals(.5, kanagawa.fraction(prefectures), .000001)
        assertEquals(kanagawa, kanagawa.move(13, prefectures))
        val further = kanagawa.advance(metersFor(230.0) - metersFor(150.0), prefectures)
        val back = further.move(13, prefectures)
        assertEquals(setOf(13, 14), back.completed)
        val yamanashi = back.move(19, prefectures)
        assertEquals(.3, yamanashi.fraction(prefectures), .000001)
    }
    @Test fun allFortySevenPrefecturesCanBeReachedIncludingIslands() {
        val reached = mutableSetOf(13)
        repeat(47) { reached.toList().forEach { reached.addAll(RunBorders.neighbors(it)) } }
        assertEquals((1..47).toSet(), reached)
        (1..47).forEach { id -> RunBorders.neighbors(id).forEach { other -> assertTrue(id in RunBorders.neighbors(other)) } }
        assertTrue(2 in RunBorders.neighbors(1))
        assertTrue(46 in RunBorders.neighbors(47))
    }
    @Test fun nationalCompletionStaysStableWhenMovingBack() {
        val state = RunJourney(distanceKm = metersFor(4700.0) / 1000, currentId = 13, completed = (1..47).toSet())
        assertEquals(47, state.move(14, prefectures).completed.size)
        assertEquals(1.0, state.fraction(prefectures), 0.0)
    }
}
