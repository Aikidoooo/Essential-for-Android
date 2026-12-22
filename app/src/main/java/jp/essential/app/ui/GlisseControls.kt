package jp.essential.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import kotlin.math.abs
import kotlin.math.round

/**
 * Glisse (`https://glisse.kelvinzhang.com/` / `github.com/0kzh/glisse`) の
 * 光学ガラス設計トークンを Jetpack Compose 向けに再構成した共通定義。
 */
internal object GlisseTokens {
    // ライトモード（Xiaomi ソフトガラスの色・透明度 × iOS Liquid Glass の流体モーション）
    private val lightForeground = Color(0xE0141824)
    private val lightFieldGlass = Color(0xBDFCFCF9)
    private val lightFieldGlassActive = Color(0xE0EFF1F6)
    private val lightFieldOutline = Color(0x140F172A)
    private val lightFieldShade = Color(0x140F172A)
    private val lightSegmentTrack = Color(0x3D8A8E9E)
    private val lightSegmentThumb = Color(0xF5FFFFFF)
    private val lightSegmentLabel = Color(0xFF141824)
    private val lightSegmentMuted = Color(0xA64B5264)
    private val lightDropShadow = Color(0x1A0F172A)

    // ダークモード（Xiaomi ソフトスモークガラス × 純黒背景対応）
    private val darkForeground = Color(0xFFFFFFFF)
    private val darkFieldGlass = Color(0x882E2E36)
    private val darkFieldGlassActive = Color(0xA83D3E48)
    private val darkFieldOutline = Color(0x24FFFFFF)
    private val darkFieldShade = Color(0x3D000000)
    private val darkSegmentTrack = Color(0x7023232A)
    private val darkSegmentThumb = Color(0x70E8EAF2)
    private val darkSegmentLabel = Color(0xFFFFFFFF)
    private val darkSegmentMuted = Color(0xC2DCDFE8)
    private val darkDropShadow = Color(0x52000000)

    val destructiveLight = Color(0xFFFF383C)
    val destructiveDark = Color(0xFFFF4245)
    val defaultFillLight = Color(0xFF0088FF)
    val defaultFillDark = Color(0xFF0091FF)

    fun foreground(dark: Boolean): Color = if (dark) darkForeground else lightForeground
    fun fieldGlass(dark: Boolean): Color = if (dark) darkFieldGlass else lightFieldGlass
    fun fieldGlassActive(dark: Boolean): Color = if (dark) darkFieldGlassActive else lightFieldGlassActive
    fun fieldOutline(dark: Boolean): Color = if (dark) darkFieldOutline else lightFieldOutline
    fun fieldShade(dark: Boolean): Color = if (dark) darkFieldShade else lightFieldShade
    fun fieldShine(dark: Boolean): Float = if (dark) 0.30f else 0.58f
    fun segmentTrack(dark: Boolean): Color = if (dark) darkSegmentTrack else lightSegmentTrack
    fun segmentThumb(dark: Boolean): Color = if (dark) darkSegmentThumb else lightSegmentThumb
    fun segmentLabel(dark: Boolean): Color = if (dark) darkSegmentLabel else lightSegmentLabel
    fun segmentMuted(dark: Boolean): Color = if (dark) darkSegmentMuted else lightSegmentMuted
    fun dropShadow(dark: Boolean): Color = if (dark) darkDropShadow else lightDropShadow
    fun destructive(dark: Boolean): Color = if (dark) destructiveDark else destructiveLight
    fun defaultFill(dark: Boolean): Color = if (dark) defaultFillDark else defaultFillLight
}

/** Glisse のコントロールサイズ規格（`sm` = 28dp / `md` = 32dp / `lg` = 40dp）。 */
internal enum class GlisseControlSize(
    val height: Dp,
    val horizontalPadding: Dp,
    val fontSize: TextUnit,
) {
    Sm(height = 28.dp, horizontalPadding = 12.dp, fontSize = 13.sp),
    Md(height = 32.dp, horizontalPadding = 14.dp, fontSize = 13.sp),
    Lg(height = 40.dp, horizontalPadding = 16.dp, fontSize = 14.sp),
}

/** Glisse のボタンバリアント（`glass` / `filled` / `destructive`）。 */
internal enum class GlisseButtonVariant {
    Glass,
    Filled,
    Destructive,
}

/**
 * Glisse 固有の「上下エッジが光り、左右がわずかに締まる」光学リム（`--lg-rim-lit: along`）を描く。
 * ブラーを増やさず GPU 負荷を抑えたまま、120Hz 環境でもシャープな立体感を維持する。
 */
internal fun Modifier.glisseCapsuleRim(
    dark: Boolean,
    cornerRadiusPx: Float? = null,
    shineScale: Float = 1f,
    topHighlightExtra: Float = 0f,
): Modifier = drawWithContent {
    drawContent()
    val radius = (cornerRadiusPx ?: (size.height / 2f)).coerceAtMost(size.minDimension / 2f)
    val cr = CornerRadius(radius, radius)
    val strokeW = 0.9.dp.toPx()
    val half = strokeW / 2f
    val shine = (GlisseTokens.fieldShine(dark) * shineScale + topHighlightExtra).coerceIn(0f, 0.92f)
    val sideAlpha = if (dark) 0.10f * shineScale else 0.10f * shineScale

    // 上下エッジを明るく、中央付近でわずかに抑えた Glisse のリム光
    drawRoundRect(
        brush = Brush.verticalGradient(
            0.0f to Color.White.copy(alpha = shine),
            0.22f to Color.White.copy(alpha = sideAlpha),
            0.78f to Color.White.copy(alpha = sideAlpha * 0.7f),
            1.0f to Color.White.copy(alpha = shine * (if (dark) 0.62f else 0.85f)),
        ),
        topLeft = Offset(half, half),
        size = Size((size.width - strokeW).coerceAtLeast(0f), (size.height - strokeW).coerceAtLeast(0f)),
        cornerRadius = cr,
        style = Stroke(width = strokeW),
    )

    // 外周の極めて薄い境界線（背景に溶け込みすぎるのを防ぐ）
    drawRoundRect(
        color = GlisseTokens.fieldOutline(dark),
        topLeft = Offset(0.25.dp.toPx(), 0.25.dp.toPx()),
        size = Size((size.width - 0.5.dp.toPx()).coerceAtLeast(0f), (size.height - 0.5.dp.toPx()).coerceAtLeast(0f)),
        cornerRadius = cr,
        style = Stroke(width = 0.5.dp.toPx()),
    )
}

/**
 * Glisse の Segmented Control（iOS 26.1 / macOS 26 の光学つまみ挙動を再現）。
 * - タップと水平ドラッグの両方でリアルタイムに追従
 * - 押下・ドラッグ中はつまみがクリアなレンズ状に持ち上がり、指の速度を反映してスプリング収束
 * - 途中で反転・再操作しても現在位置と速度をそのまま引き継ぐ
 */
@Composable
internal fun <T> GlisseSegmentedControl(
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    dark: Boolean,
    modifier: Modifier = Modifier,
    controlSize: GlisseControlSize = GlisseControlSize.Md,
    thumbInset: Dp = 2.dp,
    fontSize: TextUnit = 13.sp,
    containerTestTag: String? = null,
    itemTestTag: ((T) -> String)? = null,
) {
    if (items.isEmpty()) return
    val currentOnSelect by rememberUpdatedState(onSelect)
    val selectedIndex = items.indexOf(selected).coerceAtLeast(0)
    val motionScale = LocalSystemMotionScale.current
    val density = LocalDensity.current

    val position = remember { Animatable(selectedIndex.toFloat()) }
    var dragPosition by remember { mutableStateOf<Float?>(null) }
    var releasedPosition by remember { mutableStateOf<Float?>(null) }
    var releaseVelocity by remember { mutableFloatStateOf(0f) }
    var isHolding by remember { mutableStateOf(false) }
    var pointerX by remember { mutableFloatStateOf(0f) }
    val dragging = dragPosition != null
    val lifted = dragging || isHolding

    LaunchedEffect(selectedIndex, dragging) {
        if (dragging) {
            position.stop()
        } else {
            releasedPosition?.let { position.snapTo(it) }
            releasedPosition = null
            val velocity = releaseVelocity
            releaseVelocity = 0f
            position.animateTo(
                targetValue = selectedIndex.toFloat(),
                animationSpec = spring(
                    dampingRatio = 0.86f,
                    stiffness = scaledSpringStiffness(540f, motionScale),
                ),
                initialVelocity = velocity,
            )
        }
    }

    val liftProgress by animateFloatAsState(
        targetValue = if (lifted) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.82f,
            stiffness = scaledSpringStiffness(520f, motionScale),
        ),
        label = "Glisseつまみリフト",
    )

    val capsuleShape = RoundedCornerShape(999.dp)
    val trackHeight = controlSize.height
    val thumbHeight = (trackHeight - thumbInset * 2).coerceAtLeast(18.dp)
    val trackBaseColor = GlisseTokens.segmentTrack(dark)
    val fieldGlassColor = GlisseTokens.fieldGlass(dark)
    val thumbRestColor = GlisseTokens.segmentThumb(dark)
    val labelColor = GlisseTokens.segmentLabel(dark)
    val mutedColor = GlisseTokens.segmentMuted(dark)

    val rootModifier = modifier
        .fillMaxWidth()
        .height(trackHeight)
        .then(if (containerTestTag != null) Modifier.testTag(containerTestTag) else Modifier)
        .selectableGroup()

    BoxWithConstraints(
        modifier = rootModifier
            .clip(capsuleShape)
            .background(
                brush = Brush.verticalGradient(
                    0f to lerp(fieldGlassColor, trackBaseColor, if (dark) 0.72f else 0.52f),
                    1f to lerp(trackBaseColor, fieldGlassColor, if (dark) 0.14f else 0.28f),
                ),
                shape = capsuleShape,
            )
            .drawWithContent {
                drawContent()
                if (liftProgress > 0.005f) {
                    // ドラッグ・押下中はトラック内に指位置に沿った柔らかな光を浮かせる
                    val cx = if (pointerX > 0f) pointerX else size.width * ((position.value + 0.5f) / items.size.toFloat())
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = (if (dark) 0.12f else 0.20f) * liftProgress),
                                Color.Transparent,
                            ),
                            center = Offset(cx, size.height * 0.5f),
                            radius = (size.width * 0.42f).coerceAtLeast(1f),
                        ),
                    )
                }
            }
            .glisseCapsuleRim(dark = dark, shineScale = 0.85f)
            .pointerInput(items.size) {
                val tracker = VelocityTracker()
                fun toIndexFloat(x: Float): Float {
                    val slotW = (size.width / items.size.toFloat()).coerceAtLeast(1f)
                    return (x / slotW - 0.5f).coerceIn(0f, items.lastIndex.toFloat())
                }
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        tracker.resetTracking()
                        pointerX = offset.x
                        isHolding = true
                        dragPosition = toIndexFloat(offset.x)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        pointerX = change.position.x
                        tracker.addPosition(change.uptimeMillis, change.position)
                        dragPosition = toIndexFloat(change.position.x)
                    },
                    onDragEnd = {
                        val value = dragPosition ?: position.value
                        val slotW = (size.width / items.size.toFloat()).coerceAtLeast(1f)
                        val velocity = (tracker.calculateVelocity().x / slotW).coerceIn(-9f, 9f)
                        releasedPosition = value
                        releaseVelocity = velocity
                        val targetIdx = round(value + velocity * 0.055f)
                            .toInt()
                            .coerceIn(0, items.lastIndex)
                        currentOnSelect(items[targetIdx])
                        dragPosition = null
                        isHolding = false
                    },
                    onDragCancel = {
                        releasedPosition = dragPosition
                        releaseVelocity = 0f
                        dragPosition = null
                        isHolding = false
                    },
                )
            },
    ) {
        val innerWidth = (maxWidth - thumbInset * 2).coerceAtLeast(1.dp)
        val slotWidth = innerWidth / items.size.toFloat()
        val currentPosition = dragPosition ?: releasedPosition ?: position.value

        // つまみ本体：静止時はくっきりしたガラスピル、持ち上げ時は拡大クリアレンズへ変化
        val thumbScaleX = 1f + 0.06f * liftProgress
        val thumbScaleY = 1f + 0.14f * liftProgress
        val liftShadowPx = with(density) { (2.5.dp * (1f + liftProgress * 1.4f)).toPx() }
        val thumbAlphaBlend = lerp(
            thumbRestColor,
            if (dark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.88f),
            liftProgress * 0.55f,
        )

        Box(
            modifier = Modifier
                .padding(thumbInset)
                .width(slotWidth)
                .height(thumbHeight)
                .graphicsLayer {
                    val slotPx = slotWidth.toPx()
                    translationX = slotPx * currentPosition
                    scaleX = thumbScaleX
                    scaleY = thumbScaleY
                    shadowElevation = if (dark) 0f else liftShadowPx
                    shape = capsuleShape
                    clip = false
                    ambientShadowColor = GlisseTokens.dropShadow(dark)
                    spotShadowColor = GlisseTokens.dropShadow(dark)
                }
                .clip(capsuleShape)
                .background(
                    brush = Brush.verticalGradient(
                        0f to lerp(thumbAlphaBlend, Color.White, if (dark) 0.12f else 0.08f),
                        1f to thumbAlphaBlend,
                    ),
                    shape = capsuleShape,
                )
                .glisseCapsuleRim(
                    dark = dark,
                    shineScale = if (dark) 0.95f else 0.72f,
                    topHighlightExtra = 0.20f * liftProgress,
                ),
        )

        // セグメントラベル列
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = thumbInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { idx, item ->
                val active = idx == selectedIndex
                val interaction = remember(item) { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                LaunchedEffect(pressed) {
                    if (pressed) isHolding = true
                    else if (!dragging) isHolding = false
                }
                val itemColor by animateColorAsState(
                    targetValue = if (active) labelColor else mutedColor,
                    animationSpec = spring(dampingRatio = 1f, stiffness = 560f),
                    label = "Glisseセグメント文字色",
                )
                val pressScale by animateFloatAsState(
                    targetValue = if (pressed) 0.965f else 1f,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 620f),
                    label = "Glisseセグメント押下",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(if (itemTestTag != null) Modifier.testTag(itemTestTag(item)) else Modifier)
                        .graphicsLayer {
                            scaleX = pressScale
                            scaleY = pressScale
                        }
                        .clip(capsuleShape)
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            interactionSource = interaction,
                            indication = null,
                            onClick = { currentOnSelect(item) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelOf(item),
                        fontSize = fontSize,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = itemColor,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }
    }
}

/**
 * Glisse のカプセルボタン（`glass` / `filled` / `destructive`）。
 * 上下エッジの光学リム、押下位置から広がるスポットライト、スプリング復元を統一提供する。
 */
@Composable
internal fun GlisseButton(
    onClick: () -> Unit,
    dark: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: GlisseButtonVariant = GlisseButtonVariant.Glass,
    controlSize: GlisseControlSize = GlisseControlSize.Lg,
    tint: Color? = null,
    shape: Shape = RoundedCornerShape(999.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = controlSize.horizontalPadding),
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var contact by remember { mutableStateOf(Offset.Unspecified) }
    LaunchedEffect(source) {
        source.interactions.collect { interaction ->
            if (interaction is PressInteraction.Press) contact = interaction.pressPosition
        }
    }
    val motionScale = LocalSystemMotionScale.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = scaledSpringStiffness(580f, motionScale)),
        label = "Glisseボタン押下",
    )
    val glow by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.90f, stiffness = scaledSpringStiffness(540f, motionScale)),
        label = "Glisseボタン反射",
    )

    val containerColor = when (variant) {
        GlisseButtonVariant.Glass -> if (pressed && enabled) GlisseTokens.fieldGlassActive(dark) else GlisseTokens.fieldGlass(dark)
        GlisseButtonVariant.Filled -> {
            val base = tint ?: GlisseTokens.defaultFill(dark)
            if (pressed && enabled) lerp(base, Color.Black, 0.14f) else base
        }
        GlisseButtonVariant.Destructive -> {
            val base = (tint ?: GlisseTokens.destructive(dark)).copy(alpha = 0.88f)
            if (pressed && enabled) lerp(base, Color.Black, 0.14f) else base
        }
    }
    val contentColor = when (variant) {
        GlisseButtonVariant.Glass -> tint ?: GlisseTokens.foreground(dark)
        GlisseButtonVariant.Filled, GlisseButtonVariant.Destructive -> Color.White
    }

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = controlSize.height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.38f
                if (!dark) {
                    shadowElevation = 2.dp.toPx()
                    this.shape = shape
                    ambientShadowColor = GlisseTokens.dropShadow(false)
                    spotShadowColor = GlisseTokens.dropShadow(false)
                }
            }
            .clip(shape)
            .background(containerColor, shape)
            .drawWithContent {
                drawContent()
                if (glow > 0.005f) {
                    val origin = if (contact == Offset.Unspecified) center else contact
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = (if (dark) 0.20f else 0.34f) * glow),
                                Color.White.copy(alpha = 0.06f * glow),
                                Color.Transparent,
                            ),
                            center = origin,
                            radius = (size.maxDimension * 0.72f).coerceAtLeast(1f),
                        ),
                    )
                }
            }
            .glisseCapsuleRim(
                dark = dark,
                shineScale = if (variant == GlisseButtonVariant.Glass) 1f else 0.78f,
                topHighlightExtra = 0.10f * glow,
            )
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = source,
                indication = null,
                onClick = onClick,
            )
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides contentColor,
            LocalTextStyle provides LocalTextStyle.current.copy(
                fontSize = controlSize.fontSize,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
            ),
        ) {
            content()
        }
    }
}

/**
 * Glisse の円形アイコンボタン（ナビゲーションバーの `<` / `+` 等に使用）。
 */
@Composable
internal fun GlisseIconButton(
    onClick: () -> Unit,
    dark: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    buttonSize: Dp = 40.dp,
    tint: Color? = null,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val motionScale = LocalSystemMotionScale.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = scaledSpringStiffness(580f, motionScale)),
        label = "Glisseアイコンボタン押下",
    )
    val glow by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.90f, stiffness = scaledSpringStiffness(540f, motionScale)),
        label = "Glisseアイコンボタン反射",
    )
    val bg = if (pressed && enabled) GlisseTokens.fieldGlassActive(dark) else GlisseTokens.fieldGlass(dark)
    val fg = tint ?: GlisseTokens.foreground(dark)

    Box(
        modifier = modifier
            .size(buttonSize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.38f
                if (!dark) {
                    shadowElevation = 2.dp.toPx()
                    shape = CircleShape
                    ambientShadowColor = GlisseTokens.dropShadow(false)
                    spotShadowColor = GlisseTokens.dropShadow(false)
                }
            }
            .clip(CircleShape)
            .background(bg, CircleShape)
            .drawWithContent {
                drawContent()
                if (glow > 0.005f) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White.copy(alpha = 0.24f * glow), Color.Transparent),
                            center = center,
                            radius = size.minDimension * 0.5f,
                        ),
                    )
                }
            }
            .glisseCapsuleRim(dark = dark, shineScale = 1.0f, topHighlightExtra = 0.14f * glow)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = source,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            content()
        }
    }
}
