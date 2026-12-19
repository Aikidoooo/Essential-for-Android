package jp.essential.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import kotlin.math.sin

@Composable
internal fun EssentialBubblyProgressBar(
    progress: Float? = null,
    modifier: Modifier = Modifier,
) {
    val phase = rememberDecorativePhase(2200)
    val indeterminate = if (progress == null) rememberDecorativePhase(1050, .18f, .88f, RepeatMode.Reverse) else null
    BubblyRail(fraction = { (progress ?: indeterminate!!.value).coerceIn(0f, 1f) },
        phase = phase, modifier = modifier.height(28.dp))
}

@Composable
private fun BubblyRail(
    fraction: () -> Float,
    phase: androidx.compose.runtime.State<Float>,
    modifier: Modifier,
) {
    val bubbles = remember {
        listOf(0.04f to 0.16f, 0.18f to 0.10f, 0.31f to 0.13f, 0.47f to 0.08f, 0.63f to 0.12f, 0.78f to 0.07f, 0.92f to 0.11f)
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val railHeight = 28.dp
        Box(
            modifier = Modifier.fillMaxWidth().height(railHeight)
                .clip(RoundedCornerShape(railHeight / 2))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.74f)),
        ) {
            val fillColor = MaterialTheme.colorScheme.primary
            Box(
                modifier = Modifier.fillMaxHeight().fillMaxWidth()
                    .drawBehind { drawRect(fillColor, size = Size(size.width * fraction(), size.height)) },
            )
            Canvas(Modifier.fillMaxSize()) {
                clipRect(right = size.width * fraction()) {
                    bubbles.forEachIndexed { index, (offset, sizeFactor) ->
                        val travel = (phase.value + offset) % 1f
                        val x = size.width * (1f - travel)
                        val wave = sin(travel * Math.PI * 2.0 + index * 1.7).toFloat()
                        val radius = size.height * (sizeFactor + sin(travel * Math.PI * 2.0 + index).toFloat() * 0.025f)
                        val alpha = (0.16f + (1f - travel) * 0.38f).coerceIn(0f, 0.58f)
                        drawCircle(Color.White.copy(alpha = alpha), radius.coerceAtLeast(1f), androidx.compose.ui.geometry.Offset(x, size.height * (0.5f + wave * 0.18f)))
                    }
                }
            }
        }
    }
}
