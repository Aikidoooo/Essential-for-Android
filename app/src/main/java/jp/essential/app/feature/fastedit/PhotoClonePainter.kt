package jp.essential.app.feature.fastedit

import android.graphics.*
import kotlin.math.min
import kotlin.math.roundToInt

/** スタンプと修復で、同じ硬さ・太さ・不透明度の筆を使う。 */
internal fun photoStampPaint(base:Paint,stroke:PhotoStroke,width:Int,height:Int,shader:Shader?=null)=Paint(base).apply {
    this.shader=shader;alpha=(alpha*stroke.opacity).roundToInt()
    style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
    strokeWidth=stroke.width*min(width,height)
    val radius=strokeWidth*(1-stroke.cloneHardness)*.5f
    maskFilter=if(radius>.01f)BlurMaskFilter(radius,BlurMaskFilter.Blur.NORMAL) else null
}
internal fun paintPhotoStampPath(canvas:Canvas,stroke:PhotoStroke,width:Int,height:Int,paint:Paint) {
    val first=stroke.points.first()
    if(stroke.points.size==1)canvas.drawCircle(first.x*width,first.y*height,paint.strokeWidth/2,Paint(paint).apply { style=Paint.Style.FILL })
    else {
        val path=Path().apply {
            moveTo(first.x*width,first.y*height)
            stroke.points.drop(1).forEach { lineTo(it.x*width,it.y*height) }
        }
        canvas.drawPath(path,paint)
    }
}

/** 筆を描く直前の合成を固定し、同じ筆の途中で自分自身を繰り返し採取しない。 */
internal fun drawPhotoClone(canvas:Canvas,composite:Bitmap,stroke:PhotoStroke,base:Paint) {
    val source=requireNotNull(stroke.cloneSource)
    val first=stroke.points.first()
    val snapshot=composite.copy(Bitmap.Config.ARGB_8888,false)
    try {
        val dx=(first.x-source.x)*composite.width;val dy=(first.y-source.y)*composite.height
        val shader=BitmapShader(snapshot,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setTranslate(dx,dy) })
        }
        val paint=photoStampPaint(base,stroke,composite.width,composite.height,shader)
        val saved=canvas.save()
        try {
            // 採取元の外側を繰り返したり端の色で埋めたりせず、元画像内だけを採取する。
            canvas.clipRect(dx,dy,dx+snapshot.width,dy+snapshot.height)
            paintPhotoStampPath(canvas,stroke,composite.width,composite.height,paint)
        } finally { canvas.restoreToCount(saved) }
    } finally { snapshot.recycle() }
}
