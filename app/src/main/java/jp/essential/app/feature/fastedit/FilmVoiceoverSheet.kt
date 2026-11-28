package jp.essential.app.feature.fastedit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun FilmVoiceoverSheet(
    countdown: Int,
    recording: Boolean,
    working: Boolean,
    level: Float,
    error: String?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
) {
    EditorToolSheet(onDismissRequest = onCancel) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            EditorPanelTitle("ボイスオーバー")
            Canvas(Modifier.fillMaxWidth().height(56.dp).testTag("film-voiceover-meter")) {
                val count = 24
                val gap = size.width / (count * 2f)
                val barWidth = gap
                val activeBars = (level.coerceIn(0f, 1f) * count).toInt()
                repeat(count) { index ->
                    val x = gap / 2f + index * gap * 2f
                    val strength = if (recording) ((index + activeBars) % 7 + 2) / 9f else .08f
                    val height = size.height * (.12f + strength * .88f)
                    drawRoundRect(
                        color = if (recording && index < activeBars) Color(0xFF72D9C2) else Color.White.copy(alpha = .24f),
                        topLeft = androidx.compose.ui.geometry.Offset(x, (size.height - height) / 2f),
                        size = androidx.compose.ui.geometry.Size(barWidth, height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth)
                    )
                }
            }
            when {
                countdown > 0 -> Text(countdown.toString(), fontSize = 48.sp, modifier = Modifier.testTag("film-voiceover-countdown"))
                recording -> Text("録音中", modifier = Modifier.testTag("film-voiceover-recording"))
                else -> Spacer(Modifier.height(26.dp))
            }
            Button(
                onClick = if (recording) onStop else onStart,
                enabled = !working && countdown == 0,
                modifier = Modifier.size(84.dp).testTag("film-voiceover-record"),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = if (recording) Color(0xFFE8F0EE) else Color(0xFFE53935),
                    contentColor = if (recording) Color(0xFF16211F) else Color.White)
            ) { Text(if (recording) "■" else "●", fontSize = 28.sp) }
            if (error != null) Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("film-voiceover-error"))
            TextButton(onClick = onCancel, enabled = !working, modifier = Modifier.testTag("film-voiceover-cancel")) { Text("キャンセル") }
        }
    }
}
