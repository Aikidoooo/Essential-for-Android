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
            val nowText = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM月dd日 HH:mm:ss"))
            val bitmap2x2 = renderActivityRings2x2Bitmap(
                steps = record.steps,
                stepGoal = goal,
                distanceMeters = distMeters,
                distanceGoalMeters = distGoalM.toDouble(),
                calories = record.calories,
                calorieGoal = kcalGoal.toDouble(),
                updatedAtText = nowText,
                isDark = isDark,
            )
            val views = RemoteViews(appContext.packageName, layoutRes).apply {
                setImageViewBitmap(R.id.widget_health_2x2_image, bitmap2x2)
                setOnClickPendingIntent(R.id.widget_health_root, pendingIntent)
            }
            for (id in widgetIds) {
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
     * 3 重アクティビティリング型 2×2 ウィジェットを正方形 Bitmap（720×720）で描画する。
     * ランチャーが縦長の枠を割り当てても、ImageView 側の fitCenter により常に正方形のカードが中央へ表示される。
     * 参考デザイン: 左上に 3 重リング＋歩行者アイコン、右に色付き凡例、下に「現在値/目標」3 行、最下部に更新日時。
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
    ): Bitmap {
        val designSize = 540f
        val outSize = 720
        val bmp = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val scale = outSize / designSize
        canvas.scale(scale, scale)

        val cardRadius = 92f
        val bgColor = if (isDark) Color.parseColor("#FF141416") else Color.parseColor("#FFFFFFFF")
        val borderColor = if (isDark) Color.argb(34, 255, 255, 255) else Color.argb(22, 15, 23, 42)
        val trackColor = if (isDark) Color.parseColor("#FF3A3A3D") else Color.parseColor("#FFE3E5EA")
        val walkerColor = if (isDark) Color.parseColor("#FFFFFFFF") else Color.parseColor("#FF1F2937")
        val updateColor = if (isDark) Color.argb(214, 235, 235, 240) else Color.argb(150, 31, 41, 55)
        val stepsColor = if (isDark) Color.parseColor("#FF6DB5FF") else Color.parseColor("#FF2F7CF6")
        val distColor = if (isDark) Color.parseColor("#FFCF84FF") else Color.parseColor("#FFA855F7")
        val kcalColor = if (isDark) Color.parseColor("#FFF0675E") else Color.parseColor("#FFE5484D")

        // カード背景と極細リム（正方形いっぱい）
        val rect = RectF(0f, 0f, designSize, designSize)
        canvas.drawRoundRect(rect, cardRadius, cardRadius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor })
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
            color = borderColor
        }
        canvas.drawRoundRect(RectF(1.2f, 1.2f, designSize - 1.2f, designSize - 1.2f), cardRadius, cardRadius, borderPaint)

        // 左上: 3 重リング（太めの灰色トラック＋進捗の色弧）
        val rcx = 150f
        val rcy = 150f
        val ringStroke = 20f
        val ringSpecs = listOf(
            Triple(91f, (steps.toFloat() / stepGoal.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f), stepsColor),
            Triple(66f, (distanceMeters.toFloat() / distanceGoalMeters.coerceAtLeast(1.0).toFloat()).coerceIn(0f, 1f), distColor),
            Triple(41f, (calories.toFloat() / calorieGoal.coerceAtLeast(1.0).toFloat()).coerceIn(0f, 1f), kcalColor),
        )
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

        // リング中央の歩行者アイコン（白・太めのストローク）
        val walkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = walkerColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(rcx + 5f, rcy - 21f, 6.6f, walkerPaint)
        walkerPaint.style = Paint.Style.STROKE
        walkerPaint.strokeWidth = 6.8f
        walkerPaint.strokeCap = Paint.Cap.ROUND
        walkerPaint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(
            Path().apply {
                moveTo(rcx + 2f, rcy - 10f)
                lineTo(rcx - 4f, rcy + 7f)
                lineTo(rcx + 8f, rcy + 16f)
                lineTo(rcx + 11f, rcy + 29f)
            },
            walkerPaint,
        )
        canvas.drawPath(
            Path().apply {
                moveTo(rcx - 4f, rcy + 7f)
                lineTo(rcx - 14f, rcy + 27f)
            },
            walkerPaint,
        )
        canvas.drawPath(
            Path().apply {
                moveTo(rcx - 14f, rcy - 1f)
                lineTo(rcx + 2f, rcy - 9f)
                lineTo(rcx + 14f, rcy + 2f)
            },
            walkerPaint,
        )

        // 右上: 凡例（ドットとラベルを同色で表示。リログアイコンは配置しない）
        val regularFace = Typeface.create("sans-serif", Typeface.NORMAL)
        val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 24f
            typeface = regularFace
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val legends = listOf("歩数" to stepsColor, "距離" to distColor, "カロリー" to kcalColor)
        legends.forEachIndexed { idx, (label, color) ->
            val centerY = 73f + idx * 32f
            dotPaint.color = color
            canvas.drawCircle(302f, centerY, 10f, dotPaint)
            legendPaint.color = color
            canvas.drawText(label, 329f, centerY + 8.5f, legendPaint)
        }

        // 下段: 「現在値/目標＋単位」を各項目の色で大きく 3 行表示（はみ出し時は自動縮小）
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = regularFace
        }
        val maxValueWidth = designSize - 45f - 28f
        val valueLines = listOf(
            "${steps.coerceAtLeast(0L)}/${stepGoal.coerceAtLeast(1L)} 歩" to stepsColor,
            "${distanceMeters.roundToInt().coerceAtLeast(0)}/${distanceGoalMeters.roundToInt()}m" to distColor,
            "${calories.roundToInt().coerceAtLeast(0)}/${calorieGoal.roundToInt()}kcal" to kcalColor,
        )
        val valueBaselines = floatArrayOf(321f, 375f, 430f)
        valueLines.forEachIndexed { idx, (text, color) ->
            valuePaint.color = color
            valuePaint.textSize = 47f
            while (valuePaint.measureText(text) > maxValueWidth && valuePaint.textSize > 26f) {
                valuePaint.textSize -= 1f
            }
            canvas.drawText(text, 45f, valueBaselines[idx], valuePaint)
        }

        // 最下部: 更新日時（秒まで表示）
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 25f
            typeface = regularFace
            color = updateColor
            fontFeatureSettings = "tnum"
        }
        canvas.drawText("更新 $updatedAtText", 45f, 491f, timePaint)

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
