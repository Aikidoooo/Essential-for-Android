package jp.essential.app.feature.weather

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/** 日本国内（気象庁対象エリア）か海外（Open-Meteo対象）かを判定する。 */
internal fun isInJapan(city: WeatherCity): Boolean {
    val code = city.countryCode.trim().uppercase()
    if (code.isNotEmpty()) return code == "JP"
    // 旧キャッシュ等で countryCode が空の場合は日本の地理範囲（本州〜北海道・九州・沖縄・離島）で判定。
    return city.latitude in 20.0..46.0 && city.longitude in 122.0..154.5
}

/** 気象庁の天気コード（100..499系）をアプリ共通の WMO コードへ変換する。 */
internal fun mapJmaWeatherCodeToWmo(code: String): Int {
    val num = code.trim().toIntOrNull() ?: return 3
    return when {
        // 晴れ系
        num in setOf(100, 123, 124, 130, 131) -> 0
        num in setOf(101, 104, 105, 106, 107, 108, 110, 111, 115, 116, 117, 132, 140) -> 2
        num in setOf(102, 103, 112, 113, 114, 118, 119, 120, 121, 122, 125, 126, 127, 128, 160, 170, 181) -> 80
        // 曇り・霧系
        num == 209 -> 45
        num in setOf(200, 231) -> 3
        num in setOf(201, 210, 211, 223) -> 2
        num in setOf(202, 203, 206, 207, 208, 212, 213, 214, 218, 219, 220, 221, 222, 224, 225, 226, 228, 229, 230, 240, 250, 260, 270, 281) -> 61
        num in setOf(204, 205, 215, 216, 217) -> 73
        // 雨系
        num in setOf(308, 322, 328, 329) -> 65
        num == 350 -> 95
        num in setOf(300, 301, 302, 303, 306, 309, 311, 313, 316, 317, 320, 321, 323, 324, 325, 326, 327) -> 63
        num in setOf(304, 314, 315, 340, 361, 371) -> 73
        // 雪系
        num in 400..499 -> 73
        // コード先頭桁フォールバック
        num in 100..199 -> 1
        num in 200..299 -> 3
        num in 300..399 -> 63
        else -> 3
    }
}

/** 気象庁の府県予報区代表点。 */
internal data class JmaOfficePoint(
    val officeCode: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
)

/** アメダス観測所のメタデータ。 */
internal data class JmaAmedasStation(
    val stationId: String,
    val latitude: Double,
    val longitude: Double,
    val hasTempAndWind: Boolean,
)

/** アメダス実況観測データ。 */
internal data class JmaAmedasObservation(
    val tempC: Double?,
    val humidityPercent: Int?,
    val pressureHpa: Double?,
    val windSpeedKmh: Double?,
    val windDirectionDegrees: Int?,
    val maxTempC: Double?,
    val minTempC: Double?,
)

/** 気象庁の予報JSONから抽出したデータ。 */
internal data class JmaForecastData(
    val todayWeatherCode: String?,
    val currentPopPercent: Int?,
    val dailyItems: List<DailyForecastItem>,
)

/** 全国 47 都道府県（北海道分割含む）の予報区代表点一覧。 */
internal val JmaOfficePoints: List<JmaOfficePoint> = listOf(
    JmaOfficePoint("011000", "宗谷", 45.42, 141.68),
    JmaOfficePoint("012000", "上川", 43.77, 142.36),
    JmaOfficePoint("013000", "網走", 44.02, 144.27),
    JmaOfficePoint("014100", "釧路", 42.98, 144.38),
    JmaOfficePoint("015000", "胆振", 42.32, 140.97),
    JmaOfficePoint("016000", "石狩", 43.06, 141.35),
    JmaOfficePoint("017000", "渡島", 41.77, 140.73),
    JmaOfficePoint("020000", "青森", 40.82, 140.74),
    JmaOfficePoint("030000", "岩手", 39.70, 141.15),
    JmaOfficePoint("040000", "宮城", 38.27, 140.87),
    JmaOfficePoint("050000", "秋田", 39.72, 140.10),
    JmaOfficePoint("060000", "山形", 38.24, 140.36),
    JmaOfficePoint("070000", "福島", 37.75, 140.47),
    JmaOfficePoint("080000", "茨城", 36.34, 140.45),
    JmaOfficePoint("090000", "栃木", 36.57, 139.88),
    JmaOfficePoint("100000", "群馬", 36.39, 139.06),
    JmaOfficePoint("110000", "埼玉", 35.86, 139.65),
    JmaOfficePoint("120000", "千葉", 35.61, 140.12),
    JmaOfficePoint("130000", "東京", 35.68, 139.65),
    JmaOfficePoint("140000", "神奈川", 35.45, 139.64),
    JmaOfficePoint("150000", "新潟", 37.90, 139.02),
    JmaOfficePoint("160000", "富山", 36.70, 137.21),
    JmaOfficePoint("170000", "石川", 36.59, 136.63),
    JmaOfficePoint("180000", "福井", 36.06, 136.22),
    JmaOfficePoint("190000", "山梨", 35.66, 138.57),
    JmaOfficePoint("200000", "長野", 36.65, 138.18),
    JmaOfficePoint("210000", "岐阜", 35.39, 136.72),
    JmaOfficePoint("220000", "静岡", 34.98, 138.38),
    JmaOfficePoint("230000", "愛知", 35.18, 136.91),
    JmaOfficePoint("240000", "三重", 34.73, 136.51),
    JmaOfficePoint("250000", "滋賀", 35.00, 135.87),
    JmaOfficePoint("260000", "京都", 35.01, 135.77),
    JmaOfficePoint("270000", "大阪", 34.69, 135.50),
    JmaOfficePoint("280000", "兵庫", 34.69, 135.18),
    JmaOfficePoint("290000", "奈良", 34.69, 135.83),
    JmaOfficePoint("300000", "和歌山", 34.23, 135.17),
    JmaOfficePoint("310000", "鳥取", 35.50, 134.24),
    JmaOfficePoint("320000", "島根", 35.47, 133.05),
    JmaOfficePoint("330000", "岡山", 34.66, 133.93),
    JmaOfficePoint("340000", "広島", 34.39, 132.46),
    JmaOfficePoint("350000", "山口", 34.19, 131.47),
    JmaOfficePoint("360000", "徳島", 34.07, 134.56),
    JmaOfficePoint("370000", "香川", 34.34, 134.04),
    JmaOfficePoint("380000", "愛媛", 33.84, 132.77),
    JmaOfficePoint("390000", "高知", 33.56, 133.53),
    JmaOfficePoint("400000", "福岡", 33.59, 130.40),
    JmaOfficePoint("410000", "佐賀", 33.25, 130.30),
    JmaOfficePoint("420000", "長崎", 32.74, 129.87),
    JmaOfficePoint("430000", "熊本", 32.79, 130.74),
    JmaOfficePoint("440000", "大分", 33.24, 131.61),
    JmaOfficePoint("450000", "宮崎", 31.91, 131.42),
    JmaOfficePoint("460100", "鹿児島", 31.56, 130.56),
    JmaOfficePoint("471000", "沖縄本島", 26.21, 127.68),
    JmaOfficePoint("472000", "大東島", 25.83, 131.23),
    JmaOfficePoint("473000", "宮古島", 24.81, 125.28),
    JmaOfficePoint("474000", "八重山", 24.34, 124.16),
)

/** 主要都市のアメダス観測所ID（`amedastable.json` の取得を省き初回から高速化）。 */
internal val JmaMajorStations: List<JmaAmedasStation> = listOf(
    JmaAmedasStation("14163", 43.0600, 141.3283, true), // 札幌
    JmaAmedasStation("34392", 38.2617, 140.8967, true), // 仙台
    JmaAmedasStation("44132", 35.6917, 139.7500, true), // 東京
    JmaAmedasStation("46106", 35.4383, 139.6517, true), // 横浜
    JmaAmedasStation("51106", 35.1667, 136.9650, true), // 名古屋
    JmaAmedasStation("61286", 35.0150, 135.7317, true), // 京都
    JmaAmedasStation("62078", 34.6817, 135.5183, true), // 大阪
    JmaAmedasStation("67437", 34.3983, 132.4617, true), // 広島
    JmaAmedasStation("82182", 33.5817, 130.3750, true), // 福岡
    JmaAmedasStation("91197", 26.2067, 127.6867, true), // 那覇
)

/** 指定座標に最も近い気象庁府県予報区コードを返す。 */
internal fun findNearestJmaOfficeCode(latitude: Double, longitude: Double): String {
    val cosLat = cos(Math.toRadians(latitude)).coerceAtLeast(0.2)
    return JmaOfficePoints.minBy { point ->
        val dy = point.latitude - latitude
        val dx = (point.longitude - longitude) * cosLat
        hypot(dx, dy)
    }.officeCode
}

/** 気象庁の警報・注意報コード（2桁）を名称・重要度・生活密着優先度へ変換する。 */
internal data class JmaWarningMeta(
    val title: String,
    val severity: WeatherAlertSeverity,
    val priority: Int,
)

internal fun resolveJmaWarningMeta(code: String): JmaWarningMeta? = when (code.trim()) {
    // 特別警報（最優先）
    "33" -> JmaWarningMeta("大雨特別警報", WeatherAlertSeverity.Emergency, 1090)
    "35" -> JmaWarningMeta("暴風特別警報", WeatherAlertSeverity.Emergency, 1085)
    "32" -> JmaWarningMeta("暴風雪特別警報", WeatherAlertSeverity.Emergency, 1080)
    "38" -> JmaWarningMeta("大雪特別警報", WeatherAlertSeverity.Emergency, 1075)
    "36" -> JmaWarningMeta("高潮特別警報", WeatherAlertSeverity.Emergency, 1070)
    "37" -> JmaWarningMeta("波浪特別警報", WeatherAlertSeverity.Emergency, 1065)
    // 警報
    "03" -> JmaWarningMeta("大雨警報", WeatherAlertSeverity.Warning, 590)
    "04" -> JmaWarningMeta("洪水警報", WeatherAlertSeverity.Warning, 585)
    "05" -> JmaWarningMeta("暴風警報", WeatherAlertSeverity.Warning, 580)
    "02" -> JmaWarningMeta("暴風雪警報", WeatherAlertSeverity.Warning, 575)
    "06" -> JmaWarningMeta("大雪警報", WeatherAlertSeverity.Warning, 570)
    "08" -> JmaWarningMeta("高潮警報", WeatherAlertSeverity.Warning, 560)
    "07" -> JmaWarningMeta("波浪警報", WeatherAlertSeverity.Warning, 555)
    // 注意報（生活・外出への身近な影響が大きい順）
    "15" -> JmaWarningMeta("強風注意報", WeatherAlertSeverity.Advisory, 190)
    "10" -> JmaWarningMeta("大雨注意報", WeatherAlertSeverity.Advisory, 188)
    "18" -> JmaWarningMeta("洪水注意報", WeatherAlertSeverity.Advisory, 185)
    "12" -> JmaWarningMeta("大雪注意報", WeatherAlertSeverity.Advisory, 182)
    "13" -> JmaWarningMeta("風雪注意報", WeatherAlertSeverity.Advisory, 180)
    "14" -> JmaWarningMeta("雷注意報", WeatherAlertSeverity.Advisory, 175)
    "20" -> JmaWarningMeta("濃霧注意報", WeatherAlertSeverity.Advisory, 165)
    "21" -> JmaWarningMeta("乾燥注意報", WeatherAlertSeverity.Advisory, 160)
    "23" -> JmaWarningMeta("低温注意報", WeatherAlertSeverity.Advisory, 155)
    "24" -> JmaWarningMeta("霜注意報", WeatherAlertSeverity.Advisory, 152)
    "22" -> JmaWarningMeta("なだれ注意報", WeatherAlertSeverity.Advisory, 150)
    "25" -> JmaWarningMeta("着氷注意報", WeatherAlertSeverity.Advisory, 148)
    "26" -> JmaWarningMeta("着雪注意報", WeatherAlertSeverity.Advisory, 146)
    "17" -> JmaWarningMeta("融雪注意報", WeatherAlertSeverity.Advisory, 144)
    "16" -> JmaWarningMeta("波浪注意報", WeatherAlertSeverity.Advisory, 135)
    "19" -> JmaWarningMeta("高潮注意報", WeatherAlertSeverity.Advisory, 132)
    else -> null
}

/**
 * 気象庁 `area.json` の `class20s` から、対象都市名（例: `足立区`, `荒川区 町屋`, `松本市`）に一致する
 * 市区町村コード（7桁）を解決する。同一都道府県のコードに限定して誤一致を防ぐ。
 */
internal fun resolveJmaClass20Code(
    areaJson: String,
    cityName: String,
    officeCode: String,
): String? {
    val root = runCatching { WeatherJsonParser.parseObject(areaJson) }.getOrNull() ?: return null
    val class20s = root["class20s"] as? Map<*, *> ?: return null
    val prefPrefix = officeCode.take(2)
    val rawTokens = cityName.trim()
        .split(Regex("[\\s　,、]+"))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (rawTokens.isEmpty()) return null

    // 1. 同一都道府県内で完全一致（例: "足立区" や "荒川区 町屋" の先頭 "荒川区"）
    for (token in rawTokens) {
        for ((codeAny, entryAny) in class20s) {
            val code = codeAny as? String ?: continue
            if (!code.startsWith(prefPrefix)) continue
            val name = ((entryAny as? Map<*, *>)?.get("name") as? String).orEmpty()
            if (name == token) return code
        }
    }
    // 2. 同一都道府県内で部分一致（例: "町屋" → 該当なし、または "渋谷" → "渋谷区"）
    for (token in rawTokens) {
        if (token.length < 2) continue
        for ((codeAny, entryAny) in class20s) {
            val code = codeAny as? String ?: continue
            if (!code.startsWith(prefPrefix)) continue
            val name = ((entryAny as? Map<*, *>)?.get("name") as? String).orEmpty()
            if (name.startsWith(token) || token.startsWith(name)) return code
        }
    }
    return null
}

/**
 * 気象庁防災情報 JSON（`https://www.jma.go.jp/bosai/warning/data/warning/{officeCode}.json`）を解析し、
 * 現在発表中（発表・継続）の警報・注意報を優先度降順で返す。
 * - `targetClass20Code` が指定された場合は `areaTypes[1]`（市区町村単位）の該当コードのみを抽出する。
 * - 未指定（例: 都道府県代表名のみ）の場合は `areaTypes[0]` の先頭一次細分区域（本土中心部）を対象とし、
 *   伊豆諸島・小笠原諸島など遠方離島のみの注意報が本土都市へ混入するのを防ぐ。
 */
internal fun parseJmaWarningJson(
    rawJson: String,
    targetClass20Code: String? = null,
): List<WeatherAlertItem> {
    val root = runCatching { WeatherJsonParser.parseObject(rawJson) }.getOrNull() ?: return emptyList()
    val reportDatetime = (root["reportDatetime"] as? String).orEmpty()
    val publisher = (root["publishingOffice"] as? String)?.ifBlank { "気象庁" } ?: "気象庁"
    val headline = (root["headlineText"] as? String).orEmpty().trim()
    val areaTypes = root["areaTypes"] as? List<*> ?: return emptyList()

    val selectedAreas: List<Map<*, *>> = run {
        if (!targetClass20Code.isNullOrBlank()) {
            // 市区町村コード一致を全 areaTypes から探索（通常 areaTypes[1] に格納）
            val matched = areaTypes.asSequence()
                .mapNotNull { (it as? Map<*, *>)?.get("areas") as? List<*> }
                .flatten()
                .mapNotNull { it as? Map<*, *> }
                .filter { (it["code"] as? String) == targetClass20Code }
                .toList()
            if (matched.isNotEmpty()) return@run matched
        }
        // 市区町村コードが特定できない場合は、一次細分区域（areaTypes[0]）の先頭エリア（本土中心部）のみ対象
        val primaryAreas = (areaTypes.firstOrNull() as? Map<*, *>)?.get("areas") as? List<*>
        val firstArea = primaryAreas?.firstOrNull() as? Map<*, *>
        if (firstArea != null) listOf(firstArea) else emptyList()
    }

    val foundByCode = linkedMapOf<String, WeatherAlertItem>()
    for (area in selectedAreas) {
        val warnings = area["warnings"] as? List<*> ?: continue
        for (warnAny in warnings) {
            val warn = warnAny as? Map<*, *> ?: continue
            val status = (warn["status"] as? String).orEmpty()
            if (status != "発表" && status != "継続") continue
            val code = (warn["code"] as? String).orEmpty().trim()
            if (code.isEmpty() || foundByCode.containsKey(code)) continue
            val meta = resolveJmaWarningMeta(code) ?: continue
            val description = headline.ifBlank {
                "${meta.title}が発表されています。最新の気象情報にご注意ください。"
            }
            foundByCode[code] = WeatherAlertItem(
                code = code,
                title = meta.title,
                severity = meta.severity,
                priority = meta.priority,
                reportDatetimeIso = reportDatetime,
                description = description,
                publisher = publisher,
            )
        }
    }
    return foundByCode.values.sortedWith(compareByDescending<WeatherAlertItem> { it.priority }.thenBy { it.code })
}

/** 指定座標に最も近いアメダス観測所IDを返す（気温・風・気圧の観測局を優先）。 */
internal fun findNearestAmedasStation(
    latitude: Double,
    longitude: Double,
    stations: List<JmaAmedasStation>,
): JmaAmedasStation? {
    if (stations.isEmpty()) return null
    val cosLat = cos(Math.toRadians(latitude)).coerceAtLeast(0.2)
    val preferred = stations.filter { it.hasTempAndWind }.ifEmpty { stations }
    return preferred.minByOrNull { st ->
        val dy = st.latitude - latitude
        val dx = (st.longitude - longitude) * cosLat
        hypot(dx, dy)
    }
}

/** 気象庁 `latest_time.txt` から `point/{stationId}/{yyyyMMdd}_{hhBlock}.json` の URL を生成する。 */
internal fun buildJmaAmedasPointUrl(stationId: String, latestTimeIso: String): String? {
    val datePart = latestTimeIso.substringBefore('T').replace("-", "")
    val timePart = latestTimeIso.substringAfter('T', "")
    if (datePart.length != 8 || timePart.length < 2) return null
    val hour = timePart.substring(0, 2).toIntOrNull() ?: return null
    val block = (hour / 3) * 3
    val blockStr = "%02d".format(block)
    return "https://www.jma.go.jp/bosai/amedas/data/point/$stationId/${datePart}_${blockStr}.json"
}

/** 気象庁 `amedastable.json` を観測所リストへ変換する。 */
@Suppress("UNCHECKED_CAST")
internal fun parseJmaAmedasTableJson(jsonString: String): List<JmaAmedasStation> {
    val root = WeatherJsonParser.parseObject(jsonString)
    val list = ArrayList<JmaAmedasStation>(root.size)
    for ((id, value) in root) {
        val obj = value as? Map<String, Any?> ?: continue
        val latArr = obj["lat"] as? List<Any?> ?: continue
        val lonArr = obj["lon"] as? List<Any?> ?: continue
        if (latArr.size < 2 || lonArr.size < 2) continue
        val latDeg = (latArr[0] as? Number)?.toDouble() ?: continue
        val latMin = (latArr[1] as? Number)?.toDouble() ?: 0.0
        val lonDeg = (lonArr[0] as? Number)?.toDouble() ?: continue
        val lonMin = (lonArr[1] as? Number)?.toDouble() ?: 0.0
        val elems = obj["elems"] as? String ?: ""
        // elems: 1桁目=気温, 2桁目=降水量, 3桁目=風向, 4桁目=風速, 5桁目=日照, 6桁目=積雪, 7桁目=湿度, 8桁目=気圧
        val hasTempAndWind = elems.length >= 4 && elems[0] == '1' && elems[3] == '1'
        list += JmaAmedasStation(
            stationId = id,
            latitude = latDeg + latMin / 60.0,
            longitude = lonDeg + lonMin / 60.0,
            hasTempAndWind = hasTempAndWind,
        )
    }
    return list
}

/** アメダス観測所別JSON（3時間分）から最新の有効観測値を抽出する。 */
@Suppress("UNCHECKED_CAST")
internal fun parseJmaAmedasPointJson(jsonString: String): JmaAmedasObservation? {
    val root = WeatherJsonParser.parseObject(jsonString)
    val latestKey = root.keys.maxOrNull() ?: return null
    val entry = root[latestKey] as? Map<String, Any?> ?: return null

    fun pairDouble(key: String): Double? {
        val arr = entry[key] as? List<Any?> ?: return null
        return (arr.firstOrNull() as? Number)?.toDouble()
    }

    val windMs = pairDouble("wind")
    val windDirIndex = pairDouble("windDirection")?.roundToInt()
    val windDeg = if (windDirIndex != null && windDirIndex in 1..16) {
        ((windDirIndex % 16) * 22.5).roundToInt()
    } else null

    return JmaAmedasObservation(
        tempC = pairDouble("temp"),
        humidityPercent = pairDouble("humidity")?.roundToInt()?.coerceIn(0, 100),
        pressureHpa = pairDouble("normalPressure") ?: pairDouble("pressure"),
        windSpeedKmh = windMs?.let { (it * 3.6).coerceAtLeast(0.0) },
        windDirectionDegrees = windDeg,
        maxTempC = pairDouble("maxTemp"),
        minTempC = pairDouble("minTemp"),
    )
}

/** 気象庁 `forecast/{officeCode}.json` を解析し、今日の天気コード・降水確率・週間予報を返す。 */
@Suppress("UNCHECKED_CAST")
internal fun parseJmaForecastJson(jsonString: String): JmaForecastData {
    val rootArray = WeatherJsonParser.parse(jsonString) as? List<Any?>
        ?: error("気象庁予報JSONが配列ではありません")

    var todayWeatherCode: String? = null
    var currentPopPercent: Int? = null
    var shortTermMin: Double? = null
    var shortTermMax: Double? = null

    val shortTerm = rootArray.getOrNull(0) as? Map<String, Any?>
    val shortSeries = shortTerm?.get("timeSeries") as? List<Any?> ?: emptyList()

    // timeSeries[0]: 天気コード
    val ts0 = shortSeries.getOrNull(0) as? Map<String, Any?>
    val ts0Areas = ts0?.get("areas") as? List<Any?>
    val ts0Area0 = ts0Areas?.getOrNull(0) as? Map<String, Any?>
    val todayCodes = ts0Area0?.get("weatherCodes") as? List<Any?>
    todayWeatherCode = todayCodes?.firstOrNull() as? String

    // timeSeries[1]: 6時間降水確率
    val ts1 = shortSeries.getOrNull(1) as? Map<String, Any?>
    val ts1Areas = ts1?.get("areas") as? List<Any?>
    val ts1Area0 = ts1Areas?.getOrNull(0) as? Map<String, Any?>
    val pops = ts1Area0?.get("pops") as? List<Any?>
    currentPopPercent = (pops?.firstOrNull() as? String)?.toIntOrNull()?.coerceIn(0, 100)

    // timeSeries[2]: 短期の最低／最高気温
    val ts2 = shortSeries.getOrNull(2) as? Map<String, Any?>
    val ts2Areas = ts2?.get("areas") as? List<Any?>
    val ts2Area0 = ts2Areas?.getOrNull(0) as? Map<String, Any?>
    val shortTemps = (ts2Area0?.get("temps") as? List<Any?>).orEmpty().mapNotNull { (it as? String)?.toDoubleOrNull() }
    if (shortTemps.size >= 2) {
        shortTermMin = shortTemps.minOrNull()
        shortTermMax = shortTemps.maxOrNull()
    }

    // 週間予報 [1]
    val dailyItems = mutableListOf<DailyForecastItem>()
    val weekly = rootArray.getOrNull(1) as? Map<String, Any?>
    val weeklySeries = weekly?.get("timeSeries") as? List<Any?> ?: emptyList()
    val w0 = weeklySeries.getOrNull(0) as? Map<String, Any?>
    val wDates = (w0?.get("timeDefines") as? List<Any?>).orEmpty().mapNotNull { it as? String }
    val w0Areas = w0?.get("areas") as? List<Any?>
    val w0Area0 = w0Areas?.getOrNull(0) as? Map<String, Any?>
    val wCodes = (w0Area0?.get("weatherCodes") as? List<Any?>).orEmpty().map { it as? String ?: "" }
    val wPops = (w0Area0?.get("pops") as? List<Any?>).orEmpty().map { (it as? String)?.toIntOrNull() ?: 0 }

    val w1 = weeklySeries.getOrNull(1) as? Map<String, Any?>
    val w1Areas = w1?.get("areas") as? List<Any?>
    val w1Area0 = w1Areas?.getOrNull(0) as? Map<String, Any?>
    val wMins = (w1Area0?.get("tempsMin") as? List<Any?>).orEmpty().map { (it as? String)?.toDoubleOrNull() }
    val wMaxs = (w1Area0?.get("tempsMax") as? List<Any?>).orEmpty().map { (it as? String)?.toDoubleOrNull() }

    val todayLocalDate = java.time.LocalDate.now()
    val firstWeeklyDate = wDates.firstOrNull()?.substringBefore('T')?.let {
        runCatching { java.time.LocalDate.parse(it) }.getOrNull()
    }
    // 夜間など気象庁の週間予報が翌日から始まる場合は、短期予報の今日分を先頭に補う。
    if (firstWeeklyDate != null && firstWeeklyDate.isAfter(todayLocalDate) && todayWeatherCode != null) {
        val minVal = shortTermMin ?: shortTermMax ?: 0.0
        val maxVal = shortTermMax ?: shortTermMin ?: minVal
        dailyItems += DailyForecastItem(
            dateIso = todayLocalDate.toString(),
            dayLabel = "今日",
            weatherCode = mapJmaWeatherCodeToWmo(todayWeatherCode),
            maxTempC = maxVal,
            minTempC = minVal,
            precipitationProbabilityMax = currentPopPercent ?: 0,
        )
    }

    for (i in wDates.indices) {
        val dateIso = wDates[i].substringBefore('T')
        val parsedDate = runCatching { java.time.LocalDate.parse(dateIso) }.getOrNull()
        val minVal = wMins.getOrNull(i) ?: (if (i == 0) shortTermMin else null)
        val maxVal = wMaxs.getOrNull(i) ?: (if (i == 0) shortTermMax else null)
        if (minVal == null && maxVal == null) continue
        val resolvedMin = minVal ?: maxVal!!
        val resolvedMax = maxVal ?: minVal!!
        val codeStr = wCodes.getOrNull(i).orEmpty().ifEmpty { todayWeatherCode.orEmpty() }
        val label = when (parsedDate) {
            todayLocalDate -> "今日"
            todayLocalDate.plusDays(1) -> "明日"
            else -> formatJmaWeekday(dateIso)
        }
        dailyItems += DailyForecastItem(
            dateIso = dateIso,
            dayLabel = label,
            weatherCode = mapJmaWeatherCodeToWmo(codeStr),
            maxTempC = resolvedMax,
            minTempC = resolvedMin,
            precipitationProbabilityMax = wPops.getOrNull(i)?.coerceIn(0, 100) ?: 0,
        )
    }

    return JmaForecastData(
        todayWeatherCode = todayWeatherCode,
        currentPopPercent = currentPopPercent,
        dailyItems = dailyItems,
    )
}

private fun formatJmaWeekday(iso: String): String {
    val date = runCatching { java.time.LocalDate.parse(iso) }.getOrNull() ?: return iso.takeLast(5)
    return when (date.dayOfWeek) {
        java.time.DayOfWeek.MONDAY -> "月"
        java.time.DayOfWeek.TUESDAY -> "火"
        java.time.DayOfWeek.WEDNESDAY -> "水"
        java.time.DayOfWeek.THURSDAY -> "木"
        java.time.DayOfWeek.FRIDAY -> "金"
        java.time.DayOfWeek.SATURDAY -> "土"
        java.time.DayOfWeek.SUNDAY -> "日"
    }
}
