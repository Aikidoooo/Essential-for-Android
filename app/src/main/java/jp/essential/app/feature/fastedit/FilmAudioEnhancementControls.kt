package jp.essential.app.feature.fastedit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlin.math.roundToInt

@Composable
internal fun FilmAudioEnhancementControls(
    value: FilmAudioEnhancement,
    tag: String,
    onChange: (FilmAudioEnhancement) -> Unit,
    onCommit: () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().testTag("$tag-toggle-row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("音声を強調")
        Switch(
            checked = value.enabled,
            onCheckedChange = { onChange(value.copy(enabled = it)); onCommit() },
            modifier = Modifier.testTag("$tag-toggle"),
        )
    }
    if (value.enabled) {
        Text("明瞭さ ${(value.clarity * 100).roundToInt()}%")
        Slider(
            value = value.clarity,
            onValueChange = { onChange(value.copy(clarity = it)) },
            onValueChangeFinished = onCommit,
            valueRange = 0f..1f,
            modifier = Modifier.testTag("$tag-clarity"),
        )
        Text("ノイズ低減 ${(value.noiseReduction * 100).roundToInt()}%")
        Slider(
            value = value.noiseReduction,
            onValueChange = { onChange(value.copy(noiseReduction = it)) },
            onValueChangeFinished = onCommit,
            valueRange = 0f..1f,
            modifier = Modifier.testTag("$tag-noise-reduction"),
        )
    }
}
