package jp.essential.app.feature.fastedit

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class PhotoLightroomBatch2Test {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun locationCoordinatesParseFormatAndValidateBoundaries() {
        assertEquals(35.6812, requireNotNull(parsePhotoLatitude(" 35.6812° ")), 0.0001)
        assertEquals(-90.0, requireNotNull(parsePhotoLatitude("-90")), 0.0001)
        assertEquals(90.0, requireNotNull(parsePhotoLatitude("90")), 0.0001)
        assertNull(parsePhotoLatitude("90.001"))
        assertNull(parsePhotoLatitude("-90.001"))
        assertNull(parsePhotoLatitude("NaN"))
        assertNull(parsePhotoLatitude(" "))

        assertEquals(139.7671, requireNotNull(parsePhotoLongitude("139.7671")), 0.0001)
        assertEquals(-180.0, requireNotNull(parsePhotoLongitude("-180")), 0.0001)
        assertEquals(180.0, requireNotNull(parsePhotoLongitude("180")), 0.0001)
        assertNull(parsePhotoLongitude("180.1"))
        assertNull(parsePhotoLongitude("-180.1"))

        assertEquals("35.68120°, 139.76710°", formatPhotoCoordinates(35.6812, 139.7671))
        assertNull(formatPhotoCoordinates(null, 139.7671))
        assertNull(formatPhotoCoordinates(95.0, 139.7671))

        val valid = validatePhotoLocationInputs("  東京駅  ", "35.6812", "139.7671")
        assertTrue(valid.isValid)
        assertEquals("東京駅", valid.locationName)
        assertEquals(35.6812, requireNotNull(valid.latitude), 0.0001)
        assertEquals(139.7671, requireNotNull(valid.longitude), 0.0001)

        val invalid = validatePhotoLocationInputs("不正", "120.0", "abc")
        assertFalse(invalid.isValid)
        assertFalse(invalid.isLatitudeValid)
        assertFalse(invalid.isLongitudeValid)

        val cleared = validatePhotoLocationInputs("", "", "")
        assertTrue(cleared.isValid)
        assertNull(cleared.latitude)
        assertNull(cleared.longitude)
    }

    @Test
    fun watermarkPresetStoreSupportsTextGraphicSaveLoadAllDeleteAndClear() {
        val dir = tempFolder.newFolder("watermark")
        val store = PhotoWatermarkPresetStore(dir)

        val textWm = PhotoExportWatermark(
            text = "© Essential",
            placement = PhotoWatermarkPlacement.BottomRight,
            opacityPercent = 75,
        )
        store.save(textWm)
        assertEquals(textWm, store.load())

        val graphicSettings = PhotoGraphicWatermarkSettings(
            imageUri = "content://media/logo.png",
            assetName = "logo.png",
            placement = PhotoWatermarkPlacement.TopLeft,
            sizePercent = 22,
            opacityPercent = 90,
            marginPercent = 5,
        )
        assertTrue(graphicSettings.hasSource)
        store.saveGraphic(graphicSettings)
        assertEquals(graphicSettings, store.loadGraphic())

        val p1 = PhotoWatermarkPreset(
            id = "wm-1",
            name = "ロゴ右下",
            mode = PhotoWatermarkMode.Both,
            textWatermark = textWm,
            graphicWatermark = graphicSettings,
        )
        val p2 = PhotoWatermarkPreset(
            id = "wm-2",
            name = "透かし文字のみ",
            mode = PhotoWatermarkMode.Text,
            textWatermark = textWm.copy(text = "Sample"),
        )
        store.save(p1)
        val afterSecond = store.save(p2)
        assertEquals(listOf("wm-1", "wm-2"), afterSecond.map { it.id })
        assertEquals(afterSecond, store.loadAll())

        val afterDelete = store.delete("wm-1")
        assertEquals(listOf("wm-2"), afterDelete.map { it.id })

        store.clear()
        assertNull(store.load())
        assertNull(store.loadGraphic())
        assertTrue(store.loadAll().isEmpty())
    }

    @Test
    fun preferencesPersistNewFlagsAndJpegHdrGainMapXmpEmbedsAndReplacesCleanly() {
        val dir = tempFolder.newFolder("prefs")
        val prefStore = PhotoPreferencesStore(dir)
        val initial = PhotoPreferences()
        assertTrue(initial.snapToGuides)
        assertFalse(initial.stylusOnlyPainting)

        runBlocking {
            val saved = PhotoPreferences(
                autoSaveEdits = false,
                showGridOverlay = true,
                snapToGuides = false,
                stylusOnlyPainting = true,
                showHistogram = false,
                showClippingWarnings = true,
            )
            prefStore.save(saved)
            assertEquals(saved, prefStore.load())
        }

        // ダミーの最小 JPEG (SOI + APP0 + EXIF APP1 + SOS + EOI) を組み立てる
        val baseJpeg = buildSyntheticJpeg(withExif = true)
        val hdrXmp = buildPhotoHdrXmpMetadata(PhotoHdrSettings(enabled = true, headroom = 0.75f))
        val embedded = embedHdrGainMapXmpInJpeg(baseJpeg, hdrXmp)

        // SOI の直後が APP1 (FF E1) であること
        assertEquals(0xFF.toByte(), embedded[0])
        assertEquals(0xD8.toByte(), embedded[1])
        assertEquals(0xFF.toByte(), embedded[2])
        assertEquals(0xE1.toByte(), embedded[3])

        val extracted = requireNotNull(extractXmpFromJpeg(embedded))
        assertTrue(extracted.contains("http://ns.adobe.com/hdr-gain-map/1.0/"))
        assertTrue(extracted.contains("hdrgm:Version=\"1.0\""))
        assertTrue(extracted.contains("hdrgm:GainMapMax=\"2.50\""))

        // EXIF セグメントや EOI が失われていないこと
        assertTrue(String(embedded, StandardCharsets.ISO_8859_1).contains("Exif"))
        assertEquals(0xFF.toByte(), embedded[embedded.size - 2])
        assertEquals(0xD9.toByte(), embedded[embedded.size - 1])

        // 再埋め込み時は既存 XMP APP1 を重複させず置換すること
        val updatedXmp = buildPhotoHdrXmpMetadata(PhotoHdrSettings(enabled = true, headroom = 0.25f))
        val reEmbedded = embedHdrGainMapXmpInJpeg(embedded, updatedXmp)
        val reExtracted = requireNotNull(extractXmpFromJpeg(reEmbedded))
        assertTrue(reExtracted.contains("hdrgm:GainMapMax=\"1.50\""))
        assertFalse(reExtracted.contains("GainMapMax=\"2.50\""))

        // PhotoMetadataXmp と組み合わせて XMP パケット抽出が往復できること
        val meta = PhotoMetadata(title = "夕焼け", caption = "HDR検証", copyright = "© Essential", keywords = listOf("空", "HDR"))
        val metaJpeg = embedHdrGainMapXmpInJpeg(baseJpeg, PhotoMetadataXmp.packet(meta))
        val parsedMeta = PhotoMetadataXmp.parse(extractXmpFromJpeg(metaJpeg))
        assertEquals(meta, parsedMeta)

        // 非JPEG入力は安全に元バイト列を返すこと
        val nonJpeg = byteArrayOf(1, 2, 3, 4)
        assertTrue(nonJpeg.contentEquals(embedHdrGainMapXmpInJpeg(nonJpeg, hdrXmp)))
    }

    @Test
    fun presetStoreOrganizationAndBuiltInPresetsWork() {
        assertTrue(PhotoBuiltInPresets.all.size >= 10)
        assertTrue(PhotoBuiltInPresets.groups.containsAll(listOf("ポートレート", "風景", "シネマ", "モノクロ", "ビンテージ", "HDR")))

        val portrait = requireNotNull(PhotoBuiltInPresets.find("builtin_portrait_soft"))
        val adjusted = portrait.applyTo(PhotoAdjustments())
        assertEquals(portrait.exposure, adjusted.exposure, 0.001f)
        assertEquals(portrait.clarity, adjusted.effects.clarity, 0.001f)

        val nonHdrList = PhotoBuiltInPresets.compatible(isRaw = false, hdrEnabled = false, includePartial = false)
        assertFalse(nonHdrList.any { it.requiresHdr })
        val hdrList = PhotoBuiltInPresets.compatible(isRaw = false, hdrEnabled = true, includePartial = false)
        assertTrue(hdrList.any { it.id == "builtin_hdr_vivid" })

        val dir = tempFolder.newFolder("presets")
        val store = PhotoPresetStore(dir)
        runBlocking {
            val saved = store.save(PhotoPreset(id = "u1", name = "初期名", exposure = 0.5f))
            assertEquals(1, saved.size)

            val renamed = store.rename("u1", "新しい名前")
            assertEquals("新しい名前", renamed.first().name)

            val grouped = store.setGroup("u1", "カスタム")
            assertEquals("カスタム", grouped.first().group)

            val toggled1 = store.toggleHidden("u1")
            assertTrue(toggled1.first().hidden)

            val toggled2 = store.toggleHidden("u1")
            assertFalse(toggled2.first().hidden)

            store.setHidden("u1", true)
            val unhidden = store.unhideAll()
            assertFalse(unhidden.first().hidden)
        }
    }

    private fun buildSyntheticJpeg(withExif: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        // SOI
        out.write(0xFF); out.write(0xD8)
        // APP0 (JFIF)
        val app0 = byteArrayOf('J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0, 1, 1, 0, 0, 1, 0, 1, 0, 0)
        out.write(0xFF); out.write(0xE0)
        val app0Len = 2 + app0.size
        out.write(app0Len ushr 8); out.write(app0Len and 0xFF)
        out.write(app0)
        if (withExif) {
            val exif = "Exif\u0000\u0000MM\u0000*".toByteArray(StandardCharsets.ISO_8859_1)
            out.write(0xFF); out.write(0xE1)
            val exifLen = 2 + exif.size
            out.write(exifLen ushr 8); out.write(exifLen and 0xFF)
            out.write(exif)
        }
        // SOS + dummy scan + EOI
        out.write(0xFF); out.write(0xDA)
        out.write(0x00); out.write(0x04)
        out.write(0x01); out.write(0x00)
        out.write(0x11); out.write(0x22)
        out.write(0xFF); out.write(0xD9)
        return out.toByteArray()
    }
}
