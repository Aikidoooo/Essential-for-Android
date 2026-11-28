package jp.essential.app.feature.fastedit

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun FilmFreezeSheet(initialDuration:Long,onCancel:()->Unit,onApply:(Long)->Unit) {
    var duration by remember { mutableLongStateOf(initialDuration) }
    EditorToolSheet(onDismissRequest=onCancel) {
        Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            EditorPanelTitle("フリーズ")
            PhotoAdjustmentControl("長さ",filmTime(duration),duration.toFloat(),100f..30000f,"film-freeze-duration") { duration=it.toLong().coerceIn(100,30000) }
            EditorPanelActions(onCancel,{onApply(duration)},"film-freeze-apply")
        }
    }
}
