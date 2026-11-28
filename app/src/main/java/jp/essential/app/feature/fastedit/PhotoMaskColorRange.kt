package jp.essential.app.feature.fastedit

import kotlin.math.sqrt

/** 最大8つの採取色とのRGB距離で選別し、境界を滑らかにつなぐ。 */
internal data class PhotoMaskColorRange(val samples:List<Int> = listOf(0xff000000.toInt()),val tolerance:Float=.1f,val smoothness:Float=.05f) {
    init { require(samples.size in 1..8 && samples.all { it ushr 24==255 });require(tolerance.isFinite() && tolerance in 0f..1f && smoothness.isFinite() && smoothness in 0f.. .5f) }
    private val red=FloatArray(samples.size) { (samples[it] ushr 16 and 255)/255f }
    private val green=FloatArray(samples.size) { (samples[it] ushr 8 and 255)/255f }
    private val blue=FloatArray(samples.size) { (samples[it] and 255)/255f }
    fun coverage(r:Float,g:Float,b:Float):Float {
        var nearest=Float.POSITIVE_INFINITY
        for(index in red.indices) {
            val dr=r-red[index];val dg=g-green[index];val db=b-blue[index]
            nearest=minOf(nearest,dr*dr+dg*dg+db*db)
        }
        val distance=sqrt(nearest/3)
        if(distance<=tolerance+.000001f)return 1f
        if(smoothness==0f)return 0f
        val t=((distance-tolerance)/smoothness).coerceIn(0f,1f)
        return 1-t*t*(3-2*t)
    }
    fun coverage(color:Int)=coverage((color ushr 16 and 255)/255f,(color ushr 8 and 255)/255f,(color and 255)/255f)
}
