package jp.essential.app.feature.fastedit

/** 点列・採取元を保ったまま変形を重ねる。基準枠は筆幅の再編集でも保持する。 */
internal data class PhotoStrokeTransform(val bounds:PhotoRegion,val pose:PhotoLayerPose) {
    init {
        require(listOf(bounds.left,bounds.top,bounds.right,bounds.bottom,pose.x,pose.y,pose.scale,pose.rotation).all { it.isFinite() })
        require(bounds.right-bounds.left>1e-7f && bounds.bottom-bounds.top>1e-7f && pose.scale>0f)
        require(listOf(bounds.left,bounds.top,bounds.right,bounds.bottom,pose.x,pose.y).all { kotlin.math.abs(it)<=1_000_000f } && pose.scale in 1e-8f..1_000_000f)
    }
    fun plane(aspect:Float):PhotoPlane {
        val width=bounds.right-bounds.left;val height=bounds.bottom-bounds.top
        val ratio=height.toDouble()/width
        val unit=PhotoPlane.affine(pose.x,pose.y,pose.scale,pose.rotation,aspect)*PhotoPlane.translate(-.5,-.5*ratio)*
            PhotoPlane.scale(1.0,ratio)*(pose.warp?.unitPlane() ?: PhotoPlane.Identity)
        val original=PhotoPlane.translate(bounds.left.toDouble(),bounds.top.toDouble())*PhotoPlane.scale(width.toDouble(),height.toDouble())
        return unit*original.inverse()
    }
}

internal class PhotoStrokeGeometry(private val stroke:PhotoStroke,sourceAspect:Float) {
    init { require(sourceAspect.isFinite() && sourceAspect>0f) }
    val bounds=stroke.transform?.bounds ?: run {
        require(stroke.points.isNotEmpty())
        val radius=(stroke.width/2+if(stroke.cloneSource!=null)stroke.width*(1-stroke.cloneHardness)*1.5f else 0f).coerceAtLeast(.001f)
        val horizontal=radius*minOf(1f,1f/sourceAspect)
        val vertical=radius*minOf(1f,sourceAspect)
        PhotoRegion(stroke.points.minOf { it.x }-horizontal,stroke.points.minOf { it.y }-vertical,
            stroke.points.maxOf { it.x }+horizontal,stroke.points.maxOf { it.y }+vertical)
    }
    val aspect=(bounds.right-bounds.left)*sourceAspect/(bounds.bottom-bounds.top)
    val initial=stroke.transform?.pose?.let { it.copy(warp=it.warp?.copy(imageAspect=aspect)) } ?:
        PhotoLayerPose((bounds.left+bounds.right)/2,(bounds.top+bounds.bottom)/2,bounds.right-bounds.left,0f)
    fun withPose(pose:PhotoLayerPose)=if(pose==initial)stroke else stroke.copy(transform=PhotoStrokeTransform(bounds,pose.copy(warp=pose.warp?.copy(imageAspect=aspect))))
}
