package jp.essential.app.feature.run

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.time.TimeRangeFilter
import jp.essential.app.BuildConfig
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
    val hasExercisePermission: Boolean = false,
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
    private const val PREF_DEDUP_V3_DONE = "hc_dedup_v3_done"
    private const val PREF_DEDUP_V4_DONE = "hc_dedup_v4_done"
    private const val PREF_EXERCISE_BACKFILLED = "hc_exercise_backfilled_v1"
    private const val PREF_LAST_FULL_SYNC_VERSION_CODE = "hc_last_full_sync_version_code"
    private const val PREF_LAST_SYNC_DATE = "hc_last_synced_date"
    private const val PROVIDER_PACKAGE = "com.google.android.apps.healthdata"
    private const val MIN_AUTO_SYNC_INTERVAL_MILLIS = 3L * 60L * 1000L
    private const val MIN_WIDGET_SYNC_INTERVAL_MILLIS = 15L * 60L * 1000L
    /** Health Connect 導入以前の安全下限（全期間ロードでも 180 日分割で約 14 回の軽量 IPC）。 */
    internal val FULL_HISTORY_START_DATE: LocalDate = LocalDate.of(2020, 1, 1)

    /** アプリアップデート後の初回起動時のみ全期間ロードを実行する判定（純粋関数）。 */
    internal fun shouldRunFullSyncForUpdate(
        lastFullSyncVersionCode: Int,
        currentVersionCode: Int,
    ): Boolean = currentVersionCode > lastFullSyncVersionCode

    @Volatile
    private var statusCheckedOnce: Boolean = false

    val requiredPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
    )

    internal val optionalExercisePermission: String =
        HealthPermission.getReadPermission(ExerciseSessionRecord::class)

    /** 初回接続・再許可時にまとめて要求する権限セット（歩行・運動時間を含む）。 */
    val allPermissions: Set<String> = requiredPermissions + optionalExercisePermission

    private val _state = MutableStateFlow(HealthConnectSyncState())
    val state: StateFlow<HealthConnectSyncState> = _state.asStateFlow()

    /**
     * Health Connect を正値（唯一のソース）として扱うべきか判定する。
     * 起動直後の権限確認完了前は過去の同期履歴から安全側（true）へ倒し、端末センサーの二重加算を防ぐ。
     */
    fun isAuthoritativeSource(context: Context): Boolean {
        val current = _state.value
        if (current.hasPermissions) return true
        if (!statusCheckedOnce) {
            val prefs = context.applicationContext.getSharedPreferences("run_records", Context.MODE_PRIVATE)
            return prefs.getLong(PREF_LAST_SYNC, 0L) > 0L
        }
        return false
    }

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
        val grantedSet = if (availability == HealthConnectAvailability.Available) {
            runCatching {
                val client = HealthConnectClient.getOrCreate(context)
                client.permissionController.getGrantedPermissions()
            }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val granted = requiredPermissions.all { it in grantedSet }
        val exerciseGranted = optionalExercisePermission in grantedSet
        val next = _state.value.copy(
            availability = availability,
            hasPermissions = granted,
            hasExercisePermission = exerciseGranted,
            lastSyncedAtMillis = prefs.getLong(PREF_LAST_SYNC, 0L),
            importedDays = prefs.getInt(PREF_IMPORTED_DAYS, 0),
        )
        statusCheckedOnce = true
        _state.value = next
        return next
    }

    /**
     * Health Connect 権限が許可されている場合、公式の重複排除済み日別・時間別集計をそのまま同期する。
     * 独自計算（歩幅からの距離推定や歩数からの時間換算）は一切行わず、Health Connect が返す値のみを正値として反映する。
     * `PREF_DEDUP_V4_DONE` 未完了時は初回 1 回だけ過去 365 日分を全件上書き修復（HCに無い日の残存汚染もゼロ化）する。
     */
    suspend fun syncIfPermitted(
        context: Context,
        store: RunStore,
        prefectures: List<RunPrefecture>,
        forceFullHistory: Boolean = false,
        manual: Boolean = false,
    ): Boolean {
        val status = refreshStatus(context)
        if (status.availability != HealthConnectAvailability.Available || !status.hasPermissions) {
            return false
        }
        val prefs = context.getSharedPreferences("run_records", Context.MODE_PRIVATE)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val todayStr = today.toString()
        val dedupV4Done = prefs.getBoolean(PREF_DEDUP_V4_DONE, false)
        val currentVersionCode = BuildConfig.VERSION_CODE
        val needsVersionFullSync = shouldRunFullSyncForUpdate(
            lastFullSyncVersionCode = prefs.getInt(PREF_LAST_FULL_SYNC_VERSION_CODE, 0),
            currentVersionCode = currentVersionCode,
        )
        val needsExerciseBackfill = status.hasExercisePermission && !prefs.getBoolean(PREF_EXERCISE_BACKFILLED, false)
        val needsRepairOverwrite = !dedupV4Done || needsVersionFullSync || needsExerciseBackfill || forceFullHistory

        // 自動同期は 3 分クールダウンを設け、同日内の頻繁な画面往復による電力消費を防ぐ（手動再同期・日付変更・初回修復は即時実行）。
        val nowCheck = System.currentTimeMillis()
        val lastSyncDate = prefs.getString(PREF_LAST_SYNC_DATE, null)
        if (!manual && !needsRepairOverwrite && lastSyncDate == todayStr &&
            status.lastSyncedAtMillis > 0L && (nowCheck - status.lastSyncedAtMillis) < MIN_AUTO_SYNC_INTERVAL_MILLIS
        ) {
            return false
        }

        if (_state.value.syncing) return false
        _state.value = _state.value.copy(syncing = true, errorMessage = null)

        return try {
            val journeyBootstrapped = prefs.getBoolean(PREF_JOURNEY_BOOTSTRAPPED, false)
            val client = HealthConnectClient.getOrCreate(context)
            val grantedPermissions = runCatching {
                client.permissionController.getGrantedPermissions()
            }.getOrDefault(emptySet())
            val canReadExercise = optionalExercisePermission in grantedPermissions
            val effectiveRepair = !dedupV4Done ||
                needsVersionFullSync ||
                (canReadExercise && !prefs.getBoolean(PREF_EXERCISE_BACKFILLED, false)) ||
                forceFullHistory

            val isFullSync = effectiveRepair || status.lastSyncedAtMillis == 0L || !journeyBootstrapped
            // アプリアップデート後の初回のみ全期間（2020-01-01〜今日）をロードし、以降は直近 3 日の超低電力増分同期へ戻す。
            val startDate = if (isFullSync) FULL_HISTORY_START_DATE else today.minusDays(3L)
            val byDate = linkedMapOf<LocalDate, MutableDayBucket>()

            // 1. 公式重複排除済みの日別集計（歩数・距離・アクティブ消費エネルギー・任意で運動時間）
            aggregateDailyTotals(client, startDate, today, canReadExercise, byDate)

            // 2. 公式重複排除済みの時間帯別（1時間単位）歩数（通常同期は直近3日、初回修復時のみ30日）
            val hourlyWindowDays = if (isFullSync) 29L else 2L
            val hourlyStartDate = maxOf(startDate, today.minusDays(hourlyWindowDays))
            aggregateHourlySteps(client, hourlyStartDate, today, zone, byDate)

            var updatedDays = 0
            // 取得した日のデータを Health Connect の正確な集計値そのまま上書き適用する（独自推定なし）。
            for ((date, bucket) in byDate) {
                val key = date.toString()
                val existing = store.read(key)
                val aggregate = bucket.toAggregate(date)
                val merged = applyAuthoritativeHealthConnectRecord(existing, aggregate)
                if (merged != existing) {
                    store.save(merged)
                    updatedDays++
                }
            }
            // 修復時および通常同期ウィンドウ内は、Health Connect に記録がない日の残存センサー値もクリアする。
            val shouldScanClear = effectiveRepair || updatedDays > 0 || lastSyncDate != todayStr
            if (shouldScanClear) {
                val allStored = store.allHistory()
                for (record in allStored) {
                    val parsed = runCatching { LocalDate.parse(record.date) }.getOrNull() ?: continue
                    if (parsed.isBefore(startDate) || parsed.isAfter(today)) continue
                    if (parsed in byDate) continue
                    val cleared = RunRecord(date = record.date)
                    if (record != cleared) {
                        store.save(cleared)
                        updatedDays++
                    }
                }
            }

            // 3. 変更があった場合または修復時のみ、全履歴の正確な距離合計で日本横断マップ累積距離を再同期する。
            var journeyUpdated = false
            if (effectiveRepair || updatedDays > 0) {
                val currentJourney = store.journey(prefectures)
                val nextJourney = if (effectiveRepair) {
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
            }

            val nowMillis = System.currentTimeMillis()
            val totalDays = if (isFullSync) byDate.size else maxOf(prefs.getInt(PREF_IMPORTED_DAYS, 0), byDate.size)
            prefs.edit()
                .putLong(PREF_LAST_SYNC, nowMillis)
                .putString(PREF_LAST_SYNC_DATE, todayStr)
                .putInt(PREF_IMPORTED_DAYS, totalDays)
                .putBoolean(PREF_JOURNEY_BOOTSTRAPPED, true)
                .putBoolean(PREF_DEDUP_V2_DONE, true)
                .putBoolean(PREF_DEDUP_V3_DONE, true)
                .putBoolean(PREF_DEDUP_V4_DONE, true)
                .apply {
                    if (isFullSync) putInt(PREF_LAST_FULL_SYNC_VERSION_CODE, currentVersionCode)
                    if (canReadExercise) putBoolean(PREF_EXERCISE_BACKFILLED, true)
                }
                .apply()

            _state.value = _state.value.copy(
                syncing = false,
                hasExercisePermission = canReadExercise,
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

    /**
     * ウィジェットのバックグラウンド定期同期専用の超軽量パス。
     * 当日 1 日分だけ単一 IPC で取得し、時間別クエリ・365日全履歴走査・日本地図読み込みをすべて省く。
     */
    suspend fun syncTodayForWidgetIfPermitted(
        context: Context,
        store: RunStore,
    ): Boolean {
        val status = refreshStatus(context)
        if (status.availability != HealthConnectAvailability.Available || !status.hasPermissions) {
            return false
        }
        val prefs = context.getSharedPreferences("run_records", Context.MODE_PRIVATE)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val todayStr = today.toString()
        val nowMillis = System.currentTimeMillis()
        val lastSyncDate = prefs.getString(PREF_LAST_SYNC_DATE, null)
        if (lastSyncDate == todayStr && status.lastSyncedAtMillis > 0L &&
            (nowMillis - status.lastSyncedAtMillis) < MIN_WIDGET_SYNC_INTERVAL_MILLIS
        ) {
            return false
        }
        if (_state.value.syncing) return false
        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            val byDate = linkedMapOf<LocalDate, MutableDayBucket>()
            aggregateDailyTotals(client, today, today, status.hasExercisePermission, byDate)
            val existing = store.read(todayStr)
            val aggregate = byDate[today]?.toAggregate(today) ?: HealthConnectDayAggregate(date = today)
            val next = existing.copy(
                steps = aggregate.steps.coerceAtLeast(0L),
                distanceMeters = aggregate.distanceMeters.let { if (it.isFinite() && it > 0.0) it else 0.0 },
                calories = aggregate.calories.let { if (it.isFinite() && it > 0.0) it else 0.0 },
                activeMillis = aggregate.activeMillis.coerceAtLeast(0L),
            )
            if (next != existing) {
                store.save(next)
            }
            prefs.edit()
                .putLong(PREF_LAST_SYNC, System.currentTimeMillis())
                .putString(PREF_LAST_SYNC_DATE, todayStr)
                .apply()
            next != existing
        }.getOrDefault(false)
    }

    /** `aggregateGroupByPeriod`（1日単位）で複数ソース重複を排除した日別合計をそのまま取得する。 */
    private suspend fun aggregateDailyTotals(
        client: HealthConnectClient,
        startDate: LocalDate,
        today: LocalDate,
        includeExerciseDuration: Boolean,
        out: MutableMap<LocalDate, MutableDayBucket>,
    ) {
        val metrics = buildSet {
            add(StepsRecord.COUNT_TOTAL)
            add(DistanceRecord.DISTANCE_TOTAL)
            add(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)
            if (includeExerciseDuration) {
                add(ExerciseSessionRecord.EXERCISE_DURATION_TOTAL)
            }
        }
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
                val activeMillis = if (includeExerciseDuration) {
                    (res[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]?.toMillis() ?: 0L).coerceAtLeast(0L)
                } else {
                    0L
                }
                if (steps > 0L || meters > 0.0 || calories > 0.0 || activeMillis > 0L) {
                    val bucket = out.getOrPut(date) { MutableDayBucket() }
                    bucket.steps = steps
                    bucket.distanceMeters = meters
                    bucket.calories = calories
                    bucket.activeMillis = activeMillis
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
     * Health Connect 公式重複排除済みの集計値をそのまま正値として上書き適用する。
     * 歩幅からの距離推定や歩数からの歩行時間換算といった独自計算は一切行わない。
     */
    internal fun applyAuthoritativeHealthConnectRecord(
        existing: RunRecord,
        incoming: HealthConnectDayAggregate,
    ): RunRecord = existing.copy(
        steps = incoming.steps.coerceAtLeast(0L),
        distanceMeters = incoming.distanceMeters.let { if (it.isFinite() && it > 0.0) it else 0.0 },
        calories = incoming.calories.let { if (it.isFinite() && it > 0.0) it else 0.0 },
        activeMillis = incoming.activeMillis.coerceAtLeast(0L),
        hourlySteps = incoming.hourlySteps,
    )

    /**
     * 既存ローカル記録と Health Connect 重複排除集計値を統合する（独自推定なし）。
     * Health Connect 側の値が正値であり、不足項目を推測で埋めない。
     */
    internal fun mergeHealthConnectRecord(
        existing: RunRecord,
        incoming: HealthConnectDayAggregate,
    ): RunRecord {
        val mergedHourly = if (incoming.hourlySteps.isNotEmpty()) {
            incoming.hourlySteps
        } else {
            existing.hourlySteps
        }
        return existing.copy(
            steps = incoming.steps.coerceAtLeast(0L),
            distanceMeters = incoming.distanceMeters.let { if (it.isFinite() && it > 0.0) it else 0.0 },
            calories = incoming.calories.let { if (it.isFinite() && it > 0.0) it else 0.0 },
            activeMillis = incoming.activeMillis.coerceAtLeast(0L),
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
