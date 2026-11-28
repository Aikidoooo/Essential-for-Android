package jp.essential.app.feature.fastedit

/** 隣接するクリッピング列を、形を提供する基底ごとにまとめる。 */
internal fun PhotoDocument.clippingGroups(ordered:List<PhotoLayer>?=null): List<List<PhotoLayer>> {
    if(ordered==null)return (listOf<String?>(null)+groups.map { "group:${it.id}" }).flatMap { clippingGroups(childrenOf(it)) }
    val groups=mutableListOf<MutableList<PhotoLayer>>()
    for(layer in ordered) {
        val previous=groups.lastOrNull()
        if(layer.key in clippedLayers && layer.canClipContent && previous?.first()?.canClipBase==true) previous.add(layer)
        else groups.add(mutableListOf(layer))
    }
    return groups
}
internal val PhotoLayer.canClipContent get()=(this !is PhotoLayer.Stroke || !value.erase) && (this !is PhotoLayer.Group || !value.passThrough)
internal val PhotoLayer.canClipBase get()=this !is PhotoLayer.Adjustment && canClipContent
internal fun PhotoLayer.clippingStyle(opacity:Float=this.opacity,blend:PhotoBlendMode=PhotoBlendMode.Normal):PhotoLayer=when(this) {
    is PhotoLayer.Group -> PhotoLayer.Group(value.copy(opacity=opacity,blend=blend))
    is PhotoLayer.Image -> PhotoLayer.Image(value.copy(opacity=opacity,blend=blend))
    is PhotoLayer.Text -> PhotoLayer.Text(value.copy(opacity=opacity,blend=blend))
    is PhotoLayer.Stroke -> PhotoLayer.Stroke(value.copy(opacity=opacity,blend=blend))
    is PhotoLayer.Adjustment -> PhotoLayer.Adjustment(value.copy(opacity=opacity,blend=blend))
}
internal fun PhotoDocument.isLayerClipped(key:String)=clippingGroups().any { group -> group.drop(1).any { it.key==key } }
internal fun PhotoDocument.canClipLayer(key:String):Boolean {
    if(isLayerLocked(key))return false
    val ordered=childrenOf(parentGroups[key]);val index=ordered.indexOfFirst { it.key==key }
    if(index<=0 || !ordered[index].canClipContent)return false
    return clippingGroups(ordered).first { group -> group.any { it.key==ordered[index-1].key } }.first().canClipBase
}
internal fun PhotoDocument.clipLayer(key:String,enabled:Boolean):PhotoDocument {
    if(isLayerLocked(key))return this
    return when {
    !enabled -> copy(clippedLayers=clippedLayers-key)
    canClipLayer(key) -> copy(clippedLayers=clippedLayers+key)
    else -> this
    }
}
/** 基底を削除したときは、その列を解放して無関係な下層へ再接続しない。 */
internal fun PhotoDocument.clippingKeysAfterRemoval(key:String):Set<String> {
    val group=clippingGroups().firstOrNull { it.first().key==key }
    return clippedLayers-key-(group?.drop(1)?.map { it.key } ?: emptyList())
}
/** クリッピング内部では基底のalphaを保ち、上層の色だけを合成する。 */
internal fun compositePhotoClipped(destination:Int,source:Int,mode:PhotoBlendMode,x:Int=0,y:Int=0,seed:Int=0):Int =
    if(destination ushr 24==0)0 else if(mode==PhotoBlendMode.Dissolve)
        compositePhotoDissolve(destination,source,source ushr 24,x,y,seed,preserveDestinationAlpha=true)
    else blendPhotoAdjustment(destination,source,(source ushr 24)/255f,mode,x,y,seed)
