package jp.essential.app.feature.run

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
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
import androidx.core.app.ActivityCompat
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
    val appContext = context.applicationContext
    val manager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val sensor = remember { manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) }
    val owner = LocalLifecycleOwner.current
    val snapshot by RunStepSyncCoordinator.snapshot.collectAsState()
    var permission by remember { mutableStateOf(RunStepSyncCoordinator.hasActivityPermission(context)) }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    var manualPermissionTap by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var message by remember { mutableStateOf<String?>(null) }
    var regions by remember { mutableStateOf<List<RunMapRegion>>(emptyList()) }
    var mapFailed by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    val prefectures = remember(regions) { regions.map { it.prefecture } }

    LaunchedEffect(Unit) {
        RunStepSyncCoordinator.refreshFromStore(appContext)
        RunStepSyncCoordinator.syncOnAppOpen(appContext)
    }

    LaunchedEffect(loadAttempt) {
        mapFailed = false
        try {
            regions = loadRunMap(appContext)
            RunStepSyncCoordinator.refreshFromStore(appContext, prefectures = regions.map { it.prefecture })
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            mapFailed = true
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permission = granted
        if (granted) {
            manualPermissionTap = false
            message = null
            RunStepSyncCoordinator.syncOnAppOpen(appContext)
        } else {
            val activity = context as? Activity
            val permanentlyDenied = manualPermissionTap && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACTIVITY_RECOGNITION)
            manualPermissionTap = false
            if (permanentlyDenied) {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        },
                    )
                }
            }
            message = "身体活動の権限を許可してください"
        }
    }

    LaunchedEffect(permission, resumed, sensor) {
        if (!permission && resumed && sensor != null && !permissionRequested) {
            permissionRequested = true
            manualPermissionTap = false
            launcher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }

    BackHandler(onBack = onBack)

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            val nowPermitted = RunStepSyncCoordinator.hasActivityPermission(context)
            val becamePermitted = !permission && nowPermitted
            permission = nowPermitted
            if (becamePermitted) {
                message = null
                RunStepSyncCoordinator.syncOnAppOpen(appContext)
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(resumed, permission, sensor) {
        var last = SystemClock.elapsedRealtime()
        var ticks = 0
        while (resumed) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            val today = LocalDate.now().toString()
            if (snapshot.date != today) {
                RunStepSyncCoordinator.persistCurrentRecord(appContext)
                RunStepSyncCoordinator.refreshFromStore(appContext, today)
            } else if (permission && sensor != null) {
                ticks++
                RunStepSyncCoordinator.tickLiveDuration(
                    context = appContext,
                    date = today,
                    deltaMillis = (now - last).coerceAtLeast(0L),
                    persist = ticks % 15 == 0,
                )
            }
            last = now
        }
    }

    DisposableEffect(permission, resumed, sensor) {
        val release = if (permission && resumed && sensor != null) {
            RunStepSyncCoordinator.startLiveTracking(appContext)
        } else {
            {}
        }
        onDispose {
            release()
            RunStepSyncCoordinator.persistCurrentRecord(appContext)
        }
    }

    LazyColumn(
        Modifier.fixedHeaderMask().fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 36.dp),
    ) {
        fixedHeader {
            FeatureHeader("Run", onBack)
        }
        item { RunDashboard(snapshot.record) }
        item {
            if (regions.isNotEmpty()) {
                RunMapPanel(regions, snapshot.journey) { next ->
                    RunStepSyncCoordinator.moveJourney(appContext, next, prefectures)
                }
            } else if (mapFailed) {
                WidgetButton("地図を再読み込み") { loadAttempt++ }
            } else {
                Box(Modifier.fillMaxWidth().height(240.dp)) { CircularProgressIndicator() }
            }
        }
        if (!permission && sensor != null) {
            item {
                WidgetButton("身体活動の権限を許可") {
                    manualPermissionTap = true
                    launcher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                }
            }
        }
        val notice = message ?: snapshot.message ?: if (sensor == null) "歩数センサー非対応" else null
        if (notice != null) item { Text(notice, style = MaterialTheme.typography.bodySmall) }
    }
}
