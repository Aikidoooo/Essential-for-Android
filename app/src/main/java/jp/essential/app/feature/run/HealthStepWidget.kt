package jp.essential.app.feature.run

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.widget.RemoteViews
import jp.essential.app.MainActivity
import jp.essential.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * 標準「Health 歩数」ウィジェットの外観モード。
 * - `System`: 端末のライト/ダーク設定に追従
 * - `Light`: ライト固定
 * - `Dark`: ダーク固定
 */
internal enum class HealthWidgetThemeMode(val id: String, val label: String) {
    System("system", "自動"),
    Light("light", "ライト"),
    Dark("dark", "ダーク");

    companion object {
        fun fromId(id: String?): HealthWidgetThemeMode =
            entries.firstOrNull { it.id == id } ?: System
    }
}

/** Health 歩数ウィジェットのサイズ種別。 */
internal enum class HealthWidgetSize {
    Size4x2,
    Size2x2,
}

/**
 * すべての Health 歩数ウィジェット（4×2 / 2×2 × 自動 / ライト固定 / ダーク固定）で共有する基底プロバイダー。
 * - 常駐サービス・常時センサー・GPS・WakeLock は一切使用しない
 * - いずれか 1 個以上がホームに配置されている間だけ、OS バッチ実行の省電力 JobScheduler で同期する
 * - すべてのウィジェットが削除された時点で定期ジョブを即時解除する（未配置時は電力消費 0）
 */
abstract class BaseHealthStepWidgetProvider : AppWidgetProvider() {

    /** このプロバイダーが強制する外観モード。`null` の場合は設定・システム追従。 */
    internal abstract val fixedThemeMode: HealthWidgetThemeMode?

    /** このプロバイダーのウィジェットサイズ。 */
    internal abstract val widgetSize: HealthWidgetSize

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        HealthStepWidgetUpdater.scheduleLowPowerSync(context)
        HealthStepWidgetUpdater.triggerImmediateSync(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        val mode = fixedThemeMode ?: HealthStepWidgetUpdater.readThemeMode(context)
        HealthStepWidgetUpdater.renderAll(context, appWidgetManager, appWidgetIds, mode, widgetSize)
        HealthStepWidgetUpdater.scheduleLowPowerSync(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val mode = fixedThemeMode ?: HealthStepWidgetUpdater.readThemeMode(context)
        HealthStepWidgetUpdater.renderAll(context, appWidgetManager, intArrayOf(appWidgetId), mode, widgetSize)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        if (!HealthStepWidgetUpdater.hasActiveWidgets(context)) {
            HealthStepWidgetUpdater.cancelLowPowerSync(context)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
            -> {
                if (HealthStepWidgetUpdater.hasActiveWidgets(context)) {
                    HealthStepWidgetUpdater.updateAllIfPresent(context)
                    HealthStepWidgetUpdater.scheduleLowPowerSync(context)
                } else {
                    HealthStepWidgetUpdater.cancelLowPowerSync(context)
                }
            }
            HealthStepWidgetUpdater.ACTION_REFRESH -> {
                if (HealthStepWidgetUpdater.hasActiveWidgets(context)) {
                    HealthStepWidgetUpdater.updateAllIfPresent(context)
                    HealthStepWidgetUpdater.triggerImmediateSync(context)
                }
            }
        }
    }
}

/** 設定（自動 / ライト / ダーク）に従って表示する標準 4×2「Health 歩数」ウィジェット。 */
class HealthStepWidgetProvider : BaseHealthStepWidgetProvider() {
    override val fixedThemeMode: HealthWidgetThemeMode? = null
    override val widgetSize: HealthWidgetSize = HealthWidgetSize.Size4x2
}

/** ライトモード固定の 4×2「Health 歩数（ライト）」ウィジェット。 */
class HealthStepLightWidgetProvider : BaseHealthStepWidgetProvider() {
    override val fixedThemeMode: HealthWidgetThemeMode = HealthWidgetThemeMode.Light
    override val widgetSize: HealthWidgetSize = HealthWidgetSize.Size4x2
}

/** ダークモード固定の 4×2「Health 歩数（ダーク）」ウィジェット。 */
class HealthStepDarkWidgetProvider : BaseHealthStepWidgetProvider() {
    override val fixedThemeMode: HealthWidgetThemeMode = HealthWidgetThemeMode.Dark
    override val widgetSize: HealthWidgetSize = HealthWidgetSize.Size4x2
}

/** 設定（自動 / ライト / ダーク）に従って表示する 2×2「Health 歩数 2×2」ウィジェット。 */
class HealthStepSmallWidgetProvider : BaseHealthStepWidgetProvider() {
    override val fixedThemeMode: HealthWidgetThemeMode? = null
    override val widgetSize: HealthWidgetSize = HealthWidgetSize.Size2x2
}

/** ライトモード固定の 2×2「Health 歩数 2×2（ライト）」ウィジェット。 */
class HealthStepSmallLightWidgetProvider : BaseHealthStepWidgetProvider() {
    override val fixedThemeMode: HealthWidgetThemeMode = HealthWidgetThemeMode.Light
    override val widgetSize: HealthWidgetSize = HealthWidgetSize.Size2x2
}

/** ダークモード固定の 2×2「Health 歩数 2×2（ダーク）」ウィジェット。 */
class HealthStepSmallDarkWidgetProvider : BaseHealthStepWidgetProvider() {
    override val fixedThemeMode: HealthWidgetThemeMode = HealthWidgetThemeMode.Dark
    override val widgetSize: HealthWidgetSize = HealthWidgetSize.Size2x2
}

/**
 * ウィジェット配置中のみ OS が省電力バッチで起動する周期同期ジョブ。
 * ネットワーク通信・常時センサーを使わず、Health Connect 公式重複排除集計値とローカル記録のみを同期する。
 */
class HealthWidgetSyncJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val appContext = applicationContext
        if (!HealthStepWidgetUpdater.hasActiveWidgets(appContext)) {
            HealthStepWidgetUpdater.cancelLowPowerSync(appContext)
            return false
        }
        runningJob?.cancel()
        runningJob = serviceScope.launch {
            try {
                val store = RunStore(appContext)
                // 当日1日分だけの超軽量 Health Connect 同期を実行（地図読込・365日走査・時間別クエリなし）。
                HealthConnectSyncManager.syncTodayForWidgetIfPermitted(appContext, store)
                HealthStepWidgetUpdater.updateAllIfPresent(appContext)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runningJob?.cancel()
        runningJob = null
        return false
    }
}

/**
 * Health 歩数ウィジェットの描画・外観モード保存・省電力ジョブ管理・アプリ連動更新を担うヘルパー。
 */
internal object HealthStepWidgetUpdater {
    const val ACTION_REFRESH = "jp.essential.app.ACTION_HEALTH_WIDGET_REFRESH"
    private const val SYNC_JOB_ID = 4208
    private const val SYNC_INTERVAL_MILLIS = 60L * 60L * 1000L // 超低電力の 60 分周期（バッテリー低下時は OS が自動延期）
    private const val SYNC_FLEX_MILLIS = 20L * 60L * 1000L     // 20 分の柔軟枠で OS バッチ実行へ合流させる
    private const val ONE_SHOT_JOB_ID = 4209
    private const val PREFS_NAME = "run_records"
    private const val KEY_THEME_MODE = "health_widget_theme_mode"

    private data class ProviderSpec(
        val cls: Class<out BaseHealthStepWidgetProvider>,
        val fixedMode: HealthWidgetThemeMode?,
        val size: HealthWidgetSize,
    )

    private val providerSpecs = listOf(
        ProviderSpec(HealthStepWidgetProvider::class.java, null, HealthWidgetSize.Size4x2),
        ProviderSpec(HealthStepLightWidgetProvider::class.java, HealthWidgetThemeMode.Light, HealthWidgetSize.Size4x2),
        ProviderSpec(HealthStepDarkWidgetProvider::class.java, HealthWidgetThemeMode.Dark, HealthWidgetSize.Size4x2),
        ProviderSpec(HealthStepSmallWidgetProvider::class.java, null, HealthWidgetSize.Size2x2),
        ProviderSpec(HealthStepSmallLightWidgetProvider::class.java, HealthWidgetThemeMode.Light, HealthWidgetSize.Size2x2),
        ProviderSpec(HealthStepSmallDarkWidgetProvider::class.java, HealthWidgetThemeMode.Dark, HealthWidgetSize.Size2x2),
    )

    /** サイズとダーク表示判定から描画レイアウト ID を返す。 */
    internal fun resolveLayoutRes(size: HealthWidgetSize, isDark: Boolean): Int = when (size) {
        HealthWidgetSize.Size4x2 ->
            if (isDark) R.layout.widget_health_steps_dark else R.layout.widget_health_steps_light
        HealthWidgetSize.Size2x2 ->
            if (isDark) R.layout.widget_health_steps_2x2_dark else R.layout.widget_health_steps_2x2_light
    }

    /** 標準ウィジェットの外観モード設定を読み込む（未設定時は自動）。 */
    fun readThemeMode(context: Context): HealthWidgetThemeMode {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return HealthWidgetThemeMode.fromId(prefs.getString(KEY_THEME_MODE, null))
    }

    /** 標準ウィジェットの外観モード設定を保存し、配置中の全ウィジェットを即時更新する。 */
    fun saveThemeMode(context: Context, mode: HealthWidgetThemeMode) {
        val appContext = context.applicationContext
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, mode.id)
            .apply()
        updateAllIfPresent(appContext)
    }

    /** 外観モードと端末のナイトモードから実際のダーク表示判定を返す。 */
    fun resolveIsDark(context: Context, mode: HealthWidgetThemeMode): Boolean = when (mode) {
        HealthWidgetThemeMode.Light -> false
        HealthWidgetThemeMode.Dark -> true
        HealthWidgetThemeMode.System ->
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }

    /** ホーム画面に 1 つ以上 Health 歩数系ウィジェットが配置されているか判定する。 */
    fun hasActiveWidgets(context: Context): Boolean {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return false
        return providerSpecs.any { spec ->
            manager.getAppWidgetIds(ComponentName(appContext, spec.cls)).isNotEmpty()
        }
    }

    /** 配置中のウィジェットがある場合のみ、OS の省電力定期同期ジョブを予約する（重複予約回避）。 */
    fun scheduleLowPowerSync(context: Context) {
        val appContext = context.applicationContext
        if (!hasActiveWidgets(appContext)) {
            cancelLowPowerSync(appContext)
            return
        }
        val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val existing = scheduler.allPendingJobs.firstOrNull { it.id == SYNC_JOB_ID }
        if (existing != null && existing.intervalMillis == SYNC_INTERVAL_MILLIS) return
        val info = JobInfo.Builder(
            SYNC_JOB_ID,
            ComponentName(appContext, HealthWidgetSyncJobService::class.java),
        )
            .setPeriodic(SYNC_INTERVAL_MILLIS, SYNC_FLEX_MILLIS)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
            .setRequiresBatteryNotLow(true)
            .setPersisted(true)
            .build()
        runCatching { scheduler.schedule(info) }
    }

    /** 配置直後に 1 回だけ軽量な同期ジョブを予約し、即座に最新データを反映する。 */
    fun triggerImmediateSync(context: Context) {
        val appContext = context.applicationContext
        if (!hasActiveWidgets(appContext)) return
        val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val info = JobInfo.Builder(
            ONE_SHOT_JOB_ID,
            ComponentName(appContext, HealthWidgetSyncJobService::class.java),
        )
            .setMinimumLatency(0L)
            .setOverrideDeadline(15_000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
            .build()
        runCatching { scheduler.schedule(info) }
    }

    /** 定期・即時同期ジョブをすべて解除する（全ウィジェット削除時の電力消費ゼロ化）。 */
    fun cancelLowPowerSync(context: Context) {
        val scheduler = context.applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return
        runCatching { scheduler.cancel(SYNC_JOB_ID) }
        runCatching { scheduler.cancel(ONE_SHOT_JOB_ID) }
    }

    /** 配置中のすべての Health 歩数系ウィジェットがあれば最新ローカル記録で即時再描画する。 */
    fun updateAllIfPresent(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return
        val defaultMode = readThemeMode(appContext)
        for (spec in providerSpecs) {
            val ids = manager.getAppWidgetIds(ComponentName(appContext, spec.cls))
            if (ids.isNotEmpty()) {
                renderAll(appContext, manager, ids, spec.fixedMode ?: defaultMode, spec.size)
            }
        }
    }

    /** 指定 ID 群のウィジェットへ指定サイズ・外観モードの `RemoteViews` を反映する。 */
    fun renderAll(
        context: Context,
        manager: AppWidgetManager,
        widgetIds: IntArray,
        themeMode: HealthWidgetThemeMode = readThemeMode(context),
        size: HealthWidgetSize = HealthWidgetSize.Size4x2,
    ) {
        if (widgetIds.isEmpty()) return
        val appContext = context.applicationContext
        val store = RunStore(appContext)
        val today = LocalDate.now().toString()
        val record = store.read(today)
        val goal = store.dailyStepGoal.coerceAtLeast(1L)
        val isDark = resolveIsDark(appContext, themeMode)
        val layoutRes = resolveLayoutRes(size, isDark)

        val stepsText = HealthMetric.Steps.formatValue(record.steps.toDouble())
        val ratio = (record.steps.toFloat() / goal.toFloat()).coerceIn(0f, 1f)
        val percent = ((record.steps.toDouble() / goal.toDouble()) * 100.0).toInt().coerceIn(0, 999)
        val progressInt = (ratio * 100f).toInt().coerceIn(0, 100)
        val minutesText = HealthMetric.Steps.formatValue((record.activeMillis / 60_000L).coerceAtLeast(0L).toDouble())
        val kcalText = HealthMetric.ActiveEnergy.formatValue(record.calories)
        val distMeters = record.distanceMeters.coerceAtLeast(0.0)
        val (distValue, distUnit) = if (distMeters >= 1_000.0) {
            HealthMetric.Distance.formatValue(distMeters / 1_000.0) to "km"
        } else {
            HealthMetric.Steps.formatValue(distMeters) to "m"
        }

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_FEATURE, "run")
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            SYNC_JOB_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        if (size == HealthWidgetSize.Size2x2) {
            val distGoalM = ((goal * 0.75).roundToInt()).coerceAtLeast(1000)
            val kcalGoal = ((goal * 0.04).roundToInt()).coerceAtLeast(100)
            val nowText = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
            for (id in widgetIds) {
                val (renderW, renderH) = resolve2x2RenderSize(manager, id)
                val bitmap2x2 = renderActivityRings2x2Bitmap(
                    steps = record.steps,
                    stepGoal = goal,
                    distanceMeters = distMeters,
                    distanceGoalMeters = distGoalM.toDouble(),
                    calories = record.calories,
                    calorieGoal = kcalGoal.toDouble(),
                    updatedAtText = nowText,
                    isDark = isDark,
                    overrideWidthPx = renderW,
                    overrideHeightPx = renderH,
                )
                val views = RemoteViews(appContext.packageName, layoutRes).apply {
                    setImageViewBitmap(R.id.widget_health_2x2_image, bitmap2x2)
                    setOnClickPendingIntent(R.id.widget_health_root, pendingIntent)
                }
                manager.updateAppWidget(id, views)
            }
        } else {
            val ringBitmap = renderProgressRingBitmap(ratio, isDark)
            val views = RemoteViews(appContext.packageName, layoutRes).apply {
                setTextViewText(R.id.widget_health_steps, stepsText)
                setTextViewText(R.id.widget_health_percent, "$percent%")
                setImageViewBitmap(R.id.widget_health_ring, ringBitmap)
                setProgressBar(R.id.widget_health_progress, 100, progressInt, false)
                setTextViewText(R.id.widget_health_minutes, minutesText)
                setTextViewText(R.id.widget_health_kcal, kcalText)
                setTextViewText(R.id.widget_health_distance, distValue)
                setTextViewText(R.id.widget_health_distance_unit, distUnit)
                setOnClickPendingIntent(R.id.widget_health_root, pendingIntent)
            }
            for (id in widgetIds) {
                manager.updateAppWidget(id, views)
            }
        }
    }

    /**
     * HyperOS 4 等の縦長 2×2 セルでも 3 重リングが楕円に歪まないよう、
     * ランチャーが割り当てた実アスペクト比に一致する Bitmap 解像度を算出する。
     */
    private fun resolve2x2RenderSize(
        manager: AppWidgetManager,
        widgetId: Int,
    ): Pair<Int, Int> {
        val options = runCatching { manager.getAppWidgetOptions(widgetId) }.getOrNull()
            ?: return 540 to 540
        var widthDp = 0f
        var heightDp = 0f
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            val sizes = options.getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            val primary = sizes?.firstOrNull()
            if (primary != null && primary.width > 10f && primary.height > 10f) {
                widthDp = primary.width
                heightDp = primary.height
            }
        }
        if (widthDp <= 10f || heightDp <= 10f) {
            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).toFloat()
            val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).toFloat()
            if (minW > 10f && maxH > 10f) {
                widthDp = minW
                heightDp = maxH
            }
        }
        if (widthDp <= 10f || heightDp <= 10f) return 540 to 540
        val ratio = (widthDp / heightDp).coerceIn(0.65f, 1.50f)
        val w = 540
        val h = (w / ratio).roundToInt().coerceIn(360, 820)
        return w to h
    }

    /**
     * 3 重アクティビティリング型 2×2 ウィジェットを高精細 Bitmap で描画する。
     * 外側リング: 歩数（青）/ 中間リング: 距離（紫）/ 内側リング: カロリー（赤）。
     * 実セルのアスペクト比に合わせてカード外形を描き、内部リング・文字は等比（真円・正比率）で配置する。
     */
    internal fun renderActivityRings2x2Bitmap(
        steps: Long,
        stepGoal: Long,
        distanceMeters: Double,
        distanceGoalMeters: Double,
        calories: Double,
        calorieGoal: Double,
        updatedAtText: String,
        isDark: Boolean,
        overrideWidthPx: Int = 540,
        overrideHeightPx: Int = 540,
    ): Bitmap {
        val w = overrideWidthPx.coerceAtLeast(360)
        val h = overrideHeightPx.coerceAtLeast(360)
        val sz = 540
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val unitScale = minOf(w, h).toFloat() / sz.toFloat()
        val cardRadius = 92f * unitScale
        val pad = 48f
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val bgColor = if (isDark) Color.parseColor("#FF141517") else Color.parseColor("#FFFFFFFF")
        val borderColor = if (isDark) Color.argb(34, 255, 255, 255) else Color.argb(22, 15, 23, 42)
        val trackColor = if (isDark) Color.parseColor("#FF2E3136") else Color.parseColor("#FFECEEF2")
        val walkerColor = if (isDark) Color.parseColor("#FFF4F5F7") else Color.parseColor("#FF1F2937")
        val labelColor = if (isDark) Color.argb(215, 244, 245, 247) else Color.argb(210, 31, 41, 55)
        val secondaryColor = if (isDark) Color.argb(142, 244, 245, 247) else Color.argb(138, 31, 41, 55)
        val mutedColor = if (isDark) Color.argb(118, 244, 245, 247) else Color.argb(118, 31, 41, 55)

        val stepsColor = if (isDark) Color.parseColor("#FF68B2FF") else Color.parseColor("#FF2563EB")
        val distColor = if (isDark) Color.parseColor("#FFD18CFF") else Color.parseColor("#FF9333EA")
        val kcalColor = if (isDark) Color.parseColor("#FFEB6859") else Color.parseColor("#FFDC2626")

        // カード背景と極細リム（実セルの縦横比いっぱいに描画）
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        canvas.drawRoundRect(rect, cardRadius, cardRadius, bgPaint)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * unitScale
            color = borderColor
        }
        canvas.drawRoundRect(RectF(1.2f, 1.2f, w - 1.2f, h - 1.2f), cardRadius, cardRadius, borderPaint)

        // 内部コンテンツ（540×540 設計）を等比スケール＆中央配置してリングの真円と文字比率を維持
        val contentSide = sz * unitScale
        canvas.save()
        canvas.translate((w - contentSide) / 2f, (h - contentSide) / 2f)
        canvas.scale(unitScale, unitScale)

        // 左上: 3 重アクティビティリング（リング間に明確な隙間を持たせ軽やかに描画）
        val rcx = 156f
        val rcy = 158f
        val ringSpecs = listOf(
            Triple(96f, (steps.toFloat() / stepGoal.coerceAtLeast(1L)).coerceIn(0f, 1f), stepsColor),
            Triple(72f, (distanceMeters.toFloat() / distanceGoalMeters.coerceAtLeast(1.0).toFloat()).coerceIn(0f, 1f), distColor),
            Triple(48f, (calories.toFloat() / calorieGoal.coerceAtLeast(1.0).toFloat()).coerceIn(0f, 1f), kcalColor),
        )
        val ringStroke = 16.5f
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ringStroke
            strokeCap = Paint.Cap.ROUND
        }
        for ((radius, ratio, color) in ringSpecs) {
            val arcRect = RectF(rcx - radius, rcy - radius, rcx + radius, rcy + radius)
            ringPaint.color = trackColor
            canvas.drawArc(arcRect, 0f, 360f, false, ringPaint)
            if (ratio > 0.004f) {
                ringPaint.color = color
                canvas.drawArc(arcRect, -90f, ratio * 360f, false, ringPaint)
            }
        }

        // 中央の歩行者アイコン（ミニマルな幾何ストローク）
        val wPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = walkerColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(rcx + 4.5f, rcy - 19f, 5.4f, wPaint)
        wPaint.style = Paint.Style.STROKE
        wPaint.strokeWidth = 5.4f
        wPaint.strokeCap = Paint.Cap.ROUND
        wPaint.strokeJoin = Paint.Join.ROUND
        val bodyPath = Path().apply {
            moveTo(rcx + 1.5f, rcy - 8.5f)
            lineTo(rcx - 3.5f, rcy + 6f)
            lineTo(rcx + 7f, rcy + 14f)
            lineTo(rcx + 9.5f, rcy + 25f)
        }
        canvas.drawPath(bodyPath, wPaint)
        val backLeg = Path().apply {
            moveTo(rcx - 3.5f, rcy + 6f)
            lineTo(rcx - 11.5f, rcy + 23.5f)
        }
        canvas.drawPath(backLeg, wPaint)
        val armPath = Path().apply {
            moveTo(rcx - 11.5f, rcy - 0.5f)
            lineTo(rcx + 1.5f, rcy - 7.5f)
            lineTo(rcx + 11.5f, rcy + 1.5f)
        }
        canvas.drawPath(armPath, wPaint)

        // 右上: 凡例（リング中心に垂直揃え、リログアイコン削除分の余白を活かす）
        val mediumFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val regularFace = Typeface.create("sans-serif", Typeface.NORMAL)
        val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 26f
            typeface = regularFace
            color = labelColor
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val legends = listOf(
            "歩数" to stepsColor,
            "距離" to distColor,
            "カロリー" to kcalColor,
        )
        val legendBaselineStart = rcy - 46f + 9f
        legends.forEachIndexed { idx, (label, col) ->
            val ly = legendBaselineStart + idx * 46f
            dotPaint.color = col
            canvas.drawCircle(318f, ly - 8.5f, 8.5f, dotPaint)
            canvas.drawText(label, 340f, ly, legendPaint)
        }

        // 下段: 主数値（大きく鮮明）＋分母・単位（控えめ）の 3 行構成
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 46f
            typeface = mediumFace
            fontFeatureSettings = "tnum"
        }
        val denomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 26f
            typeface = regularFace
            color = secondaryColor
            fontFeatureSettings = "tnum"
        }
        val distM = distanceMeters.roundToInt().coerceAtLeast(0)
        val kcalVal = calories.roundToInt().coerceAtLeast(0)
        val rows = listOf(
            Triple("$steps", " / $stepGoal 歩", stepsColor),
            Triple("$distM", " / ${distanceGoalMeters.roundToInt()} m", distColor),
            Triple("$kcalVal", " / ${calorieGoal.roundToInt()} kcal", kcalColor),
        )
        rows.forEachIndexed { idx, (valueText, denomText, col) ->
            val baseY = 324f + idx * 58f
            valuePaint.color = col
            canvas.drawText(valueText, pad, baseY, valuePaint)
            val valWidth = valuePaint.measureText(valueText)
            canvas.drawText(denomText, pad + valWidth, baseY, denomPaint)
        }

        // 最下部: 最終更新日時（秒を省き短く端正に）
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 22f
            typeface = regularFace
            color = mutedColor
            fontFeatureSettings = "tnum"
        }
        canvas.drawText("更新 $updatedAtText", pad, 492f, timePaint)
        canvas.restore()

        return bmp
    }

    /** 小型 120×120px ビットマップに目標達成リングを描画する。 */
    internal fun renderProgressRingBitmap(ratio: Float, isDark: Boolean): Bitmap {
        val sizePx = 120
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val strokeW = 15f
        val inset = strokeW * 0.5f + 2f
        val rect = RectF(inset, inset, sizePx - inset, sizePx - inset)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.ROUND
            color = if (isDark) Color.parseColor("#FF423632") else Color.parseColor("#FFE4E1DE")
        }
        val fgColor = if (isDark) Color.parseColor("#FFA7D4A0") else Color.parseColor("#FF4D9F5B")
        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.ROUND
            color = fgColor
        }
        canvas.drawArc(rect, 0f, 360f, false, trackPaint)
        val sweep = (ratio.coerceIn(0f, 1f) * 360f)
        if (sweep > 0.5f) {
            canvas.drawArc(rect, -90f, sweep, false, fgPaint)
        } else {
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fgColor }
            canvas.drawCircle(sizePx * 0.5f, inset, strokeW * 0.42f, dotPaint)
        }
        return bmp
    }
}
