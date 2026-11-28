package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PhotoPsdCodecTest {
    @Test
    fun packBitsRoundTripHandlesRunsLiteralsAndMixedRows() {
        val patterns = listOf(
            ByteArray(64) { 0x7F.toByte() },
            ByteArray(64) { i -> i.toByte() },
            ByteArray(100) { i -> if (i in 10..35) 0x2A else (i * 3).toByte() },
            ByteArray(1) { 0x11 },
            ByteArray(0),
        )
        for (src in patterns) {
            val encoded = packBitsEncodeRow(src, 0, src.size)
            val decoded = ByteArray(src.size)
            packBitsDecodeRow(encoded, decoded, 0, src.size)
            assertArrayEquals(src, decoded)
        }
    }

    @Test
    fun encodeAndInspectMultiLayerPsdRawAndRleMatchBitForBit() {
        val w = 16
        val h = 12
        val bottomPixels = IntArray(w * h) { 0xFF204060.toInt() }
        val topW = 8
        val topH = 6
        val topPixels = IntArray(topW * topH) { idx ->
            val x = idx % topW
            val y = idx / topW
            (0xCC shl 24) or ((x * 30) shl 16) or ((y * 40) shl 8) or 0x99
        }
        val hiddenPixels = IntArray(4 * 4) { 0xFFFF0000.toInt() }

        val layers = listOf(
            PhotoPsdLayer(
                name = "背景",
                top = 0,
                left = 0,
                bottom = h,
                right = w,
                opacity = 255,
                blendMode = PhotoBlendMode.Normal,
                visible = true,
                pixels = bottomPixels,
            ),
            PhotoPsdLayer(
                name = "乗算オーバーレイ",
                top = 3,
                left = 4,
                bottom = 3 + topH,
                right = 4 + topW,
                opacity = 180,
                blendMode = PhotoBlendMode.Multiply,
                visible = true,
                pixels = topPixels,
            ),
            PhotoPsdLayer(
                name = "非表示レイヤー",
                top = 1,
                left = 1,
                bottom = 5,
                right = 5,
                opacity = 128,
                blendMode = PhotoBlendMode.Screen,
                visible = false,
                pixels = hiddenPixels,
            ),
        )
        val merged = compositePhotoPsdMergedPixels(w, h, layers)

        for (compression in listOf(PhotoPsdCompression.Raw, PhotoPsdCompression.RlePackBits)) {
            val bytes = encodePhotoPsd(
                width = w,
                height = h,
                mergedPixels = merged,
                layers = layers,
                compression = compression,
                includeAlpha = true,
            )

            // Big-Endian ヘッダ検証
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            assertEquals('8'.code.toByte(), buf.get(0))
            assertEquals('B'.code.toByte(), buf.get(1))
            assertEquals('P'.code.toByte(), buf.get(2))
            assertEquals('S'.code.toByte(), buf.get(3))
            assertEquals(1, buf.getShort(4).toInt())
            assertEquals(4, buf.getShort(12).toInt())
            assertEquals(h, buf.getInt(14))
            assertEquals(w, buf.getInt(18))
            assertEquals(8, buf.getShort(22).toInt())
            assertEquals(3, buf.getShort(24).toInt())

            val inspected = inspectPhotoPsd(bytes)
            assertEquals("8BPS", inspected.header.signature)
            assertEquals(1, inspected.header.version)
            assertEquals(4, inspected.header.channels)
            assertEquals(w, inspected.header.width)
            assertEquals(h, inspected.header.height)
            assertEquals(8, inspected.header.depth)
            assertEquals(3, inspected.header.colorMode)
            assertEquals(3, inspected.layerCount)
            assertEquals(compression.code, inspected.mergedCompression)
            assertArrayEquals(merged, inspected.mergedPixels)

            val l0 = inspected.layers[0]
            assertEquals("背景", l0.name)
            assertEquals("norm", l0.blendKey)
            assertTrue(l0.visible)
            assertEquals(255, l0.opacity)
            assertArrayEquals(bottomPixels, l0.pixels)

            val l1 = inspected.layers[1]
            assertEquals("乗算オーバーレイ", l1.name)
            assertEquals("mul ", l1.blendKey)
            assertTrue(l1.visible)
            assertEquals(180, l1.opacity)
            assertEquals(3, l1.top)
            assertEquals(4, l1.left)
            assertEquals(3 + topH, l1.bottom)
            assertEquals(4 + topW, l1.right)
            assertArrayEquals(topPixels, l1.pixels)

            val l2 = inspected.layers[2]
            assertEquals("非表示レイヤー", l2.name)
            assertEquals("scrn", l2.blendKey)
            assertFalse(l2.visible)
            assertEquals(128, l2.opacity)
            assertArrayEquals(hiddenPixels, l2.pixels)
        }
    }

    @Test
    fun encodeRgb3ChannelWithoutLayersAndVerifyBlendKeyMapping() {
        val w = 8
        val h = 8
        val merged = IntArray(w * h) { 0xFF112233.toInt() }
        val bytes = encodePhotoPsd(
            width = w,
            height = h,
            mergedPixels = merged,
            layers = emptyList(),
            compression = PhotoPsdCompression.RlePackBits,
            includeAlpha = false,
        )
        val inspected = inspectPhotoPsd(bytes)
        assertEquals(3, inspected.header.channels)
        assertEquals(0, inspected.layerCount)
        assertTrue(inspected.layers.isEmpty())
        assertArrayEquals(merged, inspected.mergedPixels)

        for (mode in PhotoBlendMode.entries) {
            val key = photoBlendModeToPsdKey(mode)
            assertEquals(4, key.length)
            assertEquals(mode, psdKeyToPhotoBlendMode(key))
        }
    }

    @Test
    fun exportOptionsSupportPsdMetadataAndCustomFileName() {
        assertEquals("psd", PhotoExportFormat.Psd.extension)
        assertEquals("image/vnd.adobe.photoshop", PhotoExportFormat.Psd.mimeType)
        assertEquals("PSD", PhotoExportFormat.Psd.label)

        val opts = PhotoExportOptions(
            format = PhotoExportFormat.Psd,
            customFileName = "作品:2026/最終.psd",
            metadataExport = PhotoMetadataExport.CopyrightOnly,
        )
        assertEquals(PhotoMetadataExport.CopyrightOnly, opts.metadataExport)
        assertEquals("作品_2026_最終.psd", opts.resolvedFileName("PhotoEdit"))
        assertEquals("PhotoEdit.psd", opts.copy(customFileName = "   ").resolvedFileName("PhotoEdit"))
    }
}
