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
    var resumed by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var enabled by rememberSaveable { mutableStateOf(false) }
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
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permission = it; enabled = it
        message = if (it) null else "身体活動の権限を許可してください"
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
    DisposableEffect(enabled, permission, resumed, sensor, regions) {
        val counter = RunCounter()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val total = event.values.firstOrNull()?.takeIf { it.isFinite() && it >= 0 }?.toLong() ?: return
                updateDate()
                val delta = counter.accept(total, date)
                if (delta > 0) {
                    record = record.addSteps(delta, store.strideCm, store.weightKg)
                    journey = store.saveWalking(record, prefectures)
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        registered = false
        if (enabled && permission && resumed && sensor != null && regions.isNotEmpty()) {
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
            FeatureHeader("Run", onBack, actions = {
                WidgetButton(if (enabled) "停止" else "開始", enabled = sensor != null && regions.isNotEmpty()) {
                    if (enabled) enabled = false
                    else if (permitted()) { permission = true; enabled = true; message = null }
                    else launcher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                }
            })
        }
        item { RunDashboard(record) }
        item {
            if (regions.isNotEmpty()) RunMapPanel(regions, journey) { next ->
                val moved = journey.move(next, prefectures)
                if (moved != journey) { journey = moved; store.saveJourney(moved) }
            } else if (mapFailed) WidgetButton("地図を再読み込み") { loadAttempt++ }
            else Box(Modifier.fillMaxWidth().height(240.dp)) { CircularProgressIndicator() }
        }
        val notice = message ?: if (sensor == null) "歩数センサー非対応" else null
        if (notice != null) item { Text(notice, style = MaterialTheme.typography.bodySmall) }
    }
}
