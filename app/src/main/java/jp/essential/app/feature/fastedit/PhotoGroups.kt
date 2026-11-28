package jp.essential.app.feature.fastedit

internal data class PhotoLayerGroup(val id:String=java.util.UUID.randomUUID().toString(),val name:String="グループ",
    val visible:Boolean=true,val opacity:Float=1f,val blend:PhotoBlendMode=PhotoBlendMode.Normal,val passThrough:Boolean=true,val transform:PhotoGroupTransform?=null) {
    init { require(id.isNotEmpty() && id.length<=128 && name.length<=100 && opacity.isFinite() && opacity in 0f..1f) }
}

/** 旧グループの確定マスク座標を保ち、最初の変形だけ基準を文書座標へ揃える。 */
internal fun PhotoDocument.withGroupTransform(key:String,transform:PhotoGroupTransform?,aspect:Float):PhotoDocument {
    if(isLayerLocked(key))return this
    val group=groups.firstOrNull { "group:${it.id}"==key } ?: return this
    if(group.transform==transform)return this
    val mask=layerMasks[key]
    val identity=PhotoMaskTransform(0f,0f,1f,0f)
    val updated=if(mask?.linked==true && group.transform==null && transform!=null) {
        val origin=requireNotNull(mask.origin);val pose=requireNotNull(mask.pose)
        val frame=if(origin==pose)identity else PhotoMaskTransform(0f,0f,1f,0f,origin.matrix(aspect)*pose.matrix(aspect).inverse())
        mask.copy(origin=frame,pose=identity)
    } else if(mask?.linked==true && group.transform!=null && transform==null)mask.copy(pose=identity) else mask
    return copy(groups=groups.map { if(it.id==group.id)it.copy(transform=transform)else it },
        layerMasks=if(updated!=null && updated!=mask)layerMasks+(key to updated)else layerMasks)
}

/** 入れ子は最大8段とし、存在しない親・循環・自己参照を保存／描画へ渡さない。 */
internal fun validatePhotoGroups(document:PhotoDocument) {
    require(document.groups.size<=64 && document.groups.map { it.id }.distinct().size==document.groups.size)
    if(document.groups.isEmpty()) { require(document.parentGroups.isEmpty());return }
    val groupKeys=document.groups.map { "group:${it.id}" }.toSet()
    val keys=groupKeys+document.imageLayers.map { "image:${it.id}" }+document.texts.map { "text:${it.id}" }+
        document.strokes.map { "stroke:${it.id}" }+document.adjustmentLayers.map { "adjustment:${it.id}" }
    require(document.parentGroups.size<=11088)
    for((child,parent) in document.parentGroups) {
        require(child in keys && parent in groupKeys)
        var current:String?=child;val visited=mutableSetOf<String>();var depth=0
        while(current!=null) {
            require(visited.add(current))
            current=document.parentGroups[current]
            if(current!=null) { depth++;require(depth<=8) }
        }
    }
}
internal fun PhotoDocument.childrenOf(parent:String?):List<PhotoLayer> = layers().filter { parentGroups[it.key]==parent }
internal fun PhotoDocument.layerDepth(key:String):Int {
    var parent=parentGroups[key];var depth=0
    while(parent!=null) { depth++;parent=parentGroups[parent] }
    return depth
}
internal fun PhotoDocument.descendantKeys(key:String):Set<String> = buildSet {
    val children=layers().groupBy { parentGroups[it.key] }
    fun visit(parent:String) { for(child in children[parent].orEmpty()) { add(child.key);visit(child.key) } }
    visit(key)
}
/** 描画と同じ階層を前面から表示し、折り畳みは文書の履歴へ入れない。 */
internal fun PhotoDocument.layerRows(collapsed:Set<String>):List<PhotoLayer> = buildList {
    val children=layers().groupBy { parentGroups[it.key] }
    fun visit(parent:String?) { for(layer in children[parent].orEmpty().asReversed()) { add(layer);if(layer.key !in collapsed)visit(layer.key) } }
    visit(null)
}
internal fun PhotoDocument.canGroupLayers(selected:Set<String>):Boolean {
    val values=layers().filter { it.key in selected }
    return values.all { value -> !isLayerLocked(value.key) && descendantKeys(value.key).none { isLayerLocked(it) } } &&
        groups.size<64 && values.size>=2 && values.size==selected.size && values.map { parentGroups[it.key] }.distinct().size==1 &&
        values.all { layerDepth(it.key)+1+(descendantKeys(it.key).maxOfOrNull { child -> layerDepth(child)-layerDepth(it.key) } ?: 0)<=8 }
}
internal fun PhotoDocument.groupLayers(selected:Set<String>):PhotoDocument {
    if(!canGroupLayers(selected))return this
    val ordered=layers().map { it.key };val group=PhotoLayerGroup();val key="group:${group.id}"
    val parent=parentGroups[selected.first()]
    val parents=parentGroups+selected.associateWith { key }+(parent?.let { mapOf(key to it) } ?: emptyMap())
    val rank=ordered.indexOfLast { it in selected }+1
    val keys=ordered.toMutableList().apply { add(rank,key) }
    return copy(groups=groups+group,parentGroups=parents,layerOrder=keys)
}
internal fun PhotoDocument.canUngroupLayer(key:String,aspect:Float=1f):Boolean {
    val group=groups.firstOrNull { "group:${it.id}"==key } ?: return false
    if(isLayerLocked(key) || descendantKeys(key).any { isLayerLocked(it) })return false
    if(!group.visible || !group.passThrough || group.opacity!=1f || group.blend!=PhotoBlendMode.Normal || key in layerMasks)return false
    val children=childrenOf(key)
    val siblingKeys=childrenOf(parentGroups[key]).map { it.key }.toSet()+children.map { it.key }
    if(clippedLayers.any { it in siblingKeys })return false
    if(group.transform==null)return true
    val transform=requireNotNull(group.transform).plane(aspect)
    return children.all { child -> runCatching {
        when(child) {
            is PhotoLayer.Group -> {
                reparentedGroupTransform(child.key,parentGroups[key],aspect)
                reparentedLayerMask(child.key,parentGroups[key],aspect)
            }
            is PhotoLayer.Image -> {
                require(child.blend==PhotoBlendMode.Normal)
                reparentedImage(child.value,transform,aspect)
                reparentedLayerMask(child.key,parentGroups[key],aspect)
            }
            is PhotoLayer.Stroke -> {
                require(child.blend==PhotoBlendMode.Normal && !child.value.erase && child.value.cloneSource==null)
                reparentedStroke(child.value,transform,aspect)
                reparentedLayerMask(child.key,parentGroups[key],aspect)
            }
            is PhotoLayer.Text -> {
                require(child.blend==PhotoBlendMode.Normal)
                reparentedText(child.value,transform,aspect)
                reparentedLayerMask(child.key,parentGroups[key],aspect)
            }
            is PhotoLayer.Adjustment -> error("補正レイヤーは変形グループから解除できません")
        }
    }.isSuccess }
}
internal fun PhotoDocument.ungroupLayer(key:String,aspect:Float=1f):PhotoDocument {
    if(groups.none { "group:${it.id}"==key })return this
    val group=groups.first { "group:${it.id}"==key }
    if(!canUngroupLayer(key,aspect))return this
    val children=childrenOf(key).map { it.key }
    val parent=parentGroups[key]
    var updated=this
    if(group.transform!=null)for(child in children) {
        val layer=updated.layers().first { it.key==child }
        when(layer) {
            is PhotoLayer.Group -> {
                val transform=reparentedGroupTransform(child,parent,aspect)
                val mask=reparentedLayerMask(child,parent,aspect)
                updated=updated.withGroupTransform(child,transform,aspect)
                if(mask!=null)updated=updated.copy(layerMasks=updated.layerMasks+(child to mask))
            }
            is PhotoLayer.Image -> {
                val mask=reparentedLayerMask(child,parent,aspect)
                updated=updated.updateLayer(PhotoLayer.Image(reparentedImage(layer.value,requireNotNull(group.transform).plane(aspect),aspect)))
                if(mask!=null)updated=updated.copy(layerMasks=updated.layerMasks+(child to mask))
            }
            is PhotoLayer.Stroke -> {
                val mask=reparentedLayerMask(child,parent,aspect)
                updated=updated.updateLayer(PhotoLayer.Stroke(reparentedStroke(layer.value,requireNotNull(group.transform).plane(aspect),aspect)))
                if(mask!=null)updated=updated.copy(layerMasks=updated.layerMasks+(child to mask))
            }
            is PhotoLayer.Text -> {
                val mask=reparentedLayerMask(child,parent,aspect)
                val value=reparentedText(layer.value,requireNotNull(group.transform).plane(aspect),aspect)
                updated=updated.updateLayer(PhotoLayer.Text(value))
                if(mask!=null)updated=updated.copy(layerMasks=updated.layerMasks+(child to mask))
            }
            is PhotoLayer.Adjustment -> return this
        }
    }
    val parents=parentGroups-key-children+if(parent==null)emptyMap() else children.associateWith { parent }
    val keys=layers().map { it.key }.filterNot { it in children }.toMutableList()
    val index=keys.indexOf(key);keys.removeAt(index);keys.addAll(index,children)
    return updated.copy(groups=updated.groups.filterNot { "group:${it.id}"==key },parentGroups=parents,layerOrder=keys,layerMasks=updated.layerMasks-key,
        clippedLayers=clippingKeysAfterRemoval(key))
}
private fun PhotoDocument.childrenPlane(parent:String?,aspect:Float):PhotoPlane {
    if(parent==null)return PhotoPlane.Identity
    val group=groups.first { "group:${it.id}"==parent }
    return parentPlane(parent,aspect)*(group.transform?.plane(aspect) ?: PhotoPlane.Identity)
}
private fun PhotoPlane.sameGroupPlane(other:PhotoPlane):Boolean =
    PhotoWarp.UnitCorners.all { point ->
        val first=this.point(point);val second=other.point(point)
        kotlin.math.abs(first.x-second.x)<=1e-6f && kotlin.math.abs(first.y-second.y)<=1e-6f
    }
private fun PhotoPlane.toGroupTransform(aspect:Float):PhotoGroupTransform? {
    inverse()
    if(sameGroupPlane(PhotoPlane.Identity))return null
    val warp=PhotoWarp(PhotoWarp.UnitCorners.map(::point),1f)
    val transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.5f,.5f,1f,0f,warp))
    require(planeMatches(transform.plane(aspect)))
    return transform
}
private fun PhotoPlane.planeMatches(other:PhotoPlane):Boolean =
    listOf(PhotoPoint(.15f,.2f),PhotoPoint(.5f,.5f),PhotoPoint(.85f,.7f)).all { point ->
        val first=this.point(point);val second=other.point(point)
        kotlin.math.abs(first.x-second.x)<=1e-5f && kotlin.math.abs(first.y-second.y)<=1e-5f
    }
private fun PhotoDocument.reparentedGroupTransform(key:String,parent:String?,aspect:Float):PhotoGroupTransform? {
    val group=groups.first { "group:${it.id}"==key }
    val oldParent=parentGroups[key]
    val oldWorld=childrenPlane(oldParent,aspect)*(group.transform?.plane(aspect) ?: PhotoPlane.Identity)
    val newLocal=childrenPlane(parent,aspect).inverse()*oldWorld
    return newLocal.toGroupTransform(aspect)
}
private fun PhotoDocument.reparentedLayerMask(key:String,parent:String?,aspect:Float):PhotoLayerMask? {
    val mask=layerMasks[key] ?: return null
    if(mask.linked)return mask
    val oldParent=childrenPlane(parentGroups[key],aspect)
    val newParent=childrenPlane(parent,aspect)
    val parentChange=oldParent.inverse()*newParent
    if(parentChange.sameGroupPlane(PhotoPlane.Identity))return mask
    val pose=mask.pose ?: PhotoMaskTransform(0f,0f,1f,0f)
    val previous=if(mask.origin!=null && mask.pose!=null)mask.origin.matrix(aspect)*mask.pose.matrix(aspect).inverse() else PhotoPlane.Identity
    val next=previous*parentChange
    val origin=PhotoMaskTransform(pose.x,pose.y,pose.scale,pose.rotation,next*pose.matrix(aspect))
    return mask.copy(origin=origin,pose=pose)
}
private fun reparentedImage(layer:PhotoImageLayer,parent:PhotoPlane,aspect:Float):PhotoImageLayer {
    val imageAspect=layer.warp?.imageAspect ?: if(layer.file.widthPixels>0 && layer.file.heightPixels>0)
        layer.file.widthPixels.toFloat()/layer.file.heightPixels else 1f
    val corners=layer.transformPose().corners(aspect,imageAspect).map(parent::point)
    val warp=PhotoWarp(corners.map { PhotoPoint(it.x,.5f+(it.y-.5f)*imageAspect/aspect) },imageAspect)
    val pose=PhotoLayerPose(.5f,.5f,1f,0f,warp)
    require(pose.corners(aspect,imageAspect).zip(corners).all { (actual,expected) ->
        kotlin.math.abs(actual.x-expected.x)<=1e-5f && kotlin.math.abs(actual.y-expected.y)<=1e-5f
    })
    return layer.withTransform(pose)
}
private fun reparentedStroke(stroke:PhotoStroke,parent:PhotoPlane,aspect:Float):PhotoStroke {
    require(stroke.points.isNotEmpty())
    val geometry=PhotoStrokeGeometry(stroke,aspect)
    val bounds=geometry.bounds
    val width=(bounds.right-bounds.left).toDouble();val height=(bounds.bottom-bounds.top).toDouble()
    val local=PhotoPlane.translate(bounds.left.toDouble(),bounds.top.toDouble())*PhotoPlane.scale(width,height)
    val current=stroke.transform?.plane(aspect) ?: PhotoPlane.Identity
    val target=parent*current
    val ratio=height/width
    val undoPose=PhotoPlane.scale(1.0,1.0/ratio)*PhotoPlane.translate(0.0,.5*ratio-.5)
    val corners=PhotoWarp.UnitCorners.map { (undoPose*target*local).point(it) }
    val warp=PhotoWarp(corners,geometry.aspect)
    val transform=PhotoStrokeTransform(bounds,PhotoLayerPose(.5f,.5f,1f,0f,warp))
    require(planesMatch(transform.plane(aspect),target))
    return stroke.copy(transform=transform)
}
private fun reparentedText(text:PhotoText,parent:PhotoPlane,aspect:Float):PhotoText {
    val geometry=PhotoTextGeometry(text)
    val next=geometry.throughParent(text,parent,aspect)
    require(planesMatch(PhotoTextGeometry(next).drawPlane(next,aspect),parent*geometry.drawPlane(text,aspect)))
    return next
}
private fun planesMatch(first:PhotoPlane,second:PhotoPlane):Boolean =
    (PhotoWarp.UnitCorners+listOf(PhotoPoint(.23f,.37f),PhotoPoint(.64f,.71f))).all { point ->
        val a=first.point(point);val b=second.point(point)
        kotlin.math.abs(a.x-b.x)<=1e-5f && kotlin.math.abs(a.y-b.y)<=1e-5f
    }
internal fun PhotoDocument.canMoveLayerToGroup(key:String,parent:String?,aspect:Float=1f):Boolean {
    if(layers().none { it.key==key } || parentGroups[key]==parent)return false
    if(isLayerLocked(key) || descendantKeys(key).any { isLayerLocked(it) } || parent?.let { isLayerLocked(it) }==true)return false
    if(parent!=null && groups.none { "group:${it.id}"==parent })return false
    val descendants=descendantKeys(key)
    if(parent==key || parent in descendants)return false
    val extra=descendants.maxOfOrNull { layerDepth(it)-layerDepth(key) } ?: 0
    if((if(parent==null)0 else layerDepth(parent)+1)+extra>8)return false
    if(key.startsWith("group:"))return runCatching {
        reparentedGroupTransform(key,parent,aspect)
        reparentedLayerMask(key,parent,aspect)
    }.isSuccess
    return true
}
internal fun PhotoDocument.moveLayerToGroup(key:String,parent:String?,aspect:Float=1f):PhotoDocument {
    if(!canMoveLayerToGroup(key,parent,aspect))return this
    val nextTransform=if(key.startsWith("group:"))reparentedGroupTransform(key,parent,aspect) else null
    val nextMask=if(key.startsWith("group:"))reparentedLayerMask(key,parent,aspect) else null
    val updated=if(key.startsWith("group:"))withGroupTransform(key,nextTransform,aspect)else this
    return updated.copy(parentGroups=if(parent==null)updated.parentGroups-key else updated.parentGroups+(key to parent),
        layerOrder=layers().map { it.key }.filterNot { it==key }+key,
        layerMasks=if(nextMask==null)updated.layerMasks else updated.layerMasks+(key to nextMask))
}
internal fun PhotoDocument.canDuplicateGroup(key:String):Boolean {
    if(isLayerLocked(key) || descendantKeys(key).any { isLayerLocked(it) })return false
    val copied=descendantKeys(key)+key
    return groups.size+groups.count { "group:${it.id}" in copied }<=64 && imageLayers.size+imageLayers.count { "image:${it.id}" in copied }<=8 &&
        texts.size+texts.count { "text:${it.id}" in copied }<=1000 && strokes.size+strokes.count { "stroke:${it.id}" in copied }<=10000 &&
        adjustmentLayers.size+adjustmentLayers.count { "adjustment:${it.id}" in copied }<=16
}
/** 複製は全IDと内部参照を付け替え、元グループの直前面へ挿入する。 */
internal fun PhotoDocument.duplicateGroup(key:String):PhotoDocument {
    if(!canDuplicateGroup(key))return this
    val ordered=layers().map { it.key };val copied=descendantKeys(key)+key
    val ids=copied.associateWith { java.util.UUID.randomUUID().toString() }
    val remap=ids.mapValues { (old,id) -> old.substringBefore(':')+":"+id }
    val keys=ordered.toMutableList();keys.addAll(keys.indexOf(key)+1,ordered.filter { it in copied }.map { remap.getValue(it) })
    return copy(groups=groups+groups.filter { "group:${it.id}" in copied }.map { it.copy(id=ids.getValue("group:${it.id}")) },
        imageLayers=imageLayers+imageLayers.filter { "image:${it.id}" in copied }.map { it.copy(id=ids.getValue("image:${it.id}")) },
        texts=texts+texts.filter { "text:${it.id}" in copied }.map { it.copy(id=ids.getValue("text:${it.id}")) },
        strokes=strokes+strokes.filter { "stroke:${it.id}" in copied }.map { it.copy(id=ids.getValue("stroke:${it.id}")) },
        adjustmentLayers=adjustmentLayers+adjustmentLayers.filter { "adjustment:${it.id}" in copied }.map { it.copy(id=ids.getValue("adjustment:${it.id}")) },
        parentGroups=parentGroups+parentGroups.filterKeys { it in copied }.map { (child,parent) -> remap.getValue(child) to (remap[parent] ?: parent) },
        layerMasks=layerMasks+layerMasks.filterKeys { it in copied }.map { (child,mask) -> remap.getValue(child) to mask },
        layerEffects=layerEffects+layerEffects.filterKeys { it in copied }.map { (child,effects) -> remap.getValue(child) to effects },
        clippedLayers=clippedLayers+clippedLayers.filter { it in copied }.map { remap.getValue(it) },layerOrder=keys)
}

/** 通過グループは編集前後を乗算済みalphaで補間し、消しゴムや透明領域も正しく混ぜる。 */
internal fun interpolatePhotoGroupPixel(original:Int,edited:Int,weight:Float):Int {
    val amount=weight.coerceIn(0f,1f)
    if(amount==0f)return original
    if(amount==1f)return edited
    val before=(original ushr 24)/255f;val after=(edited ushr 24)/255f
    val alpha=before*(1-amount)+after*amount
    if(alpha<=0f)return 0
    fun channel(shift:Int)=kotlin.math.round(((original ushr shift and 255)*before*(1-amount)+(edited ushr shift and 255)*after*amount)/alpha).toInt().coerceIn(0,255)
    return (kotlin.math.round(alpha*255).toInt() shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}
