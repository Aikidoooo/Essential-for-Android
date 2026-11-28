package jp.essential.app.feature.fastedit

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 事前計算したカーブと連続的な色域ウェイトを使い、追加の画素配列を作らず補正する。 */
internal class PhotoColorPipeline(private val curves: PhotoCurves, private val mixer: PhotoColorMixer) {
    private fun table(curve: PhotoCurve) = IntArray(256) { input ->
        (curve.sample(input / 255f) * 255).roundToInt().coerceIn(0, 255)
    }
    private val shared = table(curves.rgb)
    private val red = table(curves.red)
    private val green = table(curves.green)
    private val blue = table(curves.blue)
    private val parametric = IntArray(256) { input ->
        (curves.parametric.sample(input / 255f) * 255).roundToInt().coerceIn(0, 255)
    }
    private val hasMixer = !mixer.isIdentity
    private val centers = floatArrayOf(0f, 30f, 60f, 120f, 180f, 240f, 270f, 330f)
    fun apply(pixel: Int): Int {
        val alpha = pixel and -0x1000000
        var r = parametric[red[shared[pixel ushr 16 and 255]]] / 255f
        var g = parametric[green[shared[pixel ushr 8 and 255]]] / 255f
        var b = parametric[blue[shared[pixel and 255]]] / 255f
        if (hasMixer) {
            val high = max(r, max(g, b)); val low = min(r, min(g, b)); val delta = high - low
            // 無彩色は色域に属させず、白やグレーへの色かぶりを防ぐ。
            if (delta > .00001f) {
                val hue = ((when (high) { r -> (g - b) / delta; g -> (b - r) / delta + 2f; else -> (r - g) / delta + 4f } * 60f) + 360f) % 360f
                var hueShift = 0f; var saturation = 0f; var luminance = 0f; var total = 0f
                for (index in centers.indices) {
                    val signed = (hue - centers[index] + 540f) % 360f - 180f
                    val previous = centers[(index + 7) % 8]; val next = centers[(index + 1) % 8]
                    val span = if (signed < 0f) (centers[index] - previous + 360f) % 360f else (next - centers[index] + 360f) % 360f
                    val weight = (1f - abs(signed) / span).coerceAtLeast(0f)
                    val band = mixer.bands[index]
                    hueShift += band.hue * weight; saturation += band.saturation * weight
                    luminance += band.luminance * weight; total += weight
                }
                val divisor = total.coerceAtLeast(1f)
                val h = (hue + hueShift / divisor * 30f + 360f) % 360f
                val s = (delta / high * (1f + saturation / divisor)).coerceIn(0f, 1f)
                val chroma = high * s; val x = chroma * (1f - abs((h / 60f) % 2f - 1f)); val m = high - chroma
                when (h.toInt() / 60) {
                    0 -> { r=chroma;g=x;b=0f }; 1 -> { r=x;g=chroma;b=0f }
                    2 -> { r=0f;g=chroma;b=x }; 3 -> { r=0f;g=x;b=chroma }
                    4 -> { r=x;g=0f;b=chroma }; else -> { r=chroma;g=0f;b=x }
                }
                val light = luminance / divisor * .5f
                fun finish(value: Float): Float { val channel = value + m; return if (light >= 0) channel + (1f - channel) * light else channel * (1f + light) }
                r=finish(r);g=finish(g);b=finish(b)
            }
        }
        fun byte(value: Float) = (value * 255).roundToInt().coerceIn(0, 255)
        return alpha or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    }
}
