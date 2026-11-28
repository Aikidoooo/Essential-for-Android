package jp.essential.app.feature.fastedit

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** 移動先は循環や深さ超過にならない階層だけ提示する。 */
@Composable
internal fun PhotoLayerParentControls(document:PhotoDocument,layer:PhotoLayer,canvasAspect:Float,onChange:(PhotoDocument)->Unit) {
    if(document.groups.isEmpty())return
    val destinations=remember(document,layer.key,canvasAspect) { document.layerRows(emptySet()).filterIsInstance<PhotoLayer.Group>().filter { document.canMoveLayerToGroup(layer.key,it.key,canvasAspect) } }
    val canMoveToRoot=document.canMoveLayerToGroup(layer.key,null,canvasAspect)
    if(destinations.isEmpty() && !canMoveToRoot)return
    var expanded by remember(layer.key) { mutableStateOf(false) }
    val parent=document.groups.firstOrNull { "group:${it.id}"==document.parentGroups[layer.key] }
    Box {
        TextButton(onClick={expanded=true},modifier=Modifier.testTag("photo-layer-parent")) { Text((parent?.name ?: "最上位")+" ▾") }
        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false},modifier=Modifier.heightIn(max=320.dp)) {
            if(canMoveToRoot)DropdownMenuItem(text={Text("最上位")},onClick={expanded=false;onChange(document.moveLayerToGroup(layer.key,null,canvasAspect))},
                modifier=Modifier.testTag("photo-parent-root"))
            destinations.forEach { group ->
                DropdownMenuItem(text={Text("　".repeat(document.layerDepth(group.key))+group.value.name)},
                    onClick={expanded=false;onChange(document.moveLayerToGroup(layer.key,group.key,canvasAspect))},modifier=Modifier.testTag("photo-parent-${group.value.id}"))
            }
        }
    }
}
