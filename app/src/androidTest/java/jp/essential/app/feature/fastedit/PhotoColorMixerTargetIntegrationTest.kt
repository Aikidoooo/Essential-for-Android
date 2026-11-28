package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoColorMixerTargetIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun imageDragAdjustsHslAndSurvivesProjectSaveAndPngExport() {
        val (source, file) = PhotoEditFixture.file(context)
        val initial = PhotoDocument()
        val engine = PhotoEditEngine(context)
        val decoded = runBlocking { engine.load(file, 640) }
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    PhotoEditWorkspace(file, {}, {}, initialDocument = initial, onDocumentChanged = { latest = it })
                }
            } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            fun begin(parameterTag: String) {
                compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
                compose.onNodeWithTag("photo-color-section-2").performClick()
                compose.onNodeWithTag(parameterTag).performClick()
                compose.onNodeWithTag("photo-mixer-target-start").performClick()
            }
            fun drag(horizontal: Boolean, increase: Boolean, stepFraction: Float) {
                compose.onNodeWithTag("photo-canvas").performTouchInput {
                    val start = Offset(width * .5f, height * .8f)
                    val direction = if (increase) 1f else -1f
                    val delta = if (horizontal) Offset(width * stepFraction * direction, 0f)
                    else Offset(0f, -height * stepFraction * direction)
                    down(start)
                    repeat(5) { moveBy(delta, 56) }
                    up()
                }
            }
            fun assertStatus(label: String, increase: Boolean) {
                val sign = if (increase) "+" else "-"
                compose.onNodeWithTag("photo-mixer-target-status").assertTextContains("$label $sign", substring = true)
            }
            fun applyAndWait(changed: () -> Boolean) {
                compose.onNodeWithTag("photo-mixer-target-apply").performClick()
                compose.waitUntil(5000) { changed() }
            }

            begin("photo-mixer-target-hue")
            drag(horizontal = true, increase = true, stepFraction = .05f)
            assertStatus("色相", increase = true)
            applyAndWait { latest.all.mixer.bands.any { it.hue > .01f } }

            val targetPreview = runBlocking { engine.render(decoded, latest) }
            val targetHue = try {
                PhotoColorValue.fromArgb(targetPreview.getPixel(320, 336)).hue
            } finally {
                targetPreview.recycle()
            }
            begin("photo-mixer-target-saturation")
            drag(horizontal = false, increase = true, stepFraction = .05f)
            assertStatus("彩度", increase = true)
            drag(horizontal = true, increase = false, stepFraction = .10f)
            assertStatus("彩度", increase = false)
            applyAndWait {
                effective(latest.all.mixer, targetHue, PhotoMixerParameter.Saturation) < -.4f
            }

            begin("photo-mixer-target-luminance")
            drag(horizontal = false, increase = false, stepFraction = .05f)
            assertStatus("輝度", increase = false)
            applyAndWait { latest.all.mixer.bands.any { it.luminance < -.01f } }
            compose.runOnIdle {
                assertTrue(latest.all.mixer.bands.any { it.hue > .01f })
                assertTrue(latest.all.mixer.bands.any { it.saturation < -.01f })
                assertTrue(latest.all.mixer.bands.any { it.luminance < -.01f })
                assertTrue(latest.all.mixer.bands.any { it.hue == 0f })
            }

            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(5000) { latest.all.mixer.bands.all { it.luminance == 0f } }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(5000) { latest.all.mixer.bands.any { it.luminance < -.01f } }

            val before = runBlocking { engine.render(decoded, initial) }
            val after = runBlocking { engine.render(decoded, latest) }
            assertNotEquals(before.getPixel(320, 336), after.getPixel(320, 336))

            val store = EditorProjectStore(context)
            val saved = runBlocking { store.savePhoto(file, latest) }
            val restored = runBlocking { store.load(saved.id).photo }
            assertEquals(latest, restored)

            val exported = runBlocking { engine.export(file, latest, null, animate = false) }
            try {
                val exportedBitmap = BitmapFactory.decodeFile(exported.absolutePath)
                assertNotNull(exportedBitmap)
                assertEquals(after.getPixel(320, 336), exportedBitmap!!.getPixel(320, 336))
                exportedBitmap.recycle()
            } finally {
                exported.delete()
                val projectRoot = File(context.filesDir, "fast-edit-projects").canonicalFile
                val projectDirectory = File(projectRoot, saved.id).canonicalFile
                if (projectDirectory.parentFile == projectRoot) projectDirectory.deleteRecursively()
            }
            before.recycle()
            after.recycle()
        } finally {
            scenario.close()
            decoded.recycle()
            engine.releaseLayerCache()
            source.delete()
        }
    }

    private fun effective(mixer: PhotoColorMixer, hue: Float, parameter: PhotoMixerParameter): Float {
        val weights = photoColorMixerWeights(hue)
        val values = mixer.bands.map { band -> when (parameter) {
            PhotoMixerParameter.Hue -> band.hue
            PhotoMixerParameter.Saturation -> band.saturation
            PhotoMixerParameter.Luminance -> band.luminance
        } }
        return weights.indices.sumOf { (weights[it] * values[it]).toDouble() }.toFloat() / weights.sum()
    }
}
