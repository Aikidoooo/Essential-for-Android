package jp.essential.app.feature.fastedit

import android.graphics.*
import kotlin.math.*

/** 採取と柔らかい境界は元平面で作り、合成モードは投影先で適用する。 */
internal suspend fun drawPhotoTransformedStamp(canvas:Canvas,composite:Bitmap,stroke:PhotoStroke,base:Paint,config:Bitmap.Config) {
    val transform=requireNotNull(stroke.transform);val source=requireNotNull(stroke.cloneSource)
    val width=composite.width;val height=composite.height
    val first=stroke.points.first();val dx=(first.x-source.x)*width;val dy=(first.y-source.y)*height
    val diameter=stroke.width*minOf(width,height);val padding=diameter/2+diameter*(1-stroke.cloneHardness)*1.5+3
    val left=floor(maxOf(stroke.points.minOf { it.x.toDouble()*width }-padding,dx.toDouble(),if(stroke.healing)0.0 else Double.NEGATIVE_INFINITY)).toInt()
    val top=floor(maxOf(stroke.points.minOf { it.y.toDouble()*height }-padding,dy.toDouble(),if(stroke.healing)0.0 else Double.NEGATIVE_INFINITY)).toInt()
    val right=ceil(minOf(stroke.points.maxOf { it.x.toDouble()*width }+padding,(dx+width).toDouble(),if(stroke.healing)width.toDouble() else Double.POSITIVE_INFINITY)).toInt()
    val bottom=ceil(minOf(stroke.points.maxOf { it.y.toDouble()*height }+padding,(dy+height).toDouble(),if(stroke.healing)height.toDouble() else Double.POSITIVE_INFINITY)).toInt()
    if(right<=left || bottom<=top)return
    val raster=Bitmap.createBitmap(right-left,bottom-top,config)
    try {
        val local=Canvas(raster);local.translate(-left.toFloat(),-top.toFloat())
        val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if(stroke.healing)drawPhotoHealing(local,composite,stroke,paint) else drawPhotoClone(local,composite,stroke,paint)
        val translation=Matrix().apply { setTranslate(left.toFloat(),top.toFloat()) }
        val matrix=Matrix().apply { setConcat(transform.plane(width.toFloat()/height).pixelMatrix(width,height),translation) }
        canvas.drawBitmap(raster,matrix,Paint(base).apply { isFilterBitmap=true;alpha=255 })
    } finally { raster.recycle() }
}
