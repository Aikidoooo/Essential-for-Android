package jp.essential.app.feature.lovepdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** PDF Scan Pro の再構築エンジンモード。 */
internal enum class ScanProAiEngineMode(val id: String, val label: String) {
    Auto("auto", "自動"),
    GeminiCloud("gemini", "Gemini"),
    OnDevice("on_device", "端末内AI"),
    Local("local", "ローカル");

    companion object {
        fun fromId(id: String?): ScanProAiEngineMode =
            entries.firstOrNull { it.id == id } ?: Auto
    }
}

/** Gemini API で使用するビジョンモデル種別。 */
internal enum class ScanProGeminiModel(val modelId: String, val shortLabel: String, val displayLabel: String) {
    Flash25("gemini-2.5-flash", "2.5 Flash", "Gemini 2.5 Flash"),
    FlashLite25("gemini-2.5-flash-lite", "Flash-Lite", "Gemini 2.5 Flash-Lite"),
    Pro25("gemini-2.5-pro", "2.5 Pro", "Gemini 2.5 Pro");

    companion object {
        fun fromModelId(id: String?): ScanProGeminiModel =
            entries.firstOrNull { it.modelId == id } ?: Flash25
    }
}

/** 端末搭載 AI（Gemini Nano / AICore）の利用可能状態。 */
internal sealed interface OnDeviceAiStatus {
    data object Checking : OnDeviceAiStatus
    data object Available : OnDeviceAiStatus
    data object Downloadable : OnDeviceAiStatus
    data class Downloading(val bytesDownloaded: Long) : OnDeviceAiStatus
    data object Unavailable : OnDeviceAiStatus
}

/**
 * PDF Scan Pro の AI 設定ストア。
 * Gemini API キーは Android Keystore の AES-GCM 鍵で暗号化して端末内にのみ保存する（平文保存・外部共有なし）。
 */
internal class ScanProAiSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("scan_pro_ai_prefs", Context.MODE_PRIVATE)

    /** 選択中の再構築エンジンモード。 */
    var engineMode: ScanProAiEngineMode
        get() {
            val saved = prefs.getString(KEY_ENGINE_MODE, null)
            if (saved != null) return ScanProAiEngineMode.fromId(saved)
            return if (prefs.getBoolean("on_device_ai_enabled", true)) {
                ScanProAiEngineMode.Auto
            } else {
                ScanProAiEngineMode.Local
            }
        }
        set(value) {
            prefs.edit()
                .putString(KEY_ENGINE_MODE, value.id)
                .putBoolean("on_device_ai_enabled", value != ScanProAiEngineMode.Local)
                .apply()
        }

    /** 既存 UI 互換用の端末内 AI 優先フラグ。 */
    var preferOnDeviceAi: Boolean
        get() = engineMode == ScanProAiEngineMode.Auto || engineMode == ScanProAiEngineMode.OnDevice
        set(value) {
            engineMode = if (value) ScanProAiEngineMode.Auto else ScanProAiEngineMode.Local
        }

    /** 使用する Gemini モデル。 */
    var geminiModel: ScanProGeminiModel
        get() = ScanProGeminiModel.fromModelId(prefs.getString(KEY_GEMINI_MODEL, null))
        set(value) {
            prefs.edit().putString(KEY_GEMINI_MODEL, value.modelId).apply()
        }

    /** API キーが端末内に保存済みかどうか。 */
    val hasGeminiApiKey: Boolean
        get() = !prefs.getString(KEY_GEMINI_API_KEY_ENC, null).isNullOrBlank()

    /** Keystore で暗号化された Gemini API キーを復号して取得する（未設定・復号不可時は空文字）。 */
    fun loadGeminiApiKey(): String {
        val blob = prefs.getString(KEY_GEMINI_API_KEY_ENC, null) ?: return ""
        return runCatching { decryptSecret(blob) }.getOrDefault("")
    }

    /** Gemini API キーを暗号化して保存する（空白の場合は削除する）。 */
    fun saveGeminiApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            clearGeminiApiKey()
            return
        }
        val encrypted = encryptSecret(trimmed)
        prefs.edit().putString(KEY_GEMINI_API_KEY_ENC, encrypted).apply()
    }

    /** 保存済み Gemini API キーを削除する。 */
    fun clearGeminiApiKey() {
        prefs.edit().remove(KEY_GEMINI_API_KEY_ENC).apply()
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun encryptSecret(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val dataB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        return "$ivB64:$dataB64"
    }

    private fun decryptSecret(blob: String): String {
        val sep = blob.indexOf(':')
        if (sep <= 0) return ""
        val iv = Base64.decode(blob.substring(0, sep), Base64.NO_WRAP)
        val cipherBytes = Base64.decode(blob.substring(sep + 1), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
    }

    private companion object {
        const val KEY_ENGINE_MODE = "engine_mode"
        const val KEY_GEMINI_MODEL = "gemini_model"
        const val KEY_GEMINI_API_KEY_ENC = "gemini_api_key_enc"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "essential_scanpro_gemini_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

/**
 * Gemini API（高速クラウドビジョン）および端末搭載 AI（Gemini Nano / AICore）を使って
 * 写真を「元のレイアウトに忠実な構造化データ化 PDF」へ変換するクライアント。
 */
internal object ScanProAiClient {

    private const val MAX_SINGLE_CROP_AREA_RATIO = 0.45f
    private const val MAX_TOTAL_CROP_AREA_RATIO = 0.65f
    private const val MAX_ON_DEVICE_IMAGE_EDGE_PX = 1280
    private const val MAX_ON_DEVICE_OUTPUT_TOKENS = 4096
    private const val MAX_CLOUD_IMAGE_EDGE_PX = 1800
    private const val CLOUD_JPEG_QUALITY = 86
    private const val CLOUD_MAX_OUTPUT_TOKENS = 16384
    private const val CLOUD_CONNECT_TIMEOUT_MS = 15_000
    private const val CLOUD_READ_TIMEOUT_MS = 60_000
    private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"

    /** クラウド Gemini 用の厳密・高精度レイアウト再構築プロンプト。 */
    internal val CLOUD_RECONSTRUCTION_PROMPT = """
添付した写真を、元のレイアウトに忠実なデータ化PDFへ再構築するための構造化JSONを返してください。
すべての座標は画像の左上を (0, 0)、右下を (1000, 1000) とする正規化数値座標で表してください。

必須要件（厳守）:
1. 文字は画像ではなく、選択・コピー可能なテキストとして一字一句打ち直す。省略・要約・改変・推測による書き換えをしない。
   特にページ番号 (例: p.333, p.335, p.232,233, p.428) やカンマ・ピリオド・記号を正確に読み取り、欠落や誤変換をしない。
2. 図・表・グラフ・罫線は、元の形状や配置を忠実にベクター再現する。
3. 表の行数、列数、セルの結合 (rowSpan, colSpan)、罫線の太さ (borderWidthPt, 通常0.5〜0.9pt・外枠0.8〜1.2pt) を変更しない。
   左右や上下に分かれて並んでいる複数の独立した表は、絶対に1つの表に結合せず、それぞれ別の tables 要素として出力する。
4. 表の中にある文字は textLines に重複出力せず、該当する table の cells[].text に入れる。空セルは text: "" として必ず枠を残す。
5. 文字の大きさ (fontSizePt, A4幅595pt基準)、太字、色、余白、改行、揃え位置 (left/center/right) を可能な限り維持する。
   同じ行の記入欄（例: "2年　　組　　番　氏名"）は元の横位置と下線を崩さず再現する。
6. 再現が難しいイラスト・地図・写真のみ cropRegions に切り抜き矩形を出力する。
7. 写真全体や書類全体を含む切り抜き矩形は絶対に出力しない。文字や表だけの領域を cropRegions に入れない。
8. 出力はJSONオブジェクトのみとし、説明文やMarkdownコードフェンスは付けない。

JSONスキーマ:
{
  "textLines": [
    {"text": "文字列", "x": 50, "y": 40, "w": 200, "h": 18, "fontSizePt": 10.0, "bold": false, "color": "#141418", "align": "left"}
  ],
  "fills": [
    {"x": 50, "y": 40, "w": 200, "h": 24, "color": "#EEF2F7"}
  ],
  "lines": [
    {"x1": 50, "y1": 900, "x2": 545, "y2": 900, "strokeWidthPt": 0.7, "color": "#1F2937"}
  ],
  "shapes": [
    {"type": "rect", "x": 50, "y": 780, "w": 495, "h": 48, "cornerRadiusPt": 0, "strokeWidthPt": 0.6, "strokeColor": "#1F2937", "fillColor": null},
    {"type": "oval", "x": 100, "y": 500, "w": 80, "h": 80, "strokeWidthPt": 0.8, "strokeColor": "#DC2626", "fillColor": null},
    {"type": "polygon", "points": [[100,100],[150,200],[50,200]], "closed": true, "strokeWidthPt": 0.8, "strokeColor": "#2563EB", "fillColor": null}
  ],
  "tables": [
    {
      "x": 50, "y": 100, "w": 240, "h": 620,
      "colWidths": [90, 75, 75],
      "rowHeights": [36, 22, 22],
      "borderColor": "#1F2937",
      "borderWidthPt": 0.65,
      "cells": [
        {"row": 0, "col": 0, "rowSpan": 1, "colSpan": 3, "text": "見出し", "fillColor": null, "textColor": "#111827", "fontSizePt": 8.5, "bold": true, "align": "center", "borderWidthPt": 0.65}
      ]
    }
  ],
  "cropRegions": [
    {"x": 100, "y": 500, "w": 220, "h": 180, "kind": "illustration"}
  ]
}
""".trimIndent()

    /** 端末内 AI（トークン制約あり）向けの簡潔かつ高精度な指示文。 */
    private val ON_DEVICE_RECONSTRUCTION_PROMPT = """
写真を元レイアウト忠実なPDFデータにするJSONのみ返してください。座標は左上(0,0)〜右下(1000,1000)。
要件:
- 文字は省略・改変せず一字一句正確に textLines または tables[].cells[].text に出力（カンマや数字を誤らない）。
- 左右・上下に並ぶ別の表は分け、行数・列数・rowSpan・colSpan・細い罫線(0.6pt)を保持。表内の文字は textLines に重複出力しない。
- 空セルも必ず残す。イラスト・地図のみ cropRegions に出し、写真全体や文字・表は入れない。
- 説明文・Markdownフェンス禁止。
スキーマ:
{"textLines":[{"text":"","x":0,"y":0,"w":100,"h":20,"fontSizePt":9.5,"bold":false,"color":"#141418","align":"left"}],"fills":[{"x":0,"y":0,"w":100,"h":24,"color":"#EEF2F7"}],"lines":[{"x1":0,"y1":0,"x2":100,"y2":0,"strokeWidthPt":0.7,"color":"#1F2937"}],"shapes":[{"type":"rect","x":0,"y":0,"w":100,"h":50,"cornerRadiusPt":0,"strokeWidthPt":0.6,"strokeColor":"#1F2937","fillColor":null}],"tables":[{"x":0,"y":0,"w":300,"h":400,"colWidths":[100,100,100],"rowHeights":[32,24],"borderColor":"#1F2937","borderWidthPt":0.6,"cells":[{"row":0,"col":0,"rowSpan":1,"colSpan":1,"text":"","fillColor":null,"textColor":"#111827","fontSizePt":8.5,"bold":false,"align":"center","borderWidthPt":0.6}]}],"cropRegions":[{"x":0,"y":0,"w":100,"h":100,"kind":"illustration"}]}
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
     * Gemini API（クラウド高速・高精度ビジョン）で透視補正済み画像を再構築する。
     */
    suspend fun analyzeWithGeminiCloud(
        correctedBitmap: Bitmap,
        apiKey: String,
        model: ScanProGeminiModel,
    ): ScannedDocumentPage = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        require(trimmedKey.isNotEmpty()) { "Gemini APIキーが未設定です" }
        val cleanBitmap = PdfScanProEngine.normalizeDocumentLighting(correctedBitmap)

        val jpegBytes = encodeBitmapForCloud(cleanBitmap)
        val imageBase64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)

        // Flash 系は thinkingBudget=0 で大幅高速化する。API が thinkingConfig 非対応で 400 を返したら外して再試行する。
        val thinkingBudget = if (model == ScanProGeminiModel.Pro25) null else 0
        // API キーは URL クエリではなく HTTP ヘッダー x-goog-api-key で送信し、ログ・プロキシへの露出を防ぐ。
        val endpoint = "$GEMINI_API_BASE/${model.modelId}:generateContent"

        val responseBody = try {
            postGeminiJson(
                endpoint = endpoint,
                apiKey = trimmedKey,
                body = buildGeminiRequestBodyJson(
                    imageBase64 = imageBase64,
                    mimeType = "image/jpeg",
                    prompt = CLOUD_RECONSTRUCTION_PROMPT,
                    maxOutputTokens = CLOUD_MAX_OUTPUT_TOKENS,
                    thinkingBudget = thinkingBudget,
                ).toString(),
            )
        } catch (firstErr: GeminiHttpException) {
            if (firstErr.httpCode == 400 && thinkingBudget != null) {
                postGeminiJson(
                    endpoint = endpoint,
                    apiKey = trimmedKey,
                    body = buildGeminiRequestBodyJson(
                        imageBase64 = imageBase64,
                        mimeType = "image/jpeg",
                        prompt = CLOUD_RECONSTRUCTION_PROMPT,
                        maxOutputTokens = CLOUD_MAX_OUTPUT_TOKENS,
                        thinkingBudget = null,
                    ).toString(),
                )
            } else {
                throw firstErr
            }
        }

        val responseText = extractGeminiResponseText(responseBody)
        val jsonPayload = extractJsonObjectFromText(responseText)
        buildScannedPageFromAiJson(
            cleanBitmap = cleanBitmap,
            json = jsonPayload,
            engineLabel = model.displayLabel,
        )
    }

    /**
     * 透視補正済み画像から端末搭載 AI（Gemini Nano）を使って `ScannedDocumentPage` を生成する。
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

            val longest = max(cleanBitmap.width, cleanBitmap.height)
            val sendBmp = if (longest > MAX_ON_DEVICE_IMAGE_EDGE_PX) {
                val scale = MAX_ON_DEVICE_IMAGE_EDGE_PX.toFloat() / longest.toFloat()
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
                    TextPart(ON_DEVICE_RECONSTRUCTION_PROMPT),
                ) {
                    temperature = 0.0f
                    topK = 1
                    candidateCount = 1
                    maxOutputTokens = MAX_ON_DEVICE_OUTPUT_TOKENS
                }
                val response = model.generateContent(request)
                response.candidates.firstOrNull()?.text.orEmpty()
            } finally {
                if (sendBmp !== cleanBitmap && !sendBmp.isRecycled) sendBmp.recycle()
            }

            val jsonPayload = extractJsonObjectFromText(responseText)
            buildScannedPageFromAiJson(
                cleanBitmap = cleanBitmap,
                json = jsonPayload,
                engineLabel = "端末内AI",
            )
        } finally {
            runCatching { model.close() }
        }
    }

    /** Gemini REST API リクエスト JSON を組み立てる（純粋関数・JVM テスト対応）。 */
    internal fun buildGeminiRequestBodyJson(
        imageBase64: String,
        mimeType: String,
        prompt: String,
        maxOutputTokens: Int = CLOUD_MAX_OUTPUT_TOKENS,
        thinkingBudget: Int? = 0,
    ): JSONObject {
        val inlineData = JSONObject()
            .put("mime_type", mimeType)
            .put("data", imageBase64)
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(JSONObject().put("inline_data", inlineData))
        val contents = JSONArray()
            .put(JSONObject().put("role", "user").put("parts", parts))
        val generationConfig = JSONObject()
            .put("temperature", 0.0)
            .put("maxOutputTokens", maxOutputTokens)
            .put("responseMimeType", "application/json")
        if (thinkingBudget != null) {
            generationConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", thinkingBudget))
        }
        return JSONObject()
            .put("contents", contents)
            .put("generationConfig", generationConfig)
    }

    /** Gemini REST API レスポンス JSON から構造化テキストパートを抽出する。 */
    internal fun extractGeminiResponseText(rawResponseJson: String): String {
        val root = JSONObject(rawResponseJson)
        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val blockReason = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            if (blockReason.isNotEmpty()) error("Gemini応答がブロックされました ($blockReason)")
            error("Geminiから有効な応答が返りませんでした")
        }
        val first = candidates.getJSONObject(0)
        val finishReason = first.optString("finishReason", "")
        if (finishReason.equals("MAX_TOKENS", ignoreCase = true)) {
            error("出力が長すぎて途中で途切れました。対象範囲を絞るか、Proモデルで再試行してください")
        }
        val parts = first.optJSONObject("content")?.optJSONArray("parts")
            ?: error("Gemini応答に本文がありません")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            // 思考パート（thought: true）は JSON 抽出対象から除外する。
            if (part.optBoolean("thought", false)) continue
            val t = part.optString("text", "")
            if (t.isNotEmpty()) sb.append(t)
        }
        val result = sb.toString().trim()
        if (result.isEmpty()) error("Gemini応答のテキストが空でした")
        return result
    }

    private fun encodeBitmapForCloud(bitmap: Bitmap): ByteArray {
        val longest = max(bitmap.width, bitmap.height)
        val resized = if (longest > MAX_CLOUD_IMAGE_EDGE_PX) {
            val scale = MAX_CLOUD_IMAGE_EDGE_PX.toFloat() / longest.toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
        } else bitmap
        return try {
            val out = ByteArrayOutputStream()
            resized.compress(Bitmap.CompressFormat.JPEG, CLOUD_JPEG_QUALITY, out)
            out.toByteArray()
        } finally {
            if (resized !== bitmap && !resized.isRecycled) resized.recycle()
        }
    }

    private class GeminiHttpException(val httpCode: Int, message: String) : RuntimeException(message)

    private fun postGeminiJson(endpoint: String, apiKey: String, body: String): String {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CLOUD_CONNECT_TIMEOUT_MS
            readTimeout = CLOUD_READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { os ->
                os.write(body.toByteArray(StandardCharsets.UTF_8))
                os.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val apiMsg = runCatching {
                    JSONObject(text).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                val friendly = when (code) {
                    400 -> "Gemini APIリクエストエラー${if (apiMsg.isNotEmpty()) ": $apiMsg" else ""}"
                    401, 403 -> "Gemini APIキーが無効か権限がありません"
                    429 -> "Gemini APIの利用上限に達しました。少し待ってから再試行してください"
                    else -> "Gemini APIエラー (HTTP $code)${if (apiMsg.isNotEmpty()) ": $apiMsg" else ""}"
                }
                throw GeminiHttpException(code, friendly)
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    /** AI 応答本文から構造化 JSON オブジェクトを抽出する。 */
    internal fun extractJsonObjectFromText(rawText: String): JSONObject {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) error("AIから有効な応答が返りませんでした")
        val unwrapped = trimmed
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = unwrapped.indexOf('{')
        val end = unwrapped.lastIndexOf('}')
        if (start < 0 || end <= start) error("AI応答のJSON解析に失敗しました")
        return JSONObject(unwrapped.substring(start, end + 1))
    }

    /** AI JSON を `ScannedDocumentPage` へ変換する（写真全体貼り付け禁止ガード・重複罫線除去付き）。 */
    internal fun buildScannedPageFromAiJson(
        cleanBitmap: Bitmap,
        json: JSONObject,
        engineLabel: String = "AI再構築",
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
        val rawLines = ArrayList<ScannedLineSegment>()
        json.optJSONArray("lines")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                rawLines.add(
                    ScannedLineSegment(
                        startXPt = nx(o.optDouble("x1", 0.0)),
                        startYPt = ny(o.optDouble("y1", 0.0)),
                        endXPt = nx(o.optDouble("x2", 0.0)),
                        endYPt = ny(o.optDouble("y2", 0.0)),
                        strokeWidthPt = o.optDouble("strokeWidthPt", 0.7).toFloat().coerceIn(0.35f, 4f),
                        colorArgb = parseHexColor(o.optString("color"), Color.rgb(30, 32, 38)),
                    ),
                )
            }
        }
        val lines = deduplicateLineSegments(rawLines)

        // 3. ベクター図形（矩形・円/楕円・多角形/折れ線）
        val shapes = ArrayList<ScannedVectorShape>()
        json.optJSONArray("shapes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val type = o.optString("type", "").lowercase()
                val sw = o.optDouble("strokeWidthPt", 0.75).toFloat().coerceIn(0.35f, 4f)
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

        // 5. 表（行数・列数・セル結合・罫線太さを厳密再現、共有辺は重複排除してシャープに描画）
        val tables = ArrayList<ScannedTable>()
        json.optJSONArray("tables")?.let { arr ->
            for (i in 0 until arr.length()) {
                val tObj = arr.optJSONObject(i) ?: continue
                val tableX = nx(tObj.optDouble("x", 0.0))
                val tableY = ny(tObj.optDouble("y", 0.0))
                val tableW = nx(tObj.optDouble("w", 0.0)).coerceAtLeast(24f)
                val tableH = ny(tObj.optDouble("h", 0.0)).coerceAtLeast(24f)
                val borderColor = parseHexColor(tObj.optString("borderColor"), Color.rgb(36, 40, 48))
                val defaultBorderW = tObj.optDouble("borderWidthPt", 0.65).toFloat().coerceIn(0.35f, 2.5f)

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
                val rawTableSegments = ArrayList<ScannedLineSegment>()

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
                    val cellBorderW = c.optDouble("borderWidthPt", defaultBorderW.toDouble()).toFloat().coerceIn(0.35f, 2.5f)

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
                    // 結合セルの外枠4辺を追加し、後段で共有辺を重複除去する。
                    rawTableSegments.add(ScannedLineSegment(left, top, right, top, cellBorderW, borderColor))
                    rawTableSegments.add(ScannedLineSegment(left, bottom, right, bottom, cellBorderW, borderColor))
                    rawTableSegments.add(ScannedLineSegment(left, top, left, bottom, cellBorderW, borderColor))
                    rawTableSegments.add(ScannedLineSegment(right, top, right, bottom, cellBorderW, borderColor))

                    val cellText = c.optString("text", "")
                    if (cellText.isNotBlank()) {
                        val subLines = cellText.split('\n')
                        val padX = min(3.5f, cw * 0.08f)
                        val padY = min(2.0f, ch * 0.08f)
                        val innerH = (ch - padY * 2f).coerceAtLeast(6f)
                        val perLineH = innerH / subLines.size.coerceAtLeast(1)
                        val align = when (c.optString("align", "left").lowercase()) {
                            "center" -> ScannedTextAlign.Center
                            "right" -> ScannedTextAlign.Right
                            else -> ScannedTextAlign.Left
                        }
                        val fs = c.optDouble("fontSizePt", min(9.5, perLineH * 0.72)).toFloat().coerceIn(5.0f, 32f)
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
                                        widthPt = (cw - padX * 2f).coerceAtLeast(5f),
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
                            segments = deduplicateLineSegments(rawTableSegments),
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
            engineLabel = engineLabel,
        )
    }

    /**
     * 同一線上に重なる水平・垂直線分（隣接セルの共有辺など）を統合・重複排除し、
     * 罫線の二重描画や太さムラを解消する。
     */
    internal fun deduplicateLineSegments(
        segments: List<ScannedLineSegment>,
        coordTolPt: Float = 0.6f,
    ): List<ScannedLineSegment> {
        if (segments.size <= 1) return segments
        val result = ArrayList<ScannedLineSegment>(segments.size)
        val diagonal = ArrayList<ScannedLineSegment>()
        val horiz = ArrayList<ScannedLineSegment>()
        val vert = ArrayList<ScannedLineSegment>()

        for (seg in segments) {
            when {
                abs(seg.startYPt - seg.endYPt) <= coordTolPt -> {
                    val y = (seg.startYPt + seg.endYPt) * 0.5f
                    horiz.add(
                        seg.copy(
                            startXPt = min(seg.startXPt, seg.endXPt),
                            endXPt = max(seg.startXPt, seg.endXPt),
                            startYPt = y,
                            endYPt = y,
                        ),
                    )
                }
                abs(seg.startXPt - seg.endXPt) <= coordTolPt -> {
                    val x = (seg.startXPt + seg.endXPt) * 0.5f
                    vert.add(
                        seg.copy(
                            startXPt = x,
                            endXPt = x,
                            startYPt = min(seg.startYPt, seg.endYPt),
                            endYPt = max(seg.startYPt, seg.endYPt),
                        ),
                    )
                }
                else -> diagonal.add(seg)
            }
        }

        // 水平線統合（同一 Y かつ重なり・接触）
        val sortedH = horiz.sortedWith(compareBy({ it.startYPt }, { it.startXPt }))
        for (seg in sortedH) {
            val matchIdx = result.indexOfLast { ex ->
                abs(ex.startYPt - ex.endYPt) <= coordTolPt &&
                    abs(ex.startYPt - seg.startYPt) <= coordTolPt &&
                    ex.colorArgb == seg.colorArgb &&
                    seg.startXPt <= ex.endXPt + coordTolPt &&
                    seg.endXPt >= ex.startXPt - coordTolPt
            }
            if (matchIdx >= 0) {
                val ex = result[matchIdx]
                result[matchIdx] = ex.copy(
                    startXPt = min(ex.startXPt, seg.startXPt),
                    endXPt = max(ex.endXPt, seg.endXPt),
                    strokeWidthPt = max(ex.strokeWidthPt, seg.strokeWidthPt),
                )
            } else {
                result.add(seg)
            }
        }

        // 垂直線統合（同一 X かつ重なり・接触）
        val sortedV = vert.sortedWith(compareBy({ it.startXPt }, { it.startYPt }))
        for (seg in sortedV) {
            val matchIdx = result.indexOfLast { ex ->
                abs(ex.startXPt - ex.endXPt) <= coordTolPt &&
                    abs(ex.startXPt - seg.startXPt) <= coordTolPt &&
                    ex.colorArgb == seg.colorArgb &&
                    seg.startYPt <= ex.endYPt + coordTolPt &&
                    seg.endYPt >= ex.startYPt - coordTolPt
            }
            if (matchIdx >= 0) {
                val ex = result[matchIdx]
                result[matchIdx] = ex.copy(
                    startYPt = min(ex.startYPt, seg.startYPt),
                    endYPt = max(ex.endYPt, seg.endYPt),
                    strokeWidthPt = max(ex.strokeWidthPt, seg.strokeWidthPt),
                )
            } else {
                result.add(seg)
            }
        }

        result.addAll(diagonal)
        return result
    }

    private fun parseHexColor(raw: String?, fallback: Int): Int {
        if (raw.isNullOrBlank()) return fallback
        val normalized = if (raw.startsWith("#")) raw else "#$raw"
        return runCatching { Color.parseColor(normalized) }.getOrDefault(fallback)
    }
}
