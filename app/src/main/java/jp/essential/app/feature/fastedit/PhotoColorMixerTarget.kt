package jp.essential.app.feature.fastedit

import kotlin.math.abs

internal enum class PhotoMixerParameter(val label: String) {
    Hue("色相"),
    Saturation("彩度"),
    Luminance("輝度")
}

internal enum class PhotoMixerDragAxis { Horizontal, Vertical }

/** タッチ開始点からの移動を、選択軸の補正量へ変換する。 */
internal fun photoColorMixerTargetDelta(
    offsetX: Float,
    offsetY: Float,
    axis: PhotoMixerDragAxis,
    canvasWidth: Float,
    canvasHeight: Float
): Float {
    val dimension = if (axis == PhotoMixerDragAxis.Horizontal) canvasWidth else canvasHeight
    if (!offsetX.isFinite() || !offsetY.isFinite() || !dimension.isFinite() || dimension <= 0f) return 0f
    val distance = if (axis == PhotoMixerDragAxis.Horizontal) offsetX else -offsetY
    return (distance / dimension * 2f).coerceIn(-2f, 2f)
}

/** 色相に応じたミキサー各帯域の補間ウェイトを返す。 */
internal fun photoColorMixerWeights(hue: Float): FloatArray {
    require(hue.isFinite())
    val centers = floatArrayOf(0f, 30f, 60f, 120f, 180f, 240f, 270f, 330f)
    val normalizedHue = (hue % 360f + 360f) % 360f
    return FloatArray(centers.size) { index ->
        val signed = (normalizedHue - centers[index] + 540f) % 360f - 180f
        val previous = centers[(index + centers.size - 1) % centers.size]
        val next = centers[(index + 1) % centers.size]
        val span = if (signed < 0f) {
            (centers[index] - previous + 360f) % 360f
        } else {
            (next - centers[index] + 360f) % 360f
        }
        (1f - abs(signed) / span).coerceAtLeast(0f)
    }
}

/** 画像上で指定した色相の補正量が、選択位置で連続するよう隣接帯域へ配分する。 */
internal fun PhotoColorMixer.adjustAtHue(hue: Float, parameter: PhotoMixerParameter, delta: Float): PhotoColorMixer {
    if (!delta.isFinite() || delta == 0f) return this
    val weights = photoColorMixerWeights(hue)
    val totalWeight = weights.sum()
    if (totalWeight <= 0f) return this

    fun PhotoColorBand.value() = when (parameter) {
        PhotoMixerParameter.Hue -> this.hue
        PhotoMixerParameter.Saturation -> this.saturation
        PhotoMixerParameter.Luminance -> luminance
    }
    fun PhotoColorBand.withValue(value: Float) = when (parameter) {
        PhotoMixerParameter.Hue -> copy(hue = value)
        PhotoMixerParameter.Saturation -> copy(saturation = value)
        PhotoMixerParameter.Luminance -> copy(luminance = value)
    }
    fun effective(scale: Float, direction: Float): Float {
        var weightedValue = 0f
        for (index in bands.indices) {
            val weight = weights[index]
            val value = (bands[index].value() + direction * scale * weight).coerceIn(-1f, 1f)
            weightedValue += weight * value
        }
        return weightedValue / totalWeight
    }

    val startingValue = effective(0f, 1f)
    val targetValue = (startingValue + delta).coerceIn(-1f, 1f)
    if (abs(targetValue - startingValue) < .0001f) return this
    val direction = if (targetValue > startingValue) 1f else -1f
    var low = 0f
    val smallestActiveWeight = weights.filter { it > .0001f }.minOrNull() ?: return this
    var high = 2f / smallestActiveWeight
    repeat(24) {
        val middle = (low + high) * .5f
        val value = effective(middle, direction)
        if ((direction > 0f && value < targetValue) || (direction < 0f && value > targetValue)) low = middle else high = middle
    }
    val scale = (low + high) * .5f
    return copy(bands = bands.mapIndexed { index, band ->
        val weight = weights[index]
        if (weight <= .0001f) band else band.withValue((band.value() + direction * scale * weight).coerceIn(-1f, 1f))
    })
}
