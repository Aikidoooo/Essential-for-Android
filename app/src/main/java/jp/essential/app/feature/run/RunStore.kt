package jp.essential.app.feature.run

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray

internal class RunStore(context: Context) : RunSyncStorage {
    private val prefs = context.getSharedPreferences("run_records", Context.MODE_PRIVATE)
    override var strideCm: Double
        get() = prefs.getFloat("stride", 70f).toDouble()
        set(value) { prefs.edit().putFloat("stride", value.toFloat()).apply() }
    override var weightKg: Double
        get() = prefs.getFloat("weight", 60f).toDouble()
        set(value) { prefs.edit().putFloat("weight", value.toFloat()).apply() }
    var dailyStepGoal: Long
        get() = prefs.getLong("daily_step_goal", 8_000L).coerceIn(1_000L, 100_000L)
        set(value) { prefs.edit().putLong("daily_step_goal", value.coerceIn(1_000L, 100_000L)).apply() }
    override fun read(date: String): RunRecord = runCatching {
        val json = JSONObject(prefs.getString("day_$date", "{}") ?: "{}")
        val hourlyJson = json.optJSONObject("hourly")
        val hourly = if (hourlyJson != null) {
            buildMap {
                val keys = hourlyJson.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val hour = key.toIntOrNull()
                    val count = hourlyJson.optLong(key, 0L)
                    if (hour != null && hour in 0..23 && count > 0L) {
                        put(hour, count)
                    }
                }
            }
        } else {
            emptyMap()
        }
        RunRecord(
            date = date,
            steps = json.optLong("steps"),
            distanceMeters = json.optDouble("meters", 0.0),
            calories = json.optDouble("calories", 0.0),
            memo = json.optString("memo"),
            activeMillis = json.optLong("activeMillis"),
            hourlySteps = hourly,
        )
    }.getOrElse { RunRecord(date) }
    private fun recordJson(record: RunRecord): String {
        val obj = JSONObject()
            .put("steps", record.steps)
            .put("meters", record.distanceMeters)
            .put("calories", record.calories)
            .put("memo", record.memo)
            .put("activeMillis", record.activeMillis)
        if (record.hourlySteps.isNotEmpty()) {
            val hourlyJson = JSONObject()
            record.hourlySteps.forEach { (hour, count) ->
                if (hour in 0..23 && count > 0L) {
                    hourlyJson.put(hour.toString(), count)
                }
            }
            if (hourlyJson.length() > 0) obj.put("hourly", hourlyJson)
        }
        return obj.toString()
    }
    override fun save(record: RunRecord) { prefs.edit().putString("day_${record.date}", recordJson(record)).apply() }
    override fun journey(prefectures: List<RunPrefecture>): RunJourney {
        val stored = prefs.getString("journey_v1", null)
        val fallback = { RunJourney(distanceKm = prefs.all.keys.filter { it.startsWith("day_") }
            .sumOf { read(it.removePrefix("day_")).distanceMeters.coerceAtLeast(0.0) } / 1000.0).settle(prefectures) }
        if (stored == null) return fallback()
        return runCatching {
            val json = JSONObject(stored)
            val completed = json.getJSONArray("completed")
            val state = RunJourney(json.getDouble("distanceKm"), json.getInt("current"),
                (0 until completed.length()).map { completed.getInt(it) }.toSet())
            require(state.distanceKm.isFinite() && state.distanceKm >= 0 && state.currentId in 1..47 && state.completed.all { it in 1..47 })
            state.settle(prefectures)
        }.getOrElse { fallback() }
    }
    private fun journeyJson(state: RunJourney) = JSONObject().put("distanceKm", state.distanceKm)
        .put("current", state.currentId).put("completed", JSONArray(state.completed.sorted())).toString()
    override fun saveJourney(state: RunJourney) { prefs.edit().putString("journey_v1", journeyJson(state)).apply() }
    override fun saveWalking(record: RunRecord, prefectures: List<RunPrefecture>): RunJourney {
        val added = (record.distanceMeters - read(record.date).distanceMeters).coerceAtLeast(0.0)
        val state = journey(prefectures).advance(added, prefectures)
        // 日別記録とゲーム進捗を同じ編集で保存し、再表示時の二重加算を防ぐ。
        prefs.edit().putString("day_${record.date}", recordJson(record))
            .putString("journey_v1", journeyJson(state)).apply()
        return state
    }
    fun history(): List<RunRecord> = prefs.all.keys.filter { it.startsWith("day_") }
        .sortedDescending().take(30).map { read(it.removePrefix("day_")) }

    /** 6か月・年グラフや前年比較ハイライト用に保存済み全日程の記録を返す。 */
    fun allHistory(): List<RunRecord> = prefs.all.keys.filter { it.startsWith("day_") }
        .sortedDescending().map { read(it.removePrefix("day_")) }

    override fun readSensorAnchor(): Pair<Long, String>? {
        val total = prefs.getLong("sensor_total", -1L)
        val date = prefs.getString("sensor_date", null)
        return if (total >= 0L && !date.isNullOrBlank()) total to date else null
    }

    override fun saveSensorAnchor(total: Long, date: String) {
        if (total < 0L || date.isBlank()) return
        prefs.edit()
            .putLong("sensor_total", total)
            .putString("sensor_date", date)
            .apply()
    }
}
