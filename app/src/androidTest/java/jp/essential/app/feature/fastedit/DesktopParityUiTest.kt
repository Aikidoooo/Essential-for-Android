package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.core.EssentialCore
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 3デスク（Videodesk／Photodesk／Lightdesk）のUI構成・保存互換・実バイナリ出力（PSD／GainMap XMP／PNG）を実Android環境で検証する総合テスト。
 */
@RunWith(AndroidJUnit4::class)
class DesktopParityUiTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun newCanvasSheetDisplaysPresetsAndCreatesSpec() {
        var createdSpec: Triple<Int, Int, PhotoCanvasBackground>? = null
        compose.setContent {
            EssentialTheme(darkTheme = true) {
                PhotoNewCanvasSheet(
                    onDismiss = {},
                    onCreate = { w, h, bg -> createdSpec = Triple(w, h, bg) },
                )
            }
        }

        compose.onNodeWithTag("photo-new-canvas-sheet").assertIsDisplayed()
        compose.onNodeWithTag("photo-canvas-category-sns").assertIsDisplayed()
        compose.onNodeWithTag("photo-canvas-bg-transparent").performClick()
        compose.onNodeWithTag("photo-canvas-create").performClick()

        val spec = createdSpec
        assertNotNull("新規キャンバス作成コールバックが発火すること", spec)
        assertTrue(spec!!.first in 16..4096)
        assertTrue(spec.second in 16..4096)
    }

    @Test
    fun filmExportSheetDisplaysEstimatedFileSizeInMb() {
        val clip = createFilmBlankClip(durationMs = 4000L, ratio = FilmCanvasRatio.Landscape)
        val project = FilmProject(clips = listOf(clip))
        compose.setContent {
            EssentialTheme(darkTheme = true) {
                FilmExportSheet(
                    project = project,
                    onCancel = {},
                    onExport = {},
                )
            }
        }

        compose.onNodeWithTag("film-export-size-badge").assertIsDisplayed()
        compose.onNodeWithTag("film-export-size-estimate").assertIsDisplayed()
    }

    @Test
    fun blankClipSheetDisplaysColorSwatchesAndDuration() {
        var inserted: Pair<Long, String>? = null
        compose.setContent {
            EssentialTheme(darkTheme = true) {
                VideodeskBlankClipSheet(
                    ratio = FilmCanvasRatio.Landscape,
                    onCancel = {},
                    onAdd = { ms, hex -> inserted = ms to hex },
                )
            }
        }

        compose.onNodeWithTag("film-blank-color-FFFFFF").performClick()
        compose.onNodeWithTag("film-blank-duration-5000").performClick()
        compose.onNodeWithTag("film-blank-apply").performClick()

        assertNotNull(inserted)
        assertEquals(5000L, inserted!!.first)
        assertTrue(inserted!!.second.equals("#FFFFFF", ignoreCase = true))
    }

    @Test
    fun filmManualCropControlsExposeCropProps2dSliders() {
        compose.setContent {
            EssentialTheme(darkTheme = true) {
                FilmManualCropControls(
                    crop = FilmManualCrop(),
                    onChange = {},
                )
            }
        }

        compose.onNodeWithTag("film-crop-width").assertIsDisplayed()
        compose.onNodeWithTag("film-crop-zoom").assertIsDisplayed()
        compose.onNodeWithTag("film-crop-pan-x").assertIsDisplayed()
        compose.onNodeWithTag("film-crop-pan-y").assertIsDisplayed()
        compose.onNodeWithTag("film-crop-straighten").assertIsDisplayed()
        compose.onNodeWithText("リセット").assertIsDisplayed()
    }

    @Test
    fun photoSchema25AndFilmExtensionsPersistAndExportRealBinaries() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EditorProjectStore(context)
        val engine = PhotoEditEngine(context)

        // 実 PNG キャンバスファイルを生成
        val srcFile = File(context.cacheDir, "parity-src-${System.nanoTime()}.png")
        val srcBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(30, 80, 140))
        }
        srcFile.outputStream().use { assertTrue(srcBmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        srcBmp.recycle()

        val ref = ReferencedFile(
            uri = Uri.fromFile(srcFile),
            name = srcFile.name,
            mimeType = "image/png",
            type = ReferencedMediaType.Image,
            sizeBytes = srcFile.length(),
            widthPixels = 64,
            heightPixels = 64,
        )

        var psdFile: File? = null
        var jpgHdrFile: File? = null
        var layerPng: File? = null
        try {
            val fontId = "0123456789abcdef0123456789abcdef"
            val doc = PhotoDocument(
                texts = listOf(PhotoText(text = "テスト", font = filmCustomFontKey(fontId), id = "t1")),
                layerOrder = listOf("text:t1"),
                layerEffects = mapOf(
                    "text:t1" to PhotoLayerEffectStyle(
                        dropShadow = PhotoDropShadowEffect(enabled = true, distancePx = 4f, blurPx = 6f),
                    ),
                ),
                linearMasks = listOf(
                    PhotoLinearGradientMask(id = "lin1", adjustments = PhotoMaskAdjustments(exposure = 0.8f)),
                ),
                radialMasks = listOf(
                    PhotoRadialGradientMask(id = "rad1", adjustments = PhotoMaskAdjustments(saturation = 1.4f)),
                ),
                liquifyStrokes = listOf(
                    PhotoLiquifyBrushAction(PhotoLiquifyMode.Bloat, 0.5f, 0.5f, 0.25f, 0.4f),
                ),
                faceLiquify = listOf(
                    PhotoFaceLiquifyEntry(id = "f1", eyeDistance = 0.2f, foreheadHeight = -0.15f, symmetricEyes = false),
                ),
                metadata = PhotoMetadata(title = "テスト風景", latitude = 35.6812, longitude = 139.7671, locationName = "東京"),
                hdr = PhotoHdrSettings(enabled = true, headroom = 0.7f),
            )

            // Schema 25 保存＆復元往復
            val savedEntry = store.savePhoto(ref, doc)
            val loaded = store.load(savedEntry.id)
            val restored = requireNotNull(loaded.photo)
            assertEquals(1, restored.linearMasks.size)
            assertEquals(1, restored.radialMasks.size)
            assertEquals(1, restored.liquifyStrokes.size)
            assertEquals(0.2f, restored.faceLiquify.single().eyeDistance, 0.001f)
            assertFalse(restored.faceLiquify.single().symmetricEyes)
            assertTrue(restored.layerEffects.containsKey("text:t1"))
            assertEquals("東京", restored.metadata?.locationName)

            // PSD 実バイナリ書き出し + 構造検証
            psdFile = engine.export(
                ref,
                doc,
                mask = null,
                options = PhotoExportOptions(format = PhotoExportFormat.Psd, customFileName = "my-custom-psd"),
            )
            assertTrue(psdFile.name == "my-custom-psd.psd")
            val inspected = inspectPhotoPsd(psdFile.readBytes())
            assertEquals("8BPS", inspected.header.signature)
            assertEquals(64, inspected.header.width)
            assertEquals(64, inspected.header.height)
            assertTrue("背景+テキストの2層以上が格納されること", inspected.layers.size >= 2)

            // HDR GainMap JPEG 実書き出し + APP1 XMP 抽出検証
            jpgHdrFile = engine.export(
                ref,
                doc,
                mask = null,
                options = PhotoExportOptions(format = PhotoExportFormat.Jpeg, quality = 90),
            )
            val xmp = extractXmpFromJpeg(jpgHdrFile.readBytes())
            assertNotNull("JPEGへHDR GainMap XMPが埋め込まれること", xmp)
            assertTrue(xmp!!.contains("hdrgm:Version=\"1.0\""))

            // ラスタライズ＆置換ヘルパー実動作検証
            val rasterizedRef = engine.rasterizeLayersToFile(ref, doc, listOf("text:t1"))
            layerPng = rasterizedRef.uri.path?.let(::File)
            assertEquals(64, rasterizedRef.widthPixels)
            assertTrue((layerPng?.length() ?: 0L) > 0L)
        } finally {
            srcFile.delete()
            psdFile?.delete()
            jpgHdrFile?.delete()
            layerPng?.delete()
        }
    }

    @Test
    fun photoEffectsMasksLiquifyGraphicWatermarkExifGpsPsdAndHistogramWork() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = PhotoEditEngine(context)
        val srcFile = File(context.cacheDir, "parity-render-${System.nanoTime()}.png")
        val logoFile = File(context.cacheDir, "parity-logo-${System.nanoTime()}.png")
        val srcBmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val checker = ((x / 12) + (y / 12)) % 2 == 0
                    setPixel(x, y, if (checker) Color.rgb(40, 90, 180) else Color.rgb(180, 140, 70))
                }
            }
        }
        val logoBmp = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(255, 40, 40))
        }
        srcFile.outputStream().use { assertTrue(srcBmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        logoFile.outputStream().use { assertTrue(logoBmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        val ref = ReferencedFile(
            uri = Uri.fromFile(srcFile),
            name = srcFile.name,
            mimeType = "image/png",
            type = ReferencedMediaType.Image,
            sizeBytes = srcFile.length(),
            widthPixels = 96,
            heightPixels = 96,
        )
        var gpsJpeg: File? = null
        var psdWithGroup: File? = null
        try {
            // ベース描画 vs 各種非破壊効果（グラデーションマスク・リキッド・顔リキッド・レイヤー効果）の差分検証
            val baseRendered = engine.render(srcBmp, PhotoDocument(), mask = null)
            val linearDoc = PhotoDocument(
                linearMasks = listOf(PhotoLinearGradientMask(id = "l1", adjustments = PhotoMaskAdjustments(exposure = 1.5f))),
            )
            val radialDoc = PhotoDocument(
                radialMasks = listOf(PhotoRadialGradientMask(id = "r1", adjustments = PhotoMaskAdjustments(saturation = 1.8f))),
            )
            val liquifyDoc = PhotoDocument(
                liquifyStrokes = listOf(
                    PhotoLiquifyBrushAction(
                        mode = PhotoLiquifyMode.Push,
                        x = 0.38f,
                        y = 0.5f,
                        radiusRatio = 0.35f,
                        strength = 0.9f,
                        toX = 0.68f,
                        toY = 0.5f,
                    ),
                ),
            )
            val faceDoc = PhotoDocument(
                faceLiquify = listOf(PhotoFaceLiquifyEntry(id = "f1", eyeSize = 0.6f, jawline = -0.5f, symmetricEyes = true)),
            )
            val hiddenGroup = PhotoLayerGroup(id = "g-hidden", name = "非表示フォルダ", visible = false)
            val hiddenChild = PhotoText(id = "t-hidden", text = "X", color = Color.RED)
            val visibleChild = PhotoText(id = "t-vis", text = "O", color = Color.WHITE)
            val adjOnly = PhotoAdjustmentLayer(id = "adj-only", name = "補正")
            val effectDoc = PhotoDocument(
                groups = listOf(hiddenGroup),
                texts = listOf(hiddenChild, visibleChild),
                adjustmentLayers = listOf(adjOnly),
                parentGroups = mapOf("text:t-hidden" to "group:g-hidden"),
                layerOrder = listOf("group:g-hidden", "text:t-hidden", "text:t-vis", "adjustment:adj-only"),
                layerEffects = mapOf(
                    "text:t-vis" to PhotoLayerEffectStyle(
                        dropShadow = PhotoDropShadowEffect(enabled = true, distancePx = 6f, blurPx = 8f),
                    ),
                ),
            )
            val linBmp = engine.render(srcBmp, linearDoc, null)
            val radBmp = engine.render(srcBmp, radialDoc, null)
            val liqBmp = engine.render(srcBmp, liquifyDoc, null)
            val faceBmp = engine.render(srcBmp, faceDoc, null)
            val effBmp = engine.render(srcBmp, effectDoc, null)
            assertTrue("線形マスクが出力画素を変えること", bitmapsDiffer(baseRendered, linBmp))
            assertTrue("円形マスクが出力画素を変えること", bitmapsDiffer(baseRendered, radBmp))
            assertTrue("自由リキッドが出力画素を変えること", bitmapsDiffer(baseRendered, liqBmp))
            assertTrue("顔リキッドが出力画素を変えること", bitmapsDiffer(baseRendered, faceBmp))
            assertTrue("レイヤー効果が出力画素を変えること", bitmapsDiffer(baseRendered, effBmp))

            // ヒストグラム＆クリッピング統計（ハイライト＋シャドウ極値）
            val extremeBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
                for (y in 0 until height) for (x in 0 until width) setPixel(x, y, if (x < 8) Color.BLACK else Color.WHITE)
            }
            val stats = computePhotoHistogramAndClipping(extremeBmp, generateWarningOverlay = true)
            assertTrue(stats.highlightClippedFraction > 0.4f)
            assertTrue(stats.shadowClippedFraction > 0.4f)
            assertNotNull(stats.warningOverlay)
            stats.warningOverlay?.recycle()
            extremeBmp.recycle()

            // 画像透かし + EXIF GPS + XMP メタデータ統合書き出し（HDR無効JPEG）
            val metaDoc = PhotoDocument(
                metadata = PhotoMetadata(
                    title = "港",
                    caption = "夕焼け",
                    copyright = "Essential",
                    latitude = 35.65858,
                    longitude = 139.74543,
                    locationName = "港区",
                ),
            )
            gpsJpeg = engine.export(
                ref,
                metaDoc,
                mask = null,
                options = PhotoExportOptions(
                    format = PhotoExportFormat.Jpeg,
                    quality = 92,
                    customFileName = "gps-watermarked",
                    graphicWatermark = PhotoGraphicWatermarkSettings(
                        imageUri = Uri.fromFile(logoFile).toString(),
                        placement = PhotoWatermarkPlacement.BottomRight,
                        sizePercent = 25,
                        opacityPercent = 100,
                    ),
                ),
            )
            assertEquals("gps-watermarked.jpg", gpsJpeg.name)
            val exif = ExifInterface(gpsJpeg.absolutePath)
            val latLng = exif.latLong
            assertNotNull("JPEGへEXIF GPSが書き込まれること", latLng)
            assertEquals(35.65858, latLng!![0], 0.001)
            assertEquals(139.74543, latLng[1], 0.001)
            val jpgXmp = extractXmpFromJpeg(gpsJpeg.readBytes())
            assertNotNull("HDR無効時もJPEGへXMPメタデータが書き込まれること", jpgXmp)
            assertTrue(jpgXmp!!.contains("港区"))
            val decodedJpg = android.graphics.BitmapFactory.decodeFile(gpsJpeg.absolutePath)
            assertNotNull(decodedJpg)
            val cornerPixel = decodedJpg!!.getPixel(decodedJpg.width - 6, decodedJpg.height - 6)
            assertTrue("右下へ画像透かしが描画されること", Color.red(cornerPixel) > Color.blue(cornerPixel) + 60)
            decodedJpg.recycle()

            // PSD 書き出しで Group/Adjustment を重複展開せず、非表示グループ配下は非表示フラグになること
            psdWithGroup = engine.export(
                ref,
                effectDoc,
                mask = null,
                options = PhotoExportOptions(format = PhotoExportFormat.Psd),
            )
            val inspected = inspectPhotoPsd(psdWithGroup.readBytes())
            assertEquals("背景 + leaf 2層の計3層になること", 3, inspected.layers.size)
            assertFalse("非表示グループ内の子はvisible=falseで保存されること", inspected.layers[1].visible)
            assertTrue(inspected.layers[2].visible)

            baseRendered.recycle(); linBmp.recycle(); radBmp.recycle(); liqBmp.recycle(); faceBmp.recycle(); effBmp.recycle()
        } finally {
            srcBmp.recycle()
            logoBmp.recycle()
            srcFile.delete()
            logoFile.delete()
            gpsJpeg?.delete()
            psdWithGroup?.delete()
        }
    }

    @Test
    fun preferencesSheetTogglesHistogramAndClippingPreferences() {
        var latest: PhotoPreferences? = null
        compose.setContent {
            EssentialTheme(darkTheme = true) {
                PhotoPreferencesSheet(
                    preferences = PhotoPreferences(autoSaveEdits = true, showHistogram = true, showClippingWarnings = false),
                    onPreferencesChange = { latest = it },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("photo-preferences-sheet").assertIsDisplayed()
        compose.onNodeWithTag("photo-pref-histogram").performClick()
        assertNotNull(latest)
        assertFalse(latest!!.showHistogram)
    }

    @Test
    fun mergeEightImageLimitCountsExistingReplacedImages() {
        val dummyRef = ReferencedFile(
            uri = Uri.EMPTY,
            name = "dummy.png",
            mimeType = "image/png",
            type = ReferencedMediaType.Image,
            sizeBytes = 10L,
        )
        val images = (1..8).map { idx -> PhotoImageLayer(id = "i$idx", file = dummyRef) }
        val txt = PhotoText(id = "t1", text = "A")
        val doc = PhotoDocument(
            imageLayers = images,
            texts = listOf(txt),
            layerOrder = images.map { "image:${it.id}" } + "text:t1",
        )
        assertEquals(7, doc.imageCountAfterReplacing(setOf("image:i1", "image:i2")))
        assertEquals(9, doc.imageCountAfterReplacing(setOf("text:t1")))
    }

    @Test
    fun photodeskHomeDisplaysQuickActionsAndFloatingStudioUi() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.setContent {
            EssentialTheme(darkTheme = true) {
                DeskHomeScreen(
                    launchMode = FastEditLaunchMode.Photoshop,
                    editorTitle = "Photodesk",
                    busy = false,
                    hasFile = false,
                    projectEntries = emptyList(),
                    adjustmentClipboard = null,
                    batchPasteMode = false,
                    selectedBatchProjects = emptySet(),
                    batchPasteGroups = emptySet(),
                    message = null,
                    onBack = {},
                    onImportFile = {},
                    onCreatePhotoFromPhotos = {},
                    onOpenCamera = {},
                    onCreateBlankFilm = {},
                    onCreateNewCanvas = { _, _, _ -> },
                    onOpenScannedPhoto = { _, _ -> },
                    onOpenProject = {},
                    onRenameProject = {},
                    onDuplicateProject = {},
                    onDeleteProject = {},
                    onStartBatchPaste = {},
                    onCancelBatchPaste = {},
                    onToggleBatchProject = { _, _ -> },
                    onBatchGroupsChange = {},
                    onConfirmBatchPaste = {},
                )
            }
        }
        compose.onNodeWithText("Photodesk").assertIsDisplayed()
        compose.onNodeWithTag("fastedit-import-file").assertIsDisplayed()
        compose.onNodeWithText("クイックアクションから開始").assertIsDisplayed()
        compose.onNodeWithTag("photodesk-new-canvas").assertIsDisplayed()
        compose.onNodeWithTag("fastedit-create-photo").assertIsDisplayed()
        compose.onNodeWithTag("photodesk-preferences").assertIsDisplayed()
        compose.waitForIdle()
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        try {
            File(context.getExternalFilesDir(null), "photodesk-home-redesign.png").outputStream().use {
                shot.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            shot.recycle()
        }
    }

    @Test
    fun photodeskWorkspaceDisplaysFloatingLayerDockAndQuickMenu() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val srcFile = File(context.cacheDir, "photodesk-ui-${System.nanoTime()}.png")
        val bmp = Bitmap.createBitmap(480, 320, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(36, 92, 168))
        }
        try {
            srcFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val ref = ReferencedFile(
                uri = Uri.fromFile(srcFile),
                name = srcFile.name,
                mimeType = "image/png",
                type = ReferencedMediaType.Image,
                sizeBytes = srcFile.length(),
                widthPixels = 480,
                heightPixels = 320,
            )
            val initialDoc = PhotoDocument(
                texts = listOf(PhotoText(id = "t1", text = "LayerSample")),
                layerOrder = listOf("text:t1"),
            )
            compose.setContent {
                EssentialTheme(darkTheme = true) {
                    PhotoEditWorkspace(
                        file = ref,
                        onBack = {},
                        onImport = {},
                        initialDocument = initialDoc,
                        workspaceMode = PhotoWorkspaceMode.Photoshop,
                    )
                }
            }
            compose.waitUntil(8_000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-floating-layer-dock").assertIsDisplayed()
            compose.onNodeWithTag("photo-floating-layers-open").assertIsDisplayed()
            compose.onNodeWithTag("photo-floating-layer-menu").assertIsDisplayed()
            compose.waitForIdle()
            val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try {
                File(context.getExternalFilesDir(null), "photodesk-workspace-redesign.png").outputStream().use {
                    shot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally {
                shot.recycle()
            }
            compose.onNodeWithTag("photo-floating-layer-menu").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("複製").assertIsDisplayed()
            compose.onNodeWithText("削除").assertIsDisplayed()
            compose.onNodeWithText("レイヤーパネル").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("editor-tool-sheet").assertIsDisplayed()
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("書き出し").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("photo-save-png").assertIsDisplayed()
            compose.onNodeWithTag("photo-quick-save-psd").assertIsDisplayed()
        } finally {
            bmp.recycle()
            srcFile.delete()
        }
    }

    @Test
    fun photodeskHomeHidesRecentFilesEvenWhenSavedProjectsExist() {
        val sampleEntry = EditorProjectEntry(
            id = "00000000-0000-0000-0000-000000000001",
            name = "sample-photo-hidden.png",
            kind = "photo",
            modified = System.currentTimeMillis(),
        )
        compose.setContent {
            EssentialTheme(darkTheme = true) {
                DeskHomeScreen(
                    launchMode = FastEditLaunchMode.Photoshop,
                    editorTitle = "Photodesk",
                    busy = false,
                    hasFile = false,
                    projectEntries = listOf(sampleEntry),
                    adjustmentClipboard = null,
                    batchPasteMode = false,
                    selectedBatchProjects = emptySet(),
                    batchPasteGroups = emptySet(),
                    message = null,
                    onBack = {},
                    onImportFile = {},
                    onCreatePhotoFromPhotos = {},
                    onOpenCamera = {},
                    onCreateBlankFilm = {},
                    onCreateNewCanvas = { _, _, _ -> },
                    onOpenScannedPhoto = { _, _ -> },
                    onOpenProject = {},
                    onRenameProject = {},
                    onDuplicateProject = {},
                    onDeleteProject = {},
                    onStartBatchPaste = {},
                    onCancelBatchPaste = {},
                    onToggleBatchProject = { _, _ -> },
                    onBatchGroupsChange = {},
                    onConfirmBatchPaste = {},
                )
            }
        }
        compose.onNodeWithText("Photodesk").assertIsDisplayed()
        compose.onNodeWithTag("fastedit-import-file").assertIsDisplayed()
        compose.onAllNodesWithText("最近のファイルを開く").assertCountEquals(0)
        compose.onAllNodesWithText(sampleEntry.name).assertCountEquals(0)
    }

    @Test
    fun lightdeskHomeDisplaysLrBadgeAndLibrarySearch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.setContent {
            EssentialTheme(darkTheme = true) {
                DeskHomeScreen(
                    launchMode = FastEditLaunchMode.Lightroom,
                    editorTitle = "Lightdesk",
                    busy = false,
                    hasFile = false,
                    projectEntries = emptyList(),
                    adjustmentClipboard = null,
                    batchPasteMode = false,
                    selectedBatchProjects = emptySet(),
                    batchPasteGroups = emptySet(),
                    message = null,
                    onBack = {},
                    onImportFile = {},
                    onCreatePhotoFromPhotos = {},
                    onOpenCamera = {},
                    onCreateBlankFilm = {},
                    onCreateNewCanvas = { _, _, _ -> },
                    onOpenScannedPhoto = { _, _ -> },
                    onOpenProject = {},
                    onRenameProject = {},
                    onDuplicateProject = {},
                    onDeleteProject = {},
                    onStartBatchPaste = {},
                    onCancelBatchPaste = {},
                    onToggleBatchProject = { _, _ -> },
                    onBatchGroupsChange = {},
                    onConfirmBatchPaste = {},
                )
            }
        }
        compose.onNodeWithText("Lightdesk").assertIsDisplayed()
        compose.onNodeWithTag("fastedit-import-file").assertIsDisplayed()
        compose.onNodeWithTag("lightdesk-scan-folder").assertIsDisplayed()
        compose.onNodeWithTag("lightdesk-preferences").assertIsDisplayed()
        compose.onAllNodesWithTag("lightdesk-library-search").assertCountEquals(0)
        compose.onAllNodesWithTag("lightdesk-album-create").assertCountEquals(0)
        compose.onAllNodesWithTag("lightdesk-slideshow").assertCountEquals(0)
        compose.onAllNodesWithText("最近のファイルを開く").assertCountEquals(0)
        compose.waitForIdle()
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        try {
            File(context.getExternalFilesDir(null), "lightdesk-home-redesign.png").outputStream().use {
                shot.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            shot.recycle()
        }
    }

    @Test
    fun lightdeskWorkspaceDisplaysBottomNavInlineDrawerAndMaskMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val srcFile = File(context.cacheDir, "lightdesk-ui-${System.nanoTime()}.png")
        val bmp = Bitmap.createBitmap(640, 440, Bitmap.Config.ARGB_8888).apply {
            val row = IntArray(width) { x -> Color.rgb((x * 255) / width, 128, 210) }
            for (y in 0 until height) setPixels(row, 0, width, 0, y, width, 1)
        }
        try {
            srcFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val ref = ReferencedFile(
                uri = Uri.fromFile(srcFile),
                name = srcFile.name,
                mimeType = "image/png",
                type = ReferencedMediaType.Image,
                sizeBytes = srcFile.length(),
                widthPixels = 640,
                heightPixels = 440,
            )
            compose.setContent {
                EssentialTheme(darkTheme = true) {
                    PhotoEditWorkspace(
                        file = ref,
                        onBack = {},
                        onImport = {},
                        workspaceMode = PhotoWorkspaceMode.Lightroom,
                    )
                }
            }
            compose.waitUntil(8_000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lightdesk-bottom-nav").assertIsDisplayed()
            compose.onNodeWithTag("lightdesk-tab-edit").assertIsDisplayed()
            compose.onNodeWithTag("lightdesk-tab-mask").assertIsDisplayed()

            compose.onNodeWithTag("lightdesk-sub-light").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("lightdesk-inline-drawer").assertIsDisplayed()
            compose.onNodeWithTag("lightdesk-light-curves-toggle").assertIsDisplayed()
            val lightShot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try {
                File(context.getExternalFilesDir(null), "lightdesk-workspace-light.png").outputStream().use {
                    lightShot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally {
                lightShot.recycle()
            }

            compose.onNodeWithTag("lightdesk-sub-color").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("lightdesk-color-bw").assertIsDisplayed()
            compose.onNodeWithTag("lightdesk-color-tab-2").assertIsDisplayed()
            val colorShot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try {
                File(context.getExternalFilesDir(null), "lightdesk-workspace-color.png").outputStream().use {
                    colorShot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally {
                colorShot.recycle()
            }

            compose.onNodeWithTag("lightdesk-drawer-apply").performClick()
            compose.waitForIdle()

            compose.onNodeWithTag("lightdesk-tab-mask").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("lightdesk-mask-add").assertIsDisplayed()
            val maskShot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try {
                File(context.getExternalFilesDir(null), "lightdesk-workspace-mask.png").outputStream().use {
                    maskShot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally {
                maskShot.recycle()
            }
        } finally {
            bmp.recycle()
            srcFile.delete()
        }
    }

    @Test
    fun rustPhotoAndHdrAndPsdKernelsBenchmarkAndMatchParity() = runBlocking {
        assertTrue("libessential_core.so must be loaded", EssentialCore.isAvailable)
        assertTrue("EssentialCore v3+ required", EssentialCore.version() >= 3)

        val w = 720
        val h = 540
        val bmpDetail = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val row = IntArray(w) { x -> Color.rgb((x * 13) % 255, (x * 7 + 40) % 255, (x * 19 + 80) % 255) }
        for (y in 0 until h) bmpDetail.setPixels(row, 0, w, 0, y, w, 1)

        val dStart = SystemClock.elapsedRealtimeNanos()
        applyPhotoDetails(
            bmpDetail,
            PhotoDetailSettings(sharpening = 0.65f, luminanceNoiseReduction = 0.45f, colorNoiseReduction = 0.4f),
        )
        val detailsMs = (SystemClock.elapsedRealtimeNanos() - dStart) / 1_000_000.0

        val bmpEffects = bmpDetail.copy(Bitmap.Config.ARGB_8888, true)
        val eStart = SystemClock.elapsedRealtimeNanos()
        applyPhotoEffects(
            bmpEffects,
            PhotoEffects(texture = 0.4f, clarity = 0.55f, dehaze = 0.3f, vignette = -0.45f),
        )
        val effectsMs = (SystemClock.elapsedRealtimeNanos() - eStart) / 1_000_000.0
        assertTrue(bitmapsDiffer(bmpDetail, bmpEffects))

        val maskBmp = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
        maskBmp.eraseColor(Color.argb(128, 255, 255, 255))
        val blurStart = SystemClock.elapsedRealtimeNanos()
        applyPhotoBackgroundBlur(bmpEffects, maskBmp, PhotoBackgroundBlur(amount = 0.7f), PhotoLensBlurBokeh.Ring)
        val blurMs = (SystemClock.elapsedRealtimeNanos() - blurStart) / 1_000_000.0

        val psdPixels = IntArray(w * h)
        bmpEffects.getPixels(psdPixels, 0, w, 0, 0, w, h)
        val psdStart = SystemClock.elapsedRealtimeNanos()
        val encodedPsd = encodePhotoPsd(
            width = w,
            height = h,
            mergedPixels = psdPixels,
            layers = listOf(
                PhotoPsdLayer(name = "base", top = 0, left = 0, bottom = h, right = w, pixels = psdPixels),
            ),
            compression = PhotoPsdCompression.RlePackBits,
        )
        val psdMs = (SystemClock.elapsedRealtimeNanos() - psdStart) / 1_000_000.0
        val parsedPsd = inspectPhotoPsd(encodedPsd)
        assertEquals(1, parsedPsd.layers.size)
        assertEquals(w, parsedPsd.header.width)

        val hw = 160
        val hh = 120
        val darkPx = IntArray(hw * hh) { Color.rgb(30, 40, 50) }
        val midPx = IntArray(hw * hh) { Color.rgb(110, 130, 150) }
        val brightPx = IntArray(hw * hh) { Color.rgb(200, 210, 220) }
        val hdrStart = SystemClock.elapsedRealtimeNanos()
        val fused = fusePhotoExposureBracket(
            listOf(
                PhotoBracketFrame(-2.0f, darkPx),
                PhotoBracketFrame(0.0f, midPx),
                PhotoBracketFrame(2.0f, brightPx),
            ),
            width = hw,
            maximumShift = 2,
            maximumRotationDeg = 1.0f,
        )
        val mapped = toneMapFusedHdrToPixels(fused, hw * hh)
        val hdrMs = (SystemClock.elapsedRealtimeNanos() - hdrStart) / 1_000_000.0
        assertEquals(hw * hh, mapped.size)

        Log.i(
            "DeskRustPerf",
            "detailsMs=${"%.2f".format(detailsMs)} effectsMs=${"%.2f".format(effectsMs)} blurMs=${"%.2f".format(blurMs)} psdMs=${"%.2f".format(psdMs)} hdrMs=${"%.2f".format(hdrMs)}",
        )
        bmpDetail.recycle(); bmpEffects.recycle(); maskBmp.recycle()
    }

    @Test
    fun photodeskLayerDockCollapsesAndRestores() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val srcFile = File(context.cacheDir, "parity-dock-${System.nanoTime()}.png")
        val bmp = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(65, 110, 175))
        }
        try {
            srcFile.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val ref = ReferencedFile(
                uri = Uri.fromFile(srcFile),
                name = srcFile.name,
                mimeType = "image/png",
                type = ReferencedMediaType.Image,
                sizeBytes = srcFile.length(),
                widthPixels = 128,
                heightPixels = 96,
            )
            compose.setContent {
                EssentialTheme(darkTheme = true) {
                    PhotoEditWorkspace(
                        file = ref,
                        onBack = {},
                        onImport = {},
                        workspaceMode = PhotoWorkspaceMode.Photoshop,
                    )
                }
            }
            compose.waitUntil(8_000) {
                compose.onAllNodesWithTag("photo-floating-layer-collapse").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-floating-layers-open").assertIsDisplayed()
            compose.onNodeWithTag("photo-floating-layer-collapse").performClick()
            compose.waitForIdle()
            compose.onAllNodesWithTag("photo-floating-layers-open").assertCountEquals(0)
            compose.onNodeWithTag("photo-floating-layer-collapse").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("photo-floating-layers-open").assertIsDisplayed()
        } finally {
            bmp.recycle()
            srcFile.delete()
        }
    }

    @Test
    fun lightdeskLiveValueHudUpdatesDuringEdit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val srcFile = File(context.cacheDir, "parity-hud-${System.nanoTime()}.png")
        val bmp = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(65, 110, 175))
        }
        try {
            srcFile.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val ref = ReferencedFile(
                uri = Uri.fromFile(srcFile),
                name = srcFile.name,
                mimeType = "image/png",
                type = ReferencedMediaType.Image,
                sizeBytes = srcFile.length(),
                widthPixels = 128,
                heightPixels = 96,
            )
            compose.setContent {
                EssentialTheme(darkTheme = true) {
                    PhotoEditWorkspace(
                        file = ref,
                        onBack = {},
                        onImport = {},
                        workspaceMode = PhotoWorkspaceMode.Lightroom,
                    )
                }
            }
            compose.waitUntil(8_000) {
                compose.onAllNodesWithTag("lightdesk-sub-light").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lightdesk-sub-light").performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("露光量").performSemanticsAction(SemanticsActions.SetProgress) { it(0.6f) }
            compose.waitUntil(4_000) {
                compose.onAllNodesWithTag("lightdesk-active-value-hud").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lightdesk-active-value-hud").assertIsDisplayed()
        } finally {
            bmp.recycle()
            srcFile.delete()
        }
    }

    private fun bitmapsDiffer(a: Bitmap, b: Bitmap): Boolean {
        if (a.width != b.width || a.height != b.height) return true
        for (y in 0 until a.height step 2) {
            for (x in 0 until a.width step 2) {
                if (a.getPixel(x, y) != b.getPixel(x, y)) return true
            }
        }
        return false
    }
}
