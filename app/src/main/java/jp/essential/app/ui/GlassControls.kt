package jp.essential.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.theme.LocalEssentialDark

/** 操作のセマンティクスとクリック領域はMaterialに任せ、表面だけをガラスで描く。 */
@Composable
internal fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = null,
    border: androidx.compose.foundation.BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) .98f else 1f, spring(stiffness = 560f), label = "ガラスボタン")
    val tint = colors.containerColor
    val dark = LocalEssentialDark.current
    val filledColors = if (enabled && tint == ButtonDefaults.buttonColors().containerColor) {
        colors.copy(
            containerColor = if (dark) LiquidGlassStyle.activeCeramicContainer else tint.copy(alpha = 0.96f),
            contentColor = if (dark) LiquidGlassStyle.activeCeramicContent else Color.White,
        )
    } else if (!enabled && !dark) {
        colors.copy(
            disabledContainerColor = Color(0xFF0F172A).copy(alpha = 0.08f),
            disabledContentColor = Color(0xFF0F141C).copy(alpha = 0.44f),
        )
    } else {
        colors.copy(containerColor = tint.copy(alpha = tint.alpha * .92f))
    }
    androidx.compose.material3.Button(
        onClick = onClick,
        // タップ領域(48.dp)とボタン内側の塗りを同一サイズに揃え、外側のLiquid Glass枠だけが浮いて二重に見える現象を防ぐ。
        modifier = modifier
            .defaultMinSize(minWidth = ButtonDefaults.MinWidth, minHeight = 48.dp)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .liquidGlass(shape, drawRimOnTop = true)
            .glassPressHighlight(source),
        enabled = enabled,
        shape = shape,
        colors = filledColors,
        elevation = elevation,
        border = border,
        contentPadding = contentPadding,
        interactionSource = source,
        content = content,
    )
}

@Composable
internal fun GlassOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.outlinedShape,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    elevation: ButtonElevation? = null,
    border: androidx.compose.foundation.BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = GlassButton(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)

@Composable
internal fun GlassFilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.filledTonalShape,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    elevation: ButtonElevation? = null,
    border: androidx.compose.foundation.BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = GlassButton(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)

/** 円形の小さな操作でもタップ領域と無効状態を維持する。 */
@Composable
internal fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) .97f else 1f, spring(stiffness = 560f), label = "ガラスアイコン")
    androidx.compose.material3.IconButton(
        onClick = onClick,
        modifier = modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .liquidGlass(CircleShape, sampleBackdrop = false)
            .glassPressHighlight(source),
        enabled = enabled,
        interactionSource = source,
        content = content,
    )
}

@Composable
internal fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    thumbContent: (@Composable () -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val palette = MaterialTheme.colorScheme
    val dark = LocalEssentialDark.current
    val thumb = if (dark) Color(0xFFCED6E6) else Color.White
    androidx.compose.material3.Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        interactionSource = source,
        colors = SwitchDefaults.colors(
            checkedThumbColor = thumb,
            uncheckedThumbColor = thumb,
            checkedIconColor = if (dark) palette.onPrimary else palette.primary,
            uncheckedIconColor = palette.onSurfaceVariant,
            checkedTrackColor = palette.primary.copy(alpha = .88f),
            uncheckedTrackColor = if (dark) Color.White.copy(alpha = .16f) else palette.onSurface.copy(alpha = .14f),
            uncheckedBorderColor = if (dark) Color.White.copy(alpha = .28f) else palette.onSurface.copy(alpha = .24f),
        ),
        thumbContent = if (enabled) {
            { GlassThumb(pressed, Modifier.size(22.dp), thumbContent) }
        } else thumbContent,
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val dragged by source.collectIsDraggedAsState()
    val dark = LocalEssentialDark.current
    val palette = MaterialTheme.colorScheme
    val colors = SliderDefaults.colors(
        activeTrackColor = palette.primary.copy(alpha = .90f),
        inactiveTrackColor = if (dark) Color.White.copy(alpha = .16f) else palette.onSurface.copy(alpha = .14f),
    )
    androidx.compose.material3.Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        colors = colors,
        interactionSource = source,
        thumb = {
            GlassThumb(pressed || dragged, Modifier.size(width = 30.dp, height = 22.dp))
        },
        track = { sliderState ->
            val span = (sliderState.valueRange.endInclusive - sliderState.valueRange.start).coerceAtLeast(1e-5f)
            val fraction = ((sliderState.value - sliderState.valueRange.start) / span).coerceIn(0f, 1f)
            val activeColor = if (enabled) palette.primary.copy(alpha = 0.88f) else palette.onSurface.copy(alpha = 0.30f)
            val inactiveColor = if (dark) Color.White.copy(alpha = 0.14f) else palette.onSurface.copy(alpha = 0.12f)
            val rim = remember(dark) { LiquidGlassStyle.diagonalRim(dark) }
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .border(0.75.dp, rim, RoundedCornerShape(5.dp)),
            ) {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(inactiveColor, cornerRadius = radius)
                if (fraction > 0.002f) {
                    drawRoundRect(
                        color = activeColor,
                        size = Size((size.width * fraction).coerceAtLeast(size.height), size.height),
                        cornerRadius = radius,
                    )
                }
            }
        },
    )
}

@Composable
private fun GlassThumb(active: Boolean, modifier: Modifier, content: (@Composable () -> Unit)? = null) {
    val lift = animateFloatAsState(if (active) 1.15f else 1f, spring(stiffness = 510f), label = "ガラスつまみ")
    val dark = LocalEssentialDark.current
    val thumbTint = if (dark) LiquidGlassStyle.darkFrostColor else Color.White
    Box(
        modifier.graphicsLayer {
            scaleX = lift.value
            scaleY = 1f + (lift.value - 1f) * .65f
            shadowElevation = 0f
            shape = CircleShape
        }.liquidGlass(CircleShape, sampleBackdrop = false)
            .background(thumbTint.copy(alpha = if (dark) .25f else .80f))
            .drawWithContent {
                val amount = ((lift.value - 1f) / .15f).coerceIn(0f, 1f)
                if (amount > .001f) {
                    drawRect(Brush.radialGradient(
                        listOf(Color.White.copy(alpha = .35f * amount), Color.Transparent),
                        center = Offset(size.width * .4f, 0f),
                        radius = size.width.coerceAtLeast(1f),
                    ))
                }
                drawContent()
            },
        contentAlignment = Alignment.Center,
    ) {
        content?.invoke()
    }
}

/** 押した場所の反射を、指を離した後もスプリングで連続的に減衰させる。 */
internal fun Modifier.glassPressHighlight(source: MutableInteractionSource): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    var contact by remember(source) { mutableStateOf(Offset.Unspecified) }
    LaunchedEffect(source) {
        source.interactions.collect { interaction ->
            if (interaction is PressInteraction.Press) contact = interaction.pressPosition
        }
    }
    val reflection = animateFloatAsState(if (pressed) .48f else 0f,
        spring(dampingRatio = .86f, stiffness = 570f), label = "押した位置のガラス反射")
    drawWithContent {
        val alpha = reflection.value.coerceIn(0f, 1f)
        if (alpha > .001f) {
            val origin = if (contact == Offset.Unspecified) center else contact
            drawRect(Brush.radialGradient(
                listOf(Color.White.copy(alpha = alpha), Color.White.copy(alpha = alpha * .25f), Color.Transparent),
                center = origin,
                radius = (size.maxDimension * .74f).coerceAtLeast(1f),
            ))
        }
        drawContent()
    }
}
