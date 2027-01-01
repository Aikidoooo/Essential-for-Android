package jp.essential.app.feature.weather

import kotlin.math.roundToInt

/** 天気画面で扱う都市情報。 */
data class WeatherCity(
    val name: String,
    val region: String,
    val latitude: Double,
    val longitude: Double,
    val countryCode: String = "",
    val isCurrentLocation: Boolean = false,
)

/** WMO天気コードから整理した表示用の天候種別。 */
enum class WeatherCondition(val label: String) {
    Clear("晴れ"),
    PartlyCloudy("晴れ時々曇り"),
    Cloudy("曇り"),
    Fog("霧"),
    Drizzle("霧雨"),
    Rain("雨"),
    Snow("雪"),
    Showers("にわか雨"),
    Thunderstorm("雷雨"),
}

/** 背景パレットを切り替える時間帯区分。 */
enum class SkyTimeOfDay {
    Dawn,
    Day,
    Dusk,
    Night,
}

/** 1時間ごとの予報データ。 */
data class HourlyForecastItem(
    val timeIso: String,
    val timeLabel: String,
    val temperatureC: Double,
    val precipitationProbability: Int,
    val weatherCode: Int,
    val isDay: Boolean,
    val windSpeedKmh: Double = 0.0,
    val precipitationMm: Double = 0.0,
)

/** 1日ごとの予報データ。 */
data class DailyForecastItem(
    val dateIso: String,
    val dayLabel: String,
    val weatherCode: Int,
    val maxTempC: Double,
    val minTempC: Double,
    val precipitationProbabilityMax: Int,
    val precipitationSumMm: Double = 0.0,
    val windSpeedMaxKmh: Double = 0.0,
)

/** 大気質（AQI）データ。 */
data class AirQualitySnapshot(
    val usAqi: Int,
    val pm25: Double,
    val pm10: Double,
    val ozone: Double,
    val nitrogenDioxide: Double,
) {
    val label: String
        get() = when {
            usAqi <= 50 -> "良好"
            usAqi <= 100 -> "中程度"
            usAqi <= 150 -> "やや不良"
            usAqi <= 200 -> "不良"
            else -> "非常に不良"
        }
}

/** 天文計算で求める月相・月齢・次回イベント情報。 */
data class MoonPhaseInfo(
    val ageDays: Double,
    val illumination: Float,
    val phaseLabel: String,
    val nextEventLabel: String,
    val nextEventTitle: String = "月の出",
    val nextEventTime: String = "",
    val daysUntilFullMoon: Int = 0,
    val isSouthernHemisphere: Boolean = false,
) {
    /** 「次の満月」表示用ラベル。 */
    val nextFullMoonLabel: String
        get() = when (daysUntilFullMoon) {
            0 -> "今日"
            1 -> "明日"
            else -> "$daysUntilFullMoon 日後"
        }
}

/** 気象警報・注意報の重要度区分。 */
enum class WeatherAlertSeverity {
    Emergency, // 特別警報
    Warning,   // 警報
    Advisory,  // 注意報
}

/** 地域に発表されている気象警報・注意報（優先度順にソートして表示する）。 */
data class WeatherAlertItem(
    val code: String,
    val title: String,
    val severity: WeatherAlertSeverity,
    val priority: Int,
    val reportDatetimeIso: String,
    val description: String,
    val publisher: String = "気象庁",
)

/** 画面に表示する天気スナップショット全体。 */
data class WeatherSnapshot(
    val city: WeatherCity,
    val currentTempC: Double,
    val apparentTempC: Double,
    val humidityPercent: Int,
    val windSpeedKmh: Double,
    val windDirectionDegrees: Int = 0,
    val pressureHpa: Double = 1013.0,
    val uvIndexMax: Double,
    val uvIndexNow: Double? = null,
    val precipitationProbabilityNow: Int,
    val weatherCode: Int,
    val isDay: Boolean,
    val currentTimeIso: String = "",
    val sunriseIso: String = "",
    val sunsetIso: String = "",
    val fetchedAtMillis: Long,
    val hourly: List<HourlyForecastItem>,
    val daily: List<DailyForecastItem>,
    val airQuality: AirQualitySnapshot? = null,
    val dataSource: String = "Open-Meteo",
    val visibilityKm: Double? = null,
    val todayPrecipitationMm: Double = 0.0,
    val tomorrowPrecipitationMm: Double = 0.0,
    val utcOffsetSeconds: Int? = null,
    val alerts: List<WeatherAlertItem> = emptyList(),
) {
    val condition: WeatherCondition get() = resolvedCondition()
    val todayMaxTempC: Double get() = daily.firstOrNull()?.maxTempC ?: currentTempC
    val todayMinTempC: Double get() = daily.firstOrNull()?.minTempC ?: currentTempC
    val windDirectionLabel: String get() = compassDirectionLabel(windDirectionDegrees)
    val dewPointC: Double get() = computeDewPointC(currentTempC, humidityPercent)

    /**
     * 現在時刻（現地タイムゾーン）に一致する 1 時間ごとの予報アイテムを返す。
     * 1 日の代表天気ではなく、現在の時間帯（1 時間単位）の天気へ追従させるために使用する。
     */
    fun resolveHourlyItemForNow(nowEpochMillis: Long = System.currentTimeMillis()): HourlyForecastItem? {
        if (hourly.isEmpty()) return null
        val zoneOffset = utcOffsetSeconds?.let { java.time.ZoneOffset.ofTotalSeconds(it) }
            ?: java.time.ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochMilli(nowEpochMillis))
        val localNow = java.time.Instant.ofEpochMilli(nowEpochMillis).atOffset(zoneOffset).toLocalDateTime()
        val hourKey = "%04d-%02d-%02dT%02d".format(
            localNow.year,
            localNow.monthValue,
            localNow.dayOfMonth,
            localNow.hour,
        )
        return hourly.firstOrNull { it.timeIso.startsWith(hourKey) } ?: hourly.firstOrNull()
    }

    /** 現在時刻の 1 時間予報に基づいた天候種別を返す（1 時間ごとの天気変化に追従）。 */
    fun resolvedCondition(nowEpochMillis: Long = System.currentTimeMillis()): WeatherCondition {
        val hourlyCode = resolveHourlyItemForNow(nowEpochMillis)?.weatherCode
        return weatherConditionFromCode(hourlyCode ?: weatherCode)
    }

    /**
     * キャッシュ取得時刻ではなく「現在の現地時刻」と日の出・日の入りから空の時間帯を算出する。
     * 昼に取得したキャッシュを夕方や夜に開いた直後でも、最初の 1 フレーム目から正しい時間帯を描画できる。
     */
    fun resolveSkyTimeOfDayNow(nowEpochMillis: Long = System.currentTimeMillis()): SkyTimeOfDay {
        val currentMin = resolveCurrentLocalMinutes(utcOffsetSeconds, nowEpochMillis)
        val sunriseMin = parseMinutesOfDay(sunriseIso)
        val sunsetMin = parseMinutesOfDay(sunsetIso)
        val hourlyIsDay = resolveHourlyItemForNow(nowEpochMillis)?.isDay
        val fallbackDay = hourlyIsDay ?: (currentMin in 360..1079)
        return resolveSkyTimeOfDay(currentMin, sunriseMin, sunsetMin, fallbackDay)
    }

    /** 現在の現地時刻に応じた太陽・月軌道の進行度（`dayProgress` / `nightProgress`）を返す。 */
    fun resolveCelestialProgress(nowEpochMillis: Long = System.currentTimeMillis()): Pair<Float, Float> {
        val currentMin = resolveCurrentLocalMinutes(utcOffsetSeconds, nowEpochMillis)
        val sunriseMin = parseMinutesOfDay(sunriseIso)
        val sunsetMin = parseMinutesOfDay(sunsetIso)
        val timeOfDay = resolveSkyTimeOfDayNow(nowEpochMillis)
        return computeCelestialProgress(currentMin, sunriseMin, sunsetMin, timeOfDay)
    }
}

/** マグヌス式で気温（℃）と相対湿度（%）から露点温度（℃）を算出する。 */
fun computeDewPointC(tempC: Double, humidityPercent: Int): Double {
    val rh = humidityPercent.coerceIn(1, 100) / 100.0
    val a = 17.625
    val b = 243.04
    val alpha = kotlin.math.ln(rh) + (a * tempC) / (b + tempC)
    return (b * alpha) / (a - alpha)
}

/** UV 指数の強度ラベルを返す。 */
fun uvIndexLabel(uvIndex: Double): String = when {
    uvIndex < 3.0 -> "弱い"
    uvIndex < 6.0 -> "中程度"
    uvIndex < 8.0 -> "強い"
    uvIndex < 11.0 -> "非常に強い"
    else -> "極端"
}

/** 視程（km）から簡潔な視界状態テキストを返す。 */
fun visibilityStatusLabel(visibilityKm: Double): String = when {
    visibilityKm >= 20.0 -> "視界は極めて良好です。"
    visibilityKm >= 10.0 -> "視界は良好です。"
    visibilityKm >= 4.0 -> "やや霞んでいます。"
    visibilityKm >= 1.0 -> "霞んでいます。"
    else -> "視界不良です。"
}

/**
 * 太陽・月の黄経および観測地（緯度・経度・現地UTCオフセット）から、
 * 月齢・輝面率・日本の伝統月相名・次の満月までの日数・観測地での実際の「月の出／月の入」時刻を算出する。
 */
fun computeMoonPhaseInfo(
    epochMillis: Long,
    nowMinutesOfDay: Int? = null,
    latitude: Double = 35.6762,
    longitude: Double = 139.6503,
    utcOffsetSeconds: Int? = null,
): MoonPhaseInfo {
    val synodicMonth = 29.530588853
    val jd = epochMillis / 86_400_000.0 + 2440587.5
    val d = jd - 2451545.0

    // 太陽・月の黄経（度）を簡約天文計算で算出
    val sunLon = computeSunEclipticLongitudeDeg(d)
    val moonPos = computeMoonEquatorialAndEcliptic(d)
    val elongationDeg = normalizeDegrees(moonPos.eclipticLonDeg - sunLon)
    val elongationRad = Math.toRadians(elongationDeg)

    val illumination = ((1.0 - kotlin.math.cos(elongationRad)) * 0.5).toFloat().coerceIn(0f, 1f)
    val age = (elongationDeg / 360.0) * synodicMonth

    val phaseLabel = when {
        age < 1.0 || age >= 28.8 -> "新月"
        age < 2.2 -> "二日月"
        age < 4.2 -> "三日月"
        age < 6.4 -> "五日月"
        age < 8.5 -> "上弦の月"
        age < 10.8 -> "十日夜の月"
        age < 12.6 -> "十二夜"
        age < 13.7 -> "十三夜"
        age < 14.5 -> "小望月"
        age < 15.6 -> "満月"
        age < 16.6 -> "十六夜"
        age < 17.6 -> "立待月"
        age < 18.6 -> "居待月"
        age < 19.6 -> "寝待月"
        age < 20.8 -> "更待月"
        age < 23.4 -> "下弦の月"
        age < 25.8 -> "有明月"
        age < 27.6 -> "二十六夜"
        else -> "晦日月"
    }

    // 次の満月（黄経差 180°）までの残り日数
    val degToFull = normalizeDegrees(180.0 - elongationDeg)
    val daysUntilFullMoon = if (degToFull <= 6.0 || degToFull >= 354.0) {
        0
    } else {
        kotlin.math.ceil((degToFull / 360.0) * synodicMonth).toInt().coerceIn(1, 29)
    }

    // 観測地の緯度・経度・現地UTCオフセットに基づき、現在時刻以降の最初の月の出／月の入を地平高度交差から探索
    val resolvedOffsetSec = utcOffsetSeconds ?: ((longitude / 15.0).roundToInt() * 3600)
    val nextEvent = findNextMoonRiseOrSet(
        startEpochMillis = epochMillis,
        latitude = latitude,
        longitude = longitude,
        utcOffsetSeconds = resolvedOffsetSec,
    )
    val (nextEventTitle, nextEventTime) = if (nextEvent != null) {
        nextEvent
    } else {
        // 極夜・白夜等で 26 時間以内に地平線と交差しない場合のフォールバック
        val phaseFraction = age / synodicMonth
        val riseMinutes = ((360 + (phaseFraction * 1440.0)).toInt()) % 1440
        val setMinutes = (riseMinutes + 720) % 1440
        val nowMin = nowMinutesOfDay
            ?: ((((epochMillis / 60_000L) + (resolvedOffsetSec / 60L)) % 1440L + 1440L) % 1440L).toInt()
        val toRise = (riseMinutes - nowMin + 1440) % 1440
        val toSet = (setMinutes - nowMin + 1440) % 1440
        if (toSet <= toRise) {
            "月の入" to "%02d:%02d".format(setMinutes / 60, setMinutes % 60)
        } else {
            "月の出" to "%02d:%02d".format(riseMinutes / 60, riseMinutes % 60)
        }
    }
    val nextEventLabel = "$nextEventTitle: $nextEventTime"

    return MoonPhaseInfo(
        ageDays = age,
        illumination = illumination,
        phaseLabel = phaseLabel,
        nextEventLabel = nextEventLabel,
        nextEventTitle = nextEventTitle,
        nextEventTime = nextEventTime,
        daysUntilFullMoon = daysUntilFullMoon,
        isSouthernHemisphere = latitude < 0.0,
    )
}

/** 月の黄道座標・赤道座標を保持する内部構造体。 */
private data class MoonCoordinates(
    val eclipticLonDeg: Double,
    val raRad: Double,
    val decRad: Double,
)

private fun normalizeDegrees(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

/** J2000.0 からの経過日数 d に対する太陽の黄経（度）を算出する。 */
private fun computeSunEclipticLongitudeDeg(d: Double): Double {
    val g = Math.toRadians(normalizeDegrees(357.5291 + 0.98560028 * d))
    val q = normalizeDegrees(280.459 + 0.98564736 * d)
    return normalizeDegrees(q + 1.915 * kotlin.math.sin(g) + 0.020 * kotlin.math.sin(2.0 * g))
}

/** J2000.0 からの経過日数 d に対する月の黄経・赤経・赤緯を算出する。 */
private fun computeMoonEquatorialAndEcliptic(d: Double): MoonCoordinates {
    val l0 = normalizeDegrees(218.3164 + 13.176396 * d) // 平均黄経
    val m = Math.toRadians(normalizeDegrees(134.9634 + 13.064993 * d)) // 平均近点角
    val f = Math.toRadians(normalizeDegrees(93.2721 + 13.229350 * d)) // 緯度引数
    val dElong = Math.toRadians(normalizeDegrees(297.8502 + 12.190749 * d)) // 平均離角

    // 主要摂動項（中心差・出差・二均差・黄緯）を含む高精度黄道座標
    val lonDeg = normalizeDegrees(
        l0 +
            6.289 * kotlin.math.sin(m) +
            1.274 * kotlin.math.sin(2.0 * dElong - m) +
            0.658 * kotlin.math.sin(2.0 * dElong) +
            0.214 * kotlin.math.sin(2.0 * m),
    )
    val latDeg = 5.128 * kotlin.math.sin(f) + 0.280 * kotlin.math.sin(m + f)

    val lonRad = Math.toRadians(lonDeg)
    val latRad = Math.toRadians(latDeg)
    val oblRad = Math.toRadians(23.4393 - 0.0000003563 * d)

    val sinLon = kotlin.math.sin(lonRad)
    val cosLon = kotlin.math.cos(lonRad)
    val sinLat = kotlin.math.sin(latRad)
    val cosLat = kotlin.math.cos(latRad)
    val sinObl = kotlin.math.sin(oblRad)
    val cosObl = kotlin.math.cos(oblRad)

    val raRad = kotlin.math.atan2(sinLon * cosObl - kotlin.math.tan(latRad) * sinObl, cosLon)
    val decRad = kotlin.math.asin((sinLat * cosObl + cosLat * sinObl * sinLon).coerceIn(-1.0, 1.0))
    return MoonCoordinates(eclipticLonDeg = lonDeg, raRad = raRad, decRad = decRad)
}

/** 指定時刻・観測地（緯度・経度）での月の真高度（度）を算出する。 */
private fun computeMoonAltitudeDeg(epochMillis: Long, latitude: Double, longitude: Double): Double {
    val jd = epochMillis / 86_400_000.0 + 2440587.5
    val d = jd - 2451545.0
    val moon = computeMoonEquatorialAndEcliptic(d)

    // グリニッジ平均恒星時（度）＋観測地経度 → 地方恒星時
    val gmstDeg = normalizeDegrees(280.46061837 + 360.98564736629 * d)
    val lstRad = Math.toRadians(normalizeDegrees(gmstDeg + longitude))
    val hourAngle = lstRad - moon.raRad

    val latRad = Math.toRadians(latitude)
    val sinAlt = (kotlin.math.sin(latRad) * kotlin.math.sin(moon.decRad) +
        kotlin.math.cos(latRad) * kotlin.math.cos(moon.decRad) * kotlin.math.cos(hourAngle)).coerceIn(-1.0, 1.0)
    return Math.toDegrees(kotlin.math.asin(sinAlt))
}

/**
 * 現在時刻から 26 時間先まで 10 分刻みで月の地平高度をスキャンし、
 * 最初に訪れる「月の出」または「月の入」の現地時刻（HH:mm）を二分探索で求める。
 */
private fun findNextMoonRiseOrSet(
    startEpochMillis: Long,
    latitude: Double,
    longitude: Double,
    utcOffsetSeconds: Int,
): Pair<String, String>? {
    // 月の地平視差（約 +0.95°）と大気差・視半径（約 -0.83°）を合わせた見かけ地平高度基準（約 +0.125°）
    val horizonDeg = 0.125
    val stepMs = 10L * 60L * 1000L
    val maxSteps = 26 * 6 // 26時間分

    var prevTime = startEpochMillis
    var prevVal = computeMoonAltitudeDeg(prevTime, latitude, longitude) - horizonDeg

    for (step in 1..maxSteps) {
        val currTime = startEpochMillis + step * stepMs
        val currVal = computeMoonAltitudeDeg(currTime, latitude, longitude) - horizonDeg
        if ((prevVal < 0.0 && currVal >= 0.0) || (prevVal >= 0.0 && currVal < 0.0)) {
            val isRise = prevVal < 0.0 && currVal >= 0.0
            var lo = prevTime
            var hi = currTime
            var loVal = prevVal
            // 6 回二分探索（10分 / 64 ≒ 9秒精度）
            repeat(6) {
                val mid = (lo + hi) / 2L
                val midVal = computeMoonAltitudeDeg(mid, latitude, longitude) - horizonDeg
                if ((loVal < 0.0 && midVal < 0.0) || (loVal >= 0.0 && midVal >= 0.0)) {
                    lo = mid
                    loVal = midVal
                } else {
                    hi = mid
                }
            }
            val eventUtcMs = (lo + hi) / 2L
            val localTotalMinutes = ((((eventUtcMs + 30_000L) / 60_000L) + (utcOffsetSeconds / 60L)) % 1440L + 1440L) % 1440L
            val hh = (localTotalMinutes / 60L).toInt()
            val mm = (localTotalMinutes % 60L).toInt()
            val title = if (isRise) "月の出" else "月の入"
            return title to "%02d:%02d".format(hh, mm)
        }
        prevTime = currTime
        prevVal = currVal
    }
    return null
}

/** WMO天気コードを表示用カテゴリへ変換する。 */
fun weatherConditionFromCode(code: Int): WeatherCondition = when (code) {
    0 -> WeatherCondition.Clear
    1, 2 -> WeatherCondition.PartlyCloudy
    3 -> WeatherCondition.Cloudy
    45, 48 -> WeatherCondition.Fog
    51, 53, 55, 56, 57 -> WeatherCondition.Drizzle
    61, 63, 65, 66, 67 -> WeatherCondition.Rain
    71, 73, 75, 77, 85, 86 -> WeatherCondition.Snow
    80, 81, 82 -> WeatherCondition.Showers
    95, 96, 99 -> WeatherCondition.Thunderstorm
    else -> WeatherCondition.Cloudy
}

/** 風向角度（0..360°）を 8 方位の日本語表記へ変換する。 */
fun compassDirectionLabel(degrees: Int): String {
    val normalized = ((degrees % 360) + 360) % 360
    val labels = arrayOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
    val index = ((normalized + 22.5) / 45.0).toInt() % 8
    return labels[index]
}

/** 指定エポック時刻における対象都市（`utcOffsetSeconds`）の現地経過分数（0..1439）を返す。 */
fun resolveCurrentLocalMinutes(
    utcOffsetSeconds: Int?,
    nowEpochMillis: Long = System.currentTimeMillis(),
): Int {
    val zoneOffset = utcOffsetSeconds?.let { java.time.ZoneOffset.ofTotalSeconds(it) }
        ?: java.time.ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochMilli(nowEpochMillis))
    val localTime = java.time.Instant.ofEpochMilli(nowEpochMillis).atOffset(zoneOffset).toLocalTime()
    return localTime.hour * 60 + localTime.minute
}

/** 時刻（分）と日の出・日の入り（分）から太陽・月の軌道進行度（`dayProgress` / `nightProgress`）を算出する。 */
fun computeCelestialProgress(
    currentMinutes: Int,
    sunriseMinutes: Int?,
    sunsetMinutes: Int?,
    timeOfDay: SkyTimeOfDay,
): Pair<Float, Float> {
    val sRise = sunriseMinutes ?: 390
    val sSet = sunsetMinutes ?: 1020
    val daySpan = (sSet - sRise).coerceAtLeast(1)
    val dayProg = ((currentMinutes - sRise).toFloat() / daySpan).coerceIn(0f, 1f)
    val nightLen = ((1440 - sSet) + sRise).coerceAtLeast(1)
    val nightElapsed = if (currentMinutes >= sSet) currentMinutes - sSet else (1440 - sSet) + currentMinutes
    val nightProg = (nightElapsed.toFloat() / nightLen).coerceIn(0f, 1f)
    val resolvedDayProg = when (timeOfDay) {
        SkyTimeOfDay.Dawn -> if (currentMinutes < sRise) 0.02f else dayProg
        SkyTimeOfDay.Dusk -> if (currentMinutes > sSet) 0.98f else dayProg
        else -> dayProg
    }
    return resolvedDayProg to nightProg
}

/** 時刻（分）と日の出・日の入り（分）から空の時間帯を判定する。 */
fun resolveSkyTimeOfDay(
    currentMinutes: Int,
    sunriseMinutes: Int?,
    sunsetMinutes: Int?,
    isDayFallback: Boolean,
): SkyTimeOfDay {
    if (sunriseMinutes == null || sunsetMinutes == null || sunriseMinutes >= sunsetMinutes) {
        return when {
            currentMinutes in 300..419 -> SkyTimeOfDay.Dawn
            currentMinutes in 1020..1139 -> SkyTimeOfDay.Dusk
            isDayFallback -> SkyTimeOfDay.Day
            else -> SkyTimeOfDay.Night
        }
    }
    return when {
        currentMinutes in (sunriseMinutes - 45)..(sunriseMinutes + 50) -> SkyTimeOfDay.Dawn
        currentMinutes in (sunsetMinutes - 50)..(sunsetMinutes + 45) -> SkyTimeOfDay.Dusk
        currentMinutes in (sunriseMinutes + 51) until (sunsetMinutes - 50) -> SkyTimeOfDay.Day
        else -> SkyTimeOfDay.Night
    }
}

/** `yyyy-MM-ddTHH:mm` 文字列から当日の経過分数（0..1439）を抽出する。 */
fun parseMinutesOfDay(iso: String): Int? {
    val timePart = iso.substringAfter('T', "")
    if (timePart.length < 5) return null
    val hour = timePart.substring(0, 2).toIntOrNull() ?: return null
    val minute = timePart.substring(3, 5).toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour * 60 + minute
}

/** `yyyy-MM-ddTHH:mm` 文字列から `HH:mm` 表記を抽出する。 */
fun formatClockTime(iso: String, fallback: String = "--:--"): String {
    val timePart = iso.substringAfter('T', "")
    return if (timePart.length >= 5) timePart.take(5) else fallback
}

/** 気温表示用に丸めた整数文字列を返す。 */
fun formatDegree(tempC: Double): String = "${tempC.roundToInt()}°"

/** GPS権限なしで即利用できるよう用意する主要都市プリセット。 */
val WeatherPresetCities: List<WeatherCity> = listOf(
    WeatherCity("東京", "東京都", 35.6762, 139.6503, "JP"),
    WeatherCity("横浜", "神奈川県", 35.4437, 139.6380, "JP"),
    WeatherCity("大阪", "大阪府", 34.6937, 135.5023, "JP"),
    WeatherCity("名古屋", "愛知県", 35.1815, 136.9066, "JP"),
    WeatherCity("札幌", "北海道", 43.0618, 141.3545, "JP"),
    WeatherCity("仙台", "宮城県", 38.2682, 140.8694, "JP"),
    WeatherCity("京都", "京都府", 35.0116, 135.7681, "JP"),
    WeatherCity("広島", "広島県", 34.3853, 132.4553, "JP"),
    WeatherCity("福岡", "福岡県", 33.5902, 130.4017, "JP"),
    WeatherCity("那覇", "沖縄県", 26.2124, 127.6809, "JP"),
)
