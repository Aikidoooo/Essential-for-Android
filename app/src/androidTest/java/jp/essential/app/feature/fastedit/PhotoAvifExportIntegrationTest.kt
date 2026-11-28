package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.feature.files.FfmpegRunner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PhotoAvifExportIntegrationTest {
    @Test
    fun avifPreservesDimensionsAndCompositesTransparentBackgroundOnWhite() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (source, reference) = PhotoEditFixture.file(context)
        val mask = PhotoEditFixture.mask(reference.widthPixels, reference.heightPixels)
        val engine = PhotoEditEngine(context)
        val files = mutableListOf(source)
        try {
            val output = engine.export(
                reference, PhotoDocument(removeBackground = true), mask,
                options = PhotoExportOptions(format = PhotoExportFormat.Avif, longSide = 513),
            ).also(files::add)
            assertEquals("avif", output.extension)
            val decoded = File.createTempFile("photo-avif-decoded-", ".png", context.cacheDir).also(files::add)
            FfmpegRunner.execute(context, listOf("-i", output.absolutePath, "-frames:v", "1", "-y", decoded.absolutePath))
            val frame = requireNotNull(BitmapFactory.decodeFile(decoded.absolutePath))
            try {
                assertEquals(513, frame.width)
                assertEquals(337, frame.height)
                val background = frame.getPixel(10, 10)
                assertEquals(255, Color.alpha(background))
                assertTrue(minOf(Color.red(background), Color.green(background), Color.blue(background)) >= 245)
                assertTrue(Color.blue(frame.getPixel(256, 168)) < 200)
            } finally {
                frame.recycle()
            }
        } finally {
            mask.recycle()
            engine.releaseLayerCache()
            files.forEach { it.delete() }
        }
    }
}
