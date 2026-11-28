package jp.essential.app.feature.fastedit

import android.graphics.*
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 柔らかい筆は元平面でぼかしてから射影し、場所によって変わる筆幅と境界を保つ。 */
internal fun drawPhotoProjectiveSoftBrush(canvas:Canvas,stroke:PhotoMaskBrushStroke,width:Int,height:Int,plane:PhotoPlane) {
    val diameter=stroke.width*minOf(width,height)
    val blur=(diameter*(1f-stroke.hardness)*.5f).coerceAtMost(maxOf(width,height).toFloat())
    val padding=diameter*.5+blur*3+3
    val left=floor(stroke.points.minOf { it.x.toDouble()*width }-padding)
    val top=floor(stroke.points.minOf { it.y.toDouble()*height }-padding)
    val right=ceil(stroke.points.maxOf { it.x.toDouble()*width }+padding)
    val bottom=ceil(stroke.points.maxOf { it.y.toDouble()*height }+padding)
    val spanX=(right-left).coerceAtLeast(1.0);val spanY=(bottom-top).coerceAtLeast(1.0)
    // 長い筆跡や画面外の大きな座標でも、一時アルファ面の寸法と容量に上限を置く。
    val scale=minOf(2.0,sqrt(4_194_304.0/(spanX*spanY)),4096.0/maxOf(spanX,spanY))
    val rasterWidth=ceil(spanX*scale).toInt().coerceIn(1,4096)
    val rasterHeight=ceil(spanY*scale).toInt().coerceIn(1,4096)
    val raster=Bitmap.createBitmap(rasterWidth,rasterHeight,Bitmap.Config.ALPHA_8)
    try {
        val local=Canvas(raster)
        fun pointX(point:PhotoPoint)=((point.x.toDouble()*width-left)*scale).toFloat()
        fun pointY(point:PhotoPoint)=((point.y.toDouble()*height-top)*scale).toFloat()
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=Color.WHITE;alpha=(stroke.opacity*255).roundToInt();style=Paint.Style.STROKE
            strokeWidth=(diameter*scale).toFloat();strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
            maskFilter=BlurMaskFilter((blur*scale).toFloat(),BlurMaskFilter.Blur.NORMAL)
        }
        val first=stroke.points.first()
        if(stroke.points.size==1)local.drawCircle(pointX(first),pointY(first),(diameter*scale/2).toFloat(),Paint(paint).apply { style=Paint.Style.FILL })
        else {
            val path=Path().apply { moveTo(pointX(first),pointY(first)) }
            for(index in 1 until stroke.points.size) { val point=stroke.points[index];path.lineTo(pointX(point),pointY(point)) }
            local.drawPath(path,paint)
        }
        val rasterToAnchor=Matrix().apply { setValues(floatArrayOf((1/scale).toFloat(),0f,left.toFloat(),0f,(1/scale).toFloat(),top.toFloat(),0f,0f,1f)) }
        val matrix=Matrix().apply { setConcat(plane.pixelMatrix(width,height),rasterToAnchor) }
        val composite=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            if(stroke.erase)xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }
        canvas.drawBitmap(raster,matrix,composite)
    } finally { raster.recycle() }
}
