package jp.essential.app.feature.lovepdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 端末搭載 AI（Gemini Nano / AICore）の利用可能状態。 */
internal sealed interface OnDeviceAiStatus {
    data object Checking : OnDeviceAiStatus
    data object Available : OnDeviceAiStatus
    data object Downloadable : OnDeviceAiStatus
    data class Downloading(val bytesDownloaded: Long) : OnDeviceAiStatus
    data object Unavailable : OnDeviceAiStatus
}

/** PDF Scan Pro の端末内 AI 設定ストア（API キー不要、利用優先フラグのみ端末内保持）。 */
internal class ScanProAiSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("scan_pro_ai_prefs", Context.MODE_PRIVATE)

    /** 端末内 AI（Gemini Nano）が利用可能なときに優先して使用するかどうか。 */
    var preferOnDeviceAi: Boolean
        get() = prefs.getBoolean("on_device_ai_enabled", true)
        set(value) {
            prefs.edit().putBoolean("on_device_ai_enabled", value).apply()
        }
}

/**
 * 端末搭載 AI（ML Kit GenAI Prompt API / Gemini Nano via AICore）を使って
 * 写真を「元のレイアウトに忠実な構造化データ化 PDF」へ変換するクライアント。
 * 外部サーバー送信・API キー入力を一切行わず、非対応端末や推論失敗時はローカル解析へ切り替える。
 */
internal object ScanProAiClient {

    private const val MAX_SINGLE_CROP_AREA_RATIO = 0.45f
    private const val MAX_TOTAL_CROP_AREA_RATIO = 0.65f
    private const val MAX_IMAGE_EDGE_PX = 1024
    private const val MAX_OUTPUT_TOKENS = 2048

    /** 端末内 AI による画像認識・構造化再構築の指示文。 */
    private val RECONSTRUCTION_PROMPT = """
添付した書類・プリント・ノートの写真を、元のレイアウトに忠実なデータ化PDFへ再構築するための構造化JSONを返してください。
すべての座標は画像の左上を (0, 0)、右下を (1000, 1000) とする正規化整数座標で表してください。

必須要件:
1. 文字は画像ではなく、選択・コピー可能なテキストとして一字一句省略・要約・改変せずに抽出する。
2. 図・表・グラフ・罫線は、元の形状や配置を忠実にベクター再現する。
3. 表の行数、列数、セルの結合 (rowSpan, colSpan)、罫線の太さ (strokeWidthPt)、線色、セル背景色を変更しない。
4. 文字の大きさ (fontSizePt, A4幅595pt基準)、太字、色、余白、改行、揃え位置 (left/center/right) を可能な限り維持する。
5. ベクター図形で再現が難しいイラスト・地図・写真のみ cropRegions に切り抜き矩形を出力する。
6. 写真全体や書類全体を含む切り抜き矩形は絶対に出力しない。文字や表だけの領域を cropRegions に入れない。
7. 出力はJSONオブジェクトのみとし、説明文やMarkdownコードフェンスは付けない。

JSONスキーマ:
{
  "textLines": [
    {"text": "文字列", "x": 0, "y": 0, "w": 100, "h": 24, "fontSizePt": 10.5, "bold": false, "color": "#141418", "align": "left"}
  ],
  "fills": [
    {"x": 0, "y": 0, "w": 100, "h": 30, "color": "#222222"}
  ],
  "lines": [
    {"x1": 0, "y1": 0, "x2": 100, "y2": 0, "strokeWidthPt": 0.8, "color": "#1F2937"}
  ],
  "shapes": [
    {"type": "rect", "x": 0, "y": 0, "w": 100, "h": 60, "cornerRadiusPt": 0, "strokeWidthPt": 0.8, "strokeColor": "#1F2937", "fillColor": null},
    {"type": "oval", "x": 0, "y": 0, "w": 80, "h": 80, "strokeWidthPt": 1.0, "strokeColor": "#DC2626", "fillColor": null},
    {"type": "polygon", "points": [[100,100],[150,200],[50,200]], "closed": true, "strokeWidthPt": 1.0, "strokeColor": "#2563EB", "fillColor": null}
  ],
  "tables": [
    {
      "x": 50, "y": 200, "w": 900, "h": 300,
      "colWidths": [300, 300, 300],
      "rowHeights": [60, 120, 120],
      "borderColor": "#1F2937",
      "borderWidthPt": 0.8,
      "cells": [
        {"row": 0, "col": 0, "rowSpan": 1, "colSpan": 2, "text": "見出し", "fillColor": "#EEF2F7", "textColor": "#111827", "fontSizePt": 10.0, "bold": true, "align": "center", "borderWidthPt": 0.8}
      ]
    }
  ],
  "cropRegions": [
    {"x": 100, "y": 500, "w": 220, "h": 180, "kind": "illustration"}
  ]
}
""".trimIndent()

    /** 端末搭載 AI（Gemini Nano / AICore）の現在の利用可否を確認する。 */
    suspend fun checkOnDeviceStatus(): OnDeviceAiStatus = withContext(Dispatchers.IO) {
        val model = runCatching { Generation.getClient() }.getOrNull() ?: return@withContext OnDeviceAiStatus.Unavailable
        try {
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> OnDeviceAiStatus.Available
                FeatureStatus.DOWNLOADABLE -> OnDeviceAiStatus.Downloadable
                FeatureStatus.DOWNLOADING -> OnDeviceAiStatus.Downloading(0L)
                else -> OnDeviceAiStatus.Unavailable
            }
        } catch (_: Throwable) {
            OnDeviceAiStatus.Unavailable
        } finally {
            runCatching { model.close() }
        }
    }

    /** 端末搭載 AI モデルが未取得のときにダウンロードを実行し、進捗を通知する。 */
    suspend fun downloadOnDeviceModel(
        onProgress: (OnDeviceAiStatus) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val model = Generation.getClient()
            try {
                var failedMessage: String? = null
                model.download().collect { status ->
                    when (status) {
                        is DownloadStatus.DownloadStarted -> onProgress(OnDeviceAiStatus.Downloading(0L))
                        is DownloadStatus.DownloadProgress -> onProgress(OnDeviceAiStatus.Downloading(status.totalBytesDownloaded))
                        DownloadStatus.DownloadCompleted -> onProgress(OnDeviceAiStatus.Available)
                        is DownloadStatus.DownloadFailed -> {
                            failedMessage = status.e.message ?: "モデルを取得できませんでした"
                        }
                    }
                }
                failedMessage?.let { error(it) }
                Unit
            } finally {
                runCatching { model.close() }
            }
        }
    }

    /**
     * 透視補正済み画像から端末搭載 AI（Gemini Nano）を使って `ScannedDocumentPage` を生成する。
     * 非対応端末や推論失敗時は例外を投げ、呼び出し元がローカル解析へフォールバックできるようにする。
     */
    suspend fun analyzeAndReconstruct(
        correctedBitmap: Bitmap,
    ): ScannedDocumentPage = withContext(Dispatchers.IO) {
        val cleanBitmap = PdfScanProEngine.normalizeDocumentLighting(correctedBitmap)
        val model = Generation.getClient()
        try {
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> Unit
                FeatureStatus.DOWNLOADABLE -> error("端末内AIモデルが未取得です")
                FeatureStatus.DOWNLOADING -> error("端末内AIモデルを取得中です")
                else -> error("この端末は端末内AI（Gemini Nano）に非対応です")
            }

            // 端末内推論では長辺を適度に縮小し、メモリ消費と応答時間を抑える。
            val longest = max(cleanBitmap.width, cleanBitmap.height)
            val sendBmp = if (longest > MAX_IMAGE_EDGE_PX) {
                val scale = MAX_IMAGE_EDGE_PX.toFloat() / longest.toFloat()
                Bitmap.createScaledBitmap(
                    cleanBitmap,
                    (cleanBitmap.width * scale).roundToInt().coerceAtLeast(1),
                    (cleanBitmap.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                )
            } else cleanBitmap

            val responseText = try {
                val request = generateContentRequest(
                    ImagePart(sendBmp),
                    TextPart(RECONSTRUCTION_PROMPT),
                ) {
                    temperature = 0.0f
                    topK = 1
                    candidateCount = 1
                    maxOutputTokens = MAX_OUTPUT_TOKENS
                }
                val response = model.generateContent(request)
                response.candidates.firstOrNull()?.text.orEmpty()
            } finally {
                if (sendBmp !== cleanBitmap && !sendBmp.isRecycled) sendBmp.recycle()
            }

            val jsonPayload = extractJsonObjectFromText(responseText)
            buildScannedPageFromAiJson(cleanBitmap, jsonPayload)
        } finally {
            runCatching { model.close() }
        }
    }

    /** AI 応答本文から構造化 JSON オブジェクトを抽出する。 */
    internal fun extractJsonObjectFromText(rawText: String): JSONObject {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) error("端末内AIから有効な応答が返りませんでした")
        val unwrapped = trimmed
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = unwrapped.indexOf('{')
        val end = unwrapped.lastIndexOf('}')
        if (start < 0 || end <= start) error("端末内AI応答のJSON解析に失敗しました")
        return JSONObject(unwrapped.substring(start, end + 1))
    }

    /** AI JSON を `ScannedDocumentPage` へ変換する（写真全体貼り付け禁止ガード付き）。 */
    internal fun buildScannedPageFromAiJson(
        cleanBitmap: Bitmap,
        json: JSONObject,
    ): ScannedDocumentPage {
        val pageWidthPt = 595f
        val pageHeightPt = (pageWidthPt * cleanBitmap.height.toFloat() / cleanBitmap.width.coerceAtLeast(1).toFloat())
            .coerceIn(300f, 1400f)

        fun nx(v: Double): Float = (v.toFloat() / 1000f).coerceIn(0f, 1f) * pageWidthPt
        fun ny(v: Double): Float = (v.toFloat() / 1000f).coerceIn(0f, 1f) * pageHeightPt

        // 1. 塗りつぶし矩形
        val fills = ArrayList<ScannedRectFill>()
        json.optJSONArray("fills")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val left = nx(o.optDouble("x", 0.0))
                val top = ny(o.optDouble("y", 0.0))
                val w = nx(o.optDouble("w", 0.0)).coerceAtLeast(1f)
                val h = ny(o.optDouble("h", 0.0)).coerceAtLeast(1f)
                val color = parseHexColor(o.optString("color"), Color.rgb(235, 238, 244))
                fills.add(ScannedRectFill(left, top, min(w, pageWidthPt - left), min(h, pageHeightPt - top), color))
            }
        }

        // 2. ベクター線分
        val lines = ArrayList<ScannedLineSegment>()
        json.optJSONArray("lines")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                lines.add(
                    ScannedLineSegment(
                        startXPt = nx(o.optDouble("x1", 0.0)),
                        startYPt = ny(o.optDouble("y1", 0.0)),
                        endXPt = nx(o.optDouble("x2", 0.0)),
                        endYPt = ny(o.optDouble("y2", 0.0)),
                        strokeWidthPt = o.optDouble("strokeWidthPt", 0.8).toFloat().coerceIn(0.35f, 6f),
                        colorArgb = parseHexColor(o.optString("color"), Color.rgb(30, 32, 38)),
                    ),
                )
            }
        }

        // 3. ベクター図形（矩形・円/楕円・多角形/折れ線）
        val shapes = ArrayList<ScannedVectorShape>()
        json.optJSONArray("shapes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val type = o.optString("type", "").lowercase()
                val sw = o.optDouble("strokeWidthPt", 0.9).toFloat().coerceIn(0.35f, 6f)
                val sc = o.optString("strokeColor", "").takeIf { it.isNotBlank() && it != "null" }?.let { parseHexColor(it, Color.DKGRAY) }
                val fc = o.optString("fillColor", "").takeIf { it.isNotBlank() && it != "null" }?.let { parseHexColor(it, Color.TRANSPARENT) }
                when (type) {
                    "rect" -> {
                        val l = nx(o.optDouble("x", 0.0))
                        val t = ny(o.optDouble("y", 0.0))
                        val w = nx(o.optDouble("w", 0.0)).coerceAtLeast(1f)
                        val h = ny(o.optDouble("h", 0.0)).coerceAtLeast(1f)
                        val cr = o.optDouble("cornerRadiusPt", 0.0).toFloat().coerceIn(0f, 32f)
                        shapes.add(ScannedVectorShape.RectBox(l, t, w, h, cr, sw, sc, fc))
                    }
                    "oval", "circle", "ellipse" -> {
                        val l = nx(o.optDouble("x", 0.0))
                        val t = ny(o.optDouble("y", 0.0))
                        val w = nx(o.optDouble("w", 0.0)).coerceAtLeast(1f)
                        val h = ny(o.optDouble("h", 0.0)).coerceAtLeast(1f)
                        shapes.add(ScannedVectorShape.Oval(l, t, w, h, sw, sc, fc))
                    }
                    "polygon", "polyline", "path" -> {
                        val ptsArr = o.optJSONArray("points") ?: continue
                        val pts = ArrayList<Pair<Float, Float>>()
                        for (p in 0 until ptsArr.length()) {
                            val pair = ptsArr.optJSONArray(p) ?: continue
                            if (pair.length() >= 2) {
                                pts.add(nx(pair.optDouble(0, 0.0)) to ny(pair.optDouble(1, 0.0)))
                            }
                        }
                        if (pts.size >= 2) {
                            shapes.add(
                                ScannedVectorShape.Poly(
                                    pointsPt = pts,
                                    closed = o.optBoolean("closed", type == "polygon"),
                                    strokeWidthPt = sw,
                                    strokeColorArgb = sc,
                                    fillColorArgb = fc,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // 4. 打ち直しテキスト行（表外テキスト）
        val textLines = ArrayList<ScannedTextLine>()
        json.optJSONArray("textLines")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val txt = o.optString("text", "")
                if (txt.isEmpty()) continue
                val l = nx(o.optDouble("x", 0.0))
                val t = ny(o.optDouble("y", 0.0))
                val w = nx(o.optDouble("w", 100.0)).coerceAtLeast(8f)
                val h = ny(o.optDouble("h", 18.0)).coerceAtLeast(8f)
                val align = when (o.optString("align", "left").lowercase()) {
                    "center" -> ScannedTextAlign.Center
                    "right" -> ScannedTextAlign.Right
                    else -> ScannedTextAlign.Left
                }
                val fs = o.optDouble("fontSizePt", (h * 0.72f).toDouble()).toFloat().coerceIn(5.5f, 64f)
                textLines.add(
                    ScannedTextLine(
                        id = UUID.randomUUID().toString(),
                        text = txt,
                        leftPt = l,
                        topPt = t,
                        widthPt = min(w, pageWidthPt - l).coerceAtLeast(8f),
                        heightPt = h,
                        fontSizePt = fs,
                        isBold = o.optBoolean("bold", false),
                        colorArgb = parseHexColor(o.optString("color"), Color.rgb(20, 20, 24)),
                        align = align,
                    ),
                )
            }
        }

        // 5. 表（行数・列数・セル結合・罫線太さを厳密再現）
        val tables = ArrayList<ScannedTable>()
        json.optJSONArray("tables")?.let { arr ->
            for (i in 0 until arr.length()) {
                val tObj = arr.optJSONObject(i) ?: continue
                val tableX = nx(tObj.optDouble("x", 0.0))
                val tableY = ny(tObj.optDouble("y", 0.0))
                val tableW = nx(tObj.optDouble("w", 0.0)).coerceAtLeast(24f)
                val tableH = ny(tObj.optDouble("h", 0.0)).coerceAtLeast(24f)
                val borderColor = parseHexColor(tObj.optString("borderColor"), Color.rgb(36, 40, 48))
                val defaultBorderW = tObj.optDouble("borderWidthPt", 0.8).toFloat().coerceIn(0.35f, 4f)

                val colWidthsArr = tObj.optJSONArray("colWidths")
                val rowHeightsArr = tObj.optJSONArray("rowHeights")
                val colXs = ArrayList<Float>()
                val rowYs = ArrayList<Float>()

                if (colWidthsArr != null && colWidthsArr.length() > 0) {
                    val raw = (0 until colWidthsArr.length()).map { max(1.0, colWidthsArr.optDouble(it, 100.0)) }
                    val sum = raw.sum()
                    var acc = tableX
                    colXs.add(acc)
                    for (rw in raw) {
                        acc += (rw / sum).toFloat() * tableW
                        colXs.add(acc)
                    }
                }
                if (rowHeightsArr != null && rowHeightsArr.length() > 0) {
                    val raw = (0 until rowHeightsArr.length()).map { max(1.0, rowHeightsArr.optDouble(it, 40.0)) }
                    val sum = raw.sum()
                    var acc = tableY
                    rowYs.add(acc)
                    for (rh in raw) {
                        acc += (rh / sum).toFloat() * tableH
                        rowYs.add(acc)
                    }
                }

                val cellsArr = tObj.optJSONArray("cells") ?: continue
                if (colXs.size < 2) {
                    val maxCols = (0 until cellsArr.length()).maxOfOrNull { idx ->
                        val c = cellsArr.optJSONObject(idx) ?: return@maxOfOrNull 1
                        c.optInt("col", 0) + c.optInt("colSpan", 1).coerceAtLeast(1)
                    }?.coerceAtLeast(1) ?: 1
                    colXs.clear()
                    for (c in 0..maxCols) colXs.add(tableX + tableW * c / maxCols)
                }
                if (rowYs.size < 2) {
                    val maxRows = (0 until cellsArr.length()).maxOfOrNull { idx ->
                        val c = cellsArr.optJSONObject(idx) ?: return@maxOfOrNull 1
                        c.optInt("row", 0) + c.optInt("rowSpan", 1).coerceAtLeast(1)
                    }?.coerceAtLeast(1) ?: 1
                    rowYs.clear()
                    for (r in 0..maxRows) rowYs.add(tableY + tableH * r / maxRows)
                }

                val maxRow = rowYs.size - 1
                val maxCol = colXs.size - 1
                val tableCells = ArrayList<ScannedTableCell>()
                val tableSegments = ArrayList<ScannedLineSegment>()

                for (cIdx in 0 until cellsArr.length()) {
                    val c = cellsArr.optJSONObject(cIdx) ?: continue
                    val r0 = c.optInt("row", 0).coerceIn(0, (maxRow - 1).coerceAtLeast(0))
                    val c0 = c.optInt("col", 0).coerceIn(0, (maxCol - 1).coerceAtLeast(0))
                    val rSpan = c.optInt("rowSpan", 1).coerceIn(1, (maxRow - r0).coerceAtLeast(1))
                    val cSpan = c.optInt("colSpan", 1).coerceIn(1, (maxCol - c0).coerceAtLeast(1))
                    val left = colXs[c0]
                    val top = rowYs[r0]
                    val right = colXs[(c0 + cSpan).coerceAtMost(colXs.lastIndex)]
                    val bottom = rowYs[(r0 + rSpan).coerceAtMost(rowYs.lastIndex)]
                    val cw = (right - left).coerceAtLeast(1f)
                    val ch = (bottom - top).coerceAtLeast(1f)
                    val fillColor = c.optString("fillColor", "")
                        .takeIf { it.isNotBlank() && it != "null" && !it.equals("#FFFFFF", ignoreCase = true) }
                        ?.let { parseHexColor(it, Color.WHITE) }
                    val cellBorderW = c.optDouble("borderWidthPt", defaultBorderW.toDouble()).toFloat().coerceIn(0.35f, 4f)

                    tableCells.add(
                        ScannedTableCell(
                            row = r0,
                            col = c0,
                            rowSpan = rSpan,
                            colSpan = cSpan,
                            leftPt = left,
                            topPt = top,
                            widthPt = cw,
                            heightPt = ch,
                            fillColorArgb = fillColor,
                        ),
                    )
                    // 結合セルの外枠4辺のみを正確に描画する（内部の結合線を描かない）。
                    tableSegments.add(ScannedLineSegment(left, top, right, top, cellBorderW, borderColor))
                    tableSegments.add(ScannedLineSegment(left, bottom, right, bottom, cellBorderW, borderColor))
                    tableSegments.add(ScannedLineSegment(left, top, left, bottom, cellBorderW, borderColor))
                    tableSegments.add(ScannedLineSegment(right, top, right, bottom, cellBorderW, borderColor))

                    val cellText = c.optString("text", "")
                    if (cellText.isNotBlank()) {
                        val subLines = cellText.split('\n')
                        val padX = 4f
                        val padY = 3f
                        val innerH = (ch - padY * 2f).coerceAtLeast(8f)
                        val perLineH = innerH / subLines.size.coerceAtLeast(1)
                        val align = when (c.optString("align", "left").lowercase()) {
                            "center" -> ScannedTextAlign.Center
                            "right" -> ScannedTextAlign.Right
                            else -> ScannedTextAlign.Left
                        }
                        val fs = c.optDouble("fontSizePt", min(10.5, perLineH * 0.72)).toFloat().coerceIn(5.5f, 32f)
                        val txtColor = parseHexColor(c.optString("textColor"), Color.rgb(20, 20, 24))
                        val isBold = c.optBoolean("bold", false)
                        subLines.forEachIndexed { li, lineStr ->
                            if (lineStr.isNotEmpty()) {
                                textLines.add(
                                    ScannedTextLine(
                                        id = UUID.randomUUID().toString(),
                                        text = lineStr,
                                        leftPt = left + padX,
                                        topPt = top + padY + perLineH * li,
                                        widthPt = (cw - padX * 2f).coerceAtLeast(6f),
                                        heightPt = perLineH,
                                        fontSizePt = fs,
                                        isBold = isBold,
                                        colorArgb = txtColor,
                                        align = align,
                                    ),
                                )
                            }
                        }
                    }
                }

                if (tableCells.isNotEmpty()) {
                    tables.add(
                        ScannedTable(
                            leftPt = tableX,
                            topPt = tableY,
                            widthPt = tableW,
                            heightPt = tableH,
                            columnXsPt = colXs,
                            rowYsPt = rowYs,
                            cells = tableCells,
                            segments = tableSegments,
                        ),
                    )
                }
            }
        }

        // 6. イラスト・地図のみの部分切り抜き（写真全体貼り付け禁止ガードを厳格適用）
        val graphics = ArrayList<ScannedGraphicRegion>()
        var totalCropAreaRatio = 0f
        json.optJSONArray("cropRegions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val xNorm = (o.optDouble("x", 0.0).toFloat() / 1000f).coerceIn(0f, 1f)
                val yNorm = (o.optDouble("y", 0.0).toFloat() / 1000f).coerceIn(0f, 1f)
                val wNorm = (o.optDouble("w", 0.0).toFloat() / 1000f).coerceIn(0f, 1f - xNorm)
                val hNorm = (o.optDouble("h", 0.0).toFloat() / 1000f).coerceIn(0f, 1f - yNorm)
                val area = wNorm * hNorm
                // 単体で紙面の45%超、または合計65%超の切り抜きは写真全体貼付とみなし除外する。
                if (area < 0.002f || area > MAX_SINGLE_CROP_AREA_RATIO) continue
                if (totalCropAreaRatio + area > MAX_TOTAL_CROP_AREA_RATIO) continue
                totalCropAreaRatio += area

                val sx = (xNorm * cleanBitmap.width).roundToInt().coerceIn(0, cleanBitmap.width - 2)
                val sy = (yNorm * cleanBitmap.height).roundToInt().coerceIn(0, cleanBitmap.height - 2)
                val sw = (wNorm * cleanBitmap.width).roundToInt().coerceIn(1, cleanBitmap.width - sx)
                val sh = (hNorm * cleanBitmap.height).roundToInt().coerceIn(1, cleanBitmap.height - sy)
                val cropped = Bitmap.createBitmap(cleanBitmap, sx, sy, sw, sh)
                PdfScanProEngine.cleanGraphicBackgroundForAi(cropped)
                graphics.add(
                    ScannedGraphicRegion(
                        leftPt = xNorm * pageWidthPt,
                        topPt = yNorm * pageHeightPt,
                        widthPt = wNorm * pageWidthPt,
                        heightPt = hNorm * pageHeightPt,
                        bitmap = cropped,
                    ),
                )
            }
        }

        val blocks = if (textLines.isNotEmpty()) {
            listOf(ScannedTextBlock(id = UUID.randomUUID().toString(), lines = textLines))
        } else emptyList()

        return ScannedDocumentPage(
            id = UUID.randomUUID().toString(),
            pageWidthPt = pageWidthPt,
            pageHeightPt = pageHeightPt,
            sourceWidthPx = cleanBitmap.width,
            sourceHeightPx = cleanBitmap.height,
            correctedPreview = cleanBitmap,
            blocks = blocks,
            tables = tables,
            lines = lines,
            fills = fills,
            graphics = graphics,
            shapes = shapes,
            reconstructedByAi = true,
        )
    }

    private fun parseHexColor(raw: String?, fallback: Int): Int {
        if (raw.isNullOrBlank()) return fallback
        val normalized = if (raw.startsWith("#")) raw else "#$raw"
        return runCatching { Color.parseColor(normalized) }.getOrDefault(fallback)
    }
}
