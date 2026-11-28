package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Color
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

internal suspend fun applyPhotoRetouch(output:Bitmap,stroke:PhotoStroke,layerOpacity:Float,layerMask:Bitmap?) {
    val settings=requireNotNull(stroke.retouch)
    require(layerOpacity.isFinite() && layerOpacity in 0f..1f)
    val range=photoRetouchRange(settings.range)
    val direction=if(settings.direction==PhotoRetouchDirection.Lighten)1f else -1f
    val linearChannels=FloatArray(256) { value ->
        val encoded=value/255f
        if(encoded<=.04045f)encoded/12.92f else ((encoded+.055f)/1.055f).pow(2.4f)
    }
    val lookupRows=if(settings.protectTones)256 else 1
    val adjustedChannels=Array(lookupRows) { row ->
        val luminance=if(settings.protectTones)row/255f else .5f
        val protection=if(settings.protectTones)min((luminance/.12f).coerceIn(0f,1f),((1f-luminance)/.12f).coerceIn(0f,1f)) else 1f
        val gain=2f.pow(settings.exposure*protection*direction)
        IntArray(256) { channel ->
            val adjusted=(linearChannels[channel]*gain).coerceIn(0f,1f)
            val encoded=if(adjusted<=.0031308f)adjusted*12.92f else 1.055f*adjusted.pow(1f/2.4f)-.055f
            (encoded*255f).roundToInt().coerceIn(0,255)
        }
    }
    val mask=photoRetouchBrushMask(output.width,output.height,stroke,settings)
    val row=IntArray(output.width)
    val maskRow=IntArray(output.width)
    val layerMaskRow=layerMask?.let { IntArray(output.width) }
    val job=currentCoroutineContext()
    try {
        for(y in 0 until output.height) {
            job.ensureActive()
            output.getPixels(row,0,output.width,0,y,output.width,1)
            mask.getPixels(maskRow,0,output.width,0,y,output.width,1)
            layerMask?.getPixels(layerMaskRow!!,0,output.width,0,y,output.width,1)
            for(x in row.indices) {
                val original=row[x]
                if(original ushr 24==0)continue
                val brush=(maskRow[x] ushr 24)/255f
                if(brush<=0f)continue
                val layer=(layerMaskRow?.let { (it[x] ushr 24)/255f } ?: 1f)*layerOpacity
                val luminance=photoMaskLuminanceValue(original)
                val rangeWeight=range.coverage(luminance)
                if(rangeWeight<=0f || layer<=0f)continue
                val lookupRow=if(settings.protectTones)(luminance*255f).roundToInt().coerceIn(0,255) else 0
                val channel=adjustedChannels[lookupRow]
                val adjusted=(original and -0x1000000) or
                    (channel[original ushr 16 and 255] shl 16) or
                    (channel[original ushr 8 and 255] shl 8) or
                    channel[original and 255]
                row[x]=blendPhotoAdjustment(original,adjusted,brush*layer*rangeWeight,stroke.blend,x,y,stroke.id.hashCode())
            }
            output.setPixels(row,0,output.width,0,y,output.width,1)
        }
    } finally { mask.recycle() }
}

private fun photoRetouchRange(range:PhotoRetouchRange)=when(range) {
    PhotoRetouchRange.Shadows -> PhotoMaskLuminance(0f,.35f,.12f)
    PhotoRetouchRange.Midtones -> PhotoMaskLuminance(.25f,.75f,.18f)
    PhotoRetouchRange.Highlights -> PhotoMaskLuminance(.65f,1f,.12f)
}

private suspend fun photoRetouchBrushMask(width:Int,height:Int,stroke:PhotoStroke,settings:PhotoRetouchSettings):Bitmap {
    val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ALPHA_8)
    val canvas=Canvas(bitmap)
    val major=(stroke.width*min(width,height)).coerceAtLeast(1f)
    val minor=(major*settings.roundness).coerceAtLeast(1f)
    val radius=minor*.5f
    val blur=(radius*(1f-settings.hardness)).coerceAtMost(max(width,height).toFloat())
    val bounds=RectF()
    val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=Color.WHITE
        style=Paint.Style.FILL
        maskFilter=if(blur>.01f)BlurMaskFilter(blur,BlurMaskFilter.Blur.NORMAL) else null
    }
    val job=currentCoroutineContext()
    var stampCount=0
    fun stamp(x:Float,y:Float) {
        val pointX=x*width
        val pointY=y*height
        val saved=canvas.save()
        canvas.rotate(settings.angle,pointX,pointY)
        bounds.set(pointX-major*.5f,pointY-minor*.5f,pointX+major*.5f,pointY+minor*.5f)
        canvas.drawOval(bounds,paint)
        canvas.restoreToCount(saved)
        stampCount++
    }
    try {
        val points=stroke.points
        if(points.size==1)stamp(points[0].x,points[0].y)
        else {
            val step=minor*.22f
            for(index in 1 until points.size) {
                if(stampCount%128==0)job.ensureActive()
                val start=points[index-1]
                val end=points[index]
                val dx=(end.x-start.x)*width
                val dy=(end.y-start.y)*height
                val distance=hypot(dx,dy)
                val count=ceil(distance/step).toInt().coerceAtLeast(1).coerceAtMost(8192)
                for(part in 0..count) {
                    if(stampCount>=65536)break
                    val amount=part.toFloat()/count
                    val x=start.x+(end.x-start.x)*amount
                    val y=start.y+(end.y-start.y)*amount
                    stamp(x,y)
                }
                if(stampCount>=65536)break
            }
        }
        return bitmap
    } catch(error:Throwable) { bitmap.recycle();throw error }
}
