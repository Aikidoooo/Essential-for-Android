package jp.essential.app.feature.weather

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Open-Meteo API から天気・大気質・都市候補を取得し、ローカルへキャッシュするリポジトリ。 */
class WeatherRepository(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 保存済みの選択都市を返す（未設定時は東京）。 */
    fun loadSelectedCity(): WeatherCity {
        val raw = preferences.getString(KEY_SELECTED_CITY, null) ?: return WeatherPresetCities.first()
        return runCatching { decodeCity(JSONObject(raw)) }.getOrElse { WeatherPresetCities.first() }
    }

    /** 選択都市を永続化する。 */
    fun saveSelectedCity(city: WeatherCity) {
        preferences.edit().putString(KEY_SELECTED_CITY, encodeCity(city).toString()).apply()
    }

    /** 前回取得済みの天気スナップショットをキャッシュから読み込む。 */
    fun loadCachedSnapshot(city: WeatherCity): WeatherSnapshot? {
        val raw = preferences.getString(cacheKey(city), null) ?: return null
        return runCatching { decodeCachedSnapshot(JSONObject(raw)) }.getOrNull()
    }

    /**
     * 最新の天気と大気質を取得し、成功時はキャッシュへ保存する。
     * 日本国内は気象庁（予報＋アメダス実況）を正本とし、海外は Open-Meteo を使用する。
     */
    suspend fun fetchWeather(city: WeatherCity): Result<WeatherSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val useJma = isInJapan(city)
            coroutineScope {
                val forecastDeferred = async { httpGet(buildForecastUrl(city)) }
                val aqiDeferred = async {
                    runCatching { parseAirQualityJson(httpGet(buildAirQualityUrl(city))) }.getOrNull()
                }
                val jmaDeferred = if (useJma) {
                    async { runCatching { fetchJmaOverlay(city) }.getOrNull() }
                } else null

                val forecastBody = forecastDeferred.await()
                val airQuality = aqiDeferred.await()
                val baseSnapshot = parseWeatherForecastJson(city, forecastBody, System.currentTimeMillis())
                    .copy(airQuality = airQuality)

                val jmaOverlay = jmaDeferred?.await()
                val merged = if (jmaOverlay != null) {
                    mergeWithJma(baseSnapshot, jmaOverlay.first, jmaOverlay.second)
                } else {
                    baseSnapshot.copy(dataSource = "Open-Meteo")
                }

                preferences.edit().putString(cacheKey(city), encodeCachedSnapshot(merged).toString()).apply()
                merged
            }
        }
    }

    /** 座標から最寄りの都市情報（国コード付き）を解決する。 */
    suspend fun resolveCityFromCoordinates(latitude: Double, longitude: Double): WeatherCity = withContext(Dispatchers.IO) {
        // まず日本範囲内か簡易判定し、日本ならプリセットとの距離も参考に名称を付ける。
        val likelyJapan = latitude in 20.0..46.0 && longitude in 122.0..154.5
        val nearestPreset = WeatherPresetCities.minByOrNull { preset ->
            val dy = preset.latitude - latitude
            val dx = preset.longitude - longitude
            kotlin.math.hypot(dx, dy)
        }
        val isNearPreset = nearestPreset != null &&
            kotlin.math.hypot(nearestPreset.latitude - latitude, nearestPreset.longitude - longitude) < 0.25
        if (isNearPreset && nearestPreset != null) {
            return@withContext nearestPreset
        }
        if (likelyJapan) {
            val office = JmaOfficePoints.minByOrNull { point ->
                kotlin.math.hypot(point.latitude - latitude, point.longitude - longitude)
            }
            return@withContext WeatherCity(
                name = office?.name ?: "現在地",
                region = "日本",
                latitude = latitude,
                longitude = longitude,
                countryCode = "JP",
            )
        }
        WeatherCity(
            name = "現在地",
            region = "%.2f, %.2f".format(Locale.US, latitude, longitude),
            latitude = latitude,
            longitude = longitude,
            countryCode = "",
        )
    }

    private suspend fun fetchJmaOverlay(city: WeatherCity): Pair<JmaForecastData?, JmaAmedasObservation?> =
        coroutineScope {
            val officeCode = findNearestJmaOfficeCode(city.latitude, city.longitude)
            val forecastDeferred = async {
                runCatching {
                    parseJmaForecastJson(httpGet("https://www.jma.go.jp/bosai/forecast/data/forecast/$officeCode.json"))
                }.getOrNull()
            }
            val observationDeferred = async {
                runCatching {
                    val latestTime = httpGet("https://www.jma.go.jp/bosai/amedas/data/latest_time.txt").trim()
                    val station = resolveNearestAmedasStation(city.latitude, city.longitude) ?: return@runCatching null
                    val pointUrl = buildJmaAmedasPointUrl(station.stationId, latestTime) ?: return@runCatching null
                    parseJmaAmedasPointJson(httpGet(pointUrl))
                }.getOrNull()
            }
            val forecast = forecastDeferred.await()
            val observation = observationDeferred.await()
            if (forecast == null && observation == null) error("気象庁データを取得できませんでした")
            forecast to observation
        }

    private fun resolveNearestAmedasStation(latitude: Double, longitude: Double): JmaAmedasStation? {
        // 主要都市の近くであれば即座に既知観測所を使う。
        val quick = findNearestAmedasStation(latitude, longitude, JmaMajorStations)
        if (quick != null && kotlin.math.hypot(quick.latitude - latitude, quick.longitude - longitude) < 0.25) {
            return quick
        }
        val stations = loadOrFetchAmedasTable()
        return findNearestAmedasStation(latitude, longitude, stations.ifEmpty { JmaMajorStations })
    }

    private fun loadOrFetchAmedasTable(): List<JmaAmedasStation> {
        val now = System.currentTimeMillis()
        val cachedRaw = preferences.getString(KEY_AMEDAS_TABLE, null)
        val cachedAt = preferences.getLong(KEY_AMEDAS_TABLE_AT, 0L)
        if (cachedRaw != null && (now - cachedAt) < 7L * 24L * 60L * 60L * 1000L) {
            val parsed = runCatching { parseJmaAmedasTableJson(cachedRaw) }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) return parsed
        }
        val fetched = runCatching {
            httpGet("https://www.jma.go.jp/bosai/amedas/const/amedastable.json")
        }.getOrNull() ?: return cachedRaw?.let { runCatching { parseJmaAmedasTableJson(it) }.getOrNull() }.orEmpty()
        val parsed = runCatching { parseJmaAmedasTableJson(fetched) }.getOrDefault(emptyList())
        if (parsed.isNotEmpty()) {
            preferences.edit()
                .putString(KEY_AMEDAS_TABLE, fetched)
                .putLong(KEY_AMEDAS_TABLE_AT, now)
                .apply()
        }
        return parsed
    }

    /** 都市名で候補を検索する（日本語優先・最大10件）。 */
    suspend fun searchCities(query: String): Result<List<WeatherCity>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext Result.success(WeatherPresetCities)
        runCatching {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=10&language=ja&format=json"
            val body = httpGet(url)
            parseGeocodingJson(body)
        }
    }

    private fun cacheKey(city: WeatherCity): String =
        "snapshot_${"%.2f".format(Locale.US, city.latitude)}_${"%.2f".format(Locale.US, city.longitude)}"

    private fun httpGet(urlString: String): String {
        val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "EssentialAndroid/Weather")
        }
        return try {
            val status = connection.responseCode
            if (status !in 200..299) error("天気データの取得に失敗しました ($status)")
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val PREFS_NAME = "weather_prefs"
        private const val KEY_SELECTED_CITY = "selected_city"
        private const val KEY_AMEDAS_TABLE = "jma_amedas_table"
        private const val KEY_AMEDAS_TABLE_AT = "jma_amedas_table_at"
    }
}

/** 気象庁の予報＋アメダス実況を優先し、欠ける補助項目だけベース（Open-Meteo）から補完する。 */
internal fun mergeWithJma(
    base: WeatherSnapshot,
    forecast: JmaForecastData?,
    observation: JmaAmedasObservation?,
): WeatherSnapshot {
    val jmaWeatherCode = forecast?.todayWeatherCode?.let { mapJmaWeatherCodeToWmo(it) } ?: base.weatherCode
    val mergedDaily = if (forecast != null && forecast.dailyItems.isNotEmpty()) {
        forecast.dailyItems.mapIndexed { idx, jmaDay ->
            val fallback = base.daily.getOrNull(idx)
            jmaDay.copy(
                maxTempC = if (idx == 0) observation?.maxTempC ?: jmaDay.maxTempC else jmaDay.maxTempC,
                minTempC = if (idx == 0) observation?.minTempC ?: jmaDay.minTempC else jmaDay.minTempC,
                precipitationProbabilityMax = if (jmaDay.precipitationProbabilityMax == 0 && fallback != null) {
                    fallback.precipitationProbabilityMax
                } else jmaDay.precipitationProbabilityMax,
            )
        }
    } else base.daily

    return base.copy(
        currentTempC = observation?.tempC ?: base.currentTempC,
        humidityPercent = observation?.humidityPercent ?: base.humidityPercent,
        pressureHpa = observation?.pressureHpa ?: base.pressureHpa,
        windSpeedKmh = observation?.windSpeedKmh ?: base.windSpeedKmh,
        windDirectionDegrees = observation?.windDirectionDegrees ?: base.windDirectionDegrees,
        weatherCode = jmaWeatherCode,
        precipitationProbabilityNow = forecast?.currentPopPercent ?: base.precipitationProbabilityNow,
        daily = mergedDaily,
        dataSource = "気象庁",
    )
}

/** 予報APIのURLを組み立てる。 */
internal fun buildForecastUrl(city: WeatherCity): String {
    val lat = "%.4f".format(Locale.US, city.latitude)
    val lon = "%.4f".format(Locale.US, city.longitude)
    return "https://api.open-meteo.com/v1/forecast" +
        "?latitude=$lat&longitude=$lon" +
        "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,weather_code,wind_speed_10m,wind_direction_10m,pressure_msl,visibility" +
        "&hourly=temperature_2m,precipitation_probability,weather_code,is_day,wind_speed_10m,uv_index" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min,uv_index_max,precipitation_probability_max,precipitation_sum,sunrise,sunset" +
        "&timezone=auto&forecast_days=7"
}

/** 大気質API（AQI）のURLを組み立てる。 */
internal fun buildAirQualityUrl(city: WeatherCity): String {
    val lat = "%.4f".format(Locale.US, city.latitude)
    val lon = "%.4f".format(Locale.US, city.longitude)
    return "https://air-quality-api.open-meteo.com/v1/air-quality" +
        "?latitude=$lat&longitude=$lon" +
        "&current=us_aqi,pm2_5,pm10,ozone,nitrogen_dioxide"
}

/** Open-Meteo 予報JSONをアプリ用モデルへ変換する。 */
internal fun parseWeatherForecastJson(
    city: WeatherCity,
    jsonString: String,
    fetchedAtMillis: Long,
): WeatherSnapshot {
    val root = WeatherJsonParser.parseObject(jsonString)
    val current = root["current"].asJsonObject() ?: error("current が見つかりません")
    val currentTimeRaw = current["time"].asJsonString()
    val currentTemp = current["temperature_2m"].asJsonDouble() ?: error("temperature_2m が見つかりません")
    val apparentTemp = current["apparent_temperature"].asJsonDouble() ?: currentTemp
    val humidity = (current["relative_humidity_2m"].asJsonInt() ?: 0).coerceIn(0, 100)
    val windSpeed = (current["wind_speed_10m"].asJsonDouble() ?: 0.0).coerceAtLeast(0.0)
    val windDirection = ((current["wind_direction_10m"].asJsonInt() ?: 0) % 360 + 360) % 360
    val pressureHpa = (current["pressure_msl"].asJsonDouble() ?: 1013.0).coerceIn(870.0, 1085.0)
    val visibilityKm = current["visibility"].asJsonDouble()?.let { (it / 1000.0).coerceAtLeast(0.0) }
    val weatherCode = current["weather_code"].asJsonInt() ?: 0
    val isDay = (current["is_day"].asJsonInt() ?: 1) == 1

    val hourlyObj = root["hourly"].asJsonObject()
    val hourlyItems = mutableListOf<HourlyForecastItem>()
    var currentPrecipProb = 0
    var uvIndexNow: Double? = null
    if (hourlyObj != null) {
        val times = hourlyObj["time"].asJsonArray()
        val temps = hourlyObj["temperature_2m"].asJsonArray()
        val probs = hourlyObj["precipitation_probability"].asJsonArray()
        val codes = hourlyObj["weather_code"].asJsonArray()
        val days = hourlyObj["is_day"].asJsonArray()
        val winds = hourlyObj["wind_speed_10m"].asJsonArray()
        val uvsHourly = hourlyObj["uv_index"].asJsonArray()

        val currentHourKey = currentTimeRaw.take(13)
        var startIndex = 0
        if (currentHourKey.isNotEmpty()) {
            val found = times.indexOfFirst { it.asJsonString().startsWith(currentHourKey) }
            if (found >= 0) startIndex = found
        }
        currentPrecipProb = (probs.getOrNull(startIndex).asJsonInt() ?: 0).coerceIn(0, 100)
        uvIndexNow = uvsHourly.getOrNull(startIndex).asJsonDouble()?.coerceAtLeast(0.0)
            ?.let { if (!isDay) 0.0 else it }

        val endIndex = minOf(times.size, startIndex + 24)
        for (i in startIndex until endIndex) {
            val iso = times[i].asJsonString()
            val label = if (i == startIndex) "現在" else formatHourLabel(iso)
            hourlyItems += HourlyForecastItem(
                timeIso = iso,
                timeLabel = label,
                temperatureC = temps.getOrNull(i).asJsonDouble() ?: currentTemp,
                precipitationProbability = (probs.getOrNull(i).asJsonInt() ?: 0).coerceIn(0, 100),
                weatherCode = codes.getOrNull(i).asJsonInt() ?: weatherCode,
                isDay = (days.getOrNull(i).asJsonInt() ?: if (isDay) 1 else 0) == 1,
                windSpeedKmh = (winds.getOrNull(i).asJsonDouble() ?: windSpeed).coerceAtLeast(0.0),
            )
        }
    }

    val dailyObj = root["daily"].asJsonObject()
    val dailyItems = mutableListOf<DailyForecastItem>()
    var uvIndexMax = 0.0
    var sunriseIso = ""
    var sunsetIso = ""
    var todayPrecipMm = 0.0
    var tomorrowPrecipMm = 0.0
    if (dailyObj != null) {
        val dates = dailyObj["time"].asJsonArray()
        val maxTemps = dailyObj["temperature_2m_max"].asJsonArray()
        val minTemps = dailyObj["temperature_2m_min"].asJsonArray()
        val codes = dailyObj["weather_code"].asJsonArray()
        val uvs = dailyObj["uv_index_max"].asJsonArray()
        val precipMax = dailyObj["precipitation_probability_max"].asJsonArray()
        val precipSum = dailyObj["precipitation_sum"].asJsonArray()
        val sunrises = dailyObj["sunrise"].asJsonArray()
        val sunsets = dailyObj["sunset"].asJsonArray()

        uvIndexMax = (uvs.getOrNull(0).asJsonDouble() ?: 0.0).coerceAtLeast(0.0)
        todayPrecipMm = (precipSum.getOrNull(0).asJsonDouble() ?: 0.0).coerceAtLeast(0.0)
        tomorrowPrecipMm = (precipSum.getOrNull(1).asJsonDouble() ?: 0.0).coerceAtLeast(0.0)
        sunriseIso = sunrises.getOrNull(0).asJsonString()
        sunsetIso = sunsets.getOrNull(0).asJsonString()
        val count = minOf(dates.size, 7)
        for (i in 0 until count) {
            val iso = dates[i].asJsonString()
            val label = when (i) {
                0 -> "今日"
                1 -> "明日"
                else -> formatWeekdayLabel(iso)
            }
            dailyItems += DailyForecastItem(
                dateIso = iso,
                dayLabel = label,
                weatherCode = codes.getOrNull(i).asJsonInt() ?: weatherCode,
                maxTempC = maxTemps.getOrNull(i).asJsonDouble() ?: currentTemp,
                minTempC = minTemps.getOrNull(i).asJsonDouble() ?: currentTemp,
                precipitationProbabilityMax = (precipMax.getOrNull(i).asJsonInt() ?: 0).coerceIn(0, 100),
            )
        }
    }

    return WeatherSnapshot(
        city = city,
        currentTempC = currentTemp,
        apparentTempC = apparentTemp,
        humidityPercent = humidity,
        windSpeedKmh = windSpeed,
        windDirectionDegrees = windDirection,
        pressureHpa = pressureHpa,
        uvIndexMax = uvIndexMax,
        uvIndexNow = uvIndexNow ?: if (!isDay) 0.0 else null,
        precipitationProbabilityNow = currentPrecipProb,
        weatherCode = weatherCode,
        isDay = isDay,
        currentTimeIso = currentTimeRaw,
        sunriseIso = sunriseIso,
        sunsetIso = sunsetIso,
        fetchedAtMillis = fetchedAtMillis,
        hourly = hourlyItems,
        daily = dailyItems,
        visibilityKm = visibilityKm,
        todayPrecipitationMm = todayPrecipMm,
        tomorrowPrecipitationMm = tomorrowPrecipMm,
    )
}

/** Open-Meteo 大気質JSONを変換する。 */
internal fun parseAirQualityJson(jsonString: String): AirQualitySnapshot? {
    val root = WeatherJsonParser.parseObject(jsonString)
    val current = root["current"].asJsonObject() ?: return null
    val aqi = current["us_aqi"].asJsonInt() ?: return null
    return AirQualitySnapshot(
        usAqi = aqi.coerceAtLeast(0),
        pm25 = (current["pm2_5"].asJsonDouble() ?: 0.0).coerceAtLeast(0.0),
        pm10 = (current["pm10"].asJsonDouble() ?: 0.0).coerceAtLeast(0.0),
        ozone = (current["ozone"].asJsonDouble() ?: 0.0).coerceAtLeast(0.0),
        nitrogenDioxide = (current["nitrogen_dioxide"].asJsonDouble() ?: 0.0).coerceAtLeast(0.0),
    )
}

/** Open-Meteo ジオコーディングJSONを都市リストへ変換する。 */
internal fun parseGeocodingJson(jsonString: String): List<WeatherCity> {
    val root = WeatherJsonParser.parseObject(jsonString)
    val results = root["results"].asJsonArray()
    val list = mutableListOf<WeatherCity>()
    for (entry in results) {
        val obj = entry.asJsonObject() ?: continue
        val name = obj["name"].asJsonString().trim()
        if (name.isEmpty()) continue
        val lat = obj["latitude"].asJsonDouble() ?: continue
        val lon = obj["longitude"].asJsonDouble() ?: continue
        val admin = obj["admin1"].asJsonString().trim()
        val country = obj["country"].asJsonString().trim()
        val countryCode = obj["country_code"].asJsonString().trim().uppercase()
        val region = listOf(admin, country).filter { it.isNotEmpty() }.joinToString(" · ")
        list += WeatherCity(
            name = name,
            region = region,
            latitude = lat,
            longitude = lon,
            countryCode = countryCode,
        )
    }
    return list
}

@Suppress("UNCHECKED_CAST")
private fun Any?.asJsonObject(): Map<String, Any?>? = this as? Map<String, Any?>

@Suppress("UNCHECKED_CAST")
private fun Any?.asJsonArray(): List<Any?> = this as? List<Any?> ?: emptyList()

private fun Any?.asJsonString(): String = this as? String ?: ""

private fun Any?.asJsonDouble(): Double? = when (this) {
    is Number -> toDouble()
    is String -> toDoubleOrNull()
    else -> null
}

private fun Any?.asJsonInt(): Int? = asJsonDouble()?.toInt()

private fun formatHourLabel(iso: String): String {
    return runCatching {
        val parsed = LocalDateTime.parse(iso, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        if (parsed.hour == 0) "${parsed.monthValue}/${parsed.dayOfMonth}" else "%02d:00".format(parsed.hour)
    }.getOrElse {
        iso.substringAfter('T', iso).take(5)
    }
}

private fun formatWeekdayLabel(iso: String): String {
    val date = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return iso.takeLast(5)
    return when (date.dayOfWeek) {
        DayOfWeek.MONDAY -> "月"
        DayOfWeek.TUESDAY -> "火"
        DayOfWeek.WEDNESDAY -> "水"
        DayOfWeek.THURSDAY -> "木"
        DayOfWeek.FRIDAY -> "金"
        DayOfWeek.SATURDAY -> "土"
        DayOfWeek.SUNDAY -> "日"
    }
}

private fun encodeCity(city: WeatherCity): JSONObject = JSONObject().apply {
    put("name", city.name)
    put("region", city.region)
    put("latitude", city.latitude)
    put("longitude", city.longitude)
    put("countryCode", city.countryCode)
}

private fun decodeCity(obj: JSONObject): WeatherCity = WeatherCity(
    name = obj.getString("name"),
    region = obj.optString("region", ""),
    latitude = obj.getDouble("latitude"),
    longitude = obj.getDouble("longitude"),
    countryCode = obj.optString("countryCode", ""),
)

private fun encodeCachedSnapshot(snapshot: WeatherSnapshot): JSONObject = JSONObject().apply {
    put("city", encodeCity(snapshot.city))
    put("currentTempC", snapshot.currentTempC)
    put("apparentTempC", snapshot.apparentTempC)
    put("humidityPercent", snapshot.humidityPercent)
    put("windSpeedKmh", snapshot.windSpeedKmh)
    put("windDirectionDegrees", snapshot.windDirectionDegrees)
    put("pressureHpa", snapshot.pressureHpa)
    put("uvIndexMax", snapshot.uvIndexMax)
    snapshot.uvIndexNow?.let { put("uvIndexNow", it) }
    put("precipitationProbabilityNow", snapshot.precipitationProbabilityNow)
    put("weatherCode", snapshot.weatherCode)
    put("isDay", snapshot.isDay)
    put("currentTimeIso", snapshot.currentTimeIso)
    put("sunriseIso", snapshot.sunriseIso)
    put("sunsetIso", snapshot.sunsetIso)
    put("fetchedAtMillis", snapshot.fetchedAtMillis)
    put("hourly", JSONArray().apply {
        snapshot.hourly.forEach { h ->
            put(JSONObject().apply {
                put("timeIso", h.timeIso)
                put("timeLabel", h.timeLabel)
                put("temperatureC", h.temperatureC)
                put("precipitationProbability", h.precipitationProbability)
                put("weatherCode", h.weatherCode)
                put("isDay", h.isDay)
                put("windSpeedKmh", h.windSpeedKmh)
            })
        }
    })
    put("daily", JSONArray().apply {
        snapshot.daily.forEach { d ->
            put(JSONObject().apply {
                put("dateIso", d.dateIso)
                put("dayLabel", d.dayLabel)
                put("weatherCode", d.weatherCode)
                put("maxTempC", d.maxTempC)
                put("minTempC", d.minTempC)
                put("precipitationProbabilityMax", d.precipitationProbabilityMax)
            })
        }
    })
    snapshot.airQuality?.let { aqi ->
        put("airQuality", JSONObject().apply {
            put("usAqi", aqi.usAqi)
            put("pm25", aqi.pm25)
            put("pm10", aqi.pm10)
            put("ozone", aqi.ozone)
            put("nitrogenDioxide", aqi.nitrogenDioxide)
        })
    }
    put("dataSource", snapshot.dataSource)
    snapshot.visibilityKm?.let { put("visibilityKm", it) }
    put("todayPrecipitationMm", snapshot.todayPrecipitationMm)
    put("tomorrowPrecipitationMm", snapshot.tomorrowPrecipitationMm)
}

private fun decodeCachedSnapshot(obj: JSONObject): WeatherSnapshot {
    val hourlyArray = obj.optJSONArray("hourly") ?: JSONArray()
    val hourly = List(hourlyArray.length()) { idx ->
        val h = hourlyArray.getJSONObject(idx)
        HourlyForecastItem(
            timeIso = h.getString("timeIso"),
            timeLabel = h.getString("timeLabel"),
            temperatureC = h.getDouble("temperatureC"),
            precipitationProbability = h.optInt("precipitationProbability", 0),
            weatherCode = h.optInt("weatherCode", 0),
            isDay = h.optBoolean("isDay", true),
            windSpeedKmh = h.optDouble("windSpeedKmh", 0.0),
        )
    }
    val dailyArray = obj.optJSONArray("daily") ?: JSONArray()
    val daily = List(dailyArray.length()) { idx ->
        val d = dailyArray.getJSONObject(idx)
        DailyForecastItem(
            dateIso = d.getString("dateIso"),
            dayLabel = d.getString("dayLabel"),
            weatherCode = d.optInt("weatherCode", 0),
            maxTempC = d.getDouble("maxTempC"),
            minTempC = d.getDouble("minTempC"),
            precipitationProbabilityMax = d.optInt("precipitationProbabilityMax", 0),
        )
    }
    val aqiObj = obj.optJSONObject("airQuality")
    val airQuality = aqiObj?.let {
        AirQualitySnapshot(
            usAqi = it.optInt("usAqi", 0),
            pm25 = it.optDouble("pm25", 0.0),
            pm10 = it.optDouble("pm10", 0.0),
            ozone = it.optDouble("ozone", 0.0),
            nitrogenDioxide = it.optDouble("nitrogenDioxide", 0.0),
        )
    }
    return WeatherSnapshot(
        city = decodeCity(obj.getJSONObject("city")),
        currentTempC = obj.getDouble("currentTempC"),
        apparentTempC = obj.getDouble("apparentTempC"),
        humidityPercent = obj.getInt("humidityPercent"),
        windSpeedKmh = obj.getDouble("windSpeedKmh"),
        windDirectionDegrees = obj.optInt("windDirectionDegrees", 0),
        pressureHpa = obj.optDouble("pressureHpa", 1013.0),
        uvIndexMax = obj.getDouble("uvIndexMax"),
        uvIndexNow = if (obj.has("uvIndexNow")) obj.optDouble("uvIndexNow") else null,
        precipitationProbabilityNow = obj.optInt("precipitationProbabilityNow", 0),
        weatherCode = obj.getInt("weatherCode"),
        isDay = obj.optBoolean("isDay", true),
        currentTimeIso = obj.optString("currentTimeIso", ""),
        sunriseIso = obj.optString("sunriseIso", ""),
        sunsetIso = obj.optString("sunsetIso", ""),
        fetchedAtMillis = obj.getLong("fetchedAtMillis"),
        hourly = hourly,
        daily = daily,
        airQuality = airQuality,
        dataSource = obj.optString("dataSource", "Open-Meteo"),
        visibilityKm = if (obj.has("visibilityKm")) obj.optDouble("visibilityKm") else null,
        todayPrecipitationMm = obj.optDouble("todayPrecipitationMm", 0.0),
        tomorrowPrecipitationMm = obj.optDouble("tomorrowPrecipitationMm", 0.0),
    )
}
