package jp.essential.app.feature.run

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/** Health画面で扱う指標種別。 */
internal enum class HealthMetric(
    val title: String,
    val shortTitle: String,
    val unit: String,
    val dailyUnit: String,
    val averageLabel: String,
    val decimals: Int,
    val aboutText: String,
) {
    Steps(
        title = "歩数",
        shortTitle = "歩数",
        unit = "歩",
        dailyUnit = "歩/日",
        averageLabel = "平均歩数",
        decimals = 0,
        aboutText = "歩数とは、1日で歩いた歩数のことです。端末の歩数計センサーが、ウォーキング、ランニング、階段の上り下りや日々の移動に伴う動作を自動で記録します。",
    ),
    Distance(
        title = "ウォーキング＋ランニングの距離",
        shortTitle = "距離",
        unit = "km",
        dailyUnit = "km/日",
        averageLabel = "平均距離",
        decimals = 1,
        aboutText = "歩数と設定した歩幅から算出した、1日の推定移動距離です。共有タブの体格設定から歩幅を調整すると、より正確な距離に近づきます。",
    ),
    ActiveEnergy(
        title = "アクティブエネルギー",
        shortTitle = "アクティブエネルギー",
        unit = "kcal",
        dailyUnit = "kcal/日",
        averageLabel = "平均キロカロリー",
        decimals = 0,
        aboutText = "歩行やランニングなどの身体活動で消費した推定エネルギーです。基礎代謝（安静時の消費エネルギー）は含まれていません。",
    ),
    ActiveTime(
        title = "歩行時間",
        shortTitle = "歩行時間",
        unit = "分",
        dailyUnit = "分/日",
        averageLabel = "平均時間",
        decimals = 0,
        aboutText = "1日の中で記録された移動・歩行の合計時間（分）です。Health Connect 連携時は取得できた公式記録をそのまま表示します。",
    ),
    ;

    fun valueOf(record: RunRecord): Double = when (this) {
        Steps -> record.steps.toDouble()
        Distance -> (record.distanceMeters / 1000.0).coerceAtLeast(0.0)
        ActiveEnergy -> record.calories.coerceAtLeast(0.0)
        ActiveTime -> (record.activeMillis / 60_000.0).coerceAtLeast(0.0)
    }

    /** 1日の値のうち指定時間（0..23）の実記録歩数比率で按分した値を返す。 */
    fun hourlyValueOf(record: RunRecord, hour: Int): Double {
        val hourlySteps = record.hourlySteps[hour] ?: 0L
        if (hourlySteps <= 0L) return 0.0
        if (this == Steps) return hourlySteps.toDouble()
        val totalSteps = record.steps.coerceAtLeast(1L).toDouble()
        val fraction = (hourlySteps.toDouble() / totalSteps).coerceIn(0.0, 1.0)
        return valueOf(record) * fraction
    }

    fun formatValue(value: Double): String {
        val safe = if (value.isFinite()) value.coerceAtLeast(0.0) else 0.0
        return if (decimals == 0) {
            String.format(Locale.US, "%,d", safe.roundToLong())
        } else {
            String.format(Locale.US, "%,.${decimals}f", safe)
        }
    }

    companion object {
        /** 分値を `〇h〇〇m` 形式（例: 123 → `2h03m`, 45 → `0h45m`）へ整形する。 */
        fun formatDurationHourMinute(minutesValue: Double): String {
            val totalMinutes = if (minutesValue.isFinite()) minutesValue.coerceAtLeast(0.0).roundToLong() else 0L
            val hours = totalMinutes / 60L
            val minutes = totalMinutes % 60L
            return String.format(Locale.US, "%dh%02dm", hours, minutes)
        }
    }
}

/** グラフ表示期間（iOSヘルスケア準拠の5区分）。 */
internal enum class HealthPeriod(val label: String) {
    Day("日"),
    Week("週"),
    Month("月"),
    SixMonths("6か月"),
    Year("年"),
}

/** 縦棒グラフの1本分のデータ。 */
internal data class HealthBarEntry(
    val key: String,
    val axisLabel: String,
    val detailDateLabel: String,
    val summaryLabel: String,
    val value: Double,
    val hasData: Boolean,
    val showDividerBefore: Boolean = false,
)

/** 期間チャート全体の集計結果。 */
internal data class HealthChartData(
    val period: HealthPeriod,
    val metric: HealthMetric,
    val entries: List<HealthBarEntry>,
    val yMax: Double,
    val yTicks: List<Double>,
    val rangeLabel: String,
    val totalValue: Double,
    val averageValue: Double,
    val summaryHeading: String,
    val summaryValue: Double,
    val summarySubtitle: String,
    val trendStatus: HealthTrendStatus,
    val periodOffset: Int = 0,
    val canGoNext: Boolean = false,
)

/** トレンド欄の表示状態。 */
internal enum class HealthTrendStatus(val label: String) {
    Unavailable("使用不可"),
    None("なし"),
    Rising("上昇傾向"),
    Steady("横ばい"),
    Declining("低下傾向"),
}

/** 毎週の7日間平均ハイライトカード用データ。 */
internal data class HealthWeeklyHighlight(
    val metric: HealthMetric,
    val sentence: String,
    val averageValue: Double,
    val bars: List<HealthBarEntry>,
    val yMax: Double,
)

/** 毎月／毎年の2期間比較ハイライトカード用データ。 */
internal data class HealthComparisonHighlight(
    val metric: HealthMetric,
    val sectionTitle: String,
    val sentence: String,
    val currentLabel: String,
    val currentValue: Double,
    val previousLabel: String,
    val previousValue: Double,
)

/** 指標1件に紐づくハイライト一式。 */
internal data class HealthMetricHighlights(
    val metric: HealthMetric,
    val weekly: HealthWeeklyHighlight?,
    val monthly: HealthComparisonHighlight?,
    val yearly: HealthComparisonHighlight?,
) {
    val hasAny: Boolean get() = weekly != null || monthly != null || yearly != null
}

/** `RunRecord` 履歴から iOS ヘルスケア風のグラフ・トレンド・ハイライトを集計する純粋ロジック。 */
internal object HealthAnalytics {
    private val slashFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")
    private val yearMonthFormatter = DateTimeFormatter.ofPattern("yyyy年M月")

    /** 記録リストを日付キーのマップへ変換する。不正日付文字列は安全に無視する。 */
    fun toDateMap(records: List<RunRecord>): Map<LocalDate, RunRecord> {
        val map = linkedMapOf<LocalDate, RunRecord>()
        for (record in records) {
            val date = runCatching { LocalDate.parse(record.date) }.getOrNull() ?: continue
            val existing = map[date]
            if (existing == null || record.steps >= existing.steps) {
                map[date] = record
            }
        }
        return map
    }

    /**
     * 指定した指標と期間の棒グラフ・未選択サマリー・Y軸目盛り・トレンドを算出する。
     * 週・月・6か月の期間範囲はすべて閲覧日（`today`）＋ `periodOffset`（0以下）の基準点を右端として計算し、未来日を含めない。
     */
    fun buildChartData(
        records: List<RunRecord>,
        metric: HealthMetric,
        period: HealthPeriod,
        today: LocalDate = LocalDate.now(),
        periodOffset: Int = 0,
    ): HealthChartData {
        val safeOffset = periodOffset.coerceAtMost(0)
        val anchorDate = when (period) {
            HealthPeriod.Day -> today.plusDays(safeOffset.toLong())
            HealthPeriod.Week -> today.plusDays(safeOffset.toLong() * 7L)
            HealthPeriod.Month -> today.plusMonths(safeOffset.toLong())
            HealthPeriod.SixMonths -> today.plusMonths(safeOffset.toLong() * 6L)
            HealthPeriod.Year -> today.plusYears(safeOffset.toLong())
        }
        val byDate = toDateMap(records)
        val entries: List<HealthBarEntry>
        val rangeLabel: String
        val summaryHeading: String
        val summaryValue: Double
        val summarySubtitle: String
        val total: Double
        val avg: Double

        when (period) {
            HealthPeriod.Day -> {
                val targetDate = anchorDate
                val record = byDate[targetDate]
                entries = buildDayEntries(record, metric, targetDate)
                val dayTotal = record?.let(metric::valueOf) ?: 0.0
                val positiveHours = entries.filter { it.hasData && it.value > 0.0 }.map { it.value }
                total = dayTotal
                avg = if (positiveHours.isNotEmpty()) positiveHours.average() else 0.0
                rangeLabel = targetDate.format(slashFormatter)
                summaryHeading = "合計"
                summaryValue = dayTotal
                summarySubtitle = daySubtitle(targetDate, today)
            }

            HealthPeriod.Week -> {
                entries = buildWeekEntries(byDate, metric, anchorDate)
                val positive = entries.filter { it.hasData && it.value > 0.0 }.map { it.value }
                total = entries.sumOf { it.value }
                avg = if (positive.isNotEmpty()) positive.average() else 0.0
                val start = anchorDate.minusDays(6)
                rangeLabel = formatJapaneseDateRange(start, anchorDate)
                summaryHeading = "平均"
                summaryValue = avg
                summarySubtitle = rangeLabel
            }

            HealthPeriod.Month -> {
                entries = buildMonthEntries(byDate, metric, anchorDate)
                val positive = entries.filter { it.hasData && it.value > 0.0 }.map { it.value }
                total = entries.sumOf { it.value }
                avg = if (positive.isNotEmpty()) positive.average() else 0.0
                val start = anchorDate.minusDays(30)
                rangeLabel = formatJapaneseDateRange(start, anchorDate)
                summaryHeading = "平均"
                summaryValue = avg
                summarySubtitle = rangeLabel
            }

            HealthPeriod.SixMonths -> {
                val (weekEntries, start, end, overallAvg) = buildSixMonthEntries(byDate, metric, anchorDate)
                entries = weekEntries
                total = weekEntries.sumOf { it.value }
                avg = overallAvg
                rangeLabel = formatJapaneseDateRange(start, end)
                summaryHeading = "1日の平均"
                summaryValue = overallAvg
                summarySubtitle = rangeLabel
            }

            HealthPeriod.Year -> {
                val (monthEntries, overallAvg) = buildYearEntries(byDate, metric, anchorDate)
                entries = monthEntries
                total = monthEntries.sumOf { it.value }
                avg = overallAvg
                rangeLabel = "${anchorDate.year}年"
                summaryHeading = "1日の平均"
                summaryValue = overallAvg
                summarySubtitle = rangeLabel
            }
        }

        val maxVal = entries.filter { it.hasData && it.value > 0.0 }.maxOfOrNull { it.value } ?: 0.0
        val (yMax, yTicks) = computeNiceAxisScale(maxVal, metric, period)
        val trend = when (period) {
            HealthPeriod.SixMonths -> computeSixMonthTrend(entries)
            else -> computeTrend(byDate, metric, anchorDate)
        }

        return HealthChartData(
            period = period,
            metric = metric,
            entries = entries,
            yMax = yMax,
            yTicks = yTicks,
            rangeLabel = rangeLabel,
            totalValue = total,
            averageValue = avg,
            summaryHeading = summaryHeading,
            summaryValue = summaryValue,
            summarySubtitle = summarySubtitle,
            trendStatus = trend,
            periodOffset = safeOffset,
            canGoNext = safeOffset < 0,
        )
    }

    /** 24時間の時間帯別バーを生成する。実時間バケットがない日はバーを捏造せず空表示にする。 */
    private fun buildDayEntries(
        record: RunRecord?,
        metric: HealthMetric,
        date: LocalDate,
    ): List<HealthBarEntry> = (0..23).map { hour ->
        val value = record?.let { metric.hourlyValueOf(it, hour) } ?: 0.0
        val endHour = (hour + 1) % 24
        HealthBarEntry(
            key = "${date}_$hour",
            axisLabel = if (hour % 6 == 0) "${hour}時" else "",
            detailDateLabel = "${date.monthValue}月${date.dayOfMonth}日 ${hour}時00分〜${endHour}時00分",
            summaryLabel = "合計",
            value = value,
            hasData = value > 0.0,
            showDividerBefore = hour % 6 == 0,
        )
    }

    private fun buildWeekEntries(
        byDate: Map<LocalDate, RunRecord>,
        metric: HealthMetric,
        today: LocalDate,
    ): List<HealthBarEntry> = (6 downTo 0).map { offset ->
        val date = today.minusDays(offset.toLong())
        val value = byDate[date]?.let(metric::valueOf) ?: 0.0
        HealthBarEntry(
            key = date.toString(),
            axisLabel = japaneseDayLabel(date.dayOfWeek),
            detailDateLabel = date.format(slashFormatter),
            summaryLabel = "合計",
            value = value,
            hasData = value > 0.0,
            showDividerBefore = true,
        )
    }

    /** 直近31日間（`today-30` 〜 `today`）の日別バー。日曜日に破線と日ラベルを配置する。 */
    private fun buildMonthEntries(
        byDate: Map<LocalDate, RunRecord>,
        metric: HealthMetric,
        today: LocalDate,
    ): List<HealthBarEntry> = (30 downTo 0).map { offset ->
        val date = today.minusDays(offset.toLong())
        val value = byDate[date]?.let(metric::valueOf) ?: 0.0
        val isSunday = date.dayOfWeek == DayOfWeek.SUNDAY
        val label = when {
            !isSunday -> ""
            offset <= 1 -> "${date.dayOfMonth}"
            else -> "${date.dayOfMonth}日"
        }
        HealthBarEntry(
            key = date.toString(),
            axisLabel = label,
            detailDateLabel = date.format(slashFormatter),
            summaryLabel = "合計",
            value = value,
            hasData = value > 0.0,
            showDividerBefore = isSunday,
        )
    }

    private data class SixMonthResult(
        val entries: List<HealthBarEntry>,
        val startDate: LocalDate,
        val endDate: LocalDate,
        val dailyAverage: Double,
    )

    /** 閲覧日（`today`）を基準点とした過去26週間（182日間・未来日を含まない）の週次バー。 */
    private fun buildSixMonthEntries(
        byDate: Map<LocalDate, RunRecord>,
        metric: HealthMetric,
        today: LocalDate,
    ): SixMonthResult {
        val lastWeekEnd = today
        val firstWeekStart = today.minusDays(25L * 7L + 6L)

        val allPositiveDaily = mutableListOf<Double>()
        val entries = (0..25).map { weekIdx ->
            val weekEnd = today.minusWeeks((25 - weekIdx).toLong())
            val weekStart = weekEnd.minusDays(6)
            val weekValues = (0..6).mapNotNull { dayIdx ->
                val d = weekStart.plusDays(dayIdx.toLong())
                byDate[d]?.let(metric::valueOf)?.takeIf { it > 0.0 }
            }
            allPositiveDaily.addAll(weekValues)
            val weekAvg = if (weekValues.isNotEmpty()) weekValues.average() else 0.0
            val monthDate = (0..6).map { weekStart.plusDays(it.toLong()) }.firstOrNull { it.dayOfMonth == 1 }
            val showMonthMarker = monthDate != null
            HealthBarEntry(
                key = weekStart.toString(),
                axisLabel = if (showMonthMarker) "${monthDate.monthValue}月" else "",
                detailDateLabel = formatJapaneseDateRange(weekStart, weekEnd),
                summaryLabel = "1日の平均",
                value = weekAvg,
                hasData = weekValues.isNotEmpty(),
                showDividerBefore = showMonthMarker || weekIdx == 0,
            )
        }

        val overallAvg = if (allPositiveDaily.isNotEmpty()) allPositiveDaily.average() else 0.0
        return SixMonthResult(entries, firstWeekStart, lastWeekEnd, overallAvg)
    }

    private data class YearResult(
        val entries: List<HealthBarEntry>,
        val dailyAverage: Double,
    )

    /** 今年の1月〜12月の月別バー（`1\n月`〜`12\n月` で23dpスロットでも衝突しない表記）。 */
    private fun buildYearEntries(
        byDate: Map<LocalDate, RunRecord>,
        metric: HealthMetric,
        today: LocalDate,
    ): YearResult {
        val year = today.year
        val allPositiveDaily = mutableListOf<Double>()
        val entries = (1..12).map { month ->
            val ym = YearMonth.of(year, month)
            val monthValues = byDate.entries
                .filter { YearMonth.from(it.key) == ym }
                .map { metric.valueOf(it.value) }
                .filter { it > 0.0 }
            allPositiveDaily.addAll(monthValues)
            val avg = if (monthValues.isNotEmpty()) monthValues.average() else 0.0
            HealthBarEntry(
                key = ym.toString(),
                axisLabel = "${month}\n月",
                detailDateLabel = ym.format(yearMonthFormatter),
                summaryLabel = "1日の平均",
                value = avg,
                hasData = monthValues.isNotEmpty(),
                showDividerBefore = true,
            )
        }
        val overallAvg = if (allPositiveDaily.isNotEmpty()) allPositiveDaily.average() else 0.0
        return YearResult(entries, overallAvg)
    }

    /** 直近7日間の平均と、その前7日間の平均からトレンド判定を返す。 */
    internal fun computeTrend(
        byDate: Map<LocalDate, RunRecord>,
        metric: HealthMetric,
        today: LocalDate,
    ): HealthTrendStatus {
        val recent = (0..6).mapNotNull { offset ->
            byDate[today.minusDays(offset.toLong())]?.let(metric::valueOf)?.takeIf { it > 0.0 }
        }
        val previous = (7..13).mapNotNull { offset ->
            byDate[today.minusDays(offset.toLong())]?.let(metric::valueOf)?.takeIf { it > 0.0 }
        }
        if (recent.size < 3 || previous.size < 3) return HealthTrendStatus.Unavailable
        val recentAvg = recent.average()
        val prevAvg = previous.average()
        if (prevAvg <= 0.0) return HealthTrendStatus.Unavailable
        val ratio = (recentAvg - prevAvg) / prevAvg
        return when {
            ratio >= 0.08 -> HealthTrendStatus.Rising
            ratio <= -0.08 -> HealthTrendStatus.Declining
            else -> HealthTrendStatus.Steady
        }
    }

    /**
     * 6か月表示のトレンド判定。
     * 十分な長期比較ができない場合でも複数週の記録があれば「なし」を返す。
     */
    private fun computeSixMonthTrend(weeklyEntries: List<HealthBarEntry>): HealthTrendStatus {
        val activeCount = weeklyEntries.count { it.hasData && it.value > 0.0 }
        if (activeCount < 3) return HealthTrendStatus.Unavailable
        val earlier = weeklyEntries.take(13).filter { it.hasData && it.value > 0.0 }.map { it.value }
        val recent = weeklyEntries.drop(13).filter { it.hasData && it.value > 0.0 }.map { it.value }
        if (earlier.size < 6 || recent.size < 6) return HealthTrendStatus.None
        val earlierAvg = earlier.average()
        val recentAvg = recent.average()
        if (earlierAvg <= 0.0) return HealthTrendStatus.None
        val ratio = (recentAvg - earlierAvg) / earlierAvg
        return when {
            ratio >= 0.12 -> HealthTrendStatus.Rising
            ratio <= -0.12 -> HealthTrendStatus.Declining
            else -> HealthTrendStatus.None
        }
    }

    /** 指標ごとの毎週・毎月・毎年のハイライトカードを算出する。実データがない区分は null。 */
    fun buildHighlights(
        records: List<RunRecord>,
        metric: HealthMetric,
        today: LocalDate = LocalDate.now(),
    ): HealthMetricHighlights {
        val byDate = toDateMap(records)

        // 1. 毎週のハイライト（過去7日間）
        val weekBars = buildWeekEntries(byDate, metric, today)
        val weekValues = weekBars.filter { it.hasData && it.value > 0.0 }.map { it.value }
        val weekly = if (weekValues.isNotEmpty()) {
            val avg = weekValues.average()
            val formatted = metric.formatValue(avg)
            val sentence = when (metric) {
                HealthMetric.Steps -> "過去7日間の平均歩数は${formatted}歩でした。"
                HealthMetric.Distance -> "過去7日間のウォーキングとランニングの距離は平均${formatted}キロメートルでした。"
                HealthMetric.ActiveEnergy -> "過去7日間の消費量は1日平均${formatted}キロカロリーでした。"
                HealthMetric.ActiveTime -> "過去7日間の平均歩行時間は${formatted}分でした。"
            }
            HealthWeeklyHighlight(
                metric = metric,
                sentence = sentence,
                averageValue = avg,
                bars = weekBars,
                yMax = (weekValues.maxOrNull() ?: 1.0).coerceAtLeast(avg * 1.15).coerceAtLeast(1.0),
            )
        } else null

        // 2. 毎月のハイライト（今月 vs 先月）
        val thisMonth = YearMonth.from(today)
        val lastMonth = thisMonth.minusMonths(1)
        val thisMonthAvg = dailyAverageIn(byDate, metric) { YearMonth.from(it) == thisMonth }
        val lastMonthAvg = dailyAverageIn(byDate, metric) { YearMonth.from(it) == lastMonth }
        val monthly = if (thisMonthAvg != null && lastMonthAvg != null) {
            HealthComparisonHighlight(
                metric = metric,
                sectionTitle = "毎月のハイライト",
                sentence = comparisonSentence(
                    metric = metric,
                    currentPeriodName = "今月",
                    previousPeriodName = "先月",
                    current = thisMonthAvg,
                    previous = lastMonthAvg,
                ),
                currentLabel = "${thisMonth.monthValue}月",
                currentValue = thisMonthAvg,
                previousLabel = "${lastMonth.monthValue}月",
                previousValue = lastMonthAvg,
            )
        } else null

        // 3. 毎年のハイライト（今年 vs 昨年）
        val thisYear = today.year
        val lastYear = thisYear - 1
        val thisYearAvg = dailyAverageIn(byDate, metric) { it.year == thisYear }
        val lastYearAvg = dailyAverageIn(byDate, metric) { it.year == lastYear }
        val yearly = if (thisYearAvg != null && lastYearAvg != null) {
            HealthComparisonHighlight(
                metric = metric,
                sectionTitle = "毎年のハイライト",
                sentence = comparisonSentence(
                    metric = metric,
                    currentPeriodName = "今年",
                    previousPeriodName = "昨年",
                    current = thisYearAvg,
                    previous = lastYearAvg,
                ),
                currentLabel = "${thisYear}年",
                currentValue = thisYearAvg,
                previousLabel = "${lastYear}年",
                previousValue = lastYearAvg,
            )
        } else null

        return HealthMetricHighlights(metric, weekly, monthly, yearly)
    }

    private fun dailyAverageIn(
        byDate: Map<LocalDate, RunRecord>,
        metric: HealthMetric,
        predicate: (LocalDate) -> Boolean,
    ): Double? {
        val values = byDate.entries
            .filter { predicate(it.key) }
            .map { metric.valueOf(it.value) }
            .filter { it > 0.0 }
        return if (values.isNotEmpty()) values.average() else null
    }

    private fun comparisonSentence(
        metric: HealthMetric,
        currentPeriodName: String,
        previousPeriodName: String,
        current: Double,
        previous: Double,
    ): String {
        val diff = abs(current - previous)
        val more = current >= previous
        val formattedDiff = metric.formatValue(diff)
        val same = diff < if (metric.decimals == 0) 1.0 else 0.1
        if (same) {
            return "${metric.shortTitle}の平均は${currentPeriodName}と${previousPeriodName}でほぼ同じです。"
        }
        return when (metric) {
            HealthMetric.Steps ->
                "歩数が、平均で${currentPeriodName}は${previousPeriodName}よりも${formattedDiff}歩${if (more) "多い" else "少ない"}です。"
            HealthMetric.Distance ->
                "${currentPeriodName}のウォーキングとランニングの平均距離は${previousPeriodName}よりも${if (more) "長い" else "短い"}です。"
            HealthMetric.ActiveEnergy ->
                "${currentPeriodName}1日あたりに消費したキロカロリーは${previousPeriodName}よりも${if (more) "高い" else "低い"}です。"
            HealthMetric.ActiveTime ->
                "${currentPeriodName}1日あたりの平均歩行時間は${previousPeriodName}よりも${formattedDiff}分${if (more) "長い" else "短い"}です。"
        }
    }

    /** 共有タブから他アプリへ送るサマリーテキストを生成する。 */
    fun buildShareSummary(
        todayRecord: RunRecord,
        allRecords: List<RunRecord>,
        dailyStepGoal: Long,
        today: LocalDate = LocalDate.now(),
    ): String {
        val byDate = toDateMap(allRecords)
        val weekValues = (6 downTo 0).mapNotNull { offset ->
            byDate[today.minusDays(offset.toLong())]?.steps?.toDouble()?.takeIf { it > 0.0 }
        }
        val weekAvgSteps = if (weekValues.isNotEmpty()) weekValues.average().roundToLong() else 0L
        val distKm = HealthMetric.Distance.formatValue(todayRecord.distanceMeters / 1000.0)
        val kcal = HealthMetric.ActiveEnergy.formatValue(todayRecord.calories)
        val mins = (todayRecord.activeMillis / 60_000L)
        return buildString {
            appendLine("Essential Health（${today.format(slashFormatter)}）")
            appendLine("歩数: ${HealthMetric.Steps.formatValue(todayRecord.steps.toDouble())} 歩 / 目標 ${HealthMetric.Steps.formatValue(dailyStepGoal.toDouble())} 歩")
            appendLine("距離: $distKm km")
            appendLine("アクティブエネルギー: $kcal kcal")
            appendLine("歩行時間: $mins 分")
            if (weekAvgSteps > 0L) {
                append("過去7日平均: ${HealthMetric.Steps.formatValue(weekAvgSteps.toDouble())} 歩/日")
            }
        }
    }

    /**
     * 添付の iOS ヘルスケア画像と同等の自然な Y 軸上限と目盛りリストを算出する。
     * 例: 4,300 → [0, 2,000, 4,000, 6,000]、28,500 → [0, 10,000, 20,000, 30,000]、34,800 → [0, 20,000, 40,000]
     */
    internal fun computeNiceAxisScale(
        maxValue: Double,
        metric: HealthMetric,
        period: HealthPeriod,
    ): Pair<Double, List<Double>> {
        val fallbackMax = when (metric) {
            HealthMetric.Steps -> if (period == HealthPeriod.Day) 6_000.0 else 10_000.0
            HealthMetric.Distance -> if (period == HealthPeriod.Day) 3.0 else 10.0
            HealthMetric.ActiveEnergy -> if (period == HealthPeriod.Day) 300.0 else 400.0
            HealthMetric.ActiveTime -> if (period == HealthPeriod.Day) 60.0 else 60.0
        }
        if (maxValue <= 0.0 || !maxValue.isFinite()) {
            return if (period == HealthPeriod.Day && metric == HealthMetric.Steps) {
                6_000.0 to listOf(0.0, 2_000.0, 4_000.0, 6_000.0)
            } else {
                fallbackMax to listOf(0.0, fallbackMax / 2.0, fallbackMax)
            }
        }
        val exponent = floor(log10(maxValue))
        val magnitude = 10.0.pow(exponent)
        val normalized = maxValue / magnitude

        return when {
            normalized <= 1.0 -> {
                val max = 1.0 * magnitude
                max to listOf(0.0, max / 2.0, max)
            }
            normalized <= 1.5 -> {
                val step = 0.5 * magnitude
                (step * 3.0) to listOf(0.0, step, step * 2.0, step * 3.0)
            }
            normalized <= 2.0 -> {
                val max = 2.0 * magnitude
                max to listOf(0.0, max / 2.0, max)
            }
            normalized <= 3.0 -> {
                val step = 1.0 * magnitude
                (step * 3.0) to listOf(0.0, step, step * 2.0, step * 3.0)
            }
            normalized <= 4.0 -> {
                val max = 4.0 * magnitude
                max to listOf(0.0, max / 2.0, max)
            }
            normalized <= 6.0 -> {
                val step = 2.0 * magnitude
                (step * 3.0) to listOf(0.0, step, step * 2.0, step * 3.0)
            }
            else -> {
                val step = 5.0 * magnitude
                val max = ceil(maxValue / step) * step
                if ((max / step).roundToLong() == 2L) {
                    max to listOf(0.0, step, max)
                } else {
                    max to listOf(0.0, max / 2.0, max)
                }
            }
        }
    }

    /** 後方互換用の Y 軸上限算出ヘルパー。 */
    internal fun computeNiceAxisMax(maxValue: Double, metric: HealthMetric): Double =
        computeNiceAxisScale(maxValue, metric, HealthPeriod.Week).first

    private fun daySubtitle(targetDate: LocalDate, today: LocalDate): String = when (targetDate) {
        today -> "今日"
        today.minusDays(1) -> "昨日"
        else -> "${targetDate.year}年${targetDate.monthValue}月${targetDate.dayOfMonth}日"
    }

    private fun formatJapaneseDateRange(start: LocalDate, end: LocalDate): String = when {
        start.year == end.year && start.monthValue == end.monthValue ->
            "${start.year}年${start.monthValue}月${start.dayOfMonth}日〜${end.dayOfMonth}日"
        start.year == end.year ->
            "${start.year}年${start.monthValue}月${start.dayOfMonth}日〜${end.monthValue}月${end.dayOfMonth}日"
        else ->
            "${start.year}年${start.monthValue}月${start.dayOfMonth}日〜${end.year}年${end.monthValue}月${end.dayOfMonth}日"
    }

    private fun japaneseDayLabel(dayOfWeek: DayOfWeek): String = when (dayOfWeek) {
        DayOfWeek.MONDAY -> "月"
        DayOfWeek.TUESDAY -> "火"
        DayOfWeek.WEDNESDAY -> "水"
        DayOfWeek.THURSDAY -> "木"
        DayOfWeek.FRIDAY -> "金"
        DayOfWeek.SATURDAY -> "土"
        DayOfWeek.SUNDAY -> "日"
    }
}
