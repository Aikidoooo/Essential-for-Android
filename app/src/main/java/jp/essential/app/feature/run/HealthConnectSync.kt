package jp.essential.app.feature.run

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId

/** Android Health Connect の利用可能状態。 */
internal enum class HealthConnectAvailability {
    Available,
    UpdateRequired,
    Unavailable,
}

/** Health Connect 同期の最新状態。 */
internal data class HealthConnectSyncState(
    val availability: HealthConnectAvailability = HealthConnectAvailability.Unavailable,
    val hasPermissions: Boolean = false,
    val syncing: Boolean = false,
    val lastSyncedAtMillis: Long = 0L,
    val importedDays: Int = 0,
    val errorMessage: String? = null,
)

/** 日別に取り込んだ Health Connect の重複排除済み集計結果（テスト可能な純粋モデル）。 */
internal data class HealthConnectDayAggregate(
    val date: LocalDate,
    val steps: Long = 0L,
    val distanceMeters: Double = 0.0,
    val calories: Double = 0.0,
    val activeMillis: Long = 0L,
    val hourlySteps: Map<Int, Long> = emptyMap(),
)

/**
 * Android 標準の Health Connect 公式集計 API（`aggregateGroupByPeriod` / `aggregateGroupByDuration`）を使い、
 * 複数アプリ（Google Fit・Mi Fitness・端末センサー等）間の重複を排除した正確な歩数・距離・消費カロリーを
 * `RunStore` と同期するマネージャー。
 */
internal object HealthConnectSyncManager {
    private const val PREF_LAST_SYNC = "hc_last_synced_at"
    private const val PREF_IMPORTED_DAYS = "hc_imported_days"
    private const val PREF_JOURNEY_BOOTSTRAPPED = "hc_journey_bootstrapped"
    private const val PREF_DEDUP_V2_DONE = "hc_dedup_v2_done"
    private const val PROVIDER_PACKAGE = "com.google.android.apps.healthdata"

    val requiredPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
    )

    private val _state = MutableStateFlow(HealthConnectSyncState())
    val state: StateFlow<HealthConnectSyncState> = _state.asStateFlow()

    fun getAvailability(context: Context): HealthConnectAvailability = runCatching {
        when (HealthConnectClient.getSdkStatus(context, PROVIDER_PACKAGE)) {
            HealthConnectClient.SDK_AVAILABLE -> HealthConnectAvailability.Available
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthConnectAvailability.UpdateRequired
            else -> HealthConnectAvailability.Unavailable
        }
    }.getOrDefault(HealthConnectAvailability.Unavailable)

    suspend fun refreshStatus(context: Context): HealthConnectSyncState {
        val prefs = context.getSharedPreferences("run_records", Context.MODE_PRIVATE)
        val availability = getAvailability(context)
        val granted = if (availability == HealthConnectAvailability.Available) {
            runCatching {
                val client = HealthConnectClient.getOrCreate(context)
                val current = client.permissionController.getGrantedPermissions()
                requiredPermissions.all { it in current }
            }.getOrDefault(false)
        } else {
            false
        }
        val next = _state.value.copy(
            availability = availability,
            hasPermissions = granted,
            lastSyncedAtMillis = prefs.getLong(PREF_LAST_SYNC, 0L),
            importedDays = prefs.getInt(PREF_IMPORTED_DAYS, 0),
        )
        _state.value = next
        return next
    }

    /**
     * Health Connect 権限が許可されている場合、公式の重複排除済み日別・時間別集計を同期する。
     * 旧方式（生レコード加算）で重複膨張したデータが残っている端末は `PREF_DEDUP_V2_DONE` 未完了のため、
     * 初回 1 回だけ過去 365 日分を公式集計値で上書き修復し、日本横断マップ距離も再計算する。
     */
    suspend fun syncIfPermitted(
        context: Context,
        store: RunStore,
        prefectures: List<RunPrefecture>,
        forceFullHistory: Boolean = false,
    ): Boolean {
        val status = refreshStatus(context)
        if (status.availability != HealthConnectAvailability.Available || !status.hasPermissions) {
            return false
        }
        if (_state.value.syncing) return false
        _state.value = _state.value.copy(syncing = true, errorMessage = null)

        return try {
            val prefs = context.getSharedPreferences("run_records", Context.MODE_PRIVATE)
            val journeyBootstrapped = prefs.getBoolean(PREF_JOURNEY_BOOTSTRAPPED, false)
            val dedupV2Done = prefs.getBoolean(PREF_DEDUP_V2_DONE, false)
            val needsRepairOverwrite = !dedupV2Done || forceFullHistory

            val client = HealthConnectClient.getOrCreate(context)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val isFullSync = needsRepairOverwrite || status.lastSyncedAtMillis == 0L || !journeyBootstrapped
            val daysBack = if (isFullSync) 365L else 30L
            val startDate = today.minusDays(daysBack)
            val byDate = linkedMapOf<LocalDate, MutableDayBucket>()

            // 1. 公式重複排除済みの日別集計（歩数・距離・アクティブ消費エネルギー）
            aggregateDailyTotals(client, startDate, today, byDate)

            // 2. 公式重複排除済みの時間帯別（1時間単位）歩数（直近30日分を高速取得）
            val hourlyStartDate = maxOf(startDate, today.minusDays(29L))
            aggregateHourlySteps(client, hourlyStartDate, today, zone, byDate)

            val strideCm = store.strideCm
            var updatedDays = 0
            for ((date, bucket) in byDate) {
                val key = date.toString()
                val existing = store.read(key)
                val aggregate = bucket.toAggregate(date)
                val merged = if (needsRepairOverwrite || date.isBefore(today)) {
                    // 公式重複排除値を信頼できる正値として採用し、旧方式の重複膨張（例: 3倍値）を上書き修復する。
                    applyAuthoritativeHealthConnectRecord(existing, aggregate, strideCm = strideCm)
                } else {
                    // 当日はセンサー即時計測との整合を保ちつつ、Health Connect の公式集計値を優先反映する。
                    mergeHealthConnectRecord(existing, aggregate, strideCm = strideCm)
                }
                if (merged != existing) {
                    store.save(merged)
                    updatedDays++
                }
            }

            // 3. 初回接続時・修復時は、保存済み全履歴の正しい合計距離から日本横断マップ距離を再同期する。
            var journeyUpdated = false
            val currentJourney = store.journey(prefectures)
            val nextJourney = if (needsRepairOverwrite) {
                rebuildJourneyFromHistory(
                    currentJourney = currentJourney,
                    allRecords = store.allHistory(),
                    prefectures = prefectures,
                )
            } else {
                reconcileJourneyWithHistory(
                    currentJourney = currentJourney,
                    allRecords = store.allHistory(),
                    prefectures = prefectures,
                )
            }
            if (nextJourney != currentJourney) {
                store.saveJourney(nextJourney)
                journeyUpdated = true
            }

            val nowMillis = System.currentTimeMillis()
            val totalDays = byDate.size
            prefs.edit()
                .putLong(PREF_LAST_SYNC, nowMillis)
                .putInt(PREF_IMPORTED_DAYS, totalDays)
                .putBoolean(PREF_JOURNEY_BOOTSTRAPPED, true)
                .putBoolean(PREF_DEDUP_V2_DONE, true)
                .apply()

            _state.value = _state.value.copy(
                syncing = false,
                lastSyncedAtMillis = nowMillis,
                importedDays = totalDays,
                errorMessage = null,
            )
            updatedDays > 0 || journeyUpdated || totalDays > 0
        } catch (_: Exception) {
            _state.value = _state.value.copy(
                syncing = false,
                errorMessage = "Health Connect同期に失敗しました",
            )
            false
        }
    }

    /** `aggregateGroupByPeriod`（1日単位）で複数ソース重複を排除した日別合計を取得する。 */
    private suspend fun aggregateDailyTotals(
        client: HealthConnectClient,
        startDate: LocalDate,
        today: LocalDate,
        out: MutableMap<LocalDate, MutableDayBucket>,
    ) {
        val metrics = setOf(
            StepsRecord.COUNT_TOTAL,
            DistanceRecord.DISTANCE_TOTAL,
            ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
        )
        // Health Connect の LocalDateTime 範囲は長期間を 180 日ごとに分割して安全に取得する。
        var chunkStart = startDate
        val endExclusive = today.plusDays(1)
        while (chunkStart.isBefore(endExclusive)) {
            val chunkEnd = minOf(chunkStart.plusDays(180), endExclusive)
            val response = client.aggregateGroupByPeriod(
                AggregateGroupByPeriodRequest(
                    metrics = metrics,
                    timeRangeFilter = TimeRangeFilter.between(
                        LocalDateTime.of(chunkStart.year, chunkStart.month, chunkStart.dayOfMonth, 0, 0),
                        LocalDateTime.of(chunkEnd.year, chunkEnd.month, chunkEnd.dayOfMonth, 0, 0),
                    ),
                    timeRangeSlicer = Period.ofDays(1),
                ),
            )
            for (slice in response) {
                val date = slice.startTime.toLocalDate()
                val res = slice.result
                val steps = (res[StepsRecord.COUNT_TOTAL] ?: 0L).coerceAtLeast(0L)
                val meters = (res[DistanceRecord.DISTANCE_TOTAL]?.inMeters ?: 0.0)
                    .let { if (it.isFinite() && it > 0.0) it else 0.0 }
                val calories = (res[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories ?: 0.0)
                    .let { if (it.isFinite() && it > 0.0) it else 0.0 }
                if (steps > 0L || meters > 0.0 || calories > 0.0) {
                    val bucket = out.getOrPut(date) { MutableDayBucket() }
                    bucket.steps = steps
                    bucket.distanceMeters = meters
                    bucket.calories = calories
                    if (steps > 0L) {
                        bucket.activeMillis = (steps * 600L).coerceAtMost(86_400_000L)
                    }
                }
            }
            chunkStart = chunkEnd
        }
    }

    /** `aggregateGroupByDuration`（1時間単位）で複数ソース重複を排除した時間帯別歩数を取得する。 */
    private suspend fun aggregateHourlySteps(
        client: HealthConnectClient,
        startDate: LocalDate,
        today: LocalDate,
        zone: ZoneId,
        out: MutableMap<LocalDate, MutableDayBucket>,
    ) {
        var chunkStart = startDate
        val endExclusive = today.plusDays(1)
        while (chunkStart.isBefore(endExclusive)) {
            val chunkEnd = minOf(chunkStart.plusDays(7), endExclusive)
            val startInstant = chunkStart.atStartOfDay(zone).toInstant()
            val endInstant = minOf(chunkEnd.atStartOfDay(zone).toInstant(), Instant.now())
            if (startInstant.isBefore(endInstant)) {
                val response = client.aggregateGroupByDuration(
                    AggregateGroupByDurationRequest(
                        metrics = setOf(StepsRecord.COUNT_TOTAL),
                        timeRangeFilter = TimeRangeFilter.between(startInstant, endInstant),
                        timeRangeSlicer = Duration.ofHours(1),
                    ),
                )
                for (slice in response) {
                    val count = (slice.result[StepsRecord.COUNT_TOTAL] ?: 0L).coerceAtLeast(0L)
                    if (count <= 0L) continue
                    val startZdt = slice.startTime.atZone(zone)
                    val date = startZdt.toLocalDate()
                    val hour = startZdt.hour.coerceIn(0, 23)
                    val bucket = out.getOrPut(date) { MutableDayBucket() }
                    bucket.hourlySteps[hour] = count
                }
            }
            chunkStart = chunkEnd
        }
    }

    /**
     * Health Connect 公式重複排除済みの集計値を正値として上書き適用する（過去日・修復時用）。
     * 距離が 0 で歩数のみ存在する日は歩幅から推定距離を補完する。
     */
    internal fun applyAuthoritativeHealthConnectRecord(
        existing: RunRecord,
        incoming: HealthConnectDayAggregate,
        strideCm: Double = 70.0,
    ): RunRecord {
        val safeStrideCm = if (strideCm.isFinite() && strideCm > 0.0) strideCm else 70.0
        val effectiveDistance = when {
            incoming.distanceMeters > 0.0 -> incoming.distanceMeters
            incoming.steps > 0L -> incoming.steps.toDouble() * safeStrideCm / 100.0
            else -> 0.0
        }
        val effectiveActive = when {
            incoming.activeMillis > 0L -> incoming.activeMillis
            incoming.steps > 0L -> (incoming.steps * 600L).coerceAtMost(86_400_000L)
            else -> 0L
        }
        return existing.copy(
            steps = incoming.steps,
            distanceMeters = effectiveDistance,
            calories = incoming.calories,
            activeMillis = effectiveActive,
            hourlySteps = if (incoming.hourlySteps.isNotEmpty()) incoming.hourlySteps else existing.hourlySteps,
        )
    }

    /**
     * 既存ローカル記録と Health Connect 重複排除集計値を統合する（当日センサーとの共存用）。
     */
    internal fun mergeHealthConnectRecord(
        existing: RunRecord,
        incoming: HealthConnectDayAggregate,
        strideCm: Double = 70.0,
    ): RunRecord {
        val mergedHourly = if (incoming.hourlySteps.isNotEmpty()) {
            // 公式重複排除済みの時間別データをベースにし、ローカルでそれ以降に増えた最新時間帯だけ補う。
            val map = incoming.hourlySteps.toMutableMap()
            existing.hourlySteps.forEach { (hour, count) ->
                if (hour in 0..23 && hour !in map && count > 0L) {
                    map[hour] = count
                }
            }
            map
        } else {
            existing.hourlySteps
        }
        val safeStrideCm = if (strideCm.isFinite() && strideCm > 0.0) strideCm else 70.0
        val effectiveIncomingDistance = if (incoming.distanceMeters > 0.0) {
            incoming.distanceMeters
        } else if (incoming.steps > 0L) {
            incoming.steps.toDouble() * safeStrideCm / 100.0
        } else {
            0.0
        }
        val estimatedActiveFromSteps = if (incoming.steps > 0L && incoming.activeMillis == 0L) {
            (incoming.steps * 600L).coerceAtMost(86_400_000L)
        } else {
            incoming.activeMillis
        }
        return existing.copy(
            steps = maxOf(existing.steps, incoming.steps),
            distanceMeters = maxOf(existing.distanceMeters, effectiveIncomingDistance),
            calories = maxOf(existing.calories, incoming.calories),
            activeMillis = maxOf(existing.activeMillis, estimatedActiveFromSteps),
            hourlySteps = mergedHourly,
        )
    }

    /**
     * 重複排除修復時に、正しい全履歴距離の合計で日本横断マップの累積距離を再構築する。
     */
    internal fun rebuildJourneyFromHistory(
        currentJourney: RunJourney,
        allRecords: List<RunRecord>,
        prefectures: List<RunPrefecture>,
    ): RunJourney {
        val totalHistoryKm = allRecords
            .sumOf { if (it.distanceMeters.isFinite()) it.distanceMeters.coerceAtLeast(0.0) else 0.0 } / 1000.0
        val validCompleted = currentJourney.completed.filter { id ->
            val prefArea = prefectures.firstOrNull { it.id == id }?.areaKm2 ?: 0.0
            prefArea > 0.0
        }
        val totalArea = totalHistoryKm * totalHistoryKm / (4.0 * Math.PI)
        // 修復後の総面積を超える達成済み県がある場合は整合性を保ちながら現在地をリセットせず調整する。
        var keptArea = 0.0
        val prunedCompleted = linkedSetOf<Int>()
        for (id in validCompleted.sortedBy { if (it == currentJourney.currentId) 0 else 1 }) {
            val area = prefectures.firstOrNull { it.id == id }?.areaKm2 ?: continue
            if (keptArea + area <= totalArea + 1e-6) {
                prunedCompleted.add(id)
                keptArea += area
            }
        }
        return RunJourney(
            distanceKm = totalHistoryKm,
            currentId = currentJourney.currentId,
            completed = prunedCompleted,
        ).settle(prefectures)
    }

    /**
     * 保存済みの過去全履歴距離と日本横断マップ進捗を照合し、
     * 累積距離が未反映の場合のみ安全に引き上げて現在の県を精算する（二重加算・巻き戻しなし）。
     */
    internal fun reconcileJourneyWithHistory(
        currentJourney: RunJourney,
        allRecords: List<RunRecord>,
        prefectures: List<RunPrefecture>,
    ): RunJourney {
        val totalHistoryKm = allRecords
            .sumOf { if (it.distanceMeters.isFinite()) it.distanceMeters.coerceAtLeast(0.0) else 0.0 } / 1000.0
        val nextDistanceKm = if (totalHistoryKm > currentJourney.distanceKm + 1e-6) {
            totalHistoryKm
        } else {
            currentJourney.distanceKm
        }
        return currentJourney.copy(distanceKm = nextDistanceKm).settle(prefectures)
    }

    private class MutableDayBucket {
        var steps: Long = 0L
        var distanceMeters: Double = 0.0
        var calories: Double = 0.0
        var activeMillis: Long = 0L
        val hourlySteps: MutableMap<Int, Long> = linkedMapOf()

        fun toAggregate(date: LocalDate) = HealthConnectDayAggregate(
            date = date,
            steps = steps,
            distanceMeters = distanceMeters,
            calories = calories,
            activeMillis = activeMillis,
            hourlySteps = hourlySteps.toMap(),
        )
    }

    /** 最終同期時刻の短い表示文字列を返す。 */
    fun formatLastSync(millis: Long): String {
        if (millis <= 0L) return "未同期"
        val elapsedMin = ((System.currentTimeMillis() - millis) / 60_000L).coerceAtLeast(0L)
        return when {
            elapsedMin < 1L -> "たった今"
            elapsedMin < 60L -> "${elapsedMin}分前"
            elapsedMin < 1440L -> "${elapsedMin / 60L}時間前"
            else -> "${elapsedMin / 1440L}日前"
        }
    }
}
