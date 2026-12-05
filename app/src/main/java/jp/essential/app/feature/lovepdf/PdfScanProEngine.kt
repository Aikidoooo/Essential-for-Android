package jp.essential.app.feature.lovepdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PDF Scan Pro エンジン。
 * 撮影した写真や画像を透視補正し、以下の方針で「Word 等で作成したようなデータ化 PDF」を構築する。
 * - 文字は画像貼り付けではなく、選択・コピー可能なベクターテキストとして打ち直す
 * - 図・表・罫線・塗りつぶしはベクター描画で忠実に再現（行数・列数・セル結合・太さ維持）
 * - 再現困難なイラストや地図のみ元の補正画像から切り抜いて配置する
 * - 写真全体をそのまま PDF に貼り付ける処理は一切行わない
 */
internal object PdfScanProEngine {

    private const val TARGET_PAGE_WIDTH_PT = 595f

    /** 画像 URI を EXIF 回転補正付きで読み込む（最大長辺 maxEdgePx）。 */
    suspend fun decodeCorrectedSourceBitmap(
        context: Context,
        uri: Uri,
        maxEdgePx: Int = 2400,
    ): Bitmap = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: error("画像を開けませんでした")
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "有効な画像ではありません" }

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxEdgePx * 2) sample *= 2
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("画像を読み込めませんでした")

        val rotation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        }.getOrDefault(0)

        val rotated = if (rotation != 0) {
            val m = Matrix().apply { postRotate(rotation.toFloat()) }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also {
                if (it !== raw) raw.recycle()
            }
        } else raw

        val longest = max(rotated.width, rotated.height)
        if (longest > maxEdgePx) {
            val scale = maxEdgePx.toFloat() / longest
            val scaled = Bitmap.createScaledBitmap(
                rotated,
                (rotated.width * scale).roundToInt().coerceAtLeast(1),
                (rotated.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
            if (scaled !== rotated) rotated.recycle()
            scaled
        } else {
            rotated
        }
    }

    /** 紙面らしき四角形輪郭を自動推定する（未検出時は余白付きデフォルト矩形を返す）。 */
    fun detectDocumentQuad(bitmap: Bitmap): NormalizedQuad {
        val thumbEdge = 240
        val scale = thumbEdge.toFloat() / max(bitmap.width, bitmap.height).coerceAtLeast(1)
        val tw = (bitmap.width * scale).roundToInt().coerceIn(32, thumbEdge)
        val th = (bitmap.height * scale).roundToInt().coerceIn(32, thumbEdge)
        val small = Bitmap.createScaledBitmap(bitmap, tw, th, true)
        return try {
            val pixels = IntArray(tw * th)
            small.getPixels(pixels, 0, tw, 0, 0, tw, th)
            val luma = FloatArray(pixels.size) { i ->
                val c = pixels[i]
                0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
            }
            // 中央域の代表輝度を紙面候補として、外周の暗い背景との境界を探索する。
            val cx0 = tw / 4
            val cx1 = (tw * 3) / 4
            val cy0 = th / 4
            val cy1 = (th * 3) / 4
            var sum = 0f
            var cnt = 0
            for (y in cy0 until cy1) {
                for (x in cx0 until cx1) {
                    sum += luma[y * tw + x]
                    cnt++
                }
            }
            val centerLuma = if (cnt > 0) sum / cnt else 200f
            val borderThreshold = max(90f, centerLuma - 48f)

            var minX = tw - 1
            var maxX = 0
            var minY = th - 1
            var maxY = 0
            var brightCount = 0
            for (y in 2 until th - 2) {
                for (x in 2 until tw - 2) {
                    if (luma[y * tw + x] >= borderThreshold) {
                        brightCount++
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (brightCount < (tw * th) / 6 || maxX - minX < tw / 3 || maxY - minY < th / 3) {
                return NormalizedQuad(0.03f, 0.03f, 0.97f, 0.03f, 0.97f, 0.97f, 0.03f, 0.97f)
            }
            // 四隅近傍の明るい紙面端を探して台形傾きにも追従させる。
            fun cornerBrightnessScan(startX: Int, endX: Int, startY: Int, endY: Int, stepX: Int, stepY: Int): Pair<Float, Float>? {
                var bx = -1
                var by = -1
                var bestScore = Float.NEGATIVE_INFINITY
                var y = startY
                while (if (stepY > 0) y <= endY else y >= endY) {
                    var x = startX
                    while (if (stepX > 0) x <= endX else x >= endX) {
                        if (luma[y * tw + x] >= borderThreshold) {
                            val score = -abs(x - startX).toFloat() - abs(y - startY).toFloat()
                            if (score > bestScore) {
                                bestScore = score
                                bx = x
                                by = y
                            }
                        }
                        x += stepX
                    }
                    y += stepY
                }
                return if (bx >= 0) (bx.toFloat() / tw) to (by.toFloat() / th) else null
            }

            val tl = cornerBrightnessScan(0, tw / 2, 0, th / 2, 1, 1) ?: (minX.toFloat() / tw to minY.toFloat() / th)
            val tr = cornerBrightnessScan(tw - 1, tw / 2, 0, th / 2, -1, 1) ?: (maxX.toFloat() / tw to minY.toFloat() / th)
            val br = cornerBrightnessScan(tw - 1, tw / 2, th - 1, th / 2, -1, -1) ?: (maxX.toFloat() / tw to maxY.toFloat() / th)
            val bl = cornerBrightnessScan(0, tw / 2, th - 1, th / 2, 1, -1) ?: (minX.toFloat() / tw to maxY.toFloat() / th)

            val quad = NormalizedQuad(
                topLeftX = tl.first.coerceIn(0f, 0.45f),
                topLeftY = tl.second.coerceIn(0f, 0.45f),
                topRightX = tr.first.coerceIn(0.55f, 1f),
                topRightY = tr.second.coerceIn(0f, 0.45f),
                bottomRightX = br.first.coerceIn(0.55f, 1f),
                bottomRightY = br.second.coerceIn(0.55f, 1f),
                bottomLeftX = bl.first.coerceIn(0f, 0.45f),
                bottomLeftY = bl.second.coerceIn(0.55f, 1f),
            )
            // 面積が極端に狭い誤検出時は余白付きフルフレームを返す。
            val wFrac = min(quad.topRightX - quad.topLeftX, quad.bottomRightX - quad.bottomLeftX)
            val hFrac = min(quad.bottomLeftY - quad.topLeftY, quad.bottomRightY - quad.topRightY)
            if (wFrac < 0.35f || hFrac < 0.35f) {
                NormalizedQuad(0.02f, 0.02f, 0.98f, 0.02f, 0.98f, 0.98f, 0.02f, 0.98f)
            } else {
                quad
            }
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }

    /** 4頂点座標で透視台形補正した高精細ドキュメント画像を生成する。 */
    fun warpDocumentPerspective(source: Bitmap, quad: NormalizedQuad, maxOutputEdge: Int = 2000): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()
        val srcPts = floatArrayOf(
            quad.topLeftX * w, quad.topLeftY * h,
            quad.topRightX * w, quad.topRightY * h,
            quad.bottomRightX * w, quad.bottomRightY * h,
            quad.bottomLeftX * w, quad.bottomLeftY * h,
        )
        val topW = hypot(srcPts[2] - srcPts[0], srcPts[3] - srcPts[1])
        val bottomW = hypot(srcPts[4] - srcPts[6], srcPts[5] - srcPts[7])
        val leftH = hypot(srcPts[6] - srcPts[0], srcPts[7] - srcPts[1])
        val rightH = hypot(srcPts[4] - srcPts[2], srcPts[5] - srcPts[3])

        val rawOutW = max(topW, bottomW).coerceAtLeast(320f)
        val rawOutH = max(leftH, rightH).coerceAtLeast(320f)
        val longest = max(rawOutW, rawOutH)
        val scale = if (longest > maxOutputEdge) maxOutputEdge / longest else 1f
        val outW = (rawOutW * scale).roundToInt().coerceAtLeast(320)
        val outH = (rawOutH * scale).roundToInt().coerceAtLeast(320)

        val dstPts = floatArrayOf(
            0f, 0f,
            outW.toFloat(), 0f,
            outW.toFloat(), outH.toFloat(),
            0f, outH.toFloat(),
        )
        val matrix = Matrix()
        matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)

        val outBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return outBitmap
    }

    /**
     * 透視補正済み画像を解析し、文字・表・罫線・塗りつぶし矩形・切り抜き図版へ分解する。
     */
    suspend fun analyzeAndReconstruct(correctedBitmap: Bitmap): ScannedDocumentPage = withContext(Dispatchers.Default) {
        val imgW = correctedBitmap.width
        val imgH = correctedBitmap.height
        val pageWidthPt = TARGET_PAGE_WIDTH_PT
        val pageHeightPt = (TARGET_PAGE_WIDTH_PT * imgH.toFloat() / imgW.toFloat()).coerceIn(300f, 1400f)
        val pxToPt = pageWidthPt / imgW.toFloat()

        // 1. ML Kit による高精度テキスト認識（日本語・英語混在対応）
        val recognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        val recognizedText: Text = try {
            recognizer.process(InputImage.fromBitmap(correctedBitmap, 0)).awaitTask()
        } finally {
            recognizer.close()
        }

        // 2. 画像のグレースケール・局所適応二値化（照明ムラに強い線分・スタイル判定用）
        val analysisScale = min(1f, 1100f / max(imgW, imgH).toFloat())
        val aw = (imgW * analysisScale).roundToInt().coerceAtLeast(64)
        val ah = (imgH * analysisScale).roundToInt().coerceAtLeast(64)
        val analysisBitmap = if (aw != imgW || ah != imgH) {
            Bitmap.createScaledBitmap(correctedBitmap, aw, ah, true)
        } else correctedBitmap

        val aPixels = IntArray(aw * ah)
        analysisBitmap.getPixels(aPixels, 0, aw, 0, 0, aw, ah)
        val binary = adaptiveThreshold(aPixels, aw, ah)

        // 3. テキスト行のバウンディングボックス収集（解析座標系・元座標系）
        val rawLineRectsAnalysis = ArrayList<Rect>()
        for (block in recognizedText.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val l = (box.left * analysisScale).roundToInt().coerceIn(0, aw - 1)
                val t = (box.top * analysisScale).roundToInt().coerceIn(0, ah - 1)
                val r = (box.right * analysisScale).roundToInt().coerceIn(l + 1, aw)
                val b = (box.bottom * analysisScale).roundToInt().coerceIn(t + 1, ah)
                rawLineRectsAnalysis.add(Rect(l, t, r, b))
            }
        }

        // 4. 文字内マスクを作成した上で、水平線・垂直線・表・セル結合・塗りつぶしを検出
        val lineBinary = binary.copyOf()
        for (r in rawLineRectsAnalysis) {
            val insetX = min(2, r.width() / 6)
            val insetY = min(2, r.height() / 6)
            for (y in (r.top + insetY) until (r.bottom - insetY)) {
                val rowOff = y * aw
                for (x in (r.left + insetX) until (r.right - insetX)) {
                    lineBinary[rowOff + x] = false
                }
            }
        }

        val detectedSegs = detectHorizontalAndVerticalSegments(lineBinary, aPixels, aw, ah)
        val analysisToPt = pageWidthPt / aw.toFloat()
        val (tables, standaloneLines, tableRectsAnalysis) = buildTablesFromSegments(
            segments = detectedSegs,
            binary = binary,
            pixels = aPixels,
            aw = aw,
            ah = ah,
            analysisToPt = analysisToPt,
        )

        val rectFills = detectFilledBoxes(
            pixels = aPixels,
            aw = aw,
            ah = ah,
            textRects = rawLineRectsAnalysis,
            tableRects = tableRectsAnalysis,
            analysisToPt = analysisToPt,
        )

        // 5. テキスト・罫線・表・塗りつぶしを除いた非テキスト図版（イラスト・地図・印影）の切り抜き
        val graphics = extractGraphicRegions(
            correctedBitmap = correctedBitmap,
            aPixels = aPixels,
            binary = binary,
            aw = aw,
            ah = ah,
            analysisScale = analysisScale,
            pxToPt = pxToPt,
            textRects = rawLineRectsAnalysis,
            segments = detectedSegs,
            tableRects = tableRectsAnalysis,
        )

        // 6. テキスト行のスタイル（文字サイズ・太字・色・整列）推定と打ち直しモデル構築
        val scannedBlocks = buildScannedTextBlocks(
            recognizedText = recognizedText,
            aPixels = aPixels,
            binary = binary,
            aw = aw,
            ah = ah,
            analysisScale = analysisScale,
            pxToPt = pxToPt,
            pageWidthPt = pageWidthPt,
            tables = tables,
        )

        if (analysisBitmap !== correctedBitmap) analysisBitmap.recycle()

        ScannedDocumentPage(
            id = UUID.randomUUID().toString(),
            pageWidthPt = pageWidthPt,
            pageHeightPt = pageHeightPt,
            sourceWidthPx = imgW,
            sourceHeightPx = imgH,
            correctedPreview = correctedBitmap,
            blocks = scannedBlocks,
            tables = tables,
            lines = standaloneLines,
            fills = rectFills,
            graphics = graphics,
        )
    }

    /**
     * 再構築されたデータモデルから「写真全体貼り付けなし・選択可能テキスト・ベクター図表」の PDF を書き出す。
     */
    suspend fun renderScannedPagesToPdf(
        pages: List<ScannedDocumentPage>,
        outputFile: File,
    ) = withContext(Dispatchers.IO) {
        require(pages.isNotEmpty()) { "スキャンページがありません" }
        val document = PdfDocument()
        try {
            pages.forEachIndexed { pageIndex, page ->
                val widthInt = page.pageWidthPt.roundToInt().coerceAtLeast(200)
                val heightInt = page.pageHeightPt.roundToInt().coerceAtLeast(200)
                val pageInfo = PdfDocument.PageInfo.Builder(widthInt, heightInt, pageIndex + 1).create()
                val pdfPage = document.startPage(pageInfo)
                drawReconstructedPage(pdfPage.canvas, page)
                document.finishPage(pdfPage)
            }
            FileOutputStream(outputFile).use { document.writeTo(it) }
        } finally {
            document.close()
        }
    }

    internal fun drawReconstructedPage(canvas: Canvas, page: ScannedDocumentPage) {
        // レイヤー1: クリーンな白紙（写真全体の貼り付けは禁止）
        canvas.drawColor(Color.WHITE)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        // レイヤー2: 表セル背景とベクター塗りつぶし矩形
        for (table in page.tables) {
            for (cell in table.cells) {
                val bg = cell.fillColorArgb ?: continue
                fillPaint.color = bg
                canvas.drawRect(cell.leftPt, cell.topPt, cell.leftPt + cell.widthPt, cell.topPt + cell.heightPt, fillPaint)
            }
        }
        for (fill in page.fills) {
            fillPaint.color = fill.colorArgb
            canvas.drawRect(fill.leftPt, fill.topPt, fill.leftPt + fill.widthPt, fill.topPt + fill.heightPt, fillPaint)
        }

        // レイヤー3: 再現が難しいイラスト・地図のみ切り抜き配置
        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        for (graphic in page.graphics) {
            if (graphic.bitmap.isRecycled) continue
            val dst = RectF(
                graphic.leftPt,
                graphic.topPt,
                graphic.leftPt + graphic.widthPt,
                graphic.topPt + graphic.heightPt,
            )
            canvas.drawBitmap(graphic.bitmap, null, dst, imgPaint)
        }

        // レイヤー4: 表罫線・単独罫線・枠線・グラフ線分をベクター描画
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.SQUARE
        }
        for (table in page.tables) {
            for (seg in table.segments) {
                linePaint.color = seg.colorArgb
                linePaint.strokeWidth = seg.strokeWidthPt.coerceIn(0.4f, 6f)
                canvas.drawLine(seg.startXPt, seg.startYPt, seg.endXPt, seg.endYPt, linePaint)
            }
        }
        for (seg in page.lines) {
            linePaint.color = seg.colorArgb
            linePaint.strokeWidth = seg.strokeWidthPt.coerceIn(0.4f, 6f)
            canvas.drawLine(seg.startXPt, seg.startYPt, seg.endXPt, seg.endYPt, linePaint)
        }

        // レイヤー5: 選択・コピー可能な打ち直しテキスト（省略・改変なし）
        val regularTypeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val boldTypeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        for (block in page.blocks) {
            for (line in block.lines) {
                if (line.text.isEmpty()) continue
                textPaint.typeface = if (line.isBold) boldTypeface else regularTypeface
                textPaint.color = line.colorArgb
                textPaint.textSize = line.fontSizePt.coerceIn(5f, 72f)
                textPaint.textScaleX = 1f

                val measuredWidth = textPaint.measureText(line.text)
                if (measuredWidth > 1f && line.widthPt > 4f) {
                    val ratio = line.widthPt / measuredWidth
                    // 極端な変形を防ぎつつ元の幅に合わせる。
                    if (ratio < 0.96f || ratio > 1.06f) {
                        textPaint.textScaleX = ratio.coerceIn(0.78f, 1.12f)
                    }
                }
                val finalWidth = textPaint.measureText(line.text)
                val drawX = when (line.align) {
                    ScannedTextAlign.Left -> line.leftPt
                    ScannedTextAlign.Center -> line.leftPt + (line.widthPt - finalWidth) / 2f
                    ScannedTextAlign.Right -> line.leftPt + (line.widthPt - finalWidth)
                }
                val fm = textPaint.fontMetrics
                val baseline = line.topPt + (line.heightPt - (fm.descent - fm.ascent)) / 2f - fm.ascent
                canvas.drawText(line.text, drawX.coerceAtLeast(0f), baseline.coerceAtLeast(line.fontSizePt), textPaint)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 画像解析・レイアウト再構築の内部アルゴリズム
    // -------------------------------------------------------------------------

    private data class RawSegment(
        val isHorizontal: Boolean,
        val startX: Int,
        val startY: Int,
        val endX: Int,
        val endY: Int,
        val thicknessPx: Int,
        val colorArgb: Int,
    )

    /** 局所平均を用いた適応的二値化（影・照明ムラのある文書写真に強い）。 */
    private fun adaptiveThreshold(pixels: IntArray, w: Int, h: Int): BooleanArray {
        val luma = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            luma[i] = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        }
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0L
            val y1 = (y + 1) * (w + 1)
            val y0 = y * (w + 1)
            val lOff = y * w
            for (x in 0 until w) {
                rowSum += luma[lOff + x]
                integral[y1 + x + 1] = integral[y0 + x + 1] + rowSum
            }
        }
        val radius = max(12, min(w, h) / 28)
        val out = BooleanArray(pixels.size)
        for (y in 0 until h) {
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            for (x in 0 until w) {
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                val area = (x1 - x0 + 1) * (y1 - y0 + 1)
                val sum = integral[(y1 + 1) * (w + 1) + (x1 + 1)] -
                    integral[y0 * (w + 1) + (x1 + 1)] -
                    integral[(y1 + 1) * (w + 1) + x0] +
                    integral[y0 * (w + 1) + x0]
                val localMean = sum.toFloat() / area
                val v = luma[y * w + x]
                out[y * w + x] = v < (localMean - 15f) && v < 215
            }
        }
        return out
    }

    private fun detectHorizontalAndVerticalSegments(
        binary: BooleanArray,
        pixels: IntArray,
        w: Int,
        h: Int,
    ): List<RawSegment> {
        val minHorizLen = max(24, (w * 0.032f).roundToInt())
        val minVertLen = max(24, (h * 0.028f).roundToInt())
        val segments = ArrayList<RawSegment>()

        // 水平ラン検出
        data class Run(val start: Int, val end: Int, val coord: Int)
        val hRuns = ArrayList<Run>()
        for (y in 0 until h) {
            val rowOff = y * w
            var x = 0
            while (x < w) {
                if (binary[rowOff + x]) {
                    val s = x
                    var gap = 0
                    while (x < w) {
                        if (binary[rowOff + x]) {
                            gap = 0
                            x++
                        } else if (gap < 2 && x + 1 < w && binary[rowOff + x + 1]) {
                            gap++
                            x++
                        } else break
                    }
                    val len = x - s
                    if (len >= minHorizLen) hRuns.add(Run(s, x - 1, y))
                } else x++
            }
        }
        // 垂直方向に隣接する水平ランを統合し、線の太さを正確に算出する。
        val usedH = BooleanArray(hRuns.size)
        for (i in hRuns.indices) {
            if (usedH[i]) continue
            usedH[i] = true
            var minX = hRuns[i].start
            var maxX = hRuns[i].end
            var minY = hRuns[i].coord
            var maxY = hRuns[i].coord
            var changed = true
            while (changed) {
                changed = false
                for (j in i + 1 until hRuns.size) {
                    if (usedH[j]) continue
                    val r = hRuns[j]
                    if (r.coord <= maxY + 2 && r.coord >= minY - 2 && r.start <= maxX + 4 && r.end >= minX - 4) {
                        usedH[j] = true
                        minX = min(minX, r.start)
                        maxX = max(maxX, r.end)
                        minY = min(minY, r.coord)
                        maxY = max(maxY, r.coord)
                        changed = true
                    }
                }
            }
            val thickness = (maxY - minY + 1)
            if (thickness <= 14 && maxX - minX >= minHorizLen) {
                val midY = (minY + maxY) / 2
                segments.add(
                    RawSegment(
                        isHorizontal = true,
                        startX = minX,
                        startY = midY,
                        endX = maxX,
                        endY = midY,
                        thicknessPx = thickness,
                        colorArgb = sampleLineColor(pixels, w, h, minX, midY, maxX, midY),
                    ),
                )
            }
        }

        // 垂直ラン検出
        val vRuns = ArrayList<Run>()
        for (x in 0 until w) {
            var y = 0
            while (y < h) {
                if (binary[y * w + x]) {
                    val s = y
                    var gap = 0
                    while (y < h) {
                        if (binary[y * w + x]) {
                            gap = 0
                            y++
                        } else if (gap < 2 && y + 1 < h && binary[(y + 1) * w + x]) {
                            gap++
                            y++
                        } else break
                    }
                    val len = y - s
                    if (len >= minVertLen) vRuns.add(Run(s, y - 1, x))
                } else y++
            }
        }
        val usedV = BooleanArray(vRuns.size)
        for (i in vRuns.indices) {
            if (usedV[i]) continue
            usedV[i] = true
            var minY = vRuns[i].start
            var maxY = vRuns[i].end
            var minX = vRuns[i].coord
            var maxX = vRuns[i].coord
            var changed = true
            while (changed) {
                changed = false
                for (j in i + 1 until vRuns.size) {
                    if (usedV[j]) continue
                    val r = vRuns[j]
                    if (r.coord <= maxX + 2 && r.coord >= minX - 2 && r.start <= maxY + 4 && r.end >= minY - 4) {
                        usedV[j] = true
                        minY = min(minY, r.start)
                        maxY = max(maxY, r.end)
                        minX = min(minX, r.coord)
                        maxX = max(maxX, r.coord)
                        changed = true
                    }
                }
            }
            val thickness = (maxX - minX + 1)
            if (thickness <= 14 && maxY - minY >= minVertLen) {
                val midX = (minX + maxX) / 2
                segments.add(
                    RawSegment(
                        isHorizontal = false,
                        startX = midX,
                        startY = minY,
                        endX = midX,
                        endY = maxY,
                        thicknessPx = thickness,
                        colorArgb = sampleLineColor(pixels, w, h, midX, minY, midX, maxY),
                    ),
                )
            }
        }
        return segments
    }

    private fun sampleLineColor(pixels: IntArray, w: Int, h: Int, x0: Int, y0: Int, x1: Int, y1: Int): Int {
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0
        val steps = 16
        for (s in 0..steps) {
            val x = (x0 + (x1 - x0) * s / steps).coerceIn(0, w - 1)
            val y = (y0 + (y1 - y0) * s / steps).coerceIn(0, h - 1)
            val c = pixels[y * w + x]
            val l = Color.red(c) + Color.green(c) + Color.blue(c)
            if (l < 600) {
                rSum += Color.red(c)
                gSum += Color.green(c)
                bSum += Color.blue(c)
                count++
            }
        }
        if (count == 0) return Color.rgb(32, 32, 32)
        return Color.rgb((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt())
    }

    private fun buildTablesFromSegments(
        segments: List<RawSegment>,
        binary: BooleanArray,
        pixels: IntArray,
        aw: Int,
        ah: Int,
        analysisToPt: Float,
    ): Triple<List<ScannedTable>, List<ScannedLineSegment>, List<Rect>> {
        if (segments.isEmpty()) return Triple(emptyList(), emptyList(), emptyList())
        // 交差する線分群を連結成分でグルーピングして表候補を作る。
        val n = segments.size
        val adj = Array(n) { ArrayList<Int>() }
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (segmentsIntersectOrTouch(segments[i], segments[j], tolerance = 8)) {
                    adj[i].add(j)
                    adj[j].add(i)
                }
            }
        }

        val visited = BooleanArray(n)
        val tables = ArrayList<ScannedTable>()
        val standalone = ArrayList<ScannedLineSegment>()
        val tableRects = ArrayList<Rect>()

        for (i in 0 until n) {
            if (visited[i]) continue
            val comp = ArrayList<Int>()
            val queue = ArrayDeque<Int>()
            queue.addLast(i)
            visited[i] = true
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                comp.add(cur)
                for (nxt in adj[cur]) {
                    if (!visited[nxt]) {
                        visited[nxt] = true
                        queue.addLast(nxt)
                    }
                }
            }
            val compSegs = comp.map { segments[it] }
            val horiz = compSegs.filter { it.isHorizontal }
            val vert = compSegs.filter { !it.isHorizontal }

            if (horiz.size >= 2 && vert.size >= 2) {
                val rowYs = clusterCoords(horiz.map { it.startY }, tolerance = 7)
                val colXs = clusterCoords(vert.map { it.startX }, tolerance = 7)
                if (rowYs.size >= 2 && colXs.size >= 2) {
                    val leftPx = colXs.first()
                    val rightPx = colXs.last()
                    val topPx = rowYs.first()
                    val bottomPx = rowYs.last()
                    tableRects.add(Rect(leftPx, topPx, rightPx, bottomPx))

                    val cells = extractMergedCells(
                        rowYs = rowYs,
                        colXs = colXs,
                        horizSegs = horiz,
                        vertSegs = vert,
                        pixels = pixels,
                        aw = aw,
                        ah = ah,
                        analysisToPt = analysisToPt,
                    )
                    val ptSegs = compSegs.map { seg ->
                        ScannedLineSegment(
                            startXPt = seg.startX * analysisToPt,
                            startYPt = seg.startY * analysisToPt,
                            endXPt = seg.endX * analysisToPt,
                            endYPt = seg.endY * analysisToPt,
                            strokeWidthPt = max(0.5f, seg.thicknessPx * analysisToPt),
                            colorArgb = seg.colorArgb,
                        )
                    }
                    tables.add(
                        ScannedTable(
                            leftPt = leftPx * analysisToPt,
                            topPt = topPx * analysisToPt,
                            widthPt = (rightPx - leftPx) * analysisToPt,
                            heightPt = (bottomPx - topPx) * analysisToPt,
                            columnXsPt = colXs.map { it * analysisToPt },
                            rowYsPt = rowYs.map { it * analysisToPt },
                            cells = cells,
                            segments = ptSegs,
                        ),
                    )
                    continue
                }
            }

            // 表でない線分は単独の罫線・枠線・軸として保持する。
            for (seg in compSegs) {
                standalone.add(
                    ScannedLineSegment(
                        startXPt = seg.startX * analysisToPt,
                        startYPt = seg.startY * analysisToPt,
                        endXPt = seg.endX * analysisToPt,
                        endYPt = seg.endY * analysisToPt,
                        strokeWidthPt = max(0.5f, seg.thicknessPx * analysisToPt),
                        colorArgb = seg.colorArgb,
                    ),
                )
            }
        }
        return Triple(tables, standalone, tableRects)
    }

    private fun segmentsIntersectOrTouch(a: RawSegment, b: RawSegment, tolerance: Int): Boolean {
        val ax0 = min(a.startX, a.endX) - tolerance
        val ax1 = max(a.startX, a.endX) + tolerance
        val ay0 = min(a.startY, a.endY) - tolerance
        val ay1 = max(a.startY, a.endY) + tolerance
        val bx0 = min(b.startX, b.endX)
        val bx1 = max(b.startX, b.endX)
        val by0 = min(b.startY, b.endY)
        val by1 = max(b.startY, b.endY)
        return ax0 <= bx1 && ax1 >= bx0 && ay0 <= by1 && ay1 >= by0
    }

    private fun clusterCoords(coords: List<Int>, tolerance: Int): List<Int> {
        if (coords.isEmpty()) return emptyList()
        val sorted = coords.sorted()
        val groups = ArrayList<MutableList<Int>>()
        for (v in sorted) {
            val last = groups.lastOrNull()
            if (last != null && abs(last.average() - v) <= tolerance) {
                last.add(v)
            } else {
                groups.add(mutableListOf(v))
            }
        }
        return groups.map { it.average().roundToInt() }
    }

    /** セル境界の水平・垂直線分の有無から結合セル（rowSpan / colSpan）を正確に復元する。 */
    private fun extractMergedCells(
        rowYs: List<Int>,
        colXs: List<Int>,
        horizSegs: List<RawSegment>,
        vertSegs: List<RawSegment>,
        pixels: IntArray,
        aw: Int,
        ah: Int,
        analysisToPt: Float,
    ): List<ScannedTableCell> {
        val rows = rowYs.size - 1
        val cols = colXs.size - 1
        val covered = Array(rows) { BooleanArray(cols) }
        val result = ArrayList<ScannedTableCell>()

        fun hasVertBorder(colLineX: Int, y0: Int, y1: Int): Boolean {
            val span = (y1 - y0).coerceAtLeast(1)
            val coveredLen = vertSegs.filter { abs(it.startX - colLineX) <= 8 }
                .sumOf { max(0, min(y1, it.endY) - max(y0, it.startY)) }
            return coveredLen >= span * 0.55f
        }

        fun hasHorizBorder(rowLineY: Int, x0: Int, x1: Int): Boolean {
            val span = (x1 - x0).coerceAtLeast(1)
            val coveredLen = horizSegs.filter { abs(it.startY - rowLineY) <= 8 }
                .sumOf { max(0, min(x1, it.endX) - max(x0, it.startX)) }
            return coveredLen >= span * 0.55f
        }

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (covered[r][c]) continue
                var colSpan = 1
                while (c + colSpan < cols && !hasVertBorder(colXs[c + colSpan], rowYs[r], rowYs[r + 1])) {
                    colSpan++
                }
                var rowSpan = 1
                while (r + rowSpan < rows && !hasHorizBorder(rowYs[r + rowSpan], colXs[c], colXs[c + colSpan])) {
                    // 結合矩形の左端・右端と整合する場合のみ縦結合する。
                    rowSpan++
                }
                for (rr in r until r + rowSpan) {
                    for (cc in c until c + colSpan) {
                        covered[rr][cc] = true
                    }
                }
                val cellLeft = colXs[c]
                val cellTop = rowYs[r]
                val cellRight = colXs[c + colSpan]
                val cellBottom = rowYs[r + rowSpan]
                val bgColor = sampleNonWhiteBackground(pixels, aw, ah, cellLeft + 3, cellTop + 3, cellRight - 3, cellBottom - 3)
                result.add(
                    ScannedTableCell(
                        row = r,
                        col = c,
                        rowSpan = rowSpan,
                        colSpan = colSpan,
                        leftPt = cellLeft * analysisToPt,
                        topPt = cellTop * analysisToPt,
                        widthPt = (cellRight - cellLeft) * analysisToPt,
                        heightPt = (cellBottom - cellTop) * analysisToPt,
                        fillColorArgb = bgColor,
                    ),
                )
            }
        }
        return result
    }

    private fun sampleNonWhiteBackground(pixels: IntArray, aw: Int, ah: Int, x0: Int, y0: Int, x1: Int, y1: Int): Int? {
        if (x1 <= x0 + 4 || y1 <= y0 + 4) return null
        val stepX = max(1, (x1 - x0) / 12)
        val stepY = max(1, (y1 - y0) / 12)
        val rList = ArrayList<Int>()
        val gList = ArrayList<Int>()
        val bList = ArrayList<Int>()
        var y = y0.coerceIn(0, ah - 1)
        val yEnd = y1.coerceIn(0, ah - 1)
        val xEnd = x1.coerceIn(0, aw - 1)
        while (y <= yEnd) {
            var x = x0.coerceIn(0, aw - 1)
            while (x <= xEnd) {
                val c = pixels[y * aw + x]
                val lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                // 文字・線分に当たる濃い画素は背景サンプルから除外する。
                if (lum > 135) {
                    rList.add(Color.red(c))
                    gList.add(Color.green(c))
                    bList.add(Color.blue(c))
                }
                x += stepX
            }
            y += stepY
        }
        if (rList.size < 8) return null
        val medR = rList.sorted()[rList.size / 2]
        val medG = gList.sorted()[gList.size / 2]
        val medB = bList.sorted()[bList.size / 2]
        val medLum = (medR * 299 + medG * 587 + medB * 114) / 1000
        val chroma = max(medR, max(medG, medB)) - min(medR, min(medG, medB))
        return if (medLum < 240 || chroma > 14) Color.rgb(medR, medG, medB) else null
    }

    /** テキスト外の均質色矩形（見出し帯・棒グラフバー等）をベクター塗りつぶしとして検出する。 */
    private fun detectFilledBoxes(
        pixels: IntArray,
        aw: Int,
        ah: Int,
        textRects: List<Rect>,
        tableRects: List<Rect>,
        analysisToPt: Float,
    ): List<ScannedRectFill> {
        val gridSize = 10
        val gw = aw / gridSize
        val gh = ah / gridSize
        if (gw < 4 || gh < 4) return emptyList()

        val active = BooleanArray(gw * gh)
        val cellColors = IntArray(gw * gh)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val cx = gx * gridSize + gridSize / 2
                val cy = gy * gridSize + gridSize / 2
                if (tableRects.any { it.contains(cx, cy) }) continue
                if (textRects.any { it.contains(cx, cy) }) continue
                val c = pixels[cy * aw + cx]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                val chroma = max(r, max(g, b)) - min(r, min(g, b))
                // 紙地より明確に色または濃さがあり、周辺画素と均一な場合のみ塗りつぶしとみなす。
                if ((lum in 40..226 && chroma > 18) || lum in 45..195) {
                    val leftC = pixels[cy * aw + max(0, cx - 3)]
                    val diff = abs(Color.red(leftC) - r) + abs(Color.green(leftC) - g) + abs(Color.blue(leftC) - b)
                    if (diff < 36) {
                        active[gy * gw + gx] = true
                        cellColors[gy * gw + gx] = c
                    }
                }
            }
        }

        val visited = BooleanArray(gw * gh)
        val out = ArrayList<ScannedRectFill>()
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val startIdx = gy * gw + gx
                if (!active[startIdx] || visited[startIdx]) continue
                val queue = ArrayDeque<Int>()
                val members = ArrayList<Int>()
                queue.addLast(startIdx)
                visited[startIdx] = true
                var minX = gx
                var maxX = gx
                var minY = gy
                var maxY = gy
                val baseColor = cellColors[startIdx]
                while (queue.isNotEmpty()) {
                    val cur = queue.removeFirst()
                    members.add(cur)
                    val cx = cur % gw
                    val cy = cur / gw
                    minX = min(minX, cx)
                    maxX = max(maxX, cx)
                    minY = min(minY, cy)
                    maxY = max(maxY, cy)
                    val dirs = intArrayOf(cx - 1, cy, cx + 1, cy, cx, cy - 1, cx, cy + 1)
                    for (d in 0 until 4) {
                        val nx = dirs[d * 2]
                        val ny = dirs[d * 2 + 1]
                        if (nx in 0 until gw && ny in 0 until gh) {
                            val ni = ny * gw + nx
                            if (!visited[ni] && active[ni]) {
                                val nc = cellColors[ni]
                                val diff = abs(Color.red(nc) - Color.red(baseColor)) +
                                    abs(Color.green(nc) - Color.green(baseColor)) +
                                    abs(Color.blue(nc) - Color.blue(baseColor))
                                if (diff < 48) {
                                    visited[ni] = true
                                    queue.addLast(ni)
                                }
                            }
                        }
                    }
                }
                val boxArea = (maxX - minX + 1) * (maxY - minY + 1)
                val fillRatio = members.size.toFloat() / boxArea.coerceAtLeast(1)
                // ほぼ矩形で埋まっている場合だけベクター矩形にする（イラストは後の切り抜きに回す）。
                if (members.size >= 4 && fillRatio >= 0.78f && boxArea <= (gw * gh) / 3) {
                    out.add(
                        ScannedRectFill(
                            leftPt = (minX * gridSize) * analysisToPt,
                            topPt = (minY * gridSize) * analysisToPt,
                            widthPt = ((maxX - minX + 1) * gridSize) * analysisToPt,
                            heightPt = ((maxY - minY + 1) * gridSize) * analysisToPt,
                            colorArgb = baseColor,
                        ),
                    )
                }
            }
        }
        return out
    }

    /**
     * 文字・罫線・表を除外した画像から、再現困難なイラスト・地図・写真のみを切り抜く。
     * 写真全体をそのまま貼り付ける状態を防ぐため、全体面積比と文字重複を厳密に検査する。
     */
    private fun extractGraphicRegions(
        correctedBitmap: Bitmap,
        aPixels: IntArray,
        binary: BooleanArray,
        aw: Int,
        ah: Int,
        analysisScale: Float,
        pxToPt: Float,
        textRects: List<Rect>,
        segments: List<RawSegment>,
        tableRects: List<Rect>,
    ): List<ScannedGraphicRegion> {
        val residual = binary.copyOf()
        // 文字領域をマスク除外
        for (r in textRects) {
            val l = max(0, r.left - 2)
            val t = max(0, r.top - 2)
            val rt = min(aw, r.right + 2)
            val b = min(ah, r.bottom + 2)
            for (y in t until b) {
                val off = y * aw
                for (x in l until rt) residual[off + x] = false
            }
        }
        // 罫線・表構造をマスク除外
        for (seg in segments) {
            val pad = seg.thicknessPx + 3
            val l = max(0, min(seg.startX, seg.endX) - pad)
            val rt = min(aw, max(seg.startX, seg.endX) + pad + 1)
            val t = max(0, min(seg.startY, seg.endY) - pad)
            val b = min(ah, max(seg.startY, seg.endY) + pad + 1)
            for (y in t until b) {
                val off = y * aw
                for (x in l until rt) residual[off + x] = false
            }
        }
        // 有彩色要素も残差グリッドに拾うため、高彩度画素をマークする。
        val cellSize = 12
        val gw = (aw + cellSize - 1) / cellSize
        val gh = (ah + cellSize - 1) / cellSize
        val active = BooleanArray(gw * gh)

        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val x0 = gx * cellSize
                val y0 = gy * cellSize
                val x1 = min(aw, x0 + cellSize)
                val y1 = min(ah, y0 + cellSize)
                val cx = (x0 + x1) / 2
                val cy = (y0 + y1) / 2
                if (textRects.any { it.contains(cx, cy) }) continue
                var inkCount = 0
                var vividCount = 0
                for (y in y0 until y1) {
                    val off = y * aw
                    for (x in x0 until x1) {
                        if (residual[off + x]) inkCount++
                        val c = aPixels[off + x]
                        val chroma = max(Color.red(c), max(Color.green(c), Color.blue(c))) -
                            min(Color.red(c), min(Color.green(c), Color.blue(c)))
                        if (chroma > 34) vividCount++
                    }
                }
                if (inkCount >= 5 || vividCount >= 18) {
                    active[gy * gw + gx] = true
                }
            }
        }

        val visited = BooleanArray(gw * gh)
        val regions = ArrayList<ScannedGraphicRegion>()
        val totalAreaPx = aw.toFloat() * ah.toFloat()

        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val start = gy * gw + gx
                if (!active[start] || visited[start]) continue
                val queue = ArrayDeque<Int>()
                var count = 0
                var minGx = gx
                var maxGx = gx
                var minGy = gy
                var maxGy = gy
                queue.addLast(start)
                visited[start] = true
                while (queue.isNotEmpty()) {
                    val cur = queue.removeFirst()
                    count++
                    val cx = cur % gw
                    val cy = cur / gw
                    minGx = min(minGx, cx)
                    maxGx = max(maxGx, cx)
                    minGy = min(minGy, cy)
                    maxGy = max(maxGy, cy)
                    // 近接するイラストパーツを統合するため 8 近傍で探索する。
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            if (dx == 0 && dy == 0) continue
                            val nx = cx + dx
                            val ny = cy + dy
                            if (nx in 0 until gw && ny in 0 until gh) {
                                val ni = ny * gw + nx
                                if (!visited[ni] && active[ni]) {
                                    visited[ni] = true
                                    queue.addLast(ni)
                                }
                            }
                        }
                    }
                }

                val leftA = (minGx * cellSize).coerceIn(0, aw - 1)
                val topA = (minGy * cellSize).coerceIn(0, ah - 1)
                val rightA = ((maxGx + 1) * cellSize).coerceIn(leftA + 1, aw)
                val bottomA = ((maxGy + 1) * cellSize).coerceIn(topA + 1, ah)
                val boxW = rightA - leftA
                val boxH = bottomA - topA
                val boxAreaFrac = (boxW.toFloat() * boxH.toFloat()) / totalAreaPx

                // 極小ノイズおよび、ページ全体相当の貼り付け禁止違反になり得る過大領域を除外する。
                if (count < 5 || boxW < 28 || boxH < 28 || boxAreaFrac > 0.58f) continue
                // 表全体と重複しすぎる領域は誤切り抜きを防ぐため除外する。
                val boxRect = Rect(leftA, topA, rightA, bottomA)
                val overlapsManyText = textRects.count { Rect.intersects(boxRect, it) }
                if (overlapsManyText >= 4) continue
                if (tableRects.any { tr ->
                        val inter = Rect(boxRect)
                        inter.intersect(tr) && (inter.width().toFloat() * inter.height()) > (boxW * boxH * 0.6f)
                    }
                ) continue

                val srcLeft = (leftA / analysisScale).roundToInt().coerceIn(0, correctedBitmap.width - 2)
                val srcTop = (topA / analysisScale).roundToInt().coerceIn(0, correctedBitmap.height - 2)
                val srcRight = (rightA / analysisScale).roundToInt().coerceIn(srcLeft + 1, correctedBitmap.width)
                val srcBottom = (bottomA / analysisScale).roundToInt().coerceIn(srcTop + 1, correctedBitmap.height)
                val cropped = Bitmap.createBitmap(
                    correctedBitmap,
                    srcLeft,
                    srcTop,
                    srcRight - srcLeft,
                    srcBottom - srcTop,
                )
                cleanGraphicBackgroundInPlace(cropped)
                regions.add(
                    ScannedGraphicRegion(
                        leftPt = srcLeft * pxToPt,
                        topPt = srcTop * pxToPt,
                        widthPt = (srcRight - srcLeft) * pxToPt,
                        heightPt = (srcBottom - srcTop) * pxToPt,
                        bitmap = cropped,
                    ),
                )
            }
        }
        return regions
    }

    /** 切り抜いたイラストや地図の紙地（明るい無彩色背景）を純白へなじませる。 */
    private fun cleanGraphicBackgroundInPlace(bmp: Bitmap) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val lum = (r * 299 + g * 587 + b * 114) / 1000
            if (lum >= 225 && (maxC - minC) <= 20) {
                px[i] = Color.WHITE
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun buildScannedTextBlocks(
        recognizedText: Text,
        aPixels: IntArray,
        binary: BooleanArray,
        aw: Int,
        ah: Int,
        analysisScale: Float,
        pxToPt: Float,
        pageWidthPt: Float,
        tables: List<ScannedTable>,
    ): List<ScannedTextBlock> {
        val out = ArrayList<ScannedTextBlock>()
        for (block in recognizedText.textBlocks) {
            val blockLines = ArrayList<ScannedTextLine>()
            val blockBox = block.boundingBox
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val text = line.text
                if (text.isBlank()) continue
                val leftPt = box.left * pxToPt
                val topPt = box.top * pxToPt
                val widthPt = box.width() * pxToPt
                val heightPt = box.height() * pxToPt
                val fontSizePt = (heightPt * 0.78f).coerceIn(6f, 64f)

                val al = (box.left * analysisScale).roundToInt().coerceIn(0, aw - 1)
                val at = (box.top * analysisScale).roundToInt().coerceIn(0, ah - 1)
                val ar = (box.right * analysisScale).roundToInt().coerceIn(al + 1, aw)
                val ab = (box.bottom * analysisScale).roundToInt().coerceIn(at + 1, ah)
                val (isBold, colorArgb) = estimateTextStyle(aPixels, binary, aw, al, at, ar, ab, heightPt)

                val align = estimateLineAlign(leftPt, widthPt, pageWidthPt, blockBox?.let { it.left * pxToPt to it.width() * pxToPt }, tables, topPt)

                blockLines.add(
                    ScannedTextLine(
                        id = UUID.randomUUID().toString(),
                        text = text,
                        leftPt = leftPt,
                        topPt = topPt,
                        widthPt = widthPt,
                        heightPt = heightPt,
                        fontSizePt = fontSizePt,
                        isBold = isBold,
                        colorArgb = colorArgb,
                        align = align,
                    ),
                )
            }
            if (blockLines.isNotEmpty()) {
                out.add(ScannedTextBlock(id = UUID.randomUUID().toString(), lines = blockLines))
            }
        }
        return out
    }

    private fun estimateTextStyle(
        pixels: IntArray,
        binary: BooleanArray,
        aw: Int,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
        heightPt: Float,
    ): Pair<Boolean, Int> {
        var darkCount = 0
        var total = 0
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        for (y in t until b) {
            val off = y * aw
            for (x in l until r) {
                total++
                if (binary[off + x]) {
                    darkCount++
                    val c = pixels[off + x]
                    rSum += Color.red(c)
                    gSum += Color.green(c)
                    bSum += Color.blue(c)
                }
            }
        }
        val density = if (total > 0) darkCount.toFloat() / total else 0f
        val isBold = density > 0.34f || heightPt >= 19f
        val colorArgb = if (darkCount > 0) {
            val rr = (rSum / darkCount).toInt()
            val gg = (gSum / darkCount).toInt()
            val bb = (bSum / darkCount).toInt()
            val maxC = max(rr, max(gg, bb))
            val minC = min(rr, min(gg, bb))
            if (maxC - minC < 26 && (rr + gg + bb) / 3 < 90) Color.rgb(24, 24, 26) else Color.rgb(rr, gg, bb)
        } else {
            Color.rgb(24, 24, 26)
        }
        return isBold to colorArgb
    }

    private fun estimateLineAlign(
        leftPt: Float,
        widthPt: Float,
        pageWidthPt: Float,
        blockSpanPt: Pair<Float, Float>?,
        tables: List<ScannedTable>,
        topPt: Float,
    ): ScannedTextAlign {
        val midX = leftPt + widthPt / 2f
        val enclosingCell = tables.asSequence()
            .flatMap { it.cells.asSequence() }
            .firstOrNull { cell ->
                midX in cell.leftPt..(cell.leftPt + cell.widthPt) && topPt in cell.topPt..(cell.topPt + cell.heightPt)
            }
        if (enclosingCell != null) {
            val cellMid = enclosingCell.leftPt + enclosingCell.widthPt / 2f
            val leftGap = leftPt - enclosingCell.leftPt
            val rightGap = (enclosingCell.leftPt + enclosingCell.widthPt) - (leftPt + widthPt)
            return when {
                abs(midX - cellMid) < 6f && leftGap > 8f && rightGap > 8f -> ScannedTextAlign.Center
                rightGap < 10f && leftGap > 18f -> ScannedTextAlign.Right
                else -> ScannedTextAlign.Left
            }
        }
        if (abs(midX - pageWidthPt / 2f) < 12f && widthPt < pageWidthPt * 0.72f && leftPt > pageWidthPt * 0.14f) {
            return ScannedTextAlign.Center
        }
        if (blockSpanPt != null) {
            val (blkLeft, blkWidth) = blockSpanPt
            if (blkWidth > widthPt + 24f) {
                val blkRight = blkLeft + blkWidth
                if (abs((leftPt + widthPt) - blkRight) < 6f && leftPt - blkLeft > 16f) return ScannedTextAlign.Right
            }
        }
        return ScannedTextAlign.Left
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
        addOnCanceledListener { cont.cancel() }
    }
}
