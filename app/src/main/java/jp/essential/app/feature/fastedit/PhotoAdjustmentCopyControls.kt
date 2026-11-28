package jp.essential.app.feature.fastedit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun PhotoAdjustmentCopyControls(source:PhotoDocument,available:Set<PhotoAdjustmentCopyGroup>,selected:Set<PhotoAdjustmentCopyGroup>,
    onSelectedChange:(Set<PhotoAdjustmentCopyGroup>)->Unit,prefix:String) {
    val modified=PhotoAdjustmentCopy.modifiedGroups(source).intersect(available)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf("すべて" to available,"変更済み" to modified,"標準" to PhotoAdjustmentCopy.defaultGroups.intersect(available),"なし" to emptySet()).forEachIndexed { index,(label,groups) ->
            FilterChip(selected=selected==groups,onClick={onSelectedChange(groups)},label={Text(label)},modifier=Modifier.testTag("$prefix-preset-$index"))
        }
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(2.dp)) {
        PhotoAdjustmentCopyGroup.entries.filter { it in available }.forEach { group ->
            val checked=group in selected
            Row(Modifier.fillMaxWidth().clickable { onSelectedChange(if(checked)selected-group else selected+group)
                }.testTag("$prefix-group-${group.name}"),verticalAlignment=Alignment.CenterVertically) {
                Checkbox(checked=checked,onCheckedChange={enabled -> onSelectedChange(if(enabled)selected+group else selected-group)})
                Text(group.label,Modifier.padding(start=8.dp))
            }
        }
    }
}
