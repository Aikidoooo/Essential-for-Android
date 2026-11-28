package jp.essential.app.feature.fastedit

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

/** 保存・削除を固定し、保存色だけを横スクロールする。 */
@Composable
internal fun PhotoSwatchStrip(colors:List<Int>,selected:Int,enabled:Boolean,onSelect:(Int)->Unit,onSave:()->Unit,onRemove:()->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        TextButton(onClick=onSave,enabled=enabled,modifier=Modifier.testTag("photo-swatch-save").semantics { contentDescription="色を保存" }) { Text("＋") }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            colors.forEach { color -> key(color) {
                val interaction=remember { MutableInteractionSource() }
                Box(Modifier.padding(3.dp).size(38.dp).editorPressMotion(interaction,label="保存色の押下").clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF737783)).background(Color(color))
                    .border(if(color==selected)2.dp else 1.dp,if(color==selected)Color.White else Color.Gray,RoundedCornerShape(10.dp))
                    .clickable(interactionSource=interaction,indication=androidx.compose.foundation.LocalIndication.current,role=Role.Button) { onSelect(color) }
                    .testTag("photo-swatch-${photoColorHex(color)}").semantics { contentDescription="保存色 ${photoColorHex(color)}";this.selected=color==selected })
            } }
        }
        TextButton(onClick=onRemove,enabled=enabled && selected in colors,modifier=Modifier.testTag("photo-swatch-remove").semantics { contentDescription="選択色を削除" }) { Text("−") }
    }
}
