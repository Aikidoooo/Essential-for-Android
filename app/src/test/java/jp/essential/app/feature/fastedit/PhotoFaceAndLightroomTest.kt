package jp.essential.app.feature.fastedit

import org.junit.Assert.*
import org.junit.Test

class PhotoFaceAndLightroomTest {
    @Test
    fun faceLiquifyIdentityKeepsPixelsAndActiveParametersWarpOnlyFaceRegion() {
        val w = 80
        val h = 80
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if ((x + y) % 4 == 0) 0xFFCC8844.toInt() else 0xFF224466.toInt()
        }
        val entry = PhotoFaceLiquifyEntry(landmarks = PhotoFaceLandmarks.centered())
        assertSame(pixels, applyPhotoFaceLiquifyToPixels(pixels, w, h, listOf(entry)))

        val warped = applyPhotoFaceLiquifyToPixels(
            pixels,
            w,
            h,
            listOf(entry.copy(faceWidth = -0.8f, eyeSize = 0.8f, noseWidth = 0.6f, mouthWidth = -0.6f, smile = 0.8f, jawline = -0.7f)),
        )
        assertFalse(pixels.contentEquals(warped))
        // 顔領域から十分離れた四隅は変わらないこと
        assertEquals(pixels[0], warped[0])
        assertEquals(pixels[w * h - 1], warped[w * h - 1])
    }

    @Test
    fun xmpImportAndRawDefaultsWork() {
        val xmp = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description crs:Exposure2012="+0.75" crs:Contrast2012="20" crs:Highlights2012="-30" crs:Shadows2012="40" crs:Saturation="-100" crs:Clarity2012="15"/>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
        val preset = requireNotNull(PhotoPresetCodec.decodeXmp(xmp, "テストDNG"))
        assertEquals("テストDNG", preset.name)
        assertEquals(0.75f, preset.exposure, 0.001f)
        assertEquals(1.20f, preset.contrast, 0.001f)
        assertEquals(-0.30f, preset.highlights, 0.001f)
        assertEquals(0.40f, preset.shadows, 0.001f)
        assertEquals(0.0f, preset.saturation, 0.001f)
        assertEquals(0.15f, preset.clarity, 0.001f)

        val prefs = PhotoPreferences(rawDefaultMode = PhotoRawDefaultMode.Preset, rawDefaultPresetId = preset.id)
        val rawDoc = applyRawImportDefaults(PhotoDocument(), "IMG_0001.DNG", prefs, listOf(preset))
        assertEquals(0.75f, rawDoc.all.exposure, 0.001f)
        val jpgDoc = applyRawImportDefaults(PhotoDocument(), "IMG_0001.JPG", prefs, listOf(preset))
        assertEquals(0f, jpgDoc.all.exposure, 0.001f)
    }

    @Test
    fun xmpImportRequiresFiniteSupportedAdjustments() {
        assertNull(PhotoPresetCodec.decodeXmp("""<rdf:Description crs:Version="17" crs:Exposure2012="NaN" crs:Texture="Infinity"/>"""))

        val preset = requireNotNull(
            PhotoPresetCodec.decodeXmp(
                """<rdf:Description crs:Exposure2012='+0.5'><crs:Contrast2012>25</crs:Contrast2012></rdf:Description>""",
            ),
        )
        assertEquals(0.5f, preset.exposure, 0.001f)
        assertEquals(1.25f, preset.contrast, 0.001f)
    }

    @Test
    fun presetCompatibilityProfileHdrAndFilmBridge() {
        val rawPreset = PhotoPreset("RAW専用", exposure = 0.5f, contrast = 1.1f, saturation = 0f, requiresRaw = true)
        assertFalse(rawPreset.isFullyCompatible(isRaw = false, hdrEnabled = false))
        assertTrue(rawPreset.isFullyCompatible(isRaw = true, hdrEnabled = false))

        val pixels = intArrayOf(0xFFFF4020.toInt(), 0xFFEEEEEE.toInt())
        val monoProfile = requireNotNull(PhotoBuiltInProfiles.find("monochrome"))
        val monoPixels = pixels.copyOf()
        applyPhotoProfileToPixels(monoPixels, monoProfile, 1f)
        val r = (monoPixels[0] ushr 16) and 0xFF
        val g = (monoPixels[0] ushr 8) and 0xFF
        val b = monoPixels[0] and 0xFF
        assertTrue(kotlin.math.abs(r - g) <= 1 && kotlin.math.abs(g - b) <= 1)

        val hdrPixels = pixels.copyOf()
        applyPhotoHdrToneToPixels(hdrPixels, PhotoHdrSettings(enabled = true, headroom = 1f))
        assertTrue(((hdrPixels[1] ushr 16) and 0xFF) >= ((pixels[1] ushr 16) and 0xFF))
        assertTrue(buildPhotoHdrXmpMetadata(PhotoHdrSettings(enabled = true)).contains("hdrgm:Version"))

        val filmFromPreset = rawPreset.toFilmSettings(FastEditSettings())
        assertEquals(0f, filmFromPreset.saturation, 0.001f)
        val filmFromProfile = monoProfile.toFilmSettings(FastEditSettings(), 1f)
        assertEquals(0f, filmFromProfile.saturation, 0.001f)
    }

    @Test
    fun scopedPresetKeepsUnselectedValuesAcrossJsonAndXmp() {
        val source = PhotoPreset("露光調整", exposure = 1f, contrast = 1.4f, clarity = .25f)
        assertEquals(
            setOf(PhotoPresetField.Exposure, PhotoPresetField.Contrast, PhotoPresetField.Clarity),
            PhotoPresetFieldScope.Modified.fields(source),
        )
        val selected = source.copy(includedFields = setOf(PhotoPresetField.Exposure))
        val json = PhotoPresetCodec.decode(PhotoPresetCodec.encode(listOf(selected))).single()
        assertEquals(selected, json)
        val xmp = requireNotNull(PhotoPresetCodec.decodeXmp(PhotoPresetCodec.encodeXmp(selected)))
        val existing = PhotoAdjustments(contrast = 1.7f, temperature = .3f, effects = PhotoEffects(clarity = .6f))
        for (preset in listOf(json, xmp)) {
            assertEquals(setOf(PhotoPresetField.Exposure), preset.includedFields)
            assertEquals(existing.copy(exposure = 1f), preset.applyTo(existing))
            val videoSettings = FastEditSettings(contrast = 1.7f, saturation = .5f, filterPreset = FilmFilterPreset.Cool)
            assertEquals(videoSettings.copy(brightness = .18f), preset.toFilmSettings(videoSettings))
        }
        val legacy = PhotoPresetCodec.decode("""[{"name":"旧プリセット","exposure":1}]""").single()
        assertNull(legacy.includedFields)
        assertEquals(1f, legacy.applyTo(existing).contrast, .001f)
    }

    @Test
    fun presetAmountXmpAndDetailedLibrarySearch() {
        val basePreset = PhotoPreset("シネマ", exposure = 1.0f, contrast = 1.4f, saturation = 0.6f, group = "映画", hidden = false)
        val half = basePreset.applyTo(PhotoAdjustments(), amount = 0.5f)
        assertEquals(0.5f, half.exposure, 0.001f)
        assertEquals(1.2f, half.contrast, 0.001f)
        assertEquals(0.8f, half.saturation, 0.001f)

        val xmp = PhotoPresetCodec.encodeXmp(basePreset)
        val decoded = requireNotNull(PhotoPresetCodec.decodeXmp(xmp, "読込テスト"))
        assertEquals(1.0f, decoded.exposure, 0.01f)
        assertEquals(1.4f, decoded.contrast, 0.02f)

        val entries = listOf(
            PhotoLibrarySearchItem(EditorProjectEntry("1", "photo", "P1", 100L), rating = 5, reviewFlag = PhotoReviewFlag.Picked,
                metadata = PhotoMetadata(title = "富士", locationName = "山梨", keywords = listOf("山"))),
            PhotoLibrarySearchItem(EditorProjectEntry("2", "photo", "P2", 200L), rating = 2, reviewFlag = PhotoReviewFlag.Rejected,
                metadata = PhotoMetadata(title = "海", locationName = "湘南")),
        )
        val picked = PhotoLibrarySearch.filterDetailed(entries, query = "山梨", minimumRating = 4, flag = PhotoReviewFlag.Picked)
        assertEquals(listOf("1"), picked.map { it.entry.id })
    }
}
