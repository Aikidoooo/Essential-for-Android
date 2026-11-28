package jp.essential.app.feature.fastedit

import kotlin.math.pow
import kotlin.math.roundToInt

/** sRGBを線形光へ戻して露光量を補正し、輝度別のカーブを適用する。 */
internal class PhotoToneMapping(value: PhotoAdjustments) {
    private val active = value.hasToneChanges
    private val color = PhotoColorPipeline(value.curves, value.mixer)
    private val grading=PhotoGradingPipeline(value.grading)
    private val exposure = 2.0.pow(value.exposure.coerceIn(-3f, 3f).toDouble()).toFloat()
    private val redGain = exposure * 2.0.pow(value.temperature.coerceIn(-1f, 1f) * .35 + value.tint*.125).toFloat()
    private val blueGain = exposure * 2.0.pow(-value.temperature.coerceIn(-1f, 1f) * .35 + value.tint*.125).toFloat()
    private val greenGain = exposure * 2.0.pow(-value.tint*.25).toFloat()
    private val vibrance=value.vibrance
    private val endpoints=IntArray(256) { index ->
        val channel=index/255f
        fun smooth(start:Float,end:Float):Float {
            val t=((channel-start)/(end-start)).coerceIn(0f,1f)
            return t*t*(3f-2f*t)
        }
        ((channel+value.whites*.25f*smooth(.55f,1f)+value.blacks*.2f*(1f-smooth(0f,.45f)))*255).roundToInt().coerceIn(0,255)
    }
    private val curve = FloatArray(256) { index ->
        val light = index / 255f
        fun smooth(start: Float, end: Float): Float {
            val t = ((light - start) / (end - start)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
        val stops = value.shadows.coerceIn(-1f, 1f) * (1f - smooth(.05f, .6f)) +
            value.highlights.coerceIn(-1f, 1f) * smooth(.4f, .95f)
        2.0.pow(stops * 1.5).toFloat()
    }
    fun apply(pixel: Int): Int {
        if (!active) return pixel
        val r = linear[pixel ushr 16 and 255] * redGain
        val g = linear[pixel ushr 8 and 255] * greenGain
        val b = linear[pixel and 255] * blueGain
        val gain = curve[encode(.2126f * r + .7152f * g + .0722f * b)]
        val toned=(pixel and -0x1000000) or (endpoints[encode(r*gain)] shl 16) or (endpoints[encode(g*gain)] shl 8) or endpoints[encode(b*gain)]
        return grading.apply(color.apply(applyVibrance(toned)))
    }
    private fun applyVibrance(pixel:Int):Int {
        if(vibrance==0f)return pixel
        val r=(pixel ushr 16 and 255)/255f;val g=(pixel ushr 8 and 255)/255f;val b=(pixel and 255)/255f
        val high=maxOf(r,g,b);val low=minOf(r,g,b)
        if(high-low<.00001f)return pixel
        val light=.2126f*r+.7152f*g+.0722f*b
        val saturation=(high-low)/high
        var factor=1f+vibrance*(if(vibrance>0)1f-saturation else 1f)
        // 色相を保って拡大できる範囲に制限し、強い色のチャンネル切れを抑える。
        fun limit(channel:Float) {
            val delta=channel-light
            if(delta>0)factor=minOf(factor,(1f-light)/delta)
            else if(delta<0)factor=minOf(factor,-light/delta)
        }
        limit(r);limit(g);limit(b)
        fun finish(channel:Float)=((light+(channel-light)*factor)*255).roundToInt().coerceIn(0,255)
        return (pixel and -0x1000000) or (finish(r) shl 16) or (finish(g) shl 8) or finish(b)
    }
    companion object {
        internal fun linearChannel(index:Int)=linear[index]
        private val linear = FloatArray(256) { index ->
            val channel = index / 255.0
            (if (channel <= .04045) channel / 12.92 else ((channel + .055) / 1.055).pow(2.4)).toFloat()
        }
        private val encoded = IntArray(4097) { index ->
            val channel = index / 4096.0
            ((if (channel <= .0031308) channel * 12.92 else 1.055 * channel.pow(1.0 / 2.4) - .055) * 255).roundToInt().coerceIn(0, 255)
        }
        private fun encode(value: Float) = encoded[(value.coerceIn(0f, 1f) * 4096).roundToInt()]
    }
}
