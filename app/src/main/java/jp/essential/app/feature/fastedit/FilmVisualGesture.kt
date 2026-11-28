package jp.essential.app.feature.fastedit

import kotlin.math.roundToLong
import kotlin.math.floor

internal fun filmVisualOffset(
    originalOffsetMillis: Long,
    layerDurationMillis: Long,
    projectDurationMillis: Long,
    pixelsPerMillis: Float,
    frameRate: Int,
    pixels: Float
): Long {
    require(originalOffsetMillis >= 0L && layerDurationMillis > 0L && projectDurationMillis > 0L)
    require(pixelsPerMillis.isFinite() && pixelsPerMillis > 0f && frameRate > 0 && pixels.isFinite())
    val frameMillis = 1000.0 / frameRate
    val maximum = (projectDurationMillis - layerDurationMillis).coerceAtLeast(0L)
    val maximumFrame = floor(maximum / frameMillis).toLong().coerceAtLeast(0L)
    val moved = originalOffsetMillis.toDouble() + pixels.toDouble() / pixelsPerMillis
    val frame = floor(moved / frameMillis + .5).toLong().coerceIn(0L, maximumFrame)
    return (frame * frameMillis).roundToLong()
}

/** 操作開始時の縮尺とレイヤーを固定し、指の移動をフレーム位置へ連続して対応させる。 */
internal class FilmVisualGesture(
    private val original: FilmVisualLayer,
    private val pixelsPerMillis: Float,
    private val projectDurationMillis: Long,
    private val frameRate: Int
) {
    init {
        require(pixelsPerMillis.isFinite() && pixelsPerMillis > 0f)
        require(projectDurationMillis > 0L && frameRate > 0)
    }

    fun value(pixels: Float): FilmVisualLayer {
        return original.copy(offsetMillis=filmVisualOffset(original.offsetMillis,original.durationMillis,projectDurationMillis,pixelsPerMillis,frameRate,pixels))
    }
}

/** タイムライン上の直接操作を保持し、スクロール中も指先と開始位置を同期する。 */
internal data class FilmVisualDrag(
    val layer: FilmVisualLayer,
    val scale: Float,
    val total: Long,
    val frameRate: Int,
    val initialScroll: Int,
    val pointerStart: Float,
    val delta: Float = 0f,
    val gesture:FilmVisualGesture=FilmVisualGesture(layer,scale,total,frameRate)
) {
    init { require(scale.isFinite() && scale > 0f && total > 0L && frameRate > 0) }
    fun displacement(scroll: Int) = delta + scroll - initialScroll
    fun pointerInViewport() = pointerStart + delta
    fun value(scroll: Int) = gesture.value(displacement(scroll))
}
