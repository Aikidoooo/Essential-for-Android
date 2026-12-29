package jp.essential.app.feature.weather

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * 全天気×時間帯の背景グラフィックを実際の Compose 描画で一括キャプチャする検証テスト。
 * 生成された PNG は端末の external files dir の `weather_gallery/` に保存される。
 */
class WeatherAtmosphereGalleryTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private data class SceneSpec(
        val fileName: String,
        val condition: WeatherCondition,
        val timeOfDay: SkyTimeOfDay,
        val phase: Float,
    )

    @Test
    fun captureAllWeatherScenes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val outputDir = File(context.getExternalFilesDir(null), "weather_gallery").apply {
            deleteRecursively()
            mkdirs()
        }

        // 各天候がもっとも映える位相（雲配置・流れ星・分岐稲妻・雨雪の密度）を指定する。
        val scenes = listOf(
            SceneSpec("01_clear_dawn", WeatherCondition.Clear, SkyTimeOfDay.Dawn, 0.35f),
            SceneSpec("02_clear_day", WeatherCondition.Clear, SkyTimeOfDay.Day, 0.42f),
            SceneSpec("03_clear_dusk", WeatherCondition.Clear, SkyTimeOfDay.Dusk, 0.38f),
            SceneSpec("04_clear_night", WeatherCondition.Clear, SkyTimeOfDay.Night, 0.052f / 5.2f),
            SceneSpec("05_partly_day", WeatherCondition.PartlyCloudy, SkyTimeOfDay.Day, 0.56f),
            SceneSpec("06_partly_dusk", WeatherCondition.PartlyCloudy, SkyTimeOfDay.Dusk, 0.56f),
            SceneSpec("07_partly_night", WeatherCondition.PartlyCloudy, SkyTimeOfDay.Night, 0.56f),
            SceneSpec("08_cloudy_day", WeatherCondition.Cloudy, SkyTimeOfDay.Day, 0.52f),
            SceneSpec("09_cloudy_dusk", WeatherCondition.Cloudy, SkyTimeOfDay.Dusk, 0.52f),
            SceneSpec("10_cloudy_night", WeatherCondition.Cloudy, SkyTimeOfDay.Night, 0.52f),
            SceneSpec("11_fog_day", WeatherCondition.Fog, SkyTimeOfDay.Day, 0.30f),
            SceneSpec("12_fog_night", WeatherCondition.Fog, SkyTimeOfDay.Night, 0.30f),
            SceneSpec("13_rain_day", WeatherCondition.Rain, SkyTimeOfDay.Day, 0.48f),
            SceneSpec("14_rain_dusk", WeatherCondition.Rain, SkyTimeOfDay.Dusk, 0.48f),
            SceneSpec("15_rain_night", WeatherCondition.Rain, SkyTimeOfDay.Night, 0.48f),
            SceneSpec("16_thunder_night", WeatherCondition.Thunderstorm, SkyTimeOfDay.Night, 0.130f / 6.5f),
            SceneSpec("17_snow_day", WeatherCondition.Snow, SkyTimeOfDay.Day, 0.33f),
            SceneSpec("18_snow_night", WeatherCondition.Snow, SkyTimeOfDay.Night, 0.33f),
        )

        val currentCondition = mutableStateOf(WeatherCondition.Clear)
        val currentTime = mutableStateOf(SkyTimeOfDay.Night)
        val currentPhase = mutableFloatStateOf(0.01f)

        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    val palette = resolveWeatherSkyPalette(currentCondition.value, currentTime.value)
                    EssentialTheme(darkTheme = true) {
                        Box(Modifier.fillMaxSize().testTag("weather-gallery-canvas")) {
                            WeatherAtmosphereBackground(
                                condition = currentCondition.value,
                                timeOfDay = currentTime.value,
                                palette = palette,
                                motionEnabled = false,
                                overridePhase = currentPhase.floatValue,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
            compose.waitForIdle()

            scenes.forEach { scene ->
                compose.runOnIdle {
                    currentCondition.value = scene.condition
                    currentTime.value = scene.timeOfDay
                    currentPhase.floatValue = scene.phase
                }
                compose.waitForIdle()
                Thread.sleep(80L)

                val bmp = compose.onNodeWithTag("weather-gallery-canvas").captureToImage().asAndroidBitmap()
                val targetW = 540
                val targetH = (bmp.height * (targetW.toFloat() / bmp.width)).toInt()
                val scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
                File(outputDir, "${scene.fileName}.png").outputStream().use {
                    scaled.compress(Bitmap.CompressFormat.PNG, 94, it)
                }
                scaled.recycle()
                bmp.recycle()
            }
        } finally {
            scenario.close()
        }
    }
}
