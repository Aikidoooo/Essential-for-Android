package jp.essential.app.feature.run

internal data class RunRecord(
    val date: String,
    val steps: Long = 0,
    val distanceMeters: Double = 0.0,
    val calories: Double = 0.0,
    val memo: String = "",
    val activeMillis: Long = 0,
    val hourlySteps: Map<Int, Long> = emptyMap(),
) {
    fun addSteps(delta: Long, strideCm: Double, weightKg: Double, hour: Int? = null): RunRecord {
        require(delta >= 0 && strideCm in 20.0..200.0 && weightKg in 20.0..300.0)
        val meters = delta * strideCm / 100.0
        val nextHourly = if (delta > 0L && hour != null && hour in 0..23) {
            hourlySteps.toMutableMap().apply {
                this[hour] = (this[hour] ?: 0L) + delta
            }
        } else {
            hourlySteps
        }
        // 歩行の活動消費量を距離と体重から概算する。安静時消費量は含めない。
        return copy(
            steps = steps + delta,
            distanceMeters = distanceMeters + meters,
            calories = calories + meters / 1000.0 * weightKg * 0.5,
            hourlySteps = nextHourly,
        )
    }
}

/** 登録直後や日付変更、端末再起動時は基準を取り直し、未観測期間を加算しない。 */
internal class RunCounter(
    private var previous: Long? = null,
    private var previousDate: String? = null,
) {
    val lastTotal: Long? get() = previous
    val lastDate: String? get() = previousDate

    fun accept(total: Long, date: String): Long {
        if (total < 0) return 0
        val last = previous
        val delta = if (last != null && previousDate == date && total >= last) total - last else 0
        previous = total
        previousDate = date
        return delta
    }
}
