package jp.essential.app.feature.fastedit

/** 種類別データを保ったまま、共通の描画順・操作・履歴へ接続する。 */
internal sealed interface PhotoLayer {
    val key: String
    val visible: Boolean
    val opacity: Float
    val blend: PhotoBlendMode
    data class Group(val value:PhotoLayerGroup):PhotoLayer {
        override val key get()="group:${value.id}"
        override val visible get()=value.visible
        override val opacity get()=value.opacity
        override val blend get()=value.blend
    }
    data class Adjustment(val value: PhotoAdjustmentLayer) : PhotoLayer {
        override val key get() = "adjustment:${value.id}"
        override val visible get() = value.visible
        override val opacity get() = value.opacity
        override val blend get() = value.blend
    }
    data class Image(val value: PhotoImageLayer) : PhotoLayer {
        override val key get() = "image:${value.id}"
        override val visible get() = value.visible
        override val opacity get() = value.opacity
        override val blend get() = value.blend
    }
    data class Stroke(val value: PhotoStroke) : PhotoLayer {
        override val key get() = "stroke:${value.id}"
        override val visible get() = value.visible
        override val opacity get() = value.opacity
        override val blend get() = value.blend
    }
    data class Text(val value: PhotoText) : PhotoLayer {
        override val key get() = "text:${value.id}"
        override val visible get() = value.visible
        override val opacity get() = value.opacity
        override val blend get() = value.blend
    }
}

/** 順序のない従来保存は画像・描画・文字の旧順序で開き、新しい項目は最前面へ補う。 */
internal fun PhotoDocument.layers(): List<PhotoLayer> {
    val remaining = linkedMapOf<String, PhotoLayer>()
    imageLayers.forEach { val item = PhotoLayer.Image(it); remaining[item.key] = item }
    strokes.forEach { val item = PhotoLayer.Stroke(it); remaining[item.key] = item }
    texts.forEach { val item = PhotoLayer.Text(it); remaining[item.key] = item }
    adjustmentLayers.forEach { val item = PhotoLayer.Adjustment(it); remaining[item.key] = item }
    groups.forEach { val item=PhotoLayer.Group(it);remaining[item.key]=item }
    return buildList {
        layerOrder.forEach { key -> remaining.remove(key)?.let { add(it) } }
        addAll(remaining.values)
    }
}

internal fun PhotoDocument.isLayerLockedByParent(key:String):Boolean {
    var parent=parentGroups[key]
    while(parent!=null) {
        if(parent in lockedLayers)return true
        parent=parentGroups[parent]
    }
    return false
}
internal fun PhotoDocument.isLayerLocked(key:String)=key in lockedLayers || isLayerLockedByParent(key)
internal fun PhotoDocument.hasLockedDescendant(key: String): Boolean = descendantKeys(key).any { isLayerLocked(it) }
/** 親グループを含め、このレイヤーが実効的に表示状態かを判定する。 */
internal fun PhotoDocument.isEffectiveLayerVisible(layer: PhotoLayer): Boolean {
    if (!layer.visible) return false
    var parent = parentGroups[layer.key]
    while (parent != null) {
        val group = groups.firstOrNull { "group:${it.id}" == parent } ?: break
        if (!group.visible) return false
        parent = parentGroups[parent]
    }
    return true
}
/** 親グループの不透明度を乗算した実効不透明度を返す。 */
internal fun PhotoDocument.effectiveLayerOpacity(layer: PhotoLayer): Float {
    var result = layer.opacity.coerceIn(0f, 1f)
    var parent = parentGroups[layer.key]
    while (parent != null) {
        val group = groups.firstOrNull { "group:${it.id}" == parent } ?: break
        result *= group.opacity.coerceIn(0f, 1f)
        parent = parentGroups[parent]
    }
    return result.coerceIn(0f, 1f)
}
/** 指定キー群を単一画像レイヤーへ置換した後の画像レイヤー総数を返す。 */
internal fun PhotoDocument.imageCountAfterReplacing(removedKeys: Set<String>): Int {
    val allRemoved = removedKeys + removedKeys.flatMap { descendantKeys(it) }
    return imageLayers.count { "image:${it.id}" !in allRemoved } + 1
}
internal fun PhotoDocument.setLayerLocked(key:String,locked:Boolean):PhotoDocument {
    if(layers().none { it.key==key })return this
    return copy(lockedLayers=if(locked)lockedLayers+key else lockedLayers-key)
}
internal fun PhotoDocument.setLayerVisibility(key:String,visible:Boolean):PhotoDocument {
    if(isLayerLockedByParent(key))return this
    val layer=layers().firstOrNull { it.key==key } ?: return this
    return when(layer) {
        is PhotoLayer.Group -> copy(groups=groups.map { if(it.id==layer.value.id)it.copy(visible=visible)else it })
        is PhotoLayer.Adjustment -> copy(adjustmentLayers=adjustmentLayers.map { if(it.id==layer.value.id)it.copy(visible=visible)else it })
        is PhotoLayer.Image -> copy(imageLayers=imageLayers.map { if(it.id==layer.value.id)it.copy(visible=visible)else it })
        is PhotoLayer.Stroke -> copy(strokes=strokes.map { if(it.id==layer.value.id)it.copy(visible=visible)else it })
        is PhotoLayer.Text -> copy(texts=texts.map { if(it.id==layer.value.id)it.copy(visible=visible)else it })
    }
}
internal fun PhotoDocument.setLayerMask(key:String,mask:PhotoLayerMask?):PhotoDocument {
    if(isLayerLocked(key) || layers().none { it.key==key })return this
    return copy(layerMasks=if(mask==null)layerMasks-key else layerMasks+(key to mask))
}

/** 指定レイヤーの非破壊レイヤースタイルを更新または解除する。 */
internal fun PhotoDocument.setLayerEffects(key: String, style: PhotoLayerEffectStyle?): PhotoDocument {
    if (isLayerLocked(key) || layers().none { it.key == key }) return this
    val next = if (style == null || style.isIdentity) layerEffects - key else layerEffects + (key to style)
    return copy(layerEffects = next)
}

internal fun PhotoDocument.updateLayer(layer: PhotoLayer): PhotoDocument {
    if(isLayerLocked(layer.key))return this
    return when (layer) {
        is PhotoLayer.Group -> copy(groups=groups.map { if(it.id==layer.value.id)layer.value else it })
        is PhotoLayer.Adjustment -> copy(adjustmentLayers = adjustmentLayers.map { if(it.id==layer.value.id)layer.value else it })
        is PhotoLayer.Image -> copy(imageLayers = imageLayers.map { if (it.id == layer.value.id) layer.value else it })
        is PhotoLayer.Stroke -> copy(strokes = strokes.map { if (it.id == layer.value.id) layer.value else it })
        is PhotoLayer.Text -> copy(texts = texts.map { if (it.id == layer.value.id) layer.value else it })
    }
}

internal fun PhotoDocument.styleLayer(layer: PhotoLayer, visible: Boolean = layer.visible,
    opacity: Float = layer.opacity, blend: PhotoBlendMode = layer.blend): PhotoDocument = updateLayer(when (layer) {
    is PhotoLayer.Group -> PhotoLayer.Group(layer.value.copy(visible=visible,opacity=opacity,blend=blend))
    is PhotoLayer.Adjustment -> PhotoLayer.Adjustment(layer.value.copy(visible=visible,opacity=opacity,blend=blend))
    is PhotoLayer.Image -> PhotoLayer.Image(layer.value.copy(visible = visible, opacity = opacity, blend = blend))
    is PhotoLayer.Stroke -> PhotoLayer.Stroke(layer.value.copy(visible = visible, opacity = opacity, blend = blend))
    is PhotoLayer.Text -> PhotoLayer.Text(layer.value.copy(visible = visible, opacity = opacity, blend = blend))
})

internal fun PhotoDocument.moveLayer(key: String, delta: Int): PhotoDocument {
    if(isLayerLocked(key))return this
    val keys = layers().map { it.key }.toMutableList()
    val siblings=childrenOf(parentGroups[key]).map { it.key }
    val index = siblings.indexOf(key)
    if (index < 0) return this
    val target = (index + delta).coerceIn(0, siblings.lastIndex)
    if(target==index)return this
    if(siblings.subList(minOf(index,target),maxOf(index,target)+1).any { it!=key && isLayerLocked(it) })return this
    keys.remove(key)
    keys.add(keys.indexOf(siblings[target])+(if(target>index)1 else 0),key)
    return copy(layerOrder = keys)
}

internal fun PhotoDocument.removeLayer(layer: PhotoLayer): PhotoDocument {
    val removed=descendantKeys(layer.key)+layer.key
    if(isLayerLocked(layer.key) || removed.any { isLayerLocked(it) })return this
    return copy(imageLayers=imageLayers.filterNot { "image:${it.id}" in removed },strokes=strokes.filterNot { "stroke:${it.id}" in removed },
        texts=texts.filterNot { "text:${it.id}" in removed },adjustmentLayers=adjustmentLayers.filterNot { "adjustment:${it.id}" in removed },
        groups=groups.filterNot { "group:${it.id}" in removed },parentGroups=parentGroups.filterNot { it.key in removed || it.value in removed },
        layerOrder=layers().map { it.key }.filterNot { it in removed },layerMasks=layerMasks-removed,layerEffects=layerEffects-removed,clippedLayers=clippingKeysAfterRemoval(layer.key)-removed,
        lockedLayers=lockedLayers-removed)
}

internal fun PhotoDocument.canDuplicate(layer: PhotoLayer): Boolean {
    if(isLayerLocked(layer.key) || descendantKeys(layer.key).any { isLayerLocked(it) })return false
    return when (layer) {
        is PhotoLayer.Group -> canDuplicateGroup(layer.key)
        is PhotoLayer.Adjustment -> adjustmentLayers.size<16
        is PhotoLayer.Image -> imageLayers.size < 8
        is PhotoLayer.Stroke -> strokes.size < 10000
        is PhotoLayer.Text -> texts.size < 1000
    }
}

internal fun PhotoDocument.duplicateLayer(layer: PhotoLayer): PhotoDocument {
    if (!canDuplicate(layer)) return this
    if(layer is PhotoLayer.Group)return duplicateGroup(layer.key)
    val id = java.util.UUID.randomUUID().toString()
    val (updated, key) = when (layer) {
        is PhotoLayer.Group -> error("グループ複製は子階層と一緒に処理します")
        is PhotoLayer.Adjustment -> copy(adjustmentLayers=adjustmentLayers+layer.value.copy(id=id)) to "adjustment:$id"
        is PhotoLayer.Image -> copy(imageLayers = imageLayers + layer.value.copy(id = id)) to "image:$id"
        is PhotoLayer.Stroke -> copy(strokes = strokes + layer.value.copy(id = id)) to "stroke:$id"
        is PhotoLayer.Text -> copy(texts = texts + layer.value.copy(id = id)) to "text:$id"
    }
    val keys = layers().map { it.key }.toMutableList()
    keys.add(keys.indexOf(layer.key) + 1, key)
    return updated.copy(layerOrder = keys, layerMasks=layerMasks[layer.key]?.let { layerMasks+(key to it) } ?: layerMasks,
        layerEffects = layerEffects[layer.key]?.let { layerEffects + (key to it) } ?: layerEffects,
        clippedLayers=if(layer.key in clippedLayers)clippedLayers+key else clippedLayers,
        parentGroups=parentGroups[layer.key]?.let { parentGroups+(key to it) } ?: parentGroups)
}
internal fun PhotoDocument.appendStroke(value: PhotoStroke) = copy(strokes = strokes + value,
    layerOrder = layers().map { it.key } + "stroke:${value.id}")

/** 描画開始時の一般選択を新しい筆跡のマスクとして保持し、後の選択変更では描画結果を変えない。 */
internal fun PhotoDocument.appendSelectedStroke(value:PhotoStroke):PhotoDocument {
    val selected=selectionMask ?: selection?.let { PhotoLayerMask(it) }
    val next=appendStroke(value)
    return if(selected==null)next else next.copy(layerMasks=next.layerMasks+("stroke:${value.id}" to selected))
}
/** 確定選択を独立したマスクとして保持する色塗りレイヤーを追加する。 */
internal fun PhotoDocument.appendSelectedColorFill(color:Int):PhotoDocument {
    require(selectionMask!=null || selection!=null) { "塗りつぶす選択範囲がありません" }
    require(strokes.size<10000) { "描画レイヤーは10000件までです" }
    return appendSelectedStroke(PhotoStroke(emptyList(),0f,color,colorFill=true))
}
internal fun PhotoDocument.appendText(value: PhotoText) = copy(texts = texts + value,
    layerOrder = layers().map { it.key } + "text:${value.id}")
internal fun PhotoDocument.appendImage(value: PhotoImageLayer) = copy(imageLayers = imageLayers + value,
    layerOrder = layers().map { it.key } + "image:${value.id}")

internal fun PhotoDocument.appendAdjustment(value: PhotoAdjustmentLayer) = copy(adjustmentLayers=adjustmentLayers+value,
    layerOrder=layers().map { it.key }+"adjustment:${value.id}")

/** 複数選択したレイヤーの重なり順を相対順序を保ったまま一括移動する。 */
internal fun PhotoDocument.moveLayers(keys: Set<String>, delta: Int): PhotoDocument {
    if (delta == 0 || keys.isEmpty()) return this
    val direction = if (delta > 0) 1 else -1
    val stepCount = kotlin.math.abs(delta.toLong()).coerceAtMost(layers().size.toLong()).toInt()
    var updated = this
    repeat(stepCount) {
        val previous = updated
        val ordered = previous.layers().map { it.key }.filter { it in keys && !previous.isLayerLocked(it) }
        val iteration = if (direction > 0) ordered.asReversed() else ordered
        for (key in iteration) {
            val siblings = updated.childrenOf(updated.parentGroups[key]).map { it.key }
            val position = siblings.indexOf(key)
            if (position < 0) continue
            val neighbor = siblings.getOrNull(position + direction) ?: continue
            // 端に当たった選択レイヤーを別の選択レイヤーが追い越さないようにする。
            if (neighbor !in keys) updated = updated.moveLayer(key, direction)
        }
        if (updated === previous) return updated
    }
    return updated
}

/**
 * 指定レイヤー群をラスタライズ済みの単一画像レイヤーへ置き換える（下のレイヤーと結合／表示レイヤーを結合／ラスタライズ共通）。
 */
internal fun PhotoDocument.replaceLayersWithFlattened(
    removedKeys: Set<String>,
    flattenedLayer: PhotoImageLayer,
    insertIndexHint: Int? = null,
    parentGroupKey: String? = null,
): PhotoDocument {
    val allRemoved = removedKeys + removedKeys.flatMap { descendantKeys(it) }
    val existingOrder = layers().map { it.key }
    val firstRemovedIdx = existingOrder.indexOfFirst { it in allRemoved }
    val insertPos = insertIndexHint ?: if (firstRemovedIdx >= 0) firstRemovedIdx else existingOrder.size
    val newKey = "image:${flattenedLayer.id}"
    val remainingOrder = existingOrder.filterNot { it in allRemoved }.toMutableList()
    remainingOrder.add(insertPos.coerceIn(0, remainingOrder.size), newKey)
    val nextParentGroups = parentGroups.filterNot { it.key in allRemoved || it.value in allRemoved }
        .let { if (parentGroupKey != null && parentGroupKey !in allRemoved) it + (newKey to parentGroupKey) else it }
    return copy(
        imageLayers = imageLayers.filterNot { "image:${it.id}" in allRemoved } + flattenedLayer,
        strokes = strokes.filterNot { "stroke:${it.id}" in allRemoved },
        texts = texts.filterNot { "text:${it.id}" in allRemoved },
        adjustmentLayers = adjustmentLayers.filterNot { "adjustment:${it.id}" in allRemoved },
        groups = groups.filterNot { "group:${it.id}" in allRemoved },
        parentGroups = nextParentGroups,
        layerOrder = remainingOrder,
        layerMasks = layerMasks - allRemoved,
        layerEffects = layerEffects - allRemoved,
        clippedLayers = clippedLayers - allRemoved,
        lockedLayers = lockedLayers - allRemoved,
    )
}
