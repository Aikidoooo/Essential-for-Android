package jp.essential.app.feature.run

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

/** Run歩数同期エンジンが参照・更新する永続化インターフェース。 */
internal interface RunSyncStorage {
    val strideCm: Double
    val weightKg: Double
    fun read(date: String): RunRecord
    fun save(record: RunRecord)
    fun journey(prefectures: List<RunPrefecture>): RunJourney
    fun saveJourney(state: RunJourney)
    fun saveWalking(record: RunRecord, prefectures: List<RunPrefecture>): RunJourney
    fun readSensorAnchor(): Pair<Long, String>?
    fun saveSensorAnchor(total: Long, date: String)
}

/** Run自動同期で保持する現在日の歩行記録と日本地図進捗のスナップショット。 */
internal data class RunSyncSnapshot(
    val date: String = LocalDate.now().toString(),
    val record: RunRecord = RunRecord(date),
    val journey: RunJourney = RunJourney(),
    val sensorAvailable: Boolean = true,
    val hasPermission: Boolean = true,
    val message: String? = null,
    val syncRevision: Long = 0L,
)

/**
 * スマホ標準の歩数計センサー値を取り込み、`RunStore` 上の日別記録と日本地図進捗を
 * 重複なく更新するスレッドセーフな同期エンジン。
 */
internal class RunStepSyncEngine(
    private val store: RunSyncStorage,
) {
    private val lock = Any()

    /**
     * 歩数センサーの累積歩数 `total` を現在日付 `date` に対して反映する。
     * `addInactiveDuration` が `true` のときはアプリ非表示間の増分を歩行時間へ換算加算する。
     */
    fun applySensorTotal(
        total: Long,
        date: String,
        addInactiveDuration: Boolean,
        prefectures: List<RunPrefecture>,
        minimumActiveMillis: Long = 0L,
        hour: Int = LocalTime.now().hour,
    ): Pair<RunRecord, RunJourney>? = synchronized(lock) {
        if (total < 0L || date.isBlank()) return null
        val storedAnchor = store.readSensorAnchor()
        val counter = RunCounter(storedAnchor?.first, storedAnchor?.second)
        val delta = counter.accept(total, date)
        val storedRecord = store.read(date)
        val current = if (minimumActiveMillis > storedRecord.activeMillis) {
            storedRecord.copy(activeMillis = minimumActiveMillis)
        } else {
            storedRecord
        }
        val result = if (delta > 0L) {
            var updated = current.addSteps(delta, store.strideCm, store.weightKg, hour = hour)
            if (addInactiveDuration) {
                // アプリを閉じていた間の端末累積歩数増分は標準的な歩行ペース（600ms/歩）で歩行時間へ反映する。
                updated = updated.copy(
                    activeMillis = updated.activeMillis + (delta * 600L).coerceAtMost(86_400_000L),
                )
            }
            val journey = store.saveWalking(updated, prefectures)
            store.saveSensorAnchor(total, date)
            updated to journey
        } else {
            if (current != storedRecord) {
                store.save(current)
            }
            store.saveSensorAnchor(total, date)
            current to store.journey(prefectures)
        }
        result
    }

    /** 画面滞在中のリアルタイム計測時間を記録へ保存する。 */
    fun saveActiveMillis(record: RunRecord) = synchronized(lock) {
        val current = store.read(record.date)
        if (record.activeMillis > current.activeMillis) {
            store.save(current.copy(activeMillis = record.activeMillis))
        }
    }

    /** 現在の記録を指定内容で保存する（日付切替時や画面離脱時用）。 */
    fun saveRecord(record: RunRecord) = synchronized(lock) {
        store.save(record)
    }

    /** 日本地図上の現在地移動を保存する。 */
    fun saveJourney(state: RunJourney) = synchronized(lock) {
        store.saveJourney(state)
    }
}

/**
 * アプリ起動・復帰のたびに端末内蔵の歩数計（`Sensor.TYPE_STEP_COUNTER`）へ自動アクセスし、
 * 最新の歩数・距離・消費カロリー・歩行時間・日本地図の旅進捗を反映するアプリ共通コーディネーター。
 */
internal object RunStepSyncCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()

    @Volatile
    private var cachedPrefectures: List<RunPrefecture>? = null

    @Volatile
    private var engineInstance: RunStepSyncEngine? = null

    private var oneShotListener: SensorEventListener? = null
    private var oneShotTimeoutJob: Job? = null
    private var liveSessionCount: Int = 0
    private var liveListener: SensorEventListener? = null
    private var initialLiveEventPending: Boolean = false
    private var lastAutoOpenSyncMillis: Long = 0L
    private var lastAutoOpenSyncDate: String = ""
    private const val AUTO_OPEN_SYNC_COOLDOWN_MILLIS = 3L * 60L * 1000L

    private val _snapshot = MutableStateFlow(RunSyncSnapshot())
    val snapshot: StateFlow<RunSyncSnapshot> = _snapshot.asStateFlow()

    fun hasActivityPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACTIVITY_RECOGNITION,
            ) == PackageManager.PERMISSION_GRANTED

    private fun engine(context: Context): RunStepSyncEngine {
        engineInstance?.let { return it }
        synchronized(stateLock) {
            return engineInstance ?: RunStepSyncEngine(RunStore(context.applicationContext)).also {
                engineInstance = it
            }
        }
    }

    private suspend fun resolvePrefectures(context: Context): List<RunPrefecture> {
        cachedPrefectures?.let { return it }
        val loaded = runCatching { loadRunMap(context.applicationContext).map { it.prefecture } }
            .getOrDefault(emptyList())
        if (loaded.isNotEmpty()) cachedPrefectures = loaded
        return loaded
    }

    /** 保存済みの現在日データを即座に読み出してUI用スナップショットへ反映する。 */
    fun refreshFromStore(
        context: Context,
        date: String = LocalDate.now().toString(),
        prefectures: List<RunPrefecture>? = null,
    ) {
        val appContext = context.applicationContext
        val store = RunStore(appContext)
        val manager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        val permitted = hasActivityPermission(appContext)
        val resolvedPrefectures = if (!prefectures.isNullOrEmpty()) {
            cachedPrefectures = prefectures
            prefectures
        } else {
            cachedPrefectures.orEmpty()
        }
        val currentRecord = store.read(date)
        val currentJourney = store.journey(resolvedPrefectures)
        synchronized(stateLock) {
            val prev = _snapshot.value
            _snapshot.value = prev.copy(
                date = date,
                record = currentRecord,
                journey = currentJourney,
                sensorAvailable = sensor != null,
                hasPermission = permitted,
                syncRevision = prev.syncRevision + 1L,
            )
        }
        // ホーム画面に Health 歩数ウィジェットが配置されている場合のみ、最新値へ即座に同期する。
        HealthStepWidgetUpdater.updateAllIfPresent(appContext)
    }

    /**
     * アプリ起動・復帰時に呼び出し、標準歩数計センサーの最新累積値から今日の記録を自動更新する。
     * 権限未許可やセンサー非搭載端末でもメインスレッドを止めず安全に終了する。
     */
    fun syncOnAppOpen(context: Context) {
        val appContext = context.applicationContext
        val today = LocalDate.now().toString()
        val nowMillis = System.currentTimeMillis()
        synchronized(stateLock) {
            if (lastAutoOpenSyncDate == today && (nowMillis - lastAutoOpenSyncMillis) < AUTO_OPEN_SYNC_COOLDOWN_MILLIS) {
                return
            }
            lastAutoOpenSyncMillis = nowMillis
            lastAutoOpenSyncDate = today
        }
        val manager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        val permitted = hasActivityPermission(appContext)

        scope.launch {
            val prefectures = resolvePrefectures(appContext)
            val store = RunStore(appContext)
            val baseRecord = store.read(today)
            val baseJourney = store.journey(prefectures)
            synchronized(stateLock) {
                val prev = _snapshot.value
                _snapshot.value = prev.copy(
                    date = today,
                    record = baseRecord,
                    journey = baseJourney,
                    sensorAvailable = sensor != null,
                    hasPermission = permitted,
                    syncRevision = prev.syncRevision + 1L,
                )
            }
            // Essential を開くたびに Health Connect の過去データ（許可済み時）を自動同期する。
            val hcUpdated = HealthConnectSyncManager.syncIfPermitted(appContext, store, prefectures)
            if (hcUpdated) {
                refreshFromStore(appContext, today, prefectures)
                // Health Connect 公式重複排除値が同期できた端末では、端末歩数センサーの二重加算を避ける。
                return@launch
            }
            val hcState = HealthConnectSyncManager.state.value
            if (hcState.hasPermissions || HealthConnectSyncManager.isAuthoritativeSource(appContext)) {
                return@launch
            }
            if (!permitted || manager == null || sensor == null) return@launch

            synchronized(stateLock) {
                val activeLive = liveListener
                if (activeLive != null && liveSessionCount > 0) {
                    // Run画面で継続購読中なら二重登録を避け、センサーFIFOの即時フラッシュのみ行う。
                    runCatching { manager.flush(activeLive) }
                    return@launch
                }
                val pendingListener = oneShotListener
                if (pendingListener != null) {
                    runCatching { manager.flush(pendingListener) }
                    return@launch
                }

                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val total = event.values.firstOrNull()
                            ?.takeIf { it.isFinite() && it >= 0f }
                            ?.toLong() ?: return
                        synchronized(stateLock) {
                            oneShotTimeoutJob?.cancel()
                            oneShotTimeoutJob = null
                            if (oneShotListener === this) {
                                oneShotListener = null
                            }
                        }
                        runCatching { manager.unregisterListener(this) }
                        scope.launch {
                            handleSensorValue(appContext, total, addInactiveDuration = true)
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }

                val registered = runCatching {
                    manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, 0)
                }.getOrDefault(false)
                if (registered) {
                    oneShotListener = listener
                    runCatching { manager.flush(listener) }
                    oneShotTimeoutJob = scope.launch {
                        delay(3000L)
                        val expired = synchronized(stateLock) {
                            if (oneShotListener === listener) {
                                oneShotListener = null
                                true
                            } else {
                                false
                            }
                        }
                        if (expired) {
                            runCatching { manager.unregisterListener(listener) }
                        }
                    }
                }
            }
        }
    }

    /** Run画面表示中のリアルタイム歩数監視を開始し、解放関数を返す。Health Connect 連携中は二重加算防止のため起動しない。 */
    fun startLiveTracking(context: Context): () -> Unit {
        val appContext = context.applicationContext
        if (HealthConnectSyncManager.isAuthoritativeSource(appContext)) {
            refreshFromStore(appContext)
            return {}
        }
        val manager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        val permitted = hasActivityPermission(appContext)
        if (!permitted || manager == null || sensor == null) {
            refreshFromStore(appContext)
            return {}
        }

        val tokenListener: SensorEventListener?
        synchronized(stateLock) {
            liveSessionCount++
            if (liveListener == null) {
                oneShotTimeoutJob?.cancel()
                oneShotTimeoutJob = null
                oneShotListener?.let { old -> runCatching { manager.unregisterListener(old) } }
                oneShotListener = null
                initialLiveEventPending = true

                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val total = event.values.firstOrNull()
                            ?.takeIf { it.isFinite() && it >= 0f }
                            ?.toLong() ?: return
                        val addInactive = synchronized(stateLock) {
                            val pending = initialLiveEventPending
                            initialLiveEventPending = false
                            pending
                        }
                        scope.launch {
                            handleSensorValue(appContext, total, addInactiveDuration = addInactive)
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                val registered = runCatching {
                    manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, 0)
                }.getOrDefault(false)
                if (registered) {
                    liveListener = listener
                    runCatching { manager.flush(listener) }
                    tokenListener = listener
                } else {
                    synchronized(stateLock) {
                        val prev = _snapshot.value
                        _snapshot.value = prev.copy(message = "歩数センサーを開始できません")
                    }
                    tokenListener = null
                }
            } else {
                liveListener?.let { runCatching { manager.flush(it) } }
                tokenListener = liveListener
            }
        }

        return {
            synchronized(stateLock) {
                liveSessionCount = (liveSessionCount - 1).coerceAtLeast(0)
                if (liveSessionCount == 0) {
                    val active = liveListener ?: tokenListener
                    liveListener = null
                    if (active != null) {
                        runCatching { manager.unregisterListener(active) }
                    }
                }
            }
        }
    }

    /** 画面表示中の滞在経過時間を記録とスナップショットへ反映する（Health Connect 連携中は上書きしない）。 */
    fun tickLiveDuration(context: Context, date: String, deltaMillis: Long, persist: Boolean) {
        if (deltaMillis <= 0L) return
        if (HealthConnectSyncManager.isAuthoritativeSource(context.applicationContext)) return
        val updated = synchronized(stateLock) {
            val prev = _snapshot.value
            val baseRecord = if (prev.date == date) prev.record else RunStore(context.applicationContext).read(date)
            val next = baseRecord.copy(activeMillis = baseRecord.activeMillis + deltaMillis)
            _snapshot.value = prev.copy(
                date = date,
                record = next,
                syncRevision = prev.syncRevision + 1L,
            )
            next
        }
        if (persist) {
            engine(context).saveActiveMillis(updated)
        }
    }

    /** 日付変更時などに現在の未保存記録を確定させる（Health Connect 連携中はローカル値で上書きしない）。 */
    fun persistCurrentRecord(context: Context) {
        if (HealthConnectSyncManager.isAuthoritativeSource(context.applicationContext)) return
        val current = _snapshot.value.record
        engine(context).saveActiveMillis(current)
    }

    /** Health Connect からの手動・初回同期を実行し、UI スナップショットを更新する。 */
    fun syncHealthConnect(
        context: Context,
        forceFullHistory: Boolean = false,
        manual: Boolean = true,
    ) {
        val appContext = context.applicationContext
        val today = LocalDate.now().toString()
        scope.launch {
            val prefectures = resolvePrefectures(appContext)
            val store = RunStore(appContext)
            val updated = HealthConnectSyncManager.syncIfPermitted(
                context = appContext,
                store = store,
                prefectures = prefectures,
                forceFullHistory = forceFullHistory,
                manual = manual,
            )
            if (updated) {
                refreshFromStore(appContext, today, prefectures)
            }
        }
    }

    /** 日本地図上の都道府県移動を確定保存する。 */
    fun moveJourney(context: Context, nextPrefectureId: Int, prefectures: List<RunPrefecture>) {
        val appContext = context.applicationContext
        val moved = _snapshot.value.journey.move(nextPrefectureId, prefectures)
        if (moved != _snapshot.value.journey) {
            engine(appContext).saveJourney(moved)
            synchronized(stateLock) {
                val prev = _snapshot.value
                _snapshot.value = prev.copy(journey = moved, syncRevision = prev.syncRevision + 1L)
            }
        }
    }

    private suspend fun handleSensorValue(
        appContext: Context,
        total: Long,
        addInactiveDuration: Boolean,
    ) {
        if (HealthConnectSyncManager.isAuthoritativeSource(appContext)) return
        val today = LocalDate.now().toString()
        val prefectures = resolvePrefectures(appContext)
        val liveMillis = synchronized(stateLock) {
            _snapshot.value.takeIf { it.date == today }?.record?.activeMillis ?: 0L
        }
        val result = engine(appContext).applySensorTotal(
            total = total,
            date = today,
            addInactiveDuration = addInactiveDuration,
            prefectures = prefectures,
            minimumActiveMillis = liveMillis,
        ) ?: return
        synchronized(stateLock) {
            val prev = _snapshot.value
            _snapshot.value = prev.copy(
                date = today,
                record = result.first,
                journey = result.second,
                sensorAvailable = true,
                hasPermission = true,
                message = null,
                syncRevision = prev.syncRevision + 1L,
            )
        }
        // ホーム画面に Health 歩数ウィジェットが配置されている場合のみ、最新値へ即座に同期する。
        HealthStepWidgetUpdater.updateAllIfPresent(appContext)
    }
}
