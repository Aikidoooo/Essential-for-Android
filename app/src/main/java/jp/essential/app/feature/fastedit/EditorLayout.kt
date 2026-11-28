package jp.essential.app.feature.fastedit

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 機能の数やラベルの長さに関係なく、中心軸と左右の占有幅を揃える。 */
@Composable
internal fun RowScope.EditorHeaderSlot(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.weight(1f).heightIn(min = 48.dp), contentAlignment = Alignment.Center, content = content)
}

@Composable
internal fun EditorPanelTitle(title: String) {
    Text(title, Modifier.fillMaxWidth().testTag("editor-panel-title"), textAlign = TextAlign.Center, fontSize = 18.sp)
}

@Composable
internal fun EditorPanelActions(onCancel: () -> Unit, onApply: () -> Unit, applyTag: String, enabled: Boolean = true, applyLabel: String = "適用",cancelTag:String="editor-cancel") {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(48.dp).testTag(cancelTag)) { Text("キャンセル") }
        Button(onClick = onApply, enabled = enabled, modifier = Modifier.weight(1f).height(48.dp).testTag(applyTag)) { Text(applyLabel) }
    }
}
