package jp.essential.app.feature.fastedit

import kotlin.math.abs
import kotlin.math.roundToInt

/** UIの色相を無彩色でも保持し、8bitの色と透明度へ変換する。 */
internal data class PhotoColorValue(val hue:Float,val saturation:Float,val value:Float,val alpha:Float=1f) {
    init { require(hue.isFinite() && hue in 0f..360f && listOf(saturation,value,alpha).all { it.isFinite() && it in 0f..1f }) }
    fun argb():Int {
        val h=(hue%360f)/60f;val chroma=value*saturation
        val x=chroma*(1f-abs(h%2f-1f));val m=value-chroma
        val (r,g,b)=when(h.toInt()) {
            0 -> Triple(chroma,x,0f);1 -> Triple(x,chroma,0f);2 -> Triple(0f,chroma,x)
            3 -> Triple(0f,x,chroma);4 -> Triple(x,0f,chroma);else -> Triple(chroma,0f,x)
        }
        fun byte(v:Float)=(v*255).roundToInt().coerceIn(0,255)
        return (byte(alpha) shl 24) or (byte(r+m) shl 16) or (byte(g+m) shl 8) or byte(b+m)
    }
    companion object {
        fun fromArgb(argb:Int):PhotoColorValue {
            val r=(argb ushr 16 and 255)/255f;val g=(argb ushr 8 and 255)/255f;val b=(argb and 255)/255f
            val high=maxOf(r,g,b);val low=minOf(r,g,b);val delta=high-low
            val h=if(delta==0f)0f else ((when(high) { r -> (g-b)/delta;g -> (b-r)/delta+2f;else -> (r-g)/delta+4f })*60f+360f)%360f
            return PhotoColorValue(h,if(high==0f)0f else delta/high,high,(argb ushr 24)/255f)
        }
    }
}

internal fun photoParseColorHex(text:String):Int? {
    val hex=text.trim().removePrefix("#")
    if(hex.length!=6 && hex.length!=8)return null
    if(hex.any { it.digitToIntOrNull(16)==null })return null
    val value=hex.toLongOrNull(16) ?: return null
    return (if(hex.length==6)value or 0xFF000000L else value).toInt()
}
internal fun photoColorHex(color:Int)=java.lang.String.format(java.util.Locale.ROOT,"#%08X",color)
internal fun photoPixelIndex(coordinate:Float,size:Int):Int {
    require(coordinate.isFinite() && size>0)
    return (coordinate.coerceIn(0f,1f)*size).toInt().coerceIn(0,size-1)
}
