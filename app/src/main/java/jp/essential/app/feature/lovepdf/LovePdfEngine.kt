package jp.essential.app.feature.lovepdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.exifinterface.media.ExifInterface
import jp.essential.app.feature.files.MediaFileEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * L❤VE PDF 全機能の統括エンジン。
 * 結合・画像→PDF・圧縮・回転・変換（Word / PowerPoint / Excel / JPEG 相互変換）・安全上書き保存を担う。
 */
internal class LovePdfEngine(private val context: Context) {

    private val mediaEngine = MediaFileEngine(context.applicationContext)

    /** 参照した PDF のメタ情報と先頭ページサムネイルを取得する。 */
    suspend fun inspectPdfUri(uri: Uri): PdfPickedItem = withContext(Dispatchers.IO) {
        val (name, reportedSize) = queryDisplayNameAndSize(uri)
        val tempFile = copyUriToTempFile(uri, "inspect", "pdf")
        try {
            val actualSize = if (reportedSize > 0L) reportedSize else tempFile.length()
            val (pageCount, thumb) = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount
                    val bmp = if (count > 0) renderPageBitmap(renderer, 0, maxEdgePx = 360) else null
                    count to bmp
                }
            }
            require(pageCount > 0) { "ページが含まれていない PDF です" }
            PdfPickedItem(
                id = UUID.randomUUID().toString(),
                uri = uri,
                name = if (name.endsWith(".pdf", ignoreCase = true)) name else "$name.pdf",
                sizeBytes = actualSize,
                pageCount = pageCount,
                thumbnail = thumb,
            )
        } finally {
            tempFile.delete()
        }
    }

    /** 参照した画像の寸法とサムネイルを取得する。 */
    suspend fun inspectImageUri(uri: Uri): ImagePickedItem = withContext(Dispatchers.IO) {
        val (name, reportedSize) = queryDisplayNameAndSize(uri)
        val decoded = PdfScanProEngine.decodeSourceImage(context, uri, maxEdgePx = 320)
        ImagePickedItem(
            id = UUID.randomUUID().toString(),
            uri = uri,
            name = name,
            sizeBytes = if (reportedSize > 0L) reportedSize else decoded.fileSizeBytes,
            width = decoded.originalWidth,
            height = decoded.originalHeight,
            thumbnail = decoded.bitmap,
        )
    }

    /** PDF の指定ページ（0-based）をプレビュー Bitmap としてレンダリングする。 */
    suspend fun renderPdfPagePreview(uri: Uri, pageIndex: Int, maxEdgePx: Int = 960): Bitmap = withContext(Dispatchers.IO) {
        val tempFile = copyUriToTempFile(uri, "preview", "pdf")
        try {
            ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val safeIdx = pageIndex.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                    renderPageBitmap(renderer, safeIdx, maxEdgePx)
                }
            }
        } finally {
            tempFile.delete()
        }
    }

    /** 生成済みローカル PDF ファイルの指定ページをプレビュー Bitmap としてレンダリングする。 */
    suspend fun renderLocalPdfPreview(filePath: String, pageIndex: Int = 0, maxEdgePx: Int = 960): Bitmap = withContext(Dispatchers.IO) {
        val file = File(filePath)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val safeIdx = pageIndex.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                renderPageBitmap(renderer, safeIdx, maxEdgePx)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 1. PDF を結合
    // -------------------------------------------------------------------------

    suspend fun mergePdfs(items: List<PdfPickedItem>): PdfTempOutput = withContext(Dispatchers.IO) {
        require(items.size >= 2) { "結合するには 2 つ以上の PDF を選択してください" }
        val byteList = items.map { readUriBytes(it.uri, maxBytes = 128 * 1024 * 1024L) }
        val mergedBytes = PdfBinaryEngine.mergePdfBytesList(byteList)
        val outFile = tempPdfFile("merged")
        if (mergedBytes != null) {
            FileOutputStream(outFile).use { it.write(mergedBytes) }
            val verifiedCount = runCatching { countPagesAndVerifyPdf(outFile) }.getOrNull()
            if (verifiedCount != null && verifiedCount > 0) {
                return@withContext PdfTempOutput(
                    filePath = outFile.absolutePath,
                    suggestedName = buildOutputName("Essential-Merged", "pdf"),
                    mimeType = "application/pdf",
                    pageCount = verifiedCount,
                    sizeBytes = outFile.length(),
                )
            }
            outFile.delete()
        }

        // フォールバック：PdfRenderer 経由で全ページを高精細結合
        val totalPages = renderAndRebuildPdfs(items.map { it.uri }, outFile)
        PdfTempOutput(
            filePath = outFile.absolutePath,
            suggestedName = buildOutputName("Essential-Merged", "pdf"),
            mimeType = "application/pdf",
            pageCount = totalPages,
            sizeBytes = outFile.length(),
        )
    }

    // -------------------------------------------------------------------------
    // 2. 画像から PDF へ
    // -------------------------------------------------------------------------

    suspend fun imagesToPdf(
        items: List<ImagePickedItem>,
        pageSize: ImageToPdfPageSize,
        margin: ImageToPdfMargin,
        highQuality: Boolean,
    ): PdfTempOutput = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "画像を 1 枚以上選択してください" }
        val outFile = tempPdfFile("images")
        val maxEdge = if (highQuality) 2400 else 1500
        val document = PdfDocument()
        try {
            items.forEachIndexed { idx, item ->
                val decodedBmp = PdfScanProEngine.decodeCorrectedSourceBitmap(context, item.uri, maxEdgePx = maxEdge)
                val bmp = PdfScanProEngine.normalizeToSrgbOpaqueBitmap(decodedBmp)
                if (bmp !== decodedBmp && !decodedBmp.isRecycled) decodedBmp.recycle()
                try {
                    val imgW = bmp.width.coerceAtLeast(1)
                    val imgH = bmp.height.coerceAtLeast(1)
                    val aspect = imgH.toFloat() / imgW.toFloat()
                    val isNoMargin = margin == ImageToPdfMargin.None
                    val (pageW, pageH) = if (isNoMargin) {
                        // 余白なし時は白帯・欠けを一切発生させないよう、ページ寸法を画像アスペクト比へ厳密に合わせる。
                        when (pageSize) {
                            ImageToPdfPageSize.A4Auto -> {
                                if (imgW >= imgH) {
                                    val w = 842
                                    val h = (w * aspect).roundToInt().coerceAtLeast(1)
                                    w to h
                                } else {
                                    val w = 595
                                    val h = (w * aspect).roundToInt().coerceAtLeast(1)
                                    w to h
                                }
                            }
                            ImageToPdfPageSize.A4Portrait -> {
                                val w = 595
                                val h = (w * aspect).roundToInt().coerceAtLeast(1)
                                w to h
                            }
                            ImageToPdfPageSize.FitImage -> {
                                val w = 595
                                val h = (w * aspect).roundToInt().coerceAtLeast(1)
                                w to h
                            }
                        }
                    } else {
                        when (pageSize) {
                            ImageToPdfPageSize.A4Auto -> if (imgW > imgH) 842 to 595 else 595 to 842
                            ImageToPdfPageSize.A4Portrait -> 595 to 842
                            ImageToPdfPageSize.FitImage -> {
                                val padInt = margin.marginPt.roundToInt() * 2
                                val innerW = 595
                                val innerH = (innerW * aspect).roundToInt().coerceAtLeast(1)
                                (innerW + padInt) to (innerH + padInt)
                            }
                        }
                    }
                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                    val page = document.startPage(pageInfo)
                    val canvas = page.canvas
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        alpha = 255
                        colorFilter = null
                        xfermode = null
                        isDither = false
                    }
                    if (isNoMargin) {
                        // 余白ゼロ保証：丸め誤差による端の白スジも残らないようページ全面へぴったり描画する。
                        canvas.drawBitmap(bmp, null, RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()), paint)
                    } else {
                        val pad = margin.marginPt
                        canvas.drawColor(Color.WHITE)
                        val availW = (pageW - pad * 2f).coerceAtLeast(1f)
                        val availH = (pageH - pad * 2f).coerceAtLeast(1f)
                        val scale = min(availW / imgW.toFloat(), availH / imgH.toFloat())
                        val drawW = imgW * scale
                        val drawH = imgH * scale
                        val left = (pageW - drawW) / 2f
                        val top = (pageH - drawH) / 2f
                        canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), paint)
                    }
                    document.finishPage(page)
                } finally {
                    bmp.recycle()
                }
            }
            FileOutputStream(outFile).use { document.writeTo(it) }
        } finally {
            document.close()
        }
        val count = countPagesAndVerifyPdf(outFile)
        PdfTempOutput(
            filePath = outFile.absolutePath,
            suggestedName = buildOutputName("Essential-Images", "pdf"),
            mimeType = "application/pdf",
            pageCount = count,
            sizeBytes = outFile.length(),
        )
    }

    // -------------------------------------------------------------------------
    // 3. PDF 圧縮
    // -------------------------------------------------------------------------

    suspend fun compressPdf(
        sourceUri: Uri,
        sourceName: String,
        quality: PdfCompressionQuality,
    ): PdfTempOutput = withContext(Dispatchers.IO) {
        val rawBytes = readUriBytes(sourceUri, maxBytes = 128 * 1024 * 1024L)
        val originalSize = rawBytes.size.toLong()
        val outFile = tempPdfFile("compressed")

        val imageOptimizer: ((ByteArray, PdfBinaryEngine.ImageStreamMeta) -> PdfBinaryEngine.OptimizedImageStream?)? =
            if (quality == PdfCompressionQuality.Lossless) null
            else { imgBytes, meta -> optimizePdfImageStream(imgBytes, meta, quality) }

        val compressedBytes = PdfBinaryEngine.compressPdfBytes(rawBytes, quality, imageOptimizer)
        if (compressedBytes != null) {
            // ロスレスで万一サイズが増えた場合は元バイト列をそのまま最良結果として使う。
            val finalBytes = if (compressedBytes.size <= rawBytes.size) compressedBytes else rawBytes
            FileOutputStream(outFile).use { it.write(finalBytes) }
            val pageCount = runCatching { countPagesAndVerifyPdf(outFile) }.getOrNull()
            if (pageCount != null && pageCount > 0) {
                val extra = if (compressedBytes.size >= rawBytes.size) {
                    "このPDFは既に最適化されているため元品質を保持しました"
                } else null
                return@withContext PdfTempOutput(
                    filePath = outFile.absolutePath,
                    suggestedName = appendSuffixToPdfName(sourceName, "compressed"),
                    mimeType = "application/pdf",
                    pageCount = pageCount,
                    sizeBytes = outFile.length(),
                    sourceUri = sourceUri,
                    originalSizeBytes = originalSize,
                    extraMessage = extra,
                )
            }
            outFile.delete()
        }

        // フォールバック：ラスタライズ再最適化（既に最小の場合は元を維持）
        val fallbackFile = tempPdfFile("compressed-fb")
        try {
            val pages = rebuildPdfViaRenderer(
                uri = sourceUri,
                outFile = fallbackFile,
                maxEdgePx = when (quality) {
                    PdfCompressionQuality.Lossless -> 2200
                    PdfCompressionQuality.Balanced -> 1650
                    PdfCompressionQuality.High -> 1240
                },
                jpegQuality = when (quality) {
                    PdfCompressionQuality.Lossless -> 94
                    PdfCompressionQuality.Balanced -> 84
                    PdfCompressionQuality.High -> 66
                },
            )
            val chosenBytes = if (fallbackFile.length() < originalSize) {
                fallbackFile.readBytes()
            } else {
                rawBytes
            }
            FileOutputStream(outFile).use { it.write(chosenBytes) }
            val verifiedPages = runCatching { countPagesAndVerifyPdf(outFile) }.getOrDefault(pages)
            val extra = if (fallbackFile.length() >= originalSize) {
                "これ以上の圧縮は画質低下を招くため元データを保持しました"
            } else null
            PdfTempOutput(
                filePath = outFile.absolutePath,
                suggestedName = appendSuffixToPdfName(sourceName, "compressed"),
                mimeType = "application/pdf",
                pageCount = verifiedPages,
                sizeBytes = outFile.length(),
                sourceUri = sourceUri,
                originalSizeBytes = originalSize,
                extraMessage = extra,
            )
        } finally {
            fallbackFile.delete()
        }
    }

    private fun optimizePdfImageStream(
        payload: ByteArray,
        meta: PdfBinaryEngine.ImageStreamMeta,
        quality: PdfCompressionQuality,
    ): PdfBinaryEngine.OptimizedImageStream? {
        val maxEdge = when (quality) {
            PdfCompressionQuality.Lossless -> 2400
            PdfCompressionQuality.Balanced -> 1800
            PdfCompressionQuality.High -> 1280
        }
        val jpegQuality = when (quality) {
            PdfCompressionQuality.Lossless -> 92
            PdfCompressionQuality.Balanced -> 84
            PdfCompressionQuality.High -> 68
        }
        val sourceBitmap: Bitmap = when {
            meta.filter == "DCTDecode" -> {
                BitmapFactory.decodeByteArray(payload, 0, payload.size) ?: return null
            }
            meta.filter.isEmpty() || meta.filter == "FlateDecode" || meta.filter == "Fl" -> {
                decodeRawSamplePixelsToBitmap(payload, meta.width, meta.height, meta.colorSpace, meta.bitsPerComponent)
                    ?: return null
            }
            else -> return null
        }

        var working = sourceBitmap
        try {
            val longest = max(working.width, working.height)
            if (longest > maxEdge) {
                val scale = maxEdge.toFloat() / longest
                val scaled = Bitmap.createScaledBitmap(
                    working,
                    (working.width * scale).roundToInt().coerceAtLeast(1),
                    (working.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
                if (scaled !== working) {
                    working.recycle()
                    working = scaled
                }
            } else if (meta.filter == "DCTDecode" && quality == PdfCompressionQuality.Balanced && longest <= 1400) {
                // 既に十分小さく圧縮されたJPEGは無理に再圧縮しない。
                return null
            }

            val baos = ByteArrayOutputStream()
            if (!working.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)) return null
            val outBytes = baos.toByteArray()
            if (outBytes.size >= payload.size) return null
            return PdfBinaryEngine.OptimizedImageStream(
                bytes = outBytes,
                width = working.width,
                height = working.height,
                colorSpace = "DeviceRGB",
                filter = "DCTDecode",
                bitsPerComponent = 8,
            )
        } finally {
            if (!working.isRecycled) working.recycle()
        }
    }

    private fun decodeRawSamplePixelsToBitmap(
        raw: ByteArray,
        w: Int,
        h: Int,
        colorSpace: String,
        bpc: Int,
    ): Bitmap? {
        if (bpc != 8 || w <= 0 || h <= 0) return null
        val pixelCount = w * h
        val argb = IntArray(pixelCount)
        when (colorSpace) {
            "DeviceRGB" -> {
                if (raw.size < pixelCount * 3) return null
                for (i in 0 until pixelCount) {
                    val idx = i * 3
                    argb[i] = Color.rgb(raw[idx].toInt() and 0xFF, raw[idx + 1].toInt() and 0xFF, raw[idx + 2].toInt() and 0xFF)
                }
            }
            "DeviceGray" -> {
                if (raw.size < pixelCount) return null
                for (i in 0 until pixelCount) {
                    val g = raw[i].toInt() and 0xFF
                    argb[i] = Color.rgb(g, g, g)
                }
            }
            else -> return null
        }
        return Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
    }

    // -------------------------------------------------------------------------
    // 4. PDF 回転
    // -------------------------------------------------------------------------

    suspend fun rotatePdf(
        sourceUri: Uri,
        sourceName: String,
        deltaDegrees: Int,
        targetZeroBasedPages: Set<Int>,
    ): PdfTempOutput = withContext(Dispatchers.IO) {
        val rawBytes = readUriBytes(sourceUri, maxBytes = 128 * 1024 * 1024L)
        val outFile = tempPdfFile("rotated")

        val rotatedBytes = PdfBinaryEngine.rotatePdfBytes(rawBytes, deltaDegrees, targetZeroBasedPages)
        if (rotatedBytes != null) {
            FileOutputStream(outFile).use { it.write(rotatedBytes) }
            val pageCount = runCatching { countPagesAndVerifyPdf(outFile) }.getOrNull()
            if (pageCount != null && pageCount > 0) {
                return@withContext PdfTempOutput(
                    filePath = outFile.absolutePath,
                    suggestedName = appendSuffixToPdfName(sourceName, "rotated"),
                    mimeType = "application/pdf",
                    pageCount = pageCount,
                    sizeBytes = outFile.length(),
                    sourceUri = sourceUri,
                )
            }
            outFile.delete()
        }

        // フォールバック：PdfRenderer + Matrix 回転
        val tempIn = copyUriToTempFile(sourceUri, "rot-in", "pdf")
        try {
            val document = PdfDocument()
            var totalPages = 0
            try {
                ParcelFileDescriptor.open(tempIn, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        totalPages = renderer.pageCount
                        for (idx in 0 until totalPages) {
                            val bmp = renderPageBitmap(renderer, idx, maxEdgePx = 1900)
                            val applyRot = targetZeroBasedPages.isEmpty() || idx in targetZeroBasedPages
                            val finalBmp = if (applyRot && (deltaDegrees % 360 != 0)) {
                                val m = Matrix().apply { postRotate(deltaDegrees.toFloat()) }
                                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also {
                                    if (it !== bmp) bmp.recycle()
                                }
                            } else bmp
                            try {
                                val pageW = 595
                                val pageH = (595f * finalBmp.height / finalBmp.width.coerceAtLeast(1)).roundToInt().coerceIn(200, 1400)
                                val info = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                                val page = document.startPage(info)
                                page.canvas.drawColor(Color.WHITE)
                                page.canvas.drawBitmap(
                                    finalBmp,
                                    null,
                                    RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()),
                                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
                                )
                                document.finishPage(page)
                            } finally {
                                finalBmp.recycle()
                            }
                        }
                    }
                }
                FileOutputStream(outFile).use { document.writeTo(it) }
            } finally {
                document.close()
            }
            PdfTempOutput(
                filePath = outFile.absolutePath,
                suggestedName = appendSuffixToPdfName(sourceName, "rotated"),
                mimeType = "application/pdf",
                pageCount = totalPages,
                sizeBytes = outFile.length(),
                sourceUri = sourceUri,
            )
        } finally {
            tempIn.delete()
        }
    }

    // -------------------------------------------------------------------------
    // 5. PDF → Word / PowerPoint / Excel / JPEG
    // -------------------------------------------------------------------------

    suspend fun convertPdfToJpegAndSaveAll(sourceUri: Uri, sourceName: String): PdfMultiSaveSummary = withContext(Dispatchers.IO) {
        val tempIn = copyUriToTempFile(sourceUri, "pdf2jpg", "pdf")
        val savedNames = ArrayList<String>()
        var totalBytes = 0L
        val baseName = sourceName.substringBeforeLast('.').ifBlank { "Essential-Page" }
        try {
            ParcelFileDescriptor.open(tempIn, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount
                    require(count > 0) { "ページが含まれていません" }
                    for (idx in 0 until count) {
                        val bmp = renderPageBitmap(renderer, idx, maxEdgePx = 2200)
                        val jpgFile = File(context.cacheDir, "Essential-jpg-${UUID.randomUUID()}.jpg")
                        try {
                            FileOutputStream(jpgFile).use { out ->
                                check(bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)) { "JPEG 書き出しに失敗しました" }
                            }
                            totalBytes += jpgFile.length()
                            val displayName = if (count == 1) {
                                "$baseName.jpg"
                            } else {
                                "${baseName}_page${idx + 1}.jpg"
                            }
                            savedNames.add(mediaEngine.publishFile(jpgFile, "image/jpeg", displayName))
                        } finally {
                            bmp.recycle()
                            jpgFile.delete()
                        }
                    }
                }
            }
        } finally {
            tempIn.delete()
        }
        PdfMultiSaveSummary(savedNames, totalBytes)
    }

    suspend fun convertPdfToOoxml(
        sourceUri: Uri,
        sourceName: String,
        targetFormat: PdfConvertFormat,
    ): PdfTempOutput = withContext(Dispatchers.IO) {
        require(targetFormat != PdfConvertFormat.Jpeg)
        val rawBytes = readUriBytes(sourceUri, maxBytes = 96 * 1024 * 1024L)
        val extracted = PdfBinaryEngine.extractDocumentLayouts(rawBytes)
        val totalPrintableChars = extracted?.sumOf { p ->
            p.spans.sumOf { sp -> sp.text.count { !it.isWhitespace() && it != '\uFFFD' } }
        } ?: 0

        // 文字抽出が少ない・暗号化・スキャンPDFの場合は PdfRenderer + ML Kit OCR + レイアウト解析で構造化する。
        val structuredDoc = if (extracted != null && totalPrintableChars >= 12) {
            OoxmlDocumentEngine.fromPdfExtractedPages(extracted)
        } else {
            extractStructuredPagesViaOcr(sourceUri)
        }

        val outFile = File(context.cacheDir, "Essential-conv-${UUID.randomUUID()}.${targetFormat.extension}")
        FileOutputStream(outFile).use { stream ->
            when (targetFormat) {
                PdfConvertFormat.Word -> OoxmlDocumentEngine.writeDocx(structuredDoc, stream)
                PdfConvertFormat.PowerPoint -> OoxmlDocumentEngine.writePptx(structuredDoc, stream)
                PdfConvertFormat.Excel -> OoxmlDocumentEngine.writeXlsx(structuredDoc, stream)
                PdfConvertFormat.Jpeg -> Unit
            }
        }
        check(outFile.exists() && outFile.length() > 0L) { "変換ファイルを生成できませんでした" }
        val base = sourceName.substringBeforeLast('.').ifBlank { "Essential-Converted" }
        PdfTempOutput(
            filePath = outFile.absolutePath,
            suggestedName = "$base.${targetFormat.extension}",
            mimeType = targetFormat.mimeType,
            pageCount = structuredDoc.pages.size,
            sizeBytes = outFile.length(),
        )
    }

    private suspend fun extractStructuredPagesViaOcr(sourceUri: Uri): OoxmlDocumentEngine.StructuredDocument {
        val tempIn = copyUriToTempFile(sourceUri, "pdfocr", "pdf")
        val structuredPages = ArrayList<OoxmlDocumentEngine.StructuredPage>()
        try {
            val pageBitmaps = withContext(Dispatchers.IO) {
                val list = ArrayList<Bitmap>()
                ParcelFileDescriptor.open(tempIn, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val limit = min(renderer.pageCount, 40)
                        for (i in 0 until limit) {
                            list.add(renderPageBitmap(renderer, i, maxEdgePx = 1600))
                        }
                    }
                }
                list
            }
            pageBitmaps.forEachIndexed { idx, bmp ->
                try {
                    val scanned = PdfScanProEngine.analyzeAndReconstruct(bmp)
                    structuredPages.add(scannedPageToStructuredPage(scanned, idx + 1))
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
        } finally {
            tempIn.delete()
        }
        return OoxmlDocumentEngine.StructuredDocument(structuredPages.ifEmpty { listOf(OoxmlDocumentEngine.StructuredPage()) })
    }

    private fun scannedPageToStructuredPage(
        scanned: ScannedDocumentPage,
        pageNo: Int,
    ): OoxmlDocumentEngine.StructuredPage {
        val elems = ArrayList<OoxmlDocumentEngine.StructuredElement>()
        val usedLineIds = HashSet<String>()

        // 表ごとに中のテキストを集約して Table 要素を作る。
        for (table in scanned.tables) {
            val rowCount = (table.rowYsPt.size - 1).coerceAtLeast(1)
            val colCount = (table.columnXsPt.size - 1).coerceAtLeast(1)
            val cellMap = HashMap<Pair<Int, Int>, StringBuilder>()
            for (cell in table.cells) {
                cellMap[cell.row to cell.col] = StringBuilder()
            }
            for (block in scanned.blocks) {
                for (line in block.lines) {
                    val cx = line.leftPt + line.widthPt / 2f
                    val cy = line.topPt + line.heightPt / 2f
                    val hit = table.cells.firstOrNull { c ->
                        cx in c.leftPt..(c.leftPt + c.widthPt) && cy in c.topPt..(c.topPt + c.heightPt)
                    } ?: continue
                    usedLineIds.add(line.id)
                    val sb = cellMap.getOrPut(hit.row to hit.col) { StringBuilder() }
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(line.text)
                }
            }
            val tableRows = ArrayList<List<OoxmlDocumentEngine.TableCell>>()
            for (r in 0 until rowCount) {
                val rowCells = table.cells.filter { it.row == r }.sortedBy { it.col }
                if (rowCells.isEmpty()) continue
                tableRows.add(
                    rowCells.map { cell ->
                        OoxmlDocumentEngine.TableCell(
                            text = cellMap[cell.row to cell.col]?.toString().orEmpty(),
                            colSpan = cell.colSpan,
                            rowSpan = cell.rowSpan,
                            isHeader = r == 0,
                            fillColorArgb = cell.fillColorArgb,
                        )
                    },
                )
            }
            if (tableRows.isNotEmpty()) {
                elems.add(
                    OoxmlDocumentEngine.StructuredElement.Table(
                        rows = tableRows,
                        leftPt = table.leftPt,
                        topPt = table.topPt,
                    ),
                )
            }
        }

        // 表外の本文段落を追加する。
        for (block in scanned.blocks) {
            val freeLines = block.lines.filter { it.id !in usedLineIds }
            if (freeLines.isEmpty()) continue
            val first = freeLines.first()
            val text = freeLines.joinToString("\n") { it.text }
            elems.add(
                OoxmlDocumentEngine.StructuredElement.Paragraph(
                    text = text,
                    fontSizePt = freeLines.maxOf { it.fontSizePt },
                    isBold = freeLines.any { it.isBold },
                    colorArgb = first.colorArgb,
                    align = first.align,
                    leftPt = first.leftPt,
                    topPt = first.topPt,
                    widthPt = freeLines.maxOf { it.widthPt }.coerceAtLeast(100f),
                    heightPt = freeLines.sumOf { it.heightPt.toDouble() }.toFloat(),
                ),
            )
        }

        // 切り抜かれた図版も PNG として追加する。
        for (g in scanned.graphics) {
            if (g.bitmap.isRecycled) continue
            val baos = ByteArrayOutputStream()
            g.bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
            elems.add(
                OoxmlDocumentEngine.StructuredElement.Picture(
                    imageBytes = baos.toByteArray(),
                    mimeType = "image/png",
                    widthPx = g.bitmap.width,
                    heightPx = g.bitmap.height,
                    leftPt = g.leftPt,
                    topPt = g.topPt,
                    widthPt = g.widthPt,
                    heightPt = g.heightPt,
                ),
            )
            g.bitmap.recycle()
        }

        return OoxmlDocumentEngine.StructuredPage(
            widthPt = scanned.pageWidthPt,
            heightPt = scanned.pageHeightPt,
            title = "Page $pageNo",
            elements = elems,
        )
    }

    // -------------------------------------------------------------------------
    // 6. Word / PowerPoint / Excel / JPEG → PDF
    // -------------------------------------------------------------------------

    suspend fun convertOtherToPdf(
        sourceUri: Uri,
        sourceName: String,
        sourceFormat: PdfConvertFormat,
    ): PdfTempOutput = withContext(Dispatchers.IO) {
        if (sourceFormat == PdfConvertFormat.Jpeg) {
            val imgItem = inspectImageUri(sourceUri)
            return@withContext imagesToPdf(
                items = listOf(imgItem),
                pageSize = ImageToPdfPageSize.A4Auto,
                margin = ImageToPdfMargin.None,
                highQuality = true,
            ).copy(suggestedName = "${sourceName.substringBeforeLast('.').ifBlank { "Essential-Image" }}.pdf")
        }

        val doc = context.contentResolver.openInputStream(sourceUri)?.use { input ->
            when (sourceFormat) {
                PdfConvertFormat.Word -> OoxmlDocumentEngine.parseDocx(input)
                PdfConvertFormat.PowerPoint -> OoxmlDocumentEngine.parsePptx(input)
                PdfConvertFormat.Excel -> OoxmlDocumentEngine.parseXlsx(input)
                PdfConvertFormat.Jpeg -> error("不正な形式です")
            }
        } ?: error("入力ファイルを開けませんでした")

        val outFile = tempPdfFile("ooxml2pdf")
        renderStructuredDocToPdf(doc, isSlideLayout = sourceFormat == PdfConvertFormat.PowerPoint, outFile = outFile)
        val count = countPagesAndVerifyPdf(outFile)
        val base = sourceName.substringBeforeLast('.').ifBlank { "Essential-Document" }
        PdfTempOutput(
            filePath = outFile.absolutePath,
            suggestedName = "$base.pdf",
            mimeType = "application/pdf",
            pageCount = count,
            sizeBytes = outFile.length(),
        )
    }

    private fun renderStructuredDocToPdf(
        doc: OoxmlDocumentEngine.StructuredDocument,
        isSlideLayout: Boolean,
        outFile: File,
    ) {
        val pdf = PdfDocument()
        val regularTf = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val boldTf = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val italicTf = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        val boldItalicTf = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)

        try {
            var nextPageNum = 1
            for (pageData in doc.pages) {
                val pageW = pageData.widthPt.roundToInt().coerceIn(320, 1400)
                val pageH = pageData.heightPt.roundToInt().coerceIn(320, 1600)
                val margin = if (isSlideLayout) 20f else 36f
                val contentW = (pageW - margin * 2f).coerceAtLeast(100f)

                if (isSlideLayout) {
                    val info = PdfDocument.PageInfo.Builder(pageW, pageH, nextPageNum++).create()
                    val pdfPage = pdf.startPage(info)
                    val canvas = pdfPage.canvas
                    canvas.drawColor(pageData.backgroundColorArgb ?: Color.WHITE)
                    for (elem in pageData.elements) {
                        drawSlideElement(canvas, elem, pageW, pageH, regularTf, boldTf)
                    }
                    pdf.finishPage(pdfPage)
                } else {
                    var curPage = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, nextPageNum++).create())
                    var canvas = curPage.canvas
                    canvas.drawColor(pageData.backgroundColorArgb ?: Color.WHITE)
                    var cursorY = margin

                    fun newPage() {
                        pdf.finishPage(curPage)
                        curPage = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, nextPageNum++).create())
                        canvas = curPage.canvas
                        canvas.drawColor(pageData.backgroundColorArgb ?: Color.WHITE)
                        cursorY = margin
                    }

                    for (elem in pageData.elements) {
                        when (elem) {
                            is OoxmlDocumentEngine.StructuredElement.Paragraph -> {
                                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                                    textSize = elem.fontSizePt.coerceIn(7f, 48f)
                                    color = elem.colorArgb
                                    typeface = when {
                                        elem.isBold && elem.isItalic -> boldItalicTf
                                        elem.isBold -> boldTf
                                        elem.isItalic -> italicTf
                                        else -> regularTf
                                    }
                                }
                                val align = when (elem.align) {
                                    ScannedTextAlign.Left -> Layout.Alignment.ALIGN_NORMAL
                                    ScannedTextAlign.Center -> Layout.Alignment.ALIGN_CENTER
                                    ScannedTextAlign.Right -> Layout.Alignment.ALIGN_OPPOSITE
                                }
                                val layout = StaticLayout.Builder.obtain(elem.text, 0, elem.text.length, tp, contentW.roundToInt())
                                    .setAlignment(align)
                                    .setLineSpacing(2f, 1.15f)
                                    .build()
                                if (cursorY + layout.height > pageH - margin && cursorY > margin + 20f) {
                                    newPage()
                                }
                                canvas.save()
                                canvas.translate(margin, cursorY)
                                layout.draw(canvas)
                                canvas.restore()
                                cursorY += layout.height + elem.fontSizePt * 0.55f
                            }
                            is OoxmlDocumentEngine.StructuredElement.Table -> {
                                val cols = elem.rows.maxOfOrNull { r -> r.sumOf { it.colSpan } }?.coerceAtLeast(1) ?: continue
                                val colW = contentW / cols
                                val cellPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9.5f; color = Color.rgb(24, 24, 26) }
                                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    style = Paint.Style.STROKE
                                    color = Color.rgb(120, 130, 145)
                                    strokeWidth = 0.7f
                                }
                                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

                                for (row in elem.rows) {
                                    val cellLayouts = ArrayList<Triple<OoxmlDocumentEngine.TableCell, StaticLayout, Float>>()
                                    var colCursor = 0
                                    var maxRowH = 20f
                                    for (cell in row) {
                                        val span = cell.colSpan.coerceAtLeast(1)
                                        val w = (colW * span - 8f).coerceAtLeast(16f)
                                        cellPaint.typeface = if (cell.isHeader) boldTf else regularTf
                                        val layout = StaticLayout.Builder.obtain(cell.text, 0, cell.text.length, cellPaint, w.roundToInt())
                                            .setLineSpacing(1f, 1.1f)
                                            .build()
                                        maxRowH = max(maxRowH, layout.height + 8f)
                                        cellLayouts.add(Triple(cell, layout, margin + colCursor * colW))
                                        colCursor += span
                                    }
                                    if (cursorY + maxRowH > pageH - margin && cursorY > margin + 20f) {
                                        newPage()
                                    }
                                    for ((cell, layout, leftX) in cellLayouts) {
                                        val cellW = colW * cell.colSpan
                                        val bg = cell.fillColorArgb ?: if (cell.isHeader) Color.rgb(239, 243, 250) else null
                                        if (bg != null) {
                                            fillPaint.color = bg
                                            canvas.drawRect(leftX, cursorY, leftX + cellW, cursorY + maxRowH, fillPaint)
                                        }
                                        canvas.drawRect(leftX, cursorY, leftX + cellW, cursorY + maxRowH, borderPaint)
                                        canvas.save()
                                        canvas.translate(leftX + 4f, cursorY + 4f)
                                        layout.draw(canvas)
                                        canvas.restore()
                                    }
                                    cursorY += maxRowH
                                }
                                cursorY += 10f
                            }
                            is OoxmlDocumentEngine.StructuredElement.Picture -> {
                                val bmp = BitmapFactory.decodeByteArray(elem.imageBytes, 0, elem.imageBytes.size) ?: continue
                                try {
                                    val maxW = contentW
                                    val scale = min(1f, min(maxW / bmp.width.coerceAtLeast(1), 280f / bmp.height.coerceAtLeast(1)))
                                    val drawW = bmp.width * scale
                                    val drawH = bmp.height * scale
                                    if (cursorY + drawH > pageH - margin && cursorY > margin + 20f) {
                                        newPage()
                                    }
                                    canvas.drawBitmap(
                                        bmp,
                                        null,
                                        RectF(margin, cursorY, margin + drawW, cursorY + drawH),
                                        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
                                    )
                                    cursorY += drawH + 10f
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                    pdf.finishPage(curPage)
                }
            }
            FileOutputStream(outFile).use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
    }

    private fun drawSlideElement(
        canvas: Canvas,
        elem: OoxmlDocumentEngine.StructuredElement,
        pageW: Int,
        pageH: Int,
        regularTf: Typeface,
        boldTf: Typeface,
    ) {
        when (elem) {
            is OoxmlDocumentEngine.StructuredElement.Paragraph -> {
                val x = (elem.leftPt ?: 32f).coerceIn(0f, pageW - 40f)
                val y = (elem.topPt ?: 32f).coerceIn(0f, pageH - 20f)
                val w = (elem.widthPt ?: (pageW - x - 24f)).coerceIn(40f, pageW - x)
                elem.fillColorArgb?.let { bg ->
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg }
                    canvas.drawRect(x, y, x + w, y + (elem.heightPt ?: 28f), p)
                }
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = elem.fontSizePt.coerceIn(7f, 64f)
                    color = elem.colorArgb
                    typeface = if (elem.isBold) boldTf else regularTf
                }
                val layout = StaticLayout.Builder.obtain(elem.text, 0, elem.text.length, tp, w.roundToInt()).build()
                canvas.save()
                canvas.translate(x, y)
                layout.draw(canvas)
                canvas.restore()
            }
            is OoxmlDocumentEngine.StructuredElement.Picture -> {
                val bmp = BitmapFactory.decodeByteArray(elem.imageBytes, 0, elem.imageBytes.size) ?: return
                try {
                    val x = elem.leftPt ?: 40f
                    val y = elem.topPt ?: 40f
                    val w = elem.widthPt ?: min(bmp.width.toFloat(), pageW - x - 20f)
                    val h = elem.heightPt ?: min(bmp.height.toFloat(), pageH - y - 20f)
                    canvas.drawBitmap(bmp, null, RectF(x, y, x + w, y + h), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                } finally {
                    bmp.recycle()
                }
            }
            is OoxmlDocumentEngine.StructuredElement.Table -> {
                val x = elem.leftPt ?: 32f
                var y = elem.topPt ?: 48f
                val cols = elem.rows.maxOfOrNull { r -> r.sumOf { it.colSpan } }?.coerceAtLeast(1) ?: return
                val totalW = (pageW - x - 32f).coerceAtLeast(120f)
                val colW = totalW / cols
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f; color = Color.rgb(24, 24, 26) }
                val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.GRAY; strokeWidth = 0.7f }
                for (row in elem.rows) {
                    var cIdx = 0
                    var rowH = 22f
                    val layouts = row.map { cell ->
                        tp.typeface = if (cell.isHeader) boldTf else regularTf
                        val cw = colW * cell.colSpan
                        val l = StaticLayout.Builder.obtain(cell.text, 0, cell.text.length, tp, (cw - 8f).roundToInt().coerceAtLeast(12)).build()
                        rowH = max(rowH, l.height + 8f)
                        val left = x + cIdx * colW
                        cIdx += cell.colSpan
                        Triple(cw, l, left)
                    }
                    for ((cw, l, left) in layouts) {
                        canvas.drawRect(left, y, left + cw, y + rowH, bp)
                        canvas.save()
                        canvas.translate(left + 4f, y + 4f)
                        l.draw(canvas)
                        canvas.restore()
                    }
                    y += rowH
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 保存・上書き保存・共通ユーティリティ
    // -------------------------------------------------------------------------

    /** 一時生成ファイルを Downloads/Essential へ保存する。 */
    suspend fun publishTempToDownloads(output: PdfTempOutput, customDisplayName: String? = null): String =
        withContext(Dispatchers.IO) {
            val file = File(output.filePath)
            check(file.exists() && file.length() > 0L) { "保存対象ファイルが見つかりません" }
            mediaEngine.publishFile(file, output.mimeType, customDisplayName ?: output.suggestedName)
        }

    /** SAF の CreateDocument で指定された URI へ書き込む。 */
    suspend fun writeTempToUri(output: PdfTempOutput, targetUri: Uri) = withContext(Dispatchers.IO) {
        val file = File(output.filePath)
        check(file.exists() && file.length() > 0L) { "保存対象ファイルが見つかりません" }
        context.contentResolver.openOutputStream(targetUri, "w")?.use { out ->
            FileInputStream(file).use { input -> input.copyTo(out) }
        } ?: error("保存先を開けませんでした")
    }

    /**
     * 元の参照 URI に対して安全に上書き保存する。
     * 先に生成済みファイルが有効な PDF であることを確認した上で上書きを試みる。
     */
    suspend fun overwriteSourcePdf(output: PdfTempOutput) = withContext(Dispatchers.IO) {
        val targetUri = output.sourceUri ?: error("元のファイル参照が見つかりません")
        val file = File(output.filePath)
        check(file.exists() && file.length() > 0L) { "生成されたPDFが見つかりません" }
        check(countPagesAndVerifyPdf(file) > 0) { "生成されたPDFが破損しているため上書きを中止しました" }

        val opened = runCatching {
            context.contentResolver.openOutputStream(targetUri, "wt")
        }.getOrNull() ?: runCatching {
            context.contentResolver.openOutputStream(targetUri, "w")
        }.getOrNull()
            ?: error("この保存場所は上書き保存に対応していません。「別名で保存」を使用してください。")

        opened.use { out ->
            FileInputStream(file).use { input -> input.copyTo(out) }
            out.flush()
        }
    }

    private fun renderAndRebuildPdfs(uris: List<Uri>, outFile: File): Int {
        val document = PdfDocument()
        var pageNum = 0
        try {
            for (uri in uris) {
                val tempIn = copyUriToTempFile(uri, "merge-fb", "pdf")
                try {
                    ParcelFileDescriptor.open(tempIn, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            for (i in 0 until renderer.pageCount) {
                                val bmp = renderPageBitmap(renderer, i, maxEdgePx = 1900)
                                try {
                                    pageNum++
                                    val w = 595
                                    val h = (595f * bmp.height / bmp.width.coerceAtLeast(1)).roundToInt().coerceIn(200, 1400)
                                    val info = PdfDocument.PageInfo.Builder(w, h, pageNum).create()
                                    val page = document.startPage(info)
                                    page.canvas.drawColor(Color.WHITE)
                                    page.canvas.drawBitmap(bmp, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                                    document.finishPage(page)
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                } finally {
                    tempIn.delete()
                }
            }
            FileOutputStream(outFile).use { document.writeTo(it) }
        } finally {
            document.close()
        }
        return pageNum
    }

    private fun rebuildPdfViaRenderer(uri: Uri, outFile: File, maxEdgePx: Int, jpegQuality: Int): Int {
        val tempIn = copyUriToTempFile(uri, "comp-fb", "pdf")
        val document = PdfDocument()
        var count = 0
        try {
            ParcelFileDescriptor.open(tempIn, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    count = renderer.pageCount
                    for (i in 0 until count) {
                        val bmp = renderPageBitmap(renderer, i, maxEdgePx = maxEdgePx)
                        val compressed = reencodeBitmapAsJpeg(bmp, jpegQuality)
                        bmp.recycle()
                        try {
                            val w = 595
                            val h = (595f * compressed.height / compressed.width.coerceAtLeast(1)).roundToInt().coerceIn(200, 1400)
                            val info = PdfDocument.PageInfo.Builder(w, h, i + 1).create()
                            val page = document.startPage(info)
                            page.canvas.drawColor(Color.WHITE)
                            page.canvas.drawBitmap(
                                compressed,
                                null,
                                RectF(0f, 0f, w.toFloat(), h.toFloat()),
                                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
                            )
                            document.finishPage(page)
                        } finally {
                            compressed.recycle()
                        }
                    }
                }
            }
            FileOutputStream(outFile).use { document.writeTo(it) }
        } finally {
            document.close()
            tempIn.delete()
        }
        return count
    }

    private fun reencodeBitmapAsJpeg(src: Bitmap, quality: Int): Bitmap {
        val baos = ByteArrayOutputStream()
        src.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        val bytes = baos.toByteArray()
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: src.copy(Bitmap.Config.RGB_565, false)
    }

    private fun renderPageBitmap(renderer: PdfRenderer, pageIndex: Int, maxEdgePx: Int): Bitmap {
        return renderer.openPage(pageIndex).use { page ->
            val pw = page.width.coerceAtLeast(1)
            val ph = page.height.coerceAtLeast(1)
            val scale = min(3f, maxEdgePx.toFloat() / max(pw, ph).toFloat()).coerceAtLeast(0.5f)
            val w = (pw * scale).roundToInt().coerceAtLeast(1)
            val h = (ph * scale).roundToInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        }
    }

    private fun countPagesAndVerifyPdf(file: File): Int {
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { it.pageCount }
        }
    }

    private fun readUriBytes(uri: Uri, maxBytes: Long): ByteArray {
        return context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArrayOutputStream()
            val tmp = ByteArray(32_768)
            var total = 0L
            while (true) {
                val n = input.read(tmp)
                if (n <= 0) break
                total += n
                require(total <= maxBytes) { "ファイルサイズが上限を超えています" }
                buf.write(tmp, 0, n)
            }
            buf.toByteArray()
        } ?: error("ファイルを開けませんでした")
    }

    private fun copyUriToTempFile(uri: Uri, prefix: String, ext: String): File {
        val out = File(context.cacheDir, "Essential-$prefix-${UUID.randomUUID()}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(out).use { fos -> input.copyTo(fos) }
        } ?: error("ファイルを開けませんでした")
        check(out.length() > 0L) { "参照ファイルが空です" }
        return out
    }

    internal fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name = "Essential-document"
        var size = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0)?.takeIf { it.isNotBlank() } ?: name
                size = if (c.isNull(1)) 0L else c.getLong(1)
            }
        }
        return name to size
    }

    private fun tempPdfFile(prefix: String): File =
        File(context.cacheDir, "Essential-$prefix-${UUID.randomUUID()}.pdf")

    private fun buildOutputName(prefix: String, ext: String): String =
        "$prefix-${System.currentTimeMillis() % 1_000_000}.$ext"

    private fun appendSuffixToPdfName(name: String, suffix: String): String {
        val base = name.substringBeforeLast('.').ifBlank { "Essential" }
        return "${base}_$suffix.pdf"
    }

    companion object {
        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            return String.format(Locale.US, "%.2f MB", mb)
        }
    }
}
