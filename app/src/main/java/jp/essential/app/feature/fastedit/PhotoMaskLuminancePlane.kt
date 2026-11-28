package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToInt

/** 透明画素を別の値で保ち、連動・回転後もJNI呼出しを画素ごとに行わない。 */
internal class PhotoMaskLuminancePlane private constructor(val source:Bitmap,val generation:Int,private val values:ShortArray) {
    fun coverage(u:Float,v:Float,range:PhotoMaskLuminance):Float {
        if(u !in 0f..1f || v !in 0f..1f)return 0f
        val x=(u*source.width-.5f).coerceIn(0f,source.width-1f);val y=(v*source.height-.5f).coerceIn(0f,source.height-1f)
        val left=x.toInt();val top=y.toInt();val right=minOf(left+1,source.width-1);val bottom=minOf(top+1,source.height-1)
        val dx=x-left;val dy=y-top
        val a=values[top*source.width+left].toInt();val b=values[top*source.width+right].toInt()
        val c=values[bottom*source.width+left].toInt();val d=values[bottom*source.width+right].toInt()
        val wa=if(a>=0)(1-dx)*(1-dy) else 0f;val wb=if(b>=0)dx*(1-dy) else 0f
        val wc=if(c>=0)(1-dx)*dy else 0f;val wd=if(d>=0)dx*dy else 0f
        val weight=wa+wb+wc+wd;val sum=a*wa+b*wb+c*wc+d*wd
        return if(weight<=0f)0f else range.coverage(sum/weight/16383f)*weight
    }
    companion object {
        suspend fun create(source:Bitmap):PhotoMaskLuminancePlane {
            val generation=source.generationId;val values=ShortArray(source.width*source.height);val row=IntArray(source.width)
            val job=currentCoroutineContext()
            for(y in 0 until source.height) {
                job.ensureActive();source.getPixels(row,0,source.width,0,y,source.width,1)
                for(x in row.indices)values[y*source.width+x]=if(row[x] ushr 24==0)(-1).toShort() else (photoMaskLuminanceValue(row[x])*16383).roundToInt().toShort()
            }
            check(source.generationId==generation) { "輝度の取得中に画像が変更されました" }
            return PhotoMaskLuminancePlane(source,generation,values)
        }
    }
}
