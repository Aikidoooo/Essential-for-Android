package jp.essential.app.feature.fastedit

import android.graphics.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.floor
import kotlin.math.roundToInt

/** 基準枠と姿勢の幾何データを描画レイヤーと共有する。 */
internal typealias PhotoGroupTransform = PhotoStrokeTransform

/** 親座標の表示をグループ座標へ採取する。呼出側が返された画像を解放する。 */
internal fun pullPhotoGroupBitmap(bitmap:Bitmap,plane:PhotoPlane):Bitmap {
    val result=Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)
    try {
        Canvas(result).drawBitmap(bitmap,plane.inverse().pixelMatrix(bitmap.width,bitmap.height),Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return result
    } catch(error:Throwable) { result.recycle();throw error }
}

internal fun projectPhotoGroupBitmap(bitmap:Bitmap,plane:PhotoPlane):Bitmap {
    val result=Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)
    try {
        Canvas(result).drawBitmap(bitmap,plane.pixelMatrix(bitmap.width,bitmap.height),Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return result
    } catch(error:Throwable) { result.recycle();throw error }
}

/** 通過合成は乗算済み色・alphaの差分を投影し、未編集部分の背景を厳密に保持する。 */
internal suspend fun mixProjectedPhotoGroup(output:Bitmap,before:Bitmap,after:Bitmap,plane:PhotoPlane,opacity:Float,mask:Bitmap?) {
    val width=output.width;val height=output.height
    require(before.width==width && after.width==width && before.height==height && after.height==height)
    val original=IntArray(width*height);val edited=IntArray(original.size)
    before.getPixels(original,0,width,0,0,width,height);after.getPixels(edited,0,width,0,0,width,height)
    val inverse=plane.inverse();val row=IntArray(width);val maskRow=mask?.let { IntArray(width) };val difference=FloatArray(4)
    val job=currentCoroutineContext()
    for(y in 0 until height) {
        job.ensureActive();output.getPixels(row,0,width,0,y,width,1)
        if(maskRow!=null)mask.getPixels(maskRow,0,width,0,y,width,1)
        for(x in 0 until width) {
            val weight=opacity*(maskRow?.let { (it[x] ushr 24)/255f } ?: 1f)
            if(weight==0f)continue
            val u=inverse.x((x+.5f)/width,(y+.5f)/height);val v=inverse.y((x+.5f)/width,(y+.5f)/height)
            if(u !in 0f..1f || v !in 0f..1f)continue
            val px=u*width-.5f;val py=v*height-.5f;val left=floor(px).toInt();val top=floor(py).toInt();val dx=px-left;val dy=py-top
            difference.fill(0f)
            for(oy in 0..1)for(ox in 0..1) {
                val sx=left+ox;val sy=top+oy
                if(sx !in 0 until width || sy !in 0 until height)continue
                val amount=(if(ox==0)1-dx else dx)*(if(oy==0)1-dy else dy)
                val a=original[sy*width+sx];val b=edited[sy*width+sx]
                val aa=(a ushr 24).toFloat();val ba=(b ushr 24).toFloat()
                difference[0]+=(ba-aa)*amount
                for(channel in 1..3) {
                    val shift=(3-channel)*8
                    difference[channel]+=(((b ushr shift and 255)*ba-(a ushr shift and 255)*aa)/255f)*amount
                }
            }
            if(difference.all { it==0f })continue
            val base=row[x];val alpha=(base ushr 24).toFloat();val nextAlpha=(alpha+difference[0]*weight).coerceIn(0f,255f)
            if(nextAlpha<.5f) { row[x]=0;continue }
            var pixel=nextAlpha.roundToInt() shl 24
            for(channel in 1..3) {
                val shift=(3-channel)*8
                val value=((base ushr shift and 255)*alpha/255f+difference[channel]*weight).coerceIn(0f,nextAlpha)
                pixel=pixel or ((value/nextAlpha*255).roundToInt().coerceIn(0,255) shl shift)
            }
            row[x]=pixel
        }
        output.setPixels(row,0,width,0,y,width,1)
    }
}
