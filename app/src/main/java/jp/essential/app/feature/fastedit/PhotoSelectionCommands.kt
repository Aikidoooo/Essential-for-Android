package jp.essential.app.feature.fastedit

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal enum class PhotoSelectionCommand { All, Clear, Invert }
internal enum class PhotoSelectionMergeMode(val label:String,val operation:PhotoMaskOperation?) {
    Replace("選択を置換",null),
    Add("選択に追加",PhotoMaskOperation.Add),
    Subtract("選択から減算",PhotoMaskOperation.Subtract),
    Intersect("選択と交差",PhotoMaskOperation.Intersect)
}

/** 選択プレビューの1画素を、最終coverageと4近傍から作る。 */
internal fun photoSelectionOutlinePixel(alpha:Int,left:Int,right:Int,top:Int,bottom:Int):Int {
    val selected=alpha>=128
    val edge=selected && (left<128 || right<128 || top<128 || bottom<128)
    return when {
        edge -> (232 shl 24) or (116 shl 16) or (174 shl 8) or 255
        selected -> (24 shl 24) or (74 shl 16) or (142 shl 8) or 255
        else -> 0
    }
}

/** 変形した親階層を含むマスクを、現在の姿勢で一般選択へ移せるか判定する。 */
internal fun PhotoDocument.canLoadLayerMaskAsSelection(layerKey:String,aspect:Float=1f):Boolean {
    if(!aspect.isFinite() || aspect<=0f)return false
    val layer=layers().firstOrNull { it.key==layerKey } ?: return false
    val mask=layerMasks[layerKey] ?: return false
    if(!mask.enabled)return false
    var parent=parentGroups[layerKey]
    val visited=mutableSetOf<String>()
    while(parent!=null) {
        if(!visited.add(parent) || visited.size>8)return false
        val group=groups.firstOrNull { "group:${it.id}"==parent } ?: return false
        parent=parentGroups[parent]
    }
    return true
}

/** レイヤーと親グループの現在の姿勢を固定してマスクを一般選択へ読み込む。 */
internal fun PhotoDocument.loadLayerMaskAsSelection(layerKey:String,aspect:Float=1f):PhotoDocument? {
    if(!canLoadLayerMaskAsSelection(layerKey,aspect))return null
    val layer=layers().firstOrNull { it.key==layerKey } ?: return null
    val mask=layerMasks.getValue(layerKey)
    val parent=parentPlane(layerKey,aspect)
    val hasTransformedParent=parent!=PhotoPlane.Identity
    val current=layer.maskTransform(aspect)
    val frozen=when {
        mask.linked && hasTransformedParent -> mask.withLink(false,photoMaskTransform(parent*(current?.matrix(aspect) ?: PhotoPlane.Identity)),aspect)
        mask.linked && current!=null -> mask.withLink(false,current,aspect)
        hasTransformedParent -> {
            val origin=mask.origin ?: photoMaskTransform(PhotoPlane.Identity)
            val localPose=mask.pose?.matrix(aspect) ?: PhotoPlane.Identity
            mask.copy(linked=false,origin=origin,pose=photoMaskTransform(parent*localPose))
        }
        else -> mask.copy(linked=false)
    }
    return copy(selection=null,selectionMask=frozen).preservePhotoEditRegionsFrom(this)
}

private fun photoMaskTransform(plane:PhotoPlane)=PhotoMaskTransform(.5f,.5f,1f,0f,plane)

/** 表示中・非クリッピング階層の親グループを、子から外側の順に返す。 */
internal fun PhotoDocument.visibleUnclippedParentGroups(layerKey:String):List<PhotoLayerGroup>? {
    val ancestors=mutableListOf<PhotoLayerGroup>()
    val visited=mutableSetOf<String>()
    var parent=parentGroups[layerKey]
    while(parent!=null) {
        if(!visited.add(parent) || visited.size>8)return null
        val group=groups.firstOrNull { "group:"+"${it.id}"==parent } ?: return null
        if(!group.visible || group.opacity<=0f || parent in clippedLayers)return null
        ancestors.add(group)
        parent=parentGroups[parent]
    }
    return ancestors
}

/** 画像自身の保存alphaと親階層を一般選択へ読み込めるか判定する。 */
internal fun PhotoDocument.imageAlphaSelectionAncestorGroups(layerKey:String):List<PhotoLayerGroup>? {
    val layer=layers().firstOrNull { it.key==layerKey } as? PhotoLayer.Image ?: return null
    if(layer.opacity<=0f)return null
    val ancestors=visibleUnclippedParentGroups(layerKey) ?: return null
    return ancestors
}

internal fun PhotoDocument.canLoadImageLayerAlphaAsSelection(layerKey:String):Boolean =
    imageAlphaSelectionAncestorGroups(layerKey)!=null

/** 画像レイヤーalphaを一般選択へ設定し、確定済み補正／切り抜き範囲を保持する。 */
internal fun PhotoDocument.loadImageLayerAlphaAsSelection(layerKey:String,raster:PhotoRasterAlpha):PhotoDocument? {
    if(!canLoadImageLayerAlphaAsSelection(layerKey))return null
    return copy(selection=null,selectionMask=PhotoLayerMask(rasterAlpha=raster)).preservePhotoEditRegionsFrom(this)
}

/** 選択は元画像座標で保持する。解除は選択なし、全選択は全画像、反転は最終coverageの補集合。 */
internal fun PhotoDocument.applyPhotoSelection(command:PhotoSelectionCommand):PhotoDocument {
    val next=when(command) {
        PhotoSelectionCommand.Clear -> copy(selection=null,selectionMask=null)
        PhotoSelectionCommand.All -> copy(selection=null,selectionMask=PhotoLayerMask())
        PhotoSelectionCommand.Invert -> {
            val shape=selectionMask ?: selection?.let { PhotoLayerMask(it) } ?: return this
            val inverse=if(shape.enabled)shape.copy(outputInverted=!shape.outputInverted) else PhotoLayerMask(inverted=true)
            copy(selection=null,selectionMask=inverse)
        }
    }
    return next.preservePhotoEditRegionsFrom(this)
}

@Composable
internal fun PhotoSelectionCommands(document:PhotoDocument,enabled:Boolean,onColorFill:()->Unit={},onCommand:(PhotoSelectionCommand)->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp).editorGlass(18)) {
        for(command in PhotoSelectionCommand.entries) {
            val interaction=remember(command) { MutableInteractionSource() }
            TextButton(onClick={onCommand(command)},enabled=enabled && (command==PhotoSelectionCommand.All || document.selection!=null || document.selectionMask!=null),
                interactionSource=interaction,modifier=Modifier.weight(1f).testTag("photo-selection-${command.name.lowercase()}").editorPressMotion(interaction,label="選択操作の押下")) {
                Text(when(command) { PhotoSelectionCommand.All->"全選択";PhotoSelectionCommand.Clear->"選択解除";PhotoSelectionCommand.Invert->"反転" })
            }
        }
        val hasSelection=document.selection!=null || document.selectionMask!=null
        TextButton(onClick=onColorFill,enabled=enabled && hasSelection && document.strokes.size<10000,
            modifier=Modifier.weight(1f).testTag("photo-selection-color-fill")) { Text("塗りつぶし") }
    }
}
