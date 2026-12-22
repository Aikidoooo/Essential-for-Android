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
import android.graphics.RectF
import android.widget.RemoteViews
import jp.essential.app.MainActivity
import jp.essential.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate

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
        HealthStepWidgetUpdater.triggerImmediateSync(context)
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
                val prefectures = runCatching { loadRunMap(appContext).map { it.prefecture } }
                    .getOrDefault(emptyList())
                // バックグラウンド読み取り権限が未許可・非対応でも例外を起こさずローカル最新値を描画する。
                HealthConnectSyncManager.syncIfPermitted(appContext, store, prefectures)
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
    private const val SYNC_JOB_ID = 4208
    private const val SYNC_INTERVAL_MILLIS = 30L * 60L * 1000L // OS 標準の最小省電力周期（30分）
    private const val SYNC_FLEX_MILLIS = 10L * 60L * 1000L     // 10分の柔軟枠で OS バッチ実行へ合流させる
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
        val existing = scheduler.allPendingJobs.any { it.id == SYNC_JOB_ID }
        if (existing) return
        val info = JobInfo.Builder(
            SYNC_JOB_ID,
            ComponentName(appContext, HealthWidgetSyncJobService::class.java),
        )
            .setPeriodic(SYNC_INTERVAL_MILLIS, SYNC_FLEX_MILLIS)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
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

        val ringBitmap = renderProgressRingBitmap(ratio, isDark)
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

        val views = RemoteViews(appContext.packageName, layoutRes).apply {
            setTextViewText(R.id.widget_health_steps, stepsText)
            setTextViewText(R.id.widget_health_percent, "$percent%")
            setImageViewBitmap(R.id.widget_health_ring, ringBitmap)
            setProgressBar(R.id.widget_health_progress, 100, progressInt, false)
            if (size == HealthWidgetSize.Size4x2) {
                setTextViewText(R.id.widget_health_minutes, minutesText)
            }
            setTextViewText(R.id.widget_health_kcal, kcalText)
            setTextViewText(R.id.widget_health_distance, distValue)
            setTextViewText(R.id.widget_health_distance_unit, distUnit)
            setOnClickPendingIntent(R.id.widget_health_root, pendingIntent)
        }
        for (id in widgetIds) {
            manager.updateAppWidget(id, views)
        }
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
