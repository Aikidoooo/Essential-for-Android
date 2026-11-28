package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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
import java.util.concurrent.atomic.AtomicBoolean

class FilmPreviewColorIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun blurDoesNotSampleTheOtherSideOfCropBoundary() = runBlocking<Unit> {
        assertBlurStaysInsideCrop(FilmClipEffect.Blur)
    }

    @Test fun gaussianBlurDoesNotSampleTheOtherSideOfCropBoundary() = runBlocking<Unit> {
        assertBlurStaysInsideCrop(FilmClipEffect.GaussianBlur)
    }

    private suspend fun assertBlurStaysInsideCrop(kind: FilmClipEffect) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val input = File(context.cacheDir, "preview-blur-crop-${System.nanoTime()}.mp4")
        try {
            FfmpegRunner.execute(context, listOf(
                "-f", "lavfi", "-i", "color=c=red:s=320x360:r=10:d=1",
                "-f", "lavfi", "-i", "color=c=blue:s=320x360:r=10:d=1",
                "-filter_complex", "[0:v][1:v]hstack=inputs=2[v]",
                "-map", "[v]", "-c:v", "mpeg4", "-pix_fmt", "yuv420p", "-y", input.absolutePath,
            ))
            val file = ReferencedFile(Uri.fromFile(input), input.name, "video/mp4", ReferencedMediaType.Video,
                input.length(), 1000, 10f, 640, 360)
            val effect = mutableStateOf(FilmClipEffectFrame(kind, 1f))
            val framed = AtomicBoolean(false)
            val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            try {
                scenario.onActivity { activity -> activity.setContent {
                    FilmVideoPreview(file, Modifier.size(240.dp, 135.dp).testTag("film-blur-crop-preview"),
                        onPrepared = { it.seekTo(500L, MediaPlayer.SEEK_CLOSEST) },
                        onStopped = {}, onError = { error("動画準備失敗") },
                        onFrameAvailable = { framed.set(true) }, clipEffect = effect.value)
                } }
                compose.waitUntil(10000) { framed.get() }
                val bounds = compose.onNodeWithTag("film-blur-crop-preview").fetchSemanticsNode().boundsInWindow
                fun boundaryPixel(): Int {
                    val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    return try {
                        screenshot.getPixel((bounds.center.x - bounds.width * .004f).toInt(), bounds.center.y.toInt())
                    } finally {
                        screenshot.recycle()
                    }
                }
                compose.waitUntil(5000) {
                    val pixel = boundaryPixel()
                    Color.red(pixel) in 60..245 && Color.blue(pixel) > 20
                }
                compose.runOnIdle {
                    effect.value = effect.value.copy(sampleBounds = FilmClipSampleBounds(right = .5f))
                }
                compose.waitUntil(5000) {
                    val pixel = boundaryPixel()
                    Color.red(pixel) > 220 && Color.blue(pixel) < 16
                }
            } finally {
                scenario.close()
            }
        } finally {
            input.delete()
        }
    }

    @Test fun directionalBlurPreviewOnlySpreadsAlongSelectedAxis() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val input = File.createTempFile("film-directional-preview-", ".mp4", context.cacheDir)
        try {
            FfmpegRunner.execute(context, listOf(
                "-f", "lavfi", "-i", "color=c=black:s=320x240:r=12:d=1",
                "-vf", "drawbox=x=100:y=60:w=120:h=120:color=white:t=fill",
                "-c:v", "mpeg4", "-y", input.absolutePath,
            ))
            val file = ReferencedFile(Uri.fromFile(input), input.name, "video/mp4", ReferencedMediaType.Video,
                input.length(), 1000, 12f, 320, 240)
            val effect = mutableStateOf(FilmClipEffectFrame(FilmClipEffect.HorizontalBlur, 1f))
            val rotation = mutableStateOf(0)
            val framed = AtomicBoolean(false)
            val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            try {
                scenario.onActivity { activity -> activity.setContent {
                    Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
                        FilmVideoPreview(file, Modifier.size(240.dp, 180.dp).graphicsLayer { rotationZ = 90f * rotation.value }.testTag("film-directional-preview"),
                        onPrepared = { it.seekTo(500L, MediaPlayer.SEEK_CLOSEST) },
                        onStopped = {}, onError = { error("動画準備失敗") },
                        onFrameAvailable = { framed.set(true) }, clipEffect = effect.value.forCrop(320f, 240f, FilmClipSampleBounds(), rotation.value, false, false))
                    }
                } }
                compose.waitUntil(10000) { framed.get() }
                fun matches(horizontal: Boolean, rotated: Boolean = false): Boolean {
                    val bounds = compose.onNodeWithTag("film-directional-preview").fetchSemanticsNode().boundsInWindow
                    val horizontalSize = if (rotated) 240f else 320f
                    val verticalSize = if (rotated) 320f else 240f
                    val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    return try {
                        val left = Color.red(screenshot.getPixel((bounds.center.x - bounds.width * (62f / horizontalSize)).toInt(), bounds.center.y.toInt()))
                        val top = Color.red(screenshot.getPixel(bounds.center.x.toInt(), (bounds.center.y - bounds.height * (62f / verticalSize)).toInt()))
                        if (horizontal) left > 25 && top < 16 else top > 25 && left < 16
                    } finally {
                        screenshot.recycle()
                    }
                }
                compose.waitUntil(5000) { matches(horizontal = true) }
                compose.runOnIdle { effect.value = effect.value.copy(effect = FilmClipEffect.VerticalBlur) }
                compose.waitUntil(5000) { matches(horizontal = false) }
                compose.runOnIdle { rotation.value = 1 }
                compose.waitUntil(5000) { matches(horizontal = false, rotated = true) }
                compose.runOnIdle { effect.value = effect.value.copy(effect = FilmClipEffect.HorizontalBlur) }
                compose.waitUntil(5000) { matches(horizontal = true, rotated = true) }
            } finally {
                scenario.close()
            }
        } finally {
            input.delete()
        }
    }

    @Test fun pixelatePreviewProducesFlatColorBlocks() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val input = File.createTempFile("film-pixelate-preview-", ".mp4", context.cacheDir)
        try {
            FfmpegRunner.execute(context, listOf(
                "-f", "lavfi", "-i", "nullsrc=s=320x240:r=12:d=1",
                "-vf", "geq=lum='if(gte(X,312),16,16+219*X/(W-1))':cb=128:cr=128",
                "-c:v", "mpeg4", "-y", input.absolutePath,
            ))
            val file = ReferencedFile(Uri.fromFile(input), input.name, "video/mp4", ReferencedMediaType.Video,
                input.length(), 1000, 12f, 320, 240)
            val effect = mutableStateOf(FilmClipEffectFrame())
            val framed = AtomicBoolean(false)
            val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            try {
                scenario.onActivity { activity -> activity.setContent {
                    FilmVideoPreview(file, Modifier.size(240.dp, 180.dp).testTag("film-pixelate-preview"),
                        onPrepared = { it.seekTo(500L, MediaPlayer.SEEK_CLOSEST) },
                        onStopped = {}, onError = { error("動画準備失敗") },
                        onFrameAvailable = { framed.set(true) }, clipEffect = effect.value)
                } }
                compose.waitUntil(10000) { framed.get() }
                val bounds = compose.onNodeWithTag("film-pixelate-preview").fetchSemanticsNode().boundsInWindow
                fun redValues(vararg points: Int): List<Int> {
                    val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    return try {
                        points.map { x ->
                            Color.red(screenshot.getPixel((bounds.left + bounds.width * (x / 320f)).toInt(), bounds.center.y.toInt()))
                        }
                    } finally {
                        screenshot.recycle()
                    }
                }
                compose.waitUntil(5000) {
                    val (first, second, third) = redValues(147, 158, 171)
                    second - first > 4 && third - second > 4
                }
                compose.runOnIdle { effect.value = FilmClipEffectFrame(FilmClipEffect.Pixelate, 1f) }
                compose.waitUntil(5000) {
                    val (first, second, third) = redValues(147, 158, 171)
                    kotlin.math.abs(second - first) <= 2 && third - second > 8
                }
                // x=312から黒。末端格子[306,315)の中央は白寄りの範囲にある。
                compose.runOnIdle {
                    effect.value = effect.value.copy(sampleBounds = FilmClipSampleBounds(right = 315f / 320))
                }
                compose.waitUntil(5000) { redValues(313).single() > 200 }
            } finally {
                scenario.close()
            }
        } finally {
            input.delete()
        }
    }

    @Test fun pausedPlayingSeekAndResumeMatchSdrExportWithinTolerance() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val input = File(context.cacheDir, "preview-color-${System.nanoTime()}.mp4")
        val outputs = mutableListOf<File>()
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=0xa0643c:s=160x90:r=24", "-t", "3", "-c:v", "mpeg4", "-y", input.absolutePath))
        val original = input.readBytes()
        val file = ReferencedFile(Uri.fromFile(input), input.name, "video/mp4", ReferencedMediaType.Video, input.length(), 3000, 24f, 160, 90)
        val settings = mutableStateOf(FastEditSettings())
        val framed = AtomicBoolean(false)
        var player: MediaPlayer? = null
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                FilmVideoPreview(file, Modifier.size(240.dp, 135.dp).testTag("color-video"),
                    onPrepared = { player = it; it.seekTo(500L, MediaPlayer.SEEK_CLOSEST) },
                    onStopped = {}, onError = { error("動画準備失敗") }, onFrameAvailable = { framed.set(true) },
                    brightness = settings.value.brightness,
                    saturation = settings.value.saturation,
                    contrast = settings.value.contrast,
                    filterPreset = settings.value.filterPreset,
                    filterIntensity = settings.value.filterIntensity,
                )
            } }
            compose.waitUntil(10000) { framed.get() }
            fun pixel(): Int {
                compose.waitForIdle()
                val bounds = compose.onNodeWithTag("color-video").fetchSemanticsNode().boundsInWindow
                val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                try { return shot.getPixel(bounds.center.x.toInt(), bounds.center.y.toInt()) } finally { shot.recycle() }
            }
            suspend fun compare(value: FastEditSettings) {
                val output = FastEditEngine(context).render(file, value).also { outputs += it }
                val reader = MediaMetadataRetriever()
                val expected = try {
                    reader.setDataSource(output.absolutePath)
                    val frame = reader.getFrameAtTime(500000, MediaMetadataRetriever.OPTION_CLOSEST)!!
                    try { frame.getPixel(frame.width / 2, frame.height / 2) } finally { frame.recycle() }
                } finally { reader.release() }
                compose.runOnIdle { settings.value = value }
                // 停止中にもRenderThreadの更新が届くまで、実画素で待つ。
                compose.waitUntil(5000) {
                    val actual = pixel()
                    listOf(Color.red(actual) - Color.red(expected), Color.green(actual) - Color.green(expected), Color.blue(actual) - Color.blue(expected)).all { kotlin.math.abs(it) <= 8 }
                }
                android.util.Log.i("FilmPreviewColor", "SDR expected=$expected actual=${pixel()} brightness=${value.brightness} saturation=${value.saturation}")
            }
            compare(FastEditSettings())
            compare(FastEditSettings(brightness=.1f, saturation=0f))
            compare(FastEditSettings(brightness=-.1f, saturation=1.4f))
            compare(FastEditSettings(contrast=0f,saturation=0f))
            compare(FastEditSettings(contrast=.5f))
            compare(FastEditSettings(contrast=2f,brightness=.1f,saturation=.5f))
            scenario.onActivity { player!!.start() }
            compare(FastEditSettings(brightness=.1f, saturation=.5f))
            compare(FastEditSettings(contrast=1.5f,saturation=1.4f))
            scenario.onActivity { player!!.pause(); player!!.seekTo(1500L, MediaPlayer.SEEK_CLOSEST) }
            compare(FastEditSettings(brightness=0f, saturation=1f))
            compare(FastEditSettings(contrast=.25f,brightness=-.1f))
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            compose.waitUntil(10000) { framed.get() }
            compare(FastEditSettings(brightness=.1f, saturation=0f))
            compare(FastEditSettings(contrast=2f))
            val burstFinal = FastEditSettings(
                brightness=.23f,
                saturation=1.7f,
                contrast=1.65f,
                filterPreset=FilmFilterPreset.Cool,
                filterIntensity=100f,
            )
            compare(burstFinal)
            val expectedBurst = MediaMetadataRetriever().let { reader ->
                try {
                    reader.setDataSource(outputs.last().absolutePath)
                    reader.getFrameAtTime(500000, MediaMetadataRetriever.OPTION_CLOSEST)!!
                } finally {
                    reader.release()
                }
            }
            val expectedBurstColor = expectedBurst.getPixel(expectedBurst.width / 2, expectedBurst.height / 2)
            try {
                scenario.onActivity { activity ->
                    val preview = findFilmColorTextureView(activity.window.decorView)
                        ?: error("動画プレビュー面が見つかりません")
                    assertTrue("直接GL描画経路", preview.usesDirectRendering)
                    repeat(96) { index ->
                        val amount = index / 95f
                        preview.applyYuvColor(
                            brightness = -.5f + amount,
                            saturation = (index % 5) * .5f,
                            contrast = (index % 5) * .5f,
                            filterPreset = FilmFilterPreset.entries[index % FilmFilterPreset.entries.size],
                            filterIntensity = (index % 5) * 25f,
                        )
                    }
                    assertTrue("最新色補正が描画要求として受理される", preview.applyYuvColor(
                        burstFinal.brightness,
                        burstFinal.saturation,
                        burstFinal.contrast,
                        burstFinal.filterPreset,
                        burstFinal.filterIntensity,
                    ))
                }
                compose.waitUntil(5000) {
                    val actual = pixel()
                    listOf(
                        Color.red(actual) - Color.red(expectedBurstColor),
                        Color.green(actual) - Color.green(expectedBurstColor),
                        Color.blue(actual) - Color.blue(expectedBurstColor),
                    ).all { kotlin.math.abs(it) <= 8 }
                }
            } finally {
                expectedBurst.recycle()
            }
            assertArrayEquals(original, input.readBytes())
            outputs.forEach { FfmpegRunner.execute(context, listOf("-i", it.absolutePath, "-f", "null", "-")) }
        } finally { scenario.close(); outputs.forEach { it.delete() }; input.delete() }
    }
}

private fun findFilmColorTextureView(root: android.view.View): FilmColorTextureView? {
    if (root is FilmColorTextureView) return root
    if (root is android.view.ViewGroup) {
        for (index in 0 until root.childCount) {
            findFilmColorTextureView(root.getChildAt(index))?.let { return it }
        }
    }
    return null
}
