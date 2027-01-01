package jp.essential.app.feature.weather

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import jp.essential.app.R
import jp.essential.app.ui.lightweightGlass
import jp.essential.app.ui.rememberDecorativePhase
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** 天候×時間帯に応じた空のグラデーションとUIカード調の配色。 */
data class WeatherSkyPalette(
    val top: Color,
    val middle: Color,
    val bottom: Color,
    val cardSurface: Color,
    val cardBorder: Color,
    val accent: Color,
    val cloudTopTint: Color,
    val cloudBottomTint: Color,
    val cloudAlpha: Float,
    val ambientGlow: Color,
    val horizonGlow: Color,
)

/**
 * 下部タブ移動時の固定フルスクリーン背景へ現在の天気状態を共有するための軽量ステート。
 * これにより、他タブから天気タブへ移動する際も 3D 背景が横スライドせず、その場で滑らかに溶け込む。
 */
object WeatherBackdropState {
    private fun initialTimeOfDay(): SkyTimeOfDay {
        val nowMin = resolveCurrentLocalMinutes(null)
        return resolveSkyTimeOfDay(nowMin, null, null, nowMin in 360..1079)
    }

    var condition by mutableStateOf(WeatherCondition.Clear)
    var timeOfDay by mutableStateOf(initialTimeOfDay())
    var palette by mutableStateOf(
        resolveWeatherSkyPalette(WeatherCondition.Clear, initialTimeOfDay()),
    )
    var celestialAlpha by mutableStateOf(1f)
    var moonAgeDays by mutableStateOf(computeMoonPhaseInfo(System.currentTimeMillis()).ageDays)
    var isSouthernHemisphere by mutableStateOf(false)
    var dayProgress by mutableStateOf<Float?>(null)
    var nightProgress by mutableStateOf<Float?>(null)

    fun update(condition: WeatherCondition, timeOfDay: SkyTimeOfDay, palette: WeatherSkyPalette) {
        this.condition = condition
        this.timeOfDay = timeOfDay
        this.palette = palette
    }

    private var lastSnapshot: WeatherSnapshot? = null
    private var lastCity: WeatherCity? = null

    /** キャッシュや最新スナップショットを「現在の現地時刻」基準で背景ステートへ一括反映する。 */
    fun syncFromSnapshot(
        snapshot: WeatherSnapshot?,
        city: WeatherCity? = snapshot?.city,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ) {
        if (snapshot != null) lastSnapshot = snapshot
        if (city != null) lastCity = city
        val activeSnap = snapshot ?: lastSnapshot
        val activeCity = city ?: lastCity
        val currentMin = resolveCurrentLocalMinutes(activeSnap?.utcOffsetSeconds, nowEpochMillis)
        val sunriseMin = parseMinutesOfDay(activeSnap?.sunriseIso.orEmpty())
        val sunsetMin = parseMinutesOfDay(activeSnap?.sunsetIso.orEmpty())
        val resolvedTod = activeSnap?.resolveSkyTimeOfDayNow(nowEpochMillis)
            ?: resolveSkyTimeOfDay(currentMin, sunriseMin, sunsetMin, currentMin in 360..1079)
        val resolvedCond = activeSnap?.resolvedCondition(nowEpochMillis) ?: condition
        val resolvedPalette = resolveWeatherSkyPalette(resolvedCond, resolvedTod)
        val (dayProg, nightProg) = computeCelestialProgress(currentMin, sunriseMin, sunsetMin, resolvedTod)
        val moonInfo = computeMoonPhaseInfo(
            epochMillis = nowEpochMillis,
            nowMinutesOfDay = currentMin,
            latitude = activeCity?.latitude ?: 35.6762,
            longitude = activeCity?.longitude ?: 139.6503,
            utcOffsetSeconds = activeSnap?.utcOffsetSeconds,
        )
        condition = resolvedCond
        timeOfDay = resolvedTod
        palette = resolvedPalette
        dayProgress = dayProg
        nightProgress = nightProg
        moonAgeDays = moonInfo.ageDays
        isSouthernHemisphere = moonInfo.isSouthernHemisphere
    }

    /** 保持中のスナップショットを用いて、IO 待ちなしで即座に現在時刻基準の時間帯・天候へ更新する。 */
    fun refreshTimeNow(nowEpochMillis: Long = System.currentTimeMillis()) {
        syncFromSnapshot(snapshot = lastSnapshot, city = lastCity, nowEpochMillis = nowEpochMillis)
    }
}

/** 日の出(0.0)→南中(0.5)→日の入り(1.0)に応じた太陽の空上アーク座標を返す（左上気温との重なりを回避）。 */
internal fun computeSunOrbitPosition(dayProgress: Float): Pair<Float, Float> {
    val p = dayProgress.coerceIn(0f, 1f)
    val x = 0.24f + p * 0.62f
    // Xiaomi 天気に合わせ、南中時は画面最上部（ステータスバー直下）まで太陽が昇る。
    val y = 0.39f - sin(p * PI).toFloat() * 0.33f
    return x to y
}

/** 日の入り(0.0)→深夜南中(0.5)→明け方(1.0)に応じた月の空上アーク座標を返す。 */
internal fun computeMoonOrbitPosition(nightProgress: Float): Pair<Float, Float> {
    val p = nightProgress.coerceIn(0f, 1f)
    val x = 0.28f + p * 0.56f
    val y = 0.34f - sin(p * PI).toFloat() * 0.195f
    return x to y
}

/** 天候×時間帯から洗練された空パレットを算出する（全組み合わせで白文字の可読性を維持）。 */
fun resolveWeatherSkyPalette(
    condition: WeatherCondition,
    timeOfDay: SkyTimeOfDay,
): WeatherSkyPalette = when (condition) {
    WeatherCondition.Thunderstorm -> WeatherSkyPalette(
        top = Color(0xFF0A1222),
        middle = Color(0xFF142038),
        bottom = Color(0xFF1D2C47),
        cardSurface = Color(0xFF10192A).copy(alpha = 0.72f),
        cardBorder = Color.White.copy(alpha = 0.14f),
        accent = Color(0xFFA7C6FF),
        cloudTopTint = Color(0xFF53698F),
        cloudBottomTint = Color(0xFF0C1424),
        cloudAlpha = 0.88f,
        ambientGlow = Color(0xFF83A8FF).copy(alpha = 0.24f),
        horizonGlow = Color(0xFF283E63).copy(alpha = 0.36f),
    )
    WeatherCondition.Showers -> when (timeOfDay) {
        SkyTimeOfDay.Day -> WeatherSkyPalette(
            // にわか雨・通り雨: 雨雲の隙間から青みと陽光が差すドラマチックな空
            top = Color(0xFF284266),
            middle = Color(0xFF3E5E88),
            bottom = Color(0xFF6284AD),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFF9CD8FF),
            cloudTopTint = Color(0xFFD6E4F5),
            cloudBottomTint = Color(0xFF2B4260),
            cloudAlpha = 0.76f,
            ambientGlow = Color(0xFFFFEBC4).copy(alpha = 0.26f),
            horizonGlow = Color(0xFF7B9FC4).copy(alpha = 0.36f),
        )
        SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> WeatherSkyPalette(
            top = Color(0xFF1A2440),
            middle = Color(0xFF364266),
            bottom = Color(0xFF625672),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFF9ED0FF),
            cloudTopTint = Color(0xFFC2B2C8),
            cloudBottomTint = Color(0xFF202A42),
            cloudAlpha = 0.74f,
            ambientGlow = Color(0xFFE8B09E).copy(alpha = 0.24f),
            horizonGlow = Color(0xFF966E7C).copy(alpha = 0.34f),
        )
        SkyTimeOfDay.Night -> WeatherSkyPalette(
            top = Color(0xFF091224),
            middle = Color(0xFF16243E),
            bottom = Color(0xFF243757),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFF88CCFF),
            cloudTopTint = Color(0xFF5D769C),
            cloudBottomTint = Color(0xFF0E182B),
            cloudAlpha = 0.74f,
            ambientGlow = Color(0xFF6892BF).copy(alpha = 0.20f),
            horizonGlow = Color(0xFF2E476B).copy(alpha = 0.32f),
        )
    }
    WeatherCondition.Drizzle -> when (timeOfDay) {
        SkyTimeOfDay.Day -> WeatherSkyPalette(
            // 霧雨: しっとり霞んだ淡い青灰
            top = Color(0xFF354B63),
            middle = Color(0xFF4B647D),
            bottom = Color(0xFF678099),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFF98C9EB),
            cloudTopTint = Color(0xFFC8D6E4),
            cloudBottomTint = Color(0xFF3C526B),
            cloudAlpha = 0.74f,
            ambientGlow = Color(0xFFB5CDE0).copy(alpha = 0.22f),
            horizonGlow = Color(0xFF809BB5).copy(alpha = 0.34f),
        )
        SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> WeatherSkyPalette(
            top = Color(0xFF1E263D),
            middle = Color(0xFF373E59),
            bottom = Color(0xFF56516B),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFA2C4E8),
            cloudTopTint = Color(0xFFB8AEC2),
            cloudBottomTint = Color(0xFF252D42),
            cloudAlpha = 0.72f,
            ambientGlow = Color(0xFFD6A8A4).copy(alpha = 0.18f),
            horizonGlow = Color(0xFF7D6B7E).copy(alpha = 0.30f),
        )
        SkyTimeOfDay.Night -> WeatherSkyPalette(
            top = Color(0xFF0A1120),
            middle = Color(0xFF172236),
            bottom = Color(0xFF25344D),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFF89BBE6),
            cloudTopTint = Color(0xFF5B6E8C),
            cloudBottomTint = Color(0xFF101829),
            cloudAlpha = 0.74f,
            ambientGlow = Color(0xFF6682A8).copy(alpha = 0.16f),
            horizonGlow = Color(0xFF2D3F5C).copy(alpha = 0.28f),
        )
    }
    WeatherCondition.Rain -> when (timeOfDay) {
        SkyTimeOfDay.Day -> WeatherSkyPalette(
            // 雨: 重く深い雨雲ネイビー
            top = Color(0xFF1B2C44),
            middle = Color(0xFF283E5B),
            bottom = Color(0xFF385170),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFF7BC8FF),
            cloudTopTint = Color(0xFF94AAC4),
            cloudBottomTint = Color(0xFF19283D),
            cloudAlpha = 0.84f,
            ambientGlow = Color(0xFF7BAED9).copy(alpha = 0.18f),
            horizonGlow = Color(0xFF4F6D8F).copy(alpha = 0.32f),
        )
        SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> WeatherSkyPalette(
            top = Color(0xFF131A2E),
            middle = Color(0xFF242D4A),
            bottom = Color(0xFF3B3854),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFF8EC5FF),
            cloudTopTint = Color(0xFF988AA0),
            cloudBottomTint = Color(0xFF151C2E),
            cloudAlpha = 0.82f,
            ambientGlow = Color(0xFFC98D8B).copy(alpha = 0.16f),
            horizonGlow = Color(0xFF6E5061).copy(alpha = 0.28f),
        )
        SkyTimeOfDay.Night -> WeatherSkyPalette(
            top = Color(0xFF060B18),
            middle = Color(0xFF0F192E),
            bottom = Color(0xFF1A2842),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFF79C2FF),
            cloudTopTint = Color(0xFF445878),
            cloudBottomTint = Color(0xFF080E1C),
            cloudAlpha = 0.84f,
            ambientGlow = Color(0xFF4E749E).copy(alpha = 0.16f),
            horizonGlow = Color(0xFF223552).copy(alpha = 0.28f),
        )
    }
    WeatherCondition.Snow -> when (timeOfDay) {
        SkyTimeOfDay.Day -> WeatherSkyPalette(
            // 雪: 透明感あるアイスブルー〜白銀
            top = Color(0xFF4A6584),
            middle = Color(0xFF6B88A8),
            bottom = Color(0xFF9AB6D2),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFD2F0FF),
            cloudTopTint = Color(0xFFF5FAFF),
            cloudBottomTint = Color(0xFF7893B0),
            cloudAlpha = 0.72f,
            ambientGlow = Color(0xFFEBF6FF).copy(alpha = 0.30f),
            horizonGlow = Color(0xFFD2E4F5).copy(alpha = 0.38f),
        )
        else -> WeatherSkyPalette(
            top = Color(0xFF0C162B),
            middle = Color(0xFF192B4A),
            bottom = Color(0xFF2E4870),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFC6EAFF),
            cloudTopTint = Color(0xFF99B0CE),
            cloudBottomTint = Color(0xFF17243D),
            cloudAlpha = 0.64f,
            ambientGlow = Color(0xFFB5D6FA).copy(alpha = 0.22f),
            horizonGlow = Color(0xFF44638F).copy(alpha = 0.34f),
        )
    }
    WeatherCondition.Fog -> when (timeOfDay) {
        SkyTimeOfDay.Day -> WeatherSkyPalette(
            // 霧: 乳白色〜青白く霞んだ霧空
            top = Color(0xFF5E7082),
            middle = Color(0xFF7D90A3),
            bottom = Color(0xFFA8B8C8),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFD8E6F2),
            cloudTopTint = Color(0xFFF0F4F8),
            cloudBottomTint = Color(0xFF8C9EB0),
            cloudAlpha = 0.66f,
            ambientGlow = Color(0xFFF2F6FA).copy(alpha = 0.34f),
            horizonGlow = Color(0xFFCBD8E4).copy(alpha = 0.48f),
        )
        SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> WeatherSkyPalette(
            top = Color(0xFF2D344A),
            middle = Color(0xFF54526B),
            bottom = Color(0xFF877685),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFF0D2C6),
            cloudTopTint = Color(0xFFE0CDD0),
            cloudBottomTint = Color(0xFF4D4B61),
            cloudAlpha = 0.66f,
            ambientGlow = Color(0xFFF2C8B6).copy(alpha = 0.26f),
            horizonGlow = Color(0xFFBA989A).copy(alpha = 0.40f),
        )
        SkyTimeOfDay.Night -> WeatherSkyPalette(
            top = Color(0xFF141D2B),
            middle = Color(0xFF222F42),
            bottom = Color(0xFF35465C),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFC2D4E8),
            cloudTopTint = Color(0xFF7D90A8),
            cloudBottomTint = Color(0xFF1E293B),
            cloudAlpha = 0.64f,
            ambientGlow = Color(0xFF8CA2BD).copy(alpha = 0.22f),
            horizonGlow = Color(0xFF495E78).copy(alpha = 0.38f),
        )
    }
    WeatherCondition.Cloudy -> when (timeOfDay) {
        SkyTimeOfDay.Day -> WeatherSkyPalette(
            // 曇り: 彩度を抑えた重めのスレートグレー曇天
            top = Color(0xFF465468),
            middle = Color(0xFF5C6E82),
            bottom = Color(0xFF7A8CA0),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFBAD6F2),
            cloudTopTint = Color(0xFFE2E8F0),
            cloudBottomTint = Color(0xFF4C5D72),
            cloudAlpha = 0.88f,
            ambientGlow = Color(0xFFDCE6F2).copy(alpha = 0.18f),
            horizonGlow = Color(0xFF8FA2B8).copy(alpha = 0.28f),
        )
        SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> WeatherSkyPalette(
            top = Color(0xFF1D243E),
            middle = Color(0xFF3F3D5A),
            bottom = Color(0xFF6B5364),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFEDBCAA),
            cloudTopTint = Color(0xFFD6B4B0),
            cloudBottomTint = Color(0xFF282B42),
            cloudAlpha = 0.84f,
            ambientGlow = Color(0xFFF0AD90).copy(alpha = 0.20f),
            horizonGlow = Color(0xFFAD6D68).copy(alpha = 0.32f),
        )
        SkyTimeOfDay.Night -> WeatherSkyPalette(
            top = Color(0xFF0B101B),
            middle = Color(0xFF161E2E),
            bottom = Color(0xFF242E42),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFB3C8EB),
            cloudTopTint = Color(0xFF5C6C8A),
            cloudBottomTint = Color(0xFF0E1422),
            cloudAlpha = 0.82f,
            ambientGlow = Color(0xFF667AA0).copy(alpha = 0.14f),
            horizonGlow = Color(0xFF283652).copy(alpha = 0.26f),
        )
    }
    WeatherCondition.PartlyCloudy -> when (timeOfDay) {
        SkyTimeOfDay.Day -> WeatherSkyPalette(
            // 晴れ時々曇り: 穏やかな青空＋白く立体的なモクモク積雲のコントラスト
            top = Color(0xFF4A5E98),
            middle = Color(0xFF5B74AE),
            bottom = Color(0xFF8BA8D6),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFFFE08A),
            cloudTopTint = Color(0xFFFFFFFF),
            cloudBottomTint = Color(0xFF7488B8),
            cloudAlpha = 0.88f,
            ambientGlow = Color(0xFFFFF6E0).copy(alpha = 0.26f),
            horizonGlow = Color(0xFF6E89BF).copy(alpha = 0.30f),
        )
        SkyTimeOfDay.Dawn -> WeatherSkyPalette(
            top = Color(0xFF1B2B5C),
            middle = Color(0xFF565588),
            bottom = Color(0xFFD69282),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFFFD0A8),
            cloudTopTint = Color(0xFFFFE6D6),
            cloudBottomTint = Color(0xFF4E4770),
            cloudAlpha = 0.80f,
            ambientGlow = Color(0xFFFFC090).copy(alpha = 0.34f),
            horizonGlow = Color(0xFFF5AC8A).copy(alpha = 0.38f),
        )
        SkyTimeOfDay.Dusk -> WeatherSkyPalette(
            top = Color(0xFF18224A),
            middle = Color(0xFF533A66),
            bottom = Color(0xFFCC785E),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFFFC68F),
            cloudTopTint = Color(0xFFFFD8B8),
            cloudBottomTint = Color(0xFF403154),
            cloudAlpha = 0.80f,
            ambientGlow = Color(0xFFFFA570).copy(alpha = 0.32f),
            horizonGlow = Color(0xFFF59064).copy(alpha = 0.38f),
        )
        SkyTimeOfDay.Night -> WeatherSkyPalette(
            top = Color(0xFF080E20),
            middle = Color(0xFF131D38),
            bottom = Color(0xFF243356),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFAAD9FF),
            cloudTopTint = Color(0xFF6B7FA8),
            cloudBottomTint = Color(0xFF121A30),
            cloudAlpha = 0.72f,
            ambientGlow = Color(0xFF88ACEB).copy(alpha = 0.18f),
            horizonGlow = Color(0xFF2D436E).copy(alpha = 0.32f),
        )
    }
    WeatherCondition.Clear -> when (timeOfDay) {
        SkyTimeOfDay.Day -> WeatherSkyPalette(
            // 晴れ（快晴）: 抜けるように澄んだ鮮やかな青空（雲はごく僅かで太陽と青空が主役）
            top = Color(0xFF3A52A6),
            middle = Color(0xFF4469C2),
            bottom = Color(0xFF7AA6EB),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFFFD873),
            cloudTopTint = Color(0xFFF2F6FF),
            cloudBottomTint = Color(0xFF9EB4E0),
            cloudAlpha = 0.14f,
            ambientGlow = Color(0xFFFFF8E6).copy(alpha = 0.42f),
            horizonGlow = Color(0xFF5A84D6).copy(alpha = 0.26f),
        )
        SkyTimeOfDay.Dawn -> WeatherSkyPalette(
            top = Color(0xFF122359),
            middle = Color(0xFF4A4882),
            bottom = Color(0xFFE3856C),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFFFCCA0),
            cloudTopTint = Color(0xFFFFE2D0),
            cloudBottomTint = Color(0xFF4C416B),
            cloudAlpha = 0.16f,
            ambientGlow = Color(0xFFFFC08C).copy(alpha = 0.44f),
            horizonGlow = Color(0xFFFFAA82).copy(alpha = 0.48f),
        )
        SkyTimeOfDay.Dusk -> WeatherSkyPalette(
            top = Color(0xFF0E1942),
            middle = Color(0xFF4B2D5E),
            bottom = Color(0xFFD96B4C),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFFFC185),
            cloudTopTint = Color(0xFFFFD1AD),
            cloudBottomTint = Color(0xFF3E2D50),
            cloudAlpha = 0.16f,
            ambientGlow = Color(0xFFFF9F68).copy(alpha = 0.42f),
            horizonGlow = Color(0xFFFF8C5C).copy(alpha = 0.46f),
        )
        SkyTimeOfDay.Night -> WeatherSkyPalette(
            top = Color(0xFF030612),
            middle = Color(0xFF091026),
            bottom = Color(0xFF162447),
            cardSurface = Color(0xFF2B4290).copy(alpha = 0.30f),
            cardBorder = Color.White.copy(alpha = 0.20f),
            accent = Color(0xFFAAD9FF),
            cloudTopTint = Color(0xFF4A5C88),
            cloudBottomTint = Color(0xFF0A1024),
            cloudAlpha = 0.0f,
            ambientGlow = Color(0xFF94BAFF).copy(alpha = 0.24f),
            horizonGlow = Color(0xFF243A66).copy(alpha = 0.36f),
        )
    }
}

private data class StarSeed(
    val x: Float,
    val y: Float,
    val radiusFraction: Float,
    val baseAlpha: Float,
    val twinkleSpeed: Float,
    val twinklePhase: Float,
    val color: Color,
    val sparkle: Boolean,
)

private data class RainSeed(
    val x: Float,
    val phaseOffset: Float,
    val speed: Float,
    val lengthFraction: Float,
    val layer: Int,
)

private data class SnowSeed(
    val x: Float,
    val phaseOffset: Float,
    val speed: Float,
    val radiusFraction: Float,
    val swayAmplitude: Float,
    val layer: Int,
    val spinOffset: Float,
)

private fun hashFloat(seed: Int): Float {
    var x = seed * 747796405 + 2891336453.toInt()
    x = ((x ushr ((x ushr 28) + 4)) xor x) * 277803737
    x = (x ushr 22) xor x
    return ((x ushr 8) and 0x00FFFFFF) / 16777215f
}

/** AGSL シェーダー用の GPU 記録キャッシュ状態（低解像度記録＋間隔制御で GPU/CPU 負荷を激減）。 */
private class LowResSkyCacheState {
    var lastTimeMs: Long = -1L
    var lastKey: Any? = null
    var lastFlash: Float = -1f
}

/** 雷雨時のフラッシュ強度と落雷座標を共通計算する（シェーダーと稲妻描画を完全同期）。 */
internal fun computeLightningState(t: Float, isThunder: Boolean): Triple<Float, Float, Float> {
    if (!isThunder) return Triple(0f, 0.5f, 0.16f)
    val strikePhase = (t * 6.5f) % 1f
    val intensity = when {
        strikePhase in 0.118f..0.140f -> {
            val u = (strikePhase - 0.118f) / 0.022f
            (sin(u * PI).toFloat()).coerceIn(0f, 1f)
        }
        strikePhase in 0.148f..0.166f -> {
            val u = (strikePhase - 0.148f) / 0.018f
            0.68f * (sin(u * PI).toFloat()).coerceIn(0f, 1f)
        }
        strikePhase in 0.618f..0.638f -> {
            val u = (strikePhase - 0.618f) / 0.020f
            0.84f * (sin(u * PI).toFloat()).coerceIn(0f, 1f)
        }
        else -> 0f
    }
    val lx = if (strikePhase < 0.4f) 0.44f else 0.68f
    return Triple(intensity, lx, 0.16f)
}

/**
 * フォトリアル＆低電力・高安定の 3D ボリューメトリック天候×時間帯フルスクリーン背景。
 * - API 33+: AGSL `WeatherSkyShader` をネストしない単一 Canvas 上へ直接描画（`GraphicsLayer.record()`
 *   ネストや非等方 `scale()` に起因する `skiagl` GPU ストール・細線／アイコン消失を根本排除）
 * - 天候に応じた適応フレーム間隔制御（静謐な夜空 120ms / 昼・霧・雪 66ms / 雨・雷雨 50ms）
 * - 時刻に連動して東→天頂→西を滑らかに渡る太陽／実写満月ベースの月軌道
 * - 黒体放射カラーの星群・流れ星・分岐稲妻・雨筋・樹枝状雪結晶を合成
 */
@Composable
internal fun WeatherAtmosphereBackground(
    condition: WeatherCondition,
    timeOfDay: SkyTimeOfDay,
    palette: WeatherSkyPalette,
    motionEnabled: Boolean,
    modifier: Modifier = Modifier,
    celestialAlpha: Float = 1f,
    dayProgress: Float? = null,
    nightProgress: Float? = null,
    overridePhase: Float? = null,
    onLightningFlash: ((Float) -> Unit)? = null,
) {
    // 天候ごとの動きの激しさに合わせてフレーム間隔を自動最適化し、消費電力を抑える。
    val particleIntervalMs = when {
        condition in setOf(WeatherCondition.Thunderstorm, WeatherCondition.Rain, WeatherCondition.Showers) ->
            if (lightweightGlass) 50L else 33L
        condition in setOf(WeatherCondition.Drizzle, WeatherCondition.Snow) ->
            if (lightweightGlass) 66L else 45L
        else -> if (lightweightGlass) 140L else 90L
    }

    // 起動モーション（月・太陽の円弧出現）と雲切替モーションを先に定義し、
    // 動的アダプティブ FPS 制御が「高フレームレートが必要な瞬間」だけを検知できるようにする。
    val entranceAnim = remember { androidx.compose.animation.core.Animatable(if (overridePhase != null) 1f else 0f) }
    val cloudTransitionAnim = remember { androidx.compose.animation.core.Animatable(1f) }

    // 単調増加する連続クロック（60秒での巻き戻りを完全に廃止し、長時間放置でも雲が一切ジャンプしないシームレスループを実現）。
    // 静穏時は低電力（85〜140ms間隔）を維持しつつ、流れ星・起動モーション・雲切替・雷閃光の瞬間だけ
    // 端末のネイティブリフレッシュレート（60/90/120Hz）へ自動ブーストしてカクつきと残像を根絶する。
    val continuousSecondsState = remember { mutableStateOf(0f) }
    val hasMeteors = timeOfDay == SkyTimeOfDay.Night && condition == WeatherCondition.Clear
    val hasThunder = condition == WeatherCondition.Thunderstorm
    androidx.compose.runtime.LaunchedEffect(motionEnabled, overridePhase, particleIntervalMs, hasMeteors, hasThunder) {
        if (!motionEnabled || overridePhase != null) return@LaunchedEffect
        var lastFrameNanos = 0L
        var lastEmitNanos = 0L
        var accSeconds = continuousSecondsState.value
        val baseIntervalNanos = particleIntervalMs * 1_000_000L
        while (true) {
            androidx.compose.runtime.withFrameNanos { frameNanos ->
                if (lastFrameNanos == 0L) {
                    lastFrameNanos = frameNanos
                    lastEmitNanos = frameNanos
                    return@withFrameNanos
                }
                val frameDtSec = ((frameNanos - lastFrameNanos) / 1_000_000_000.0).coerceIn(0.0, 0.25).toFloat()
                lastFrameNanos = frameNanos
                accSeconds += frameDtSec

                // 高フレームレートが必要なアクティブ区間を判定（通常静穏時は低電力のまま）
                val phase = (accSeconds / 60f) % 1f
                val meteorActive = hasMeteors && (((phase * 5.2f) % 1f) < 0.095f)
                val thunderActive = hasThunder && computeLightningState(phase, true).first > 0.01f
                val motionBoostActive = meteorActive ||
                    thunderActive ||
                    entranceAnim.value < 0.999f ||
                    cloudTransitionAnim.value < 0.999f

                val effectiveIntervalNanos = if (motionBoostActive) 0L else baseIntervalNanos
                if (frameNanos - lastEmitNanos >= effectiveIntervalNanos) {
                    continuousSecondsState.value = accSeconds
                    lastEmitNanos = frameNanos
                }
            }
        }
    }

    // Xiaomi 天気アプリ起動時のように、左下（温度の左上あたり）から太陽・月が円弧を描いて出現し、
    // 太陽・月が収束するころから雲が従来の約 1/3 の速度でゆったり浮かび上がる起動モーション。
    // タブを開いた瞬間（motionEnabled の遷移）にのみ 1 回再生し、API 応答による condition / timeOfDay の
    // 微調整で最初からやり直される（二度ロードに見える）現象を防止する。
    // テスト静止画（overridePhase != null）では即座に 1f として既存描画検証との互換を維持する。
    androidx.compose.runtime.LaunchedEffect(motionEnabled, overridePhase) {
        if (overridePhase != null) {
            entranceAnim.snapTo(1f)
        } else if (motionEnabled) {
            entranceAnim.snapTo(0f)
            entranceAnim.animateTo(
                targetValue = 1f,
                animationSpec = androidx.compose.animation.core.tween(
                    durationMillis = 3900,
                    easing = androidx.compose.animation.core.LinearEasing,
                ),
            )
        } else {
            entranceAnim.snapTo(0f)
        }
    }

    // 天候や時間帯が切り替わった際、太陽・月の起動モーションはリセットせずに
    // 雲だけが風に運ばれるように横から滑らかに流れ込み展開する切替モーション。
    var prevCloudKey by remember { mutableStateOf<Pair<WeatherCondition, SkyTimeOfDay>?>(null) }
    androidx.compose.runtime.LaunchedEffect(condition, timeOfDay, motionEnabled, overridePhase) {
        val currentKey = condition to timeOfDay
        if (overridePhase != null || !motionEnabled) {
            prevCloudKey = currentKey
            cloudTransitionAnim.snapTo(1f)
            return@LaunchedEffect
        }
        if (prevCloudKey != null && prevCloudKey != currentKey) {
            cloudTransitionAnim.snapTo(0f)
            cloudTransitionAnim.animateTo(
                targetValue = 1f,
                animationSpec = androidx.compose.animation.core.tween(
                    durationMillis = 1550,
                    easing = androidx.compose.animation.core.FastOutSlowInEasing,
                ),
            )
        }
        prevCloudKey = currentKey
    }

    val skyShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            WeatherSkyShader.createOrNull()
        } else null
    }
    val shaderPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }

    // プランク黒体放射に近い色温度分布の 290 粒星空（ネイティブ解像度）
    val stars = remember {
        List(290) { i ->
            val isSparkle = i >= 282
            val isMid = i in 200..281
            val isBand = i in 105..199
            val tintPick = hashFloat(i * 19 + 3)
            val starColor = when {
                tintPick < 0.22f -> Color(0xFFB7D4FF) // O/B型 青白
                tintPick < 0.64f -> Color(0xFFFFFFFF) // A/F型 純白
                tintPick < 0.86f -> Color(0xFFFFF2D6) // G型 淡黄
                else -> Color(0xFFFFD8B0)             // K型 淡橙
            }
            val bandU = hashFloat(i * 37 + 5)
            val bandSpread = (hashFloat(i * 41 + 9) + hashFloat(i * 43 + 13) - 1f) * 0.145f
            val bx = (0.04f + bandU * 0.92f).coerceIn(0.02f, 0.98f)
            val by = (0.43f - bandU * 0.31f + bandSpread).coerceIn(0.02f, 0.56f)
            val sx = if (isSparkle) 0.14f + hashFloat(i * 11 + 1) * 0.70f else if (isBand) bx else hashFloat(i * 11 + 1)
            val sy = if (isSparkle) 0.11f + hashFloat(i * 13 + 7) * 0.28f else if (isBand) by else hashFloat(i * 13 + 7) * 0.66f
            StarSeed(
                x = sx,
                y = sy,
                radiusFraction = when {
                    isSparkle -> 0.0021f + hashFloat(i * 17 + 5) * 0.0008f
                    isMid -> 0.0011f + hashFloat(i * 17 + 5) * 0.0008f
                    isBand -> 0.00062f + hashFloat(i * 17 + 5) * 0.00052f
                    else -> 0.00055f + hashFloat(i * 17 + 5) * 0.00048f
                },
                baseAlpha = when {
                    isSparkle -> 0.90f + hashFloat(i * 23 + 11) * 0.10f
                    isMid -> 0.50f + hashFloat(i * 23 + 11) * 0.44f
                    isBand -> 0.30f + hashFloat(i * 23 + 11) * 0.48f
                    else -> 0.20f + hashFloat(i * 23 + 11) * 0.36f
                },
                twinkleSpeed = 2.4f + (i % 6) * 1.3f,
                twinklePhase = hashFloat(i * 29 + 13) * (2f * PI.toFloat()),
                color = starColor,
                sparkle = isSparkle,
            )
        }
    }

    // 3層奥行きモーションブラー雨筋（132本）
    val raindrops = remember {
        List(132) { i ->
            val layer = when {
                i < 58 -> 0
                i < 102 -> 1
                else -> 2
            }
            RainSeed(
                x = hashFloat(i * 31 + 5),
                phaseOffset = hashFloat(i * 37 + 9),
                speed = when (layer) {
                    0 -> 26f + hashFloat(i * 41) * 8f
                    1 -> 44f + hashFloat(i * 43) * 10f
                    else -> 64f + hashFloat(i * 47) * 12f
                },
                lengthFraction = when (layer) {
                    0 -> 0.026f
                    1 -> 0.048f
                    else -> 0.072f
                },
                layer = layer,
            )
        }
    }

    // 3層奥行き雪嵐（144粒: 遠景の極小粉雪・中景の柔らかなボケ雪片・近景のソフト雪片＋繊細結晶）
    val snowflakes = remember {
        List(144) { i ->
            val layer = when {
                i < 72 -> 0
                i < 124 -> 1
                else -> 2
            }
            SnowSeed(
                x = hashFloat(i * 53 + 3),
                phaseOffset = hashFloat(i * 59 + 11),
                speed = when (layer) {
                    0 -> 2.4f + hashFloat(i * 61) * 1.1f
                    1 -> 4.3f + hashFloat(i * 67) * 1.5f
                    else -> 6.6f + hashFloat(i * 71) * 1.9f
                },
                radiusFraction = when (layer) {
                    0 -> 0.0040f + hashFloat(i * 73) * 0.0024f
                    1 -> 0.0076f + hashFloat(i * 79) * 0.0038f
                    else -> 0.0135f + hashFloat(i * 83) * 0.0052f
                },
                swayAmplitude = 0.022f + hashFloat(i * 89) * 0.032f,
                layer = layer,
                spinOffset = hashFloat(i * 97) * 360f,
            )
        }
    }

    val context = LocalContext.current
    val moonAgeBucket = ((WeatherBackdropState.moonAgeDays * 4.0).toInt()) / 4.0
    val moonSprite = remember(timeOfDay, moonAgeBucket, context) {
        if (timeOfDay == SkyTimeOfDay.Night) buildRealisticMoonSprite(context, moonAgeBucket) else null
    }
    val glowSprite = remember(palette.ambientGlow) { buildGlowSprite(palette.ambientGlow) }
    val snowSprite = remember { buildSnowBokehSprite() }
    val crystalSprite = remember { buildDendriteSnowCrystalSprite() }
    val drawRect = remember { RectF() }
    val spritePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val moonScreenPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
    }

    val fallbackSkyBrush = remember(palette.top, palette.middle, palette.bottom) {
        Brush.verticalGradient(
            0f to palette.top,
            0.52f to palette.middle,
            1f to palette.bottom,
        )
    }

    val showStars = timeOfDay == SkyTimeOfDay.Night &&
        condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy, WeatherCondition.Snow)
    val showMoon = timeOfDay == SkyTimeOfDay.Night &&
        condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy)
    val isRain = condition in setOf(WeatherCondition.Drizzle, WeatherCondition.Rain, WeatherCondition.Showers, WeatherCondition.Thunderstorm)
    val isSnow = condition == WeatherCondition.Snow
    val isThunder = condition == WeatherCondition.Thunderstorm

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val elapsedSec = overridePhase?.let { it * 60f } ?: continuousSecondsState.value
        val t = overridePhase ?: ((elapsedSec / 60f) % 1f)
        val native = drawContext.canvas.nativeCanvas
        val celestialFactor = celestialAlpha.coerceIn(0f, 1f)
        val entrance = if (overridePhase != null) 1f else entranceAnim.value.coerceIn(0f, 1f)

        // 各要素の独立イージング:
        // - 太陽・月: 0.08s〜1.17s で左下（温度の左上あたり）から上方へ膨らむ円弧を描いて定位置へ出現
        // - 雲: 太陽・月が出現し終わるころ（約 0.94s）から開始し、約 2.96s（従来の約 1/3 速度）でゆったり表示
        val sunRaw = ((entrance - 0.02f) / 0.28f).coerceIn(0f, 1f)
        val sunInv = 1f - sunRaw
        val sunArc = 1f - sunInv * sunInv * sunInv * sunInv
        val sunReveal = smoothstep(0.02f, 0.22f, entrance)
        val sunHaloRaw = ((entrance - 0.12f) / 0.24f).coerceIn(0f, 1f)
        val sunHaloInv = 1f - sunHaloRaw
        val sunHaloReveal = 1f - sunHaloInv * sunHaloInv * sunHaloInv

        val moonRaw = ((entrance - 0.03f) / 0.28f).coerceIn(0f, 1f)
        val moonInv = 1f - moonRaw
        val moonArc = 1f - moonInv * moonInv * moonInv * moonInv
        val moonReveal = smoothstep(0.03f, 0.24f, entrance)
        val starReveal = smoothstep(0.02f, 0.24f, entrance)

        val cloudRaw = ((entrance - 0.24f) / 0.76f).coerceIn(0f, 1f)
        val cloudInv = 1f - cloudRaw
        val cloudEase = 1f - cloudInv * cloudInv * cloudInv
        val cloudTrans = if (overridePhase != null) 1f else cloudTransitionAnim.value.coerceIn(0f, 1f)
        val cloudReveal = cloudEase * (0.38f + 0.62f * cloudTrans)
        val cloudEntranceOffset = -(1f - cloudEase) * 0.62f - (1f - cloudTrans) * 0.48f

        val (lightningIntensity, lightningX, lightningY) = computeLightningState(t, isThunder)
        onLightningFlash?.invoke(lightningIntensity)

        val activeDayProgress = dayProgress ?: WeatherBackdropState.dayProgress
        val (targetSunX, targetSunY) = if (activeDayProgress != null) {
            computeSunOrbitPosition(activeDayProgress)
        } else {
            when (timeOfDay) {
                SkyTimeOfDay.Dawn -> computeSunOrbitPosition(0.06f)
                SkyTimeOfDay.Dusk -> computeSunOrbitPosition(0.94f)
                else -> computeSunOrbitPosition(0.58f)
            }
        }
        // 左下（温度の左上あたり: x=0.13, y=0.25）から円弧を描いて定位置へ収束するオフセットを算出
        val arcStartX = 0.13f
        val arcStartY = 0.25f
        val sunCurX = arcStartX + (targetSunX - arcStartX) * sunArc
        val sunCurY = arcStartY + (targetSunY - arcStartY) * sunArc - sin(sunArc * PI).toFloat() * 0.095f
        val sunOffsetX = sunCurX - targetSunX
        val sunOffsetY = sunCurY - targetSunY

        val activeNightProgress = nightProgress ?: WeatherBackdropState.nightProgress ?: 0.58f
        val (moonFracX, moonFracY) = computeMoonOrbitPosition(activeNightProgress)
        val moonCurX = arcStartX + (moonFracX - arcStartX) * moonArc
        val moonCurY = arcStartY + (moonFracY - arcStartY) * moonArc - sin(moonArc * PI).toFloat() * 0.095f
        val moonOffsetX = moonCurX - moonFracX
        val moonOffsetY = moonCurY - moonFracY
        val moonX = w * moonCurX
        val moonY = h * moonCurY
        val moonDrawSize = w * 0.205f * (0.86f + 0.14f * moonArc)
        val moonActiveFactor = celestialFactor * moonReveal
        val shaderMoonIntensity = if (showMoon && moonActiveFactor > 0.01f) {
            (if (condition == WeatherCondition.PartlyCloudy) 0.72f else 1.0f) * moonActiveFactor
        } else 0f

        // 1) AGSL 3D シェーダーをネストせずに単一 Canvas へ直接描画（月光・太陽の大気散乱も一体計算）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && skyShader != null && native.isHardwareAccelerated) {
            WeatherSkyShader.updateUniforms(
                shader = skyShader,
                width = w,
                height = h,
                timeSeconds = elapsedSec * 0.1f,
                condition = condition,
                timeOfDay = timeOfDay,
                palette = palette,
                lightningIntensity = lightningIntensity,
                lightningX = lightningX,
                lightningY = lightningY,
                dayProgress = activeDayProgress,
                nightProgress = activeNightProgress,
                moonIntensity = shaderMoonIntensity,
                sunReveal = sunReveal * celestialFactor,
                sunHaloReveal = sunHaloReveal * celestialFactor,
                sunOffsetX = sunOffsetX,
                sunOffsetY = sunOffsetY,
                moonOffsetX = moonOffsetX,
                moonOffsetY = moonOffsetY,
                cloudReveal = cloudReveal,
                cloudEntranceOffset = cloudEntranceOffset,
                milkyWayReveal = starReveal,
            )
            shaderPaint.shader = skyShader
            native.drawRect(0f, 0f, w, h, shaderPaint)
        } else {
            drawRect(brush = fallbackSkyBrush)
            val glowSize = w * 1.24f
            drawRect.set(w * 0.5f - glowSize * 0.5f, h * 0.14f - glowSize * 0.35f, w * 0.5f + glowSize * 0.5f, h * 0.14f + glowSize * 0.48f)
            spritePaint.alpha = 180
            native.drawBitmap(glowSprite, null, drawRect, spritePaint)
        }

        // 2) ネイティブ解像度の黒体放射 3 層星空 & 6/4 点回折スパイク星 & 流星
        if (showStars && starReveal > 0.01f) {
            val starVisibility = when (condition) {
                WeatherCondition.Clear -> 1f
                WeatherCondition.PartlyCloudy -> 0.72f
                else -> 0.38f
            } * starReveal
            stars.forEach { star ->
                val twinkle = 0.52f + 0.48f * sin(t * star.twinkleSpeed * (2f * PI.toFloat()) + star.twinklePhase)
                val cx = w * star.x
                val cy = h * star.y
                // 月のすぐ近くの星は月光のグレアに溶け込ませ、天体写真らしい奥行きを保つ。
                val moonAttenuation = if (showMoon && moonActiveFactor > 0.01f) {
                    val dMoon = sqrt((cx - moonX) * (cx - moonX) + (cy - moonY) * (cy - moonY))
                    smoothstep(moonDrawSize * 0.48f, moonDrawSize * 1.45f, dMoon)
                } else 1f
                val alpha = (star.baseAlpha * twinkle * starVisibility * moonAttenuation).coerceIn(0f, 1f)
                if (alpha <= 0.01f) return@forEach
                val r = (w * star.radiusFraction).coerceAtLeast(0.75f)
                if (star.sparkle) {
                    val spike = r * (3.8f + twinkle * 2.1f)
                    val diag = spike * 0.48f
                    drawCircle(star.color.copy(alpha = alpha * 0.22f), radius = r * 3.4f, center = Offset(cx, cy))
                    drawLine(star.color.copy(alpha = alpha * 0.62f), Offset(cx - spike, cy), Offset(cx + spike, cy), 1.25f, StrokeCap.Round)
                    drawLine(star.color.copy(alpha = alpha * 0.62f), Offset(cx, cy - spike), Offset(cx, cy + spike), 1.25f, StrokeCap.Round)
                    drawLine(star.color.copy(alpha = alpha * 0.28f), Offset(cx - diag, cy - diag), Offset(cx + diag, cy + diag), 0.9f, StrokeCap.Round)
                    drawLine(star.color.copy(alpha = alpha * 0.28f), Offset(cx + diag, cy - diag), Offset(cx - diag, cy + diag), 0.9f, StrokeCap.Round)
                }
                drawCircle(star.color.copy(alpha = alpha), radius = r, center = Offset(cx, cy))
            }
            if (condition == WeatherCondition.Clear) {
                val meteorCycle = (t * 5.2f) % 1f
                if (meteorCycle < 0.085f) {
                    val p = meteorCycle / 0.085f
                    val easedP = p * (1.28f - 0.28f * p)
                    val headX = w * (0.14f + 0.62f * easedP)
                    val headY = h * (0.05f + 0.22f * easedP)
                    // 出現時は短く伸び、中央で最も美しく尾を引き、消滅時にすぼんで消える物理的な流星プロファイル
                    val fade = sin(p * PI.toFloat()).coerceIn(0f, 1f)
                    val tailFactor = (0.35f + 0.65f * fade)
                    val tailX = headX - w * 0.17f * tailFactor
                    val tailY = headY - h * 0.061f * tailFactor
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color(0xFF9EE8D8).copy(alpha = fade * 0.36f),
                                Color.White.copy(alpha = fade * 0.96f),
                            ),
                            start = Offset(tailX, tailY),
                            end = Offset(headX, headY),
                        ),
                        start = Offset(tailX, tailY),
                        end = Offset(headX, headY),
                        strokeWidth = 2.2f,
                        cap = StrokeCap.Round,
                    )
                    drawCircle(Color(0xFFCDE8FF).copy(alpha = fade * 0.26f), radius = 7.5f, center = Offset(headX, headY))
                    drawCircle(Color.White.copy(alpha = fade), radius = 2.4f, center = Offset(headX, headY))
                }
            }
        }

        // 3) 実写満月ベース月を SCREEN（光学的加算スクリーン）合成し、暗部が絶対に空より暗くならないように溶け込ませる
        if (showMoon && moonSprite != null && moonActiveFactor > 0.01f) {
            // 背後の淡い大気散乱ベール（AGSL 側の月光散乱をさらに滑らかに補完）
            val veilR = w * 0.28f
            val veilAlpha = (if (condition == WeatherCondition.PartlyCloudy) 0.14f else 0.18f) * moonActiveFactor
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color(0xFFDCEBFF).copy(alpha = veilAlpha),
                    0.34f to Color(0xFF9EBBE8).copy(alpha = veilAlpha * 0.46f),
                    0.68f to Color(0xFF6B8AC4).copy(alpha = veilAlpha * 0.12f),
                    1.0f to Color.Transparent,
                    center = Offset(moonX, moonY),
                    radius = veilR,
                ),
                radius = veilR,
                center = Offset(moonX, moonY),
            )

            drawRect.set(
                moonX - moonDrawSize * 0.5f,
                moonY - moonDrawSize * 0.5f,
                moonX + moonDrawSize * 0.5f,
                moonY + moonDrawSize * 0.5f,
            )
            // SCREEN 合成で空の青藍・天の川と物理的に溶け合わせ、切り抜きシール感・黒縁を完全に根絶する。
            moonScreenPaint.alpha = ((if (condition == WeatherCondition.PartlyCloudy) 195 else 242) * moonActiveFactor).toInt()
            native.drawBitmap(moonSprite, null, drawRect, moonScreenPaint)

            // 手前をごく薄い大気ヘイズで撫でて、月縁を夜空の空気層へ完全に馴染ませる。
            val hazeR = moonDrawSize * 0.72f
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color(0xFFEAF2FF).copy(alpha = 0.06f * moonActiveFactor),
                    0.62f to Color(0xFFBBD2F5).copy(alpha = 0.045f * moonActiveFactor),
                    1.0f to Color.Transparent,
                    center = Offset(moonX, moonY),
                    radius = hazeR,
                ),
                radius = hazeR,
                center = Offset(moonX, moonY),
            )
        }

        // 4) 雷雨時の多層分岐稲妻（雲内発光は AGSL シェーダーと完全同期済み）
        if (lightningIntensity > 0.04f) {
            val bx = w * lightningX
            val coreA = (lightningIntensity * 1.0f).coerceIn(0f, 1f)
            val glowWide = Color(0xFF8AB8FF).copy(alpha = coreA * 0.28f)
            val glowMid = Color(0xFFBFE0FF).copy(alpha = coreA * 0.62f)
            val core = Color(0xFFF9FCFF).copy(alpha = coreA)

            val mainPts = listOf(
                Offset(bx, h * 0.02f),
                Offset(bx - w * 0.042f, h * 0.11f),
                Offset(bx + w * 0.024f, h * 0.17f),
                Offset(bx - w * 0.036f, h * 0.25f),
                Offset(bx + w * 0.018f, h * 0.33f),
                Offset(bx - w * 0.012f, h * 0.41f),
            )
            for (i in 0 until mainPts.lastIndex) {
                val widthScale = 1f - i * 0.09f
                drawLine(glowWide, mainPts[i], mainPts[i + 1], 18f * widthScale, StrokeCap.Round)
                drawLine(glowMid, mainPts[i], mainPts[i + 1], 7.5f * widthScale, StrokeCap.Round)
                drawLine(core, mainPts[i], mainPts[i + 1], 2.8f * widthScale, StrokeCap.Round)
            }
            val b1 = listOf(mainPts[2], Offset(mainPts[2].x + w * 0.095f, mainPts[2].y + h * 0.065f), Offset(mainPts[2].x + w * 0.135f, mainPts[2].y + h * 0.12f))
            for (i in 0 until b1.lastIndex) {
                drawLine(glowWide, b1[i], b1[i + 1], 9f, StrokeCap.Round)
                drawLine(core, b1[i], b1[i + 1], 1.8f, StrokeCap.Round)
            }
            val b2 = listOf(mainPts[3], Offset(mainPts[3].x - w * 0.085f, mainPts[3].y + h * 0.075f))
            drawLine(glowMid, b2[0], b2[1], 5.5f, StrokeCap.Round)
            drawLine(core, b2[0], b2[1], 1.4f, StrokeCap.Round)
        }

        // 5) 3層遠近モーションブラー雨糸（Xiaomi 実写雨準拠の極細・繊細な雨糸＋遠景の雨カーテン）
        if (isRain) {
            val isDrizzle = condition == WeatherCondition.Drizzle
            // 遠景の淡い雨カーテン（空気の湿り気と奥行きを演出）
            val curtainAlpha = when (condition) {
                WeatherCondition.Thunderstorm -> 0.11f
                WeatherCondition.Rain -> 0.09f
                WeatherCondition.Showers -> 0.07f
                else -> 0.05f
            }
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color(0xFFA8C6E8).copy(alpha = curtainAlpha),
                    0.48f to Color(0xFFC8E0F8).copy(alpha = curtainAlpha * 0.55f),
                    1.0f to Color.Transparent,
                ),
            )

            val densityFactor = when (condition) {
                WeatherCondition.Drizzle -> 0.60f
                WeatherCondition.Thunderstorm -> 1.0f
                WeatherCondition.Showers -> 0.82f
                else -> 0.94f
            }
            val visibleCount = (raindrops.size * densityFactor).toInt()
            val slantX = when (condition) {
                WeatherCondition.Drizzle -> -0.045f
                WeatherCondition.Thunderstorm -> -0.115f
                else -> -0.065f
            }
            val speedMul = if (isDrizzle) 0.55f else if (condition == WeatherCondition.Thunderstorm) 1.18f else 0.96f
            val lengthMul = if (isDrizzle) 0.52f else 0.92f
            val flashBoost = 1f + lightningIntensity * 0.55f
            for (i in 0 until visibleCount) {
                val drop = raindrops[i]
                val progress = (t * drop.speed * speedMul + drop.phaseOffset) % 1f
                val headY = -h * 0.10f + progress * (h * 1.22f)
                val headX = w * drop.x + headY * slantX
                val wrappedX = ((headX % (w * 1.20f)) + w * 1.20f) % (w * 1.20f) - w * 0.10f
                val len = h * drop.lengthFraction * lengthMul
                val tailX = wrappedX - len * slantX
                val tailY = headY - len
                // 画面下部へ向かうほど自然に溶ける減衰カーブ
                val depthFade = (1f - (progress * progress * 0.35f)).coerceIn(0.45f, 1f)
                val alpha = (when (drop.layer) {
                    0 -> if (isDrizzle) 0.13f else 0.18f
                    1 -> if (isDrizzle) 0.22f else 0.34f
                    else -> if (isDrizzle) 0.32f else 0.54f
                } * depthFade * flashBoost).coerceAtMost(0.88f)
                val width = when (drop.layer) {
                    0 -> if (isDrizzle) 0.75f else 0.95f
                    1 -> if (isDrizzle) 1.05f else 1.45f
                    else -> if (isDrizzle) 1.40f else 2.05f
                }
                drawLine(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xFFCDE6FF).copy(alpha = alpha * 0.38f),
                            Color.White.copy(alpha = alpha),
                        ),
                        start = Offset(tailX, tailY),
                        end = Offset(wrappedX, headY),
                    ),
                    start = Offset(tailX, tailY),
                    end = Offset(wrappedX, headY),
                    strokeWidth = width,
                    cap = StrokeCap.Round,
                )
                // 近景雨糸の先端に微細な水滴ハイライトを添える
                if (drop.layer == 2 && !isDrizzle) {
                    drawCircle(
                        color = Color.White.copy(alpha = alpha * 0.75f),
                        radius = width * 0.62f,
                        center = Offset(wrappedX, headY),
                    )
                }
            }
        }

        // 6) 3層奥行き雪（遠景の極小粉雪・中景の柔らかなボケ玉・近景の緩やかに舞う結晶）
        if (isSnow) {
            snowflakes.forEach { flake ->
                val progress = (t * flake.speed + flake.phaseOffset) % 1f
                val y = -h * 0.06f + progress * (h * 1.12f)
                val windDrift = -progress * w * (0.08f + flake.layer * 0.05f)
                val sway = sin(progress * 4.5f * PI.toFloat() + flake.phaseOffset * 10f) * w * flake.swayAmplitude
                val rawX = w * flake.x + sway + windDrift
                val x = ((rawX % w) + w) % w
                val r = w * flake.radiusFraction
                // 画面最下部に向かって自然に溶け込むアルファ制御
                val edgeFade = smoothstep(0f, 0.08f, progress) * (1f - smoothstep(0.86f, 1f, progress))
                if (flake.layer == 2) {
                    rotate(degrees = flake.spinOffset + progress * 180f, pivot = Offset(x, y)) {
                        drawRect.set(x - r, y - r, x + r, y + r)
                        spritePaint.alpha = (210f * edgeFade).toInt().coerceIn(0, 255)
                        native.drawBitmap(crystalSprite, null, drawRect, spritePaint)
                    }
                } else {
                    drawRect.set(x - r, y - r, x + r, y + r)
                    val baseA = if (flake.layer == 0) 155f else 215f
                    spritePaint.alpha = (baseA * edgeFade).toInt().coerceIn(0, 255)
                    native.drawBitmap(snowSprite, null, drawRect, spritePaint)
                }
            }
        }
    }
}

/**
 * HyperOS 4 風の「UI カード上端で雨が跳ね散る水滴スプラッシュ」オーバーレイ。
 * 濡れたハイライトリムと、上端から放物線で跳ね返る微細な水滴を描画する。
 */
@Composable
internal fun CardRainSplashEdge(
    condition: WeatherCondition,
    modifier: Modifier = Modifier,
) {
    val isRain = condition in setOf(WeatherCondition.Drizzle, WeatherCondition.Rain, WeatherCondition.Showers, WeatherCondition.Thunderstorm)
    if (!isRain) return

    val clock = rememberDecorativePhase(
        durationMillis = 8_000,
        enabled = true,
        frameIntervalMillis = if (lightweightGlass) 50L else 33L,
    )
    val count = if (condition == WeatherCondition.Thunderstorm) 14 else if (condition == WeatherCondition.Drizzle) 6 else 10

    Canvas(modifier = modifier) {
        val t = clock.value
        val w = size.width
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, Color(0xFFD8F0FF).copy(alpha = 0.42f), Color(0xFFFFFFFF).copy(alpha = 0.56f), Color(0xFFD8F0FF).copy(alpha = 0.34f), Color.Transparent),
            ),
            start = Offset(w * 0.06f, 1.dp.toPx()),
            end = Offset(w * 0.94f, 1.dp.toPx()),
            strokeWidth = 1.6.dp.toPx(),
            cap = StrokeCap.Round,
        )
        for (i in 0 until count) {
            val cycle = (t * (2.6f + (i % 4) * 0.65f) + hashFloat(i * 101 + 7)) % 1f
            if (cycle < 0.48f) {
                val u = cycle / 0.48f
                val hitX = w * (0.08f + 0.84f * hashFloat(i * 67 + 13))
                val fade = (1f - u) * (1f - u)
                val rise = (4f * u * (1f - u)) * 12.dp.toPx()
                val spread = u * 9.dp.toPx()
                val dropR = (2.1f - u * 0.9f).dp.toPx().coerceAtLeast(0.8f)

                drawCircle(Color(0xFFEBF7FF).copy(alpha = fade * 0.85f), radius = dropR, center = Offset(hitX - spread, -rise))
                drawCircle(Color(0xFFEBF7FF).copy(alpha = fade * 0.80f), radius = dropR * 0.85f, center = Offset(hitX + spread * 0.85f, -rise * 0.82f))
                drawCircle(Color.White.copy(alpha = fade * 0.92f), radius = dropR * 0.7f, center = Offset(hitX, -rise * 1.15f))
            }
        }
    }
}

/**
 * Xiaomi 天気アプリ風の「ガラスカード表面に付着し重力でゆっくり伝い落ちる屈折水滴」オーバーレイ。
 * 上面の薄い暗影＋下面の白い集光ハイライト＋極小スペキュラ反射で、文字可読性を保ちながらリアルな雨粒を演出する。
 */
@Composable
internal fun CardRainDropletsOverlay(
    condition: WeatherCondition,
    modifier: Modifier = Modifier,
) {
    val isRain = condition in setOf(WeatherCondition.Drizzle, WeatherCondition.Rain, WeatherCondition.Showers, WeatherCondition.Thunderstorm)
    if (!isRain) return

    val clock = rememberDecorativePhase(
        durationMillis = 16_000,
        enabled = true,
        frameIntervalMillis = if (lightweightGlass) 66L else 45L,
    )
    val staticCount = if (condition == WeatherCondition.Drizzle) 10 else if (condition == WeatherCondition.Thunderstorm) 20 else 15
    val slidingCount = if (condition == WeatherCondition.Drizzle) 3 else if (condition == WeatherCondition.Thunderstorm) 7 else 5

    Canvas(modifier = modifier) {
        val t = clock.value
        val w = size.width
        val h = size.height
        if (w < 40f || h < 40f) return@Canvas

        // 1) ガラス表面に付着した微細な静止水滴（縁・下部寄りに上品に分布）
        for (i in 0 until staticCount) {
            val rx = hashFloat(i * 131 + 19)
            val ryRaw = hashFloat(i * 223 + 37)
            // 下部・左右の縁寄りに多く配置し、中央テキストへの干渉を抑える
            val yFrac = if (i % 3 == 0) 0.10f + ryRaw * 0.22f else 0.62f + ryRaw * 0.34f
            val x = w * (0.04f + rx * 0.92f)
            val y = h * yFrac
            val r = (1.6f + hashFloat(i * 59 + 11) * 2.6f).dp.toPx()
            val pulse = 0.72f + 0.28f * sin((t * 2f + hashFloat(i * 41)) * 2f * PI.toFloat())
            drawGlassDroplet(cx = x, cy = y, rx = r, ry = r * 1.12f, alpha = 0.42f * pulse)
        }

        // 2) 重力でゆっくり縦に滑り落ちる水滴＋濡れ軌跡
        for (i in 0 until slidingCount) {
            val cycle = (t * (0.65f + (i % 3) * 0.22f) + hashFloat(i * 179 + 53)) % 1f
            // 最初の 72% で加速しながら滑り落ち、残りで自然に消えて上部へ再付着
            if (cycle < 0.78f) {
                val u = cycle / 0.78f
                val eased = u * u * (2.2f - 1.2f * u)
                val xBase = w * (0.07f + 0.86f * hashFloat(i * 97 + 29))
                val wobble = sin(u * 5f * PI.toFloat() + i) * 1.8.dp.toPx()
                val x = xBase + wobble
                val startY = h * (0.06f + 0.20f * hashFloat(i * 43 + 7))
                val y = startY + eased * (h - startY - 6.dp.toPx())
                val fade = smoothstep(0f, 0.12f, u) * (1f - smoothstep(0.78f, 1f, u))
                val r = (2.3f + (i % 2) * 0.9f).dp.toPx()

                // 細い濡れ軌跡
                val trailLen = (20f + eased * 34f).dp.toPx().coerceAtMost(y - startY)
                if (trailLen > 2f) {
                    drawLine(
                        brush = Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to Color.White.copy(alpha = 0.18f * fade),
                            startY = y - trailLen,
                            endY = y,
                        ),
                        start = Offset(x, y - trailLen),
                        end = Offset(x, y),
                        strokeWidth = r * 0.55f,
                        cap = StrokeCap.Round,
                    )
                }
                drawGlassDroplet(cx = x, cy = y, rx = r, ry = r * 1.38f, alpha = 0.58f * fade)
            }
        }
    }
}

/** 1粒の屈折水滴（上面の薄い暗影・下面の白い集光ハイライト・右上スペキュラ）を描画する。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlassDroplet(
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    alpha: Float,
) {
    // 下面のドロップシャドウ
    drawOval(
        color = Color.Black.copy(alpha = alpha * 0.28f),
        topLeft = Offset(cx - rx * 0.95f, cy - ry * 0.72f + ry * 0.26f),
        size = Size(rx * 1.9f, ry * 1.85f),
    )
    // 水滴本体（上は暗く、下は透過集光で明るい光学グラデーション）
    drawOval(
        brush = Brush.verticalGradient(
            0.0f to Color(0xFF0A1428).copy(alpha = alpha * 0.34f),
            0.55f to Color.White.copy(alpha = alpha * 0.12f),
            1.0f to Color.White.copy(alpha = alpha * 0.78f),
            startY = cy - ry,
            endY = cy + ry,
        ),
        topLeft = Offset(cx - rx, cy - ry),
        size = Size(rx * 2f, ry * 2f),
    )
    // 上端の極小スペキュラ反射点
    drawCircle(
        color = Color.White.copy(alpha = alpha * 0.88f),
        radius = (rx * 0.30f).coerceAtLeast(0.7f),
        center = Offset(cx - rx * 0.26f, cy - ry * 0.34f),
    )
}

/**
 * 雪天時にガラスカード表面の四隅・縁へじわじわと霜と氷の結晶が凍り付いて広がるモーションオーバーレイ。
 * 中央のテキスト可読性を損なわず、四隅の氷結フロスト＋樹枝状の霜ライン＋微細な氷のシマーを描く。
 */
@Composable
internal fun CardSnowFrostOverlay(
    condition: WeatherCondition,
    modifier: Modifier = Modifier,
) {
    if (condition != WeatherCondition.Snow) return

    val freezeAnim = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(condition) {
        freezeAnim.snapTo(0f)
        freezeAnim.animateTo(
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.tween(
                durationMillis = 2600,
                easing = androidx.compose.animation.core.FastOutSlowInEasing,
            ),
        )
    }
    val shimmerClock = rememberDecorativePhase(
        durationMillis = 12_000,
        enabled = true,
        frameIntervalMillis = if (lightweightGlass) 80L else 50L,
    )

    Canvas(modifier = modifier) {
        val p = freezeAnim.value.coerceIn(0f, 1f)
        if (p <= 0.01f) return@Canvas
        val w = size.width
        val h = size.height
        if (w < 40f || h < 40f) return@Canvas
        val t = shimmerClock.value

        // 1) 四隅から内側へじわじわ広がる半透明の氷結フロスト（ソフトな放射状霜）
        val cornerRadius = (minOf(w, h) * 0.42f).coerceIn(32.dp.toPx(), 88.dp.toPx()) * (0.35f + 0.65f * p)
        val corners = listOf(
            Offset(0f, 0f),
            Offset(w, 0f),
            Offset(0f, h),
            Offset(w, h),
        )
        corners.forEachIndexed { idx, c ->
            val cornerP = smoothstep(idx * 0.06f, 0.72f + idx * 0.06f, p)
            if (cornerP > 0.01f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to Color(0xFFEAF7FF).copy(alpha = 0.28f * cornerP),
                        0.45f to Color(0xFFC8E4FF).copy(alpha = 0.13f * cornerP),
                        1.0f to Color.Transparent,
                        center = c,
                        radius = cornerRadius,
                    ),
                    radius = cornerRadius,
                    center = c,
                )
            }
        }

        // 2) カード上縁・下縁のうっすら凍った氷リム
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color(0xFFF2FAFF).copy(alpha = 0.22f * p),
                0.14f to Color(0xFFD6EEFF).copy(alpha = 0.05f * p),
                0.28f to Color.Transparent,
                0.86f to Color.Transparent,
                1.0f to Color(0xFFD8EEFF).copy(alpha = 0.11f * p),
            ),
        )

        // 3) 四隅から伸びる繊細な樹枝状の霜結晶ライン（凍り付きモーション連動）
        val crystalReach = (minOf(w, h) * 0.22f).coerceIn(18.dp.toPx(), 42.dp.toPx()) * p
        val strokeW = 0.9.dp.toPx()
        val cornerDirs = listOf(
            Pair(Offset(4.dp.toPx(), 4.dp.toPx()), listOf(22f, 45f, 68f)),
            Pair(Offset(w - 4.dp.toPx(), 4.dp.toPx()), listOf(112f, 135f, 158f)),
            Pair(Offset(4.dp.toPx(), h - 4.dp.toPx()), listOf(-22f, -45f, -68f)),
            Pair(Offset(w - 4.dp.toPx(), h - 4.dp.toPx()), listOf(-112f, -135f, -158f)),
        )
        cornerDirs.forEachIndexed { cIdx, (origin, angles) ->
            angles.forEachIndexed { aIdx, deg ->
                val rad = deg * (PI.toFloat() / 180f)
                val len = crystalReach * (0.72f + 0.28f * hashFloat(cIdx * 31 + aIdx * 17))
                val end = Offset(origin.x + cos(rad) * len, origin.y + sin(rad) * len)
                val alpha = (0.36f * p).coerceIn(0f, 0.42f)
                drawLine(
                    brush = Brush.linearGradient(
                        0f to Color.White.copy(alpha = alpha),
                        1f to Color.Transparent,
                        start = origin,
                        end = end,
                    ),
                    start = origin,
                    end = end,
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round,
                )
                // 中間から左右に伸びる小さな氷の枝
                val mid = Offset(origin.x + cos(rad) * len * 0.52f, origin.y + sin(rad) * len * 0.52f)
                val branchLen = len * 0.34f
                for (sign in listOf(-1f, 1f)) {
                    val bRad = rad + sign * 0.58f
                    drawLine(
                        color = Color(0xFFEAF7FF).copy(alpha = alpha * 0.72f),
                        start = mid,
                        end = Offset(mid.x + cos(bRad) * branchLen, mid.y + sin(bRad) * branchLen),
                        strokeWidth = strokeW * 0.75f,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }

        // 4) 霜の上で微かに瞬く氷のシマー粒
        for (i in 0 until 8) {
            val sx = w * (0.06f + 0.88f * hashFloat(i * 73 + 11))
            val sy = if (i % 2 == 0) h * (0.04f + 0.14f * hashFloat(i * 41 + 5)) else h * (0.84f + 0.12f * hashFloat(i * 47 + 9))
            val twinkle = (0.5f + 0.5f * sin((t * 3f + hashFloat(i * 29)) * 2f * PI.toFloat())) * p
            drawCircle(
                color = Color.White.copy(alpha = 0.48f * twinkle),
                radius = (1.1f + (i % 2) * 0.6f).dp.toPx(),
                center = Offset(sx, sy),
            )
        }
    }
}

/** 雪天時にガラスカード上端へふっくらと積もっていく雪・霜リム（モーション付き）。 */
@Composable
internal fun CardSnowFrostEdge(
    condition: WeatherCondition,
    modifier: Modifier = Modifier,
) {
    if (condition != WeatherCondition.Snow) return
    val snowBuildAnim = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(condition) {
        snowBuildAnim.snapTo(0f)
        snowBuildAnim.animateTo(
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.tween(
                durationMillis = 2400,
                easing = androidx.compose.animation.core.FastOutSlowInEasing,
            ),
        )
    }
    Canvas(modifier = modifier) {
        val p = snowBuildAnim.value.coerceIn(0f, 1f)
        if (p <= 0.01f) return@Canvas
        val w = size.width
        val y = 1.6.dp.toPx()
        // ベースとなる柔らかい積雪の白い帯
        drawLine(
            brush = Brush.horizontalGradient(
                0.0f to Color.Transparent,
                0.10f to Color(0xFFEAF6FF).copy(alpha = 0.62f * p),
                0.50f to Color.White.copy(alpha = 0.88f * p),
                0.90f to Color(0xFFEAF6FF).copy(alpha = 0.62f * p),
                1.0f to Color.Transparent,
            ),
            start = Offset(w * 0.04f, y),
            end = Offset(w * 0.96f, y),
            strokeWidth = (3.4f * p).dp.toPx(),
            cap = StrokeCap.Round,
        )
        // 有機的な小さな雪のこんもり（左右に 5 箇所）
        val mounds = listOf(0.16f to 1.0f, 0.34f to 1.25f, 0.54f to 1.1f, 0.72f to 1.3f, 0.86f to 0.95f)
        mounds.forEach { (fx, scale) ->
            val rx = 18.dp.toPx() * scale * p
            val ry = 3.2.dp.toPx() * scale * p
            drawOval(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.86f * p),
                    1f to Color(0xFFD8EEFF).copy(alpha = 0.12f * p),
                    startY = y - ry,
                    endY = y + ry,
                ),
                topLeft = Offset(w * fx - rx, y - ry * 0.85f),
                size = Size(rx * 2f, ry * 1.7f),
            )
        }
    }
}

/** 柔らかい放射状グローを1回だけ生成する。 */
private fun buildGlowSprite(color: Color): Bitmap {
    val size = 256
    val half = size / 2f
    return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
        val canvas = AndroidCanvas(bmp)
        val center = color.copy(alpha = (color.alpha * 1.9f).coerceAtMost(0.95f)).toArgb()
        val mid = color.copy(alpha = (color.alpha * 0.65f).coerceAtMost(0.55f)).toArgb()
        val edge = color.copy(alpha = 0f).toArgb()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(half, half, half, intArrayOf(center, mid, edge), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(half, half, half, paint)
    }
}

private fun moonNoise2d(x: Float, y: Float): Float {
    val xi = floor(x).toInt()
    val yi = floor(y).toInt()
    val fx = x - xi
    val fy = y - yi
    val ux = fx * fx * (3f - 2f * fx)
    val uy = fy * fy * (3f - 2f * fy)
    val a = hashFloat(xi * 73856093 xor yi * 19349663)
    val b = hashFloat((xi + 1) * 73856093 xor yi * 19349663)
    val c = hashFloat(xi * 73856093 xor (yi + 1) * 19349663)
    val d = hashFloat((xi + 1) * 73856093 xor (yi + 1) * 19349663)
    return (a + (b - a) * ux) + ((c + (d - c) * ux) - (a + (b - a) * ux)) * uy
}

private fun moonFbm(x: Float, y: Float, octaves: Int = 4): Float {
    var sum = 0f
    var amp = 0.5f
    var freq = 1.0f
    var norm = 0f
    var sx = x
    var sy = y
    for (i in 0 until octaves) {
        sum += moonNoise2d(sx * freq, sy * freq) * amp
        norm += amp
        amp *= 0.5f
        freq *= 2.04f
        // 軸方向の格子アーティファクトを避けるため軽くシフト・回転する。
        val tx = sx + 17.3f
        sx = tx * 0.8f - sy * 0.6f
        sy = tx * 0.6f + sy * 0.8f + 9.1f
    }
    return if (norm > 0f) sum / norm else 0f
}

private fun moonRidged(x: Float, y: Float, octaves: Int = 3): Float {
    var sum = 0f
    var amp = 0.55f
    var freq = 1.0f
    var norm = 0f
    for (i in 0 until octaves) {
        val n = moonNoise2d(x * freq + i * 7.3f, y * freq - i * 4.1f)
        val ridge = 1.0f - abs(n * 2.0f - 1.0f)
        sum += ridge * ridge * amp
        norm += amp
        amp *= 0.48f
        freq *= 2.13f
    }
    return if (norm > 0f) sum / norm else 0f
}

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private data class MoonCraterSeed(
    val x: Float,
    val y: Float,
    val radius: Float,
    val depth: Float,
    val hasCentralPeak: Boolean,
    val ejectaBrightness: Float,
    val wobbleSeed: Float,
)

/**
 * 決定的シードで生成した多スケール月面クレーター群（計 760 個）。
 * 大クレーター（中央峰付き）＋中クレーター＋高地・境界帯に密集させた微細クレーターで
 * 望遠鏡写真に近いゴツゴツした凹凸と立体感を再現する。
 */
private val MoonCraterSeeds: List<MoonCraterSeed> by lazy {
    List(760) { i ->
        val isLarge = i < 10
        val isMid = i in 10..79
        val isHighlandCluster = i in 80..620
        var cx = hashFloat(i * 43 + 17) * 1.90f - 0.95f
        var cy = hashFloat(i * 71 + 31) * 1.90f - 0.95f
        if (isHighlandCluster) {
            // 南側・東〜南西寄りの高地帯に微細クレーターを密集させ、本物の月面の地形差を作る。
            val band = hashFloat(i * 89 + 5)
            if (band < 0.72f) {
                cy = 0.08f + hashFloat(i * 97 + 13) * 0.86f
                cx = hashFloat(i * 59 + 29) * 1.84f - 0.92f
            } else {
                // 東高地（右縁寄り）と中央南部のクレーター群
                cx = -0.25f + hashFloat(i * 67 + 3) * 1.15f
                cy = -0.35f + hashFloat(i * 101 + 19) * 1.25f
            }
        }
        val dist = sqrt(cx * cx + cy * cy)
        if (dist > 0.94f) {
            val s = 0.92f / dist
            cx *= s
            cy *= s
        }
        val r = when {
            isLarge -> 0.050f + hashFloat(i * 53 + 7) * 0.044f
            isMid -> 0.019f + hashFloat(i * 61 + 11) * 0.028f
            else -> 0.0055f + hashFloat(i * 67 + 19) * 0.0125f
        }
        MoonCraterSeed(
            x = cx,
            y = cy,
            radius = r,
            depth = when {
                isLarge -> 0.62f + hashFloat(i * 37 + 1) * 0.18f
                isMid -> 0.46f + hashFloat(i * 41 + 3) * 0.22f
                else -> 0.34f + hashFloat(i * 47 + 9) * 0.20f
            },
            hasCentralPeak = isLarge && i < 4,
            ejectaBrightness = if (i == 0 || i == 2) 0.22f else if (isLarge && hashFloat(i * 113) > 0.55f) 0.10f else 0f,
            wobbleSeed = hashFloat(i * 131 + 17) * 100f,
        )
    }
}

/**
 * 2 段ドメインワープ付き FBM で「月の海（Mare）」の複雑に入り組んだ玄武岩平原マスクを返す（0=高地, 1=海）。
 * 単なる楕円ブレンドではなく、海岸線のようなフラクタル境界をシャープに切り出す。
 */
private fun lunarMareMask(nx: Float, ny: Float): Float {
    val wx1 = moonFbm(nx * 2.4f + 3.1f, ny * 2.4f + 5.7f, 3) - 0.5f
    val wy1 = moonFbm(nx * 2.4f + 9.3f, ny * 2.4f + 1.9f, 3) - 0.5f
    val wx2 = moonFbm(nx * 5.8f + wx1 * 2.1f + 2.7f, ny * 5.8f + wy1 * 2.1f + 6.4f, 3) - 0.5f
    val wy2 = moonFbm(nx * 5.8f + wx1 * 2.1f + 7.2f, ny * 5.8f + wy1 * 2.1f + 4.1f, 3) - 0.5f
    val x = nx + wx1 * 0.22f + wx2 * 0.08f
    val y = ny + wy1 * 0.22f + wy2 * 0.08f

    fun basin(bx: Float, by: Float, rx: Float, ry: Float, strength: Float): Float {
        val dx = (x - bx) / rx
        val dy = (y - by) / ry
        val d2 = dx * dx + dy * dy
        return if (d2 >= 1.15f) 0f else {
            val t = (1.0f - d2 / 1.15f).coerceIn(0f, 1f)
            t * t * strength
        }
    }

    // 実在の月面配置（嵐の大洋〜雨の海〜晴れの海〜静かの海〜危難の海〜豊かの海〜雲の海〜湿りの海）
    val basins = basin(-0.34f, -0.14f, 0.40f, 0.34f, 0.88f) +  // 嵐の大洋
        basin(-0.08f, -0.26f, 0.30f, 0.25f, 0.84f) +          // 雨の海
        basin(0.20f, -0.22f, 0.24f, 0.22f, 0.80f) +           // 晴れの海
        basin(0.32f, 0.04f, 0.28f, 0.22f, 0.84f) +            // 静かの海
        basin(0.56f, -0.12f, 0.15f, 0.15f, 0.82f) +           // 危難の海
        basin(0.45f, 0.24f, 0.21f, 0.17f, 0.72f) +            // 豊かの海
        basin(-0.16f, 0.16f, 0.25f, 0.20f, 0.68f) +           // 雲の海
        basin(-0.36f, 0.24f, 0.19f, 0.16f, 0.60f) +           // 湿りの海
        basin(0.26f, -0.44f, 0.22f, 0.12f, 0.60f)             // 氷の海

    val coastDetail = (moonFbm(x * 6.8f + 4.2f, y * 6.8f + 8.6f, 4) - 0.5f) * 0.48f
    val microBay = (moonNoise2d(x * 16.0f + 1.1f, y * 16.0f + 3.9f) - 0.5f) * 0.18f
    // ステッカー風の硬い縁取りを防ぎつつ、玄武岩平原と高地が有機的につながる広い遷移帯にする。
    return smoothstep(0.18f, 0.68f, basins + coastDetail + microBay)
}

/**
 * 実写満月アルベドテクスチャ（`res/drawable-nodpi/moon_surface_albedo.png`）を 1 回だけデコードしてキャッシュする。
 * テスト環境などリソース未ロード時はプロシージャル生成へ自動フォールバックする。
 */
private object MoonSurfaceTextureCache {
    @Volatile
    var cachedAlbedo: Bitmap? = null

    @Synchronized
    fun loadAlbedo(context: Context): Bitmap? {
        cachedAlbedo?.let { return it }
        return runCatching {
            BitmapFactory.decodeResource(context.resources, R.drawable.moon_surface_albedo)
        }.getOrNull()?.also { cachedAlbedo = it }
    }
}

/**
 * NASA / 天体写真級の球面月面レンダラー（初回1回のみベイク）。
 * - `context` が利用可能な場合、同梱の実写満月アルベド（`moon_surface_albedo.png`）を球面光源モデルで
 *   リアルタイム陰影付けし、本物の月の海・クレーター・ティコ／コペルニクス光条・地球照を忠実に再現する。
 * - リソース未ロード時（オフスクリーン単体テスト等）は多層 FBM＋760 個クレーターのプロシージャル生成へフォールバック。
 */
internal fun buildMoonPhaseBitmap(
    ageDays: Double,
    size: Int = 384,
    showEarthshine: Boolean = true,
    context: Context? = null,
    isDaytime: Boolean = false,
    isSouthernHemisphere: Boolean = false,
): Bitmap {
    val photoAlbedo = context?.let { MoonSurfaceTextureCache.loadAlbedo(it) } ?: MoonSurfaceTextureCache.cachedAlbedo
    if (photoAlbedo != null) {
        return renderPhotoMoonPhaseBitmap(
            albedoSource = photoAlbedo,
            ageDays = ageDays,
            size = size,
            showEarthshine = showEarthshine,
            isDaytime = isDaytime,
            isSouthernHemisphere = isSouthernHemisphere,
        )
    }
    return buildProceduralMoonPhaseBitmap(
        ageDays = ageDays,
        size = size,
        showEarthshine = showEarthshine,
        isSouthernHemisphere = isSouthernHemisphere,
    )
}

/**
 * 実写満月テクスチャを正確に球面太陽光モデル（Lommel-Seeliger＋境界斜光エンボス＋昼夜別大気散乱）で陰影付けする。
 */
private fun renderPhotoMoonPhaseBitmap(
    albedoSource: Bitmap,
    ageDays: Double,
    size: Int,
    showEarthshine: Boolean,
    isDaytime: Boolean = false,
    isSouthernHemisphere: Boolean = false,
): Bitmap {
    val scaled = if (albedoSource.width == size && albedoSource.height == size) {
        albedoSource
    } else {
        Bitmap.createScaledBitmap(albedoSource, size, size, true)
    }
    val srcPixels = IntArray(size * size)
    scaled.getPixels(srcPixels, 0, size, 0, 0, size, size)
    if (scaled !== albedoSource) {
        scaled.recycle()
    }

    // 輝度マップを作成し、ターミネーター沿いの微細な斜光ハイライトに活用する。
    val lumaMap = FloatArray(size * size)
    for (i in srcPixels.indices) {
        val c = srcPixels[i]
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        lumaMap[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
    }

    val half = (size - 1) / 2f
    val radius = half * 0.992f
    val phaseRad = (ageDays / 29.530588853) * 2.0 * PI
    val lx = (if (isSouthernHemisphere) -sin(phaseRad) else sin(phaseRad)).toFloat()
    val ly = -0.10f
    val lz = (-cos(phaseRad)).toFloat()
    val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
    val nxL = lx / lLen
    val nyL = ly / lLen
    val nzL = lz / lLen

    val outPixels = IntArray(size * size)
    for (py in 0 until size) {
        val ny = (py - half) / radius
        val pyUp = (py - 1).coerceAtLeast(0)
        val pyDn = (py + 1).coerceAtMost(size - 1)
        for (px in 0 until size) {
            val idx = py * size + px
            val c = srcPixels[idx]
            val srcA = ((c ushr 24) and 0xFF) / 255f
            if (srcA <= 0.004f) continue

            val nx = (px - half) / radius
            val distSq = nx * nx + ny * ny
            if (distSq > 1.03f) continue
            val dist = sqrt(distSq)
            val nz = sqrt((1.0f - distSq).coerceIn(0f, 1f))

            val sr = ((c ushr 16) and 0xFF) / 255f
            val sg = ((c ushr 8) and 0xFF) / 255f
            val sb = (c and 0xFF) / 255f

            // 太陽光ベクトルと球面法線の内積（満ち欠け境界線：昼間はさらに柔らかく大気へ溶かす）
            val baseNdl = nx * nxL + ny * nyL + nz * nzL
            val smoothLit = if (isDaytime) {
                smoothstep(-0.02f, 0.34f, baseNdl)
            } else {
                smoothstep(-0.05f, 0.26f, baseNdl)
            }

            // 境界帯のみ、実写輝度勾配からごく繊細なマイクロ凹凸エンボスを加えて斜光感を出す。
            val pxLt = (px - 1).coerceAtLeast(0)
            val pxRt = (px + 1).coerceAtMost(size - 1)
            val gx = lumaMap[py * size + pxRt] - lumaMap[py * size + pxLt]
            val gy = lumaMap[pyDn * size + px] - lumaMap[pyUp * size + px]
            val termZone = 1.0f - smoothstep(-0.02f, 0.42f, baseNdl)
            val microScale = if (isDaytime) 1.35f else 2.0f
            val microSlope = (-(gx * nxL + gy * nyL) * microScale * termZone).coerceIn(-0.18f, 0.20f)

            // Lommel-Seeliger 則ベースで実写満月の白飛びを防ぎつつ、鮮明な立体感を維持する。
            val litRaw = if (baseNdl > -0.02f) {
                val ndl = (baseNdl + 0.02f).coerceAtLeast(0f)
                (ndl / (ndl + nz * 0.50f + 0.16f)) * 1.48f
            } else {
                0f
            }
            val litFactor = ((litRaw * 0.72f + smoothstep(-0.02f, 0.85f, baseNdl) * 0.28f) + microSlope * smoothLit)
                .coerceIn(0f, 1.12f) * smoothLit

            // 空気遠近法:
            // - 昼間（isDaytime）: 大気のレイリー散乱が手前に厚く乗るため、暗い海ほど空へ溶け、明部も穏やかな青白〜白に整えて
            //   「白黒写真の切り抜き貼り付け」感を根絶する。
            // - 夜間: 暗い海に夜空の青藍を薄く取り込み、SCREEN 合成で自然に馴染ませる。
            val limb = 0.90f + 0.10f * sqrt(nz)
            val baseLuma = lumaMap[idx]
            val sunR: Float
            val sunG: Float
            val sunB: Float
            if (isDaytime) {
                // 昼の月はコントラストを少し抑え、SCREEN 合成でハイライトだけが青空に澄んで浮かぶよう調整。
                val softSr = (sr * 0.68f + 0.14f) * litFactor * limb * 0.86f
                val softSg = (sg * 0.70f + 0.15f) * litFactor * limb * 0.90f
                val softSb = (sb * 0.74f + 0.18f) * litFactor * limb * 0.98f
                sunR = softSr.coerceIn(0f, 1f)
                sunG = softSg.coerceIn(0f, 1f)
                sunB = softSb.coerceIn(0f, 1f)
            } else {
                val aerialMix = if (showEarthshine) 0.14f + (1.0f - baseLuma) * 0.18f else (0.14f + (1.0f - baseLuma) * 0.22f)
                val atmR = 0.78f
                val atmG = 0.86f
                val atmB = 1.00f
                sunR = (sr * litFactor * limb * 1.00f).let { it * (1f - aerialMix * 0.35f) + (it * atmR) * (aerialMix * 0.35f) }.coerceIn(0f, 1f)
                sunG = (sg * litFactor * limb * 1.00f).let { it * (1f - aerialMix * 0.28f) + (it * atmG) * (aerialMix * 0.28f) }.coerceIn(0f, 1f)
                sunB = (sb * litFactor * limb * 1.04f).let { it * (1f - aerialMix * 0.18f) + (it * atmB) * (aerialMix * 0.18f) }.coerceIn(0f, 1f)
            }

            // 地球照:
            // - 昼間は青空の散乱光が勝つため、影側は完全に空へ溶かす（円盤の輪郭線が出ない）。
            // - 夜間は極めて繊細な青灰の地球照のみ残し、縁で自然に消えるようにする。
            val esWeight = when {
                isDaytime -> 0.0f
                showEarthshine -> (0.065f + 0.025f * (1.0f - nz)) * (1.0f - smoothLit) * (1.0f - smoothstep(0.84f, 0.99f, dist))
                else -> (0.055f + 0.025f * (1.0f - nz)) * (1.0f - smoothLit) * (1.0f - smoothstep(0.86f, 0.99f, dist))
            }
            val esR = sr * esWeight * 0.58f
            val esG = sg * esWeight * 0.74f
            val esB = sb * esWeight * 1.10f

            val outR = (sunR + esR).coerceIn(0f, 1f)
            val outG = (sunG + esG).coerceIn(0f, 1f)
            val outB = (sunB + esB).coerceIn(0f, 1f)

            // 外周をソフトフェザーして切り抜き感・合成感を完全に排除する。
            val edgeFeather = 1.0f - smoothstep(0.92f, 0.998f, dist)
            val alphaFactor = when {
                isDaytime -> smoothLit * (0.20f + 0.80f * baseLuma)
                showEarthshine -> (0.12f + 0.88f * smoothLit)
                else -> (0.12f + 0.88f * smoothLit)
            }
            val outA = (srcA * edgeFeather * alphaFactor * 255f).toInt().coerceIn(0, 255)
            outPixels[idx] = (outA shl 24) or
                ((outR * 255f).toInt().coerceIn(0, 255) shl 16) or
                ((outG * 255f).toInt().coerceIn(0, 255) shl 8) or
                (outB * 255f).toInt().coerceIn(0, 255)
        }
    }

    return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
        setPixels(outPixels, 0, size, 0, 0, size, size)
    }
}

/** フォールバック用プロシージャル球面月面レンダラー（リソース未読込環境向け）。 */
private fun buildProceduralMoonPhaseBitmap(
    ageDays: Double,
    size: Int = 384,
    showEarthshine: Boolean = true,
    isSouthernHemisphere: Boolean = false,
): Bitmap {
    val half = size / 2f
    val r = half * 0.88f
    val pixels = IntArray(size * size)
    val heightMap = FloatArray(size * size)
    val mareMap = FloatArray(size * size)
    val albedoDetailMap = FloatArray(size * size)

    // 1) 月の海マスク・境界山脈・多層ロックハイトマップを生成
    for (py in 0 until size) {
        val ny = (py - half) / r
        for (px in 0 until size) {
            val nx = (px - half) / r
            if (nx * nx + ny * ny > 1.04f) continue
            val idx = py * size + px
            val mare = lunarMareMask(nx, ny)
            mareMap[idx] = mare

            // 海岸線（海と高地の境界）に急峻なアペニン山脈風の尾根ノイズを盛り上げる。
            val edgeBand = (4.0f * mare * (1.0f - mare)).coerceIn(0f, 1f)
            val ridges = moonRidged(nx * 10.5f + 2.1f, ny * 10.5f + 6.4f, 3)
            val relief = moonFbm(nx * 6.5f + 1.4f, ny * 6.5f + 4.9f, 4)
            val fineGrain = moonNoise2d(nx * 36.0f + 5.2f, ny * 36.0f + 1.7f) - 0.5f
            val microGrain = moonNoise2d(nx * 74.0f + 8.3f, ny * 74.0f + 2.9f) - 0.5f

            val highlandFactor = 1.0f - mare * 0.76f
            heightMap[idx] = (relief - 0.5f) * 0.34f * highlandFactor +
                edgeBand * ridges * 0.10f +
                fineGrain * 0.10f * highlandFactor +
                microGrain * 0.055f

            // アルベド用の細かな玄武岩斑模様・砂礫トーン変化を同時にキャッシュ
            val mareVar = (moonFbm(nx * 8.2f + 7.1f, ny * 8.2f + 2.3f, 4) - 0.5f) * 0.26f
            val highVar = (moonFbm(nx * 12.5f + 3.4f, ny * 12.5f + 9.2f, 4) - 0.5f) * 0.22f
            albedoDetailMap[idx] = mareVar * mare + highVar * (1.0f - mare)
        }
    }

    // 2) 平底＋急峻リム＋外側イジェクタ＋中央峰を備えた 760 個の衝突クレーターを彫り込む
    for (crater in MoonCraterSeeds) {
        val cxPx = half + crater.x * r
        val cyPx = half + crater.y * r
        val outerR = crater.radius * 1.46f * r
        val minX = (cxPx - outerR).toInt().coerceAtLeast(1)
        val maxX = (cxPx + outerR).toInt().coerceAtMost(size - 2)
        val minY = (cyPx - outerR).toInt().coerceAtLeast(1)
        val maxY = (cyPx + outerR).toInt().coerceAtMost(size - 2)
        val crPx = (crater.radius * r).coerceAtLeast(1.2f)
        for (py in minY..maxY) {
            val dy = (py - cyPx) / crPx
            for (px in minX..maxX) {
                val dx = (px - cxPx) / crPx
                val wobble = (moonNoise2d(px * 0.16f + crater.wobbleSeed, py * 0.16f) - 0.5f) * 0.10f
                val d = sqrt(dx * dx + dy * dy) + wobble
                if (d >= 1.44f) continue
                val idx = py * size + px
                // 月の海（玄武岩平原）は滑らか、高地はクレーター密集のメリハリを強調する。
                val mareSoften = 1.0f - mareMap[idx] * 0.72f
                var delta = when {
                    d < 0.72f -> {
                        val u = (d / 0.72f).coerceIn(0f, 1f)
                        val bowl = 1.0f - u * u * u * u
                        -0.17f * bowl * crater.depth * mareSoften
                    }
                    d < 0.96f -> {
                        val u = ((d - 0.72f) / 0.24f).coerceIn(0f, 1f)
                        val s = u * u * (3f - 2f * u)
                        (-0.17f + 0.27f * s) * crater.depth * mareSoften
                    }
                    else -> {
                        val u = ((d - 0.96f) / 0.48f).coerceIn(0f, 1f)
                        val falloff = (1.0f - u) * (1.0f - u)
                        0.10f * falloff * crater.depth * mareSoften
                    }
                }
                if (crater.hasCentralPeak && d < 0.20f) {
                    val pu = 1.0f - (d / 0.20f)
                    delta += 0.085f * pu * pu * crater.depth
                }
                heightMap[idx] += delta
                if (crater.ejectaBrightness > 0f && d in 0.80f..1.25f) {
                    albedoDetailMap[idx] += crater.ejectaBrightness * (1.0f - abs(d - 0.96f) / 0.30f).coerceIn(0f, 1f)
                }
            }
        }
    }

    // 光源方向（月齢 0..29.53 日に応じた正確な太陽光ベクトル）
    val phaseRad = (ageDays / 29.530588853) * 2.0 * PI
    val lx = (if (isSouthernHemisphere) -sin(phaseRad) else sin(phaseRad)).toFloat()
    val ly = -0.10f
    val lz = (-cos(phaseRad)).toFloat()
    val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
    val nxL = lx / lLen
    val nyL = ly / lLen
    val nzL = lz / lLen

    // 代表的な放射状光条（ティコ・コペルニクス・ケプラー風）の中心座標
    val rayCenters = arrayOf(
        floatArrayOf(-0.14f, 0.56f, 0.82f, 0.20f, 15f),  // ティコ風（南高地）
        floatArrayOf(-0.24f, -0.10f, 0.46f, 0.16f, 11f), // コペルニクス風（嵐の大洋縁）
        floatArrayOf(-0.54f, -0.08f, 0.30f, 0.12f, 9f),  // ケプラー風
    )
    val bumpStrength = 2.15f

    // 3) Lommel-Seeliger + Lambert ハイブリッド物理シェーディング
    for (py in 1 until size - 1) {
        val ny = (py - half) / r
        for (px in 1 until size - 1) {
            val nx = (px - half) / r
            val distSq = nx * nx + ny * ny
            if (distSq > 1.0f) continue
            val idx = py * size + px
            val nz = sqrt((1.0f - distSq).coerceAtLeast(0f))
            val edgeAa = ((1.0f - sqrt(distSq)) * r * 0.95f).coerceIn(0f, 1f)

            val mare = mareMap[idx]
            val hx = (heightMap[idx + 1] - heightMap[idx - 1]) * bumpStrength
            val hy = (heightMap[idx + size] - heightMap[idx - size]) * bumpStrength

            var bnx = nx - hx
            var bny = ny - hy
            var bnz = nz
            val bLen = sqrt(bnx * bnx + bny * bny + bnz * bnz).coerceAtLeast(0.001f)
            bnx /= bLen
            bny /= bLen
            bnz /= bLen

            val baseNdl = nx * nxL + ny * nyL + nz * nzL
            val bumpNdl = bnx * nxL + bny * nyL + bnz * nzL

            // ターミネーター（明暗境界線）を滑らかかつ引き締まった曲線でシェーディングする。
            val smoothLit = smoothstep(-0.04f, 0.22f, baseNdl)
            // 陰影強調を境界帯だけに絞り、明部中央のクレーターが黒い穴にならないよう調整。
            val termZone = 1.0f - smoothstep(0.0f, 0.34f, baseNdl)
            val lommel = if (bumpNdl > 0f) {
                (bumpNdl / (bumpNdl + nz * 0.65f + 0.20f)) * 1.48f
            } else {
                0f
            }
            val rawShade = (lommel * 0.72f + bumpNdl.coerceAtLeast(0f) * 0.38f)
            val termContrast = if (termZone > 0.01f) {
                val hardBump = smoothstep(-0.04f, 0.26f, bumpNdl)
                rawShade * (1.0f - termZone * 0.28f) + hardBump * 0.92f * (termZone * 0.28f)
            } else {
                rawShade
            }
            val lit = (termContrast * 0.86f + 0.14f * smoothstep(-0.02f, 0.90f, baseNdl)) * smoothLit

            // 放射状イジェクタ光条（ティコ・コペルニクス・ケプラー風）
            var rayBoost = 0f
            for (rc in rayCenters) {
                val dx = nx - rc[0]
                val dy = ny - rc[1]
                val d = sqrt(dx * dx + dy * dy)
                if (d < rc[2]) {
                    val ang = kotlin.math.atan2(dy, dx)
                    val wave = 0.5f + 0.5f * cos(ang * rc[4] + sin(ang * 5f + rc[0] * 12f) * 1.1f)
                    val streak = (wave * wave * wave * wave) * (1.0f - d / rc[2])
                    val core = (1.0f - d / 0.032f).coerceIn(0f, 1f) * 0.22f
                    rayBoost += streak * rc[3] + core
                }
            }

            // アルベド（高地は銀灰白、月の海は落ち着いた玄武岩スレート — 約 1.6 倍の上品な階調差）
            val microTex = (moonNoise2d(nx * 56f + 2.3f, ny * 56f + 7.4f) - 0.5f) * 0.10f
            val highlandAlbedo = 0.82f + albedoDetailMap[idx] + microTex + rayBoost
            val mareAlbedo = 0.50f + albedoDetailMap[idx] * 0.72f + microTex * 0.55f + rayBoost * 0.45f
            val albedo = (highlandAlbedo + (mareAlbedo - highlandAlbedo) * mare).coerceIn(0.36f, 0.98f)

            // 白飛びを防ぐソフトトーンマップ（ACES 風ロールオフ）
            val rawLit = (albedo * lit * (0.90f + 0.10f * sqrt(nz))).coerceAtLeast(0f)
            val toneMapped = (rawLit / (rawLit + 0.62f)) * 1.48f
            val litVal = toneMapped.coerceIn(0f, 0.95f)

            // カード背景になじむ冷たいミッドナイトブルーグレーの地球照（暗部で海が静かに透ける）
            val earthshine = if (showEarthshine) {
                (0.36f + 0.12f * (1.0f - nz)) * (1.0f - smoothLit)
            } else {
                0f
            }
            val esAlbedo = 0.76f + (albedo - 0.62f) * 0.46f
            val red = (litVal * 238f + earthshine * esAlbedo * 108f).toInt().coerceIn(0, 255)
            val green = (litVal * 241f + earthshine * esAlbedo * 122f).toInt().coerceIn(0, 255)
            val blue = (litVal * 252f + earthshine * esAlbedo * 168f).toInt().coerceIn(0, 255)
            val baseAlpha = if (showEarthshine) 1.0f else smoothLit
            val alpha = (baseAlpha * edgeAa * 255f).toInt().coerceIn(0, 255)
            pixels[idx] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
        }
    }

    return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, size, 0, 0, size, size)
    }
}

private fun buildRealisticMoonSprite(context: Context? = null, ageDays: Double = 8.4): Bitmap {
    // 背景夜空の月も実写満月テクスチャ＋現在の月齢で描画し、更待月カードと統一する。
    // 極端な新月付近だけは視認性を保つため、上弦寄りの地球照付きで描画する。
    val isNearNew = ageDays < 1.6 || ageDays > 27.9
    val displayAge = if (isNearNew) 3.2 else ageDays
    return buildMoonPhaseBitmap(
        ageDays = displayAge,
        size = 256,
        showEarthshine = false,
        context = context,
        isSouthernHemisphere = WeatherBackdropState.isSouthernHemisphere,
    )
}

/** 柔らかい雪片ボケ玉スプライト。 */
private fun buildSnowBokehSprite(): Bitmap {
    val size = 48
    val half = size / 2f
    return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
        val canvas = AndroidCanvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                half, half, half,
                intArrayOf(0xFFFFFFFF.toInt(), 0xB8E6F2FF.toInt(), 0x00FFFFFF),
                floatArrayOf(0f, 0.44f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(half, half, half, paint)
    }
}

/** 近景用の繊細な樹枝状 6 角氷結晶（デンドライト）スプライト。 */
private fun buildDendriteSnowCrystalSprite(): Bitmap {
    val size = 72
    val half = size / 2f
    val r = half * 0.86f
    return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
        val canvas = AndroidCanvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xF8FFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 6) {
            val angle = i * (PI / 3.0)
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            paint.strokeWidth = 2.5f
            canvas.drawLine(half, half, half + dx * r, half + dy * r, paint)

            // 2段階の繊細な樹枝（デンドライト）
            for ((posFrac, lenFrac, sw) in listOf(Triple(0.42f, 0.28f, 1.8f), Triple(0.68f, 0.22f, 1.4f))) {
                val mx = half + dx * r * posFrac
                val my = half + dy * r * posFrac
                paint.strokeWidth = sw
                for (side in listOf(-1, 1)) {
                    val bAngle = angle + side * (PI / 3.0)
                    canvas.drawLine(
                        mx, my,
                        mx + cos(bAngle).toFloat() * r * lenFrac,
                        my + sin(bAngle).toFloat() * r * lenFrac,
                        paint,
                    )
                }
            }
        }
    }
}
