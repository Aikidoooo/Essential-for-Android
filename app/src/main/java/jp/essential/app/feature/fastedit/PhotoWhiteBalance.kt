package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.*

internal data class PhotoWhiteBalance(val temperature:Float,val tint:Float) {
    fun applyTo(value:PhotoAdjustments)=value.copy(temperature=temperature,tint=tint)
}
internal fun resetPhotoWhiteBalance(value:PhotoAdjustments)=value.copy(temperature=0f,tint=0f)
internal fun addPhotoWhiteBalance(value:PhotoAdjustments,delta:PhotoWhiteBalance)=value.copy(
    temperature=(value.temperature+delta.temperature).coerceIn(-1f,1f),
    tint=(value.tint+delta.tint).coerceIn(-1f,1f)
)
internal typealias PhotoWhiteBalanceProvider=suspend (Bitmap,PhotoDocument,PhotoTarget,Bitmap?)->PhotoWhiteBalance?

/** 線形RGBの平均を中立へ近づける独立推定。既存補正の相対ゲイン範囲に制限し、露光等は変更しない。 */
internal fun estimatePhotoWhiteBalance(red:Double,green:Double,blue:Double):PhotoWhiteBalance? {
    if(!listOf(red,green,blue).all { it.isFinite() && it>1e-8 })return null
    val temperature=(ln(blue/red)/ln(2.0)/.7).coerceIn(-1.0,1.0)
    val tint=(ln(green/sqrt(red*blue))/ln(2.0)/.375).coerceIn(-1.0,1.0)
    return PhotoWhiteBalance(temperature.toFloat(),tint.toFloat())
}

/** 表示中の合成画像から指定点周辺を採取し、現在の色温度・色かぶりに加える差分を求める。 */
internal fun samplePhotoWhiteBalance(bitmap:Bitmap,point:PhotoPoint,radius:Int=2):PhotoWhiteBalance? {
    if(bitmap.isRecycled || bitmap.width<=0 || bitmap.height<=0 || radius<0)return null
    val centerX=photoPixelIndex(point.x,bitmap.width)
    val centerY=photoPixelIndex(point.y,bitmap.height)
    val left=(centerX-radius).coerceAtLeast(0);val right=(centerX+radius).coerceAtMost(bitmap.width-1)
    val top=(centerY-radius).coerceAtLeast(0);val bottom=(centerY+radius).coerceAtMost(bitmap.height-1)
    var red=0.0;var green=0.0;var blue=0.0;var total=0.0
    val row=IntArray(right-left+1)
    for(y in top..bottom) {
        bitmap.getPixels(row,0,row.size,left,y,row.size,1)
        for(pixel in row) {
            var weight=(pixel ushr 24)/255.0
            if(weight<=0.0)continue
            val r=PhotoToneMapping.linearChannel(pixel ushr 16 and 255).toDouble()
            val g=PhotoToneMapping.linearChannel(pixel ushr 8 and 255).toDouble()
            val b=PhotoToneMapping.linearChannel(pixel and 255).toDouble()
            if(r+g+b<.015 || maxOf(r,g,b)>.98)continue
            red+=r*weight;green+=g*weight;blue+=b*weight;total+=weight
        }
    }
    return if(total<=0.0)null else estimatePhotoWhiteBalance(red/total,green/total,blue/total)
}

/** 元画像の可視cropと対象領域から最大約65536点を採取し、透明・暗部・飽和画素を推定から外す。 */
internal suspend fun automaticPhotoWhiteBalance(source:Bitmap,document:PhotoDocument,target:PhotoTarget,aiMask:Bitmap?):PhotoWhiteBalance?=withContext(Dispatchers.Default) {
    val cache=PhotoLayerMaskCache()
    try {
        val shape=if(target!=PhotoTarget.All)document.selectionMask?.let { cache.bitmap(it,source.width,source.height,source=source) } else null
        val region=document.selection.takeIf { shape==null && target!=PhotoTarget.All }
        val mask=shape ?: aiMask.takeIf { target!=PhotoTarget.All && region==null }
        require(target==PhotoTarget.All || region!=null || mask!=null) { "先に領域を選択してください" }
        val left=ceil(document.crop.left*source.width-.5).toInt().coerceIn(0,source.width)
        val right=ceil(document.crop.right*source.width-.5).toInt().coerceIn(0,source.width)
        val top=ceil(document.crop.top*source.height-.5).toInt().coerceIn(0,source.height)
        val bottom=ceil(document.crop.bottom*source.height-.5).toInt().coerceIn(0,source.height)
        if(right<=left || bottom<=top)return@withContext null
        val step=ceil(sqrt((right-left).toDouble()*(bottom-top)/65536)).toInt().coerceAtLeast(1)
        val stepX=step.coerceAtMost(right-left);val stepY=step.coerceAtMost(bottom-top)
        var red=0.0;var green=0.0;var blue=0.0;var total=0.0
        val row=IntArray(source.width)
        for(y in top+stepY/2 until bottom step stepY) {
            currentCoroutineContext().ensureActive()
            val v=(y+.5f)/source.height
            if(v<document.crop.top || v>=document.crop.bottom)continue
            source.getPixels(row,0,source.width,0,y,source.width,1)
            for(x in left+stepX/2 until right step stepX) {
                val u=(x+.5f)/source.width
                if(u<document.crop.left || u>=document.crop.right)continue
                val pixel=row[x]
                var weight=(pixel ushr 24)/255.0
                if(weight==0.0)continue
                if(target!=PhotoTarget.All) {
                    val coverage=if(region!=null) {
                        if(u>=region.left && u<region.right && v>=region.top && v<region.bottom)1.0 else 0.0
                    } else {
                        val area=requireNotNull(mask)
                        (area.getPixel((u*area.width).toInt().coerceIn(0,area.width-1),(v*area.height).toInt().coerceIn(0,area.height-1)) ushr 24)/255.0
                    }
                    weight*=if(target==PhotoTarget.Subject)coverage else 1.0-coverage
                }
                if(weight<=0.0)continue
                val r=PhotoToneMapping.linearChannel(pixel ushr 16 and 255).toDouble()
                val g=PhotoToneMapping.linearChannel(pixel ushr 8 and 255).toDouble()
                val b=PhotoToneMapping.linearChannel(pixel and 255).toDouble()
                if(r+g+b<.015 || maxOf(r,g,b)>.98)continue
                red+=r*weight;green+=g*weight;blue+=b*weight;total+=weight
            }
        }
        if(total==0.0)null else estimatePhotoWhiteBalance(red/total,green/total,blue/total)
    } finally { cache.clear() }
}
