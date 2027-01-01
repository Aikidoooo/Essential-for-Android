package jp.essential.app.feature.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 気象庁API連携・日本/海外判定・データマージを検証する単体テスト。 */
class JmaWeatherClientTest {

    @Test
    fun isInJapanDistinguishesDomesticAndOverseas() {
        val tokyo = WeatherCity("東京", "東京都", 35.6762, 139.6503, "JP")
        val naha = WeatherCity("那覇", "沖縄県", 26.2124, 127.6809, "")
        val london = WeatherCity("London", "England · UK", 51.5072, -0.1276, "GB")
        val newYork = WeatherCity("New York", "NY · USA", 40.7128, -74.0060, "")
        val seoul = WeatherCity("Seoul", "KR", 37.5665, 126.9780, "KR")

        assertTrue(isInJapan(tokyo))
        assertTrue(isInJapan(naha))
        assertFalse(isInJapan(london))
        assertFalse(isInJapan(newYork))
        assertFalse(isInJapan(seoul))
    }

    @Test
    fun jmaWeatherCodesMapToExpectedWmoCodes() {
        assertEquals(0, mapJmaWeatherCodeToWmo("100"))
        assertEquals(2, mapJmaWeatherCodeToWmo("111"))
        assertEquals(3, mapJmaWeatherCodeToWmo("200"))
        assertEquals(45, mapJmaWeatherCodeToWmo("209"))
        assertEquals(61, mapJmaWeatherCodeToWmo("212"))
        assertEquals(63, mapJmaWeatherCodeToWmo("300"))
        assertEquals(73, mapJmaWeatherCodeToWmo("400"))
        assertEquals(95, mapJmaWeatherCodeToWmo("350"))
    }

    @Test
    fun nearestOfficeAndAmedasUrlMatchTokyo() {
        assertEquals("130000", findNearestJmaOfficeCode(35.6762, 139.6503))
        assertEquals("270000", findNearestJmaOfficeCode(34.6937, 135.5023))
        assertEquals("016000", findNearestJmaOfficeCode(43.0618, 141.3545))
        assertEquals("471000", findNearestJmaOfficeCode(26.2124, 127.6809))
        assertEquals(
            "https://www.jma.go.jp/bosai/amedas/data/point/44132/20261229_18.json",
            buildJmaAmedasPointUrl("44132", "2026-12-29T20:30:00+09:00"),
        )
    }

    @Test
    fun parseJmaAmedasPointExtractsLiveObservation() {
        val sample = """
            {
              "20261229202000": {"temp":[7.5,0]},
              "20261229203000": {
                "pressure":[1013.6,0],
                "normalPressure":[1016.6,0],
                "temp":[7.3,0],
                "humidity":[55,0],
                "windDirection":[14,0],
                "wind":[2.0,0],
                "maxTemp":[11.9,0],
                "minTemp":[1.2,0]
              }
            }
        """.trimIndent()

        val obs = parseJmaAmedasPointJson(sample)
        assertNotNull(obs)
        assertEquals(7.3, obs!!.tempC!!, 0.001)
        assertEquals(55, obs.humidityPercent)
        assertEquals(1016.6, obs.pressureHpa!!, 0.001)
        assertEquals(7.2, obs.windSpeedKmh!!, 0.001)
        assertEquals(315, obs.windDirectionDegrees)
        assertEquals(11.9, obs.maxTempC!!, 0.001)
        assertEquals(1.2, obs.minTempC!!, 0.001)
    }

    @Test
    fun mergeWithJmaPrioritizesJmaValuesAndPreservesSupplements() {
        val base = WeatherSnapshot(
            city = WeatherPresetCities.first(),
            currentTempC = 6.0,
            apparentTempC = 4.0,
            humidityPercent = 69,
            windSpeedKmh = 3.6,
            windDirectionDegrees = 270,
            pressureHpa = 1018.0,
            uvIndexMax = 3.0,
            precipitationProbabilityNow = 5,
            weatherCode = 2,
            isDay = false,
            sunriseIso = "2026-12-29T06:50",
            sunsetIso = "2026-12-29T16:36",
            fetchedAtMillis = 1L,
            hourly = emptyList(),
            daily = emptyList(),
            airQuality = AirQualitySnapshot(53, 12.0, 20.0, 50.0, 15.0),
            dataSource = "Open-Meteo",
        )
        val forecast = JmaForecastData(
            todayWeatherCode = "100",
            currentPopPercent = 10,
            dailyItems = listOf(
                DailyForecastItem("2026-12-29", "今日", 0, 11.0, 2.0, 10),
                DailyForecastItem("2026-12-30", "明日", 2, 12.0, 3.0, 20),
            ),
        )
        val obs = JmaAmedasObservation(7.3, 55, 1016.6, 7.2, 315, 11.9, 1.2)
        val merged = mergeWithJma(base, forecast, obs)

        assertEquals("気象庁", merged.dataSource)
        assertEquals(7.3, merged.currentTempC, 0.001)
        assertEquals(55, merged.humidityPercent)
        assertEquals(1016.6, merged.pressureHpa, 0.001)
        assertEquals(7.2, merged.windSpeedKmh, 0.001)
        assertEquals(315, merged.windDirectionDegrees)
        assertEquals(0, merged.weatherCode)
        assertEquals(10, merged.precipitationProbabilityNow)
        assertEquals(11.9, merged.daily[0].maxTempC, 0.001)
        assertEquals(1.2, merged.daily[0].minTempC, 0.001)
        // 補助データ（日の出・UV・AQI）は保持されること
        assertEquals("2026-12-29T06:50", merged.sunriseIso)
        assertEquals(3.0, merged.uvIndexMax, 0.001)
        assertEquals(53, merged.airQuality?.usAqi)
    }

    @Test
    fun parseJmaWarningJsonSortsByPriorityAndFiltersCancelled() {
        val sample = """
            {
              "reportDatetime": "2027-01-01T15:00:00+09:00",
              "publishingOffice": "気象庁",
              "headlineText": "東京地方では、１日夜遅くまで強風に注意してください。",
              "areaTypes": [
                {
                  "areas": [
                    {
                      "code": "130010",
                      "warnings": [
                        {"code": "21", "status": "継続"},
                        {"code": "15", "status": "発表"},
                        {"code": "16", "status": "解除"},
                        {"code": "05", "status": "発表"}
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val alerts = parseJmaWarningJson(sample)
        assertEquals(3, alerts.size)
        // 優先度順: 暴風警報(580) > 強風注意報(190) > 乾燥注意報(160)、解除(16)は除外
        assertEquals("暴風警報", alerts[0].title)
        assertEquals(WeatherAlertSeverity.Warning, alerts[0].severity)
        assertEquals("強風注意報", alerts[1].title)
        assertEquals("乾燥注意報", alerts[2].title)
        assertEquals("気象庁", alerts[0].publisher)
        assertEquals("東京地方では、１日夜遅くまで強風に注意してください。", alerts[1].description)
    }

    @Test
    fun parseJmaWarningJsonFiltersByMunicipalityAndIgnoresRemoteIslands() {
        val areaJson = """
            {
              "class20s": {
                "1312100": {"name": "足立区", "parent": "130012"},
                "1336100": {"name": "大島町", "parent": "130020"}
              }
            }
        """.trimIndent()
        val warningJson = """
            {
              "reportDatetime": "2026-05-28T10:16:00+09:00",
              "publishingOffice": "気象庁",
              "headlineText": "伊豆諸島南部では、強風や高波に注意してください。",
              "areaTypes": [
                {
                  "areas": [
                    {"code": "130010", "warnings": [{"status": "発表警報・注意報はなし"}]},
                    {"code": "130030", "warnings": [{"code": "15", "status": "継続"}]}
                  ]
                },
                {
                  "areas": [
                    {"code": "1312100", "warnings": [{"status": "発表警報・注意報はなし"}]},
                    {"code": "1336100", "warnings": [{"code": "15", "status": "継続"}]}
                  ]
                }
              ]
            }
        """.trimIndent()

        val adachiCode = resolveJmaClass20Code(areaJson, "足立区", "130000")
        assertEquals("1312100", adachiCode)
        // 足立区には注意報が出ていないため、伊豆諸島南部の強風注意報は混入しないこと
        assertTrue(parseJmaWarningJson(warningJson, targetClass20Code = adachiCode).isEmpty())
        // 市区町村コード未指定（東京代表）でも先頭本土区域（130010）のみ対象となり離島は混入しないこと
        assertTrue(parseJmaWarningJson(warningJson, targetClass20Code = null).isEmpty())
        // 該当離島（大島町）を指定した場合は正しく取得できること
        val oshimaCode = resolveJmaClass20Code(areaJson, "大島町", "130000")
        assertEquals(1, parseJmaWarningJson(warningJson, targetClass20Code = oshimaCode).size)
    }
}
