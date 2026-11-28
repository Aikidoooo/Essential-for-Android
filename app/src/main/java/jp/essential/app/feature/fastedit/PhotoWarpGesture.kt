package jp.essential.app.feature.fastedit

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal enum class PhotoTransformMode { ScaleRotate, Distort, Perspective, Skew }
internal enum class PhotoWarpAxis { Horizontal, Vertical }

/** 回転と縦横比を戻し、指の移動を素材内の正規化座標へ写す。 */
private fun photoWarpDelta(start:PhotoLayerPose,corner:PhotoPoint,target:PhotoPoint,sourceAspect:Float,layerAspect:Float):PhotoPoint {
    require(sourceAspect.isFinite() && sourceAspect>0 && layerAspect.isFinite() && layerAspect>0 && start.scale.isFinite() && start.scale>0)
    val angle=Math.toRadians(start.rotation.toDouble());val a=cos(angle);val b=sin(angle)
    val dx=(target.x-corner.x).toDouble();val dy=(target.y-corner.y).toDouble()/sourceAspect
    val aspect=start.warp?.imageAspect ?: layerAspect
    return PhotoPoint(((a*dx+b*dy)/start.scale).coerceIn(-1e6,1e6).toFloat(),
        ((-b*dx+a*dy)/start.scale*aspect).coerceIn(-1e6,1e6).toFloat())
}

internal fun photoWarpDragAxis(start:PhotoLayerPose,corner:PhotoPoint,target:PhotoPoint,sourceAspect:Float,layerAspect:Float):PhotoWarpAxis {
    val delta=photoWarpDelta(start,corner,target,sourceAspect,layerAspect)
    return if(abs(delta.x)>=abs(delta.y/(start.warp?.imageAspect ?: layerAspect)))PhotoWarpAxis.Horizontal else PhotoWarpAxis.Vertical
}

/** 歪みは一隅、遠近は同じ辺の両端を逆向き、傾斜は同じ辺の両端を同じ向きへ動かす独立仕様。 */
internal fun photoWarpCornerPose(start:PhotoLayerPose,index:Int,target:PhotoPoint,sourceAspect:Float,layerAspect:Float,
    mode:PhotoTransformMode,axis:PhotoWarpAxis?=null):PhotoLayerPose {
    require(index in 0..3 && mode!=PhotoTransformMode.ScaleRotate)
    val corners=start.warp?.corners ?: PhotoWarp.UnitCorners
    val aspect=start.warp?.imageAspect ?: layerAspect
    val corner=start.corners(sourceAspect,layerAspect)[index]
    val delta=photoWarpDelta(start,corner,target,sourceAspect,layerAspect)
    if(abs(delta.x)+abs(delta.y)<1e-7f)return start
    val movement=FloatArray(8)
    if(mode==PhotoTransformMode.Distort) { movement[index*2]=delta.x;movement[index*2+1]=delta.y }
    else {
        val direction=axis ?: photoWarpDragAxis(start,corner,target,sourceAspect,layerAspect)
        val horizontal=direction==PhotoWarpAxis.Horizontal
        val pair=if(horizontal)index xor 1 else index xor 3
        val component=if(horizontal)0 else 1
        val amount=if(horizontal)delta.x else delta.y
        movement[index*2+component]=amount
        movement[pair*2+component]=if(mode==PhotoTransformMode.Perspective)-amount else amount
    }
    val coordinates=FloatArray(8)
    fun valid(progress:Float):Boolean {
        for(i in 0..3) {
            coordinates[i*2]=corners[i].x+movement[i*2]*progress
            coordinates[i*2+1]=corners[i].y+movement[i*2+1]*progress
        }
        if(coordinates.any { !it.isFinite() || it !in -4f..5f })return false
        return (0..3).all { i ->
            val b=(i+1)%4;val c=(i+2)%4
            (coordinates[b*2]-coordinates[i*2]).toDouble()*(coordinates[c*2+1]-coordinates[b*2+1])-
                (coordinates[b*2+1]-coordinates[i*2+1]).toDouble()*(coordinates[c*2]-coordinates[b*2])>1e-5
        }
    }
    if(!valid(1f)) {
        // 交差の手前へ連続的に制限する。開始点から評価するため、方向を戻すと即座に追従する。
        var low=0f;var high=1f
        repeat(16) { val middle=(low+high)/2;if(valid(middle))low=middle else high=middle }
        if(low<1e-7f)return start
        valid(low)
    }
    return start.copy(warp=PhotoWarp(List(4) { PhotoPoint(coordinates[it*2],coordinates[it*2+1]) },aspect))
}
