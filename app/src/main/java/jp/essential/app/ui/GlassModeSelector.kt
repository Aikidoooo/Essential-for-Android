package jp.essential.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.theme.LocalEssentialDark

/** スキャナーと楽器選択で同じガラス背景・選択位置・押下フィードバックを使う。 */
@Composable
internal fun GlassModeSelector(labels: List<String>, tags: List<String>, selectedIndex: Int,
    position: Float, onSelected: (Int) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    alwaysLightContent: Boolean = false) {
    val haptics = LocalHapticFeedback.current
    val dark = LocalEssentialDark.current
    val useLightText = dark || alwaysLightContent
    val pillTint = if (useLightText) {
        if (dark) LiquidGlassStyle.darkFrostColor else Color.White
    } else {
        Color.White
    }
    Box(modifier.height(52.dp).liquidGlass(CircleShape)) {
        Canvas(Modifier.matchParentSize()) {
            val inset = 3.dp.toPx()
            val width = size.width / labels.size - inset * 2
            val height = size.height - inset * 2
            val left = size.width / labels.size * position + inset
            val radius = CornerRadius(height / 2)
            val pillBrush = if (useLightText) {
                Brush.linearGradient(listOf(pillTint.copy(alpha = .20f),
                    pillTint.copy(alpha = .27f), pillTint.copy(alpha = .16f)),
                    Offset(left, inset), Offset(left + width, inset + height))
            } else {
                Brush.linearGradient(listOf(pillTint.copy(alpha = .88f),
                    pillTint.copy(alpha = .94f), pillTint.copy(alpha = .82f)),
                    Offset(left, inset), Offset(left + width, inset + height))
            }
            drawRoundRect(pillBrush, Offset(left, inset), Size(width, height), radius)
            drawRoundRect(
                if (useLightText) Color.White.copy(alpha = .34f) else Color(0xFF0F172A).copy(alpha = .12f),
                Offset(left, inset), Size(width, height),
                radius, style = Stroke(1.0.dp.toPx()))
        }
        Row(Modifier.fillMaxSize().padding(3.dp)) {
            labels.forEachIndexed { index, label ->
                val interaction = remember { MutableInteractionSource() }
                val itemContentColor = when {
                    useLightText && selectedIndex == index -> Color(0xFFFFEB86)
                    useLightText -> Color.White
                    selectedIndex == index -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Surface(onClick = {
                    if (selectedIndex != index) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelected(index)
                    }
                }, enabled = enabled, color = Color.Transparent, interactionSource = interaction,
                    contentColor = itemContentColor,
                    shape = CircleShape, modifier = Modifier.weight(1f).testTag(tags[index])
                        .semantics { selected = selectedIndex == index; role = Role.Tab }) {
                    Box(Modifier.fillMaxWidth().height(46.dp).clip(CircleShape).glassPressHighlight(interaction), contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                            modifier = Modifier.graphicsLayer {
                                val selection = (1f - kotlin.math.abs(position - index)).coerceIn(0f, 1f)
                                scaleX = 1f + selection * .04f
                                scaleY = scaleX
                            })
                    }
                }
            }
        }
    }
}
