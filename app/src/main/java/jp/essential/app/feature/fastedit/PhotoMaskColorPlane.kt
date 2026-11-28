package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 元画像のRGBAを一度だけ読み、透明度を二重適用せず双線形で採取する。 */
internal class PhotoMaskColorPlane private constructor(val source:Bitmap,val generation:Int,private val values:IntArray) {
    fun coverage(u:Float,v:Float,range:PhotoMaskColorRange):Float {
        if(u !in 0f..1f || v !in 0f..1f)return 0f
        val x=(u*source.width-.5f).coerceIn(0f,source.width-1f);val y=(v*source.height-.5f).coerceIn(0f,source.height-1f)
        val left=x.toInt();val top=y.toInt();val right=minOf(left+1,source.width-1);val bottom=minOf(top+1,source.height-1)
        val dx=x-left;val dy=y-top
        val a=values[top*source.width+left];val b=values[top*source.width+right]
        val c=values[bottom*source.width+left];val d=values[bottom*source.width+right]
        val wa=if(a ushr 24>0)(1-dx)*(1-dy) else 0f;val wb=if(b ushr 24>0)dx*(1-dy) else 0f
        val wc=if(c ushr 24>0)(1-dx)*dy else 0f;val wd=if(d ushr 24>0)dx*dy else 0f
        val weight=wa+wb+wc+wd
        if(weight<=0f)return 0f
        fun channel(shift:Int)=(((a ushr shift and 255)*wa+(b ushr shift and 255)*wb+(c ushr shift and 255)*wc+(d ushr shift and 255)*wd)/weight)/255f
        return range.coverage(channel(16),channel(8),channel(0))*weight
    }
    companion object {
        suspend fun create(source:Bitmap):PhotoMaskColorPlane {
            val generation=source.generationId;val values=IntArray(source.width*source.height);val job=currentCoroutineContext()
            for(y in 0 until source.height) { job.ensureActive();source.getPixels(values,y*source.width,source.width,0,y,source.width,1) }
            check(source.generationId==generation) { "色の取得中に画像が変更されました" }
            return PhotoMaskColorPlane(source,generation,values)
        }
    }
}
