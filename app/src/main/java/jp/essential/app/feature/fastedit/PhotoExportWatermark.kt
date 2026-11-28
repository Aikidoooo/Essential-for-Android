package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class PhotoWatermarkPlacement(val horizontal: Float, val vertical: Float, val label: String) {
    TopLeft(0f, 0f, "左上"),
    TopCenter(.5f, 0f, "上中央"),
    TopRight(1f, 0f, "右上"),
    CenterLeft(0f, .5f, "左中央"),
    Center(.5f, .5f, "中央"),
    CenterRight(1f, .5f, "右中央"),
    BottomLeft(0f, 1f, "左下"),
    BottomCenter(.5f, 1f, "下中央"),
    BottomRight(1f, 1f, "右下"),
}

internal data class PhotoExportWatermark(
    val text: String,
    val placement: PhotoWatermarkPlacement = PhotoWatermarkPlacement.BottomRight,
    val opacityPercent: Int = 85,
    val colorArgb: Int = Color.WHITE,
    val sizePercent: Int = 6,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val rotationDegrees: Float = 0f,
    val shadow: Boolean = true,
    val offsetXPercent: Int = 0,
    val offsetYPercent: Int = 0,
    val fontFamily: String = "sans-serif",
) {
    init {
        require(text.isNotBlank() && text.length <= MAX_TEXT_LENGTH && text.none(Char::isISOControl))
        require(opacityPercent in OPACITY_RANGE)
        require(sizePercent in SIZE_RANGE)
        require(rotationDegrees.isFinite() && rotationDegrees in ROTATION_RANGE)
        require(offsetXPercent in OFFSET_RANGE && offsetYPercent in OFFSET_RANGE)
        require(fontFamily in listOf("sans-serif", "serif", "monospace"))
    }

    companion object {
        const val MAX_TEXT_LENGTH = 96
        val OPACITY_RANGE = 0..100
        val SIZE_RANGE = 1..20
        val ROTATION_RANGE = -45f..45f
        val OFFSET_RANGE = -50..50
    }
}

/** 元レンダーを変更せず、export copyへテキスト透かしを描画する。 */
internal fun photoApplyExportWatermark(source: Bitmap, watermark: PhotoExportWatermark): Bitmap {
    require(!source.isRecycled && source.width > 0 && source.height > 0)
    val output = source.copy(Bitmap.Config.ARGB_8888, true)
    try {
        if (watermark.opacityPercent == 0) return output
        val shortSide = min(output.width, output.height).toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = watermark.colorArgb
            alpha = (watermark.opacityPercent * 255f / 100f).roundToInt()
            textSize = (shortSide * watermark.sizePercent / 100f).coerceAtLeast(12f)
            typeface = Typeface.create(watermark.fontFamily, when {
                watermark.bold && watermark.italic -> Typeface.BOLD_ITALIC
                watermark.bold -> Typeface.BOLD
                watermark.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            })
            textAlign = when (watermark.placement.horizontal) {
                0f -> Paint.Align.LEFT
                1f -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            if (watermark.shadow) setShadowLayer(textSize * .08f, 0f, 0f, Color.BLACK)
        }
        val margin = (paint.textSize * .7f).coerceAtLeast(6f)
        val maxTextWidth = (output.width - margin * 2f).coerceAtLeast(1f)
        val radians = Math.toRadians(watermark.rotationDegrees.toDouble())
        val expand = (abs(cos(radians)) + abs(sin(radians))).toFloat().coerceAtLeast(1f)
        val measured = paint.measureText(watermark.text)
        // 回転後の外接矩形がキャンバスを超えないよう、幅と高さの両方から縮める。
        val metricsBefore = paint.fontMetrics
        val textHeight = (metricsBefore.descent - metricsBefore.ascent).coerceAtLeast(1f)
        val widthLimit = (output.width - margin * 2f) / expand
        val heightLimit = (output.height - margin * 2f) / expand
        val scale = minOf(1f, widthLimit / measured.coerceAtLeast(1f), heightLimit / textHeight)
        if (scale < 1f) paint.textSize *= scale
        val metrics = paint.fontMetrics
        val textWidth = paint.measureText(watermark.text)
        if (watermark.rotationDegrees == 0f) {
            val x = when (watermark.placement.horizontal) {
                0f -> margin
                1f -> output.width - margin
                else -> output.width / 2f
            } + output.width * watermark.offsetXPercent / 100f
            val y = when (watermark.placement.vertical) {
                0f -> margin - metrics.ascent
                1f -> output.height - margin - metrics.descent
                else -> output.height / 2f - (metrics.ascent + metrics.descent) / 2f
            } + output.height * watermark.offsetYPercent / 100f
            Canvas(output).drawText(watermark.text, x, y, paint)
        } else {
            val height = (metrics.descent - metrics.ascent).coerceAtLeast(1f)
            val rotatedWidth = abs(textWidth * cos(radians)).toFloat() + abs(height * sin(radians)).toFloat()
            val rotatedHeight = abs(textWidth * sin(radians)).toFloat() + abs(height * cos(radians)).toFloat()
            val minCenterX = minOf(rotatedWidth / 2f, output.width - rotatedWidth / 2f)
            val maxCenterX = maxOf(rotatedWidth / 2f, output.width - rotatedWidth / 2f)
            val centerX = (when (watermark.placement.horizontal) {
                0f -> margin + rotatedWidth / 2f
                1f -> output.width - margin - rotatedWidth / 2f
                else -> output.width / 2f
            } + output.width * watermark.offsetXPercent / 100f)
                .coerceIn(minCenterX, maxCenterX)
            val minCenterY = minOf(rotatedHeight / 2f, output.height - rotatedHeight / 2f)
            val maxCenterY = maxOf(rotatedHeight / 2f, output.height - rotatedHeight / 2f)
            val centerY = (when (watermark.placement.vertical) {
                0f -> margin + rotatedHeight / 2f
                1f -> output.height - margin - rotatedHeight / 2f
                else -> output.height / 2f
            } + output.height * watermark.offsetYPercent / 100f)
                .coerceIn(minCenterY, maxCenterY)
            val canvas = Canvas(output)
            paint.textAlign = Paint.Align.CENTER
            canvas.save()
            canvas.translate(centerX, centerY)
            canvas.rotate(watermark.rotationDegrees)
            canvas.drawText(watermark.text, 0f, -(metrics.ascent + metrics.descent) / 2f, paint)
            canvas.restore()
        }
        return output
    } catch (error: Throwable) {
        output.recycle()
        throw error
    }
}

/** グラフィック（画像・ロゴ）透かし設定（LR-HELP-SHARE-103）。 */
internal data class PhotoGraphicWatermarkSettings(
    val imageUri: String = "",
    val assetName: String? = null,
    val placement: PhotoWatermarkPlacement = PhotoWatermarkPlacement.BottomRight,
    val sizePercent: Int = 18,
    val opacityPercent: Int = 85,
    val marginPercent: Int = 3,
    val offsetXPercent: Int = 0,
    val offsetYPercent: Int = 0,
) {
    init {
        require(imageUri.length <= MAX_URI_LENGTH)
        require(assetName == null || (assetName.isNotBlank() && assetName.length <= MAX_ASSET_NAME_LENGTH))
        require(sizePercent in SIZE_RANGE)
        require(opacityPercent in OPACITY_RANGE)
        require(marginPercent in MARGIN_RANGE)
        require(offsetXPercent in OFFSET_RANGE && offsetYPercent in OFFSET_RANGE)
    }

    /** いずれかの画像ソースが指定されているかを返す。 */
    val hasSource: Boolean get() = imageUri.isNotBlank() || !assetName.isNullOrBlank()

    companion object {
        const val MAX_URI_LENGTH = 2048
        const val MAX_ASSET_NAME_LENGTH = 256
        val SIZE_RANGE = 2..60
        val OPACITY_RANGE = 0..100
        val MARGIN_RANGE = 0..25
        val OFFSET_RANGE = -50..50
    }
}

/** 透かしプリセットの種別。 */
internal enum class PhotoWatermarkMode {
    Text,
    Graphic,
    Both,
}

/** 名前付き透かしプリセット（テキスト・グラフィック両対応）。 */
internal data class PhotoWatermarkPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val mode: PhotoWatermarkMode = PhotoWatermarkMode.Text,
    val textWatermark: PhotoExportWatermark? = null,
    val graphicWatermark: PhotoGraphicWatermarkSettings? = null,
) {
    init {
        require(id.isNotBlank() && id.length <= 128)
        require(name.isNotBlank() && name.length <= 80 && name.none(Char::isISOControl))
        require(textWatermark != null || graphicWatermark != null)
    }
}

/** グラフィック（画像・ロゴ）透かしを配置・不透明度・サイズ指定で書き出しコピーへ合成する（LR-HELP-SHARE-103）。 */
internal fun photoApplyGraphicWatermark(
    source: Bitmap,
    graphic: Bitmap,
    placement: PhotoWatermarkPlacement = PhotoWatermarkPlacement.BottomRight,
    opacityPercent: Int = 85,
    scalePercent: Int = 18,
    offsetXPercent: Int = 0,
    offsetYPercent: Int = 0,
    marginPercent: Int = 3,
): Bitmap {
    require(!source.isRecycled && !graphic.isRecycled && source.width > 0 && source.height > 0 && graphic.width > 0 && graphic.height > 0)
    val output = source.copy(Bitmap.Config.ARGB_8888, true)
    try {
        if (opacityPercent <= 0) return output
        val shortSide = min(output.width, output.height).toFloat()
        val targetWidth = (shortSide * scalePercent.coerceIn(2, 60) / 100f).coerceAtLeast(8f)
        val targetHeight = (targetWidth * graphic.height / graphic.width.toFloat()).coerceAtLeast(8f)
        val marginRatio = marginPercent.coerceIn(0, 25) / 100f
        val margin = if (marginPercent == 0) 0f else (shortSide * marginRatio).coerceAtLeast(4f)
        val left = (when (placement.horizontal) {
            0f -> margin
            1f -> output.width - margin - targetWidth
            else -> (output.width - targetWidth) / 2f
        } + output.width * offsetXPercent.coerceIn(-50, 50) / 100f)
            .coerceIn(0f, (output.width - targetWidth).coerceAtLeast(0f))
        val top = (when (placement.vertical) {
            0f -> margin
            1f -> output.height - margin - targetHeight
            else -> (output.height - targetHeight) / 2f
        } + output.height * offsetYPercent.coerceIn(-50, 50) / 100f)
            .coerceIn(0f, (output.height - targetHeight).coerceAtLeast(0f))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (opacityPercent.coerceIn(0, 100) * 255f / 100f).roundToInt()
        }
        val dest = android.graphics.RectF(left, top, left + targetWidth, top + targetHeight)
        Canvas(output).drawBitmap(graphic, null, dest, paint)
        return output
    } catch (error: Throwable) {
        output.recycle()
        throw error
    }
}

/** グラフィック透かし設定オブジェクトを用いて書き出しコピーへ合成する。 */
internal fun photoApplyGraphicWatermark(
    source: Bitmap,
    graphic: Bitmap,
    settings: PhotoGraphicWatermarkSettings,
): Bitmap = photoApplyGraphicWatermark(
    source = source,
    graphic = graphic,
    placement = settings.placement,
    opacityPercent = settings.opacityPercent,
    scalePercent = settings.sizePercent,
    offsetXPercent = settings.offsetXPercent,
    offsetYPercent = settings.offsetYPercent,
    marginPercent = settings.marginPercent,
)

/** 透かし設定・プリセット配列のJSONエンコード／デコードを担う純粋コーデック。 */
internal object PhotoWatermarkPresetCodec {
    fun encodeTextMap(watermark: PhotoExportWatermark): Map<String, Any?> = linkedMapOf(
        "text" to watermark.text,
        "placement" to watermark.placement.name,
        "opacityPercent" to watermark.opacityPercent,
        "colorArgb" to watermark.colorArgb,
        "sizePercent" to watermark.sizePercent,
        "bold" to watermark.bold,
        "italic" to watermark.italic,
        "rotationDegrees" to watermark.rotationDegrees.toDouble(),
        "shadow" to watermark.shadow,
        "offsetXPercent" to watermark.offsetXPercent,
        "offsetYPercent" to watermark.offsetYPercent,
        "fontFamily" to watermark.fontFamily,
    )

    fun encodeText(watermark: PhotoExportWatermark): String =
        PhotoSimpleJson.encode(encodeTextMap(watermark))

    fun decodeTextMap(json: Map<String, Any?>): PhotoExportWatermark? = runCatching {
        val text = json.jsonNullableString("text") ?: return null
        PhotoExportWatermark(
            text = text,
            placement = PhotoWatermarkPlacement.valueOf(
                json.jsonString("placement", PhotoWatermarkPlacement.BottomRight.name),
            ),
            opacityPercent = json.jsonInt("opacityPercent", 85),
            colorArgb = json.jsonInt("colorArgb", Color.WHITE),
            sizePercent = json.jsonInt("sizePercent", 6),
            bold = json.jsonBoolean("bold", false),
            italic = json.jsonBoolean("italic", false),
            rotationDegrees = json.jsonDouble("rotationDegrees", 0.0).toFloat(),
            shadow = json.jsonBoolean("shadow", true),
            offsetXPercent = json.jsonInt("offsetXPercent", 0),
            offsetYPercent = json.jsonInt("offsetYPercent", 0),
            fontFamily = json.jsonString("fontFamily", "sans-serif"),
        )
    }.getOrNull()

    fun decodeText(text: String): PhotoExportWatermark? =
        PhotoSimpleJson.parseObject(text)?.let(::decodeTextMap)

    fun encodeGraphicMap(settings: PhotoGraphicWatermarkSettings): Map<String, Any?> = linkedMapOf(
        "imageUri" to settings.imageUri,
        "assetName" to settings.assetName,
        "placement" to settings.placement.name,
        "sizePercent" to settings.sizePercent,
        "opacityPercent" to settings.opacityPercent,
        "marginPercent" to settings.marginPercent,
        "offsetXPercent" to settings.offsetXPercent,
        "offsetYPercent" to settings.offsetYPercent,
    )

    fun encodeGraphic(settings: PhotoGraphicWatermarkSettings): String =
        PhotoSimpleJson.encode(encodeGraphicMap(settings))

    fun decodeGraphicMap(json: Map<String, Any?>): PhotoGraphicWatermarkSettings? = runCatching {
        PhotoGraphicWatermarkSettings(
            imageUri = json.jsonString("imageUri", ""),
            assetName = json.jsonNullableString("assetName"),
            placement = PhotoWatermarkPlacement.valueOf(
                json.jsonString("placement", PhotoWatermarkPlacement.BottomRight.name),
            ),
            sizePercent = json.jsonInt("sizePercent", 18),
            opacityPercent = json.jsonInt("opacityPercent", 85),
            marginPercent = json.jsonInt("marginPercent", 3),
            offsetXPercent = json.jsonInt("offsetXPercent", 0),
            offsetYPercent = json.jsonInt("offsetYPercent", 0),
        )
    }.getOrNull()

    fun decodeGraphic(text: String): PhotoGraphicWatermarkSettings? =
        PhotoSimpleJson.parseObject(text)?.let(::decodeGraphicMap)

    fun encodePresets(presets: List<PhotoWatermarkPreset>): String = PhotoSimpleJson.encode(
        presets.map { preset ->
            linkedMapOf<String, Any?>(
                "id" to preset.id,
                "name" to preset.name,
                "mode" to preset.mode.name,
                "textWatermark" to preset.textWatermark?.let(::encodeTextMap),
                "graphicWatermark" to preset.graphicWatermark?.let(::encodeGraphicMap),
            )
        },
    )

    @Suppress("UNCHECKED_CAST")
    fun decodePresets(text: String): List<PhotoWatermarkPreset> {
        val array = PhotoSimpleJson.parseArray(text) ?: return emptyList()
        val result = mutableListOf<PhotoWatermarkPreset>()
        for (item in array) {
            val obj = item as? Map<String, Any?> ?: continue
            val preset = runCatching {
                val id = obj.jsonString("id").ifBlank { UUID.randomUUID().toString() }
                val name = obj.jsonString("name")
                val mode = runCatching {
                    PhotoWatermarkMode.valueOf(obj.jsonString("mode", PhotoWatermarkMode.Text.name))
                }.getOrDefault(PhotoWatermarkMode.Text)
                val textWm = obj.jsonObject("textWatermark")?.let(::decodeTextMap)
                val graphicWm = obj.jsonObject("graphicWatermark")?.let(::decodeGraphicMap)
                PhotoWatermarkPreset(
                    id = id,
                    name = name,
                    mode = mode,
                    textWatermark = textWm,
                    graphicWatermark = graphicWm,
                )
            }.getOrNull()
            if (preset != null) result += preset
        }
        return result
    }
}

/** 透かし設定・透かしプリセット群の永続化ストア（LR-HELP-SHARE-103）。 */
internal class PhotoWatermarkPresetStore(private val baseDir: File) {
    constructor(context: Context) : this(context.filesDir)

    private val file get() = File(baseDir, "photo-watermark-preset.json")
    private val graphicFile get() = File(baseDir, "photo-watermark-graphic.json")
    private val presetsFile get() = File(baseDir, "photo-watermark-presets.json")

    /** 単体のテキスト透かし設定を保存する（既存互換API）。 */
    fun save(watermark: PhotoExportWatermark) {
        writeTextAtomically(file, PhotoWatermarkPresetCodec.encodeText(watermark))
    }

    /** 単体のテキスト透かし設定を読み込む（既存互換API）。 */
    fun load(): PhotoExportWatermark? {
        if (!file.isFile) return null
        return runCatching {
            PhotoWatermarkPresetCodec.decodeText(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    /** アクティブなグラフィック透かし設定を保存する。 */
    fun saveGraphic(settings: PhotoGraphicWatermarkSettings) {
        writeTextAtomically(graphicFile, PhotoWatermarkPresetCodec.encodeGraphic(settings))
    }

    /** アクティブなグラフィック透かし設定を読み込む。 */
    fun loadGraphic(): PhotoGraphicWatermarkSettings? {
        if (!graphicFile.isFile) return null
        return runCatching {
            PhotoWatermarkPresetCodec.decodeGraphic(graphicFile.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    /** 名前付き透かしプリセットを保存・更新し、最新の全一覧を返す。 */
    fun save(preset: PhotoWatermarkPreset): List<PhotoWatermarkPreset> {
        val current = loadAll()
        val next = current.filterNot { it.id == preset.id || it.name == preset.name } + preset
        writeTextAtomically(presetsFile, PhotoWatermarkPresetCodec.encodePresets(next))
        return next
    }

    /** 保存済みの全透かしプリセットを読み込む。 */
    fun loadAll(): List<PhotoWatermarkPreset> {
        if (!presetsFile.isFile) return emptyList()
        return runCatching {
            PhotoWatermarkPresetCodec.decodePresets(presetsFile.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    /** 指定IDの透かしプリセットを削除し、最新の全一覧を返す。 */
    fun delete(id: String): List<PhotoWatermarkPreset> {
        val next = loadAll().filterNot { it.id == id }
        writeTextAtomically(presetsFile, PhotoWatermarkPresetCodec.encodePresets(next))
        return next
    }

    /** 保存済みの透かし設定・プリセットをすべて消去する。 */
    fun clear() {
        listOf(file, graphicFile, presetsFile).forEach { target ->
            if (target.exists()) target.delete()
        }
    }

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(content, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(temp.readText(Charsets.UTF_8), Charsets.UTF_8)
            temp.delete()
        }
    }
}
