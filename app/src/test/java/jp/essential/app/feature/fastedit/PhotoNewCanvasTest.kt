package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PhotoNewCanvasTest {
    @Test
    fun sizeIsClampedBetween16And4096() {
        assertEquals(16, clampPhotoCanvasSize(0))
        assertEquals(16, clampPhotoCanvasSize(-100))
        assertEquals(16, clampPhotoCanvasSize(16))
        assertEquals(1080, clampPhotoCanvasSize(1080))
        assertEquals(4096, clampPhotoCanvasSize(4096))
        assertEquals(4096, clampPhotoCanvasSize(9999))

        val spec = PhotoNewCanvasSpec(rawWidth = 4, rawHeight = 8000)
        assertEquals(16, spec.width)
        assertEquals(4096, spec.height)
    }

    @Test
    fun presetsCoverRequiredCategoriesAndDimensions() {
        val all = PhotoCanvasPresets.all
        assertTrue(all.any { it.category == PhotoCanvasCategory.Sns && it.width == 1080 && it.height == 1080 })
        assertTrue(all.any { it.category == PhotoCanvasCategory.Sns && it.width == 1080 && it.height == 1920 })
        assertTrue(all.any { it.category == PhotoCanvasCategory.Sns && it.width == 1280 && it.height == 720 })
        assertTrue(all.any { it.category == PhotoCanvasCategory.Print && it.width == 2480 && it.height == 3508 && it.dpi == 300 })
        assertTrue(all.any { it.category == PhotoCanvasCategory.Print && it.width == 1181 && it.height == 1748 })
        assertTrue(all.any { it.category == PhotoCanvasCategory.Device && it.width == 3840 && it.height == 2160 })
    }

    @Test
    fun createsCanvasPixelsAndValidPngFileForAllBackgrounds() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "photo-new-canvas-test-${System.nanoTime()}")
        try {
            val cases = listOf(
                PhotoCanvasBackground.Transparent to 0x00000000,
                PhotoCanvasBackground.White to 0xFFFFFFFF.toInt(),
                PhotoCanvasBackground.Black to 0xFF000000.toInt(),
                PhotoCanvasBackground.CustomColor(0xCC123456.toInt()) to 0xCC123456.toInt(),
            )
            for ((idx, pair) in cases.withIndex()) {
                val (bg, expectedArgb) = pair
                val pixels = createPhotoCanvasPixels(width = 8, height = 5000, background = bg)
                // 8 -> 16, 5000 -> 4096 にクランプされる
                assertEquals(16 * 4096, pixels.size)
                assertEquals(expectedArgb, pixels[0])
                assertEquals(expectedArgb, pixels.last())

                val file = createPhotoCanvasPngFile(
                    directory = tempDir,
                    width = 32,
                    height = 24,
                    background = bg,
                    fileName = "canvas-$idx.png",
                )
                assertTrue(file.isFile)
                val png = file.readBytes()
                // PNG シグネチャ
                assertArrayEquals(
                    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
                    png.copyOfRange(0, 8),
                )
                // IHDR 検証
                val buf = ByteBuffer.wrap(png).order(ByteOrder.BIG_ENDIAN)
                assertEquals(13, buf.getInt(8))
                assertEquals("IHDR", String(png, 12, 4, Charsets.US_ASCII))
                assertEquals(32, buf.getInt(16))
                assertEquals(24, buf.getInt(20))
                assertEquals(8, png[24].toInt() and 0xFF)
                assertEquals(6, png[25].toInt() and 0xFF)
                val ascii = String(png, Charsets.ISO_8859_1)
                assertTrue(ascii.contains("IDAT"))
                assertTrue(ascii.contains("IEND"))
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
