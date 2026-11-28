package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PhotoMaskOverlayIntegrationTest {
    @Test fun overlayModesRespectSoftCoverageColorOpacityAndDoNotMutateInputs() = runBlocking<Unit> {
        assertEquals(PhotoMaskOverlayMode.EditedPhoto, photoMaskOverlayPreviewMode(PhotoMaskOverlayMode.ColorOverlay, false))
        assertEquals(PhotoMaskOverlayMode.ColorOverlay, photoMaskOverlayPreviewMode(PhotoMaskOverlayMode.ColorOverlay, true))
        assertEquals(PhotoMaskOverlayMode.EditedPhoto, photoMaskOverlayPreviewMode(PhotoMaskOverlayMode.EditedPhoto, true))
        val source = Bitmap.createBitmap(4, 1, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, 0xFF204060.toInt())
            setPixel(1, 0, 0xFF80A0C0.toInt())
            setPixel(2, 0, 0xFFABCDEF.toInt())
            setPixel(3, 0, 0x00446688)
        }
        val coverage = Bitmap.createBitmap(4, 1, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, Color.BLACK)
            setPixel(1, 0, Color.rgb(128, 128, 128))
            setPixel(2, 0, Color.WHITE)
            setPixel(3, 0, Color.rgb(128, 128, 128))
        }
        val originalSource = source.copy(Bitmap.Config.ARGB_8888, false)
        val originalCoverage = coverage.copy(Bitmap.Config.ARGB_8888, false)
        val outputs = mutableListOf<Bitmap>()
        suspend fun render(mode: PhotoMaskOverlayMode, color: Int = Color.RED, opacity: Float = .5f) =
            renderPhotoMaskOverlay(source, coverage, mode, color, opacity).also { outputs += it }

        try {
            val color = render(PhotoMaskOverlayMode.ColorOverlay)
            assertEquals(source.getPixel(0, 0), color.getPixel(0, 0))
            assertEquals(0, Color.alpha(color.getPixel(3, 0)))
            assertEquals(213, Color.red(color.getPixel(2, 0)))
            assertEquals(103, Color.green(color.getPixel(2, 0)))
            assertEquals(120, Color.blue(color.getPixel(2, 0)))

            val colorOnMonochrome = render(PhotoMaskOverlayMode.ColorOverlayOnMonochrome)
            val unselected = colorOnMonochrome.getPixel(0, 0)
            assertEquals(Color.red(unselected), Color.green(unselected))
            assertEquals(Color.green(unselected), Color.blue(unselected))
            assertTrue(Color.red(colorOnMonochrome.getPixel(2, 0)) > Color.green(colorOnMonochrome.getPixel(2, 0)))

            val imageOnMonochrome = render(PhotoMaskOverlayMode.ImageOnMonochrome)
            assertEquals(source.getPixel(2, 0), imageOnMonochrome.getPixel(2, 0))
            val monochrome = imageOnMonochrome.getPixel(0, 0)
            assertEquals(Color.red(monochrome), Color.green(monochrome))
            assertEquals(Color.green(monochrome), Color.blue(monochrome))

            val imageOnBlack = render(PhotoMaskOverlayMode.ImageOnBlack)
            assertEquals(Color.BLACK, imageOnBlack.getPixel(0, 0))
            assertEquals(source.getPixel(2, 0), imageOnBlack.getPixel(2, 0))
            assertEquals(255, Color.alpha(imageOnBlack.getPixel(3, 0)))
            assertEquals(Color.BLACK, imageOnBlack.getPixel(3, 0))

            val imageOnWhite = render(PhotoMaskOverlayMode.ImageOnWhite)
            assertEquals(Color.WHITE, imageOnWhite.getPixel(0, 0))
            assertEquals(source.getPixel(2, 0), imageOnWhite.getPixel(2, 0))
            assertEquals(Color.WHITE, imageOnWhite.getPixel(3, 0))

            val whiteOnBlack = render(PhotoMaskOverlayMode.WhiteOnBlack)
            assertEquals(Color.BLACK, whiteOnBlack.getPixel(0, 0))
            assertTrue(Color.red(whiteOnBlack.getPixel(1, 0)) in 127..129)
            assertEquals(Color.WHITE, whiteOnBlack.getPixel(2, 0))

            val yellow = render(PhotoMaskOverlayMode.ColorOverlay, Color.YELLOW, 1f)
            assertEquals(Color.YELLOW, yellow.getPixel(2, 0))
            val translucentGreen = render(PhotoMaskOverlayMode.ColorOverlay, Color.argb(128, 0, 255, 0), 1f)
            assertEquals(85, Color.red(translucentGreen.getPixel(2, 0)))
            assertEquals(230, Color.green(translucentGreen.getPixel(2, 0)))
            assertEquals(119, Color.blue(translucentGreen.getPixel(2, 0)))
            assertTrue(source.sameAs(originalSource))
            assertTrue(coverage.sameAs(originalCoverage))
            outputs.forEach { assertEquals(source.width, it.width); assertEquals(source.height, it.height) }
        } finally {
            outputs.forEach { it.recycle() }
            source.recycle(); coverage.recycle(); originalSource.recycle(); originalCoverage.recycle()
        }
    }
}
