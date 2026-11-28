package jp.essential.app.feature.fastedit

/** グループ直下の編集可能範囲を子の姿勢・入れ子変形に沿って集約する。 */
internal object PhotoGroupGeometry {
    fun bounds(document:PhotoDocument,key:String,sourceAspect:Float):PhotoRegion {
        require(groupsContain(document,key) && sourceAspect.isFinite() && sourceAspect>0f)
        val value=measure(document,key,sourceAspect)
        if(value.isEmpty())return PhotoRegion()
        val left=value.minOf { it.x };val top=value.minOf { it.y }
        val right=value.maxOf { it.x };val bottom=value.maxOf { it.y }
        if(right-left<=1e-6f || bottom-top<=1e-6f)return PhotoRegion()
        return PhotoRegion(left,top,right,bottom)
    }
    private fun groupsContain(document:PhotoDocument,key:String)=document.groups.any { "group:${it.id}"==key }
    private fun measure(document:PhotoDocument,parent:String,sourceAspect:Float):List<PhotoPoint> = buildList {
        for(layer in document.childrenOf(parent)) {
            val local=when(layer) {
                is PhotoLayer.Image -> {
                    val value=layer.value
                    val aspect=if(value.file.widthPixels>0 && value.file.heightPixels>0)value.file.widthPixels.toFloat()/value.file.heightPixels else 1f
                    value.transformPose().corners(sourceAspect,aspect)
                }
                is PhotoLayer.Text -> {
                    val value=layer.value;val geometry=PhotoTextGeometry(value)
                    geometry.pose(value,sourceAspect).corners(sourceAspect,geometry.aspect)
                }
                is PhotoLayer.Stroke -> {
                    val geometry=PhotoStrokeGeometry(layer.value,sourceAspect)
                    geometry.initial.corners(sourceAspect,geometry.aspect)
                }
                is PhotoLayer.Adjustment -> {
                    val mask=document.layerMasks[layer.key]
                    if(mask?.enabled==true)regionCorners(mask.region) else regionCorners(PhotoRegion())
                }
                is PhotoLayer.Group -> {
                    val nested=measure(document,layer.key,sourceAspect)
                    if(nested.isEmpty())regionCorners(PhotoRegion()) else {
                        val plane=layer.value.transform?.plane(sourceAspect) ?: PhotoPlane.Identity
                        nested.map(plane::point)
                    }
                }
            }
            addAll(local)
        }
    }
    private fun regionCorners(region:PhotoRegion)=listOf(PhotoPoint(region.left,region.top),PhotoPoint(region.right,region.top),
        PhotoPoint(region.right,region.bottom),PhotoPoint(region.left,region.bottom))
}

/** 既存行列と同じ基準枠でグループを初期化し、未変形なら恒等写像になる。 */
internal fun PhotoGroupTransform.initial(bounds:PhotoRegion):PhotoGroupTransform {
    val width=(bounds.right-bounds.left).coerceAtLeast(1e-5f)
    val centerX=(bounds.left+bounds.right)*.5f;val centerY=(bounds.top+bounds.bottom)*.5f
    return PhotoGroupTransform(bounds,PhotoLayerPose(centerX,centerY,width,0f))
}
