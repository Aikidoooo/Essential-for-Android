package jp.essential.app.feature.weather

import kotlin.math.roundToInt

/** 天気画面で扱う都市情報。 */
data class WeatherCity(
    val name: String,
    val region: String,
    val latitude: Double,
    val longitude: Double,
    val countryCode: String = "",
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
)

/** 1日ごとの予報データ。 */
data class DailyForecastItem(
    val dateIso: String,
    val dayLabel: String,
    val weatherCode: Int,
    val maxTempC: Double,
    val minTempC: Double,
    val precipitationProbabilityMax: Int,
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
) {
    val condition: WeatherCondition get() = weatherConditionFromCode(weatherCode)
    val todayMaxTempC: Double get() = daily.firstOrNull()?.maxTempC ?: currentTempC
    val todayMinTempC: Double get() = daily.firstOrNull()?.minTempC ?: currentTempC
    val windDirectionLabel: String get() = compassDirectionLabel(windDirectionDegrees)
    val dewPointC: Double get() = computeDewPointC(currentTempC, humidityPercent)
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
 * 基準新月（2000-01-06T18:14:00Z）と朔望月（29.530588853日）から月齢・照度・日本の伝統月相名・
 * 次回の月の出／月の入の概算時刻を算出する。
 */
fun computeMoonPhaseInfo(epochMillis: Long, nowMinutesOfDay: Int? = null): MoonPhaseInfo {
    val synodicMonth = 29.530588853
    val referenceNewMoonMs = 947_182_440_000L // 2000-01-06T18:14:00Z
    val daysSince = (epochMillis - referenceNewMoonMs) / 86_400_000.0
    val age = ((daysSince % synodicMonth) + synodicMonth) % synodicMonth
    val phaseFraction = age / synodicMonth
    val illumination = ((1.0 - kotlin.math.cos(2.0 * kotlin.math.PI * phaseFraction)) * 0.5).toFloat().coerceIn(0f, 1f)

    val phaseLabel = when {
        age < 1.2 || age >= 28.8 -> "新月"
        age < 2.5 -> "二日月"
        age < 4.5 -> "三日月"
        age < 6.5 -> "五日月"
        age < 8.5 -> "上弦の月"
        age < 12.2 -> "十日夜の月"
        age < 13.6 -> "十三夜"
        age < 14.4 -> "小望月"
        age < 15.6 -> "満月"
        age < 16.6 -> "十六夜"
        age < 17.6 -> "立待月"
        age < 18.6 -> "居待月"
        age < 19.6 -> "寝待月"
        age < 20.8 -> "更待月"
        age < 23.6 -> "下弦の月"
        age < 26.8 -> "有明月"
        else -> "晦日"
    }

    // 月齢に基づく月の出・月の入の標準的な概算時刻（分単位）
    val riseMinutes = ((360 + (phaseFraction * 1440.0)).toInt()) % 1440
    val setMinutes = (riseMinutes + 720) % 1440
    val nowMin = nowMinutesOfDay ?: ((epochMillis / 60_000L + 540L) % 1440L).toInt()
    val toRise = (riseMinutes - nowMin + 1440) % 1440
    val toSet = (setMinutes - nowMin + 1440) % 1440
    val nextEventLabel = if (toSet <= toRise) {
        "月の入: %02d:%02d".format(setMinutes / 60, setMinutes % 60)
    } else {
        "月の出: %02d:%02d".format(riseMinutes / 60, riseMinutes % 60)
    }

    return MoonPhaseInfo(
        ageDays = age,
        illumination = illumination,
        phaseLabel = phaseLabel,
        nextEventLabel = nextEventLabel,
    )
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
