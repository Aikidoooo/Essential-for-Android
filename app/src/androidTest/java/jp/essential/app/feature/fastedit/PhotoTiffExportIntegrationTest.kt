package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.feature.files.FfmpegRunner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PhotoTiffExportIntegrationTest {
    @Test
    fun tiffKeepsRenderedPixelsAndTransparencyAfterResize() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (source, reference) = PhotoEditFixture.file(context)
        val mask = PhotoEditFixture.mask(640, 420)
        val engine = PhotoEditEngine(context)
        val files = mutableListOf(source)
        try {
            val document = PhotoDocument(removeBackground = true)
            val options = PhotoExportOptions(longSide = 512)
            val png = engine.export(reference, document, mask, options = options).also(files::add)
            val decoded = File.createTempFile("photo-tiff-decoded-", ".png", context.cacheDir).also(files::add)
            val expected = requireNotNull(BitmapFactory.decodeFile(png.absolutePath))
            try {
                for (compression in PhotoTiffCompression.entries) {
                    val tiffOptions = options.copy(format = PhotoExportFormat.Tiff, tiffCompression = compression)
                    val tiff = engine.export(reference, document, mask, options = tiffOptions).also(files::add)
                    assertEquals("tif", tiff.extension)
                    assertEquals(4, tiffShortTag(tiff, 277))
                    val compressionTag = when (compression) {
                        PhotoTiffCompression.PackBits -> 32773
                        PhotoTiffCompression.Lzw -> 5
                        PhotoTiffCompression.Deflate -> 32946
                        PhotoTiffCompression.Uncompressed -> 1
                    }
                    assertEquals(compressionTag, tiffShortTag(tiff, 259))
                    FfmpegRunner.execute(context, listOf("-i", tiff.absolutePath, "-frames:v", "1", "-y", decoded.absolutePath))
                    val actual = requireNotNull(BitmapFactory.decodeFile(decoded.absolutePath))
                    try {
                        assertEquals(512, actual.width)
                        assertEquals(336, actual.height)
                        assertEquals(0, actual.getPixel(10, 10) ushr 24)
                        assertTrue(compression.label, expected.sameAs(actual))
                    } finally {
                        actual.recycle()
                    }
                    val imported = engine.load(reference.copy(uri = Uri.fromFile(tiff), name = tiff.name, mimeType = "image/tiff"))
                    try { assertTrue("PhotoでTIFFを再読込: ${compression.label}", expected.sameAs(imported)) }
                    finally { imported.recycle() }
                    if (compression == PhotoTiffCompression.Lzw) {
                        val tiffReference = reference.copy(uri = Uri.fromFile(tiff), name = tiff.name, mimeType = "image/tiff",
                            sizeBytes = tiff.length(), widthPixels = 512, heightPixels = 336)
                        val originalBytes = tiff.readBytes()
                        val store = EditorProjectStore(context)
                        val entry = store.savePhoto(tiffReference, PhotoDocument())
                        try {
                            val restored = store.load(entry.id)
                            assertEquals("image/tiff", restored.file.mimeType)
                            val projectBytes = requireNotNull(context.contentResolver.openInputStream(restored.file.uri)).use { it.readBytes() }
                            assertArrayEquals(originalBytes, projectBytes)
                            val bitmap = engine.load(restored.file)
                            try { assertTrue("プロジェクトのTIFFを再読込", expected.sameAs(bitmap)) }
                            finally { bitmap.recycle() }
                            val preview = engine.load(restored.file, edge = 256)
                            try { assertEquals(256, preview.width); assertEquals(168, preview.height) }
                            finally { preview.recycle() }
                        } finally {
                            File(context.filesDir, "fast-edit-projects/${entry.id}").deleteRecursively()
                        }
                    }
                }
                val opaqueOptions = options.copy(format = PhotoExportFormat.Tiff, tiffPreserveTransparency = false)
                val opaque = engine.export(reference, document, mask, options = opaqueOptions).also(files::add)
                assertEquals(3, tiffShortTag(opaque, 277))
                FfmpegRunner.execute(context, listOf("-i", opaque.absolutePath, "-frames:v", "1", "-y", decoded.absolutePath))
                val flattened = requireNotNull(BitmapFactory.decodeFile(decoded.absolutePath))
                try {
                    assertEquals(Color.WHITE, flattened.getPixel(10, 10))
                    assertEquals(expected.getPixel(256, 168), flattened.getPixel(256, 168))
                } finally {
                    flattened.recycle()
                }
            } finally {
                expected.recycle()
            }
        } finally {
            mask.recycle()
            engine.releaseLayerCache()
            files.forEach { it.delete() }
        }
    }

    private fun tiffShortTag(file: File, tag: Int): Int {
        val data = ByteBuffer.wrap(file.readBytes())
        val marker = data.short.toInt() and 0xffff
        data.order(when (marker) {
            0x4949 -> ByteOrder.LITTLE_ENDIAN
            0x4d4d -> ByteOrder.BIG_ENDIAN
            else -> error("TIFFのバイト順を読み取れません")
        })
        assertEquals(42, data.short.toInt())
        data.position(data.int)
        val count = data.short.toInt() and 0xffff
        repeat(count) {
            val entry = data.position()
            if ((data.short.toInt() and 0xffff) == tag) {
                assertEquals(3, data.short.toInt())
                assertEquals(1, data.int)
                return data.short.toInt() and 0xffff
            }
            data.position(entry + 12)
        }
        error("TIFFにタグ $tag がありません")
    }
}
