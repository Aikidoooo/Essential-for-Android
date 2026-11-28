package jp.essential.app.feature.fastedit

import java.util.Locale
import kotlin.math.PI

/**
 * 参照版の`ScaleMode`と同じ2値。`Fit`は全体を収めて余白を黒で埋め、`Fill`は画面を覆うように拡大して中央を切り抜く。
 */
internal enum class FilmScaleMode { Fit, Fill }

internal data class FilmScaleFrame(val width: Float, val height: Float)

/** 2Dクロップの拡張変換パラメータ（パン・ズーム・水平傾き補正）の正規化済み表現。 */
internal data class FilmCropTransform2d(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val straightenRadians: Float,
    val panX: Float,
    val panY: Float,
    val zoom: Float,
) {
    /** 傾き・パン・ズームのいずれも初期値のままかどうか。 */
    val isIdentityGeometry: Boolean
        get() = straightenRadians == 0f && panX == 0f && panY == 0f && zoom == 1f
}

/** 回転・反転後の映像を基準とする正規化クロップ枠および2Dパン・ズーム・傾き補正。 */
internal data class FilmManualCrop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
    val straightenDeg: Float = 0f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val zoom: Float = 1f,
) {
    init {
        require(left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f)
        // 端に移動した際の浮動小数点の丸めを許容する。
        require(right - left >= .05f - 1e-6f && bottom - top >= .05f - 1e-6f)
        require(straightenDeg.isFinite() && straightenDeg in -45f..45f)
        require(panX.isFinite() && panX in -1f..1f)
        require(panY.isFinite() && panY in -1f..1f)
        require(zoom.isFinite() && zoom in 1f..4f)
    }

    /** パン・ズームを適用した実効クロップ矩形と傾き角を正規化して返す。 */
    fun normalized(): FilmCropTransform2d {
        val (effectiveLeft, effectiveRight) = zoomedEdges(left, right, panX)
        val (effectiveTop, effectiveBottom) = zoomedEdges(top, bottom, panY)
        val radians = (straightenDeg * (PI / 180.0)).toFloat()
        return FilmCropTransform2d(
            left = effectiveLeft,
            top = effectiveTop,
            right = effectiveRight,
            bottom = effectiveBottom,
            straightenRadians = if (straightenDeg == 0f) 0f else radians,
            panX = panX,
            panY = panY,
            zoom = zoom,
        )
    }

    private fun zoomedEdges(start: Float, end: Float, pan: Float): Pair<Float, Float> {
        val length = end - start
        // 最小幅付近の旧・新保存値をそのまま受け入れ、ズーム枠を元の枠内に保つ。
        val zoomedLength = (length / zoom).coerceAtLeast(0.05f)
        val available = length - zoomedLength
        if (available <= 0f) return start to end
        val zoomedStart = start + available * ((pan + 1f) * 0.5f)
        return zoomedStart to (zoomedStart + zoomedLength).coerceAtMost(end)
    }
}

/** クロップ枠・ズーム・パン・水平傾き補正をFFmpegフィルタ文字列へ変換する。 */
internal fun filmManualCropFilter(crop: FilmManualCrop): String? {
    if (crop == FilmManualCrop()) return null
    val hasBaseCrop = crop.left != 0f || crop.top != 0f || crop.right != 1f || crop.bottom != 1f
    val hasPanZoom = crop.zoom != 1f || crop.panX != 0f || crop.panY != 0f
    val hasStraighten = crop.straightenDeg != 0f
    val normalized = crop.normalized()
    val parts = mutableListOf<String>()
    if (hasBaseCrop || hasPanZoom) {
        val width = cropRatio(normalized.right - normalized.left)
        val height = cropRatio(normalized.bottom - normalized.top)
        val left = cropRatio(normalized.left)
        val top = cropRatio(normalized.top)
        parts += "crop=w='max(2,2*trunc(iw*$width/2))':h='max(2,2*trunc(ih*$height/2))':" +
            "x='min(iw-ow,2*trunc(iw*$left/2))':y='min(ih-oh,2*trunc(ih*$top/2))'"
    }
    if (hasStraighten) {
        val angle = cropRatio(normalized.straightenRadians)
        parts += "rotate=$angle:ow=iw:oh=ih:fillcolor=black"
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(",")
}

/** 浮動小数点の誤差を式へ持ち込まず、末尾の0を落とした小数で書く。 */
private fun cropRatio(value: Float): String =
    String.format(Locale.ROOT, "%.6f", value).trimEnd('0').trimEnd('.')

private fun evenCropPixels(size: Int, ratio: Float) = 2 * (size * cropRatio(ratio).toDouble() / 2).toInt()

/** クロップと偶数幅・高さへの正規化を終えた映像の短辺。 */
internal fun filmEffectShortSide(width: Int, height: Int, rotation: Int, crop: FilmManualCrop): Int {
    if (width < 2 || height < 2) return 720
    val turned = rotation.mod(2) != 0
    val rotatedWidth = if (turned) height else width
    val rotatedHeight = if (turned) width else height
    val normalized = crop.normalized()
    return minOf(
        evenCropPixels(rotatedWidth, normalized.right - normalized.left),
        evenCropPixels(rotatedHeight, normalized.bottom - normalized.top),
    ).coerceAtLeast(2)
}

/** 書き出しで切り捨てる偶数画素の枠を、プレビュー用の正規化座標へ戻す。 */
internal fun FilmManualCrop.previewEdges(width: Int, height: Int): List<Float> {
    val normalized = normalized()
    if (this == FilmManualCrop() || width < 2 || height < 2) {
        return listOf(normalized.left, normalized.top, normalized.right, normalized.bottom)
    }
    val cropWidth = evenCropPixels(width, normalized.right - normalized.left).coerceAtLeast(2)
    val cropHeight = evenCropPixels(height, normalized.bottom - normalized.top).coerceAtLeast(2)
    val x = evenCropPixels(width, normalized.left).coerceAtMost(width - cropWidth)
    val y = evenCropPixels(height, normalized.top).coerceAtMost(height - cropHeight)
    return listOf(
        x.toFloat() / width,
        y.toFloat() / height,
        (x + cropWidth).toFloat() / width,
        (y + cropHeight).toFloat() / height,
    )
}

/** プロジェクトのキャンバスへ合わせる書き出しフィルタ。 */
internal fun filmScaleFilter(width: Int, height: Int, mode: FilmScaleMode): String {
    require(width > 0 && height > 0)
    return when (mode) {
        FilmScaleMode.Fit -> "scale=$width:$height:force_original_aspect_ratio=decrease,pad=$width:$height:(ow-iw)/2:(oh-ih)/2"
        FilmScaleMode.Fill -> "scale=$width:$height:force_original_aspect_ratio=increase,crop=$width:$height"
    }
}

/** プレビュー内で映像が占める寸法。親のキャンバスが切り抜くため、`Fill`はキャンバスより大きくなる。 */
internal fun filmScalePreviewFrame(displayWidth: Float, displayHeight: Float, mediaAspect: Float, mode: FilmScaleMode): FilmScaleFrame {
    require(displayWidth > 0f && displayHeight > 0f && mediaAspect.isFinite() && mediaAspect > 0f)
    val containedWidth = minOf(displayWidth, displayHeight * mediaAspect)
    val width = if (mode == FilmScaleMode.Fill) maxOf(displayWidth, displayHeight * mediaAspect) else containedWidth
    return FilmScaleFrame(width, width / mediaAspect)
}
