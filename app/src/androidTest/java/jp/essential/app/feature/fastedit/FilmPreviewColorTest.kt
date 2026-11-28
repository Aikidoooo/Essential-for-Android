package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import org.junit.Assert.*
import org.junit.Test

class FilmPreviewColorTest {
    @Test fun identityGrayBrightnessAndAlpha() {
        val input = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val output = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            input.eraseColor(Color.rgb(160, 100, 60))
            fun draw(brightness: Float, saturation: Float): Int {
                output.eraseColor(Color.TRANSPARENT)
                Canvas(output).drawBitmap(input, 0f, 0f, Paint().apply {
                    colorFilter = ColorMatrixColorFilter(ColorMatrix(filmPreviewColorMatrix(brightness, saturation)))
                })
                return output.getPixel(0, 0)
            }
            assertEquals(input.getPixel(0, 0), draw(0f, 1f))
            val gray = draw(0f, 0f)
            assertEquals(113f, Color.red(gray).toFloat(), 1f)
            assertEquals(Color.red(gray), Color.green(gray))
            assertEquals(Color.red(gray), Color.blue(gray))
            val bright = draw(.1f, 1f)
            assertEquals(190f, Color.red(bright).toFloat(), 1f)
            assertEquals(130f, Color.green(bright).toFloat(), 1f)
            assertEquals(90f, Color.blue(bright).toFloat(), 1f)
            assertEquals(255, Color.alpha(bright))
        } finally { input.recycle(); output.recycle() }
    }
}
