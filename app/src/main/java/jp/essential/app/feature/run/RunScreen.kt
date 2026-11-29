package jp.essential.app.feature.run

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import jp.essential.app.feature.widgets.WidgetButton
import jp.essential.app.ui.FeatureHeader
import jp.essential.app.ui.fixedHeader
import jp.essential.app.ui.fixedHeaderMask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.LocalDate

@Composable
fun RunScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { RunStore(context.applicationContext) }
    val manager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val sensor = remember { manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) }
    val owner = LocalLifecycleOwner.current
    fun permitted() = Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(context,
        Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
    var permission by remember { mutableStateOf(permitted()) }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var registered by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    var record by remember { mutableStateOf(store.read(date)) }
    val latestRecord by rememberUpdatedState(record)
    var regions by remember { mutableStateOf<List<RunMapRegion>>(emptyList()) }
    var journey by remember { mutableStateOf(RunJourney()) }
    var mapFailed by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    val prefectures = remember(regions) { regions.map { it.prefecture } }
    LaunchedEffect(loadAttempt) {
        mapFailed = false
        try {
            regions = loadRunMap(context.applicationContext)
            journey = store.journey(regions.map { it.prefecture })
            store.saveJourney(journey)
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { mapFailed = true }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permission = granted
        message = if (granted) null else "身体活動の権限を許可してください"
    }
    LaunchedEffect(permission, resumed, sensor) {
        if (!permission && resumed && sensor != null && !permissionRequested) {
            permissionRequested = true
            launcher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }
    BackHandler(onBack = onBack)
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            permission = permitted()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    fun updateDate() {
        val today = LocalDate.now().toString()
        if (date != today) {
            store.save(record)
            date = today; record = store.read(today)
        }
    }
    LaunchedEffect(resumed, registered) {
        var last = SystemClock.elapsedRealtime()
        var ticks = 0
        while (resumed) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            val previousDate = date
            updateDate()
            if (registered && previousDate == date) {
                record = record.copy(activeMillis = record.activeMillis + (now - last).coerceAtLeast(0))
                ticks++
                if (ticks % 15 == 0) store.save(record)
            }
            last = now
        }
    }
    DisposableEffect(permission, resumed, sensor, regions) {
        val storedAnchor = store.readSensorAnchor()
        val counter = RunCounter(storedAnchor?.first, storedAnchor?.second)
        var initialSyncHandled = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val total = event.values.firstOrNull()?.takeIf { it.isFinite() && it >= 0 }?.toLong() ?: return
                updateDate()
                val delta = counter.accept(total, date)
                if (delta > 0) {
                    var updated = record.addSteps(delta, store.strideCm, store.weightKg)
                    // 画面を閉じていた間の端末累積歩数増分は標準的な歩行ペース（600ms/歩）で歩行時間へ反映する。
                    if (!initialSyncHandled) {
                        updated = updated.copy(activeMillis = updated.activeMillis + (delta * 600L).coerceAtMost(86_400_000L))
                    }
                    record = updated
                    journey = store.saveWalking(updated, prefectures)
                }
                initialSyncHandled = true
                store.saveSensorAnchor(total, date)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        registered = false
        if (permission && resumed && sensor != null && regions.isNotEmpty()) {
            try {
                registered = manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
                message = if (registered) null else "歩数センサーを開始できません"
            } catch (_: SecurityException) { message = "身体活動の権限を確認してください" }
        }
        onDispose {
            manager.unregisterListener(listener)
            store.save(latestRecord)
        }
    }
    LazyColumn(Modifier.fixedHeaderMask().fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 36.dp)) {
        fixedHeader {
            FeatureHeader("Run", onBack)
        }
        item { RunDashboard(record) }
        item {
            if (regions.isNotEmpty()) RunMapPanel(regions, journey) { next ->
                val moved = journey.move(next, prefectures)
                if (moved != journey) { journey = moved; store.saveJourney(moved) }
            } else if (mapFailed) WidgetButton("地図を再読み込み") { loadAttempt++ }
            else Box(Modifier.fillMaxWidth().height(240.dp)) { CircularProgressIndicator() }
        }
        if (!permission && sensor != null) {
            item {
                WidgetButton("身体活動の権限を許可") {
                    launcher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                }
            }
        }
        val notice = message ?: if (sensor == null) "歩数センサー非対応" else null
        if (notice != null) item { Text(notice, style = MaterialTheme.typography.bodySmall) }
    }
}
