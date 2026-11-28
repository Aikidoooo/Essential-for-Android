package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class PhotoFaceAndLightroomIntegrationTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun faceLiquifyDetectedFacesCanBeAdjustedIndependently() = runBlocking<Unit> {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val portrait = assets.open("photo-face-astronaut.jpg").use { BitmapFactory.decodeStream(it) }
        val source = Bitmap.createBitmap(portrait.width * 2, portrait.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        canvas.drawBitmap(portrait, 0f, 0f, null)
        canvas.drawBitmap(portrait, portrait.width.toFloat(), 0f, null)
        val edited = source.copy(Bitmap.Config.ARGB_8888, true)
        val scenario = ActivityScenario.launch<MainActivity>(android.content.Intent(context, MainActivity::class.java))
        var entries = emptyList<PhotoFaceLiquifyEntry>()
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        PhotoFaceLiquifySheet(source, emptyList(), { entries = it }, {}, {})
                    }
                }
            }
            compose.waitUntil(15_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasTestTag("photo-face-chip-顔 2"))
                    .fetchSemanticsNodes().size == 1
            }
            compose.onNodeWithTag("photo-face-chip-顔 2").performClick()
            compose.onNodeWithTag("photo-face-eye").performSemanticsAction(SemanticsActions.SetProgress) { it(0.8f) }
            val adjusted = compose.runOnIdle { entries.single { !it.isIdentity } }
            applyPhotoFaceLiquify(edited, listOf(adjusted))
            val untouchedX = if (adjusted.landmarks.faceCenterX < 0.5f) portrait.width else 0
            val untouched = IntArray(portrait.width * portrait.height)
            val expected = IntArray(untouched.size)
            edited.getPixels(untouched, 0, portrait.width, untouchedX, 0, portrait.width, portrait.height)
            source.getPixels(expected, 0, portrait.width, untouchedX, 0, portrait.width, portrait.height)
            assertArrayEquals(expected, untouched)
            assertFalse(source.sameAs(edited))
        } finally {
            scenario.close()
            portrait.recycle()
            source.recycle()
            edited.recycle()
        }
    }

    @Test
    fun faceLiquifyDetectsPortraitAndChangesPixels() = runBlocking<Unit> {
        // NASAのEileen Collins写真。資料元はscikit-imageのastronautデータ。
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val source = assets.open("photo-face-astronaut.jpg").use { BitmapFactory.decodeStream(it) }
        val edited = source.copy(Bitmap.Config.ARGB_8888, true)
        try {
            val face = detectPhotoFaces(source).single()
            assertTrue(face.faceCenterX in 0.33f..0.52f)
            assertTrue(face.faceCenterY in 0.12f..0.35f)
            assertTrue(face.noseY > (face.leftEyeY + face.rightEyeY) / 2)
            applyPhotoFaceLiquify(edited, listOf(PhotoFaceLiquifyEntry(landmarks = face, eyeSize = 0.8f)))
            assertFalse(source.sameAs(edited))
            assertEquals(source.getPixel(0, 0), edited.getPixel(0, 0))
        } finally {
            edited.recycle()
            source.recycle()
        }
    }

    @Test
    fun faceLiquifyProfileHdrAndLocationRoundTripAndRender() = runBlocking<Unit> {
        val (sourceFile, ref) = PhotoEditFixture.file(context)
        var saved: EditorProjectEntry? = null
        try {
            val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply {
                Canvas(this).apply {
                    drawColor(Color.rgb(60, 100, 180))
                    drawCircle(60f, 55f, 24f, Paint().apply { color = Color.rgb(240, 190, 170) })
                }
            }
            val face = PhotoFaceLiquifyEntry(landmarks = PhotoFaceLandmarks.centered(), eyeSize = 0.8f, smile = 0.7f)
            val doc = PhotoDocument(
                faceLiquify = listOf(face),
                profileId = "monochrome",
                profileIntensity = 1f,
                hdr = PhotoHdrSettings(enabled = true, headroom = 0.8f),
                metadata = PhotoMetadata(title = "駅", latitude = 35.6812, longitude = 139.7671, locationName = "東京"),
            )
            val store = EditorProjectStore(context)
            saved = store.savePhoto(ref, doc)
            val loaded = requireNotNull(store.load(saved.id).photo)
            assertEquals(doc.faceLiquify, loaded.faceLiquify)
            assertEquals("monochrome", loaded.profileId)
            assertTrue(loaded.hdr.enabled)
            assertEquals(35.6812, requireNotNull(loaded.metadata?.latitude), 0.0001)
            assertEquals("東京", loaded.metadata?.locationName)

            val engine = PhotoEditEngine(context)
            val rendered = engine.render(bitmap, loaded)
            try {
                // モノクロプロファイル適用でR/G/Bが揃うこと
                val px = rendered.getPixel(10, 10)
                assertTrue(kotlin.math.abs(Color.red(px) - Color.green(px)) <= 2)
            } finally {
                rendered.recycle()
                bitmap.recycle()
            }
        } finally {
            sourceFile.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test
    fun faceLiquifySheetManualFallbackAndSlidersApply() {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        var current = emptyList<PhotoFaceLiquifyEntry>()
        var applied = false
        val scenario = ActivityScenario.launch<MainActivity>(android.content.Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        PhotoFaceLiquifySheet(
                            source = bitmap,
                            initial = emptyList(),
                            onChange = { current = it },
                            onCancel = {},
                            onApply = { applied = true },
                            detector = { emptyList() },
                        )
                    }
                }
            }
            compose.onNodeWithTag("photo-face-manual-add").assertIsDisplayed().performClick()
            compose.onNodeWithTag("photo-face-eye").performSemanticsAction(SemanticsActions.SetProgress) { it(0.6f) }
            compose.onNodeWithTag("photo-face-apply").performClick()
            compose.runOnIdle {
                assertTrue(applied)
                assertEquals(1, current.size)
                assertEquals(0.6f, current.single().eyeSize, 0.05f)
            }
        } finally {
            scenario.close()
            bitmap.recycle()
        }
    }

    @Test
    fun preferencesProfilesQuickActionsAndDirectoryScanPersist() = runBlocking<Unit> {
        val prefsStore = PhotoPreferencesStore(context)
        val profileStore = PhotoProfileStore(context)
        val dir = File(context.cacheDir, "lr-scan-${System.nanoTime()}").apply { mkdirs() }
        val imgFile = File(dir, "sample.dng").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val txtFile = File(dir, "ignore.txt").apply { writeText("nope") }
        try {
            val prefs = PhotoPreferences(
                autoSaveEdits = false,
                hidePartiallyCompatiblePresets = true,
                autoAddPhotos = true,
                rawDefaultMode = PhotoRawDefaultMode.CameraSettings,
            )
            prefsStore.save(prefs)
            assertEquals(prefs, prefsStore.load())

            val state = PhotoProfileStore.State(favoriteIds = setOf("vivid"), hiddenIds = setOf("flat"))
            profileStore.saveState(state)
            assertEquals(state, profileStore.loadState())

            val scanned = scanImportablePhotos(dir)
            assertEquals(listOf(imgFile.name), scanned.map { it.name })

            val darkBitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 45, 50)) }
            try {
                val enhanced = computeSceneEnhancement(darkBitmap)
                assertTrue(enhanced.exposure > 0f)
                val peopleDoc = applyPeopleQuickRetouch(PhotoDocument(), listOf(PhotoFaceLandmarks.centered()))
                assertEquals(1, peopleDoc.faceLiquify.size)
                assertTrue(peopleDoc.all.effects.texture < 0f)
            } finally {
                darkBitmap.recycle()
            }
        } finally {
            imgFile.delete()
            txtFile.delete()
            dir.deleteRecursively()
        }
    }

    @Test
    fun presetAmountXmpDngRawDefaultsAndCompatibilityD2() = runBlocking<Unit> {
        val store = PhotoPresetStore(context)
        val xmpPreset = PhotoPreset("D2-XMPテスト", exposure = 0.8f, contrast = 1.3f, saturation = 0.7f, requiresRaw = true, group = "テスト")
        try {
            val xmpText = PhotoPresetCodec.encodeXmp(xmpPreset)
            val saved = store.importXmp(xmpText, xmpPreset.name)
            val loaded = saved.first { it.name == xmpPreset.name }
            assertEquals(0.8f, loaded.exposure, 0.02f)

            store.rename(loaded.id, "D2-リネーム")
            store.setGroup(loaded.id, "ポートレート")
            store.setHidden(loaded.id, true)
            val updated = store.load().first { it.id == loaded.id }
            assertEquals("D2-リネーム", updated.name)
            assertEquals("ポートレート", updated.group)
            assertTrue(updated.hidden)

            val half = updated.applyTo(PhotoAdjustments(), amount = 0.5f)
            assertEquals(0.4f, half.exposure, 0.02f)

            val prefs = PhotoPreferences(rawDefaultMode = PhotoRawDefaultMode.Preset, rawDefaultPresetId = updated.id)
            val dngDoc = applyRawImportDefaults(PhotoDocument(), "TEST.DNG", prefs, listOf(updated))
            assertEquals(0.8f, dngDoc.all.exposure, 0.02f)
            assertFalse(xmpPreset.isFullyCompatible(isRaw = false, hdrEnabled = false))
            assertTrue(xmpPreset.isFullyCompatible(isRaw = true, hdrEnabled = false))
        } finally {
            store.deleteByName("D2-XMPテスト")
            store.deleteByName("D2-リネーム")
        }
    }

    private fun embedPresetPacket(dng: ByteArray, packet: ByteArray): ByteArray {
        val original = ByteBuffer.wrap(dng).order(ByteOrder.LITTLE_ENDIAN)
        val oldIfd = original.getInt(4)
        val oldCount = original.getShort(oldIfd).toInt()
        // 既存画像のオフセットを保ったまま、タグ700を含むIFDを末尾に追加する。
        val newIfd = dng.size
        val packetOffset = newIfd + 2 + (oldCount + 1) * 12 + 4
        val tagged = ByteBuffer.allocate(packetOffset + packet.size).order(ByteOrder.LITTLE_ENDIAN)
        tagged.put(dng)
        tagged.putInt(4, newIfd)
        tagged.putShort((oldCount + 1).toShort())
        for (index in 0 until oldCount) {
            val entryOffset = oldIfd + 2 + index * 12
            if ((original.getShort(entryOffset).toInt() and 0xffff) == 50706) {
                tagged.putShort(700).putShort(1).putInt(packet.size).putInt(packetOffset)
            }
            tagged.put(dng, entryOffset, 12)
        }
        tagged.putInt(0).put(packet)
        return tagged.array()
    }

    @Test
    fun openedDngCanSaveEmbeddedAdjustmentsAsNamedPreset() = runBlocking<Unit> {
        val dng = encodeLinearRgbTo32BitDng(floatArrayOf(0.15f, 0.2f, 0.25f), width = 1, height = 1)
        val packet = PhotoPresetCodec.encodeXmp(PhotoPreset("元の調整", exposure = 1f)).toByteArray(Charsets.UTF_8)
        val input = File.createTempFile("photo-preset-source-", ".dng", context.cacheDir).apply {
            writeBytes(embedPresetPacket(dng, packet))
        }
        val file = ReferencedFile(Uri.fromFile(input), input.name, "image/x-adobe-dng", ReferencedMediaType.Image, input.length())
        val presetName = "埋め込み調整 ${System.nanoTime()}"
        val store = PhotoPresetStore(context)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        PhotoEditWorkspace(file, {}, {}, workspaceMode = PhotoWorkspaceMode.Lightroom)
                    }
                }
            }
            compose.onNodeWithContentDescription("その他").performClick()
            compose.onNodeWithTag("photo-preset-open").performClick()
            compose.waitUntil(8_000) {
                compose.onAllNodesWithTag("photo-preset-source-dng").fetchSemanticsNodes()
                    .any { !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) }
            }
            compose.onNodeWithTag("photo-preset-source-dng").performClick()
            compose.onNodeWithTag("photo-preset-name").performScrollTo().performTextInput(presetName)
            compose.onNodeWithTag("photo-preset-group").performScrollTo().performTextReplacement("DNG検証")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            compose.onNodeWithTag("photo-preset-dng-scope").performScrollTo().performClick()
            compose.onNodeWithTag("photo-preset-dng-scope-None").performClick()
            compose.onNodeWithTag("photo-preset-save").assertIsNotEnabled()
            compose.onNodeWithTag("photo-preset-dng-scope").performScrollTo().performClick()
            compose.onNodeWithTag("photo-preset-dng-scope-Modified").performClick()
            compose.onNodeWithText("ライトの項目").performScrollTo().performClick()
            compose.onNodeWithTag("photo-preset-dng-field-Shadows").performScrollTo().performClick()
            compose.onNodeWithTag("photo-preset-save").performScrollTo().performClick()
            compose.waitUntil(8_000) { runBlocking { store.load().any { it.name == presetName } } }
            val saved = store.load().single { it.name == presetName }
            assertEquals("DNG検証", saved.group)
            assertEquals(1f, saved.exposure, .001f)
            assertEquals(setOf(PhotoPresetField.Exposure, PhotoPresetField.Shadows), saved.includedFields)
            val after = saved.applyTo(PhotoAdjustments(exposure = -.5f, contrast = 1.5f, shadows = .3f))
            assertEquals(1f, after.exposure, .001f)
            assertEquals(1.5f, after.contrast, .001f)
            assertEquals(0f, after.shadows, .001f)
        } finally {
            scenario.close()
            store.load().filter { it.name == presetName }.forEach { store.delete(it.id) }
            input.delete()
        }
    }

    @Test
    fun dngPresetReadsEmbeddedTiffXmpAndAppliesAfterReload() = runBlocking<Unit> {
        val dng = encodeLinearRgbTo32BitDng(floatArrayOf(0.15f, 0.2f, 0.25f), width = 1, height = 1)
        val packet = PhotoPresetCodec.encodeXmp(PhotoPreset("DNG", exposure = 1f)).toByteArray(Charsets.UTF_8)

        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "dng-preset-").toFile()
        try {
            fun importBytes(bytes: ByteArray): PhotoPreset? {
                val input = File(dir, "sample.dng").apply { writeBytes(bytes) }
                return importPresetFromDng(input, "DNG")
            }
            assertNull(importBytes(dng + packet))
            assertNull(importBytes(packet))
            val imported = requireNotNull(importBytes(embedPresetPacket(dng, packet)))
            PhotoPresetStore(dir).save(imported)
            val reloaded = PhotoPresetStore(dir).load().single()
            assertEquals(imported, reloaded)
            val prefs = PhotoPreferences(rawDefaultMode = PhotoRawDefaultMode.Preset, rawDefaultPresetId = reloaded.id)
            val adjusted = applyRawImportDefaults(PhotoDocument(), "test.DNG", prefs, listOf(reloaded))
            assertEquals(1f, adjusted.all.exposure, 0.001f)

            val (source, reference) = PhotoEditFixture.file(context)
            try {
                val output = PhotoEditEngine(context).export(reference, adjusted, mask = null)
                try {
                    val unedited = requireNotNull(BitmapFactory.decodeFile(source.absolutePath))
                    val edited = requireNotNull(BitmapFactory.decodeFile(output.absolutePath))
                    try {
                        assertTrue(Color.red(edited.getPixel(20, 20)) > Color.red(unedited.getPixel(20, 20)))
                    } finally {
                        unedited.recycle()
                        edited.recycle()
                    }
                } finally {
                    output.delete()
                }
            } finally {
                source.delete()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun watermarkFontGraphicAndPresetStoreD2() {
        val base = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val logo = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try {
            val textMarked = photoApplyExportWatermark(
                base,
                PhotoExportWatermark("SAMPLE", placement = PhotoWatermarkPlacement.Center, fontFamily = "serif", sizePercent = 18),
            )
            val graphicMarked = photoApplyGraphicWatermark(
                base,
                logo,
                placement = PhotoWatermarkPlacement.Center,
                scalePercent = 25,
            )
            try {
                assertFalse(base.sameAs(textMarked))
                assertFalse(base.sameAs(graphicMarked))
                val centerPx = graphicMarked.getPixel(60, 40)
                assertTrue("ロゴ中心が赤でない: $centerPx", Color.red(centerPx) > 180)
            } finally {
                textMarked.recycle()
                graphicMarked.recycle()
            }
            val wmStore = PhotoWatermarkPresetStore(context)
            val wm = PhotoExportWatermark("保存テスト", fontFamily = "monospace", sizePercent = 10)
            wmStore.save(wm)
            assertEquals(wm, wmStore.load())
        } finally {
            base.recycle()
            logo.recycle()
        }
    }

    @Test
    fun filmPresetAndProfileExportD2() = runBlocking<Unit> {
        val (sourceFile, video) = FilmEditFixture.video(context)
        var plainOut: File? = null
        var styledOut: File? = null
        try {
            val engine = FilmProjectEngine(context)
            plainOut = engine.render(FilmProject(listOf(FilmClip(video))))
            val preset = PhotoPreset("動画モノクロ", saturation = 0f, contrast = 1.3f)
            val profile = requireNotNull(PhotoBuiltInProfiles.find("monochrome"))
            val styledSettings = profile.toFilmSettings(preset.toFilmSettings(FastEditSettings()), 1f)
            styledOut = engine.render(FilmProject(listOf(FilmClip(video, styledSettings))))

            val rPlain = android.media.MediaMetadataRetriever()
            val rStyled = android.media.MediaMetadataRetriever()
            try {
                rPlain.setDataSource(plainOut.absolutePath)
                rStyled.setDataSource(styledOut.absolutePath)
                val b1 = requireNotNull(rPlain.getFrameAtTime(200_000))
                val b2 = requireNotNull(rStyled.getFrameAtTime(200_000))
                try {
                    assertFalse(b1.sameAs(b2))
                } finally {
                    b1.recycle()
                    b2.recycle()
                }
            } finally {
                rPlain.release()
                rStyled.release()
            }
        } finally {
            plainOut?.delete()
            styledOut?.delete()
            sourceFile.delete()
        }
    }

    @Test
    fun librarySearchMetadataRatingAndFlagD2() = runBlocking<Unit> {
        val (f1, ref1) = PhotoEditFixture.file(context)
        val (f2, ref2) = PhotoEditFixture.file(context)
        val store = EditorProjectStore(context)
        var e1: EditorProjectEntry? = null
        var e2: EditorProjectEntry? = null
        try {
            e1 = store.savePhoto(ref1, PhotoDocument(rating = 5, reviewFlag = PhotoReviewFlag.Picked,
                metadata = PhotoMetadata(title = "朝焼け", locationName = "鎌倉", keywords = listOf("海"))))
            e2 = store.savePhoto(ref2, PhotoDocument(rating = 1, reviewFlag = PhotoReviewFlag.Rejected,
                metadata = PhotoMetadata(title = "夜景", locationName = "新宿")))
            val savedIds = setOf(e1.id, e2.id)
            val items = store.librarySearchItems().filter { it.entry.id in savedIds }
            assertEquals(savedIds, items.map { it.entry.id }.toSet())
            val found = PhotoLibrarySearch.filterDetailed(items, query = "鎌倉", minimumRating = 4, flag = PhotoReviewFlag.Picked, sort = PhotoLibrarySearch.Sort.Rating)
            assertEquals(listOf(e1.id), found.map { it.entry.id })
        } finally {
            f1.delete()
            f2.delete()
            e1?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
            e2?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
