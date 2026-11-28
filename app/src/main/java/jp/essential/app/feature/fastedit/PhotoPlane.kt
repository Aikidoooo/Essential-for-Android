package jp.essential.app.feature.fastedit

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** 正規化した元画像座標で合成する3×3射影行列。画素ごとの配列や点の生成を避ける。 */
internal data class PhotoPlane(val values:List<Double>) {
    init { require(values.size==9 && values.all { it.isFinite() }) }
    operator fun times(other:PhotoPlane):PhotoPlane {
        val result=List(9) { index ->
            val row=index/3;val column=index%3
            (0..2).sumOf { values[row*3+it]*other.values[it*3+column] }
        }
        val scale=result[8]
        return PhotoPlane(if(abs(scale)>1e-12)result.map { it/scale } else result)
    }
    fun inverse():PhotoPlane {
        val a=values[0];val b=values[1];val c=values[2]
        val d=values[3];val e=values[4];val f=values[5]
        val g=values[6];val h=values[7];val i=values[8]
        val determinant=a*(e*i-f*h)-b*(d*i-f*g)+c*(d*h-e*g)
        require(determinant.isFinite() && abs(determinant)>1e-20) { "変形の面積が小さすぎます" }
        return PhotoPlane(listOf(e*i-f*h,c*h-b*i,b*f-c*e,f*g-d*i,a*i-c*g,c*d-a*f,d*h-e*g,b*g-a*h,a*e-b*d).map { it/determinant })
    }
    private fun coordinate(numerator:Double,denominator:Double):Float {
        // 射影の地平線は画像の有効な四辺形の外側。有限な画面外座標へ逃がしてマスク操作を継続する。
        val value=if(abs(denominator)<1e-12)if(numerator<0)-1e9 else 1e9 else numerator/denominator
        return value.coerceIn(-1e9,1e9).toFloat()
    }
    fun x(x:Float,y:Float)=coordinate(values[0]*x+values[1]*y+values[2],values[6]*x+values[7]*y+values[8])
    fun y(x:Float,y:Float)=coordinate(values[3]*x+values[4]*y+values[5],values[6]*x+values[7]*y+values[8])
    fun point(point:PhotoPoint)=PhotoPoint(x(point.x,point.y),y(point.x,point.y))

    companion object {
        val Identity=PhotoPlane(listOf(1.0,0.0,0.0,0.0,1.0,0.0,0.0,0.0,1.0))
        fun affine(x:Float,y:Float,scale:Float,rotation:Float,aspect:Float):PhotoPlane {
            require(aspect.isFinite() && aspect>0)
            val angle=Math.toRadians(rotation.toDouble());val a=cos(angle)*scale;val b=sin(angle)*scale
            return PhotoPlane(listOf(a,-b/aspect,x.toDouble(),b*aspect,a,y.toDouble(),0.0,0.0,1.0))
        }
        fun scale(x:Double,y:Double)=PhotoPlane(listOf(x,0.0,0.0,0.0,y,0.0,0.0,0.0,1.0))
        fun translate(x:Double,y:Double)=PhotoPlane(listOf(1.0,0.0,x,0.0,1.0,y,0.0,0.0,1.0))
    }
}

/** 元素材の四隅を左上から時計回りに保持する。交差・反転・縮退した面は受け付けない。 */
internal data class PhotoWarp(val corners:List<PhotoPoint>,val imageAspect:Float) {
    init {
        require(imageAspect.isFinite() && imageAspect>0 && corners.size==4)
        require(corners.all { it.x in -4f..5f && it.y in -4f..5f })
        require((0..3).all { index ->
            val a=corners[index];val b=corners[(index+1)%4];val c=corners[(index+2)%4]
            (b.x-a.x).toDouble()*(c.y-b.y)-(b.y-a.y).toDouble()*(c.x-b.x)>1e-5
        }) { "四隅が交差しない範囲で変形してください" }
    }
    fun unitPlane():PhotoPlane {
        val p=corners
        val dx1=(p[1].x-p[2].x).toDouble();val dx2=(p[3].x-p[2].x).toDouble()
        val dx3=(p[0].x-p[1].x+p[2].x-p[3].x).toDouble()
        val dy1=(p[1].y-p[2].y).toDouble();val dy2=(p[3].y-p[2].y).toDouble()
        val dy3=(p[0].y-p[1].y+p[2].y-p[3].y).toDouble()
        var g=0.0;var h=0.0
        if(abs(dx3)+abs(dy3)>1e-12) {
            val determinant=dx1*dy2-dx2*dy1
            require(abs(determinant)>1e-12)
            g=(dx3*dy2-dx2*dy3)/determinant;h=(dx1*dy3-dx3*dy1)/determinant
        }
        return PhotoPlane(listOf(p[1].x-p[0].x+g*p[1].x,p[3].x-p[0].x+h*p[3].x,p[0].x.toDouble(),
            p[1].y-p[0].y+g*p[1].y,p[3].y-p[0].y+h*p[3].y,p[0].y.toDouble(),g,h,1.0))
    }
    fun localPlane(sourceAspect:Float):PhotoPlane {
        val ratio=sourceAspect.toDouble()/imageAspect
        return PhotoPlane.translate(-.5,-.5*ratio)*PhotoPlane.scale(1.0,ratio)*unitPlane()*
            PhotoPlane.translate(.5,.5)*PhotoPlane.scale(1.0,1.0/ratio)
    }
    companion object {
        val UnitCorners=listOf(PhotoPoint(0f,0f),PhotoPoint(1f,0f),PhotoPoint(1f,1f),PhotoPoint(0f,1f))
    }
}

/** 旧読込側が射影を黙って無視しないよう、新形式が必要な文書を識別する。 */
internal fun PhotoDocument.requiresProjectiveFormat():Boolean {
    fun hasPlane(mask:PhotoLayerMask):Boolean=mask.origin?.plane!=null || mask.pose?.plane!=null || mask.components.any { hasPlane(it.mask) }
    return guidedWarp!=null || constrainCrop || guidedLines.isNotEmpty() || imageLayers.any { it.warp!=null } || texts.any { it.warp!=null } || strokes.any { it.transform!=null } || groups.any { it.transform!=null } ||
        (layerMasks.values+listOfNotNull(selectionMask,cutoutMask,regionalMask)).any(::hasPlane)
}
