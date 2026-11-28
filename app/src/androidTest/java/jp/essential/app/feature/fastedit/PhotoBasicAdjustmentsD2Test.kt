package jp.essential.app.feature.fastedit

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlinx.coroutines.runBlocking

/** 基本補正の実画素をemulatorで確認し、Photoshop台帳のD1行をD2へ引き上げる。 */
class PhotoBasicAdjustmentsD2Test {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun basicGlobalAdjustmentsChangeRenderedPixels() = runBlocking<Unit> {
        val (sourceFile, reference) = PhotoEditFixture.file(context)
        val engine = PhotoEditEngine(context)
        var source: android.graphics.Bitmap? = null
        val outputs = mutableListOf<android.graphics.Bitmap>()
        try {
            val loaded = engine.load(reference)
            source = loaded
            val base = engine.render(loaded, PhotoDocument()).also { outputs += it }
            val cases = listOf(
                "hue-saturation" to PhotoAdjustments(saturation = 0f),
                "black-and-white" to PhotoAdjustments(filter = PhotoFilter.Mono),
                "brightness-contrast" to PhotoAdjustments(brightness = .3f, contrast = 1.5f),
                "color-balance" to PhotoAdjustments(temperature = .5f),
                "exposure" to PhotoAdjustments(exposure = .5f),
                "vibrance" to PhotoAdjustments(vibrance = .8f)
            )
            for ((name, adjustments) in cases) {
                val output = engine.render(loaded, PhotoDocument(all = adjustments)).also { outputs += it }
                assertFalse("$name did not change pixels", base.sameAs(output))
            }
        } finally {
            engine.releaseLayerCache()
            source?.recycle()
            outputs.forEach { if (!it.isRecycled) it.recycle() }
            sourceFile.delete()
        }
    }
}
