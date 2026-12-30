package jp.essential.app.feature.weather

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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import jp.essential.app.MainActivity
import jp.essential.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** ホーム画面に配置できる天気ウィジェットの 5 種類。 */
internal enum class WeatherWidgetKind(
    val widthPx: Int,
    val heightPx: Int,
    val cornerRadiusPx: Float,
    val layoutRes: Int,
) {
    /** 4×4 詳細予報（現在気温・6 時間予報・5 日間レンジバー）。 */
    ForecastLarge(widthPx = 920, heightPx = 920, cornerRadiusPx = 76f, layoutRes = R.layout.widget_weather_canvas_large),

    /** 4×2 時間別予報（現在気温・6 時間予報）。 */
    HourlyMedium(widthPx = 920, heightPx = 430, cornerRadiusPx = 72f, layoutRes = R.layout.widget_weather_canvas_hourly),

    /** 4×2 週間予報（現在気温・5 日間横並び予報）。 */
    WeeklyMedium(widthPx = 920, heightPx = 430, cornerRadiusPx = 72f, layoutRes = R.layout.widget_weather_canvas_weekly),

    /** 2×2 コンパクト現在天気（都市名・大気温・天候背景・状態）。縦長枠でも常に正方形カードを中央表示するため正方形 Bitmap で描画する。 */
    Compact2x2(widthPx = 620, heightPx = 620, cornerRadiusPx = 99f, layoutRes = R.layout.widget_weather_canvas_compact),

    /** 4×1 スリムミニバー（現在気温・都市名・状態・大アイコン）。 */
    Slim4x1(widthPx = 920, heightPx = 210, cornerRadiusPx = 64f, layoutRes = R.layout.widget_weather_canvas_slim),
}

/** すべての天気ホーム画面ウィジェットで共有する基底プロバイダー。 */
abstract class BaseWeatherWidgetProvider : AppWidgetProvider() {

    internal abstract val widgetKind: WeatherWidgetKind

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WeatherWidgetUpdater.scheduleLowPowerSync(context)
        WeatherWidgetUpdater.triggerImmediateSync(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WeatherWidgetUpdater.renderAll(context, appWidgetManager, appWidgetIds, widgetKind)
        WeatherWidgetUpdater.scheduleLowPowerSync(context)
        // キャッシュが古い（約 2 時間超）場合のみバックグラウンドで最新天気を取得して反映する（位置情報センサーは不使用）。
        val repo = WeatherRepository(context)
        val cached = repo.loadCachedSnapshot(repo.loadSelectedCity())
        val isStale = cached == null ||
            (System.currentTimeMillis() - cached.fetchedAtMillis) >= 110L * 60L * 1000L
        if (isStale) {
            WeatherWidgetUpdater.triggerImmediateSync(context)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        WeatherWidgetUpdater.renderAll(context, appWidgetManager, intArrayOf(appWidgetId), widgetKind)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        if (!WeatherWidgetUpdater.hasActiveWidgets(context)) {
            WeatherWidgetUpdater.cancelLowPowerSync(context)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
            -> {
                if (WeatherWidgetUpdater.hasActiveWidgets(context)) {
                    WeatherWidgetUpdater.updateAllFromCache(context)
                    WeatherWidgetUpdater.scheduleLowPowerSync(context)
                    WeatherWidgetUpdater.triggerImmediateSync(context)
                } else {
                    WeatherWidgetUpdater.cancelLowPowerSync(context)
                }
            }
        }
    }
}

/** 4×4 詳細予報ウィジェット。 */
class WeatherForecastLargeWidgetProvider : BaseWeatherWidgetProvider() {
    override val widgetKind = WeatherWidgetKind.ForecastLarge
}

/** 4×2 時間別天気ウィジェット。 */
class WeatherHourlyWidgetProvider : BaseWeatherWidgetProvider() {
    override val widgetKind = WeatherWidgetKind.HourlyMedium
}

/** 4×2 週間天気ウィジェット。 */
class WeatherWeeklyWidgetProvider : BaseWeatherWidgetProvider() {
    override val widgetKind = WeatherWidgetKind.WeeklyMedium
}

/** 2×2 コンパクト天気ウィジェット。 */
class WeatherCompactWidgetProvider : BaseWeatherWidgetProvider() {
    override val widgetKind = WeatherWidgetKind.Compact2x2
}

/** 4×1 スリム天気ウィジェット。 */
class WeatherSlimWidgetProvider : BaseWeatherWidgetProvider() {
    override val widgetKind = WeatherWidgetKind.Slim4x1
}

/** 省電力 JobScheduler で最新天気を定期取得して全配置ウィジェットを更新するサービス。 */
class WeatherWidgetSyncJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val appContext = applicationContext
        if (!WeatherWidgetUpdater.hasActiveWidgets(appContext)) {
            WeatherWidgetUpdater.cancelLowPowerSync(appContext)
            return false
        }
        runningJob?.cancel()
        runningJob = serviceScope.launch {
            runCatching {
                val repo = WeatherRepository(appContext)
                val city = repo.loadSelectedCity()
                repo.fetchWeather(city)
                WeatherWidgetUpdater.updateAllFromCache(appContext)
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runningJob?.cancel()
        return true
    }
}

/** 全 5 種類の天気ウィジェットの描画・同期・省電力スケジュール管理。 */
internal object WeatherWidgetUpdater {
    private const val SYNC_JOB_ID = 4308
    private const val ONE_SHOT_JOB_ID = 4309
    // 最大限の低電力化のため 2 時間周期＋30 分の柔軟枠で OS の Doze バッチへ合流させる（位置情報センサー不使用）。
    private const val SYNC_INTERVAL_MILLIS = 120L * 60L * 1000L // 2 時間周期
    private const val SYNC_FLEX_MILLIS = 30L * 60L * 1000L      // 30 分柔軟枠

    private val providers: List<Pair<Class<out BaseWeatherWidgetProvider>, WeatherWidgetKind>> = listOf(
        WeatherForecastLargeWidgetProvider::class.java to WeatherWidgetKind.ForecastLarge,
        WeatherHourlyWidgetProvider::class.java to WeatherWidgetKind.HourlyMedium,
        WeatherWeeklyWidgetProvider::class.java to WeatherWidgetKind.WeeklyMedium,
        WeatherCompactWidgetProvider::class.java to WeatherWidgetKind.Compact2x2,
        WeatherSlimWidgetProvider::class.java to WeatherWidgetKind.Slim4x1,
    )

    fun hasActiveWidgets(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return providers.any { (cls, _) ->
            manager.getAppWidgetIds(ComponentName(context, cls)).isNotEmpty()
        }
    }

    /** アプリ内で天気を更新した直後に、配置済みウィジェットへ即座に反映する。 */
    fun updateAllFromCache(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return
        providers.forEach { (cls, kind) ->
            val ids = manager.getAppWidgetIds(ComponentName(appContext, cls))
            if (ids.isNotEmpty()) {
                renderAll(appContext, manager, ids, kind)
            }
        }
    }

    fun scheduleLowPowerSync(context: Context) {
        val appContext = context.applicationContext
        if (!hasActiveWidgets(appContext)) return
        val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val existing = scheduler.allPendingJobs.firstOrNull { it.id == SYNC_JOB_ID }
        if (existing != null && existing.intervalMillis == SYNC_INTERVAL_MILLIS) return
        val info = JobInfo.Builder(
            SYNC_JOB_ID,
            ComponentName(appContext, WeatherWidgetSyncJobService::class.java),
        )
            .setPeriodic(SYNC_INTERVAL_MILLIS, SYNC_FLEX_MILLIS)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setRequiresBatteryNotLow(true)
            .setPersisted(false)
            .build()
        runCatching { scheduler.schedule(info) }
    }

    fun triggerImmediateSync(context: Context) {
        val appContext = context.applicationContext
        if (!hasActiveWidgets(appContext)) return
        val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val info = JobInfo.Builder(
            ONE_SHOT_JOB_ID,
            ComponentName(appContext, WeatherWidgetSyncJobService::class.java),
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setMinimumLatency(0L)
            .setOverrideDeadline(15_000L)
            .build()
        runCatching { scheduler.schedule(info) }
    }

    fun cancelLowPowerSync(context: Context) {
        val scheduler = context.applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return
        runCatching { scheduler.cancel(SYNC_JOB_ID) }
        runCatching { scheduler.cancel(ONE_SHOT_JOB_ID) }
    }

    fun renderAll(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray,
        kind: WeatherWidgetKind,
    ) {
        if (appWidgetIds.isEmpty()) return
        val appContext = context.applicationContext
        val repo = WeatherRepository(appContext)
        val city = repo.loadSelectedCity()
        val snapshot = repo.loadCachedSnapshot(city)
        val clickIntent = Intent(appContext, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra(MainActivity.EXTRA_OPEN_FEATURE, MainActivity.FEATURE_WEATHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            SYNC_JOB_ID + kind.ordinal,
            clickIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        appWidgetIds.forEach { widgetId ->
            // 2×2 はランチャー枠の縦横比に関わらず正方形で描き、ImageView の fitCenter で中央表示して縦長化を防ぐ。
            val (renderW, renderH) = if (kind == WeatherWidgetKind.Compact2x2) {
                kind.widthPx to kind.heightPx
            } else {
                resolveWidgetRenderSize(manager, widgetId, kind)
            }
            val bitmap = WeatherWidgetRenderer.renderWidgetBitmap(
                context = appContext,
                kind = kind,
                city = city,
                snapshot = snapshot,
                overrideWidthPx = renderW,
                overrideHeightPx = renderH,
            )
            val views = RemoteViews(appContext.packageName, kind.layoutRes).apply {
                setImageViewBitmap(R.id.weather_widget_image, bitmap)
                setOnClickPendingIntent(R.id.weather_widget_root, pendingIntent)
            }
            manager.updateAppWidget(widgetId, views)
        }
    }

    /**
     * ランチャー（HyperOS 4 等）が実際に割り当てているウィジェット枠のアスペクト比を取得し、
     * fitXY 描画でも文字や角丸が縦横に引き伸ばされない最適な Bitmap 解像度を算出する。
     */
    private fun resolveWidgetRenderSize(
        manager: AppWidgetManager,
        widgetId: Int,
        kind: WeatherWidgetKind,
    ): Pair<Int, Int> {
        val options = runCatching { manager.getAppWidgetOptions(widgetId) }.getOrNull()
            ?: return kind.widthPx to kind.heightPx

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
            // ポートレート表示では MIN_WIDTH × MAX_HEIGHT が実セル寸法に最も近い。
            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).toFloat()
            val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).toFloat()
            if (minW > 10f && maxH > 10f) {
                widthDp = minW
                heightDp = maxH
            }
        }
        if (widthDp <= 10f || heightDp <= 10f) {
            return kind.widthPx to kind.heightPx
        }

        val defaultRatio = kind.widthPx.toFloat() / kind.heightPx.toFloat()
        val rawRatio = (widthDp / heightDp).coerceIn(defaultRatio * 0.62f, defaultRatio * 1.55f)
        val baseW = kind.widthPx
        val computedH = (baseW / rawRatio).roundToInt().coerceIn(
            (kind.heightPx * 0.65f).roundToInt(),
            (kind.heightPx * 1.55f).roundToInt(),
        )
        return baseW to computedH
    }
}

/**
 * 5 種類のホーム画面天気ウィジェットをネイティブ Canvas で高精細描画するレンダラー。
 * 天候×時間帯グラデーション・太陽コロナ・実写月面・立体雲・雨雪・気温レンジバー・立体天気アイコンを統一描画する。
 */
internal object WeatherWidgetRenderer {

    private val sansRegular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val sansMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val sansLight = Typeface.create("sans-serif-light", Typeface.NORMAL)

    fun renderWidgetBitmap(
        context: Context,
        kind: WeatherWidgetKind,
        city: WeatherCity,
        snapshot: WeatherSnapshot?,
        overrideWidthPx: Int? = null,
        overrideHeightPx: Int? = null,
    ): Bitmap {
        val w = overrideWidthPx ?: kind.widthPx
        val h = overrideHeightPx ?: kind.heightPx
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val radius = kind.cornerRadiusPx * (minOf(w, h).toFloat() / minOf(kind.widthPx, kind.heightPx).toFloat())

        // 角丸クリップで美しいカード外形を作る
        val clipPath = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clipPath)

        val isStaleTime = snapshot == null ||
            (System.currentTimeMillis() - snapshot.fetchedAtMillis) >= 25L * 60L * 1000L
        val currentMinutes = if (isStaleTime) {
            LocalTime.now().let { it.hour * 60 + it.minute }
        } else {
            parseMinutesOfDay(snapshot?.currentTimeIso.orEmpty())
                ?: LocalTime.now().let { it.hour * 60 + it.minute }
        }
        val sunriseMin = parseMinutesOfDay(snapshot?.sunriseIso.orEmpty())
        val sunsetMin = parseMinutesOfDay(snapshot?.sunsetIso.orEmpty())
        val sRise = sunriseMin ?: 390
        val sSet = sunsetMin ?: 1020
        val fallbackDay = currentMinutes in sRise..sSet
        val timeOfDay = resolveSkyTimeOfDay(currentMinutes, sunriseMin, sunsetMin, fallbackDay)
        val isDay = timeOfDay != SkyTimeOfDay.Night
        val condition = snapshot?.condition ?: WeatherCondition.Clear
        val palette = resolveWeatherSkyPalette(condition, timeOfDay)

        val dayProgress = ((currentMinutes - sRise).toFloat() / (sSet - sRise).coerceAtLeast(1)).coerceIn(0f, 1f)
        val nightLen = ((1440 - sSet) + sRise).coerceAtLeast(1)
        val nightElapsed = if (currentMinutes >= sSet) currentMinutes - sSet else (1440 - sSet) + currentMinutes
        val nightProgress = (nightElapsed.toFloat() / nightLen).coerceIn(0f, 1f)

        drawAtmosphericBackdrop(
            canvas = canvas,
            w = w.toFloat(),
            h = h.toFloat(),
            condition = condition,
            timeOfDay = timeOfDay,
            palette = palette,
            context = context,
            kind = kind,
            dayProgress = dayProgress,
            nightProgress = nightProgress,
            latitude = city.latitude,
            longitude = city.longitude,
            utcOffsetSeconds = snapshot?.utcOffsetSeconds,
        )

        // 4×4・4×2・4×1 は標準設計サイズを等比スケーリング＋中央配置し、HyperOS 4 等のセル比率差で文字やアイコンが歪まないようにする。
        when (kind) {
            WeatherWidgetKind.ForecastLarge -> drawScaledContent(canvas, w.toFloat(), h.toFloat(), 920f, 920f) {
                drawLargeForecast(canvas, 920f, 920f, city, snapshot, isDay)
            }
            WeatherWidgetKind.HourlyMedium -> drawScaledContent(canvas, w.toFloat(), h.toFloat(), 920f, 430f) {
                drawHourlyMedium(canvas, 920f, 430f, city, snapshot, isDay)
            }
            WeatherWidgetKind.WeeklyMedium -> drawScaledContent(canvas, w.toFloat(), h.toFloat(), 920f, 430f) {
                drawWeeklyMedium(canvas, 920f, 430f, city, snapshot, isDay)
            }
            WeatherWidgetKind.Compact2x2 -> drawCompact2x2(canvas, w.toFloat(), h.toFloat(), city, snapshot)
            WeatherWidgetKind.Slim4x1 -> drawScaledContent(canvas, w.toFloat(), h.toFloat(), 920f, 210f) {
                drawSlim4x1(canvas, 920f, 210f, city, snapshot, isDay)
            }
        }

        // 上辺〜外枠のごく繊細なガラスハイライトリム
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(Color.argb(66, 255, 255, 255), Color.argb(24, 255, 255, 255), Color.argb(18, 255, 255, 255)),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(RectF(1.3f, 1.3f, w - 1.3f, h - 1.3f), radius, radius, borderPaint)

        canvas.restore()
        return bmp
    }

    private fun drawAtmosphericBackdrop(
        canvas: Canvas,
        w: Float,
        h: Float,
        condition: WeatherCondition,
        timeOfDay: SkyTimeOfDay,
        palette: WeatherSkyPalette,
        context: Context,
        kind: WeatherWidgetKind,
        dayProgress: Float,
        nightProgress: Float,
        latitude: Double = 35.6762,
        longitude: Double = 139.6503,
        utcOffsetSeconds: Int? = null,
    ) {
        // ベース空グラデーション（天候×時間帯に完全追従）
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(palette.top.toArgb(), palette.middle.toArgb(), palette.bottom.toArgb()),
                floatArrayOf(0f, 0.56f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // 朝夕（Dawn / Dusk）のビーナスベルト＆地平線グロー（全サイズ共通）
        if (timeOfDay == SkyTimeOfDay.Dawn || timeOfDay == SkyTimeOfDay.Dusk) {
            val twilightBand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, h * 0.12f, 0f, h * 0.92f,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb(66, 178, 92, 138),
                        Color.argb(88, 255, 148, 86),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.36f, 0.72f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w, h, twilightBand)
        }

        // 夜（Night）× 晴れ/薄曇り: 天の川＋疑似乱数星空＋時刻連動の実写月面（全サイズ対応）
        if (timeOfDay == SkyTimeOfDay.Night && condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy, WeatherCondition.Snow)) {
            val mwAlpha = if (condition == WeatherCondition.Clear) 62 else if (condition == WeatherCondition.PartlyCloudy) 36 else 18
            val nebulaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    w * (0.42f + nightProgress * 0.32f), h * 0.28f, w * 0.62f,
                    intArrayOf(Color.argb(mwAlpha, 132, 168, 255), Color.argb(mwAlpha / 3, 95, 125, 215), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w, h, nebulaPaint)

            // 繊細な星空（疑似乱数ハッシュで斜め列の並びを排除）
            val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val starCount = when (kind) {
                WeatherWidgetKind.ForecastLarge -> 48
                WeatherWidgetKind.Compact2x2 -> 22
                WeatherWidgetKind.Slim4x1 -> 18
                else -> 34
            }
            for (i in 0 until starCount) {
                var hx = (i + 1) * 747796405 + 2891336453.toInt()
                hx = ((hx ushr ((hx ushr 28) + 4)) xor hx) * 277803737
                hx = (hx ushr 22) xor hx
                val sx = ((hx ushr 8) and 0x00FFFFFF) / 16777215f * w
                var hy = (i + 101) * 747796405 + 2891336453.toInt()
                hy = ((hy ushr ((hy ushr 28) + 4)) xor hy) * 277803737
                hy = (hy ushr 22) xor hy
                val sy = ((hy ushr 8) and 0x00FFFFFF) / 16777215f * h * 0.72f
                val sr = if (i % 7 == 0) 2.2f else 1.3f
                starPaint.alpha = if (condition == WeatherCondition.Snow) 95 else if (i % 7 == 0) 185 else 112
                canvas.drawCircle(sx, sy, sr, starPaint)
            }

            // 全サイズで夜空の晴れ/薄曇り時に実写月面を SCREEN 合成（現在地の緯度経度・半球に対応）
            if (condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy)) {
                val moonInfo = computeMoonPhaseInfo(
                    epochMillis = System.currentTimeMillis(),
                    latitude = latitude,
                    longitude = longitude,
                    utcOffsetSeconds = utcOffsetSeconds,
                )
                val moonSizePx = when (kind) {
                    WeatherWidgetKind.ForecastLarge -> 192
                    WeatherWidgetKind.Compact2x2 -> 160
                    else -> 136
                }
                val moonBmp = buildMoonPhaseBitmap(
                    ageDays = moonInfo.ageDays,
                    size = moonSizePx,
                    showEarthshine = false,
                    context = context,
                    isSouthernHemisphere = moonInfo.isSouthernHemisphere,
                )
                val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                    alpha = when {
                        kind == WeatherWidgetKind.Compact2x2 -> if (condition == WeatherCondition.PartlyCloudy) 168 else 218
                        condition == WeatherCondition.PartlyCloudy -> 125
                        else -> 165
                    }
                }
                val (drawSize, cx, cy) = when (kind) {
                    WeatherWidgetKind.Compact2x2 -> Triple(w * 0.34f, w * 0.76f, h * 0.25f)
                    WeatherWidgetKind.ForecastLarge -> Triple(w * 0.20f, w * (0.58f + nightProgress * 0.14f), h * (0.14f - sin(nightProgress * PI).toFloat() * 0.04f))
                    WeatherWidgetKind.Slim4x1 -> Triple(h * 0.70f, w * (0.64f + nightProgress * 0.12f), h * 0.48f)
                    else -> Triple(h * 0.38f, w * (0.58f + nightProgress * 0.14f), h * 0.24f)
                }
                canvas.drawBitmap(moonBmp, null, RectF(cx - drawSize / 2f, cy - drawSize / 2f, cx + drawSize / 2f, cy + drawSize / 2f), moonPaint)
                moonBmp.recycle()
            }
        } else if (timeOfDay != SkyTimeOfDay.Night && condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy, WeatherCondition.Showers)) {
            // 太陽の位置を朝(左寄り)→昼(中央〜やや右)→夕(右寄り)へ連動させる
            val unit = minOf(w, h)
            val sunX = w * (if (kind == WeatherWidgetKind.Compact2x2) 0.78f else (0.54f + dayProgress * 0.30f))
            val sunY = h * (if (timeOfDay == SkyTimeOfDay.Day) 0.18f else 0.34f)
            val coreColor = when (timeOfDay) {
                SkyTimeOfDay.Dawn -> Color.argb(175, 255, 212, 168)
                SkyTimeOfDay.Dusk -> Color.argb(185, 255, 174, 114)
                else -> Color.argb(172, 255, 244, 198)
            }
            val midColor = when (timeOfDay) {
                SkyTimeOfDay.Dawn -> Color.argb(78, 255, 168, 152)
                SkyTimeOfDay.Dusk -> Color.argb(86, 245, 122, 92)
                else -> Color.argb(66, 255, 220, 158)
            }
            val sunGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    sunX, sunY, unit * 0.78f,
                    intArrayOf(coreColor, midColor, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.38f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w, h, sunGlowPaint)

            // 晴天・薄曇り時は22°暈＋柔らかな太陽芯＋巻雲ストリークを描画して一目で晴れ空と分かる質感にする。
            if (condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy)) {
                val haloR = unit * 0.34f
                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = unit * 0.045f
                    color = Color.argb(if (condition == WeatherCondition.Clear) 16 else 12, 255, 246, 220)
                }
                canvas.drawCircle(sunX, sunY, haloR, haloPaint)

                val discR = unit * (if (kind == WeatherWidgetKind.Compact2x2) 0.16f else 0.12f)
                val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        sunX, sunY, discR,
                        intArrayOf(Color.argb(252, 255, 254, 244), Color.argb(210, 255, 240, 186), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.52f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawCircle(sunX, sunY, discR, discPaint)

                // 上空の繊細な巻雲ストリーク（青空の奥行きと空気感を演出）
                val cirrusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    color = Color.argb(if (timeOfDay == SkyTimeOfDay.Day) 20 else 26, 255, 252, 248)
                }
                for (k in 0..2) {
                    val yBase = h * (0.12f + k * 0.14f)
                    cirrusPaint.strokeWidth = unit * (0.022f - k * 0.004f)
                    val path = Path().apply {
                        moveTo(-w * 0.05f, yBase + h * 0.05f)
                        quadTo(w * 0.45f, yBase - h * 0.04f, w * 1.05f, yBase + h * 0.03f)
                    }
                    canvas.drawPath(path, cirrusPaint)
                }
            }
        }

        // 天候と時間帯に応じた立体モクモク雲クラスター（上面ハイライト＋下面シェーディング）
        val unit = minOf(w, h)
        val cloudClusters: List<Triple<Float, Float, Float>> = when (condition) {
            WeatherCondition.Clear -> if (timeOfDay == SkyTimeOfDay.Night) emptyList()
            else listOf(Triple(0.84f, 0.64f, 0.24f))
            WeatherCondition.PartlyCloudy -> listOf(
                Triple(0.76f, 0.50f, 0.34f),
                Triple(0.24f, 0.62f, 0.28f),
                Triple(0.58f, 0.72f, 0.30f),
            )
            WeatherCondition.Cloudy, WeatherCondition.Fog -> listOf(
                Triple(0.22f, 0.28f, 0.40f),
                Triple(0.74f, 0.32f, 0.42f),
                Triple(0.46f, 0.54f, 0.44f),
                Triple(0.82f, 0.68f, 0.36f),
            )
            WeatherCondition.Rain, WeatherCondition.Showers, WeatherCondition.Drizzle, WeatherCondition.Thunderstorm -> listOf(
                Triple(0.24f, 0.22f, 0.42f),
                Triple(0.72f, 0.20f, 0.44f),
                Triple(0.48f, 0.34f, 0.40f),
            )
            WeatherCondition.Snow -> listOf(
                Triple(0.26f, 0.26f, 0.38f),
                Triple(0.74f, 0.30f, 0.38f),
                Triple(0.52f, 0.52f, 0.36f),
            )
        }
        val (cloudTopRgb, cloudBotRgb, cloudStrength) = when {
            timeOfDay == SkyTimeOfDay.Night && condition == WeatherCondition.Thunderstorm ->
                Triple(Triple(92, 114, 158), Triple(46, 60, 96), 0.78f)
            timeOfDay == SkyTimeOfDay.Night ->
                Triple(Triple(152, 174, 218), Triple(74, 92, 138), if (condition == WeatherCondition.PartlyCloudy) 0.55f else 0.74f)
            timeOfDay == SkyTimeOfDay.Dawn || timeOfDay == SkyTimeOfDay.Dusk ->
                Triple(Triple(255, 224, 206), Triple(182, 132, 158), if (condition == WeatherCondition.Clear) 0.45f else 0.78f)
            condition in setOf(WeatherCondition.Rain, WeatherCondition.Showers, WeatherCondition.Thunderstorm) ->
                Triple(Triple(178, 194, 216), Triple(102, 118, 144), 0.82f)
            condition == WeatherCondition.Cloudy ->
                Triple(Triple(236, 242, 250), Triple(158, 174, 198), 0.80f)
            else ->
                Triple(Triple(255, 255, 255), Triple(192, 212, 238), if (condition == WeatherCondition.Clear) 0.42f else 0.78f)
        }
        for ((cxF, cyF, rF) in cloudClusters) {
            drawVolumetricCloudCluster(
                canvas = canvas,
                cx = w * cxF,
                cy = h * cyF,
                baseR = unit * rF,
                topRgb = cloudTopRgb,
                botRgb = cloudBotRgb,
                strength = cloudStrength,
            )
        }

        // 霧（Fog）: 水平ミスト層
        if (condition == WeatherCondition.Fog) {
            val mistPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            for (yF in listOf(0.28f, 0.52f, 0.74f)) {
                mistPaint.shader = LinearGradient(
                    0f, h * (yF - 0.14f), 0f, h * (yF + 0.14f),
                    intArrayOf(Color.TRANSPARENT, Color.argb(56, 226, 236, 248), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, h * (yF - 0.14f), w, h * (yF + 0.14f), mistPaint)
            }
        }

        // 雷雨（Thunderstorm）: 雲内青白発光＋分岐稲妻
        if (condition == WeatherCondition.Thunderstorm) {
            val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    w * 0.62f, h * 0.22f, w * 0.44f,
                    intArrayOf(Color.argb(122, 168, 206, 255), Color.argb(40, 110, 155, 245), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.46f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w, h, flashPaint)
            val bx = w * 0.62f
            val boltPath = Path().apply {
                moveTo(bx, h * 0.02f)
                lineTo(bx - 18f, h * 0.14f)
                lineTo(bx + 8f, h * 0.21f)
                lineTo(bx - 14f, h * 0.34f)
            }
            val glowBolt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(68, 148, 198, 255)
                style = Paint.Style.STROKE
                strokeWidth = 10f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val coreBolt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(148, 232, 245, 255)
                style = Paint.Style.STROKE
                strokeWidth = 2.6f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(boltPath, glowBolt)
            canvas.drawPath(boltPath, coreBolt)
        }

        // 雨・にわか雨・霧雨・雷雨の斜め雨筋
        if (condition in setOf(WeatherCondition.Rain, WeatherCondition.Showers, WeatherCondition.Drizzle, WeatherCondition.Thunderstorm)) {
            val isDrizzle = condition == WeatherCondition.Drizzle
            val rainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(if (isDrizzle) 68 else 96, 212, 236, 255)
                strokeWidth = if (isDrizzle) 1.6f else 2.2f
                strokeCap = Paint.Cap.ROUND
            }
            val count = when (kind) {
                WeatherWidgetKind.ForecastLarge -> if (isDrizzle) 18 else 32
                WeatherWidgetKind.Compact2x2 -> if (isDrizzle) 8 else 14
                WeatherWidgetKind.Slim4x1 -> 14
                else -> if (isDrizzle) 14 else 24
            }
            for (i in 0 until count) {
                val x = ((i * 59 + 13) % 97) / 97f * w
                val y = ((i * 37 + 7) % 89) / 89f * h
                val len = if (isDrizzle) 20f else 38f
                canvas.drawLine(x, y, x - len * 0.26f, y + len, rainPaint)
            }
        }

        // 雪（Snow）: 柔らかいボケ玉
        if (condition == WeatherCondition.Snow) {
            val snowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val count = if (kind == WeatherWidgetKind.ForecastLarge) 28 else 18
            for (i in 0 until count) {
                var hx = (i + 7) * 747796405 + 2891336453.toInt()
                hx = ((hx ushr ((hx ushr 28) + 4)) xor hx) * 277803737
                val sx = ((hx ushr 8) and 0x00FFFFFF) / 16777215f * w
                var hy = (i + 53) * 747796405 + 2891336453.toInt()
                hy = ((hy ushr ((hy ushr 28) + 4)) xor hy) * 277803737
                val sy = ((hy ushr 8) and 0x00FFFFFF) / 16777215f * h
                val sr = 3.0f + (i % 4) * 1.8f
                snowPaint.color = Color.argb(145 + (i % 3) * 32, 240, 248, 255)
                canvas.drawCircle(sx, sy, sr, snowPaint)
            }
        }

        // 下端の可読性サポートグラデーション
        val bottomShade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h * 0.55f, 0f, h,
                intArrayOf(Color.TRANSPARENT, Color.argb(46, 8, 12, 24)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, h * 0.55f, w, h, bottomShade)
    }

    private fun drawLargeForecast(
        canvas: Canvas,
        w: Float,
        h: Float,
        city: WeatherCity,
        snapshot: WeatherSnapshot?,
        isDay: Boolean,
    ) {
        val pad = 54f
        val tempText = snapshot?.let { "${it.currentTempC.roundToInt()}°" } ?: "--°"
        val condLabel = snapshot?.condition?.label ?: "取得待ち"
        val today = snapshot?.daily?.firstOrNull()
        val hiLo = if (today != null) "${today.maxTempC.roundToInt()}°/${today.minTempC.roundToInt()}°" else "--°/--°"

        // 上段: 大気温・都市名・状態・右上の立体天気アイコン
        val tempPaint = textPaint(152f, Color.WHITE, sansLight, shadow = true)
        canvas.drawText(tempText, pad, 174f, tempPaint)

        val tempRight = pad + tempPaint.measureText(tempText) + 26f
        val cityPaint = textPaint(42f, Color.WHITE, sansMedium, shadow = true)
        canvas.drawText(city.name, tempRight, 114f, cityPaint)
        if (city.isCurrentLocation) {
            drawWidgetLocationArrow(canvas, tempRight + cityPaint.measureText(city.name) + 12f, 114f, 26f)
        }
        canvas.drawText("$condLabel  $hiLo", tempRight, 162f, textPaint(30f, Color.argb(222, 255, 255, 255), sansRegular))

        drawRichWeatherIcon(
            canvas = canvas,
            condition = snapshot?.condition ?: WeatherCondition.Clear,
            isDay = isDay,
            cx = w - pad - 68f,
            cy = 126f,
            size = 132f,
        )

        // 中段: 6 時間分の横並び予報
        val hourlyItems = snapshot?.hourly?.take(6).orEmpty()
        val hourlyTop = 248f
        if (hourlyItems.isNotEmpty()) {
            val colW = (w - pad * 2f) / 6f
            val hTempPaint = textPaint(30f, Color.WHITE, sansMedium, Paint.Align.CENTER)
            val hTimePaint = textPaint(24f, Color.argb(196, 255, 255, 255), sansRegular, Paint.Align.CENTER)
            hourlyItems.forEachIndexed { idx, item ->
                val cx = pad + colW * (idx + 0.5f)
                canvas.drawText("${item.temperatureC.roundToInt()}°", cx, hourlyTop + 28f, hTempPaint)
                drawRichWeatherIcon(canvas, weatherConditionFromCode(item.weatherCode), item.isDay, cx, hourlyTop + 82f, 54f)
                canvas.drawText(item.timeLabel, cx, hourlyTop + 142f, hTimePaint)
            }
        }

        // 区切り線
        val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 255, 255, 255)
            strokeWidth = 2f
        }
        canvas.drawLine(pad, 434f, w - pad, 434f, divider)

        // 下段: 5 日間予報（アイコン / 日付 / 気温レンジバー / 最低・最高）
        val dailyItems = snapshot?.daily?.take(5).orEmpty()
        if (dailyItems.isNotEmpty()) {
            val globalMin = dailyItems.minOf { it.minTempC }
            val globalMax = dailyItems.maxOf { it.maxTempC }
            val span = (globalMax - globalMin).coerceAtLeast(1.0)
            val rowStart = 486f
            val rowStep = 80f
            val datePaint = textPaint(31f, Color.WHITE, sansMedium)
            val loPaint = textPaint(30f, Color.argb(200, 255, 255, 255), sansRegular, Paint.Align.RIGHT)
            val hiPaint = textPaint(30f, Color.WHITE, sansMedium, Paint.Align.RIGHT)
            val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(52, 255, 255, 255) }
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

            dailyItems.forEachIndexed { idx, day ->
                val cy = rowStart + idx * rowStep
                drawRichWeatherIcon(canvas, weatherConditionFromCode(day.weatherCode), true, pad + 30f, cy, 52f)
                val shortDate = if (day.dateIso.length >= 10) day.dateIso.substring(5, 10) else day.dayLabel
                canvas.drawText(shortDate, pad + 92f, cy + 11f, datePaint)

                canvas.drawText("${day.minTempC.roundToInt()}°", w - pad - 282f, cy + 11f, loPaint)
                canvas.drawText("${day.maxTempC.roundToInt()}°", w - pad, cy + 11f, hiPaint)

                val barLeft = w - pad - 258f
                val barRight = w - pad - 72f
                val barW = barRight - barLeft
                val barH = 14f
                canvas.drawRoundRect(RectF(barLeft, cy - barH / 2f, barRight, cy + barH / 2f), barH / 2f, barH / 2f, trackPaint)

                val sFrac = ((day.minTempC - globalMin) / span).toFloat().coerceIn(0f, 1f)
                val eFrac = ((day.maxTempC - globalMin) / span).toFloat().coerceIn(sFrac, 1f)
                val x0 = barLeft + barW * sFrac
                val x1 = (barLeft + barW * eFrac).coerceAtLeast(x0 + 22f).coerceAtMost(barRight)
                barPaint.shader = LinearGradient(
                    x0, 0f, x1, 0f,
                    Color.rgb(138, 224, 255),
                    Color.rgb(255, 214, 128),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(RectF(x0, cy - barH / 2f, x1, cy + barH / 2f), barH / 2f, barH / 2f, barPaint)
            }
        }
    }

    private fun drawHourlyMedium(
        canvas: Canvas,
        w: Float,
        h: Float,
        city: WeatherCity,
        snapshot: WeatherSnapshot?,
        isDay: Boolean,
    ) {
        val pad = 50f
        val tempText = snapshot?.let { "${it.currentTempC.roundToInt()}°" } ?: "--°"
        val condLabel = snapshot?.condition?.label ?: "取得待ち"
        val today = snapshot?.daily?.firstOrNull()
        val hiLo = if (today != null) "${today.maxTempC.roundToInt()}°/${today.minTempC.roundToInt()}°" else "--°/--°"

        val tempPaint = textPaint(122f, Color.WHITE, sansLight, shadow = true)
        canvas.drawText(tempText, pad, 146f, tempPaint)
        val infoX = pad + tempPaint.measureText(tempText) + 22f
        val cityPaint = textPaint(38f, Color.WHITE, sansMedium, shadow = true)
        canvas.drawText(city.name, infoX, 96f, cityPaint)
        if (city.isCurrentLocation) {
            drawWidgetLocationArrow(canvas, infoX + cityPaint.measureText(city.name) + 10f, 96f, 24f)
        }
        canvas.drawText("$condLabel  $hiLo", infoX, 140f, textPaint(27f, Color.argb(218, 255, 255, 255), sansRegular))

        drawRichWeatherIcon(canvas, snapshot?.condition ?: WeatherCondition.Clear, isDay, w - pad - 58f, 108f, 112f)

        val hourlyItems = snapshot?.hourly?.take(6).orEmpty()
        if (hourlyItems.isNotEmpty()) {
            val colW = (w - pad * 2f) / 6f
            val hTempPaint = textPaint(29f, Color.WHITE, sansMedium, Paint.Align.CENTER)
            val hTimePaint = textPaint(24f, Color.argb(198, 255, 255, 255), sansRegular, Paint.Align.CENTER)
            hourlyItems.forEachIndexed { idx, item ->
                val cx = pad + colW * (idx + 0.5f)
                canvas.drawText("${item.temperatureC.roundToInt()}°", cx, h - 146f, hTempPaint)
                drawRichWeatherIcon(canvas, weatherConditionFromCode(item.weatherCode), item.isDay, cx, h - 94f, 52f)
                canvas.drawText(item.timeLabel, cx, h - 38f, hTimePaint)
            }
        }
    }

    private fun drawWeeklyMedium(
        canvas: Canvas,
        w: Float,
        h: Float,
        city: WeatherCity,
        snapshot: WeatherSnapshot?,
        isDay: Boolean,
    ) {
        val pad = 50f
        val tempText = snapshot?.let { "${it.currentTempC.roundToInt()}°" } ?: "--°"
        val condLabel = snapshot?.condition?.label ?: "取得待ち"
        val today = snapshot?.daily?.firstOrNull()
        val hiLo = if (today != null) "${today.maxTempC.roundToInt()}°/${today.minTempC.roundToInt()}°" else "--°/--°"

        val tempPaint = textPaint(122f, Color.WHITE, sansLight, shadow = true)
        canvas.drawText(tempText, pad, 146f, tempPaint)
        val infoX = pad + tempPaint.measureText(tempText) + 22f
        val cityPaint = textPaint(38f, Color.WHITE, sansMedium, shadow = true)
        canvas.drawText(city.name, infoX, 96f, cityPaint)
        if (city.isCurrentLocation) {
            drawWidgetLocationArrow(canvas, infoX + cityPaint.measureText(city.name) + 10f, 96f, 24f)
        }
        canvas.drawText("$condLabel  $hiLo", infoX, 140f, textPaint(27f, Color.argb(218, 255, 255, 255), sansRegular))

        drawRichWeatherIcon(canvas, snapshot?.condition ?: WeatherCondition.Clear, isDay, w - pad - 58f, 108f, 112f)

        val dailyItems = snapshot?.daily?.take(5).orEmpty()
        if (dailyItems.isNotEmpty()) {
            val colW = (w - pad * 2f) / 5f
            val datePaint = textPaint(26f, Color.argb(210, 255, 255, 255), sansRegular, Paint.Align.CENTER)
            val tempRangePaint = textPaint(28f, Color.WHITE, sansMedium, Paint.Align.CENTER)
            dailyItems.forEachIndexed { idx, day ->
                val cx = pad + colW * (idx + 0.5f)
                val shortDate = if (day.dateIso.length >= 10) day.dateIso.substring(5, 10) else day.dayLabel
                canvas.drawText(shortDate, cx, h - 148f, datePaint)
                drawRichWeatherIcon(canvas, weatherConditionFromCode(day.weatherCode), true, cx, h - 94f, 54f)
                canvas.drawText("${day.maxTempC.roundToInt()}°/${day.minTempC.roundToInt()}°", cx, h - 38f, tempRangePaint)
            }
        }
    }

    private fun drawCompact2x2(
        canvas: Canvas,
        w: Float,
        h: Float,
        city: WeatherCity,
        snapshot: WeatherSnapshot?,
    ) {
        val unit = minOf(w, h)
        val s = unit / 450f
        val padX = 42f * s
        val padTop = 36f * s
        val maxTextWidth = w - padX * 2f

        // 下部テキストの可読性を保つ控えめな保護グラデーション（背景の雲・空を邪魔しない薄さ）
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h * 0.52f, 0f, h,
                intArrayOf(Color.TRANSPARENT, Color.argb(78, 14, 26, 56)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, h * 0.52f, w, h, scrimPaint)

        // 上段: 地名（現在地設定時は矢印アイコンを併記）
        val cityPaint = textPaint(40f * s, Color.WHITE, sansMedium, shadow = true)
        val cityY = padTop + 44f * s
        canvas.drawText(city.name, padX, cityY, cityPaint)
        if (city.isCurrentLocation) {
            val arrowSize = 26f * s
            val arrowX = padX + cityPaint.measureText(city.name) + 12f * s
            val arrowY = cityY - arrowSize * 0.90f
            val arrowPath = Path().apply {
                moveTo(arrowX + arrowSize * 0.88f, arrowY + arrowSize * 0.12f)
                lineTo(arrowX + arrowSize * 0.10f, arrowY + arrowSize * 0.48f)
                lineTo(arrowX + arrowSize * 0.46f, arrowY + arrowSize * 0.54f)
                lineTo(arrowX + arrowSize * 0.52f, arrowY + arrowSize * 0.90f)
                close()
            }
            val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(242, 255, 255, 255)
                setShadowLayer(4f * s, 0f, 1.5f * s, Color.argb(90, 0, 0, 0))
            }
            canvas.drawPath(arrowPath, arrowPaint)
        }

        // 中段: 現在気温（大きく）
        val tempText = snapshot?.let { "${it.currentTempC.roundToInt()}°" } ?: "--°"
        canvas.drawText(tempText, padX, cityY + 150f * s, textPaint(140f * s, Color.WHITE, sansLight, shadow = true))

        // 下段: 天気状態を大きく太めに表示（長い名称は幅に合わせて自動縮小）。大気質の良好/不良表示は出さない。
        val condLabel = snapshot?.condition?.label ?: "取得待ち"
        val condPaint = textPaint(52f * s, Color.WHITE, sansMedium, shadow = true)
        while (condPaint.measureText(condLabel) > maxTextWidth && condPaint.textSize > 28f * s) {
            condPaint.textSize -= 1f
        }
        canvas.drawText(condLabel, padX, h * 0.775f, condPaint)

        val today = snapshot?.daily?.firstOrNull()
        val hiLo = if (today != null) "${today.maxTempC.roundToInt()}°/${today.minTempC.roundToInt()}°" else "--°/--°"
        canvas.drawText(hiLo, padX, h * 0.905f, textPaint(38f * s, Color.argb(235, 255, 255, 255), sansRegular, shadow = true))
    }

    /** 上面ハイライトと下面シャドウを重ねて、立体感のある自然なモクモク雲クラスターを描画する。 */
    private fun drawVolumetricCloudCluster(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        baseR: Float,
        topRgb: Triple<Int, Int, Int>,
        botRgb: Triple<Int, Int, Int>,
        strength: Float,
    ) {
        val puffs = listOf(
            Triple(-0.62f, 0.14f, 0.54f),
            Triple(-0.24f, -0.10f, 0.68f),
            Triple(0.22f, -0.06f, 0.64f),
            Triple(0.64f, 0.16f, 0.50f),
            Triple(0.02f, 0.18f, 0.62f),
        )
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val litPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val botA = (138 * strength).roundToInt().coerceIn(0, 220)
        val topA = (162 * strength).roundToInt().coerceIn(0, 235)

        // 1) 下面の柔らかい影層
        for ((dxF, dyF, rF) in puffs) {
            val px = cx + baseR * dxF
            val py = cy + baseR * (dyF + 0.12f)
            val pr = baseR * rF * 1.06f
            shadowPaint.shader = RadialGradient(
                px, py, pr,
                intArrayOf(
                    Color.argb(botA, botRgb.first, botRgb.second, botRgb.third),
                    Color.argb((botA * 0.45f).roundToInt(), botRgb.first, botRgb.second, botRgb.third),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.56f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(px, py, pr, shadowPaint)
        }
        // 2) 上面の明るい太陽光ハイライト層
        for ((dxF, dyF, rF) in puffs) {
            val px = cx + baseR * dxF
            val py = cy + baseR * (dyF - 0.06f)
            val pr = baseR * rF * 0.94f
            litPaint.shader = RadialGradient(
                px, py - pr * 0.14f, pr,
                intArrayOf(
                    Color.argb(topA, topRgb.first, topRgb.second, topRgb.third),
                    Color.argb((topA * 0.42f).roundToInt(), topRgb.first, topRgb.second, topRgb.third),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.54f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(px, py, pr, litPaint)
        }
    }

    /** 基準設計サイズ (baseW × baseH) を実セルサイズ (w × h) へ等比スケーリング＆中央配置で描画する。 */
    private inline fun drawScaledContent(
        canvas: Canvas,
        w: Float,
        h: Float,
        baseW: Float,
        baseH: Float,
        block: () -> Unit,
    ) {
        val scale = minOf(w / baseW, h / baseH)
        val dx = (w - baseW * scale) * 0.5f
        val dy = (h - baseH * scale) * 0.5f
        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(scale, scale)
        block()
        canvas.restore()
    }

    /** ウィジェット内の地名横に現在地ナビゲーション矢印アイコンを描画する。 */
    private fun drawWidgetLocationArrow(
        canvas: Canvas,
        x: Float,
        baselineY: Float,
        size: Float,
    ) {
        val y = baselineY - size * 0.88f
        val arrowPath = Path().apply {
            moveTo(x + size * 0.88f, y + size * 0.12f)
            lineTo(x + size * 0.10f, y + size * 0.48f)
            lineTo(x + size * 0.46f, y + size * 0.54f)
            lineTo(x + size * 0.52f, y + size * 0.90f)
            close()
        }
        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(242, 255, 255, 255)
            setShadowLayer(4f, 0f, 1.5f, Color.argb(90, 0, 0, 0))
        }
        canvas.drawPath(arrowPath, arrowPaint)
    }

    private fun drawSlim4x1(
        canvas: Canvas,
        w: Float,
        h: Float,
        city: WeatherCity,
        snapshot: WeatherSnapshot?,
        isDay: Boolean,
    ) {
        val pad = 44f
        val tempText = snapshot?.let { "${it.currentTempC.roundToInt()}°" } ?: "--°"
        val tempPaint = textPaint(98f, Color.WHITE, sansLight, shadow = true)
        canvas.drawText(tempText, pad, h * 0.68f, tempPaint)

        val infoX = pad + tempPaint.measureText(tempText) + 26f
        val condLabel = snapshot?.condition?.label ?: "取得待ち"
        val today = snapshot?.daily?.firstOrNull()
        val hiLo = if (today != null) "${today.maxTempC.roundToInt()}°/${today.minTempC.roundToInt()}°" else "--°/--°"
        val cityPaint = textPaint(36f, Color.WHITE, sansMedium, shadow = true)
        canvas.drawText(city.name, infoX, h * 0.44f, cityPaint)
        if (city.isCurrentLocation) {
            drawWidgetLocationArrow(canvas, infoX + cityPaint.measureText(city.name) + 10f, h * 0.44f, 22f)
        }
        canvas.drawText("$condLabel  $hiLo", infoX, h * 0.72f, textPaint(28f, Color.argb(218, 255, 255, 255), sansRegular))

        drawRichWeatherIcon(canvas, snapshot?.condition ?: WeatherCondition.Clear, isDay, w - pad - 54f, h * 0.50f, 102f)
    }

    private fun drawRichWeatherIcon(
        canvas: Canvas,
        condition: WeatherCondition,
        isDay: Boolean,
        cx: Float,
        cy: Float,
        size: Float,
    ) {
        val r = size * 0.5f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun drawSunDisc(sx: Float, sy: Float, sr: Float) {
            paint.shader = RadialGradient(
                sx - sr * 0.22f, sy - sr * 0.22f, sr * 1.25f,
                intArrayOf(Color.rgb(255, 248, 178), Color.rgb(255, 196, 62)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(sx, sy, sr, paint)
            paint.shader = null
        }

        fun drawMoonCrescent(mx: Float, my: Float, mr: Float) {
            val layer = canvas.saveLayer(mx - mr * 1.4f, my - mr * 1.4f, mx + mr * 1.4f, my + mr * 1.4f, null)
            paint.shader = LinearGradient(
                mx - mr, my - mr, mx + mr, my + mr,
                Color.rgb(255, 236, 148), Color.rgb(255, 186, 56),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(mx, my, mr, paint)
            paint.shader = null
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            canvas.drawCircle(mx + mr * 0.44f, my - mr * 0.28f, mr * 0.84f, paint)
            paint.xfermode = null
            canvas.restoreToCount(layer)
        }

        fun drawCloudPuff(ccx: Float, ccy: Float, cw: Float) {
            val ch = cw * 0.52f
            paint.shader = LinearGradient(
                ccx, ccy - ch * 0.55f, ccx, ccy + ch * 0.45f,
                Color.WHITE, Color.rgb(206, 218, 236),
                Shader.TileMode.CLAMP,
            )
            val base = RectF(ccx - cw * 0.48f, ccy - ch * 0.10f, ccx + cw * 0.48f, ccy + ch * 0.46f)
            canvas.drawRoundRect(base, ch * 0.28f, ch * 0.28f, paint)
            canvas.drawCircle(ccx - cw * 0.18f, ccy - ch * 0.14f, cw * 0.24f, paint)
            canvas.drawCircle(ccx + cw * 0.10f, ccy - ch * 0.24f, cw * 0.28f, paint)
            canvas.drawCircle(ccx + cw * 0.30f, ccy - ch * 0.02f, cw * 0.19f, paint)
            paint.shader = null
        }

        when (condition) {
            WeatherCondition.Clear -> {
                if (isDay) drawSunDisc(cx, cy, r * 0.70f)
                else drawMoonCrescent(cx, cy, r * 0.68f)
            }
            WeatherCondition.PartlyCloudy -> {
                if (isDay) drawSunDisc(cx + r * 0.26f, cy - r * 0.26f, r * 0.38f)
                else drawMoonCrescent(cx + r * 0.26f, cy - r * 0.26f, r * 0.36f)
                drawCloudPuff(cx - r * 0.08f, cy + r * 0.18f, size * 0.72f)
            }
            WeatherCondition.Cloudy, WeatherCondition.Fog -> {
                drawCloudPuff(cx, cy + r * 0.02f, size * 0.80f)
                if (condition == WeatherCondition.Fog) {
                    paint.color = Color.argb(200, 210, 224, 240)
                    paint.strokeWidth = size * 0.075f
                    paint.strokeCap = Paint.Cap.ROUND
                    canvas.drawLine(cx - r * 0.56f, cy + r * 0.52f, cx + r * 0.56f, cy + r * 0.52f, paint)
                }
            }
            WeatherCondition.Drizzle -> {
                drawCloudPuff(cx, cy - r * 0.10f, size * 0.74f)
                paint.color = Color.rgb(108, 198, 255)
                for (dx in listOf(-0.30f, 0f, 0.30f)) {
                    canvas.drawCircle(cx + r * dx, cy + r * 0.50f, size * 0.055f, paint)
                }
            }
            WeatherCondition.Rain, WeatherCondition.Showers -> {
                drawCloudPuff(cx, cy - r * 0.12f, size * 0.76f)
                paint.color = Color.rgb(108, 198, 255)
                paint.strokeWidth = size * 0.075f
                paint.strokeCap = Paint.Cap.ROUND
                for ((dx, dy) in listOf(-0.28f to 0.36f, 0f to 0.44f, 0.28f to 0.36f)) {
                    canvas.drawLine(cx + r * dx, cy + r * dy, cx + r * (dx - 0.12f), cy + r * (dy + 0.30f), paint)
                }
            }
            WeatherCondition.Snow -> {
                drawCloudPuff(cx, cy - r * 0.12f, size * 0.76f)
                paint.color = Color.rgb(232, 245, 255)
                for ((dx, dy) in listOf(-0.30f to 0.48f, 0f to 0.62f, 0.30f to 0.48f)) {
                    canvas.drawCircle(cx + r * dx, cy + r * dy, size * 0.068f, paint)
                }
            }
            WeatherCondition.Thunderstorm -> {
                drawCloudPuff(cx, cy - r * 0.16f, size * 0.76f)
                val bolt = Path().apply {
                    moveTo(cx + r * 0.06f, cy + r * 0.18f)
                    lineTo(cx - r * 0.22f, cy + r * 0.50f)
                    lineTo(cx + r * 0.02f, cy + r * 0.50f)
                    lineTo(cx - r * 0.08f, cy + r * 0.86f)
                    lineTo(cx + r * 0.28f, cy + r * 0.40f)
                    lineTo(cx + r * 0.04f, cy + r * 0.40f)
                    close()
                }
                paint.color = Color.rgb(255, 218, 78)
                canvas.drawPath(bolt, paint)
            }
        }
    }

    private fun textPaint(
        sizePx: Float,
        color: Int,
        typeface: Typeface,
        align: Paint.Align = Paint.Align.LEFT,
        shadow: Boolean = false,
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize = sizePx
        this.color = color
        this.typeface = typeface
        this.textAlign = align
        if (shadow) {
            setShadowLayer(8f, 0f, 2f, Color.argb(72, 0, 0, 0))
        }
    }
}
