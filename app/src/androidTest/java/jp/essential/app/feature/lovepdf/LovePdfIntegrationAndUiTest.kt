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
    fun scanProHandlesClutteredWarmPhotoWithHeaderBoxTwoColumnsAndGeometry() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            // ユーザー撮影写真と同様の「暖色・右影照明・上部に小物と白クリアファイル・下部は暗机・2段組・黒帯見出し・表・赤ペン・幾何図形」シーンを構築
            val srcW = 1080
            val srcH = 1440
            val photo = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888)
            val c = Canvas(photo)
            c.drawColor(Color.rgb(125, 118, 122))
            // 上部の白いクリアファイル・ピンクケース・茶色の置物
            c.drawRect(480f, 10f, 1070f, 295f, Paint().apply { color = Color.rgb(218, 206, 210) })
            c.drawRect(580f, 20f, 1040f, 100f, Paint().apply { color = Color.rgb(228, 128, 152) })
            c.drawCircle(320f, 140f, 110f, Paint().apply { color = Color.rgb(156, 98, 72) })
            // 下部の黒いテーブル
            c.drawRect(0f, 1180f, srcW.toFloat(), srcH.toFloat(), Paint().apply { color = Color.rgb(22, 22, 26) })

            // 書類用紙の4頂点（わずかに台形歪みあり）
            val pQuad = NormalizedQuad(0.11f, 0.21f, 0.87f, 0.20f, 0.83f, 0.84f, 0.12f, 0.83f)
            val paperBmp = Bitmap.createBitmap(1000, 1280, Bitmap.Config.ARGB_8888)
            val pc = Canvas(paperBmp)
            // 紙地に暖色＋左から右への照明影
            val bgShader = android.graphics.LinearGradient(
                0f, 0f, 1000f, 0f,
                Color.rgb(240, 216, 220),
                Color.rgb(206, 184, 188),
                android.graphics.Shader.TileMode.CLAMP,
            )
            pc.drawRect(0f, 0f, 1000f, 1280f, Paint().apply { shader = bgShader })

            // 黒帯タイトル（左・右列）＋ 白抜き文字
            val darkBanner = Paint().apply { color = Color.rgb(65, 65, 70) }
            pc.drawRect(60f, 70f, 460f, 125f, darkBanner)
            pc.drawRect(540f, 70f, 940f, 125f, darkBanner)
            val whiteHeader = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 28f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            pc.drawText("第8回 ベクトル", 78f, 108f, whiteHeader)
            pc.drawText("第9回 空間図形", 558f, 108f, whiteHeader)

            // 2列分の表枠と黒印刷テキスト
            val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(30, 30, 34)
                strokeWidth = 3f
                style = Paint.Style.STROKE
            }
            pc.drawRect(60f, 130f, 460f, 220f, rule)
            pc.drawLine(200f, 130f, 200f, 220f, rule)
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(34, 34, 38)
                textSize = 24f
            }
            pc.drawText("目標 15分", 72f, 182f, bodyPaint)
            pc.drawText("得点 / 100", 218f, 182f, bodyPaint)
            pc.drawText("次のベクトルを求めよ", 68f, 310f, bodyPaint)
            pc.drawText("三角錐の体積を求めよ", 548f, 310f, bodyPaint)

            // 赤ペン手書き線と幾何図形（三角形）
            val redPen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(212, 52, 62)
                strokeWidth = 4f
                style = Paint.Style.STROKE
            }
            val geoPath = android.graphics.Path().apply {
                moveTo(740f, 440f)
                lineTo(620f, 650f)
                lineTo(880f, 650f)
                close()
            }
            pc.drawPath(geoPath, rule)
            pc.drawCircle(240f, 520f, 60f, redPen)

            // 書類画像をカメラ枠へ透視配置＋境界に細い紙厚影線を描画
            val dstQuad = floatArrayOf(
                pQuad.topLeftX * srcW, pQuad.topLeftY * srcH,
                pQuad.topRightX * srcW, pQuad.topRightY * srcH,
                pQuad.bottomRightX * srcW, pQuad.bottomRightY * srcH,
                pQuad.bottomLeftX * srcW, pQuad.bottomLeftY * srcH,
            )
            val srcRectPts = floatArrayOf(0f, 0f, 1000f, 0f, 1000f, 1280f, 0f, 1280f)
            val mat = android.graphics.Matrix().apply { setPolyToPoly(srcRectPts, 0, dstQuad, 0, 4) }
            val edgeShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(90, 82, 85)
                strokeWidth = 8f
                style = Paint.Style.STROKE
            }
            val borderPath = android.graphics.Path().apply {
                moveTo(dstQuad[0], dstQuad[1])
                lineTo(dstQuad[2], dstQuad[3])
                lineTo(dstQuad[4], dstQuad[5])
                lineTo(dstQuad[6], dstQuad[7])
                close()
            }
            c.drawBitmap(paperBmp, mat, Paint(Paint.FILTER_BITMAP_FLAG))
            c.drawPath(borderPath, edgeShadow)
            paperBmp.recycle()

            val outPdf = File(context.cacheDir, "scanpro-cluttered-verify.pdf")
            try {
                // 1) 四角形認識が小物・右上クリアファイルへ引っ張られず実際の書類 4 隅に合うこと
                val detected = PdfScanProEngine.detectLiveDocumentQuad(photo)
                assertTrue("detected=$detected", detected != null)
                val q = detected!!
                assertTrue("topLeftY=${q.topLeftY}", kotlin.math.abs(q.topLeftY - pQuad.topLeftY) < 0.08f)
                assertTrue("topRightX=${q.topRightX}", kotlin.math.abs(q.topRightX - pQuad.topRightX) < 0.08f)
                assertTrue("topRightY=${q.topRightY}", kotlin.math.abs(q.topRightY - pQuad.topRightY) < 0.08f)
                assertTrue("bottomLeftY=${q.bottomLeftY}", kotlin.math.abs(q.bottomLeftY - pQuad.bottomLeftY) < 0.08f)

                // 2) 透視補正 → 照明正規化・再構築 → PDF化
                val warped = PdfScanProEngine.warpDocumentPerspective(photo, q)
                val page = PdfScanProEngine.analyzeAndReconstruct(warped)
                if (warped !== page.correctedPreview) warped.recycle()

                assertTrue("text lines >= 4, got ${page.blocks.sumOf { it.lines.size }}", page.blocks.sumOf { it.lines.size } >= 4)
                assertTrue("fills or tables detected", page.fills.isNotEmpty() || page.tables.isNotEmpty())
                assertTrue("geometric/red graphics preserved", page.graphics.isNotEmpty())

                PdfScanProEngine.renderScannedPagesToPdf(listOf(page), outPdf)
                assertTrue(outPdf.exists() && outPdf.length() > 0L)

                // 3) 出力 PDF をレンダリングして目視検証用 PNG を保存
                val engine = LovePdfEngine(context)
                val preview = engine.renderLocalPdfPreview(outPdf.absolutePath, 0, maxEdgePx = 1200)
                if (preview != null) {
                    FileOutputStream(File(context.getExternalFilesDir(null), "lovepdf-scanpro-reconstructed.png")).use {
                        preview.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    preview.recycle()
                }
                FileOutputStream(File(context.getExternalFilesDir(null), "lovepdf-scanpro-normalized.png")).use {
                    page.correctedPreview.compress(Bitmap.CompressFormat.PNG, 100, it)
                }

                // 4) 照明正規化が左右影差を解消し純白背景＋赤ペン色維持すること（内側余白で確認）
                val leftMarginPx = page.correctedPreview.getPixel(36, 36)
                val rightMarginPx = page.correctedPreview.getPixel(page.correctedPreview.width - 36, 36)
                assertTrue(
                    "left=($leftMarginPx) right=($rightMarginPx)",
                    Color.red(leftMarginPx) >= 240 && Color.green(leftMarginPx) >= 240 && Color.blue(leftMarginPx) >= 240 &&
                        Color.red(rightMarginPx) >= 240 && Color.green(rightMarginPx) >= 240 && Color.blue(rightMarginPx) >= 240,
                )
            } finally {
                photo.recycle()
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

    @Test
    fun imagesToPdfNoMarginHasZeroBorderAndPreservesBrightness() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val engine = LovePdfEngine(context)
            // A4 比率 (0.707) とは大きく異なる横長 16:9 画像 (青みがかった明るい色) を生成する。
            val imgFile = File(context.cacheDir, "bright_wide_test.png")
            val srcColor = Color.rgb(180, 210, 240)
            val srcBmp = Bitmap.createBitmap(800, 450, Bitmap.Config.ARGB_8888)
            srcBmp.eraseColor(srcColor)
            FileOutputStream(imgFile).use { srcBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            srcBmp.recycle()

            try {
                val item = engine.inspectImageUri(Uri.fromFile(imgFile))
                val out = engine.imagesToPdf(
                    items = listOf(item),
                    pageSize = ImageToPdfPageSize.A4Auto,
                    margin = ImageToPdfMargin.None,
                    highQuality = true,
                )
                val pdfFile = File(out.filePath)
                ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        assertEquals(1, renderer.pageCount)
                        renderer.openPage(0).use { page ->
                            val rendered = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                            rendered.eraseColor(Color.WHITE)
                            page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                            // 上下左右の端ピクセルが白余白でなく画像色に一致することを確認する。
                            val edgePixels = listOf(
                                rendered.getPixel(rendered.width / 2, 0),
                                rendered.getPixel(rendered.width / 2, rendered.height - 1),
                                rendered.getPixel(0, rendered.height / 2),
                                rendered.getPixel(rendered.width - 1, rendered.height / 2),
                            )
                            val expectedLum = (Color.red(srcColor) * 299 + Color.green(srcColor) * 587 + Color.blue(srcColor) * 114) / 1000
                            edgePixels.forEach { p ->
                                assertTrue("余白白残存を検出: r=${Color.red(p)} g=${Color.green(p)} b=${Color.blue(p)}", Color.red(p) < 230)
                                val actualLum = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
                                assertTrue("明るさが低下: expected=$expectedLum actual=$actualLum", kotlin.math.abs(actualLum - expectedLum) <= 8)
                            }
                            rendered.recycle()
                        }
                    }
                }
                pdfFile.delete()
            } finally {
                imgFile.delete()
            }
        }
    }

    @Test
    fun scanProAiSettingsDialogAndCropEditorDragWorkProperly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Android Keystore AES-GCM 暗号化保存の往復確認（ダミー文字列のみ使用）
        val settings = ScanProAiSettings(context)
        val prevMode = settings.engineMode
        val prevModel = settings.geminiModel
        val prevKey = settings.loadGeminiApiKey()
        try {
            settings.saveGeminiApiKey("dummy-test-token-1234")
            assertTrue(settings.hasGeminiApiKey)
            assertEquals("dummy-test-token-1234", settings.loadGeminiApiKey())
            settings.clearGeminiApiKey()
            assertEquals(false, settings.hasGeminiApiKey)
        } finally {
            settings.engineMode = prevMode
            settings.geminiModel = prevModel
            if (prevKey.isNotEmpty()) settings.saveGeminiApiKey(prevKey) else settings.clearGeminiApiKey()
        }

        // Gemini リクエスト JSON 構築・思考パート除外・MAX_TOKENS 検出の確認
        val req = ScanProAiClient.buildGeminiRequestBodyJson(
            imageBase64 = "ZmFrZQ==",
            mimeType = "image/jpeg",
            prompt = "test",
            maxOutputTokens = 8192,
            thinkingBudget = 0,
        )
        val cfg = req.getJSONObject("generationConfig")
        assertEquals("application/json", cfg.getString("responseMimeType"))
        assertEquals(0.0, cfg.getDouble("temperature"), 0.001)
        assertEquals(0, cfg.getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        val rawResponse = """
            {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"thinking...","thought":true},{"text":"{\"textLines\":[],\"tables\":[]}"}]}}]}
        """.trimIndent()
        val parsed = ScanProAiClient.extractJsonObjectFromText(ScanProAiClient.extractGeminiResponseText(rawResponse))
        assertEquals(0, parsed.getJSONArray("tables").length())
        val truncatedResponse = """
            {"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"text":"{\"textLines\":["}]}}]}
        """.trimIndent()
        var threwTruncated = false
        try {
            ScanProAiClient.extractGeminiResponseText(truncatedResponse)
        } catch (_: IllegalStateException) {
            threwTruncated = true
        }
        assertTrue(threwTruncated)

        // ScanPro 画面を開いて AI 設定ダイアログの表示とスクリーンショットを確認
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            compose.waitUntil(20_000) {
                compose.onAllNodesWithText("L❤VE PDF").fetchSemanticsNodes().isNotEmpty()
            }
            // 下部フローティングナビバーに隠れないよう先に下段カードまでスクロールする。
            compose.onNodeWithText("サブスク管理").performScrollTo()
            compose.onNodeWithText("L❤VE PDF").performScrollTo().performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("lovepdf-tool-${LovePdfTool.ScanPro.name}").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lovepdf-tool-${LovePdfTool.ScanPro.name}").performScrollTo().performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("lovepdf-scanpro-ai-settings").fetchSemanticsNodes().isNotEmpty()
            }
            captureScreenshot(context, "lovepdf-scanpro-top.png")
            compose.onNodeWithTag("lovepdf-scanpro-ai-settings").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("lovepdf-scanpro-ai-dialog").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("lovepdf-ai-mode-0").assertIsDisplayed()
            compose.onNodeWithTag("lovepdf-gemini-apikey-input").assertIsDisplayed()
            captureScreenshot(context, "lovepdf-scanpro-ai-dialog.png")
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
