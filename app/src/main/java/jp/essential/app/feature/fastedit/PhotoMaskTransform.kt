package jp.essential.app.feature.fastedit

import kotlin.math.cos
import kotlin.math.sin

internal data class PhotoMaskTransform(val x:Float,val y:Float,val scale:Float,val rotation:Float,val plane:PhotoPlane?=null) {
    init { require(listOf(x,y,scale,rotation).all { it.isFinite() } && scale in .000001f..1000000f) }
    init { plane?.inverse() }
}
internal fun PhotoMaskTransform.matrix(aspect:Float)=plane ?: PhotoPlane.affine(x,y,scale,rotation,aspect)

/** 均等スケールと回転を画素の縦横比で補正し、三角関数を画素ごとに計算しない。 */
internal class PhotoMaskSampler(private val mask:PhotoLayerMask,private val aspect:Float,current:PhotoMaskTransform?=null) {
    private val pose=if(mask.linked)current ?: mask.pose else mask.pose
    private val origin=mask.origin
    private val anchorPlane=if(origin!=null && pose!=null && (origin.plane!=null || pose.plane!=null)) {
        if(origin==pose)PhotoPlane.Identity else origin.matrix(aspect)*pose.matrix(aspect).inverse()
    } else null
    val planeToCanvas=anchorPlane?.inverse()
    private val ratio=if(origin!=null && pose!=null)origin.scale/pose.scale else 1f
    val anchorScale get()=ratio
    private val angle=if(origin!=null && pose!=null)Math.toRadians((origin.rotation-pose.rotation).toDouble()) else 0.0
    private val a=cos(angle).toFloat()*ratio
    private val b=sin(angle).toFloat()*ratio
    private val tx=if(origin!=null && pose!=null)origin.x-a*pose.x+b*pose.y/aspect else 0f
    private val ty=if(origin!=null && pose!=null)origin.y-b*pose.x*aspect-a*pose.y else 0f
    init { require(aspect.isFinite() && aspect>0f) }
    fun anchorX(x:Float,y:Float)=anchorPlane?.x(x,y) ?: (a*x-b*y/aspect+tx)
    fun anchorY(x:Float,y:Float)=anchorPlane?.y(x,y) ?: (b*x*aspect+a*y+ty)
    fun point(x:Float,y:Float)=PhotoPoint(anchorX(x,y),anchorY(x,y))
    fun canvasPoint(x:Float,y:Float):PhotoPoint {
        planeToCanvas?.let { return PhotoPoint(it.x(x,y),it.y(x,y)) }
        val dx=(x-tx)*aspect;val dy=y-ty;val denominator=a*a+b*b
        return PhotoPoint((a*dx+b*dy)/denominator/aspect,(-b*dx+a*dy)/denominator)
    }
    fun rawCoverage(x:Float,y:Float)=mask.rawCoverage(anchorX(x,y),anchorY(x,y),aspect)
    fun coverage(x:Float,y:Float):Float {
        if(!mask.enabled)return 1f
        return mask.coverage(anchorX(x,y),anchorY(x,y),aspect)
    }
}

/** 解除時の位置を保持し、再連動でも現在の見た目から新しい変形へ接続する。 */
internal fun PhotoLayerMask.withLink(link:Boolean,current:PhotoMaskTransform,aspect:Float):PhotoLayerMask {
    if(link==linked)return this
    if(!link)return copy(linked=false,pose=current)
    val previousOrigin=origin
    val previousPose=pose
    if(previousOrigin==null || previousPose==null)return copy(linked=true,origin=current,pose=current)
    if(previousOrigin.plane!=null || previousPose.plane!=null || current.plane!=null) {
        val plane=previousOrigin.matrix(aspect)*previousPose.matrix(aspect).inverse()*current.matrix(aspect)
        val point=PhotoMaskSampler(this,aspect).point(current.x,current.y)
        val next=PhotoMaskTransform(point.x,point.y,(previousOrigin.scale/previousPose.scale*current.scale).coerceIn(.000001f,1000000f),
            previousOrigin.rotation-previousPose.rotation+current.rotation,plane)
        return copy(linked=true,origin=next,pose=current)
    }
    val point=PhotoMaskSampler(this,aspect).point(current.x,current.y)
    val next=PhotoMaskTransform(point.x,point.y,previousOrigin.scale/previousPose.scale*current.scale,
        previousOrigin.rotation-previousPose.rotation+current.rotation)
    return copy(linked=true,origin=next,pose=current)
}

internal fun PhotoLayer.maskTransform(aspect:Float=1f):PhotoMaskTransform?=when(this) {
    is PhotoLayer.Image -> PhotoMaskTransform(value.x,value.y,value.scale,value.rotation,
        value.warp?.let { PhotoPlane.affine(value.x,value.y,value.scale,value.rotation,aspect)*it.localPlane(aspect) })
    is PhotoLayer.Text -> if(value.size>0f)PhotoMaskTransform(value.x,value.y,value.size,value.rotation,
        value.warp?.let { PhotoTextGeometry(value).drawPlane(value,aspect)*PhotoPlane.affine(value.x,value.y,value.size,0f,aspect) }) else null
    is PhotoLayer.Stroke -> PhotoMaskTransform(0f,0f,1f,0f,value.transform?.plane(aspect))
    is PhotoLayer.Group -> value.transform?.let { PhotoMaskTransform(0f,0f,1f,0f,it.plane(aspect)) }
    else -> null
}
