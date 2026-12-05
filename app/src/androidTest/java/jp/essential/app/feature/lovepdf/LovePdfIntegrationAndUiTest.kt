package jp.essential.app.feature.lovepdf

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * L❤VE PDF の実機結合テストおよび UI ナビゲーションテスト。
 */
class LovePdfIntegrationAndUiTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun homeWidgetOpensLovePdfHubAndAllToolsAreReachable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // デフォルトウィジェット順がそのまま反映されるよう保存済み順序をクリアして起動する。
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
            .edit()
            .remove("home_widget_order")
            .commit()
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            compose.waitUntil(20_000) {
                compose.onAllNodesWithText("L❤VE PDF").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            val expectedOrder = listOf(
                "ダウンローダー",
                "スキャナー",
                "ファイル参照",
                "ミニゲーム",
                "L❤VE PDF",
                "QR Create",
                "チューニング",
                "まんなか！",
                "日課",
                "サブスク管理",
                "行程表",
                "Videodesk",
                "Photodesk",
                "Lightdesk",
                "Run",
                "通知ログ",
            )
            // LazyColumn のビューポート外は boundsInRoot が 0 になるため、クリップ前の positionInRoot で配置順を検証する。
            val positions = expectedOrder.map { label ->
                val pos = compose.onNodeWithText(label).fetchSemanticsNode().positionInRoot
                label to Pair(pos.y, pos.x)
            }
            val sortedLabels = positions
                .sortedWith(compareBy({ kotlin.math.round(it.second.first / 20f) }, { it.second.second }))
                .map { it.first }
            assertEquals(expectedOrder, sortedLabels)

            captureScreenshot(context, "lovepdf-home-widget.png")
            // 3行目の L❤VE PDF が下部フローティングナビに隠れない位置まで、下段カードを基準にスクロールする。
            compose.onNodeWithText("サブスク管理").performScrollTo()
            compose.onNodeWithText("L❤VE PDF").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("L❤VE PDF").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("PDF Scan Pro").fetchSemanticsNodes().isNotEmpty()
            }
            captureScreenshot(context, "lovepdf-hub-screen.png")
            for (tool in LovePdfTool.entries) {
                compose.onNodeWithTag("lovepdf-tool-${tool.name}").performScrollTo().assertIsDisplayed()
            }
            compose.onNodeWithTag("lovepdf-tool-${LovePdfTool.Merge.name}").performClick()
            compose.onNodeWithTag("lovepdf-merge-screen").assertIsDisplayed()
            captureScreenshot(context, "lovepdf-merge-screen.png")
            androidx.test.espresso.Espresso.pressBack()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("PDF Scan Pro").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lovepdf-tool-${LovePdfTool.ScanPro.name}").performClick()
            compose.onNodeWithTag("lovepdf-scanpro-screen").assertIsDisplayed()
            captureScreenshot(context, "lovepdf-scanpro-screen.png")
            androidx.test.espresso.Espresso.pressBack()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("PDF変換").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lovepdf-tool-${LovePdfTool.Convert.name}").performScrollTo().performClick()
            compose.onNodeWithTag("lovepdf-convert-screen").assertIsDisplayed()
            captureScreenshot(context, "lovepdf-convert-screen.png")
        }
    }

    private fun captureScreenshot(context: Context, fileName: String) {
        compose.waitForIdle()
        Thread.sleep(600)
        val bmp = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        FileOutputStream(File(context.getExternalFilesDir(null), fileName)).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bmp.recycle()
    }

    @Test
    fun mergeRotateCompressAndConvertEndToEndOnDevice() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = LovePdfEngine(context)

        val pdf1 = createTestPdfFile(context, "test1.pdf", "Essential Report Alpha", 1)
        val pdf2 = createTestPdfFile(context, "test2.pdf", "Essential Report Beta", 2)
        try {
            val item1 = engine.inspectPdfUri(Uri.fromFile(pdf1))
            val item2 = engine.inspectPdfUri(Uri.fromFile(pdf2))
            assertEquals(1, item1.pageCount)
            assertEquals(2, item2.pageCount)

            // 結合
            val merged = engine.mergePdfs(listOf(item1, item2))
            assertEquals(3, merged.pageCount)
            assertTrue(File(merged.filePath).length() > 0L)

            // 回転
            val rotated = engine.rotatePdf(Uri.fromFile(File(merged.filePath)), "merged.pdf", 90, emptySet())
            assertEquals(3, rotated.pageCount)

            // 圧縮
            val compressed = engine.compressPdf(Uri.fromFile(File(merged.filePath)), "merged.pdf", PdfCompressionQuality.Balanced)
            assertEquals(3, compressed.pageCount)
            assertTrue(File(compressed.filePath).length() > 0L)

            // PDF → Word / PowerPoint / Excel → PDF
            for (fmt in listOf(PdfConvertFormat.Word, PdfConvertFormat.PowerPoint, PdfConvertFormat.Excel)) {
                val conv = engine.convertPdfToOoxml(Uri.fromFile(pdf1), "test1.pdf", fmt)
                assertTrue(File(conv.filePath).length() > 0L)
                val backToPdf = engine.convertOtherToPdf(Uri.fromFile(File(conv.filePath)), conv.suggestedName, fmt)
                assertTrue(backToPdf.pageCount >= 1)
                assertTrue(File(backToPdf.filePath).length() > 0L)
                File(conv.filePath).delete()
                File(backToPdf.filePath).delete()
            }

            File(merged.filePath).delete()
            File(rotated.filePath).delete()
            File(compressed.filePath).delete()
        } finally {
            pdf1.delete()
            pdf2.delete()
        }
        }
    }

    @Test
    fun scanProReconstructsTableTextAndGraphicsWithoutPastingWholePhoto() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bmp = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 44f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("Invoice Summary 2026", 80f, 120f, titlePaint)

        // 表を描画（2行2列）
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            strokeWidth = 4f
            style = Paint.Style.STROKE
        }
        canvas.drawRect(80f, 200f, 820f, 440f, linePaint)
        canvas.drawLine(80f, 320f, 820f, 320f, linePaint)
        canvas.drawLine(450f, 200f, 450f, 440f, linePaint)

        val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 30f
        }
        canvas.drawText("Item", 110f, 270f, cellPaint)
        canvas.drawText("Price", 480f, 270f, cellPaint)
        canvas.drawText("License", 110f, 390f, cellPaint)
        canvas.drawText("5000", 480f, 390f, cellPaint)

        // 再現対象イラスト相当の有彩色図形（左下）
        val graphicPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(42, 130, 220) }
        canvas.drawCircle(240f, 760f, 110f, graphicPaint)

        val outPdf = File(context.cacheDir, "scanpro-verify.pdf")
        try {
            val reconstructed = PdfScanProEngine.analyzeAndReconstruct(bmp)
            assertTrue(reconstructed.blocks.sumOf { it.lines.size } >= 3)
            assertTrue(reconstructed.tables.isNotEmpty())
            assertTrue(reconstructed.graphics.all { it.widthPt * it.heightPt < reconstructed.pageWidthPt * reconstructed.pageHeightPt * 0.6f })

            PdfScanProEngine.renderScannedPagesToPdf(listOf(reconstructed), outPdf)
            assertTrue(outPdf.exists() && outPdf.length() > 0L)

            ParcelFileDescriptor.open(outPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    assertEquals(1, renderer.pageCount)
                }
            }
            val extracted = PdfBinaryEngine.extractDocumentLayouts(outPdf.readBytes())
            assertTrue(extracted != null && extracted.isNotEmpty())
        } finally {
            bmp.recycle()
            outPdf.delete()
        }
        }
    }

    @Test
    fun imageUriInspectionAndConversionWorkViaFileAndContentMediaStore() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val engine = LovePdfEngine(context)
            val jpgFile = File(context.cacheDir, "lovepdf-sample-image.jpg")
            val bmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            var insertedUri: Uri? = null
            try {
                Canvas(bmp).apply {
                    drawColor(Color.rgb(24, 32, 46))
                    drawRect(96f, 64f, 544f, 416f, Paint().apply { color = Color.WHITE })
                }
                FileOutputStream(jpgFile).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }

                // 1) file:// URI 経由（カメラ撮影ファイルなど）の読み込み＋画像→PDF変換
                val fileItem = engine.inspectImageUri(Uri.fromFile(jpgFile))
                assertEquals(640, fileItem.width)
                assertEquals(480, fileItem.height)
                assertTrue(fileItem.thumbnail != null)

                // 2) MediaStore content:// URI 経由（PhotoPicker 選択相当）の読み込み＋デコード
                val values = android.content.ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "lovepdf-test-photo.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                }
                insertedUri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                val targetUri = insertedUri ?: Uri.fromFile(jpgFile)
                if (insertedUri != null) {
                    context.contentResolver.openOutputStream(insertedUri)?.use { out ->
                        jpgFile.inputStream().use { it.copyTo(out) }
                    }
                }
                val contentItem = engine.inspectImageUri(targetUri)
                assertEquals(640, contentItem.width)
                assertEquals(480, contentItem.height)

                val decodedForScan = PdfScanProEngine.decodeCorrectedSourceBitmap(context, targetUri, maxEdgePx = 1200)
                assertEquals(640, decodedForScan.width)
                val detectedQuad = PdfScanProEngine.detectLiveDocumentQuad(decodedForScan)
                assertTrue(detectedQuad != null)
                decodedForScan.recycle()

                val pdfOut = engine.imagesToPdf(
                    items = listOf(fileItem, contentItem),
                    pageSize = ImageToPdfPageSize.A4Auto,
                    margin = ImageToPdfMargin.Standard,
                    highQuality = true,
                )
                assertEquals(2, pdfOut.pageCount)
                assertTrue(File(pdfOut.filePath).length() > 0L)
                File(pdfOut.filePath).delete()

                val jpegConv = engine.convertOtherToPdf(targetUri, "lovepdf-test-photo.jpg", PdfConvertFormat.Jpeg)
                assertEquals(1, jpegConv.pageCount)
                assertTrue(File(jpegConv.filePath).length() > 0L)
                File(jpegConv.filePath).delete()
            } finally {
                bmp.recycle()
                jpgFile.delete()
                if (insertedUri != null) {
                    runCatching { context.contentResolver.delete(insertedUri, null, null) }
                }
            }
        }
    }

    @Test
    fun yPlaneLiveDetectorDetectsDocumentAndHandlesRotation() {
        // 480x360 の横長カメラフレーム（90度回転で縦向き 360x480 になる）を模擬して書類四角形検出を検証する。
        val srcW = 480
        val srcH = 360
        val buffer = java.nio.ByteBuffer.allocateDirect(srcW * srcH)
        for (y in 0 until srcH) {
            for (x in 0 until srcW) {
                // 90度回転後の領域 (rx in 60..300, ry in 70..410) に対応: rx = y, ry = srcW - 1 - x
                val rx = y
                val ry = srcW - 1 - x
                val luma = if (rx in 54..306 && ry in 72..408) 232 else 36
                buffer.put(y * srcW + x, luma.toByte())
            }
        }
        buffer.rewind()
        val detection = PdfScanProEngine.detectLiveDocumentQuadFromYPlane(
            yBuffer = buffer,
            rowStride = srcW,
            pixelStride = 1,
            width = srcW,
            height = srcH,
            rotationDegrees = 90,
        )
        assertEquals(360, detection.rotatedWidth)
        assertEquals(480, detection.rotatedHeight)
        assertTrue(detection.quad != null)
        val q = detection.quad!!
        assertTrue(q.topLeftX in 0.08f..0.24f)
        assertTrue(q.topRightX in 0.76f..0.92f)
        assertTrue(q.bottomRightY in 0.75f..0.92f)
    }

    @Test
    fun imagesWorkspaceAndScanProCameraLiveOverlayRenderCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("pm grant ${context.packageName} android.permission.CAMERA")
            .close()
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            compose.waitUntil(20_000) {
                compose.onAllNodesWithText("L❤VE PDF").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("サブスク管理").performScrollTo()
            compose.onNodeWithText("L❤VE PDF").performScrollTo().performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("PDF Scan Pro").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lovepdf-tool-${LovePdfTool.ImagesToPdf.name}").performClick()
            compose.onNodeWithTag("lovepdf-images-screen").assertIsDisplayed()
            compose.onNodeWithTag("lovepdf-images-add").assertIsDisplayed()
            compose.onNodeWithTag("lovepdf-images-add-files").assertIsDisplayed()
            captureScreenshot(context, "lovepdf-images-screen.png")

            androidx.test.espresso.Espresso.pressBack()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("PDF Scan Pro").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lovepdf-tool-${LovePdfTool.ScanPro.name}").performClick()
            compose.onNodeWithTag("lovepdf-scanpro-screen").assertIsDisplayed()
            compose.onNodeWithTag("lovepdf-scanpro-camera").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("lovepdf-scanpro-live-overlay").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lovepdf-scanpro-live-overlay").assertIsDisplayed()
            captureScreenshot(context, "lovepdf-scanpro-camera.png")
        }
    }

    private fun createTestPdfFile(context: Context, name: String, label: String, pages: Int): File {
        val file = File(context.cacheDir, name)
        val doc = PdfDocument()
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 18f
            }
            for (i in 1..pages) {
                val info = PdfDocument.PageInfo.Builder(595, 842, i).create()
                val page = doc.startPage(info)
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawText("$label - Page $i", 72f, 100f, paint)
                doc.finishPage(page)
            }
            FileOutputStream(file).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return file
    }
}
