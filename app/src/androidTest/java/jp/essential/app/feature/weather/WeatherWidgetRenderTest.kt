package jp.essential.app.feature.weather

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.feature.run.HealthStepWidgetUpdater
import org.junit.Test
import java.io.File

/**
 * Health 2×2（ダーク/ライト）と、時間×天気変化へ対応した全天気ウィジェットを実描画で PNG 保存する検証テスト。
 */
class WeatherWidgetRenderTest {
    @Test
    fun renderAllWeatherWidgets() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val outDir = File(context.getExternalFilesDir(null), "weather_widgets").apply {
            deleteRecursively()
            mkdirs()
        }

        // Health 2×2（ダーク・ライト）
        val healthDark = HealthStepWidgetUpdater.renderActivityRings2x2Bitmap(
            steps = 5240L,
            stepGoal = 8000L,
            distanceMeters = 3980.0,
            distanceGoalMeters = 6000.0,
            calories = 214.0,
            calorieGoal = 320.0,
            updatedAtText = "12/30 02:20",
            isDark = true,
        )
        savePng(healthDark, File(outDir, "health_2x2_dark.png"))
        val healthLight = HealthStepWidgetUpdater.renderActivityRings2x2Bitmap(
            steps = 5240L,
            stepGoal = 8000L,
            distanceMeters = 3980.0,
            distanceGoalMeters = 6000.0,
            calories = 214.0,
            calorieGoal = 320.0,
            updatedAtText = "12/30 02:20",
            isDark = false,
        )
        savePng(healthLight, File(outDir, "health_2x2_light.png"))

        val city = WeatherCity(name = "東京", region = "東京都", latitude = 35.68, longitude = 139.77, countryCode = "JP")
        val nowMs = System.currentTimeMillis()
        val base = WeatherSnapshot(
            city = city,
            currentTempC = 24.0,
            apparentTempC = 25.0,
            humidityPercent = 48,
            windSpeedKmh = 9.0,
            windDirectionDegrees = 180,
            pressureHpa = 1018.0,
            uvIndexMax = 6.0,
            uvIndexNow = 4.0,
            precipitationProbabilityNow = 10,
            weatherCode = 0,
            isDay = true,
            currentTimeIso = "2026-12-30T13:00",
            sunriseIso = "2026-12-30T06:50",
            sunsetIso = "2026-12-30T16:36",
            fetchedAtMillis = nowMs,
            airQuality = AirQualitySnapshot(usAqi = 42, pm25 = 8.4, pm10 = 14.0, ozone = 50.0, nitrogenDioxide = 10.0),
            hourly = listOf(
                HourlyForecastItem("2026-12-30T13:00", "現在", 24.0, 0, 0, true, 9.0),
                HourlyForecastItem("2026-12-30T14:00", "14:00", 23.0, 0, 0, true, 10.0),
                HourlyForecastItem("2026-12-30T15:00", "15:00", 23.0, 0, 1, true, 11.0),
                HourlyForecastItem("2026-12-30T16:00", "16:00", 21.0, 10, 2, true, 12.0),
                HourlyForecastItem("2026-12-30T17:00", "17:00", 20.0, 20, 2, false, 10.0),
                HourlyForecastItem("2026-12-30T18:00", "18:00", 20.0, 30, 3, false, 8.0),
            ),
            daily = listOf(
                DailyForecastItem("2026-12-30", "今日", 95, 26.0, 18.0, 60),
                DailyForecastItem("2026-12-31", "明日", 2, 28.0, 20.0, 20),
                DailyForecastItem("2027-01-01", "金", 2, 32.0, 18.0, 10),
                DailyForecastItem("2027-01-02", "土", 0, 29.0, 18.0, 0),
                DailyForecastItem("2027-01-03", "日", 61, 28.0, 16.0, 80),
            ),
        )

        val nightSnap = base.copy(currentTempC = 6.0, weatherCode = 0, isDay = false, currentTimeIso = "2026-12-30T01:45")
        val dawnSnap = base.copy(currentTempC = 8.0, weatherCode = 1, isDay = true, currentTimeIso = "2026-12-30T06:55")
        val duskSnap = base.copy(currentTempC = 14.0, weatherCode = 1, isDay = true, currentTimeIso = "2026-12-30T16:28")
        val thunderSnap = base.copy(currentTempC = 19.0, weatherCode = 95, isDay = false, currentTimeIso = "2026-12-30T22:15")
        val snowSnap = base.copy(currentTempC = 0.0, weatherCode = 73, isDay = true, currentTimeIso = "2026-12-30T11:30")

        val targets = listOf(
            "large_night" to (WeatherWidgetKind.ForecastLarge to nightSnap),
            "large_dawn" to (WeatherWidgetKind.ForecastLarge to dawnSnap),
            "large_thunder" to (WeatherWidgetKind.ForecastLarge to thunderSnap),
            "hourly_dusk" to (WeatherWidgetKind.HourlyMedium to duskSnap),
            "weekly_snow" to (WeatherWidgetKind.WeeklyMedium to snowSnap),
            "slim_night" to (WeatherWidgetKind.Slim4x1 to nightSnap),
            "compact_sunny" to (WeatherWidgetKind.Compact2x2 to base),
        )
        targets.forEach { (name, pair) ->
            val bmp = WeatherWidgetRenderer.renderWidgetBitmap(context, pair.first, city, pair.second)
            savePng(bmp, File(outDir, "$name.png"))
        }
    }

    private fun savePng(bmp: Bitmap, file: File) {
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        bmp.recycle()
    }
}
