package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint

/** 写真とマスク表示へ同じ切り抜き・角度補正・反転・回転を適用する。 */
internal fun transformPhotoBitmap(output:Bitmap,document:PhotoDocument):Bitmap {
    val crop=document.crop
    val left=(crop.left*output.width).toInt().coerceIn(0,output.width-1)
    val top=(crop.top*output.height).toInt().coerceIn(0,output.height-1)
    val width=((crop.right-crop.left)*output.width).toInt().coerceIn(1,output.width-left)
    val height=((crop.bottom-crop.top)*output.height).toInt().coerceIn(1,output.height-top)
    val transform=Matrix().apply {
        postScale(if(document.mirror)-1f else 1f,if(document.flip)-1f else 1f)
        postRotate(document.rotation*90f)
    }
    if(document.straighten==0f) {
        var transformed=Bitmap.createBitmap(output,left,top,width,height,transform,true)
        if(transformed!==output)output.recycle()
        effectivePhotoGuidedWarp(document,transformed.width.toFloat()/transformed.height)?.let { warp ->
            val corrected=applyPhotoGuidedWarp(transformed,warp)
            if(corrected!==transformed)transformed.recycle()
            transformed=corrected
        }
        return transformed
    }
    var cropped=Bitmap.createBitmap(output,left,top,width,height)
    if(cropped!==output)output.recycle()
    if(document.straighten!=0f) {
        val geometry=PhotoStraightenGeometry(width.toFloat()/height,document.straighten)
        val corrected=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        val matrix=Matrix().apply {
            postTranslate(-width/2f,-height/2f)
            postRotate(document.straighten)
            postScale(geometry.scale,geometry.scale)
            postTranslate(width/2f,height/2f)
        }
        Canvas(corrected).drawBitmap(cropped,matrix,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        cropped.recycle();cropped=corrected
    }
    var transformed=Bitmap.createBitmap(cropped,0,0,cropped.width,cropped.height,transform,true)
    if(transformed!==cropped)cropped.recycle()
    effectivePhotoGuidedWarp(document,transformed.width.toFloat()/transformed.height)?.let { warp ->
        val corrected=applyPhotoGuidedWarp(transformed,warp)
        if(corrected!==transformed)transformed.recycle()
        transformed=corrected
    }
    return transformed
}

/** 合成後の写真全体へガイドから求めた射影を適用する。 */
internal fun applyPhotoGuidedWarp(source:Bitmap,warp:PhotoWarp):Bitmap {
    if(warp.corners==PhotoWarp.UnitCorners)return source
    val output=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
    val from=floatArrayOf(0f,0f,source.width.toFloat(),0f,source.width.toFloat(),source.height.toFloat(),0f,source.height.toFloat())
    val to=FloatArray(8)
    warp.corners.forEachIndexed { index,point ->
        to[index*2]=point.x*source.width
        to[index*2+1]=point.y*source.height
    }
    val matrix=Matrix()
    check(matrix.setPolyToPoly(from,0,to,0,4))
    Canvas(output).drawBitmap(source,matrix,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    return output
}
