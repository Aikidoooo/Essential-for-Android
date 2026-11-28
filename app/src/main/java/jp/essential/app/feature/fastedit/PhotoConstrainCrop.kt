package jp.essential.app.feature.fastedit

import kotlin.math.abs
import kotlin.math.min
import java.util.LinkedHashMap

/** 変形後の有効な領域に収まる、出力比率を保った切り取りを求める。 */
internal fun constrainedPhotoWarp(warp:PhotoWarp,outputAspect:Float):PhotoWarp? {
    if(!outputAspect.isFinite() || outputAspect<=0f)return null
    return PhotoConstrainCache.get(warp,outputAspect)
}

private fun calculateConstrainedPhotoWarp(warp:PhotoWarp,outputAspect:Float):PhotoWarp? {
    if(PhotoWarp.UnitCorners.all { point -> pointInsideConvexPolygon(point,warp.corners) })return warp
    val polygons=listOf(warp.corners,PhotoWarp.UnitCorners)
    val constraints=buildList {
        polygons.forEach { polygon ->
            polygon.indices.forEach { index ->
                val first=polygon[index];val second=polygon[(index+1)%polygon.size]
                val a=(second.y-first.y).toDouble()
                val b=-(second.x-first.x).toDouble()
                val limit=a*first.x+b*first.y
                add(Constraint(a,b,limit))
            }
        }
    }
    var low=0.0
    var high=min(1.0,1.0/outputAspect)
    var best=emptyList<PhotoPoint>()
    repeat(42) {
        val height=(low+high)*.5
        val centers=feasibleCenters(constraints,outputAspect.toDouble(),height)
        if(centers.isNotEmpty()) { low=height;best=centers } else high=height
    }
    if(low<1e-5 || best.isEmpty())return null
    val center=PhotoPoint(best.map { it.x.toDouble() }.average().toFloat(),best.map { it.y.toDouble() }.average().toFloat())
    val safeHeight=low.toFloat()*.998f
    val width=outputAspect*safeHeight
    val height=safeHeight
    val left=center.x-width*.5f;val top=center.y-height*.5f
    if(width<=0f || height<=0f)return null
    val crop=PhotoPlane.scale(1.0/width,1.0/height)*PhotoPlane.translate(-left.toDouble(),-top.toDouble())*warp.unitPlane()
    val corners=PhotoWarp.UnitCorners.map(crop::point)
    return runCatching { PhotoWarp(corners,warp.imageAspect) }.getOrNull()
}

/** 切り抜きと90度回転を反映した、ガイド変形前の出力比率を返す。 */
internal fun photoGeometryOutputAspect(document:PhotoDocument,sourceAspect:Float):Float {
    val cropped=sourceAspect*(document.crop.right-document.crop.left)/(document.crop.bottom-document.crop.top)
    return if(document.rotation.mod(2)==0)cropped else 1f/cropped
}

/** 保存状態に応じた遠近変換を返し、入力と描画で同じ射影を共有する。 */
internal fun effectivePhotoGuidedWarp(document:PhotoDocument,outputAspect:Float):PhotoWarp? {
    val warp=document.guidedWarp ?: return null
    return if(document.constrainCrop)constrainedPhotoWarp(warp,outputAspect) ?: warp else warp
}

private data class Constraint(val a:Double,val b:Double,val limit:Double)

private fun pointInsideConvexPolygon(point:PhotoPoint,polygon:List<PhotoPoint>):Boolean = polygon.indices.all { index ->
    val first=polygon[index];val second=polygon[(index+1)%polygon.size]
    (second.x-first.x).toDouble()*(point.y-first.y)-(second.y-first.y).toDouble()*(point.x-first.x)>=-1e-6
}

private object PhotoConstrainCache {
    private data class Key(val warp:PhotoWarp,val aspectBits:Int)
    private val values=object:LinkedHashMap<Key,PhotoWarp?>(16,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Key,PhotoWarp?>?)=size>64
    }
    @Synchronized fun get(warp:PhotoWarp,aspect:Float):PhotoWarp? {
        val key=Key(warp,aspect.toBits())
        if(values.containsKey(key))return values[key]
        val result=calculateConstrainedPhotoWarp(warp,aspect)
        values[key]=result
        return result
    }
}

private fun feasibleCenters(constraints:List<Constraint>,aspect:Double,height:Double):List<PhotoPoint> {
    var polygon=PhotoWarp.UnitCorners
    for(constraint in constraints) {
        val inset=(abs(constraint.a)*aspect+abs(constraint.b))*height*.5
        val limit=constraint.limit-inset
        if(polygon.isEmpty())return emptyList()
        val clipped=ArrayList<PhotoPoint>(polygon.size+1)
        var start=polygon.last()
        var startValue=constraint.a*start.x+constraint.b*start.y-limit
        polygon.forEach { end ->
            val endValue=constraint.a*end.x+constraint.b*end.y-limit
            val startInside=startValue<=1e-9
            val endInside=endValue<=1e-9
            if(startInside!=endInside) {
                val ratio=(startValue/(startValue-endValue)).coerceIn(0.0,1.0)
                clipped+=PhotoPoint((start.x+(end.x-start.x)*ratio).toFloat(),(start.y+(end.y-start.y)*ratio).toFloat())
            }
            if(endInside)clipped+=end
            start=end;startValue=endValue
        }
        polygon=clipped
    }
    return polygon
}
