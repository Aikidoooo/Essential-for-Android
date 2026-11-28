package jp.essential.app.feature.fastedit

/** 角4点と辺の中央4点を、マスクのアンカー座標で返す。 */
internal fun photoMaskFrameHandles(region:PhotoRegion)=listOf(
    PhotoPoint(region.left,region.top),PhotoPoint(region.right,region.top),PhotoPoint(region.right,region.bottom),PhotoPoint(region.left,region.bottom),
    PhotoPoint((region.left+region.right)/2,region.top),PhotoPoint(region.right,(region.top+region.bottom)/2),
    PhotoPoint((region.left+region.right)/2,region.bottom),PhotoPoint(region.left,(region.top+region.bottom)/2))

/** 操作開始時からの差分で更新し、反転操作や端からの戻りで誤差を蓄積しない。 */
internal fun dragPhotoMaskFrame(region:PhotoRegion,handle:Int,origin:PhotoPoint,target:PhotoPoint):PhotoRegion {
    require(handle in -1..7)
    val dx=target.x-origin.x;val dy=target.y-origin.y
    if(handle<0) {
        val x=dx.coerceIn(-region.left,1-region.right);val y=dy.coerceIn(-region.top,1-region.bottom)
        return PhotoRegion(region.left+x,region.top+y,region.right+x,region.bottom+y)
    }
    val gapX=minOf(.005f,region.right-region.left);val gapY=minOf(.005f,region.bottom-region.top)
    return PhotoRegion(
        if(handle==0 || handle==3 || handle==7)(region.left+dx).coerceIn(0f,region.right-gapX) else region.left,
        if(handle==0 || handle==1 || handle==4)(region.top+dy).coerceIn(0f,region.bottom-gapY) else region.top,
        if(handle==1 || handle==2 || handle==5)(region.right+dx).coerceIn(region.left+gapX,1f) else region.right,
        if(handle==2 || handle==3 || handle==6)(region.bottom+dy).coerceIn(region.top+gapY,1f) else region.bottom)
}
