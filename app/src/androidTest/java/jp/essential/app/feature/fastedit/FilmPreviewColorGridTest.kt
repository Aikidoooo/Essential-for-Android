package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Alignment
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** セル中央を採り、拡大縮小・420境界の混色と補正自体の差を分けて調べる。 */
class FilmPreviewColorGridTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun measureSixteenColorsAtBrightnessAndSaturationBoundaries() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val temporary = mutableListOf<File>()
        fun temp(suffix: String) = File.createTempFile("film-color-grid-", suffix, context.cacheDir).also { temporary += it }
        val inputImage = temp(".png")
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val colors = intArrayOf(0x000000,0xffffff,0x808080,0x101010,0xff0000,0x00ff00,0x0000ff,0xffff00,
            0x00ffff,0xff00ff,0xa0643c,0x2090d0,0xf0c090,0x402010,0xe0e0e0,0x101080)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint()
            colors.forEachIndexed { index, color ->
                paint.color = color or (0xff shl 24)
                val x = (index % 4) * 64f; val y = (index / 4) * 64f
                canvas.drawRect(x, y, x + 64, y + 64, paint)
            }
            inputImage.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { bitmap.recycle() }
        val input = temp(".mp4")
        FfmpegRunner.execute(context, listOf("-loop", "1", "-i", inputImage.absolutePath, "-t", "1", "-r", "24", "-c:v", "mpeg4", "-q:v", "1", "-pix_fmt", "yuv420p", "-y", input.absolutePath))
        val original = input.readBytes()
        val file = ReferencedFile(Uri.fromFile(input), input.name, "video/mp4", ReferencedMediaType.Video, input.length(), 1000, 24f, 256, 256)
        val settings = mutableStateOf(FastEditSettings())
        val frames = AtomicInteger()
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        val rows = mutableListOf("brightness,saturation,filter,intensity,cell,source_rgb,export_rgb,preview_rgb,max_error")
        try {
            scenario.onActivity { activity -> activity.setContent {
                Box(Modifier.fillMaxSize().safeDrawingPadding(),contentAlignment=Alignment.Center) {
                FilmVideoPreview(file, Modifier.size(256.dp).testTag("film-color-grid"),
                    onPrepared = { it.seekTo(250L, MediaPlayer.SEEK_CLOSEST) }, onStopped = {}, onError = { error("動画準備失敗") },
                    onFrameAvailable = { frames.incrementAndGet() }, brightness = settings.value.brightness, saturation = settings.value.saturation,
                    filterPreset=settings.value.filterPreset,filterIntensity=settings.value.filterIntensity)
                }
            } }
            compose.waitUntil(10000) { frames.get() > 0 }
            val cases = listOf(0f to 1f, -.5f to 1f, .5f to 1f, 0f to 0f, 0f to 2f, -.5f to 0f, .5f to 0f, -.5f to 2f, .5f to 2f, .1f to .5f)
                .map { FastEditSettings(brightness=it.first,saturation=it.second) } + listOf(
                    FastEditSettings(filterPreset=FilmFilterPreset.Colorful,filterIntensity=100f),
                    FastEditSettings(filterPreset=FilmFilterPreset.Warm,filterIntensity=100f),
                    FastEditSettings(filterPreset=FilmFilterPreset.Cool,filterIntensity=60f),
                )
            for (value in cases) {
                val brightness=value.brightness;val saturation=value.saturation
                val output = FastEditEngine(context).render(file, value).also { temporary += it }
                val reader = MediaMetadataRetriever()
                val expected = try { reader.setDataSource(output.absolutePath); reader.getFrameAtTime(250000, MediaMetadataRetriever.OPTION_CLOSEST)!! } finally { reader.release() }
                compose.runOnIdle { settings.value = value }
                compose.waitForIdle()
                // 変更前の安定フレームを完了とせず、期待画素との一致も確認する。
                var previous: List<Int>? = null
                var stable = 0
                var pixels = emptyList<Int>()
                compose.waitUntil(5000) {
                    val bounds = compose.onNodeWithTag("film-color-grid").fetchSemanticsNode().boundsInWindow
                    val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    try {
                        pixels = colors.indices.map { index -> shot.getPixel(
                            (bounds.left + bounds.width * ((index % 4 + .5f) / 4)).toInt(),
                            (bounds.top + bounds.height * ((index / 4 + .5f) / 4)).toInt()) }
                    } finally { shot.recycle() }
                    if (pixels == previous) stable++ else stable=0
                    previous=pixels
                    val matched=pixels.indices.all { index ->
                        val target=expected.getPixel(index%4*64+32,index/4*64+32)
                        val actual=pixels[index]
                        maxOf(abs(Color.red(target)-Color.red(actual)),abs(Color.green(target)-Color.green(actual)),abs(Color.blue(target)-Color.blue(actual)))<=8
                    }
                    stable >= 2 && matched
                }
                var maximum = 0
                try {
                    colors.indices.forEach { index ->
                        val target = expected.getPixel(index % 4 * 64 + 32, index / 4 * 64 + 32)
                        val actual = pixels[index]
                        val difference = maxOf(abs(Color.red(target)-Color.red(actual)), abs(Color.green(target)-Color.green(actual)), abs(Color.blue(target)-Color.blue(actual)))
                        maximum=maxOf(maximum,difference)
                        rows += "$brightness,$saturation,${value.filterPreset},${value.filterIntensity},$index,${colors[index]},$target,$actual,$difference"
                    }
                } finally { expected.recycle() }
                android.util.Log.i("FilmColorGrid", "brightness=$brightness saturation=$saturation filter=${value.filterPreset} intensity=${value.filterIntensity} max=$maximum")
                if (value==FastEditSettings()) assertTrue("無補正の最大差=$maximum",maximum<=8)
                assertTrue("YUV補正=$brightness/$saturation/${value.filterPreset}/${value.filterIntensity} 最大差=$maximum", maximum<=8)
                FfmpegRunner.execute(context, listOf("-i",output.absolutePath,"-f","null","-"))
            }
            assertArrayEquals(original,input.readBytes())
        } finally {
            File(context.getExternalFilesDir(null),"film-color-grid.csv").writeText(rows.joinToString("\n"))
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-color-grid-safe.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            scenario.close();temporary.forEach { it.delete() }
        }
    }
}
