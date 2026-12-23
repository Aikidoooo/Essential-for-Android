package jp.essential.app.feature.run

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** `HealthAnalytics` の期間集計・トレンド・ハイライト比較ロジックの単体テスト。 */
class HealthAnalyticsTest {
    private val today = LocalDate.of(2026, 12, 21)

    @Test fun computesWeeklyChartAndNiceYAxisMax() {
        val records = listOf(
            RunRecord("2026-12-15", steps = 3_500, distanceMeters = 2_450.0, calories = 80.0, activeMillis = 30 * 60_000L),
            RunRecord("2026-12-18", steps = 30_000, distanceMeters = 21_000.0, calories = 630.0, activeMillis = 190 * 60_000L),
            RunRecord("2026-12-20", steps = 34_800, distanceMeters = 24_360.0, calories = 730.0, activeMillis = 220 * 60_000L),
            RunRecord("2026-12-21", steps = 15_143, distanceMeters = 10_600.0, calories = 320.0, activeMillis = 95 * 60_000L),
        )
        val chart = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Week, today)
        assertEquals(7, chart.entries.size)
        assertEquals("火", chart.entries.first().axisLabel)
        assertEquals("月", chart.entries.last().axisLabel)
        assertEquals(15_143.0, chart.entries.last().value, 0.001)
        assertEquals(40_000.0, chart.yMax, 0.001)
        assertEquals(listOf(0.0, 20_000.0, 40_000.0), chart.yTicks)
        assertEquals(HealthTrendStatus.Unavailable, chart.trendStatus)
    }

    @Test fun computesWeeklyMonthlyAndYearlyHighlightsFromRealHistory() {
        val records = buildList {
            // 2025年（昨年平均 5,000 歩/日）
            add(RunRecord("2025-06-10", steps = 5_000, distanceMeters = 3_500.0, calories = 100.0))
            // 2026年11月（先月平均 6,681 歩/日）
            add(RunRecord("2026-11-10", steps = 6_681, distanceMeters = 4_400.0, calories = 115.0))
            // 2026年12月（今月平均）
            add(RunRecord("2026-12-18", steps = 20_000, distanceMeters = 12_000.0, calories = 350.0))
            add(RunRecord("2026-12-21", steps = 24_328, distanceMeters = 14_600.0, calories = 388.0))
        }
        val highlights = HealthAnalytics.buildHighlights(records, HealthMetric.Steps, today)
        assertNotNull(highlights.weekly)
        assertNotNull(highlights.monthly)
        assertNotNull(highlights.yearly)
        assertTrue(highlights.weekly!!.sentence.contains("過去7日間の平均歩数"))
        assertTrue(highlights.monthly!!.sentence.contains("今月は先月よりも"))
        assertTrue(highlights.yearly!!.sentence.contains("今年は昨年よりも"))
        assertEquals("12月", highlights.monthly!!.currentLabel)
        assertEquals("11月", highlights.monthly!!.previousLabel)
        assertEquals("2026年", highlights.yearly!!.currentLabel)
        assertEquals("2025年", highlights.yearly!!.previousLabel)
    }

    @Test fun returnsNullHighlightsWhenHistoryIsMissing() {
        val empty = HealthAnalytics.buildHighlights(emptyList(), HealthMetric.Distance, today)
        assertNull(empty.weekly)
        assertNull(empty.monthly)
        assertNull(empty.yearly)
    }

    @Test fun computesRisingTrendWhenRecentWeekExceedsPreviousWeek() {
        val records = buildList {
            for (d in 0..6) add(RunRecord(today.minusDays(d.toLong()).toString(), steps = 10_000))
            for (d in 7..13) add(RunRecord(today.minusDays(d.toLong()).toString(), steps = 5_000))
        }
        val chart = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Month, today)
        assertEquals(HealthTrendStatus.Rising, chart.trendStatus)
        assertEquals(31, chart.entries.size)
        assertEquals("平均", chart.summaryHeading)
        assertEquals("2026年11月21日〜12月21日", chart.summarySubtitle)
    }

    @Test fun computesDayHourlyChartAndLegacyFallback() {
        val hourly = mapOf(17 to 1_800L, 18 to 2_600L, 19 to 4_300L, 20 to 3_400L, 21 to 1_973L, 23 to 1_070L)
        val record = RunRecord(today.toString(), steps = 15_143L, hourlySteps = hourly)
        val chart = HealthAnalytics.buildChartData(listOf(record), HealthMetric.Steps, HealthPeriod.Day, today)
        assertEquals(24, chart.entries.size)
        assertEquals("0時", chart.entries[0].axisLabel)
        assertEquals("6時", chart.entries[6].axisLabel)
        assertEquals("12時", chart.entries[12].axisLabel)
        assertEquals("18時", chart.entries[18].axisLabel)
        assertEquals(1_070.0, chart.entries[23].value, 0.001)
        assertEquals("12月21日 23時00分〜0時00分", chart.entries[23].detailDateLabel)
        assertEquals("合計", chart.summaryHeading)
        assertEquals(15_143.0, chart.summaryValue, 0.001)
        assertEquals("今日", chart.summarySubtitle)
        assertEquals(6_000.0, chart.yMax, 0.001)
        assertEquals(listOf(0.0, 2_000.0, 4_000.0, 6_000.0), chart.yTicks)

        // 時間別データのない従来記録は合計値だけ正確に表示し、偽の時間バーは作らない。
        val legacy = RunRecord(today.toString(), steps = 9_500L)
        val legacyChart = HealthAnalytics.buildChartData(listOf(legacy), HealthMetric.Steps, HealthPeriod.Day, today)
        assertEquals(9_500.0, legacyChart.summaryValue, 0.001)
        assertTrue(legacyChart.entries.all { it.value == 0.0 })
    }

    @Test fun computesSixMonthsWeeklyAndYearMonthlyCharts() {
        val records = listOf(
            RunRecord("2026-07-10", steps = 5_000),
            RunRecord("2026-08-12", steps = 8_000),
            RunRecord("2026-12-02", steps = 28_500),
            RunRecord("2026-12-20", steps = 24_672),
        )
        val sixM = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.SixMonths, today)
        assertEquals(26, sixM.entries.size)
        assertEquals("1日の平均", sixM.summaryHeading)
        // 閲覧日（2026-12-21）を最終週の右端として未来日を含めない（182日間: 6/23〜12/21）。
        assertEquals("2026年6月23日〜12月21日", sixM.summarySubtitle)
        assertEquals("2026年12月15日〜21日", sixM.entries.last().detailDateLabel)
        assertEquals(HealthTrendStatus.None, sixM.trendStatus)
        assertEquals(30_000.0, sixM.yMax, 0.001)
        assertEquals(listOf(0.0, 10_000.0, 20_000.0, 30_000.0), sixM.yTicks)

        // 閲覧日を変えた場合、週・月・6か月すべての終端がその閲覧日へ追従する。
        val otherViewDay = LocalDate.of(2026, 12, 22)
        val weekOther = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Week, otherViewDay)
        val monthOther = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Month, otherViewDay)
        val sixMOther = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.SixMonths, otherViewDay)
        assertEquals("2026年12月16日〜22日", weekOther.summarySubtitle)
        assertEquals("2026年11月22日〜12月22日", monthOther.summarySubtitle)
        assertEquals("2026年6月24日〜12月22日", sixMOther.summarySubtitle)
        assertEquals("2026年12月16日〜22日", sixMOther.entries.last().detailDateLabel)

        val year = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Year, today)
        assertEquals(12, year.entries.size)
        assertEquals("1日の平均", year.summaryHeading)
        assertEquals("2026年", year.summarySubtitle)
        assertEquals("2026年12月", year.entries.last().detailDateLabel)
        assertEquals("1\n月", year.entries.first().axisLabel)
        assertEquals("12\n月", year.entries.last().axisLabel)
    }

    @Test fun shouldRunFullSyncForUpdateTriggersOncePerAppVersion() {
        assertTrue(HealthConnectSyncManager.shouldRunFullSyncForUpdate(lastFullSyncVersionCode = 0, currentVersionCode = 47))
        assertTrue(HealthConnectSyncManager.shouldRunFullSyncForUpdate(lastFullSyncVersionCode = 46, currentVersionCode = 47))
        assertTrue(HealthConnectSyncManager.shouldRunFullSyncForUpdate(lastFullSyncVersionCode = 47, currentVersionCode = 48))
        assertTrue(!HealthConnectSyncManager.shouldRunFullSyncForUpdate(lastFullSyncVersionCode = 47, currentVersionCode = 47))
        assertTrue(!HealthConnectSyncManager.shouldRunFullSyncForUpdate(lastFullSyncVersionCode = 48, currentVersionCode = 47))
    }

    @Test fun formatsDurationAsHourMinuteForCallout() {
        assertEquals("0h00m", HealthMetric.formatDurationHourMinute(0.0))
        assertEquals("0h45m", HealthMetric.formatDurationHourMinute(45.0))
        assertEquals("1h00m", HealthMetric.formatDurationHourMinute(60.0))
        assertEquals("2h03m", HealthMetric.formatDurationHourMinute(123.0))
        assertEquals("0h00m", HealthMetric.formatDurationHourMinute(-5.0))
        assertEquals("0h00m", HealthMetric.formatDurationHourMinute(Double.NaN))
    }

    @Test fun addStepsAccumulatesIntoSpecifiedHour() {
        val base = RunRecord(today.toString())
        val updated = base.addSteps(500L, 70.0, 60.0, hour = 23).addSteps(250L, 70.0, 60.0, hour = 23)
        assertEquals(750L, updated.steps)
        assertEquals(750L, updated.hourlySteps[23])
    }

    @Test fun mergeHealthConnectRecordUsesExactHealthConnectValues() {
        val local = RunRecord(
            date = today.toString(),
            steps = 3_000L,
            distanceMeters = 2_100.0,
            calories = 90.0,
            activeMillis = 25 * 60_000L,
            hourlySteps = mapOf(9 to 1_200L, 18 to 1_800L),
        )
        val incoming = HealthConnectDayAggregate(
            date = today,
            steps = 5_400L,
            distanceMeters = 1_800.0,
            calories = 165.0,
            activeMillis = 40 * 60_000L,
            hourlySteps = mapOf(9 to 900L, 18 to 2_400L, 20 to 1_500L),
        )
        val merged = HealthConnectSyncManager.mergeHealthConnectRecord(local, incoming)
        assertEquals(5_400L, merged.steps)
        assertEquals(1_800.0, merged.distanceMeters, 0.001)
        assertEquals(165.0, merged.calories, 0.001)
        assertEquals(40 * 60_000L, merged.activeMillis)
        assertEquals(900L, merged.hourlySteps[9])
        assertEquals(2_400L, merged.hourlySteps[18])
        assertEquals(1_500L, merged.hourlySteps[20])
    }

    @Test fun mergeHealthConnectRecordDoesNotInventDistanceOrActiveTimeWhenMissing() {
        val polluted = RunRecord(
            date = today.toString(),
            steps = 138L,
            distanceMeters = 96.6,
            calories = 6.0,
            activeMillis = 52_000L,
        )
        val stepsOnly = HealthConnectDayAggregate(date = today, steps = 87L, distanceMeters = 0.0, activeMillis = 0L)
        val merged = HealthConnectSyncManager.mergeHealthConnectRecord(polluted, stepsOnly)
        assertEquals(87L, merged.steps)
        assertEquals(0.0, merged.distanceMeters, 0.001)
        assertEquals(0.0, merged.calories, 0.001)
        assertEquals(0L, merged.activeMillis)

        val authoritative = HealthConnectSyncManager.applyAuthoritativeHealthConnectRecord(polluted, stepsOnly)
        assertEquals(87L, authoritative.steps)
        assertEquals(0.0, authoritative.distanceMeters, 0.001)
        assertEquals(0.0, authoritative.calories, 0.001)
        assertEquals(0L, authoritative.activeMillis)
    }

    @Test fun reconcileJourneyWithHistoryAppliesPastDistanceWithoutDoubleCountingOrRollback() {
        val tokyo = RunPrefecture(id = 13, name = "東京都", areaKm2 = 2_182.0)
        val history = listOf(
            RunRecord("2026-10-01", steps = 100_000, distanceMeters = 90_000.0),
            RunRecord("2026-11-01", steps = 120_000, distanceMeters = 110_000.0),
        )
        // 初回接続直後（distanceKm = 0.0）→ 過去全履歴 200km が反映され、東京都が達成状態になる。
        val applied = HealthConnectSyncManager.reconcileJourneyWithHistory(
            currentJourney = RunJourney(distanceKm = 0.0, currentId = 13),
            allRecords = history,
            prefectures = listOf(tokyo),
        )
        assertEquals(200.0, applied.distanceKm, 0.001)
        assertTrue(13 in applied.completed)

        // 再実行しても二重加算されない。
        val reapplied = HealthConnectSyncManager.reconcileJourneyWithHistory(
            currentJourney = applied,
            allRecords = history,
            prefectures = listOf(tokyo),
        )
        assertEquals(200.0, reapplied.distanceKm, 0.001)

        // 既にマップ進捗が大きい場合も巻き戻されない。
        val ahead = RunJourney(distanceKm = 250.0, currentId = 13, completed = setOf(13))
        val kept = HealthConnectSyncManager.reconcileJourneyWithHistory(
            currentJourney = ahead,
            allRecords = history,
            prefectures = listOf(tokyo),
        )
        assertEquals(250.0, kept.distanceKm, 0.001)
    }

    @Test fun applyAuthoritativeHealthConnectRecordRepairsInflatedDuplicateSteps() {
        // 旧方式（複数ソース生レコード加算）で 3 倍近くに膨張していた 2026-12-20 の記録
        val inflated = RunRecord(
            date = "2026-12-20",
            steps = 102_189L,
            distanceMeters = 71_500.0,
            calories = 2_400.0,
            activeMillis = 102_189L * 600L,
            hourlySteps = mapOf(14 to 5_000L),
        )
        // Health Connect 公式重複排除集計値（34,329 歩）
        val authoritative = HealthConnectDayAggregate(
            date = LocalDate.of(2026, 12, 20),
            steps = 34_329L,
            distanceMeters = 24_030.0,
            calories = 810.0,
            activeMillis = 34_329L * 600L,
            hourlySteps = mapOf(14 to 1_750L, 15 to 3_300L),
        )
        val repaired = HealthConnectSyncManager.applyAuthoritativeHealthConnectRecord(inflated, authoritative)
        assertEquals(34_329L, repaired.steps)
        assertEquals(24_030.0, repaired.distanceMeters, 0.001)
        assertEquals(810.0, repaired.calories, 0.001)
        assertEquals(1_750L, repaired.hourlySteps[14])
        assertEquals(3_300L, repaired.hourlySteps[15])
    }

    @Test fun rebuildJourneyFromHistoryCorrectsInflatedDistanceAndCompletedState() {
        val tokyo = RunPrefecture(id = 13, name = "東京都", areaKm2 = 2_182.0)
        val polluted = RunJourney(distanceKm = 400.0, currentId = 13, completed = setOf(13))
        val repairedHistory = listOf(RunRecord("2026-12-20", steps = 34_329L, distanceMeters = 24_000.0))
        val rebuilt = HealthConnectSyncManager.rebuildJourneyFromHistory(polluted, repairedHistory, listOf(tokyo))
        assertEquals(24.0, rebuilt.distanceKm, 0.001)
        assertTrue(rebuilt.completed.isEmpty())
    }

    @Test fun periodOffsetMovesAcrossAllPeriodsWithoutEnteringFuture() {
        val records = listOf(
            RunRecord("2025-05-10", steps = 7_000),
            RunRecord("2026-12-20", steps = 34_329),
        )
        // 日：offset -1 で昨日
        val yesterday = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Day, today, periodOffset = -1)
        assertEquals("2026/12/20", yesterday.rangeLabel)
        assertEquals("昨日", yesterday.summarySubtitle)
        assertEquals(true, yesterday.canGoNext)

        // 週：offset -1 で前の7日間
        val prevWeek = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Week, today, periodOffset = -1)
        assertEquals("2026年12月8日〜14日", prevWeek.summarySubtitle)

        // 月：offset -1 で1か月前の31日間
        val prevMonth = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Month, today, periodOffset = -1)
        assertEquals("2026年10月22日〜11月21日", prevMonth.summarySubtitle)

        // 6か月：offset -1 で前の6か月（2026-06-21 終端の 182 日間）
        val prevSix = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.SixMonths, today, periodOffset = -1)
        assertEquals("2025年12月22日〜2026年6月21日", prevSix.summarySubtitle)

        // 年：今年(2026) → 右スワイプ(-1) → 去年(2025)
        val lastYear = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Year, today, periodOffset = -1)
        assertEquals("2025年", lastYear.summarySubtitle)
        assertEquals(7_000.0, lastYear.entries[4].value, 0.001)

        // 未来方向(+1)は 0 にクランプされる
        val clamped = HealthAnalytics.buildChartData(records, HealthMetric.Steps, HealthPeriod.Year, today, periodOffset = +1)
        assertEquals("2026年", clamped.summarySubtitle)
        assertEquals(false, clamped.canGoNext)
    }

    @Test fun buildsShareSummaryWithGoalAndWeeklyAverage() {
        val todayRec = RunRecord(today.toString(), steps = 6_470, distanceMeters = 4_529.0, calories = 180.0, activeMillis = 48 * 60_000L)
        val text = HealthAnalytics.buildShareSummary(todayRec, listOf(todayRec), 8_000L, today)
        assertTrue(text.contains("Essential Health"))
        assertTrue(text.contains("6,470 歩"))
        assertTrue(text.contains("目標 8,000 歩"))
        assertTrue(text.contains("4.5 km"))
    }
}
