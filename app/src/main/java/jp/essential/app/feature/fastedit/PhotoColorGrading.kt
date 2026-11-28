package jp.essential.app.feature.fastedit

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

internal data class PhotoGrade(val hue:Float=0f,val saturation:Float=0f,val luminance:Float=0f) {
    init { require(hue.isFinite() && hue in 0f..360f && saturation.isFinite() && saturation in 0f..1f && luminance.isFinite() && luminance in -1f..1f) }
    val isIdentity get()=saturation==0f && luminance==0f
}
internal data class PhotoColorGrading(val shadows:PhotoGrade=PhotoGrade(),val midtones:PhotoGrade=PhotoGrade(),val highlights:PhotoGrade=PhotoGrade(),val global:PhotoGrade=PhotoGrade(),val blending:Float=.5f,val balance:Float=0f) {
    init { require(blending.isFinite() && blending in 0f..1f && balance.isFinite() && balance in -1f..1f) }
    val isIdentity get()=shadows.isIdentity && midtones.isIdentity && highlights.isIdentity && global.isIdentity
    fun band(index:Int)=when(index) { 0->shadows;1->midtones;2->highlights;else->global }
    fun withBand(index:Int,value:PhotoGrade)=when(index) { 0->copy(shadows=value);1->copy(midtones=value);2->copy(highlights=value);else->copy(global=value) }
}

/** 輝度帯の重なりを事前計算し、彩度0では既存の色と透明度を完全に保つ。 */
internal class PhotoGradingPipeline(private val grading:PhotoColorGrading) {
    private fun tint(grade:PhotoGrade):FloatArray {
        val h=grade.hue.mod(360f)/60f;val x=1f-abs(h%2f-1f)
        val rgb=when(h.toInt()) { 0->floatArrayOf(1f,x,0f);1->floatArrayOf(x,1f,0f);2->floatArrayOf(0f,1f,x);3->floatArrayOf(0f,x,1f);4->floatArrayOf(x,0f,1f);else->floatArrayOf(1f,0f,x) }
        val light=.2126f*rgb[0]+.7152f*rgb[1]+.0722f*rgb[2]
        return FloatArray(3) { (rgb[it]-light)*grade.saturation*.35f }
    }
    private val colors=List(4) { tint(grading.band(it)) }
    private val table=Array(256) { index ->
        val light=(index/255f+grading.balance*.25f).coerceIn(0f,1f)
        val power=.7f+(1f-grading.blending)*3f
        val weights=floatArrayOf((1f-light).pow(power),(1f-abs(2f*light-1f)).pow(power),light.pow(power))
        val total=weights.sum().coerceAtLeast(.000001f)
        FloatArray(4) { channel ->
            var result=if(channel<3)colors[3][channel] else grading.global.luminance*.35f
            for(band in 0..2)result+=(if(channel<3)colors[band][channel] else grading.band(band).luminance*.35f)*weights[band]/total
            result
        }
    }
    fun apply(pixel:Int):Int {
        if(grading.isIdentity)return pixel
        val r=(pixel ushr 16 and 255)/255f;val g=(pixel ushr 8 and 255)/255f;val b=(pixel and 255)/255f
        val value=table[((.2126f*r+.7152f*g+.0722f*b)*255).roundToInt().coerceIn(0,255)]
        fun channel(original:Float,index:Int):Int {
            val toned=if(value[3]>=0)original+(1f-original)*value[3] else original*(1f+value[3])
            return ((toned+value[index])*255).roundToInt().coerceIn(0,255)
        }
        return (pixel and -0x1000000) or (channel(r,0) shl 16) or (channel(g,1) shl 8) or channel(b,2)
    }
}
