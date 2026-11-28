package jp.essential.app.feature.fastedit

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.atan2
import kotlin.math.hypot

/** 切り抜き・角度補正・反転の逆変換を使い、画面外も連続する座標系を保つ。 */
internal class PhotoDisplayGeometry(private val document:PhotoDocument,private val aspect:Float,private val parentPlane:PhotoPlane=PhotoPlane.Identity) {
    private val parentInverse=parentPlane.inverse()
    private val origin=photoSourcePoint(PhotoPoint(0f,0f),document,aspect,clamp=false)
    private val horizontal=photoSourcePoint(PhotoPoint(1f,0f),document,aspect,clamp=false).let { PhotoPoint(it.x-origin.x,it.y-origin.y) }
    private val vertical=photoSourcePoint(PhotoPoint(0f,1f),document,aspect,clamp=false).let { PhotoPoint(it.x-origin.x,it.y-origin.y) }
    private val determinant=horizontal.x*vertical.y-horizontal.y*vertical.x
    init { require(aspect.isFinite() && aspect>0 && determinant.isFinite() && kotlin.math.abs(determinant)>1e-12f) }
    fun source(point:PhotoPoint)=parentInverse.point(photoSourcePoint(point,document,aspect,clamp=false))
    fun display(point:PhotoPoint):PhotoPoint {
        if(document.guidedWarp!=null)return photoDisplayPoint(parentPlane.point(point),document,aspect)
        val world=parentPlane.point(point)
        val x=world.x-origin.x;val y=world.y-origin.y
        return PhotoPoint((vertical.y*x-vertical.x*y)/determinant,(-horizontal.y*x+horizontal.x*y)/determinant)
    }
    /** ピクセル走査時のヒープ割り当てを避けるため、正規化座標を出力配列 [x, y] へ直接変換する。 */
    fun displayInto(nx:Float,ny:Float,out:FloatArray) {
        if(document.guidedWarp!=null) {
            val mapped=photoDisplayPoint(parentPlane.point(PhotoPoint(nx,ny)),document,aspect)
            out[0]=mapped.x;out[1]=mapped.y;return
        }
        val mapped=if(parentPlane==PhotoPlane.Identity) null else parentPlane.point(PhotoPoint(nx,ny))
        val wx=mapped?.x ?: nx;val wy=mapped?.y ?: ny
        val x=wx-origin.x;val y=wy-origin.y
        out[0]=(vertical.y*x-vertical.x*y)/determinant
        out[1]=(-horizontal.y*x+horizontal.x*y)/determinant
    }
    val rotationDirection get()=if(document.mirror xor document.flip)-1f else 1f
}

/** 子のローカル座標から文書へ、描画と同じ外側から内側の順に祖先行列を合成する。 */
internal fun PhotoDocument.parentPlane(key:String,aspect:Float):PhotoPlane {
    val ancestors=mutableListOf<PhotoPlane>();val visited=mutableSetOf<String>()
    var parent=parentGroups[key]
    while(parent!=null) {
        require(visited.add(parent) && visited.size<=8)
        val group=groups.first { "group:${it.id}"==parent }
        group.transform?.let { ancestors.add(it.plane(aspect)) }
        parent=parentGroups[parent]
    }
    return ancestors.asReversed().fold(PhotoPlane.Identity) { plane,next -> plane*next }
}

/** 射影後の指位置を元の平面へ戻してから、重心・倍率・回転の最小二乗近似を求める。 */
internal fun transformPhotoLayerPointers(pose:PhotoLayerPose,previous:List<PhotoPoint>,current:List<PhotoPoint>,aspect:Float,
    scaleRange:ClosedFloatingPointRange<Float> = .05f..2f):PhotoLayerPose {
    require(previous.isNotEmpty() && previous.size==current.size)
    fun center(points:List<PhotoPoint>)=PhotoPoint(points.sumOf { it.x.toDouble() }.toFloat()/points.size,points.sumOf { it.y.toDouble() }.toFloat()/points.size)
    val before=center(previous);val after=center(current)
    var dot=0.0;var cross=0.0;var energy=0.0
    for(index in previous.indices) {
        val x=(previous[index].x-before.x).toDouble();val y=(previous[index].y-before.y).toDouble()/aspect
        val u=(current[index].x-after.x).toDouble();val v=(current[index].y-after.y).toDouble()/aspect
        dot+=x*u+y*v;cross+=x*v-y*u;energy+=x*x+y*y
    }
    val zoom=if(energy>1e-16)(hypot(dot,cross)/energy).toFloat().coerceAtLeast(.000001f) else 1f
    val rotation=if(energy>1e-16)Math.toDegrees(atan2(cross,dot)).toFloat() else 0f
    return transformPhotoLayer(pose,before,after,zoom,rotation,aspect,scaleRange)
}

internal data class PhotoLayerPose(val x:Float,val y:Float,val scale:Float,val rotation:Float,val warp:PhotoWarp?=null)
internal fun PhotoImageLayer.transformPose()=PhotoLayerPose(x,y,scale,rotation,warp)
internal fun PhotoImageLayer.withTransform(pose:PhotoLayerPose)=copy(x=pose.x,y=pose.y,scale=pose.scale,rotation=pose.rotation,warp=pose.warp)

/** 指の中心を拡大・回転の支点にし、上限に達した倍率も実際の変化量だけ反映する。 */
internal fun transformPhotoLayer(pose:PhotoLayerPose,previous:PhotoPoint,current:PhotoPoint,zoom:Float,rotation:Float,aspect:Float,scaleRange:ClosedFloatingPointRange<Float> = .05f..2f):PhotoLayerPose {
    require(listOf(pose.x,pose.y,pose.scale,pose.rotation,previous.x,previous.y,current.x,current.y,zoom,rotation,aspect).all { it.isFinite() } && zoom>0 && aspect>0)
    val scale=(pose.scale*zoom).coerceIn(scaleRange);val ratio=scale/pose.scale
    val angle=Math.toRadians(rotation.toDouble());val a=cos(angle).toFloat();val b=sin(angle).toFloat()
    val x=pose.x-previous.x;val y=(pose.y-previous.y)/aspect
    return PhotoLayerPose(current.x+(a*x-b*y)*ratio,current.y+(b*x+a*y)*ratio*aspect,scale,((pose.rotation+rotation+180f)%360f+360f)%360f-180f,pose.warp)
}

internal fun PhotoLayerPose.corners(sourceAspect:Float,layerAspect:Float):List<PhotoPoint> {
    val angle=Math.toRadians(rotation.toDouble());val a=cos(angle).toFloat();val b=sin(angle).toFloat()
    return (warp?.corners ?: PhotoWarp.UnitCorners).map { point ->
        val dx=(point.x-.5f)*scale;val dy=(point.y-.5f)*scale/(warp?.imageAspect ?: layerAspect)
        PhotoPoint(x+a*dx-b*dy,y+(b*dx+a*dy)*sourceAspect)
    }
}

/** 対角の角を固定し、開始時のつかみ位置から連続した均等変形を求める。 */
internal fun photoCornerPose(start:PhotoLayerPose,anchor:PhotoPoint,corner:PhotoPoint,target:PhotoPoint,aspect:Float,scaleRange:ClosedFloatingPointRange<Float> = .05f..2f):PhotoLayerPose {
    val x=corner.x-anchor.x;val y=(corner.y-anchor.y)/aspect
    val dx=target.x-anchor.x;val dy=(target.y-anchor.y)/aspect
    val length=hypot(x,y);val distance=hypot(dx,dy)
    require(length>0 && aspect.isFinite() && aspect>0)
    val angle=if(distance<.000001f)0f else Math.toDegrees((atan2(dy,dx)-atan2(y,x)).toDouble()).toFloat()
    return transformPhotoLayer(start,anchor,anchor,(distance/length).coerceAtLeast(.000001f),angle,aspect,scaleRange)
}
