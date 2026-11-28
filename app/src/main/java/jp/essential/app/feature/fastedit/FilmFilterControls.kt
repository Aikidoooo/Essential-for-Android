package jp.essential.app.feature.fastedit

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun FilmFilterControls(settings: FastEditSettings, testTagPrefix: String, onChange: (FastEditSettings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).testTag("$testTagPrefix-presets"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilmFilterPreset.entries.forEach { preset ->
                FilterChip(
                    selected = settings.filterPreset == preset,
                    onClick = {
                        val intensity = when {
                            preset == FilmFilterPreset.Original -> 0f
                            preset == settings.filterPreset -> settings.filterIntensity
                            else -> 100f
                        }
                        onChange(settings.copy(filterPreset = preset, filterIntensity = intensity))
                    },
                    label = { Text(preset.label) },
                    modifier = Modifier.testTag("$testTagPrefix-${preset.name}"),
                )
            }
        }
        if (settings.filterPreset != FilmFilterPreset.Original) {
            PhotoAdjustmentControl(
                "強さ",
                "${settings.filterIntensity.roundToInt()}%",
                settings.filterIntensity,
                0f..100f,
                "$testTagPrefix-intensity",
            ) { onChange(settings.copy(filterIntensity = it)) }
        }
    }
}
