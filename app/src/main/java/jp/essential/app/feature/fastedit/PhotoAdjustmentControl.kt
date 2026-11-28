package jp.essential.app.feature.fastedit

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

@Composable
internal fun PhotoAdjustmentControl(label: String, formatted: String, value: Float, range: ClosedFloatingPointRange<Float>,
    tag: String, onValueChangeFinished:(()->Unit)?=null,onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), fontSize = 13.sp)
            Text(formatted, color = Color(0xFFD1DFFF), fontSize = 13.sp, style = TextStyle(fontFeatureSettings = "tnum"))
        }
        Slider(value, onChange, valueRange = range,onValueChangeFinished=onValueChangeFinished, modifier = Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = label })
    }
}
