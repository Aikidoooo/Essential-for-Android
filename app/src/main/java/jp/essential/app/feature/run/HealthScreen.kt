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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import jp.essential.app.ui.GlisseButton
import jp.essential.app.ui.GlisseButtonVariant
import jp.essential.app.ui.GlisseControlSize
import jp.essential.app.ui.GlisseIconButton
import jp.essential.app.ui.theme.LocalEssentialDark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.LocalDate

/** Health 画面内のサブページ階層（「概要」ルートのみ。共有・ブラウズは廃止）。 */
private sealed interface HealthRoute {
    data object Root : HealthRoute
    data class MetricDetail(val metric: HealthMetric) : HealthRoute
    data class MetricHighlights(val metric: HealthMetric) : HealthRoute
    data object AllHighlights : HealthRoute
    data object JapanMap : HealthRoute
}

/**
 * Health メイン画面（概要専用）。
 * - iOS Liquid Glass の流体モーション × Xiaomi ソフトガラスの色・透明度
 * - 歩数・距離・アクティブエネルギー・歩行時間の手動追加は不可（端末センサー＋Health Connect 自動同期のみ）
 * - Health Connect 同期完了後は設定欄を Health から非表示にし、アプリ設定の Health 欄へ集約
 */
@Composable
fun HealthScreen(
    onBack: () -> Unit,
    embeddedInMainTab: Boolean = false,
    bottomClearance: Dp = 0.dp,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val dark = LocalEssentialDark.current
    val store = remember(appContext) { RunStore(appContext) }
    val sensorManager = remember { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    val stepSensor = remember { sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val snapshot by RunStepSyncCoordinator.snapshot.collectAsState()
    val hcState by HealthConnectSyncManager.state.collectAsState()

    var hasPermission by remember { mutableStateOf(RunStepSyncCoordinator.hasActivityPermission(context)) }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    var manualPermissionTap by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    var regions by remember { mutableStateOf<List<RunMapRegion>>(emptyList()) }
    var mapFailed by remember { mutableStateOf(false) }
    var mapLoadAttempt by remember { mutableIntStateOf(0) }
    val prefectures = remember(regions) { regions.map { it.prefecture } }

    val backStack = remember { mutableStateListOf<HealthRoute>(HealthRoute.Root) }
    val currentRoute = backStack.lastOrNull() ?: HealthRoute.Root

    var selectedPeriod by rememberSaveable { mutableStateOf(HealthPeriod.Week) }
    var dailyGoal by remember { mutableStateOf(store.dailyStepGoal) }

    fun navigateTo(route: HealthRoute) {
        if (backStack.lastOrNull() != route) backStack.add(route)
    }

    fun navigateBack() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else onBack()
    }

    LaunchedEffect(Unit) {
        RunStepSyncCoordinator.refreshFromStore(appContext)
        HealthConnectSyncManager.refreshStatus(appContext)
    }

    val hcPermissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        if (granted.containsAll(HealthConnectSyncManager.requiredPermissions)) {
            statusNotice = null
            RunStepSyncCoordinator.syncHealthConnect(appContext, forceFullHistory = true)
        } else {
            statusNotice = "Health Connectの読み取り権限が未許可です"
        }
    }

    LaunchedEffect(mapLoadAttempt) {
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

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (granted) {
            manualPermissionTap = false
            statusNotice = null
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
            statusNotice = "身体活動の権限を許可してください"
        }
    }

    LaunchedEffect(hasPermission, resumed, stepSensor) {
        if (!hasPermission && resumed && stepSensor != null && !permissionRequested) {
            permissionRequested = true
            manualPermissionTap = false
            permissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }

    BackHandler(onBack = ::navigateBack)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            // ON_PAUSE / ON_STOP で無駄な同期を走らせず、復帰時（ON_RESUME）のみ処理する。
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            // アプリ設定画面で変更された目標歩数を復帰時に反映する。
            dailyGoal = store.dailyStepGoal
            val nowPermitted = RunStepSyncCoordinator.hasActivityPermission(context)
            val becamePermitted = !hasPermission && nowPermitted
            hasPermission = nowPermitted
            if (becamePermitted) {
                statusNotice = null
                RunStepSyncCoordinator.syncOnAppOpen(appContext)
            } else if (HealthConnectSyncManager.isAuthoritativeSource(appContext)) {
                RunStepSyncCoordinator.syncHealthConnect(appContext, forceFullHistory = false, manual = false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Health Connect 連携中はポーリングループ自体を起動せず電力消費 0 にする。
    // 端末センサー単体運用時のみ 15 秒間隔で低電力更新する（旧 1 秒ポーリングを廃止）。
    val hcAuthoritative = HealthConnectSyncManager.isAuthoritativeSource(appContext)
    LaunchedEffect(resumed, hasPermission, stepSensor, hcAuthoritative) {
        if (!resumed || hcAuthoritative || !hasPermission || stepSensor == null) return@LaunchedEffect
        var last = SystemClock.elapsedRealtime()
        while (resumed) {
            delay(15_000L)
            val now = SystemClock.elapsedRealtime()
            val today = LocalDate.now().toString()
            if (snapshot.date != today) {
                RunStepSyncCoordinator.persistCurrentRecord(appContext)
                RunStepSyncCoordinator.refreshFromStore(appContext, today)
            } else {
                RunStepSyncCoordinator.tickLiveDuration(
                    context = appContext,
                    date = today,
                    deltaMillis = (now - last).coerceAtLeast(0L),
                    persist = true,
                )
            }
            last = now
        }
    }

    DisposableEffect(hasPermission, resumed, stepSensor) {
        val release = if (hasPermission && resumed && stepSensor != null && !HealthConnectSyncManager.isAuthoritativeSource(appContext)) {
            RunStepSyncCoordinator.startLiveTracking(appContext)
        } else {
            {}
        }
        onDispose {
            release()
            RunStepSyncCoordinator.persistCurrentRecord(appContext)
        }
    }

    val allRecords = remember(snapshot.syncRevision, snapshot.record) {
        val stored = store.allHistory().associateBy { it.date }.toMutableMap()
        stored[snapshot.record.date] = snapshot.record
        stored.values.sortedByDescending { it.date }
    }
    // 週・月・6か月の基準点は常に閲覧中の日付（今日）へ合わせる。
    val todayDate = remember(snapshot.date) {
        val now = LocalDate.now()
        val snap = runCatching { LocalDate.parse(snapshot.date) }.getOrNull()
        if (snap != null && !snap.isBefore(now)) snap else now
    }
    val scrollBottomPadding = if (embeddedInMainTab) bottomClearance + 24.dp else 108.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (embeddedInMainTab) Modifier else Modifier.background(HealthPalette.screenBackground(dark)))
            .statusBarsPadding(),
    ) {
        AnimatedContent(
            targetState = currentRoute,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "Health画面遷移",
            modifier = Modifier.fillMaxSize(),
        ) { route ->
            when (route) {
                HealthRoute.Root -> HealthSummaryScreen(
                    todayRecord = snapshot.record,
                    allRecords = allRecords,
                    today = todayDate,
                    dailyGoal = dailyGoal,
                    journey = snapshot.journey,
                    permissionGranted = hasPermission,
                    sensorAvailable = stepSensor != null,
                    hcState = hcState,
                    notice = statusNotice ?: snapshot.message,
                    dark = dark,
                    embeddedInMainTab = embeddedInMainTab,
                    bottomPadding = scrollBottomPadding,
                    onBack = onBack,
                    onOpenMetric = { navigateTo(HealthRoute.MetricDetail(it)) },
                    onOpenAllHighlights = { navigateTo(HealthRoute.AllHighlights) },
                    onOpenMap = { navigateTo(HealthRoute.JapanMap) },
                    onRequestPermission = {
                        manualPermissionTap = true
                        permissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    },
                    onConnectHealthConnect = {
                        hcPermissionLauncher.launch(HealthConnectSyncManager.requiredPermissions)
                    },
                )

                is HealthRoute.MetricDetail -> HealthMetricDetailScreen(
                    metric = route.metric,
                    period = selectedPeriod,
                    allRecords = allRecords,
                    today = todayDate,
                    dark = dark,
                    bottomPadding = scrollBottomPadding,
                    onPeriodChange = { selectedPeriod = it },
                    onBack = ::navigateBack,
                    onOpenMetricHighlights = { navigateTo(HealthRoute.MetricHighlights(route.metric)) },
                )

                is HealthRoute.MetricHighlights -> HealthMetricHighlightsScreen(
                    metric = route.metric,
                    allRecords = allRecords,
                    today = todayDate,
                    dark = dark,
                    bottomPadding = scrollBottomPadding,
                    onBack = ::navigateBack,
                    onOpenAllHighlights = { navigateTo(HealthRoute.AllHighlights) },
                )

                HealthRoute.AllHighlights -> HealthAllHighlightsScreen(
                    dark = dark,
                    bottomPadding = scrollBottomPadding,
                    onBack = ::navigateBack,
                    onOpenMetricHighlights = { navigateTo(HealthRoute.MetricHighlights(it)) },
                )

                HealthRoute.JapanMap -> HealthJapanMapScreen(
                    regions = regions,
                    mapFailed = mapFailed,
                    journey = snapshot.journey,
                    dark = dark,
                    bottomPadding = scrollBottomPadding,
                    onBack = ::navigateBack,
                    onRetry = { mapLoadAttempt++ },
                    onMoveJourney = { next ->
                        RunStepSyncCoordinator.moveJourney(appContext, next, prefectures)
                    },
                )
            }
        }
    }
}

/** 共通の iOS Liquid Glass 円形 `<` / タイトル トップバー（手動追加の `+` は廃止）。 */
@Composable
private fun HealthTopBar(
    title: String,
    dark: Boolean,
    onBack: (() -> Unit)?,
) {
    val ink = HealthPalette.primaryInk(dark)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            GlisseIconButton(onClick = onBack, dark = dark, buttonSize = 40.dp) {
                HealthChevronGlyph(direction = -1, color = ink, modifier = Modifier.size(16.dp))
            }
        } else {
            Spacer(Modifier.size(40.dp))
        }
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
        )
        Spacer(Modifier.size(40.dp))
    }
}

/** 概要画面（一目でわかるヒーローウィジェット・4指標カード・ハイライト・日本縦断マップ）。 */
@Composable
private fun HealthSummaryScreen(
    todayRecord: RunRecord,
    allRecords: List<RunRecord>,
    today: LocalDate,
    dailyGoal: Long,
    journey: RunJourney,
    permissionGranted: Boolean,
    sensorAvailable: Boolean,
    hcState: HealthConnectSyncState,
    notice: String?,
    dark: Boolean,
    embeddedInMainTab: Boolean,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onOpenMetric: (HealthMetric) -> Unit,
    onOpenAllHighlights: () -> Unit,
    onOpenMap: () -> Unit,
    onRequestPermission: () -> Unit,
    onConnectHealthConnect: () -> Unit,
) {
    val primaryInk = HealthPalette.primaryInk(dark)
    val linkBlue = HealthPalette.linkBlue(dark)
    val stepHighlights = remember(allRecords, today) { HealthAnalytics.buildHighlights(allRecords, HealthMetric.Steps, today) }
    val distanceHighlights = remember(allRecords, today) { HealthAnalytics.buildHighlights(allRecords, HealthMetric.Distance, today) }
    val byDate = remember(allRecords) { HealthAnalytics.toDateMap(allRecords) }

    // Health Connect が接続・同期完了したら Health 画面側の設定欄は非表示にし、アプリ設定の Health 欄へ集約する。
    val hcConnectedAndSynced = hcState.hasPermissions && hcState.lastSyncedAtMillis > 0L

    Column(Modifier.fillMaxSize()) {
        HealthTopBar(
            title = "Health",
            dark = dark,
            onBack = if (embeddedInMainTab) null else onBack,
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "概要",
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.8).sp,
                    color = primaryInk,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
            // 一目でわかる今日のサマリーヒーローウィジェット
            item(key = "health-hero-widget") {
                HealthOverviewHeroWidget(
                    record = todayRecord,
                    dailyGoal = dailyGoal,
                    dark = dark,
                    onOpenMetric = onOpenMetric,
                )
            }
            // 未同期のときだけ接続導線を表示し、同期完了後はアプリ設定側でのみ管理する。
            if (!hcConnectedAndSynced && hcState.availability == HealthConnectAvailability.Available && !hcState.hasPermissions) {
                item(key = "health-connect-onboarding") {
                    HealthActionNoticeCard(
                        title = "Health Connectと連携して過去データを取得",
                        actionLabel = "接続",
                        dark = dark,
                        onAction = onConnectHealthConnect,
                    )
                }
            }
            if (!permissionGranted && sensorAvailable) {
                item {
                    HealthActionNoticeCard(
                        title = "身体活動の権限が必要です",
                        actionLabel = "許可する",
                        dark = dark,
                        onAction = onRequestPermission,
                    )
                }
            } else if (!sensorAvailable && !hcState.hasPermissions) {
                item {
                    HealthNoticeTextCard("端末の歩数センサー非対応のため、Health Connectから自動同期します。", dark)
                }
            } else if (notice != null) {
                item {
                    HealthNoticeTextCard(notice, dark)
                }
            }

            // 固定表示の 4 指標カード（ソフトガラス＋Liquid Glass押下）
            HealthMetric.entries.forEach { metric ->
                val weekValues = (6 downTo 0).map { offset ->
                    byDate[today.minusDays(offset.toLong())]?.let(metric::valueOf) ?: 0.0
                }
                val currentValue = metric.valueOf(todayRecord)
                item(key = "metric-${metric.name}") {
                    HealthMetricSummaryCard(
                        metric = metric,
                        valueText = metric.formatValue(currentValue),
                        unit = metric.unit,
                        goalText = if (metric == HealthMetric.Steps) {
                            "${((currentValue / dailyGoal.coerceAtLeast(1L)) * 100.0).toInt().coerceIn(0, 999)}%"
                        } else null,
                        weekValues = weekValues,
                        dark = dark,
                        onClick = { onOpenMetric(metric) },
                    )
                }
            }

            // ハイライトセクション
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "ハイライト",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryInk,
                    )
                    Text(
                        text = "すべて表示",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = linkBlue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenAllHighlights)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }

            val previewWeekly = stepHighlights.weekly ?: distanceHighlights.weekly
            val previewCompare = stepHighlights.yearly ?: stepHighlights.monthly ?: distanceHighlights.yearly ?: distanceHighlights.monthly
            if (previewCompare != null) {
                item {
                    HealthComparisonHighlightCard(
                        highlight = previewCompare,
                        dark = dark,
                        modifier = Modifier.clickable { onOpenMetric(previewCompare.metric) },
                    )
                }
            }
            if (previewWeekly != null) {
                item {
                    HealthWeeklyAverageCard(
                        highlight = previewWeekly,
                        dark = dark,
                        modifier = Modifier.clickable { onOpenMetric(previewWeekly.metric) },
                    )
                }
            }
            if (previewCompare == null && previewWeekly == null) {
                item {
                    HealthNoticeTextCard("記録がたまると、週・月・年のハイライトが表示されます。", dark)
                }
            }

            // 日本縦断の旅への導線
            item {
                Text(
                    text = "チャレンジ",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryInk,
                    modifier = Modifier.padding(start = 4.dp, top = 10.dp),
                )
            }
            item {
                HealthListRowCard(
                    title = "日本縦断マップ",
                    trailingText = "${journey.completed.size} / 47",
                    dark = dark,
                    onClick = onOpenMap,
                    leading = { HealthFlameIcon(modifier = Modifier.size(16.dp)) },
                )
            }
        }
    }
}

/** 指標詳細画面（手動追加の `+` ボタンなし・閲覧専用）。 */
@Composable
private fun HealthMetricDetailScreen(
    metric: HealthMetric,
    period: HealthPeriod,
    allRecords: List<RunRecord>,
    today: LocalDate,
    dark: Boolean,
    bottomPadding: Dp,
    onPeriodChange: (HealthPeriod) -> Unit,
    onBack: () -> Unit,
    onOpenMetricHighlights: () -> Unit,
) {
    val primaryInk = HealthPalette.primaryInk(dark)
    val secondaryInk = HealthPalette.secondaryInk(dark)
    val linkBlue = HealthPalette.linkBlue(dark)
    var periodOffset by remember(metric, period) { mutableStateOf(0) }
    val chartData = remember(allRecords, metric, period, today, periodOffset) {
        HealthAnalytics.buildChartData(allRecords, metric, period, today, periodOffset)
    }
    val highlights = remember(allRecords, metric, today) {
        HealthAnalytics.buildHighlights(allRecords, metric, today)
    }

    Column(Modifier.fillMaxSize()) {
        HealthTopBar(
            title = metric.shortTitle,
            dark = dark,
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                HealthPeriodSelector(
                    selected = period,
                    dark = dark,
                    onSelect = onPeriodChange,
                )
            }
            item {
                HealthBarChart(
                    data = chartData,
                    dark = dark,
                    onPeriodOffsetChange = { periodOffset = it.coerceAtMost(0) },
                )
            }
            // トレンド ピルカード（ソフトガラス）
            item {
                val pillShape = RoundedCornerShape(999.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(pillShape)
                        .background(HealthPalette.cardBackground(dark), pillShape)
                        .border(0.8.dp, HealthPalette.softRim(dark), pillShape)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "トレンド",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = primaryInk,
                    )
                    Text(
                        text = chartData.trendStatus.label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = when (chartData.trendStatus) {
                            HealthTrendStatus.Rising -> HealthPalette.activityCoral
                            else -> secondaryInk
                        },
                    )
                }
            }
            // ハイライト見出し + すべて表示
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "ハイライト",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryInk,
                    )
                    Text(
                        text = "すべて表示",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = linkBlue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenMetricHighlights)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            highlights.yearly?.let { item { HealthComparisonHighlightCard(it, dark) } }
            highlights.weekly?.let { item { HealthWeeklyAverageCard(it, dark) } }
            highlights.monthly?.let { item { HealthComparisonHighlightCard(it, dark) } }
            if (!highlights.hasAny) {
                item {
                    HealthNoticeTextCard("データがまだありません。端末のセンサーやHealth Connectから同期されると更新されます。", dark)
                }
            }
            item {
                Text(
                    text = "${metric.shortTitle}について",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryInk,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            }
            item {
                val cardShape = RoundedCornerShape(22.dp)
                Text(
                    text = metric.aboutText,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    color = primaryInk.copy(alpha = 0.88f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(HealthPalette.cardBackground(dark), cardShape)
                        .border(0.8.dp, HealthPalette.softRim(dark), cardShape)
                        .padding(16.dp),
                )
            }
        }
    }
}

/** 指標別ハイライト一覧画面。 */
@Composable
private fun HealthMetricHighlightsScreen(
    metric: HealthMetric,
    allRecords: List<RunRecord>,
    today: LocalDate,
    dark: Boolean,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onOpenAllHighlights: () -> Unit,
) {
    val primaryInk = HealthPalette.primaryInk(dark)
    val highlights = remember(allRecords, metric, today) {
        HealthAnalytics.buildHighlights(allRecords, metric, today)
    }
    Column(Modifier.fillMaxSize()) {
        HealthTopBar(title = "${metric.shortTitle}のハイライト", dark = dark, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            highlights.weekly?.let { weekly ->
                item {
                    Text(
                        text = "毎週のハイライト",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryInk,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                item { HealthWeeklyAverageCard(weekly, dark) }
            }
            highlights.monthly?.let { monthly ->
                item {
                    Text(
                        text = "毎月のハイライト",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryInk,
                        modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                    )
                }
                item { HealthComparisonHighlightCard(monthly, dark) }
            }
            highlights.yearly?.let { yearly ->
                item {
                    Text(
                        text = "毎年のハイライト",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryInk,
                        modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                    )
                }
                item { HealthComparisonHighlightCard(yearly, dark) }
            }
            if (!highlights.hasAny) {
                item {
                    HealthNoticeTextCard("比較できる履歴がまだありません。数日分の記録がたまると表示されます。", dark)
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                HealthListRowCard(
                    title = "すべてのハイライトを表示",
                    trailingText = null,
                    dark = dark,
                    onClick = onOpenAllHighlights,
                )
            }
        }
    }
}

/** すべてのハイライト画面。 */
@Composable
private fun HealthAllHighlightsScreen(
    dark: Boolean,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onOpenMetricHighlights: (HealthMetric) -> Unit,
) {
    val primaryInk = HealthPalette.primaryInk(dark)
    val cardShape = RoundedCornerShape(22.dp)
    Column(Modifier.fillMaxSize()) {
        HealthTopBar(title = "すべてのハイライト", dark = dark, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(HealthPalette.cardBackground(dark), CircleShape)
                            .border(0.8.dp, HealthPalette.softRim(dark), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        HealthClipboardIcon(tint = HealthPalette.linkBlue(dark), modifier = Modifier.size(34.dp))
                    }
                    Text(
                        text = "ヘルスケアのハイライト",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryInk,
                    )
                }
            }
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 4.dp),
                    ) {
                        HealthFlameIcon(modifier = Modifier.size(20.dp))
                        Text(
                            text = "アクティビティ",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = primaryInk,
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(HealthPalette.cardBackground(dark), cardShape)
                            .border(0.8.dp, HealthPalette.softRim(dark), cardShape),
                    ) {
                        HealthMetric.entries.forEachIndexed { index, metric ->
                            HealthGroupedRow(
                                title = metric.title,
                                dark = dark,
                                onClick = { onOpenMetricHighlights(metric) },
                            )
                            if (index < HealthMetric.entries.lastIndex) {
                                HorizontalDivider(
                                    color = HealthPalette.hairline(dark),
                                    modifier = Modifier.padding(start = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 既存の日本縦断マップ画面をそのままサブページとして組み込む。 */
@Composable
private fun HealthJapanMapScreen(
    regions: List<RunMapRegion>,
    mapFailed: Boolean,
    journey: RunJourney,
    dark: Boolean,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onMoveJourney: (Int) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        HealthTopBar(title = "日本縦断マップ", dark = dark, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                when {
                    regions.isNotEmpty() -> RunMapPanel(regions, journey, onMoveJourney)
                    mapFailed -> HealthActionNoticeCard(
                        title = "地図データを読み込めませんでした",
                        actionLabel = "再読み込み",
                        dark = dark,
                        onAction = onRetry,
                    )
                    else -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator(color = HealthPalette.activityCoral) }
                }
            }
        }
    }
}

@Composable
private fun HealthMetricSummaryCard(
    metric: HealthMetric,
    valueText: String,
    unit: String,
    goalText: String?,
    weekValues: List<Double>,
    dark: Boolean,
    onClick: () -> Unit,
) {
    val cardShape = RoundedCornerShape(22.dp)
    val primaryInk = HealthPalette.primaryInk(dark)
    val secondaryInk = HealthPalette.secondaryInk(dark)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidSoftGlassClickable(cardShape, dark, onClick)
            .background(HealthPalette.cardBackground(dark), cardShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                HealthFlameIcon(modifier = Modifier.size(14.dp))
                Text(
                    text = metric.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = HealthPalette.activityCoral,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (goalText != null) {
                    Text(
                        text = goalText,
                        style = HealthPalette.tabularStyle,
                        fontSize = 12.sp,
                        color = secondaryInk,
                    )
                }
                HealthChevronGlyph(direction = 1, color = secondaryInk, modifier = Modifier.size(13.dp))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = valueText,
                    style = HealthPalette.tabularStyle,
                    fontSize = 30.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.6).sp,
                    color = primaryInk,
                )
                Text(
                    text = unit,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = secondaryInk,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            HealthMiniWeekBars(
                values = weekValues,
                dark = dark,
                modifier = Modifier
                    .width(96.dp)
                    .height(28.dp),
            )
        }
    }
}

@Composable
private fun HealthListRowCard(
    title: String,
    trailingText: String?,
    dark: Boolean,
    onClick: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
) {
    val cardShape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidSoftGlassClickable(cardShape, dark, onClick)
            .background(HealthPalette.cardBackground(dark), cardShape),
    ) {
        HealthGroupedRow(
            title = title,
            trailingText = trailingText,
            dark = dark,
            onClick = onClick,
            leading = leading,
        )
    }
}

@Composable
private fun HealthGroupedRow(
    title: String,
    dark: Boolean,
    onClick: () -> Unit,
    trailingText: String? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val primaryInk = HealthPalette.primaryInk(dark)
    val secondaryInk = HealthPalette.secondaryInk(dark)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leading != null) leading()
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = primaryInk,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailingText != null) {
            Text(
                text = trailingText,
                style = HealthPalette.tabularStyle,
                fontSize = 14.sp,
                color = secondaryInk,
                maxLines = 1,
            )
        }
        HealthChevronGlyph(direction = 1, color = secondaryInk, modifier = Modifier.size(13.dp))
    }
}

@Composable
private fun HealthNoticeTextCard(message: String, dark: Boolean) {
    val cardShape = RoundedCornerShape(20.dp)
    Text(
        text = message,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = HealthPalette.secondaryInk(dark),
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(HealthPalette.cardBackground(dark), cardShape)
            .border(0.8.dp, HealthPalette.softRim(dark), cardShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun HealthActionNoticeCard(
    title: String,
    actionLabel: String,
    dark: Boolean,
    onAction: () -> Unit,
) {
    val cardShape = RoundedCornerShape(20.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(HealthPalette.cardBackground(dark), cardShape)
            .border(0.8.dp, HealthPalette.softRim(dark), cardShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            color = HealthPalette.primaryInk(dark),
            modifier = Modifier.weight(1f),
        )
        GlisseButton(
            onClick = onAction,
            dark = dark,
            variant = GlisseButtonVariant.Glass,
            controlSize = GlisseControlSize.Sm,
            tint = if (dark) Color(0xFF64B5FF) else HealthPalette.linkBlueLight,
        ) {
            Text(
                text = actionLabel,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** アプリ設定画面と共有する目標・歩幅・体重の設定ダイアログ。 */
@Composable
internal fun HealthGoalsDialog(
    initialGoal: Long,
    initialStride: Double,
    initialWeight: Double,
    onDismiss: () -> Unit,
    onSave: (Long, Double, Double) -> Unit,
) {
    var goalText by remember { mutableStateOf(initialGoal.toString()) }
    var strideText by remember { mutableStateOf(initialStride.toInt().toString()) }
    var weightText by remember { mutableStateOf(initialWeight.toInt().toString()) }
    val validGoal = goalText.toLongOrNull()?.takeIf { it in 1_000L..100_000L }
    val validStride = strideText.toDoubleOrNull()?.takeIf { it in 20.0..200.0 }
    val validWeight = weightText.toDoubleOrNull()?.takeIf { it in 20.0..300.0 }
    val canSave = validGoal != null && validStride != null && validWeight != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("目標・体格設定") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = goalText,
                    onValueChange = { goalText = it },
                    label = { Text("1日の歩数目標（歩）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = strideText,
                    onValueChange = { strideText = it },
                    label = { Text("歩幅（cm）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = weightText,
                    onValueChange = { weightText = it },
                    label = { Text("体重（kg）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = { onSave(validGoal!!, validStride!!, validWeight!!) },
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("キャンセル") }
        },
    )
}

@Composable
internal fun HealthChevronGlyph(direction: Int, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            if (direction < 0) {
                moveTo(w * 0.65f, h * 0.16f)
                lineTo(w * 0.30f, h * 0.50f)
                lineTo(w * 0.65f, h * 0.84f)
            } else {
                moveTo(w * 0.35f, h * 0.18f)
                lineTo(w * 0.70f, h * 0.50f)
                lineTo(w * 0.35f, h * 0.82f)
            }
        }
        drawPath(path, color, style = Stroke(width = w * 0.15f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
