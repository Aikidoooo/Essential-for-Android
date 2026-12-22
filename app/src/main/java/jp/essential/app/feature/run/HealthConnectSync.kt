package jp.essential.app.feature.run

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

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

/** 日別に取り込んだ Health Connect の集計結果（テスト可能な純粋モデル）。 */
internal data class HealthConnectDayAggregate(
    val date: LocalDate,
    val steps: Long = 0L,
    val distanceMeters: Double = 0.0,
    val calories: Double = 0.0,
    val activeMillis: Long = 0L,
    val hourlySteps: Map<Int, Long> = emptyMap(),
)

/**
 * Android 標準の Health Connect から過去の歩数・移動距離・アクティブ消費エネルギー・
 * 時間帯別ステップを取得し、`RunStore` と安全にマージする連携マネージャー。
 * 非対応端末・未導入・未許可でもクラッシュせず安全にスキップする。
 */
internal object HealthConnectSyncManager {
    private const val PREF_LAST_SYNC = "hc_last_synced_at"
    private const val PREF_IMPORTED_DAYS = "hc_imported_days"
    private const val PREF_JOURNEY_BOOTSTRAPPED = "hc_journey_bootstrapped"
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
     * Health Connect 権限が許可されている場合に限り、過去の歩数・距離・消費カロリーを同期する。
     * 初回は最大 365 日分、2回目以降は直近 30 日分を高速同期する。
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
            val client = HealthConnectClient.getOrCreate(context)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val isFullSync = forceFullHistory || status.lastSyncedAtMillis == 0L || !journeyBootstrapped
            val daysBack = if (isFullSync) 365L else 30L
            val startInstant = today.minusDays(daysBack).atStartOfDay(zone).toInstant()
            val endInstant = Instant.now()
            val byDate = linkedMapOf<LocalDate, MutableDayBucket>()

            readSteps(client, startInstant, endInstant, zone, byDate)
            readDistances(client, startInstant, endInstant, zone, byDate)
            readCalories(client, startInstant, endInstant, zone, byDate)

            val strideCm = store.strideCm
            var updatedDays = 0
            for ((date, bucket) in byDate) {
                val key = date.toString()
                val existing = store.read(key)
                val merged = mergeHealthConnectRecord(existing, bucket.toAggregate(date), strideCm = strideCm)
                if (merged != existing) {
                    if (merged.distanceMeters > existing.distanceMeters && prefectures.isNotEmpty()) {
                        store.saveWalking(merged, prefectures)
                    } else {
                        store.save(merged)
                    }
                    updatedDays++
                }
            }

            // 初回接続時や過去の取りこぼし時に、保存済み全履歴距離を日本横断マップへ確実に反映する。
            var journeyUpdated = false
            val currentJourney = store.journey(prefectures)
            val reconciledJourney = reconcileJourneyWithHistory(
                currentJourney = currentJourney,
                allRecords = store.allHistory(),
                prefectures = prefectures,
            )
            if (reconciledJourney != currentJourney) {
                store.saveJourney(reconciledJourney)
                journeyUpdated = true
            }

            val nowMillis = System.currentTimeMillis()
            val totalDays = byDate.size
            prefs.edit()
                .putLong(PREF_LAST_SYNC, nowMillis)
                .putInt(PREF_IMPORTED_DAYS, totalDays)
                .putBoolean(PREF_JOURNEY_BOOTSTRAPPED, true)
                .apply()

            _state.value = _state.value.copy(
                syncing = false,
                lastSyncedAtMillis = nowMillis,
                importedDays = totalDays,
                errorMessage = null,
            )
            updatedDays > 0 || journeyUpdated || totalDays > 0
        } catch (exc: Exception) {
            _state.value = _state.value.copy(
                syncing = false,
                errorMessage = "Health Connect同期に失敗しました",
            )
            false
        }
    }

    private suspend fun readSteps(
        client: HealthConnectClient,
        start: Instant,
        end: Instant,
        zone: ZoneId,
        out: MutableMap<LocalDate, MutableDayBucket>,
    ) {
        var pageToken: String? = null
        do {
            val response = client.readRecords(
                ReadRecordsRequest(
                    recordType = StepsRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end),
                    pageToken = pageToken,
                    pageSize = 500,
                ),
            )
            for (record in response.records) {
                val startZdt = record.startTime.atZone(zone)
                val date = startZdt.toLocalDate()
                val bucket = out.getOrPut(date) { MutableDayBucket() }
                val count = record.count.coerceAtLeast(0L)
                bucket.steps += count
                val hour = startZdt.hour.coerceIn(0, 23)
                bucket.hourlySteps[hour] = (bucket.hourlySteps[hour] ?: 0L) + count
                val millis = Duration.between(record.startTime, record.endTime).toMillis()
                    .coerceIn(0L, 4 * 3_600_000L)
                if (millis > 0L && count > 0L) {
                    bucket.activeMillis += millis
                }
            }
            pageToken = response.pageToken
        } while (pageToken != null)
    }

    private suspend fun readDistances(
        client: HealthConnectClient,
        start: Instant,
        end: Instant,
        zone: ZoneId,
        out: MutableMap<LocalDate, MutableDayBucket>,
    ) {
        var pageToken: String? = null
        do {
            val response = client.readRecords(
                ReadRecordsRequest(
                    recordType = DistanceRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end),
                    pageToken = pageToken,
                    pageSize = 500,
                ),
            )
            for (record in response.records) {
                val date = record.startTime.atZone(zone).toLocalDate()
                val bucket = out.getOrPut(date) { MutableDayBucket() }
                val meters = record.distance.inMeters
                if (meters.isFinite() && meters > 0.0) {
                    bucket.distanceMeters += meters
                }
            }
            pageToken = response.pageToken
        } while (pageToken != null)
    }

    private suspend fun readCalories(
        client: HealthConnectClient,
        start: Instant,
        end: Instant,
        zone: ZoneId,
        out: MutableMap<LocalDate, MutableDayBucket>,
    ) {
        var pageToken: String? = null
        do {
            val response = client.readRecords(
                ReadRecordsRequest(
                    recordType = ActiveCaloriesBurnedRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end),
                    pageToken = pageToken,
                    pageSize = 500,
                ),
            )
            for (record in response.records) {
                val date = record.startTime.atZone(zone).toLocalDate()
                val bucket = out.getOrPut(date) { MutableDayBucket() }
                val kcal = record.energy.inKilocalories
                if (kcal.isFinite() && kcal > 0.0) {
                    bucket.calories += kcal
                }
            }
            pageToken = response.pageToken
        } while (pageToken != null)
    }

    /**
     * 既存ローカル記録と Health Connect 集計を重複なく統合（各項目で大きい値を保持）。
     * 距離レコードが欠落し歩数のみ記録されている過去日は、歩幅から推定距離を補完してマップへ反映できるようにする。
     */
    internal fun mergeHealthConnectRecord(
        existing: RunRecord,
        incoming: HealthConnectDayAggregate,
        strideCm: Double = 70.0,
    ): RunRecord {
        val mergedHourly = existing.hourlySteps.toMutableMap()
        incoming.hourlySteps.forEach { (hour, count) ->
            if (hour in 0..23 && count > (mergedHourly[hour] ?: 0L)) {
                mergedHourly[hour] = count
            }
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
