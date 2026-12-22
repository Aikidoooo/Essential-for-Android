package jp.essential.app.feature.lovepdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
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
import java.nio.ByteBuffer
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

    /** デコード済み画像と、EXIF 回転反映後の元画像寸法・元データサイズ。 */
    internal data class DecodedImageResult(
        val bitmap: Bitmap,
        val originalWidth: Int,
        val originalHeight: Int,
        val fileSizeBytes: Long,
    )

    /** ライブカメラ解析の 1 フレーム結果（回転後バッファ寸法を保持）。 */
    internal data class LiveDocumentDetection(
        val quad: NormalizedQuad?,
        val rotatedWidth: Int,
        val rotatedHeight: Int,
    )

    /**
     * ライブカメラの自動枠検出におけるジッター・誤ジャンプ・チラつきを抑止する安定化器。
     * - 微小変化はデッドゾーンで静止させる
     * - 大きく離れた候補は連続フレーム一致を確認するまで採用しない
     * - 変化量に応じた適応平滑化で追従性と静止安定性を両立する
     */
    internal class DocumentQuadStabilizer(
        private val deadZone: Float = 0.010f,
        private val jumpThreshold: Float = 0.12f,
        private val confirmJumpFrames: Int = 3,
        private val missingThreshold: Int = 5,
    ) {
        private var stableQuad: NormalizedQuad? = null
        private var pendingJumpQuad: NormalizedQuad? = null
        private var pendingJumpCount: Int = 0
        private var missingStreak: Int = 0
        private var lastRotatedW: Int = 1
        private var lastRotatedH: Int = 1

        /** 1 フレーム分の生検出結果を受け取り、安定化された結果を返す。 */
        fun update(raw: LiveDocumentDetection): LiveDocumentDetection {
            lastRotatedW = raw.rotatedWidth.coerceAtLeast(1)
            lastRotatedH = raw.rotatedHeight.coerceAtLeast(1)
            val candidate = raw.quad
            if (candidate == null) {
                pendingJumpQuad = null
                pendingJumpCount = 0
                missingStreak++
                if (missingStreak >= missingThreshold) {
                    stableQuad = null
                    return LiveDocumentDetection(null, lastRotatedW, lastRotatedH)
                }
                return LiveDocumentDetection(stableQuad, lastRotatedW, lastRotatedH)
            }

            missingStreak = 0
            val current = stableQuad
            if (current == null) {
                stableQuad = candidate
                pendingJumpQuad = null
                pendingJumpCount = 0
                return LiveDocumentDetection(stableQuad, lastRotatedW, lastRotatedH)
            }

            val dist = meanVertexDistance(current, candidate)
            if (dist < deadZone) {
                pendingJumpQuad = null
                pendingJumpCount = 0
                return LiveDocumentDetection(current, lastRotatedW, lastRotatedH)
            }

            if (dist > jumpThreshold) {
                val pending = pendingJumpQuad
                if (pending != null && meanVertexDistance(pending, candidate) <= jumpThreshold * 0.65f) {
                    pendingJumpCount++
                    pendingJumpQuad = lerpQuad(pending, candidate, 0.5f)
                } else {
                    pendingJumpQuad = candidate
                    pendingJumpCount = 1
                }
                if (pendingJumpCount >= confirmJumpFrames) {
                    stableQuad = pendingJumpQuad
                    pendingJumpQuad = null
                    pendingJumpCount = 0
                }
                return LiveDocumentDetection(stableQuad, lastRotatedW, lastRotatedH)
            }

            pendingJumpQuad = null
            pendingJumpCount = 0
            val alpha = ((dist - deadZone) / 0.08f).coerceIn(0.18f, 0.55f)
            stableQuad = lerpQuad(current, candidate, alpha)
            return LiveDocumentDetection(stableQuad, lastRotatedW, lastRotatedH)
        }

        /** 内部状態をリセットする。 */
        fun reset() {
            stableQuad = null
            pendingJumpQuad = null
            pendingJumpCount = 0
            missingStreak = 0
        }

        companion object {
            /** 2 つの四角形の 4 頂点平均ユークリッド距離を返す。 */
            internal fun meanVertexDistance(a: NormalizedQuad, b: NormalizedQuad): Float {
                val d0 = hypot(a.topLeftX - b.topLeftX, a.topLeftY - b.topLeftY)
                val d1 = hypot(a.topRightX - b.topRightX, a.topRightY - b.topRightY)
                val d2 = hypot(a.bottomRightX - b.bottomRightX, a.bottomRightY - b.bottomRightY)
                val d3 = hypot(a.bottomLeftX - b.bottomLeftX, a.bottomLeftY - b.bottomLeftY)
                return (d0 + d1 + d2 + d3) * 0.25f
            }

            private fun lerpQuad(a: NormalizedQuad, b: NormalizedQuad, t: Float): NormalizedQuad =
                NormalizedQuad(
                    topLeftX = a.topLeftX + (b.topLeftX - a.topLeftX) * t,
                    topLeftY = a.topLeftY + (b.topLeftY - a.topLeftY) * t,
                    topRightX = a.topRightX + (b.topRightX - a.topRightX) * t,
                    topRightY = a.topRightY + (b.topRightY - a.topRightY) * t,
                    bottomRightX = a.bottomRightX + (b.bottomRightX - a.bottomRightX) * t,
                    bottomRightY = a.bottomRightY + (b.bottomRightY - a.bottomRightY) * t,
                    bottomLeftX = a.bottomLeftX + (b.bottomLeftX - a.bottomLeftX) * t,
                    bottomLeftY = a.bottomLeftY + (b.bottomLeftY - a.bottomLeftY) * t,
                )
        }
    }

    /** 画像 URI を EXIF 回転補正付きで読み込む（最大長辺 maxEdgePx）。 */
    suspend fun decodeCorrectedSourceBitmap(
        context: Context,
        uri: Uri,
        maxEdgePx: Int = 2400,
    ): Bitmap = decodeSourceImage(context, uri, maxEdgePx).bitmap

    /**
     * 画像 URI を一時キャッシュへ安全にコピーしたうえで、BitmapFactory および ImageDecoder (API 28+) で読み込む。
     * 1 回限りの ContentProvider ストリームや HEIC/WebP 等の特殊形式にも対応する。
     */
    suspend fun decodeSourceImage(
        context: Context,
        uri: Uri,
        maxEdgePx: Int = 2400,
    ): DecodedImageResult = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, "Essential-imgsrc-${UUID.randomUUID()}")
        try {
            val copiedBytes = copyImageUriToTempFile(context, uri, tempFile)
            require(copiedBytes > 0L) { "画像ファイルが空です" }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tempFile.absolutePath, bounds)
            val rotation = runCatching {
                ExifInterface(tempFile.absolutePath).rotationDegrees
            }.getOrDefault(0)

            var rawOrigW = bounds.outWidth
            var rawOrigH = bounds.outHeight
            var decoded: Bitmap? = null

            if (rawOrigW > 0 && rawOrigH > 0) {
                var sample = 1
                while (max(rawOrigW, rawOrigH) / sample > maxEdgePx * 2) sample *= 2
                val raw = BitmapFactory.decodeFile(
                    tempFile.absolutePath,
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
                        }
                    },
                )
                if (raw != null) {
                    decoded = if (rotation != 0) {
                        val m = Matrix().apply { postRotate(rotation.toFloat()) }
                        Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also {
                            if (it !== raw) raw.recycle()
                        }
                    } else {
                        raw
                    }
                }
            }

            // HEIC / AVIF 等で BitmapFactory が失敗した場合は API 28+ の ImageDecoder にフォールバックする（EXIF 自動補正済み）。
            var imageDecoderUsed = false
            if (decoded == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                decoded = runCatching {
                    val src = ImageDecoder.createSource(tempFile)
                    ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                        val sw = info.size.width
                        val sh = info.size.height
                        if (sw > 0 && sh > 0) {
                            rawOrigW = sw
                            rawOrigH = sh
                            val longest = max(sw, sh)
                            if (longest > maxEdgePx) {
                                val s = maxEdgePx.toFloat() / longest.toFloat()
                                decoder.setTargetSize(
                                    (sw * s).roundToInt().coerceAtLeast(1),
                                    (sh * s).roundToInt().coerceAtLeast(1),
                                )
                            }
                        }
                    }
                }.getOrNull()
                if (decoded != null) imageDecoderUsed = true
            }

            val finalRaw = decoded ?: error("対応していない画像形式、または開けない画像です")
            val rotatedOrigW: Int
            val rotatedOrigH: Int
            if (!imageDecoderUsed && (rotation == 90 || rotation == 270)) {
                rotatedOrigW = rawOrigH.coerceAtLeast(finalRaw.width)
                rotatedOrigH = rawOrigW.coerceAtLeast(finalRaw.height)
            } else {
                rotatedOrigW = rawOrigW.coerceAtLeast(finalRaw.width)
                rotatedOrigH = rawOrigH.coerceAtLeast(finalRaw.height)
            }

            val longest = max(finalRaw.width, finalRaw.height)
            val resizedBitmap = if (longest > maxEdgePx) {
                val scale = maxEdgePx.toFloat() / longest
                val scaled = Bitmap.createScaledBitmap(
                    finalRaw,
                    (finalRaw.width * scale).roundToInt().coerceAtLeast(1),
                    (finalRaw.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
                if (scaled !== finalRaw) finalRaw.recycle()
                scaled
            } else {
                finalRaw
            }
            val resultBitmap = normalizeToSrgbOpaqueBitmap(resizedBitmap)
            if (resultBitmap !== resizedBitmap && !resizedBitmap.isRecycled) resizedBitmap.recycle()

            DecodedImageResult(
                bitmap = resultBitmap,
                originalWidth = rotatedOrigW,
                originalHeight = rotatedOrigH,
                fileSizeBytes = copiedBytes,
            )
        } finally {
            tempFile.delete()
        }
    }

    /**
     * 広色域 (Display P3 / BT2020 等)・RGBA_F16・HARDWARE・透過付き Bitmap を、
     * PDF 書き出し時に暗くならない標準 sRGB・不透明 ARGB_8888 ソフトウェア Bitmap へ安全に変換する。
     */
    internal fun normalizeToSrgbOpaqueBitmap(source: Bitmap): Bitmap {
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        val isHardware = source.config == Bitmap.Config.HARDWARE
        val isArgb8888 = source.config == Bitmap.Config.ARGB_8888
        val isSrgb = source.colorSpace == null || source.colorSpace == srgb
        if (!isHardware && isArgb8888 && isSrgb && !source.hasAlpha()) {
            return source
        }
        val safeW = source.width.coerceAtLeast(1)
        val safeH = source.height.coerceAtLeast(1)
        val out = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888, false, srgb)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = 255
            colorFilter = null
            xfermode = null
            isDither = false
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        out.setHasAlpha(false)
        return out
    }

    private fun copyImageUriToTempFile(context: Context, uri: Uri, dest: File): Long {
        if (uri.scheme == "file") {
            val filePath = uri.path ?: error("画像パスが無効です")
            val srcFile = File(filePath)
            require(srcFile.exists() && srcFile.canRead()) { "画像ファイルを開けませんでした" }
            srcFile.inputStream().use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            }
            return dest.length()
        }
        val opened = context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { out -> input.copyTo(out) }
            true
        } ?: false
        if (!opened) error("画像を開けませんでした")
        return dest.length()
    }

    /** 紙面らしき四角形輪郭を自動推定する（未検出時は余白付きデフォルト矩形を返す）。 */
    fun detectDocumentQuad(bitmap: Bitmap): NormalizedQuad {
        return detectDocumentQuadFromBitmapInternal(bitmap, requireStrictDocument = true)
            ?: detectDocumentQuadFromBitmapInternal(bitmap, requireStrictDocument = false)
            ?: NormalizedQuad(0.04f, 0.04f, 0.96f, 0.04f, 0.96f, 0.96f, 0.04f, 0.96f)
    }

    /** Bitmap から明確な書類四角形のみを検出する（未検出時は null）。 */
    fun detectLiveDocumentQuad(bitmap: Bitmap): NormalizedQuad? {
        return detectDocumentQuadFromBitmapInternal(bitmap, requireStrictDocument = true)
    }

    private fun detectDocumentQuadFromBitmapInternal(
        bitmap: Bitmap,
        requireStrictDocument: Boolean,
    ): NormalizedQuad? {
        val thumbEdge = 280
        val scale = thumbEdge.toFloat() / max(bitmap.width, bitmap.height).coerceAtLeast(1)
        val tw = (bitmap.width * scale).roundToInt().coerceIn(32, thumbEdge)
        val th = (bitmap.height * scale).roundToInt().coerceIn(32, thumbEdge)
        val small = Bitmap.createScaledBitmap(bitmap, tw, th, true)
        return try {
            val pixels = IntArray(tw * th)
            small.getPixels(pixels, 0, tw, 0, 0, tw, th)
            val luma = FloatArray(pixels.size)
            val chroma = FloatArray(pixels.size)
            for (i in pixels.indices) {
                val c = pixels[i]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
                chroma[i] = (max(r, max(g, b)) - min(r, min(g, b))).toFloat()
            }
            detectDocumentQuadInternal(
                luma = luma,
                chroma = chroma,
                width = tw,
                height = th,
                requireStrictDocument = requireStrictDocument,
            )
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }

    /** CameraX YUV_420_888 の Y プレーンから高速に正立縮小輝度を抽出し、書類四角形を認識する。 */
    fun detectLiveDocumentQuadFromYPlane(
        yBuffer: ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        width: Int,
        height: Int,
        rotationDegrees: Int,
    ): LiveDocumentDetection {
        if (width < 16 || height < 16) {
            return LiveDocumentDetection(null, width.coerceAtLeast(1), height.coerceAtLeast(1))
        }
        val normRot = ((rotationDegrees % 360) + 360) % 360
        val rotW = if (normRot == 90 || normRot == 270) height else width
        val rotH = if (normRot == 90 || normRot == 270) width else height
        val targetEdge = 200
        val scale = targetEdge.toFloat() / max(rotW, rotH).coerceAtLeast(1)
        val dw = (rotW * scale).roundToInt().coerceIn(32, targetEdge)
        val dh = (rotH * scale).roundToInt().coerceIn(32, targetEdge)
        val luma = FloatArray(dw * dh)
        val limit = yBuffer.limit()

        for (dy in 0 until dh) {
            val ry = ((dy + 0.5f) / dh * rotH).toInt().coerceIn(0, rotH - 1)
            for (dx in 0 until dw) {
                val rx = ((dx + 0.5f) / dw * rotW).toInt().coerceIn(0, rotW - 1)
                val sx: Int
                val sy: Int
                when (normRot) {
                    90 -> {
                        sx = ry
                        sy = height - 1 - rx
                    }
                    180 -> {
                        sx = width - 1 - rx
                        sy = height - 1 - ry
                    }
                    270 -> {
                        sx = width - 1 - ry
                        sy = rx
                    }
                    else -> {
                        sx = rx
                        sy = ry
                    }
                }
                val idx = sy * rowStride + sx * pixelStride
                luma[dy * dw + dx] = if (idx in 0 until limit) (yBuffer.get(idx).toInt() and 0xFF).toFloat() else 0f
            }
        }
        val quad = detectDocumentQuadFromLuma(luma, dw, dh, requireStrictDocument = true)
        return LiveDocumentDetection(quad = quad, rotatedWidth = rotW, rotatedHeight = rotH)
    }

    /** PreviewView.ScaleType.FILL_CENTER と一致する座標へ正規化 4 頂点を変換する。 */
    internal fun mapNormalizedQuadToFillCenter(
        quad: NormalizedQuad,
        sourceWidth: Int,
        sourceHeight: Int,
        viewWidth: Float,
        viewHeight: Float,
    ): List<Pair<Float, Float>> {
        val sw = sourceWidth.coerceAtLeast(1).toFloat()
        val sh = sourceHeight.coerceAtLeast(1).toFloat()
        val scale = max(viewWidth / sw, viewHeight / sh)
        val drawnW = sw * scale
        val drawnH = sh * scale
        val offsetX = (viewWidth - drawnW) * 0.5f
        val offsetY = (viewHeight - drawnH) * 0.5f
        return listOf(
            (offsetX + quad.topLeftX * drawnW) to (offsetY + quad.topLeftY * drawnH),
            (offsetX + quad.topRightX * drawnW) to (offsetY + quad.topRightY * drawnH),
            (offsetX + quad.bottomRightX * drawnW) to (offsetY + quad.bottomRightY * drawnH),
            (offsetX + quad.bottomLeftX * drawnW) to (offsetY + quad.bottomLeftY * drawnH),
        )
    }

    /** グレースケール配列から書類輪郭の 4 頂点を抽出する（JVM テスト兼用の純粋ロジック）。 */
    internal fun detectDocumentQuadFromLuma(
        luma: FloatArray,
        width: Int,
        height: Int,
        requireStrictDocument: Boolean = true,
    ): NormalizedQuad? {
        return detectDocumentQuadInternal(
            luma = luma,
            chroma = null,
            width = width,
            height = height,
            requireStrictDocument = requireStrictDocument,
        )
    }

    private data class HoughLine(
        val thetaIdx: Int,
        val cosT: Float,
        val sinT: Float,
        val rho: Float,
        val votes: Float,
        val midPos: Float, // 水平ならy相当、垂直ならx相当
    )

    private fun detectDocumentQuadInternal(
        luma: FloatArray,
        chroma: FloatArray?,
        width: Int,
        height: Int,
        requireStrictDocument: Boolean,
    ): NormalizedQuad? {
        if (width < 24 || height < 24 || luma.size < width * height) return null

        // 1. 3×3 メディアンフィルタで細かな印刷文字を消去しつつ紙の段差エッジを保持し、軽く平滑化する。
        val med = FloatArray(width * height)
        val win = FloatArray(9)
        for (y in 0 until height) {
            val y0 = max(0, y - 1)
            val y2 = min(height - 1, y + 1)
            for (x in 0 until width) {
                val x0 = max(0, x - 1)
                val x2 = min(width - 1, x + 1)
                win[0] = luma[y0 * width + x0]
                win[1] = luma[y0 * width + x]
                win[2] = luma[y0 * width + x2]
                win[3] = luma[y * width + x0]
                win[4] = luma[y * width + x]
                win[5] = luma[y * width + x2]
                win[6] = luma[y2 * width + x0]
                win[7] = luma[y2 * width + x]
                win[8] = luma[y2 * width + x2]
                // 部分ソート（上位5個目を取り出す）
                for (i in 0..4) {
                    var minIdx = i
                    for (j in i + 1 until 9) {
                        if (win[j] < win[minIdx]) minIdx = j
                    }
                    if (minIdx != i) {
                        val tmp = win[i]
                        win[i] = win[minIdx]
                        win[minIdx] = tmp
                    }
                }
                med[y * width + x] = win[4]
            }
        }

        val smooth = FloatArray(width * height)
        for (y in 0 until height) {
            val y0 = max(0, y - 1)
            val y1 = min(height - 1, y + 1)
            for (x in 0 until width) {
                val x0 = max(0, x - 1)
                val x1 = min(width - 1, x + 1)
                var sum = 0f
                var cnt = 0
                for (yy in y0..y1) {
                    val off = yy * width
                    for (xx in x0..x1) {
                        sum += med[off + xx]
                        cnt++
                    }
                }
                smooth[y * width + x] = sum / cnt
            }
        }

        val chromaSmooth = if (chroma != null && chroma.size >= width * height) {
            FloatArray(width * height).also { out ->
                for (y in 0 until height) {
                    val y0 = max(0, y - 1)
                    val y1 = min(height - 1, y + 1)
                    for (x in 0 until width) {
                        val x0 = max(0, x - 1)
                        val x1 = min(width - 1, x + 1)
                        var sum = 0f
                        var cnt = 0
                        for (yy in y0..y1) {
                            val off = yy * width
                            for (xx in x0..x1) {
                                sum += chroma[off + xx]
                                cnt++
                            }
                        }
                        out[y * width + x] = sum / cnt
                    }
                }
            }
        } else null

        // 2. Sobel 勾配（輝度 + 色差）と Non-Maximum Suppression
        val gxArr = FloatArray(width * height)
        val gyArr = FloatArray(width * height)
        val magArr = FloatArray(width * height)
        val magHist = IntArray(256)
        var magHistCount = 0

        for (y in 1 until height - 1) {
            val rUp = (y - 1) * width
            val rMid = y * width
            val rDn = (y + 1) * width
            for (x in 1 until width - 1) {
                val lgx = ((smooth[rUp + x + 1] + 2f * smooth[rMid + x + 1] + smooth[rDn + x + 1]) -
                    (smooth[rUp + x - 1] + 2f * smooth[rMid + x - 1] + smooth[rDn + x - 1])) * 0.25f
                val lgy = ((smooth[rDn + x - 1] + 2f * smooth[rDn + x] + smooth[rDn + x + 1]) -
                    (smooth[rUp + x - 1] + 2f * smooth[rUp + x] + smooth[rUp + x + 1])) * 0.25f
                var cgx = 0f
                var cgy = 0f
                if (chromaSmooth != null) {
                    cgx = ((chromaSmooth[rUp + x + 1] + 2f * chromaSmooth[rMid + x + 1] + chromaSmooth[rDn + x + 1]) -
                        (chromaSmooth[rUp + x - 1] + 2f * chromaSmooth[rMid + x - 1] + chromaSmooth[rDn + x - 1])) * 0.20f
                    cgy = ((chromaSmooth[rDn + x - 1] + 2f * chromaSmooth[rDn + x] + chromaSmooth[rDn + x + 1]) -
                        (chromaSmooth[rUp + x - 1] + 2f * chromaSmooth[rUp + x] + chromaSmooth[rUp + x + 1])) * 0.20f
                }
                val lMag = hypot(lgx, lgy)
                val cMag = hypot(cgx, cgy)
                val useChroma = cMag > lMag
                val gx = if (useChroma) cgx else lgx
                val gy = if (useChroma) cgy else lgy
                val mag = max(lMag, cMag)
                val idx = rMid + x
                gxArr[idx] = gx
                gyArr[idx] = gy
                magArr[idx] = mag
                magHist[mag.roundToInt().coerceIn(0, 255)]++
                magHistCount++
            }
        }

        val edgeThresh = max(7.5f, percentileFromHist(magHist, magHistCount, 0.84f) * 0.85f)
        val nmsArr = FloatArray(width * height)
        for (y in 2 until height - 2) {
            val row = y * width
            for (x in 2 until width - 2) {
                val idx = row + x
                val m = magArr[idx]
                if (m < edgeThresh) continue
                val ax = abs(gxArr[idx])
                val ay = abs(gyArr[idx])
                val isPeak = when {
                    ax > ay * 2.414f -> m >= magArr[idx - 1] && m >= magArr[idx + 1]
                    ay > ax * 2.414f -> m >= magArr[idx - width] && m >= magArr[idx + width]
                    gxArr[idx] * gyArr[idx] >= 0f -> m >= magArr[idx - width - 1] && m >= magArr[idx + width + 1]
                    else -> m >= magArr[idx - width + 1] && m >= magArr[idx + width - 1]
                }
                if (isPeak) nmsArr[idx] = m
            }
        }

        val candidates = ArrayList<NormalizedQuad>(96)

        // 3. 系統1: Oriented Hough 直線検出から 4 直線交点の四角形候補を生成
        collectHoughQuadCandidates(
            nms = nmsArr,
            gxArr = gxArr,
            gyArr = gyArr,
            w = width,
            h = height,
            edgeThresh = edgeThresh,
            out = candidates,
        )

        // 4. 系統2: マルチ閾値連結成分 + 輪郭直線フィッティング
        collectRegionQuadCandidates(
            smooth = smooth,
            chromaSmooth = chromaSmooth,
            w = width,
            h = height,
            out = candidates,
        )

        if (candidates.isEmpty()) return null

        // 5. 全候補を共通スコアリング関数で比較し、最良の書類四角形を選択
        var bestQuad: NormalizedQuad? = null
        var bestScore = Float.NEGATIVE_INFINITY
        for (cand in candidates) {
            val score = scoreDocumentCandidate(
                quad = cand,
                smooth = smooth,
                chromaSmooth = chromaSmooth,
                nms = nmsArr,
                gxArr = gxArr,
                gyArr = gyArr,
                w = width,
                h = height,
                requireStrictDocument = requireStrictDocument,
            )
            if (score > bestScore) {
                bestScore = score
                bestQuad = cand
            }
        }

        val minAcceptScore = if (requireStrictDocument) 0.42f else 0.16f
        return if (bestQuad != null && bestScore >= minAcceptScore) bestQuad else null
    }

    private fun percentileFromHist(hist: IntArray, total: Int, p: Float): Float {
        if (total <= 0) return 0f
        val target = (total * p).roundToInt().coerceIn(1, total)
        var acc = 0
        for (i in hist.indices) {
            acc += hist[i]
            if (acc >= target) return i.toFloat()
        }
        return (hist.size - 1).toFloat()
    }

    /** 勾配方向整合付き Oriented Hough 変換で水平系・垂直系の強直線を抽出し、四角形候補を組む。 */
    private fun collectHoughQuadCandidates(
        nms: FloatArray,
        gxArr: FloatArray,
        gyArr: FloatArray,
        w: Int,
        h: Int,
        edgeThresh: Float,
        out: ArrayList<NormalizedQuad>,
    ) {
        val numAngles = 90 // 0..178 deg, 2 deg step
        val cosTable = FloatArray(numAngles) { i -> kotlin.math.cos(Math.toRadians(i * 2.0)).toFloat() }
        val sinTable = FloatArray(numAngles) { i -> kotlin.math.sin(Math.toRadians(i * 2.0)).toFloat() }
        val maxRho = hypot(w.toFloat(), h.toFloat())
        val rhoStep = max(1.5f, min(w, h) / 140f)
        val rhoBins = ((2f * maxRho) / rhoStep).toInt() + 4
        val rhoOffset = maxRho / rhoStep + 1f
        val acc = FloatArray(numAngles * rhoBins)

        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                val idx = row + x
                val m = nms[idx]
                if (m <= 0f) continue
                val gx = gxArr[idx]
                val gy = gyArr[idx]
                val gNorm = hypot(gx, gy).coerceAtLeast(1e-4f)
                val nx = gx / gNorm
                val ny = gy / gNorm
                val weight = min(m / max(edgeThresh, 1f), 4f)
                // 勾配角度の周辺ビン (±16 deg = ±8 bins) だけ投票し、ノイズ交差票を防ぐ。
                var phiDeg = Math.toDegrees(kotlin.math.atan2(ny.toDouble(), nx.toDouble())).toFloat()
                if (phiDeg < 0f) phiDeg += 180f
                val centerBin = ((phiDeg / 2f).roundToInt() % numAngles + numAngles) % numAngles
                for (d in -8..8) {
                    val tIdx = (centerBin + d + numAngles) % numAngles
                    val c = cosTable[tIdx]
                    val s = sinTable[tIdx]
                    val align = abs(nx * c + ny * s)
                    if (align < 0.85f) continue
                    val rho = x * c + y * s
                    val rBin = (rho / rhoStep + rhoOffset).roundToInt().coerceIn(0, rhoBins - 1)
                    acc[tIdx * rhoBins + rBin] += weight * align
                }
            }
        }

        // ピーク抽出（3x5 NMS 相当）
        val minLineVotes = max(min(w, h) * 0.14f, 12f)
        val horizLines = ArrayList<HoughLine>()
        val vertLines = ArrayList<HoughLine>()

        for (tIdx in 0 until numAngles) {
            val deg = tIdx * 2
            val isHorizNormal = deg in 54..126 // 法線が上下寄り → 線は水平寄り (±36°)
            val isVertNormal = deg <= 36 || deg >= 144 // 法線が左右寄り → 線は垂直寄り (±36°)
            if (!isHorizNormal && !isVertNormal) continue

            val c = cosTable[tIdx]
            val s = sinTable[tIdx]
            for (rBin in 2 until rhoBins - 2) {
                val v = acc[tIdx * rhoBins + rBin]
                if (v < minLineVotes) continue
                var peak = true
                for (dt in -2..2) {
                    val nt = (tIdx + dt + numAngles) % numAngles
                    for (dr in -3..3) {
                        if (dt == 0 && dr == 0) continue
                        val nr = rBin + dr
                        if (nr in 0 until rhoBins && acc[nt * rhoBins + nr] > v) {
                            peak = false
                            break
                        }
                    }
                    if (!peak) break
                }
                if (!peak) continue

                val rho = (rBin - rhoOffset) * rhoStep
                val midPos = if (isHorizNormal) {
                    ((rho - (w * 0.5f) * c) / (if (abs(s) > 0.1f) s else 0.1f)) / max(1, h)
                } else {
                    ((rho - (h * 0.5f) * s) / (if (abs(c) > 0.1f) c else 0.1f)) / max(1, w)
                }
                val line = HoughLine(tIdx, c, s, rho, v, midPos)
                if (isHorizNormal) {
                    if (midPos in 0.015f..0.985f) horizLines.add(line)
                } else {
                    if (midPos in 0.015f..0.985f) vertLines.add(line)
                }
            }
        }

        fun pickSpread(src: List<HoughLine>, maxPick: Int, minGap: Float): List<HoughLine> {
            val res = ArrayList<HoughLine>()
            for (cand in src.sortedByDescending { it.votes }) {
                if (res.none { abs(it.midPos - cand.midPos) < minGap && abs(((it.thetaIdx - cand.thetaIdx + 90) % 180) - 90) <= 6 }) {
                    res.add(cand)
                    if (res.size >= maxPick) break
                }
            }
            return res
        }

        val topCands = pickSpread(horizLines.filter { it.midPos < 0.62f }, 5, 0.045f)
        val botCands = pickSpread(horizLines.filter { it.midPos > 0.38f }, 5, 0.045f)
        val leftCands = pickSpread(vertLines.filter { it.midPos < 0.62f }, 5, 0.045f)
        val rightCands = pickSpread(vertLines.filter { it.midPos > 0.38f }, 5, 0.045f)

        val wf = max(1, w - 1).toFloat()
        val hf = max(1, h - 1).toFloat()

        fun intersect(l1: HoughLine, l2: HoughLine): Pair<Float, Float>? {
            val det = l1.cosT * l2.sinT - l1.sinT * l2.cosT
            if (abs(det) < 0.35f) return null
            val px = (l1.rho * l2.sinT - l2.rho * l1.sinT) / det
            val py = (l1.cosT * l2.rho - l2.cosT * l1.rho) / det
            val nx = px / wf
            val ny = py / hf
            if (nx < -0.05f || nx > 1.05f || ny < -0.05f || ny > 1.05f) return null
            return nx.coerceIn(0f, 1f) to ny.coerceIn(0f, 1f)
        }

        for (top in topCands) {
            for (bot in botCands) {
                if (bot.midPos - top.midPos < 0.18f) continue
                for (left in leftCands) {
                    for (right in rightCands) {
                        if (right.midPos - left.midPos < 0.18f) continue
                        val tl = intersect(top, left) ?: continue
                        val tr = intersect(top, right) ?: continue
                        val br = intersect(bot, right) ?: continue
                        val bl = intersect(bot, left) ?: continue
                        val quad = NormalizedQuad(
                            topLeftX = tl.first, topLeftY = tl.second,
                            topRightX = tr.first, topRightY = tr.second,
                            bottomRightX = br.first, bottomRightY = br.second,
                            bottomLeftX = bl.first, bottomLeftY = bl.second,
                        )
                        if (isValidConvexDocumentQuad(quad)) out.add(quad)
                    }
                }
            }
        }
    }

    /** 複数レベルの適応領域分離＋輪郭直線当てはめで四角形候補を抽出する。 */
    private fun collectRegionQuadCandidates(
        smooth: FloatArray,
        chromaSmooth: FloatArray?,
        w: Int,
        h: Int,
        out: ArrayList<NormalizedQuad>,
    ) {
        val outerHist = IntArray(256)
        var outerCount = 0
        val innerHist = IntArray(256)
        var innerCount = 0
        val ringX = max(2, (w * 0.06f).roundToInt())
        val ringY = max(2, (h * 0.06f).roundToInt())
        val ix0 = w / 5
        val ix1 = (w * 4) / 5
        val iy0 = h / 5
        val iy1 = (h * 4) / 5

        for (y in 0 until h) {
            val isOuterY = y < ringY || y >= h - ringY
            val isInnerY = y in iy0 until iy1
            val off = y * w
            for (x in 0 until w) {
                val bin = smooth[off + x].roundToInt().coerceIn(0, 255)
                if (isOuterY || x < ringX || x >= w - ringX) {
                    outerHist[bin]++
                    outerCount++
                }
                if (isInnerY && x in ix0 until ix1) {
                    innerHist[bin]++
                    innerCount++
                }
            }
        }

        val outerMedian = percentileFromHist(outerHist, outerCount, 0.50f)
        val outerP75 = percentileFromHist(outerHist, outerCount, 0.75f)
        val innerMedian = percentileFromHist(innerHist, innerCount, 0.50f)
        val innerP75 = percentileFromHist(innerHist, innerCount, 0.75f)
        val innerP25 = percentileFromHist(innerHist, innerCount, 0.25f)

        val thresholds = ArrayList<Pair<Boolean, Float>>()
        val brightDiff = innerP75 - outerMedian
        val darkDiff = outerMedian - innerP25

        if (brightDiff >= 12f) {
            val ref = max(innerMedian, innerP75)
            thresholds.add(true to max(outerMedian + 10f, outerMedian + (ref - outerMedian) * 0.38f))
            thresholds.add(true to max(outerMedian + 14f, outerMedian + (ref - outerMedian) * 0.62f))
        }
        // 高明度紙が明るい机/白ケース上にある場合でも、より明るい帯と暗い影線境界で分離する高閾値候補を試す。
        if (innerP75 >= 145f) {
            thresholds.add(true to max(120f, innerMedian - 22f))
        }
        if (darkDiff >= 18f && outerP75 - innerP25 >= 18f) {
            val ref = min(innerMedian, innerP25)
            thresholds.add(false to min(outerMedian - 12f, outerMedian - (outerMedian - ref) * 0.42f))
        }

        val queue = IntArray(w * h)
        val rawMask = BooleanArray(w * h)
        val cleanMask = BooleanArray(w * h)
        val visited = BooleanArray(w * h)
        val compMask = BooleanArray(w * h)

        for ((isBright, thr) in thresholds) {
            for (i in rawMask.indices) {
                val lumHit = if (isBright) smooth[i] >= thr else smooth[i] <= thr
                val chromaOk = if (isBright && chromaSmooth != null && innerP75 >= 155f) {
                    chromaSmooth[i] <= 48f
                } else true
                rawMask[i] = lumHit && chromaOk
            }

            cleanMask.fill(false)
            for (y in 1 until h - 1) {
                for (x in 1 until w - 1) {
                    var hits = 0
                    for (yy in y - 1..y + 1) {
                        val rowOff = yy * w
                        for (xx in x - 1..x + 1) {
                            if (rawMask[rowOff + xx]) hits++
                        }
                    }
                    cleanMask[y * w + x] = hits >= 5
                }
            }

            visited.fill(false)
            var bestComp = IntArray(0)
            var bestCount = 0
            for (sy in iy0 until iy1) {
                for (sx in ix0 until ix1) {
                    val start = sy * w + sx
                    if (!cleanMask[start] || visited[start]) continue
                    var head = 0
                    var tail = 0
                    queue[tail++] = start
                    visited[start] = true
                    while (head < tail) {
                        val cur = queue[head++]
                        val cx = cur % w
                        val cy = cur / w
                        if (cx > 0) {
                            val n = cur - 1
                            if (cleanMask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                        }
                        if (cx + 1 < w) {
                            val n = cur + 1
                            if (cleanMask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                        }
                        if (cy > 0) {
                            val n = cur - w
                            if (cleanMask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                        }
                        if (cy + 1 < h) {
                            val n = cur + w
                            if (cleanMask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                        }
                    }
                    if (tail > bestCount) {
                        bestCount = tail
                        bestComp = queue.copyOf(tail)
                    }
                }
            }

            val areaFrac = bestCount.toFloat() / (w * h).toFloat()
            if (areaFrac !in 0.08f..0.93f) continue

            compMask.fill(false)
            for (idx in bestComp) compMask[idx] = true

            val bx = ArrayList<Int>(bestCount / 4)
            val by = ArrayList<Int>(bestCount / 4)
            for (idx in bestComp) {
                val x = idx % w
                val y = idx / w
                val isBorder = x <= 1 || x >= w - 2 || y <= 1 || y >= h - 2 ||
                    !compMask[idx - 1] || !compMask[idx + 1] || !compMask[idx - w] || !compMask[idx + w]
                if (isBorder) {
                    bx.add(x)
                    by.add(y)
                }
            }
            if (bx.size < 16) continue

            val topK = (bx.size * 0.015f).roundToInt().coerceIn(2, 6)
            fun robustCorner(scoreFn: (Int, Int) -> Int): Pair<Float, Float> {
                val scored = IntArray(bx.size) { i -> scoreFn(bx[i], by[i]) }
                val order = (0 until bx.size).sortedBy { scored[it] }
                val picked = order.take(topK)
                val xs = picked.map { bx[it] }.sorted()
                val ys = picked.map { by[it] }.sorted()
                val mx = xs[xs.size / 2].toFloat() / max(1, w - 1)
                val my = ys[ys.size / 2].toFloat() / max(1, h - 1)
                return mx.coerceIn(0f, 1f) to my.coerceIn(0f, 1f)
            }

            val tl = robustCorner { x, y -> x + y }
            val tr = robustCorner { x, y -> -(x - y) }
            val br = robustCorner { x, y -> -(x + y) }
            val bl = robustCorner { x, y -> x - y }

            val rawQuad = NormalizedQuad(
                tl.first, tl.second, tr.first, tr.second,
                br.first, br.second, bl.first, bl.second,
            )
            if (isValidConvexDocumentQuad(rawQuad)) out.add(rawQuad)

            // 輪郭点群から 4 辺それぞれへロバスト直線を当てはめ、小物の突起を切り落とした四角形も候補に追加する。
            fitEdgesQuadFromBoundary(rawQuad, bx, by, w, h)?.let { fitted ->
                if (isValidConvexDocumentQuad(fitted)) out.add(fitted)
            }
        }
    }

    /** 仮四角形の 4 辺近傍の輪郭点群へ反復加重直線フィット（IRLS）を行い交点 4 頂点を算出する。 */
    private fun fitEdgesQuadFromBoundary(
        seed: NormalizedQuad,
        bx: List<Int>,
        by: List<Int>,
        w: Int,
        h: Int,
    ): NormalizedQuad? {
        val wf = max(1, w - 1).toFloat()
        val hf = max(1, h - 1).toFloat()
        val tolPx = max(4f, min(w, h) * 0.055f)

        data class Line2D(val a: Float, val b: Float, val c: Float) // ax + by = c

        fun fitEdge(ax: Float, ay: Float, bxPt: Float, byPt: Float, horizontal: Boolean): Line2D? {
            val p1x = ax * wf
            val p1y = ay * hf
            val p2x = bxPt * wf
            val p2y = byPt * hf
            val dx = p2x - p1x
            val dy = p2y - p1y
            val len = hypot(dx, dy)
            if (len < 12f) return null
            val nx = -dy / len
            val ny = dx / len
            val ptsX = ArrayList<Float>()
            val ptsY = ArrayList<Float>()
            for (i in bx.indices) {
                val px = bx[i].toFloat()
                val py = by[i].toFloat()
                val along = ((px - p1x) * dx + (py - p1y) * dy) / (len * len)
                if (along !in 0.12f..0.88f) continue
                val dist = abs((px - p1x) * nx + (py - p1y) * ny)
                if (dist <= tolPx) {
                    ptsX.add(px)
                    ptsY.add(py)
                }
            }
            if (ptsX.size < 6) return null

            // y = m*x + q (horizontal) or x = m*y + q (vertical) with 2-pass Huber weighting
            val weights = FloatArray(ptsX.size) { 1f }
            var m = 0f
            var q = 0f
            for (pass in 0 until 2) {
                var sw = 0f
                var sx = 0f
                var sy = 0f
                var sxx = 0f
                var sxy = 0f
                for (i in ptsX.indices) {
                    val u = if (horizontal) ptsX[i] else ptsY[i]
                    val v = if (horizontal) ptsY[i] else ptsX[i]
                    val wt = weights[i]
                    sw += wt
                    sx += wt * u
                    sy += wt * v
                    sxx += wt * u * u
                    sxy += wt * u * v
                }
                val denom = sw * sxx - sx * sx
                if (abs(denom) < 1e-4f) return null
                m = (sw * sxy - sx * sy) / denom
                q = (sy - m * sx) / sw
                for (i in ptsX.indices) {
                    val u = if (horizontal) ptsX[i] else ptsY[i]
                    val v = if (horizontal) ptsY[i] else ptsX[i]
                    val err = abs(v - (m * u + q))
                    weights[i] = 1f / max(1f, err)
                }
            }
            return if (horizontal) Line2D(-m, 1f, q) else Line2D(1f, -m, q)
        }

        val topL = fitEdge(seed.topLeftX, seed.topLeftY, seed.topRightX, seed.topRightY, true) ?: return null
        val botL = fitEdge(seed.bottomLeftX, seed.bottomLeftY, seed.bottomRightX, seed.bottomRightY, true) ?: return null
        val leftL = fitEdge(seed.topLeftX, seed.topLeftY, seed.bottomLeftX, seed.bottomLeftY, false) ?: return null
        val rightL = fitEdge(seed.topRightX, seed.topRightY, seed.bottomRightX, seed.bottomRightY, false) ?: return null

        fun intersect(l1: Line2D, l2: Line2D): Pair<Float, Float>? {
            val det = l1.a * l2.b - l1.b * l2.a
            if (abs(det) < 0.25f) return null
            val px = (l1.c * l2.b - l2.c * l1.b) / det
            val py = (l1.a * l2.c - l2.a * l1.c) / det
            val nx = px / wf
            val ny = py / hf
            if (nx < -0.04f || nx > 1.04f || ny < -0.04f || ny > 1.04f) return null
            return nx.coerceIn(0f, 1f) to ny.coerceIn(0f, 1f)
        }

        val tl = intersect(topL, leftL) ?: return null
        val tr = intersect(topL, rightL) ?: return null
        val br = intersect(botL, rightL) ?: return null
        val bl = intersect(botL, leftL) ?: return null
        return NormalizedQuad(tl.first, tl.second, tr.first, tr.second, br.first, br.second, bl.first, bl.second)
    }

    /** 全候補をエッジ整合度・内外コントラスト・幾何妥当性・紙面均質性で統一採点する。 */
    private fun scoreDocumentCandidate(
        quad: NormalizedQuad,
        smooth: FloatArray,
        chromaSmooth: FloatArray?,
        nms: FloatArray,
        gxArr: FloatArray,
        gyArr: FloatArray,
        w: Int,
        h: Int,
        requireStrictDocument: Boolean,
    ): Float {
        if (!isValidConvexDocumentQuad(quad)) return Float.NEGATIVE_INFINITY
        val pts = listOf(
            quad.topLeftX to quad.topLeftY,
            quad.topRightX to quad.topRightY,
            quad.bottomRightX to quad.bottomRightY,
            quad.bottomLeftX to quad.bottomLeftY,
        )

        // 内角が現実的な遠近範囲（約 50°〜130°）に収まっているか検証する。
        for (i in 0 until 4) {
            val prev = pts[(i + 3) % 4]
            val cur = pts[i]
            val next = pts[(i + 1) % 4]
            val v1x = prev.first - cur.first
            val v1y = prev.second - cur.second
            val v2x = next.first - cur.first
            val v2y = next.second - cur.second
            val n1 = hypot(v1x, v1y).coerceAtLeast(1e-4f)
            val n2 = hypot(v2x, v2y).coerceAtLeast(1e-4f)
            val cosA = ((v1x * v2x + v1y * v2y) / (n1 * n2)).coerceIn(-1f, 1f)
            if (abs(cosA) > 0.64f) return Float.NEGATIVE_INFINITY
        }

        var strongEdges = 0
        var edgeHitSum = 0f
        var contrastSum = 0f
        var frameBorderEdges = 0

        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val dx = b.first - a.first
            val dy = b.second - a.second
            val len = hypot(dx, dy).coerceAtLeast(1e-4f)
            val inNx = -dy / len
            val inNy = dx / len
            // 辺の法線ベクトル（スクリーン比を補正したピクセル単位方向）
            val pDx = dx * (w - 1)
            val pDy = dy * (h - 1)
            val pLen = hypot(pDx, pDy).coerceAtLeast(1f)
            val pNx = -pDy / pLen
            val pNy = pDx / pLen

            var hits = 0f
            var diffAcc = 0f
            var inSamples = 0
            var onImageBoundaryCount = 0
            val steps = 20
            for (s in 2..steps - 2) {
                val t = s / steps.toFloat()
                val px = a.first + dx * t
                val py = a.second + dy * t
                if (px < 0.025f || px > 0.975f || py < 0.025f || py > 0.975f) {
                    onImageBoundaryCount++
                    continue
                }
                inSamples++
                val cx = (px * (w - 1)).roundToInt().coerceIn(2, w - 3)
                val cy = (py * (h - 1)).roundToInt().coerceIn(2, h - 3)

                // 法線方向 ±2.5px の近傍でエッジ強度＋方向整合を確認
                var localBestEdge = 0f
                for (d in -2..2) {
                    val ex = (cx + pNx * d).roundToInt().coerceIn(2, w - 3)
                    val ey = (cy + pNy * d).roundToInt().coerceIn(2, h - 3)
                    val eIdx = ey * w + ex
                    val em = nms[eIdx]
                    if (em > 0f) {
                        val gNorm = hypot(gxArr[eIdx], gyArr[eIdx]).coerceAtLeast(1e-4f)
                        val align = abs((gxArr[eIdx] * pNx + gyArr[eIdx] * pNy) / gNorm)
                        if (align >= 0.62f) {
                            localBestEdge = max(localBestEdge, em * align)
                        }
                    }
                }
                if (localBestEdge >= 6.5f) {
                    hits += min(1f, localBestEdge / 18f)
                } else {
                    // 薄い影線（周囲両側より 4 以上暗い境界）の補助確認
                    val cL = smooth[cy * w + cx]
                    val ix = ((px + inNx * 0.032f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
                    val iy = ((py + inNy * 0.032f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
                    val ox = ((px - inNx * 0.032f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
                    val oy = ((py - inNy * 0.032f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
                    val sideMin = min(smooth[iy * w + ix], smooth[oy * w + ox])
                    if (sideMin - cL >= 5f) hits += 0.55f
                }

                val ix = ((px + inNx * 0.04f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
                val iy = ((py + inNy * 0.04f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
                val ox = ((px - inNx * 0.04f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
                val oy = ((py - inNy * 0.04f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
                var stepDiff = abs(smooth[iy * w + ix] - smooth[oy * w + ox])
                if (chromaSmooth != null) {
                    stepDiff = max(stepDiff, abs(chromaSmooth[iy * w + ix] - chromaSmooth[oy * w + ox]) * 0.85f)
                }
                diffAcc += stepDiff
            }

            if (onImageBoundaryCount > (steps - 3) / 2) {
                frameBorderEdges++
                // 画像の枠縁そのままの辺には高いスコアを与えず、明らかな実紙辺を優先させる。
                edgeHitSum += 0.28f
                contrastSum += 8f
            } else if (inSamples > 0) {
                val hitRatio = hits / inSamples
                val avgDiff = diffAcc / inSamples
                edgeHitSum += hitRatio
                contrastSum += avgDiff
                if (hitRatio >= 0.42f || avgDiff >= 13f) strongEdges++
            }
        }

        if (requireStrictDocument && (strongEdges + frameBorderEdges < 3 || strongEdges < 2)) {
            return Float.NEGATIVE_INFINITY
        }

        // 四角形内部の紙面均質性・背景小物混入ペナルティを計測
        val gridSamples = 8
        val innerLums = ArrayList<Float>(gridSamples * gridSamples)
        var colorfulOrDarkClutter = 0
        for (gy in 1..gridSamples) {
            val v = 0.09f + 0.82f * (gy / (gridSamples + 1f))
            val lx = quad.topLeftX + (quad.bottomLeftX - quad.topLeftX) * v
            val ly = quad.topLeftY + (quad.bottomLeftY - quad.topLeftY) * v
            val rx = quad.topRightX + (quad.bottomRightX - quad.topRightX) * v
            val ry = quad.topRightY + (quad.bottomRightY - quad.topRightY) * v
            for (gx in 1..gridSamples) {
                val u = 0.09f + 0.82f * (gx / (gridSamples + 1f))
                val sx = ((lx + (rx - lx) * u) * (w - 1)).roundToInt().coerceIn(0, w - 1)
                val sy = ((ly + (ry - ly) * u) * (h - 1)).roundToInt().coerceIn(0, h - 1)
                val pIdx = sy * w + sx
                innerLums.add(smooth[pIdx])
                if (chromaSmooth != null && chromaSmooth[pIdx] > 42f) {
                    colorfulOrDarkClutter++
                }
            }
        }
        innerLums.sort()
        val innerMedian = innerLums[innerLums.size / 2]
        val innerP20 = innerLums[(innerLums.size * 0.2f).toInt()]
        val spread = innerLums[(innerLums.size * 0.85f).toInt()] - innerP20
        val clutterPenalty = (colorfulOrDarkClutter.toFloat() / innerLums.size) * 0.55f +
            (max(0f, spread - 46f) / 140f) * 0.25f +
            frameBorderEdges * 0.14f

        val edgeScore = edgeHitSum / 4f // 0..1
        val contrastScore = min(1f, (contrastSum / 4f) / 48f) // 0..1
        val homogeneityBonus = if (innerMedian >= 120f) 0.12f else 0.05f

        val totalScore = edgeScore * 0.68f + contrastScore * 0.30f + homogeneityBonus - clutterPenalty
        return if (requireStrictDocument && edgeScore < 0.24f && contrastScore < 0.26f) {
            Float.NEGATIVE_INFINITY
        } else {
            totalScore
        }
    }

    private fun isValidConvexDocumentQuad(q: NormalizedQuad): Boolean {
        val pts = listOf(
            q.topLeftX to q.topLeftY,
            q.topRightX to q.topRightY,
            q.bottomRightX to q.bottomRightY,
            q.bottomLeftX to q.bottomLeftY,
        )
        // 各辺の長さチェック
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            if (hypot(b.first - a.first, b.second - a.second) < 0.16f) return false
        }
        // スクリーン座標（Y下向き）での時計回り凸四角形チェック（外積が全て > 0）
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.first - a.first) * (c.second - b.second) - (b.second - a.second) * (c.first - b.first)
            if (cross <= 0.01f) return false
        }
        // Shoelace 面積チェック
        var area = 0f
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            area += a.first * b.second - b.first * a.second
        }
        val absArea = abs(area) * 0.5f
        return absArea in 0.10f..0.94f
    }

    /** 4頂点座標で透視台形補正した高精細ドキュメント画像を生成する。 */
    fun warpDocumentPerspective(source: Bitmap, quad: NormalizedQuad, maxOutputEdge: Int = 2400): Bitmap {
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

    /** 局所背景推定（照明ムラ・色かぶり除去）で紙地を純白側へ正規化し、OCR と切り抜きの精度を高める。 */
    internal fun normalizeDocumentLighting(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val norm = normalizeDocumentLightingPixels(pixels, w, h)
        return Bitmap.createBitmap(norm, w, h, Bitmap.Config.ARGB_8888)
    }

    /** ピクセル配列に対して照明・色かぶり正規化を実行する純粋関数。 */
    internal fun normalizeDocumentLightingPixels(pixels: IntArray, w: Int, h: Int): IntArray {
        if (w < 8 || h < 8 || pixels.size < w * h) return pixels.copyOf()
        val gw = 24
        val gh = 24
        val bgR = FloatArray(gw * gh)
        val bgG = FloatArray(gw * gh)
        val bgB = FloatArray(gw * gh)
        val bgLum = FloatArray(gw * gh)
        val allCellLums = ArrayList<Float>(gw * gh)

        for (gy in 0 until gh) {
            val y0 = (gy * h) / gh
            val y1 = (((gy + 1) * h) / gh).coerceAtMost(h)
            for (gx in 0 until gw) {
                val x0 = (gx * w) / gw
                val x1 = (((gx + 1) * w) / gw).coerceAtMost(w)
                val stepX = max(1, (x1 - x0) / 8)
                val stepY = max(1, (y1 - y0) / 8)
                val samples = ArrayList<Pair<Int, Int>>(64)
                var y = y0
                while (y < y1) {
                    var x = x0
                    val off = y * w
                    while (x < x1) {
                        val c = pixels[off + x]
                        val lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                        samples.add(lum to c)
                        x += stepX
                    }
                    y += stepY
                }
                val idx = gy * gw + gx
                if (samples.isEmpty()) {
                    bgR[idx] = 255f; bgG[idx] = 255f; bgB[idx] = 255f; bgLum[idx] = 255f
                } else {
                    samples.sortBy { it.first }
                    val pick = samples[((samples.size - 1) * 0.90f).roundToInt().coerceIn(0, samples.lastIndex)]
                    bgR[idx] = max(40f, Color.red(pick.second).toFloat())
                    bgG[idx] = max(40f, Color.green(pick.second).toFloat())
                    bgB[idx] = max(40f, Color.blue(pick.second).toFloat())
                    bgLum[idx] = pick.first.toFloat()
                    allCellLums.add(bgLum[idx])
                }
            }
        }

        // ページ全体の紙地明るさ分布から、黒帯や濃色図版セル（明らかに暗いセル）を除外して周囲の紙地で補間する。
        allCellLums.sort()
        val paperRefLum = if (allCellLums.isNotEmpty()) {
            allCellLums[((allCellLums.size - 1) * 0.72f).roundToInt().coerceIn(0, allCellLums.lastIndex)]
        } else 220f
        val valid = BooleanArray(gw * gh) { i -> bgLum[i] >= paperRefLum * 0.74f }

        val interpR = FloatArray(gw * gh)
        val interpG = FloatArray(gw * gh)
        val interpB = FloatArray(gw * gh)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val idx = gy * gw + gx
                if (valid[idx]) {
                    interpR[idx] = bgR[idx]
                    interpG[idx] = bgG[idx]
                    interpB[idx] = bgB[idx]
                } else {
                    var wSum = 0f
                    var sr = 0f
                    var sg = 0f
                    var sb = 0f
                    for (ny in max(0, gy - 5)..min(gh - 1, gy + 5)) {
                        for (nx in max(0, gx - 5)..min(gw - 1, gx + 5)) {
                            val ni = ny * gw + nx
                            if (!valid[ni]) continue
                            val d2 = ((nx - gx) * (nx - gx) + (ny - gy) * (ny - gy)).toFloat().coerceAtLeast(1f)
                            val wt = 1f / d2
                            wSum += wt
                            sr += bgR[ni] * wt
                            sg += bgG[ni] * wt
                            sb += bgB[ni] * wt
                        }
                    }
                    if (wSum > 0f) {
                        interpR[idx] = sr / wSum
                        interpG[idx] = sg / wSum
                        interpB[idx] = sb / wSum
                    } else {
                        interpR[idx] = bgR[idx]
                        interpG[idx] = bgG[idx]
                        interpB[idx] = bgB[idx]
                    }
                }
            }
        }

        // 3×3 空間平滑化でブロック境界の段差・ピンク残差シミを消す。
        val propR = FloatArray(gw * gh)
        val propG = FloatArray(gw * gh)
        val propB = FloatArray(gw * gh)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                var cnt = 0
                var sr = 0f
                var sg = 0f
                var sb = 0f
                for (dy in -1..1) {
                    val ny = (gy + dy).coerceIn(0, gh - 1)
                    for (dx in -1..1) {
                        val nx = (gx + dx).coerceIn(0, gw - 1)
                        val ni = ny * gw + nx
                        sr += interpR[ni]; sg += interpG[ni]; sb += interpB[ni]
                        cnt++
                    }
                }
                val idx = gy * gw + gx
                propR[idx] = max(60f, sr / cnt)
                propG[idx] = max(60f, sg / cnt)
                propB[idx] = max(60f, sb / cnt)
            }
        }

        val out = IntArray(w * h)
        for (y in 0 until h) {
            val fy = ((y + 0.5f) / h) * (gh - 1)
            val gy0 = fy.toInt().coerceIn(0, gh - 2)
            val gy1 = gy0 + 1
            val ty = (fy - gy0).coerceIn(0f, 1f)
            val rowOff = y * w
            for (x in 0 until w) {
                val fx = ((x + 0.5f) / w) * (gw - 1)
                val gx0 = fx.toInt().coerceIn(0, gw - 2)
                val gx1 = gx0 + 1
                val tx = (fx - gx0).coerceIn(0f, 1f)

                val i00 = gy0 * gw + gx0
                val i10 = gy0 * gw + gx1
                val i01 = gy1 * gw + gx0
                val i11 = gy1 * gw + gx1

                val estR = (propR[i00] * (1f - tx) + propR[i10] * tx) * (1f - ty) +
                    (propR[i01] * (1f - tx) + propR[i11] * tx) * ty
                val estG = (propG[i00] * (1f - tx) + propG[i10] * tx) * (1f - ty) +
                    (propG[i01] * (1f - tx) + propG[i11] * tx) * ty
                val estB = (propB[i00] * (1f - tx) + propB[i10] * tx) * (1f - ty) +
                    (propB[i01] * (1f - tx) + propB[i11] * tx) * ty

                val c = pixels[rowOff + x]
                var nr = ((Color.red(c) * 254f) / max(estR, 70f)).roundToInt().coerceIn(0, 255)
                var ng = ((Color.green(c) * 254f) / max(estG, 70f)).roundToInt().coerceIn(0, 255)
                var nb = ((Color.blue(c) * 254f) / max(estB, 70f)).roundToInt().coerceIn(0, 255)

                val minC = min(nr, min(ng, nb))
                val maxC = max(nr, max(ng, nb))
                // 薄いグレー文字や細罫線を白飛びさせないようクリップ閾値を引き締める。
                if (minC >= 232 && (maxC - minC) <= 22) {
                    nr = 255; ng = 255; nb = 255
                }
                out[rowOff + x] = Color.rgb(nr, ng, nb)
            }
        }
        return out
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

        // 0. 照明ムラ・色かぶり正規化 + 微細傾き自動補正（±4°以内の残留スキューを解消）
        val litNormalized = normalizeDocumentLighting(correctedBitmap)
        val cleanBitmap = deskewDocumentIfNeeded(litNormalized)
        if (cleanBitmap !== litNormalized && !litNormalized.isRecycled) litNormalized.recycle()

        // 1. ML Kit による高精度テキスト認識（日本語・英語混在対応）
        val recognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        val recognizedText: Text = try {
            recognizer.process(InputImage.fromBitmap(cleanBitmap, 0)).awaitTask()
        } finally {
            recognizer.close()
        }

        // 2. 画像のグレースケール・局所適応二値化（細線・小さな記号を保持する高精細スケール）
        val analysisScale = min(1f, 1440f / max(imgW, imgH).toFloat())
        val aw = (imgW * analysisScale).roundToInt().coerceAtLeast(64)
        val ah = (imgH * analysisScale).roundToInt().coerceAtLeast(64)
        val analysisBitmap = if (aw != imgW || ah != imgH) {
            Bitmap.createScaledBitmap(cleanBitmap, aw, ah, true)
        } else cleanBitmap

        val aPixels = IntArray(aw * ah)
        analysisBitmap.getPixels(aPixels, 0, aw, 0, 0, aw, ah)
        val binary = adaptiveThreshold(aPixels, aw, ah)

        // 3. 要素単位・行単位バウンディングボックス収集（要素単位で文字中心マスクを作ると罫線が保護される）
        val rawElementRectsAnalysis = ArrayList<Rect>()
        val rawLineRectsAnalysis = ArrayList<Rect>()
        for (block in recognizedText.textBlocks) {
            for (line in block.lines) {
                val lineBox = line.boundingBox ?: continue
                val ll = (lineBox.left * analysisScale).roundToInt().coerceIn(0, aw - 1)
                val lt = (lineBox.top * analysisScale).roundToInt().coerceIn(0, ah - 1)
                val lr = (lineBox.right * analysisScale).roundToInt().coerceIn(ll + 1, aw)
                val lb = (lineBox.bottom * analysisScale).roundToInt().coerceIn(lt + 1, ah)
                rawLineRectsAnalysis.add(Rect(ll, lt, lr, lb))

                val elements = line.elements
                if (elements.isEmpty()) {
                    rawElementRectsAnalysis.add(Rect(ll, lt, lr, lb))
                } else {
                    for (el in elements) {
                        val eb = el.boundingBox ?: continue
                        val l = (eb.left * analysisScale).roundToInt().coerceIn(0, aw - 1)
                        val t = (eb.top * analysisScale).roundToInt().coerceIn(0, ah - 1)
                        val r = (eb.right * analysisScale).roundToInt().coerceIn(l + 1, aw)
                        val b = (eb.bottom * analysisScale).roundToInt().coerceIn(t + 1, ah)
                        rawElementRectsAnalysis.add(Rect(l, t, r, b))
                    }
                }
            }
        }

        // 4. 文字要素中心だけを抑えた上で水平・垂直罫線（スキャン外周縁ゴミ除外・スナップ整列）および表・塗りつぶしを抽出
        val lineBinary = binary.copyOf()
        val borderMarginX = max(8, (aw * 0.025f).roundToInt())
        val borderMarginY = max(8, (ah * 0.025f).roundToInt())
        for (y in 0 until ah) {
            val rowOff = y * aw
            val isBorderY = y < borderMarginY || y >= ah - borderMarginY
            for (x in 0 until aw) {
                if (isBorderY || x < borderMarginX || x >= aw - borderMarginX) {
                    lineBinary[rowOff + x] = false
                }
            }
        }
        for (r in rawElementRectsAnalysis) {
            val insetX = min(2, max(1, r.width() / 7))
            val insetY = max(1, (r.height() * 0.14f).roundToInt())
            val yStart = (r.top + insetY).coerceIn(0, ah)
            val yEnd = (r.bottom - insetY).coerceIn(yStart, ah)
            val xStart = (r.left + insetX).coerceIn(0, aw)
            val xEnd = (r.right - insetX).coerceIn(xStart, aw)
            for (y in yStart until yEnd) {
                val rowOff = y * aw
                for (x in xStart until xEnd) {
                    lineBinary[rowOff + x] = false
                }
            }
        }

        val detectedSegs = detectHorizontalAndVerticalSegments(lineBinary, aPixels, aw, ah)
        val analysisToPt = pageWidthPt / aw.toFloat()
        val (tables, standaloneLines, tableRectsAnalysis) = buildTablesFromSegments(
            segments = detectedSegs,
            pixels = aPixels,
            aw = aw,
            ah = ah,
            analysisToPt = analysisToPt,
        )

        val rectFills = detectFilledBoxes(
            pixels = aPixels,
            binary = binary,
            aw = aw,
            ah = ah,
            tableRects = tableRectsAnalysis,
            analysisToPt = analysisToPt,
        )

        // 5. テキスト行の水平ギャップ・縦罫線分割とスタイル推定（濃色帯・濃セル上の白抜き文字にも対応）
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
            fills = rectFills,
            segments = detectedSegs,
        )

        // 分割確定後の各テキスト行矩形で図版切り抜きマスクを更新
        val splitLineRectsAnalysis = scannedBlocks.flatMap { blk ->
            blk.lines.map { ln ->
                val l = (ln.leftPt / analysisToPt).roundToInt().coerceIn(0, aw - 1)
                val t = (ln.topPt / analysisToPt).roundToInt().coerceIn(0, ah - 1)
                val r = ((ln.leftPt + ln.widthPt) / analysisToPt).roundToInt().coerceIn(l + 1, aw)
                val b = ((ln.topPt + ln.heightPt) / analysisToPt).roundToInt().coerceIn(t + 1, ah)
                Rect(l, t, r, b)
            }
        }
        val maskTextRects = if (splitLineRectsAnalysis.isNotEmpty()) splitLineRectsAnalysis else rawLineRectsAnalysis

        // 6. 非テキスト図版（幾何図形・イラスト・手書き・グラフ）の高精度切り抜き
        // 実際にベクター採用された線分（表罫線＋単独長線分）のみ除外し、図形の一部が消えるのを防ぐ。
        val adoptedPtSegments = tables.flatMap { it.segments } + standaloneLines
        val graphics = extractGraphicRegions(
            cleanBitmap = cleanBitmap,
            aPixels = aPixels,
            binary = binary,
            aw = aw,
            ah = ah,
            analysisScale = analysisScale,
            pxToPt = pxToPt,
            textRects = maskTextRects,
            adoptedPtSegments = adoptedPtSegments,
            tableRects = tableRectsAnalysis,
            tables = tables,
            fills = rectFills,
        )

        if (analysisBitmap !== cleanBitmap) analysisBitmap.recycle()

        ScannedDocumentPage(
            id = UUID.randomUUID().toString(),
            pageWidthPt = pageWidthPt,
            pageHeightPt = pageHeightPt,
            sourceWidthPx = imgW,
            sourceHeightPx = imgH,
            correctedPreview = cleanBitmap,
            blocks = scannedBlocks,
            tables = tables,
            lines = standaloneLines,
            fills = rectFills,
            graphics = graphics,
            engineLabel = "ローカル",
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

        // レイヤー3.5: ベクター幾何図形（枠・円/楕円・折れ線・多角形）
        val shapeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val shapeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        for (shape in page.shapes) {
            when (shape) {
                is ScannedVectorShape.RectBox -> {
                    val r = RectF(shape.leftPt, shape.topPt, shape.leftPt + shape.widthPt, shape.topPt + shape.heightPt)
                    shape.fillColorArgb?.let { fc ->
                        shapeFill.color = fc
                        if (shape.cornerRadiusPt > 0f) canvas.drawRoundRect(r, shape.cornerRadiusPt, shape.cornerRadiusPt, shapeFill)
                        else canvas.drawRect(r, shapeFill)
                    }
                    shape.strokeColorArgb?.let { sc ->
                        shapeStroke.color = sc
                        shapeStroke.strokeWidth = shape.strokeWidthPt.coerceIn(0.35f, 6f)
                        if (shape.cornerRadiusPt > 0f) canvas.drawRoundRect(r, shape.cornerRadiusPt, shape.cornerRadiusPt, shapeStroke)
                        else canvas.drawRect(r, shapeStroke)
                    }
                }
                is ScannedVectorShape.Oval -> {
                    val r = RectF(shape.leftPt, shape.topPt, shape.leftPt + shape.widthPt, shape.topPt + shape.heightPt)
                    shape.fillColorArgb?.let { fc ->
                        shapeFill.color = fc
                        canvas.drawOval(r, shapeFill)
                    }
                    shape.strokeColorArgb?.let { sc ->
                        shapeStroke.color = sc
                        shapeStroke.strokeWidth = shape.strokeWidthPt.coerceIn(0.35f, 6f)
                        canvas.drawOval(r, shapeStroke)
                    }
                }
                is ScannedVectorShape.Poly -> {
                    if (shape.pointsPt.size < 2) continue
                    val path = Path().apply {
                        val first = shape.pointsPt.first()
                        moveTo(first.first, first.second)
                        for (i in 1 until shape.pointsPt.size) {
                            lineTo(shape.pointsPt[i].first, shape.pointsPt[i].second)
                        }
                        if (shape.closed) close()
                    }
                    if (shape.closed) {
                        shape.fillColorArgb?.let { fc ->
                            shapeFill.color = fc
                            canvas.drawPath(path, shapeFill)
                        }
                    }
                    shape.strokeColorArgb?.let { sc ->
                        shapeStroke.color = sc
                        shapeStroke.strokeWidth = shape.strokeWidthPt.coerceIn(0.35f, 6f)
                        canvas.drawPath(path, shapeStroke)
                    }
                }
            }
        }

        // レイヤー4: 表罫線・単独罫線・枠線・グラフ線分をベクター描画
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.SQUARE
        }
        for (table in page.tables) {
            for (seg in table.segments) {
                linePaint.color = seg.colorArgb
                linePaint.strokeWidth = seg.strokeWidthPt.coerceIn(0.4f, 2.8f)
                canvas.drawLine(seg.startXPt, seg.startYPt, seg.endXPt, seg.endYPt, linePaint)
            }
        }
        for (seg in page.lines) {
            linePaint.color = seg.colorArgb
            linePaint.strokeWidth = seg.strokeWidthPt.coerceIn(0.4f, 2.8f)
            canvas.drawLine(seg.startXPt, seg.startYPt, seg.endXPt, seg.endYPt, linePaint)
        }

        // レイヤー5: 選択・コピー可能な打ち直しテキスト（省略・改変なし・自然な字幅維持）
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
                var targetSize = line.fontSizePt.coerceIn(4.8f, 68f)
                textPaint.textSize = targetSize
                textPaint.textScaleX = 1f

                var measuredWidth = textPaint.measureText(line.text)
                if (measuredWidth > 1f && line.widthPt > 4f) {
                    val ratio = line.widthPt / measuredWidth
                    if (ratio < 0.90f) {
                        // 過度な横潰しを避け、フォントサイズ自体を縮小して鮮明に収める。
                        targetSize = (targetSize * (ratio / 0.94f)).coerceIn(4.5f, 68f)
                        textPaint.textSize = targetSize
                        measuredWidth = textPaint.measureText(line.text)
                        val adjRatio = line.widthPt / measuredWidth.coerceAtLeast(1f)
                        textPaint.textScaleX = adjRatio.coerceIn(0.90f, 1.02f)
                    } else if (ratio > 1.03f) {
                        textPaint.textScaleX = ratio.coerceIn(0.92f, 1.03f)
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
                canvas.drawText(line.text, drawX.coerceAtLeast(0f), baseline.coerceAtLeast(targetSize), textPaint)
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

    /** 局所平均を用いた適応的二値化（細い線や薄いペン筆跡も拾えるバランス調整）。 */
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
        val radius = max(14, min(w, h) / 26)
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
                val c = pixels[y * w + x]
                val chroma = max(Color.red(c), max(Color.green(c), Color.blue(c))) -
                    min(Color.red(c), min(Color.green(c), Color.blue(c)))
                // 赤ペン・青ペン等の薄い有彩色筆跡も落ちないよう彩度がある場合は閾値を緩和する。
                val offset = if (chroma >= 26) 9f else 13f
                out[y * w + x] = (v < (localMean - offset) && v < 226) || (chroma >= 38 && v < 218)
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
        val minHorizLen = max(26, (w * 0.045f).roundToInt())
        val minVertLen = max(26, (h * 0.042f).roundToInt())
        val segments = ArrayList<RawSegment>()

        // 水平ラン検出（微小な隙間とわずかな傾きに耐える連結方式）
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
                        } else if (gap < 3 && x + 1 < w && binary[rowOff + x + 1]) {
                            gap++
                            x++
                        } else break
                    }
                    val len = x - s
                    if (len >= minHorizLen / 2) hRuns.add(Run(s, x - 1, y))
                } else x++
            }
        }

        val usedH = BooleanArray(hRuns.size)
        for (i in hRuns.indices) {
            if (usedH[i]) continue
            usedH[i] = true
            val members = ArrayList<Run>()
            members.add(hRuns[i])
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
                    if (r.coord <= maxY + 2 && r.coord >= minY - 2 && r.start <= maxX + 8 && r.end >= minX - 8) {
                        val candSpanY = max(maxY, r.coord) - min(minY, r.coord) + 1
                        val candSpanX = max(maxX, r.end) - min(minX, r.start) + 1
                        if (candSpanY <= max(14, (candSpanX * 0.045f).roundToInt())) {
                            usedH[j] = true
                            members.add(r)
                            minX = min(minX, r.start)
                            maxX = max(maxX, r.end)
                            minY = min(minY, r.coord)
                            maxY = max(maxY, r.coord)
                            changed = true
                        }
                    }
                }
            }
            val spanX = maxX - minX
            if (spanX >= minHorizLen) {
                var thickAcc = 0
                var thickSamples = 0
                val leftYs = ArrayList<Int>()
                val rightYs = ArrayList<Int>()
                val midXThresholdLeft = minX + max(6, spanX / 6)
                val midXThresholdRight = maxX - max(6, spanX / 6)
                for (m in members) {
                    if (m.start <= midXThresholdLeft) leftYs.add(m.coord)
                    if (m.end >= midXThresholdRight) rightYs.add(m.coord)
                }
                val steps = 8
                for (s in 1 until steps) {
                    val sx = minX + (spanX * s) / steps
                    val ysAtX = members.filter { sx in it.start..it.end }.map { it.coord }
                    if (ysAtX.isNotEmpty()) {
                        thickAcc += (ysAtX.maxOrNull()!! - ysAtX.minOrNull()!! + 1)
                        thickSamples++
                    }
                }
                val localThickness = if (thickSamples > 0) (thickAcc.toFloat() / thickSamples).roundToInt().coerceAtLeast(1) else (maxY - minY + 1)
                if (localThickness <= 10) {
                    var sy = if (leftYs.isNotEmpty()) leftYs.average().roundToInt() else (minY + maxY) / 2
                    var ey = if (rightYs.isNotEmpty()) rightYs.average().roundToInt() else (minY + maxY) / 2
                    // わずかな傾きは Word 風の綺麗な水平罫線へスナップする。
                    if (abs(ey - sy) <= max(6, (spanX * 0.03f).roundToInt())) {
                        val mid = (sy + ey) / 2
                        sy = mid; ey = mid
                    }
                    segments.add(
                        RawSegment(
                            isHorizontal = true,
                            startX = minX,
                            startY = sy,
                            endX = maxX,
                            endY = ey,
                            thicknessPx = localThickness,
                            colorArgb = sampleLineColor(pixels, w, h, minX, sy, maxX, ey),
                        ),
                    )
                }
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
                        } else if (gap < 3 && y + 1 < h && binary[(y + 1) * w + x]) {
                            gap++
                            y++
                        } else break
                    }
                    val len = y - s
                    if (len >= minVertLen / 2) vRuns.add(Run(s, y - 1, x))
                } else y++
            }
        }
        val usedV = BooleanArray(vRuns.size)
        for (i in vRuns.indices) {
            if (usedV[i]) continue
            usedV[i] = true
            val members = ArrayList<Run>()
            members.add(vRuns[i])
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
                    if (r.coord <= maxX + 2 && r.coord >= minX - 2 && r.start <= maxY + 8 && r.end >= minY - 8) {
                        val candSpanX = max(maxX, r.coord) - min(minX, r.coord) + 1
                        val candSpanY = max(maxY, r.end) - min(minY, r.start) + 1
                        if (candSpanX <= max(14, (candSpanY * 0.045f).roundToInt())) {
                            usedV[j] = true
                            members.add(r)
                            minY = min(minY, r.start)
                            maxY = max(maxY, r.end)
                            minX = min(minX, r.coord)
                            maxX = max(maxX, r.coord)
                            changed = true
                        }
                    }
                }
            }
            val spanY = maxY - minY
            if (spanY >= minVertLen) {
                var thickAcc = 0
                var thickSamples = 0
                val topXs = ArrayList<Int>()
                val botXs = ArrayList<Int>()
                val topThres = minY + max(6, spanY / 6)
                val botThres = maxY - max(6, spanY / 6)
                for (m in members) {
                    if (m.start <= topThres) topXs.add(m.coord)
                    if (m.end >= botThres) botXs.add(m.coord)
                }
                val steps = 8
                for (s in 1 until steps) {
                    val sy = minY + (spanY * s) / steps
                    val xsAtY = members.filter { sy in it.start..it.end }.map { it.coord }
                    if (xsAtY.isNotEmpty()) {
                        thickAcc += (xsAtY.maxOrNull()!! - xsAtY.minOrNull()!! + 1)
                        thickSamples++
                    }
                }
                val localThickness = if (thickSamples > 0) (thickAcc.toFloat() / thickSamples).roundToInt().coerceAtLeast(1) else (maxX - minX + 1)
                if (localThickness <= 10) {
                    var sx = if (topXs.isNotEmpty()) topXs.average().roundToInt() else (minX + maxX) / 2
                    var ex = if (botXs.isNotEmpty()) botXs.average().roundToInt() else (minX + maxX) / 2
                    if (abs(ex - sx) <= max(6, (spanY * 0.03f).roundToInt())) {
                        val mid = (sx + ex) / 2
                        sx = mid; ex = mid
                    }
                    segments.add(
                        RawSegment(
                            isHorizontal = false,
                            startX = sx,
                            startY = minY,
                            endX = ex,
                            endY = maxY,
                            thicknessPx = localThickness,
                            colorArgb = sampleLineColor(pixels, w, h, sx, minY, ex, maxY),
                        ),
                    )
                }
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
        if (count == 0) return Color.rgb(30, 30, 34)
        val rr = (rSum / count).toInt()
        val gg = (gSum / count).toInt()
        val bb = (bSum / count).toInt()
        val chroma = max(rr, max(gg, bb)) - min(rr, min(gg, bb))
        return if (chroma < 26 && (rr + gg + bb) / 3 < 130) Color.rgb(24, 24, 28) else Color.rgb(rr, gg, bb)
    }

    private fun buildTablesFromSegments(
        segments: List<RawSegment>,
        pixels: IntArray,
        aw: Int,
        ah: Int,
        analysisToPt: Float,
    ): Triple<List<ScannedTable>, List<ScannedLineSegment>, List<Rect>> {
        if (segments.isEmpty()) return Triple(emptyList(), emptyList(), emptyList())
        // 交差・接触する線分群を連結成分でグルーピングして表候補を作る。
        val n = segments.size
        val adj = Array(n) { ArrayList<Int>() }
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (segmentsIntersectOrTouch(segments[i], segments[j], tolerance = 7)) {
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
                val rowYs = clusterCoords(horiz.map { (it.startY + it.endY) / 2 }, tolerance = 8)
                val colXs = clusterCoords(vert.map { (it.startX + it.endX) / 2 }, tolerance = 8)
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
                    val rawPtSegs = compSegs.map { seg ->
                        val isH = seg.isHorizontal
                        // 端点を最寄りの行Y・列Xへ厳密スナップし、Word 作成表のような閉じた交点を再現する。
                        val sX = if (isH) snapCoord(seg.startX, colXs, 12) else snapCoord((seg.startX + seg.endX) / 2, colXs, 12)
                        val eX = if (isH) snapCoord(seg.endX, colXs, 12) else sX
                        val sY = if (isH) snapCoord((seg.startY + seg.endY) / 2, rowYs, 12) else snapCoord(seg.startY, rowYs, 12)
                        val eY = if (isH) sY else snapCoord(seg.endY, rowYs, 12)
                        ScannedLineSegment(
                            startXPt = sX * analysisToPt,
                            startYPt = sY * analysisToPt,
                            endXPt = eX * analysisToPt,
                            endYPt = eY * analysisToPt,
                            strokeWidthPt = (seg.thicknessPx * analysisToPt).coerceIn(0.45f, 1.45f),
                            colorArgb = seg.colorArgb,
                        )
                    }
                    // スナップ後の同一座標・重複線分を統合して二重描画や太さムラを防ぐ。
                    val ptSegs = ScanProAiClient.deduplicateLineSegments(rawPtSegs, coordTolPt = 1.0f)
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

            // 表でない線分は一定以上の長さがある明確な区切り線・下線のみベクター線化し、
            // 円・三角形などの図形辺の断片は図版切り抜き側で綺麗に再現できるよう残す。
            val minStandaloneLenPx = max(48f, min(aw, ah) * 0.075f)
            for (seg in compSegs) {
                val segLen = hypot((seg.endX - seg.startX).toFloat(), (seg.endY - seg.startY).toFloat())
                if (segLen < minStandaloneLenPx) continue
                standalone.add(
                    ScannedLineSegment(
                        startXPt = seg.startX * analysisToPt,
                        startYPt = seg.startY * analysisToPt,
                        endXPt = seg.endX * analysisToPt,
                        endYPt = seg.endY * analysisToPt,
                        strokeWidthPt = (seg.thicknessPx * analysisToPt).coerceIn(0.45f, 3.5f),
                        colorArgb = seg.colorArgb,
                    ),
                )
            }
        }
        return Triple(tables, standalone, tableRects)
    }

    /** 座標を最寄りの表グリッド線へスナップする。 */
    private fun snapCoord(value: Int, grid: List<Int>, tol: Int): Int {
        val nearest = grid.minByOrNull { abs(it - value) } ?: return value
        return if (abs(nearest - value) <= tol) nearest else value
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
            val coveredLen = vertSegs.filter { abs((it.startX + it.endX) / 2 - colLineX) <= 10 }
                .sumOf { max(0, min(y1, max(it.startY, it.endY)) - max(y0, min(it.startY, it.endY))) }
            return coveredLen >= span * 0.52f
        }

        fun hasHorizBorder(rowLineY: Int, x0: Int, x1: Int): Boolean {
            val span = (x1 - x0).coerceAtLeast(1)
            val coveredLen = horizSegs.filter { abs((it.startY + it.endY) / 2 - rowLineY) <= 10 }
                .sumOf { max(0, min(x1, max(it.startX, it.endX)) - max(x0, min(it.startX, it.endX))) }
            return coveredLen >= span * 0.52f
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
        val stepX = max(1, (x1 - x0) / 14)
        val stepY = max(1, (y1 - y0) / 14)
        val buckets = HashMap<Int, ArrayList<Int>>()
        var total = 0
        var y = y0.coerceIn(0, ah - 1)
        val yEnd = y1.coerceIn(0, ah - 1)
        val xEnd = x1.coerceIn(0, aw - 1)
        while (y <= yEnd) {
            var x = x0.coerceIn(0, aw - 1)
            while (x <= xEnd) {
                val c = pixels[y * aw + x]
                val qR = Color.red(c) / 16
                val qG = Color.green(c) / 16
                val qB = Color.blue(c) / 16
                val key = (qR shl 8) or (qG shl 4) or qB
                buckets.getOrPut(key) { ArrayList() }.add(c)
                total++
                x += stepX
            }
            y += stepY
        }
        if (total < 8) return null
        val modeList = buckets.values.maxByOrNull { it.size } ?: return null
        // 面積で最頻の色（背景）のみ採用する。
        if (modeList.size < total * 0.35f) return null
        val medR = modeList.map { Color.red(it) }.sorted()[modeList.size / 2]
        val medG = modeList.map { Color.green(it) }.sorted()[modeList.size / 2]
        val medB = modeList.map { Color.blue(it) }.sorted()[modeList.size / 2]
        val medLum = (medR * 299 + medG * 587 + medB * 114) / 1000
        val chroma = max(medR, max(medG, medB)) - min(medR, min(medG, medB))
        return if (medLum < 226 || chroma > 24) Color.rgb(medR, medG, medB) else null
    }

    /**
     * 見出し帯・黒塗りラベル・網掛け・棒グラフバーをベクター塗りつぶし矩形として検出する。
     * 文字が入っていても背景最頻画素のみをサンプリングするため、文字入りタイトル帯が穴抜けにならない。
     */
    private fun detectFilledBoxes(
        pixels: IntArray,
        binary: BooleanArray,
        aw: Int,
        ah: Int,
        tableRects: List<Rect>,
        analysisToPt: Float,
    ): List<ScannedRectFill> {
        val gridSize = 6
        val gw = aw / gridSize
        val gh = ah / gridSize
        if (gw < 6 || gh < 6) return emptyList()
        val edgeMarginX = max(8, (aw * 0.026f).roundToInt())
        val edgeMarginY = max(8, (ah * 0.026f).roundToInt())

        val active = BooleanArray(gw * gh)
        val cellColors = IntArray(gw * gh)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                val x0 = gx * gridSize
                val y0 = gy * gridSize
                val cx = x0 + gridSize / 2
                val cy = y0 + gridSize / 2
                if (cx < edgeMarginX || cx >= aw - edgeMarginX || cy < edgeMarginY || cy >= ah - edgeMarginY) continue
                if (tableRects.any { it.contains(cx, cy) }) continue

                val bgLums = ArrayList<Pair<Int, Int>>(gridSize * gridSize)
                for (yy in y0 until min(ah, y0 + gridSize) step 2) {
                    val off = yy * aw
                    for (xx in x0 until min(aw, x0 + gridSize) step 2) {
                        val c = pixels[off + xx]
                        val lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                        // 白地上の細文字は除外し、帯背景（濃グレー〜黒または明確色）を残す。
                        if (!binary[off + xx] || lum < 115) {
                            bgLums.add(lum to c)
                        }
                    }
                }
                if (bgLums.size < 4) continue
                bgLums.sortBy { it.first }
                val bgColor = bgLums[bgLums.size / 2].second
                val r = Color.red(bgColor)
                val g = Color.green(bgColor)
                val b = Color.blue(bgColor)
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                val chroma = max(r, max(g, b)) - min(r, min(g, b))
                if ((lum in 15..220 && chroma > 24) || lum in 15..198) {
                    val leftC = pixels[cy * aw + max(0, cx - gridSize)]
                    val rightC = pixels[cy * aw + min(aw - 1, cx + gridSize)]
                    val dLeft = abs(Color.red(leftC) - r) + abs(Color.green(leftC) - g) + abs(Color.blue(leftC) - b)
                    val dRight = abs(Color.red(rightC) - r) + abs(Color.green(rightC) - g) + abs(Color.blue(rightC) - b)
                    if (min(dLeft, dRight) < 40) {
                        active[gy * gw + gx] = true
                        cellColors[gy * gw + gx] = bgColor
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
                                if (diff < 52) {
                                    visited[ni] = true
                                    queue.addLast(ni)
                                }
                            }
                        }
                    }
                }
                val boxArea = (maxX - minX + 1) * (maxY - minY + 1)
                val fillRatio = members.size.toFloat() / boxArea.coerceAtLeast(1)
                if (members.size >= 8 && fillRatio >= 0.74f && boxArea <= (gw * gh) / 3) {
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
     * 文字・罫線・表・単色矩形を除外した画像から、再現困難なイラスト・幾何図形・地図・手書き図のみを切り抜く。
     */
    private fun extractGraphicRegions(
        cleanBitmap: Bitmap,
        aPixels: IntArray,
        binary: BooleanArray,
        aw: Int,
        ah: Int,
        analysisScale: Float,
        pxToPt: Float,
        textRects: List<Rect>,
        adoptedPtSegments: List<ScannedLineSegment>,
        tableRects: List<Rect>,
        tables: List<ScannedTable>,
        fills: List<ScannedRectFill>,
    ): List<ScannedGraphicRegion> {
        val residual = binary.copyOf()
        val marginX = max(8, (aw * 0.025f).roundToInt())
        val marginY = max(8, (ah * 0.025f).roundToInt())
        // スキャン周囲縁のゴミを除外
        for (y in 0 until ah) {
            val off = y * aw
            val bY = y < marginY || y >= ah - marginY
            for (x in 0 until aw) {
                if (bY || x < marginX || x >= aw - marginX) residual[off + x] = false
            }
        }

        // 確定テキスト行を安全余白付きでマスク除外（文字自体が切り抜き図版へ二重混入するのを確実に防ぐ）
        val protectedRects = ArrayList<Rect>()
        for (r in textRects) {
            val pad = max(3, (r.height() * 0.12f).roundToInt())
            val pr = Rect(
                max(0, r.left - pad),
                max(0, r.top - pad),
                min(aw, r.right + pad),
                min(ah, r.bottom + pad),
            )
            protectedRects.add(pr)
            for (y in pr.top until pr.bottom) {
                val off = y * aw
                for (x in pr.left until pr.right) residual[off + x] = false
            }
        }
        val analysisToPt = pxToPt / analysisScale
        // 実際にベクター採用された水平・垂直罫線・枠線のみを除外（円や曲線・三角形辺は奪わない）
        for (seg in adoptedPtSegments) {
            val sx = (seg.startXPt / analysisToPt).roundToInt()
            val sy = (seg.startYPt / analysisToPt).roundToInt()
            val ex = (seg.endXPt / analysisToPt).roundToInt()
            val ey = (seg.endYPt / analysisToPt).roundToInt()
            val pad = max(3, (seg.strokeWidthPt / analysisToPt).roundToInt() + 2)
            val l = max(0, min(sx, ex) - pad)
            val rt = min(aw, max(sx, ex) + pad + 1)
            val t = max(0, min(sy, ey) - pad)
            val b = min(ah, max(sy, ey) + pad + 1)
            for (y in t until b) {
                val off = y * aw
                for (x in l until rt) residual[off + x] = false
            }
        }
        // 見出し塗りつぶしボックスおよび濃色表セルも残差から除外
        for (fill in fills) {
            val l = max(0, (fill.leftPt / analysisToPt).roundToInt() - 4)
            val t = max(0, (fill.topPt / analysisToPt).roundToInt() - 4)
            val rt = min(aw, ((fill.leftPt + fill.widthPt) / analysisToPt).roundToInt() + 4)
            val b = min(ah, ((fill.topPt + fill.heightPt) / analysisToPt).roundToInt() + 4)
            protectedRects.add(Rect(l, t, rt, b))
            for (y in t until b) {
                val off = y * aw
                for (x in l until rt) residual[off + x] = false
            }
        }
        for (table in tables) {
            for (cell in table.cells) {
                val bg = cell.fillColorArgb ?: continue
                val bgLum = (Color.red(bg) * 299 + Color.green(bg) * 587 + Color.blue(bg) * 114) / 1000
                if (bgLum < 165) {
                    val l = max(0, (cell.leftPt / analysisToPt).roundToInt() - 3)
                    val t = max(0, (cell.topPt / analysisToPt).roundToInt() - 3)
                    val rt = min(aw, ((cell.leftPt + cell.widthPt) / analysisToPt).roundToInt() + 3)
                    val b = min(ah, ((cell.topPt + cell.heightPt) / analysisToPt).roundToInt() + 3)
                    protectedRects.add(Rect(l, t, rt, b))
                    for (y in t until b) {
                        val off = y * aw
                        for (x in l until rt) residual[off + x] = false
                    }
                }
            }
        }

        val cellSize = 8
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
                if (protectedRects.any { it.contains(cx, cy) }) continue
                if (cx < marginX || cx >= aw - marginX || cy < marginY || cy >= ah - marginY) continue
                var inkCount = 0
                var vividCount = 0
                for (y in y0 until y1) {
                    val off = y * aw
                    for (x in x0 until x1) {
                        if (residual[off + x]) {
                            inkCount++
                            val c = aPixels[off + x]
                            val chroma = max(Color.red(c), max(Color.green(c), Color.blue(c))) -
                                min(Color.red(c), min(Color.green(c), Color.blue(c)))
                            if (chroma > 28) vividCount++
                        }
                    }
                }
                if (inkCount >= 3 || vividCount >= 6) {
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

                if (count < 4 || boxW < 24 || boxH < 24 || boxAreaFrac > 0.48f) continue
                val touchesEdge = leftA <= marginX + cellSize || rightA >= aw - marginX - cellSize ||
                    topA <= marginY + cellSize || bottomA >= ah - marginY - cellSize
                if (touchesEdge && (boxW <= 28 || boxH <= 28) && max(boxW, boxH) > min(boxW, boxH) * 4) continue
                val boxRect = Rect(leftA, topA, rightA, bottomA)
                val protectedOverlapArea = protectedRects.sumOf { pr ->
                    val inter = Rect(boxRect)
                    if (inter.intersect(pr)) inter.width().toLong() * inter.height() else 0L
                }
                if (protectedOverlapArea > boxW.toLong() * boxH * 0.45f) continue
                if (tableRects.any { tr ->
                        val inter = Rect(boxRect)
                        inter.intersect(tr) && (inter.width().toFloat() * inter.height()) > (boxW * boxH * 0.65f)
                    }
                ) continue

                val srcLeft = (leftA / analysisScale).roundToInt().coerceIn(0, cleanBitmap.width - 2)
                val srcTop = (topA / analysisScale).roundToInt().coerceIn(0, cleanBitmap.height - 2)
                val srcRight = (rightA / analysisScale).roundToInt().coerceIn(srcLeft + 1, cleanBitmap.width)
                val srcBottom = (bottomA / analysisScale).roundToInt().coerceIn(srcTop + 1, cleanBitmap.height)
                val cropped = Bitmap.createBitmap(
                    cleanBitmap,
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

    /** AI 切り抜き図版向けにも同じ背景透過化処理を公開する。 */
    internal fun cleanGraphicBackgroundForAi(bmp: Bitmap) {
        cleanGraphicBackgroundInPlace(bmp)
    }

    /** 水平投影プロファイル分散最大化で ±4° 以内の微細な残留傾きを自動補正する。 */
    internal fun deskewDocumentIfNeeded(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 64 || h < 64) return source
        val sampleEdge = 320
        val scale = sampleEdge.toFloat() / max(w, h).toFloat()
        val sw = (w * scale).roundToInt().coerceAtLeast(32)
        val sh = (h * scale).roundToInt().coerceAtLeast(32)
        val small = Bitmap.createScaledBitmap(source, sw, sh, true)
        val bestAngle = try {
            val px = IntArray(sw * sh)
            small.getPixels(px, 0, sw, 0, 0, sw, sh)
            val ink = BooleanArray(sw * sh) { i ->
                val c = px[i]
                val lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                lum < 195
            }
            var bestVar = -1.0
            var bestDeg = 0f
            val rowCounts = DoubleArray(sh)
            // 0.5度刻みで -4.0° .. +4.0° を探索
            var step = -8
            while (step <= 8) {
                val deg = step * 0.5f
                val rad = Math.toRadians(deg.toDouble())
                val sinA = kotlin.math.sin(rad)
                val cosA = kotlin.math.cos(rad)
                val cx = sw * 0.5
                val cy = sh * 0.5
                rowCounts.fill(0.0)
                for (y in 2 until sh - 2 step 2) {
                    val off = y * sw
                    val dy = y - cy
                    for (x in 2 until sw - 2 step 2) {
                        if (!ink[off + x]) continue
                        val ny = (-(x - cx) * sinA + dy * cosA + cy).roundToInt()
                        if (ny in 0 until sh) rowCounts[ny] += 1.0
                    }
                }
                var sum = 0.0
                for (v in rowCounts) sum += v
                val mean = sum / sh
                var variance = 0.0
                for (v in rowCounts) {
                    val d = v - mean
                    variance += d * d
                }
                if (variance > bestVar) {
                    bestVar = variance
                    bestDeg = deg
                }
                step++
            }
            bestDeg
        } finally {
            if (small !== source) small.recycle()
        }
        if (abs(bestAngle) < 0.75f) return source
        val m = Matrix().apply { postRotate(bestAngle) }
        val rotated = Bitmap.createBitmap(source, 0, 0, w, h, m, true)
        return if (rotated !== source) {
            val canvasSafe = normalizeToSrgbOpaqueBitmap(rotated)
            if (canvasSafe !== rotated && !rotated.isRecycled) rotated.recycle()
            canvasSafe
        } else source
    }

    /** 切り抜いたイラスト・幾何図形の紙地（明るい無彩色背景）を完全透過へ変換し、他のベクター要素と綺麗に重ねる。 */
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
            if (lum >= 220 && (maxC - minC) <= 24) {
                px[i] = Color.TRANSPARENT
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
        fills: List<ScannedRectFill>,
        segments: List<RawSegment>,
    ): List<ScannedTextBlock> {
        val vertRuleXsPt = segments
            .filter { !it.isHorizontal }
            .map { seg ->
                val xPt = ((seg.startX + seg.endX) * 0.5f) * (pxToPt / analysisScale)
                val y0Pt = min(seg.startY, seg.endY) * (pxToPt / analysisScale)
                val y1Pt = max(seg.startY, seg.endY) * (pxToPt / analysisScale)
                Triple(xPt, y0Pt, y1Pt)
            }

        data class SplitSegment(val text: String, val box: Rect)

        fun splitLineIfMultiColumn(line: Text.Line): List<SplitSegment> {
            val lineBox = line.boundingBox ?: return emptyList()
            val els = line.elements.filter { !it.text.isBlank() && it.boundingBox != null }
            if (els.size <= 1) {
                return if (line.text.isBlank()) emptyList() else listOf(SplitSegment(line.text, lineBox))
            }
            val sortedEls = els.sortedBy { it.boundingBox!!.left }
            val result = ArrayList<SplitSegment>()
            var curText = StringBuilder(sortedEls[0].text)
            var curBox = Rect(sortedEls[0].boundingBox!!)
            val refHeight = max(10, lineBox.height())

            for (idx in 1 until sortedEls.size) {
                val prev = sortedEls[idx - 1]
                val curr = sortedEls[idx]
                val pb = prev.boundingBox!!
                val cb = curr.boundingBox!!
                val gapPx = cb.left - pb.right
                val pRightPt = pb.right * pxToPt
                val cLeftPt = cb.left * pxToPt
                val midYPt = (curBox.centerY()) * pxToPt
                val crossesVertRule = vertRuleXsPt.any { (rx, y0, y1) ->
                    rx in pRightPt..cLeftPt && midYPt in (y0 - 4f)..(y1 + 4f)
                }

                if (crossesVertRule || gapPx > refHeight * 1.05f) {
                    result.add(SplitSegment(curText.toString().trim(), curBox))
                    curText = StringBuilder(curr.text)
                    curBox = Rect(cb)
                } else {
                    if (gapPx > refHeight * 0.22f) {
                        val lastCh = curText.lastOrNull()
                        val nextCh = curr.text.firstOrNull()
                        val bothAscii = lastCh != null && nextCh != null && lastCh.code < 128 && nextCh.code < 128
                        if (bothAscii || gapPx > refHeight * 0.28f) curText.append(' ')
                    }
                    curText.append(curr.text)
                    curBox.union(cb)
                }
            }
            val tailStr = curText.toString().trim()
            if (tailStr.isNotEmpty()) result.add(SplitSegment(tailStr, curBox))
            return result
        }

        val allSegments = ArrayList<SplitSegment>()
        for (block in recognizedText.textBlocks) {
            for (line in block.lines) {
                if (line.text.isBlank()) continue
                allSegments.addAll(splitLineIfMultiColumn(line))
            }
        }

        val rawLines = allSegments.mapNotNull { seg ->
            val box = seg.box
            val text = seg.text
            if (text.isBlank()) return@mapNotNull null
            val leftPt = box.left * pxToPt
            val topPt = box.top * pxToPt
            val widthPt = box.width() * pxToPt
            val heightPt = box.height() * pxToPt
            val fontSizePt = (heightPt * 0.76f).coerceIn(5.5f, 64f)

            val al = (box.left * analysisScale).roundToInt().coerceIn(0, aw - 1)
            val at = (box.top * analysisScale).roundToInt().coerceIn(0, ah - 1)
            val ar = (box.right * analysisScale).roundToInt().coerceIn(al + 1, aw)
            val ab = (box.bottom * analysisScale).roundToInt().coerceIn(at + 1, ah)

            val midX = leftPt + widthPt * 0.5f
            val midY = topPt + heightPt * 0.5f
            val fillBgLum = fills.firstOrNull { f ->
                midX in f.leftPt..(f.leftPt + f.widthPt) && midY in f.topPt..(f.topPt + f.heightPt)
            }?.let { (Color.red(it.colorArgb) * 299 + Color.green(it.colorArgb) * 587 + Color.blue(it.colorArgb) * 114) / 1000 }
                ?: tables.asSequence().flatMap { it.cells.asSequence() }.firstOrNull { cell ->
                    cell.fillColorArgb != null &&
                        midX in cell.leftPt..(cell.leftPt + cell.widthPt) &&
                        midY in cell.topPt..(cell.topPt + cell.heightPt)
                }?.let { cell ->
                    val c = cell.fillColorArgb!!
                    (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                }

            val (isBold, colorArgb) = estimateTextStyle(aPixels, binary, aw, al, at, ar, ab, fontSizePt, fillBgLum)
            val align = estimateLineAlign(leftPt, widthPt, pageWidthPt, null, tables, topPt)

            // 表セル内のテキストはセルの余白内側へ収め、隣接罫線への衝突や位置ズレを抑える。
            val enclosingCell = tables.asSequence()
                .flatMap { it.cells.asSequence() }
                .firstOrNull { cell ->
                    midX in cell.leftPt..(cell.leftPt + cell.widthPt) &&
                        midY in cell.topPt..(cell.topPt + cell.heightPt)
                }
            val finalLeft = if (enclosingCell != null) {
                val padX = min(2.8f, enclosingCell.widthPt * 0.06f)
                max(leftPt, enclosingCell.leftPt + padX)
            } else leftPt
            val finalWidth = if (enclosingCell != null) {
                val padX = min(2.8f, enclosingCell.widthPt * 0.06f)
                val maxW = (enclosingCell.leftPt + enclosingCell.widthPt - padX - finalLeft).coerceAtLeast(4f)
                min(widthPt, maxW)
            } else widthPt
            val finalTop = if (enclosingCell != null) {
                val padY = min(1.5f, enclosingCell.heightPt * 0.06f)
                max(topPt, enclosingCell.topPt + padY)
            } else topPt
            val finalHeight = if (enclosingCell != null) {
                val padY = min(1.5f, enclosingCell.heightPt * 0.06f)
                val maxH = (enclosingCell.topPt + enclosingCell.heightPt - padY - finalTop).coerceAtLeast(5f)
                min(heightPt, maxH)
            } else heightPt
            val finalFontSize = if (enclosingCell != null) {
                min(fontSizePt, (finalHeight * 0.78f).coerceAtLeast(4.8f))
            } else fontSizePt

            ScannedTextLine(
                id = UUID.randomUUID().toString(),
                text = text,
                leftPt = finalLeft,
                topPt = finalTop,
                widthPt = finalWidth,
                heightPt = finalHeight,
                fontSizePt = finalFontSize,
                isBold = isBold,
                colorArgb = colorArgb,
                align = align,
            )
        }

        if (rawLines.isEmpty()) return emptyList()

        // 近いサイズ同士の本文フォントサイズを自然に揃えて Word 作成文書のような統一感を出す。
        val bodyLines = rawLines.filter { it.fontSizePt in 7f..14.5f }
        val medianBodySize = if (bodyLines.size >= 4) {
            bodyLines.map { it.fontSizePt }.sorted()[bodyLines.size / 2]
        } else null
        val normalizedLines = rawLines.map { ln ->
            if (medianBodySize != null && abs(ln.fontSizePt - medianBodySize) <= 1.15f) {
                ln.copy(fontSizePt = medianBodySize)
            } else ln
        }

        // 左端がほぼ揃っている行群（誤差 ±5pt）を Word のように同一マージンへ整列させる。
        val snappedLines = snapLeftMargins(normalizedLines, tolerancePt = 5f)
        // 同じ高さ帯に並ぶ複数セグメント（例: 表ヘッダー「例題 / 練習」や「2年 組 番 氏名」）のベースラインを統一する。
        val rowAlignedLines = alignHorizontalRowBaselines(snappedLines, tolerancePt = 4.5f)

        // 左段／右段など読み順を意識したグルーピング・ソート
        val sorted = rowAlignedLines.sortedWith(compareBy({ (it.topPt / 14f).roundToInt() }, { it.leftPt }))
        return listOf(ScannedTextBlock(id = UUID.randomUUID().toString(), lines = sorted))
    }

    /** 同一水平帯に並ぶテキスト群の中心 Y 座標を平均化して、行のガタつきを抑える。 */
    private fun alignHorizontalRowBaselines(lines: List<ScannedTextLine>, tolerancePt: Float): List<ScannedTextLine> {
        if (lines.size < 2) return lines
        val indexed = lines.mapIndexed { idx, line -> idx to (line.topPt + line.heightPt * 0.5f) }
            .sortedBy { it.second }
        val groups = ArrayList<MutableList<Pair<Int, Float>>>()
        for (item in indexed) {
            val last = groups.lastOrNull()
            if (last != null && abs(last.map { it.second }.average().toFloat() - item.second) <= tolerancePt) {
                last.add(item)
            } else {
                groups.add(mutableListOf(item))
            }
        }
        val mutable = lines.toMutableList()
        for (group in groups) {
            if (group.size < 2) continue
            val avgMidY = group.map { it.second }.average().toFloat()
            for ((idx, _) in group) {
                val ln = mutable[idx]
                mutable[idx] = ln.copy(topPt = (avgMidY - ln.heightPt * 0.5f).coerceAtLeast(0f))
            }
        }
        return mutable
    }

    /** 左端が近いテキスト行群の平均左座標へスナップし、縦の揃いを整える。 */
    private fun snapLeftMargins(lines: List<ScannedTextLine>, tolerancePt: Float): List<ScannedTextLine> {
        if (lines.size < 3) return lines
        val sortedLefts = lines.filter { it.align == ScannedTextAlign.Left }.map { it.leftPt }.sorted()
        if (sortedLefts.size < 3) return lines
        val clusters = ArrayList<MutableList<Float>>()
        for (x in sortedLefts) {
            val last = clusters.lastOrNull()
            if (last != null && abs(last.average().toFloat() - x) <= tolerancePt) {
                last.add(x)
            } else {
                clusters.add(mutableListOf(x))
            }
        }
        val anchorMap = clusters.filter { it.size >= 2 }.map { it.average().toFloat() }
        return lines.map { ln ->
            if (ln.align != ScannedTextAlign.Left) return@map ln
            val anchor = anchorMap.minByOrNull { abs(it - ln.leftPt) }
            if (anchor != null && abs(anchor - ln.leftPt) <= tolerancePt) {
                ln.copy(leftPt = anchor)
            } else ln
        }
    }

    private fun estimateTextStyle(
        pixels: IntArray,
        binary: BooleanArray,
        aw: Int,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
        fontSizePt: Float,
        knownFillBgLum: Int?,
    ): Pair<Boolean, Int> {
        val darkSamples = ArrayList<Pair<Int, Int>>()
        var total = 0
        var brightCount = 0
        var brSum = 0L
        var bgSum = 0L
        var bbSum = 0L
        var borderLumSum = 0L
        var borderCount = 0

        for (y in t until b) {
            val off = y * aw
            for (x in l until r) {
                total++
                val c = pixels[off + x]
                val lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                if (y == t || y == b - 1 || x == l || x == r - 1) {
                    borderLumSum += lum
                    borderCount++
                }
                if (binary[off + x]) {
                    darkSamples.add(lum to c)
                }
                if (lum >= 185) {
                    brightCount++
                    brSum += Color.red(c)
                    bgSum += Color.green(c)
                    bbSum += Color.blue(c)
                }
            }
        }

        val borderAvgLum = if (borderCount > 0) (borderLumSum / borderCount).toInt() else 255
        // 黒帯・濃色帯（塗りつぶし矩形・セル背景または枠外周輝度低）の上の白抜き文字を判定する。
        val effectiveBgLum = knownFillBgLum ?: borderAvgLum
        if (effectiveBgLum < 130 && brightCount > 0) {
            return true to Color.rgb(
                (brSum / brightCount).toInt().coerceIn(225, 255),
                (bgSum / brightCount).toInt().coerceIn(225, 255),
                (bbSum / brightCount).toInt().coerceIn(225, 255),
            )
        }

        val density = if (total > 0) darkSamples.size.toFloat() / total else 0f
        val isBold = density > 0.42f || fontSizePt >= 17f
        val colorArgb = if (darkSamples.isNotEmpty()) {
            // アンチエイリアスの薄い縁を取り除くため、文字線芯となる最暗上位 38% の代表色を用いる。
            darkSamples.sortBy { it.first }
            val coreCount = max(1, (darkSamples.size * 0.38f).roundToInt())
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            for (i in 0 until coreCount) {
                val c = darkSamples[i].second
                rSum += Color.red(c)
                gSum += Color.green(c)
                bSum += Color.blue(c)
            }
            val rr = (rSum / coreCount).toInt()
            val gg = (gSum / coreCount).toInt()
            val bb = (bSum / coreCount).toInt()
            val maxC = max(rr, max(gg, bb))
            val minC = min(rr, min(gg, bb))
            if (maxC - minC < 30 && (rr + gg + bb) / 3 < 155) {
                Color.rgb(20, 20, 24)
            } else {
                Color.rgb(rr, gg, bb)
            }
        } else {
            Color.rgb(20, 20, 24)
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
