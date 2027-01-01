package jp.essential.app.feature.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 天気モデルの変換・Open-Meteo JSON（予報／AQI／都市検索）パース・時間帯分類を検証する単体テスト。 */
class WeatherRepositoryTest {

    @Test
    fun weatherCodeMapsToExpectedCondition() {
        assertEquals(WeatherCondition.Clear, weatherConditionFromCode(0))
        assertEquals(WeatherCondition.PartlyCloudy, weatherConditionFromCode(2))
        assertEquals(WeatherCondition.Cloudy, weatherConditionFromCode(3))
        assertEquals(WeatherCondition.Fog, weatherConditionFromCode(45))
        assertEquals(WeatherCondition.Drizzle, weatherConditionFromCode(53))
        assertEquals(WeatherCondition.Rain, weatherConditionFromCode(63))
        assertEquals(WeatherCondition.Snow, weatherConditionFromCode(73))
        assertEquals(WeatherCondition.Showers, weatherConditionFromCode(81))
        assertEquals(WeatherCondition.Thunderstorm, weatherConditionFromCode(95))
    }

    @Test
    fun compassDirectionLabelFormatsEightDirections() {
        assertEquals("北", compassDirectionLabel(0))
        assertEquals("北東", compassDirectionLabel(45))
        assertEquals("東", compassDirectionLabel(90))
        assertEquals("南東", compassDirectionLabel(135))
        assertEquals("南", compassDirectionLabel(180))
        assertEquals("南西", compassDirectionLabel(225))
        assertEquals("西", compassDirectionLabel(270))
        assertEquals("北西", compassDirectionLabel(315))
        assertEquals("北", compassDirectionLabel(359))
    }

    @Test
    fun skyTimeOfDayResolvesAccurately() {
        val sunrise = 6 * 60 + 50
        val sunset = 16 * 60 + 35
        assertEquals(SkyTimeOfDay.Night, resolveSkyTimeOfDay(20 * 60 + 26, sunrise, sunset, false))
        assertEquals(SkyTimeOfDay.Dawn, resolveSkyTimeOfDay(6 * 60 + 40, sunrise, sunset, false))
        assertEquals(SkyTimeOfDay.Day, resolveSkyTimeOfDay(12 * 60, sunrise, sunset, true))
        assertEquals(SkyTimeOfDay.Dusk, resolveSkyTimeOfDay(16 * 60 + 30, sunrise, sunset, true))
    }

    @Test
    fun forecastAndAirQualityUrlsUseSelectedCoordinates() {
        val tokyo = WeatherPresetCities.first()
        val forecastUrl = buildForecastUrl(tokyo)
        assertTrue(forecastUrl.startsWith("https://api.open-meteo.com/v1/forecast"))
        assertTrue(forecastUrl.contains("pressure_msl"))
        assertTrue(forecastUrl.contains("wind_direction_10m"))
        assertTrue(forecastUrl.contains("sunrise,sunset"))

        val aqiUrl = buildAirQualityUrl(tokyo)
        assertTrue(aqiUrl.startsWith("https://air-quality-api.open-meteo.com/v1/air-quality"))
        assertTrue(aqiUrl.contains("us_aqi"))
    }

    @Test
    fun parseWeatherForecastJsonExtractsAllExtendedFields() {
        val sample = """
            {
              "current": {
                "time": "2026-12-29T20:00",
                "temperature_2m": 6.4,
                "apparent_temperature": 5.8,
                "relative_humidity_2m": 69,
                "is_day": 0,
                "weather_code": 0,
                "wind_speed_10m": 6.3,
                "wind_direction_10m": 0,
                "pressure_msl": 1015.2
              },
              "hourly": {
                "time": ["2026-12-29T19:00", "2026-12-29T20:00", "2026-12-29T21:00", "2026-12-30T00:00"],
                "temperature_2m": [7.0, 6.4, 5.2, 4.9],
                "precipitation_probability": [0, 5, 10, 15],
                "weather_code": [0, 0, 0, 2],
                "is_day": [0, 0, 0, 0],
                "wind_speed_10m": [5.1, 6.3, 9.3, 14.8]
              },
              "daily": {
                "time": ["2026-12-29", "2026-12-30", "2026-12-31"],
                "weather_code": [0, 0, 2],
                "temperature_2m_max": [11.0, 12.0, 10.0],
                "temperature_2m_min": [2.0, 2.0, 5.0],
                "uv_index_max": [3.0, 3.5, 2.0],
                "precipitation_probability_max": [5, 10, 30],
                "sunrise": ["2026-12-29T06:50"],
                "sunset": ["2026-12-29T16:35"]
              }
            }
        """.trimIndent()

        val snapshot = parseWeatherForecastJson(WeatherPresetCities.first(), sample, 123456L)
        assertEquals(6.4, snapshot.currentTempC, 0.001)
        assertEquals(69, snapshot.humidityPercent)
        assertEquals(1015.2, snapshot.pressureHpa, 0.001)
        assertEquals(0, snapshot.windDirectionDegrees)
        assertEquals("北", snapshot.windDirectionLabel)
        assertEquals("06:50", formatClockTime(snapshot.sunriseIso))
        assertEquals("16:35", formatClockTime(snapshot.sunsetIso))
        assertFalse(snapshot.isDay)
        assertEquals(3, snapshot.hourly.size)
        assertEquals("現在", snapshot.hourly[0].timeLabel)
        assertEquals("21:00", snapshot.hourly[1].timeLabel)
        assertEquals("12/30", snapshot.hourly[2].timeLabel)
        assertEquals(6.3, snapshot.hourly[0].windSpeedKmh, 0.001)
        assertEquals(3, snapshot.daily.size)
        assertEquals("今日", snapshot.daily[0].dayLabel)
        assertEquals("明日", snapshot.daily[1].dayLabel)
        assertEquals("木", snapshot.daily[2].dayLabel)
    }

    @Test
    fun parseAirQualityJsonExtractsMetrics() {
        val sample = """
            {
              "current": {
                "us_aqi": 53,
                "pm2_5": 13.4,
                "pm10": 24.8,
                "ozone": 62.0,
                "nitrogen_dioxide": 18.5
              }
            }
        """.trimIndent()

        val aqi = parseAirQualityJson(sample)
        assertNotNull(aqi)
        assertEquals(53, aqi!!.usAqi)
        assertEquals("中程度", aqi.label)
        assertEquals(13.4, aqi.pm25, 0.001)
        assertEquals(24.8, aqi.pm10, 0.001)
        assertEquals(62.0, aqi.ozone, 0.001)
        assertEquals(18.5, aqi.nitrogenDioxide, 0.001)
    }

    @Test
    fun dewPointAndMoonPhaseAndVisibilityHelpersWork() {
        // 気温 5℃・湿度 55% なら露点は約 -3.3℃
        val dew = computeDewPointC(5.0, 55)
        assertEquals(-3.3, dew, 0.3)

        // 基準新月（2000-01-06T18:14:00Z）は「新月」
        val newMoon = computeMoonPhaseInfo(947_182_440_000L, nowMinutesOfDay = 720)
        assertEquals("新月", newMoon.phaseLabel)
        assertTrue(newMoon.ageDays < 0.35 || newMoon.ageDays > 29.2)
        assertFalse(newMoon.isSouthernHemisphere)

        // 現在地（東京 vs サンノゼ vs シドニー）で月の出/入や半球判定が各地点に対応することを確認
        val sampleUtc = 1_798_604_800_000L // 2026-12-30 頃
        val tokyo = computeMoonPhaseInfo(sampleUtc, latitude = 35.6762, longitude = 139.6503, utcOffsetSeconds = 9 * 3600)
        val sanJose = computeMoonPhaseInfo(sampleUtc, latitude = 37.3382, longitude = -121.8863, utcOffsetSeconds = -8 * 3600)
        val sydney = computeMoonPhaseInfo(sampleUtc, latitude = -33.8688, longitude = 151.2093, utcOffsetSeconds = 11 * 3600)
        assertFalse(tokyo.isSouthernHemisphere)
        assertFalse(sanJose.isSouthernHemisphere)
        assertTrue(sydney.isSouthernHemisphere)
        assertTrue(tokyo.nextEventTime.matches(Regex("\\d{2}:\\d{2}")))
        assertTrue(sanJose.nextEventTime.matches(Regex("\\d{2}:\\d{2}")))
        assertTrue(sydney.nextEventTime.matches(Regex("\\d{2}:\\d{2}")))
        assertTrue(tokyo.nextEventLabel != sanJose.nextEventLabel || tokyo.nextEventTime != sydney.nextEventTime)

        assertEquals("視界は極めて良好です。", visibilityStatusLabel(35.0))
        assertEquals("視界不良です。", visibilityStatusLabel(0.5))
        assertEquals("弱い", uvIndexLabel(1.0))
        assertEquals("非常に強い", uvIndexLabel(9.0))
    }

    @Test
    fun parseGeocodingJsonExtractsCities() {
        val sample = """
            {
              "results": [
                {"name": "札幌市", "admin1": "北海道", "country": "日本", "latitude": 43.06, "longitude": 141.35}
              ]
            }
        """.trimIndent()

        val cities = parseGeocodingJson(sample)
        assertEquals(1, cities.size)
        assertEquals("札幌市", cities[0].name)
        assertEquals("北海道 · 日本", cities[0].region)
    }

    @Test
    fun parseGsiAddressSearchJsonExtractsMunicipalities() {
        val sample = """
            [
              {
                "geometry": {"coordinates": [139.7016, 35.6580], "type": "Point"},
                "type": "Feature",
                "properties": {"title": "東京都渋谷区"}
              },
              {
                "geometry": {"coordinates": [139.7805, 35.7422], "type": "Point"},
                "type": "Feature",
                "properties": {"title": "東京都荒川区町屋"}
              }
            ]
        """.trimIndent()

        val cities = parseGsiAddressSearchJson(sample)
        assertEquals(2, cities.size)
        assertEquals("渋谷区", cities[0].name)
        assertEquals("東京都", cities[0].region)
        assertEquals("JP", cities[0].countryCode)
        assertEquals("荒川区 町屋", cities[1].name)
        assertEquals("東京都", cities[1].region)
    }

    @Test
    fun resolvedConditionFollowsHourlyForecastByCurrentHour() {
        val city = WeatherCity("東京", "東京都", 35.6762, 139.6503, "JP")
        val snap = WeatherSnapshot(
            city = city,
            currentTempC = 10.0,
            apparentTempC = 9.0,
            humidityPercent = 50,
            windSpeedKmh = 5.0,
            uvIndexMax = 3.0,
            precipitationProbabilityNow = 10,
            weatherCode = 3, // 1日代表は曇りでも、1時間ごとの天気を優先する
            isDay = true,
            fetchedAtMillis = 0L,
            hourly = listOf(
                HourlyForecastItem("2026-12-31T14:00", "14:00", 11.0, 0, 0, true),   // 14時: 晴れ
                HourlyForecastItem("2026-12-31T15:00", "15:00", 10.0, 80, 61, true), // 15時: 雨
                HourlyForecastItem("2026-12-31T16:00", "16:00", 9.0, 20, 3, true),   // 16時: 曇り
            ),
            daily = emptyList(),
            utcOffsetSeconds = 9 * 3600,
        )
        val at14Jst = java.time.ZonedDateTime.of(2026, 12, 31, 14, 20, 0, 0, java.time.ZoneOffset.ofHours(9)).toInstant().toEpochMilli()
        val at15Jst = java.time.ZonedDateTime.of(2026, 12, 31, 15, 10, 0, 0, java.time.ZoneOffset.ofHours(9)).toInstant().toEpochMilli()
        val at16Jst = java.time.ZonedDateTime.of(2026, 12, 31, 16, 45, 0, 0, java.time.ZoneOffset.ofHours(9)).toInstant().toEpochMilli()

        assertEquals(WeatherCondition.Clear, snap.resolvedCondition(at14Jst))
        assertEquals(WeatherCondition.Rain, snap.resolvedCondition(at15Jst))
        assertEquals(WeatherCondition.Cloudy, snap.resolvedCondition(at16Jst))
    }

    @Test
    fun staleDaytimeCacheResolvesToDuskWhenOpenedInEvening() {
        val city = WeatherCity("東京", "東京都", 35.6762, 139.6503, "JP")
        // 昼（13:00）に取得・保存されたキャッシュを想定（currentTimeIso は昼、isDay = true）
        val daytimeCachedSnap = WeatherSnapshot(
            city = city,
            currentTempC = 14.0,
            apparentTempC = 13.0,
            humidityPercent = 45,
            windSpeedKmh = 6.0,
            uvIndexMax = 4.0,
            precipitationProbabilityNow = 0,
            weatherCode = 0,
            isDay = true,
            currentTimeIso = "2027-01-01T13:00",
            sunriseIso = "2027-01-01T06:51",
            sunsetIso = "2027-01-01T16:38",
            fetchedAtMillis = 0L,
            hourly = listOf(
                HourlyForecastItem("2027-01-01T13:00", "13:00", 14.0, 0, 0, true),
                HourlyForecastItem("2027-01-01T16:00", "16:00", 10.0, 10, 2, true),
                HourlyForecastItem("2027-01-01T20:00", "20:00", 6.0, 20, 3, false),
            ),
            daily = emptyList(),
            utcOffsetSeconds = 9 * 3600,
        )
        // 夕方（16:40 JST）にアプリを開いた直後、昼のキャッシュのままでも夕方（Dusk）と夕方予報になること
        val atEveningJst = java.time.ZonedDateTime.of(2027, 1, 1, 16, 40, 0, 0, java.time.ZoneOffset.ofHours(9))
            .toInstant().toEpochMilli()
        assertEquals(SkyTimeOfDay.Dusk, daytimeCachedSnap.resolveSkyTimeOfDayNow(atEveningJst))
        assertEquals(WeatherCondition.PartlyCloudy, daytimeCachedSnap.resolvedCondition(atEveningJst))

        // 夜（20:15 JST）に開いた直後は Night・夜の予報になること
        val atNightJst = java.time.ZonedDateTime.of(2027, 1, 1, 20, 15, 0, 0, java.time.ZoneOffset.ofHours(9))
            .toInstant().toEpochMilli()
        assertEquals(SkyTimeOfDay.Night, daytimeCachedSnap.resolveSkyTimeOfDayNow(atNightJst))
        assertEquals(WeatherCondition.Cloudy, daytimeCachedSnap.resolvedCondition(atNightJst))
    }
}
