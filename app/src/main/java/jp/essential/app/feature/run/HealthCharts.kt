package jp.essential.app.feature.run

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.ui.GlisseControlSize
import jp.essential.app.ui.GlisseSegmentedControl
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.scaledSpringStiffness
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** チャート見出し（未選択サマリー ↔ 選択中吹き出し）の遷移で直前エントリを保持し点滅を防ぐ状態。 */
private data class HealthChartHeaderState(
    val selectedEntry: HealthBarEntry?,
    val period: HealthPeriod,
    val periodOffset: Int,
)

/**
 * iOS Liquid Glass の流体モーション × Xiaomi HyperOS ソフトガラスの色・透明度を融合したパレット。
 */
internal object HealthPalette {
    val activityCoral = Color(0xFFFF7A4D)
    val activityCoralSoft = Color(0x2EFF7A4D)
    val linkBlueDark = Color(0xFF64B5FF)
    val linkBlueLight = Color(0xFF0A66D6)

    fun screenBackground(dark: Boolean): Color = if (dark) Color(0xFF000000) else Color(0xFFF4F5F8)
    fun cardBackground(dark: Boolean): Color = if (dark) Color(0xC2202026) else Color(0xD9FFFFFF)
    fun raisedBackground(dark: Boolean): Color = if (dark) Color(0xCC2C2C34) else Color(0xC7E9EBF2)
    fun segmentTrack(dark: Boolean): Color = if (dark) Color(0x88202026) else Color(0x3D8A8E9E)
    fun activeSegment(dark: Boolean): Color = if (dark) Color(0x78E4E6EF) else Color(0xF5FFFFFF)
    fun calloutBackground(dark: Boolean): Color = if (dark) Color(0xEB26262E) else Color(0xF5FFFFFF)
    fun mutedBar(dark: Boolean): Color = if (dark) Color(0xFF5A5A64) else Color(0xFFAEAEB8)
    fun gridLine(dark: Boolean): Color = if (dark) Color(0x47464652) else Color(0x241E2433)
    fun dividerDash(dark: Boolean): Color = if (dark) Color(0x5E525260) else Color(0x301E2433)
    fun hairline(dark: Boolean): Color = if (dark) Color.White.copy(alpha = 0.12f) else Color(0xFF0F172A).copy(alpha = 0.08f)
    fun softRim(dark: Boolean): Color = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.85f)
    fun primaryInk(dark: Boolean): Color = if (dark) Color.White else Color(0xFF141824)
    fun secondaryInk(dark: Boolean): Color = if (dark) Color(0xFFB4B4BE) else Color(0xFF5A6070)
    fun linkBlue(dark: Boolean): Color = if (dark) linkBlueDark else linkBlueLight
    val tabularStyle = TextStyle(fontFeatureSettings = "tnum")
}

/**
 * iOS Liquid Glass の流体スプリング押下フィードバックを Xiaomi ソフトガラスカードへ付与する。
 */
@Composable
internal fun Modifier.liquidSoftGlassClickable(
    shape: RoundedCornerShape,
    dark: Boolean,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val motionScale = LocalSystemMotionScale.current
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.982f else 1f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = scaledSpringStiffness(520f, motionScale)),
        label = "ソフトガラス押下スケール",
    )
    val glow by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = scaledSpringStiffness(480f, motionScale)),
        label = "ソフトガラス押下ハイライト",
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clip(shape)
        .border(0.8.dp, HealthPalette.softRim(dark), shape)
        .clickable(interactionSource = source, indication = null, onClick = onClick)
        .graphicsLayer {
            alpha = 1f - 0.04f * glow
        }
}

/** アクティビティ指標共通の炎ベクターアイコン（絵文字不使用・単一線幅）。 */
@Composable
internal fun HealthFlameIcon(
    tint: Color = HealthPalette.activityCoral,
    modifier: Modifier = Modifier.size(16.dp),
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.52f, h * 0.08f)
            cubicTo(w * 0.50f, h * 0.28f, w * 0.28f, h * 0.34f, w * 0.24f, h * 0.56f)
            cubicTo(w * 0.20f, h * 0.78f, w * 0.34f, h * 0.92f, w * 0.52f, h * 0.92f)
            cubicTo(w * 0.70f, h * 0.92f, w * 0.84f, h * 0.77f, w * 0.80f, h * 0.55f)
            cubicTo(w * 0.78f, h * 0.44f, w * 0.70f, h * 0.36f, w * 0.65f, h * 0.30f)
            cubicTo(w * 0.66f, h * 0.40f, w * 0.62f, h * 0.44f, w * 0.59f, h * 0.46f)
            cubicTo(w * 0.62f, h * 0.32f, w * 0.60f, h * 0.19f, w * 0.52f, h * 0.08f)
            close()
        }
        drawPath(path, color = tint)
    }
}

/** iOS ヘルスケア風のハイライト用クリップボードアイコン。 */
@Composable
internal fun HealthClipboardIcon(
    tint: Color,
    modifier: Modifier = Modifier.size(28.dp),
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.22f, h * 0.22f),
            size = Size(w * 0.56f, h * 0.64f),
            cornerRadius = CornerRadius(w * 0.1f, w * 0.1f),
            style = stroke,
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.36f, h * 0.12f),
            size = Size(w * 0.28f, h * 0.14f),
            cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
            style = stroke,
        )
        drawLine(tint, Offset(w * 0.34f, h * 0.44f), Offset(w * 0.66f, h * 0.44f), strokeWidth = w * 0.075f, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.34f, h * 0.60f), Offset(w * 0.56f, h * 0.60f), strokeWidth = w * 0.075f, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.60f, h * 0.72f), Offset(w * 0.66f, h * 0.72f), strokeWidth = w * 0.075f, cap = StrokeCap.Round)
    }
}

/** `日 | 週 | 月 | 6か月 | 年` の Glisse デザイン期間切替セグメント。 */
@Composable
internal fun HealthPeriodSelector(
    selected: HealthPeriod,
    dark: Boolean,
    onSelect: (HealthPeriod) -> Unit,
    modifier: Modifier = Modifier,
) {
    GlisseSegmentedControl(
        items = HealthPeriod.entries,
        selected = selected,
        labelOf = { it.label },
        onSelect = onSelect,
        dark = dark,
        modifier = modifier,
        controlSize = GlisseControlSize.Md,
        thumbInset = 2.dp,
        fontSize = 13.sp,
        containerTestTag = "health-period-selector",
        itemTestTag = { "health-period-${it.label}" },
    )
}

/**
 * iOS ヘルスケア参考画像（日・月・6か月・年／未選択・選択）に細部まで合わせた縦棒グラフ。
 * - 未選択時：左寄せで「合計／平均／1日の平均」＋大きな太字数値＋期間ラベルを表示
 * - 選択時（タップ／水平ドラッグ）：対象バー上部にフローティング吹き出しと縦ヘアラインを表示
 * - 同じバーまたは上段エリアをタップすると未選択状態へ戻る
 */
@Composable
internal fun HealthBarChart(
    data: HealthChartData,
    dark: Boolean,
    modifier: Modifier = Modifier,
    initialSelectedIndex: Int? = null,
    onPeriodOffsetChange: ((Int) -> Unit)? = null,
) {
    val entries = data.entries
    // MutableState インスタンスを作り直さないことで、期間移動後のタップが古い State に書き込まれるバグを根絶する。
    var selectedIndex by remember { mutableStateOf(initialSelectedIndex?.takeIf { it in entries.indices }) }
    LaunchedEffect(data.period, data.periodOffset, initialSelectedIndex) {
        selectedIndex = initialSelectedIndex?.takeIf { it in entries.indices }
    }
    val safeIndex = selectedIndex?.takeIf { entries.isNotEmpty() }?.coerceIn(0, entries.lastIndex)
    val activeEntry = safeIndex?.let { entries.getOrNull(it) }
    val motionScale = LocalSystemMotionScale.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val chartDragOffsetPx = remember { Animatable(0f) }
    val maxDragPx = with(density) { 28.dp.toPx() }
    val swipeThresholdPx = with(density) { 34.dp.toPx() }
    val flickMinDistancePx = with(density) { 14.dp.toPx() }
    val flickVelocityPxPerSec = with(density) { 460.dp.toPx() }
    val settleSpring = remember(motionScale) {
        spring<Float>(dampingRatio = 0.86f, stiffness = scaledSpringStiffness(400f, motionScale))
    }

    val currentOffsetShift by rememberUpdatedState(onPeriodOffsetChange)
    val currentPeriodOffset by rememberUpdatedState(data.periodOffset)
    val currentCanGoNext by rememberUpdatedState(data.canGoNext)
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentEntriesSize by rememberUpdatedState(entries.size)

    fun triggerOffsetShift(delta: Int) {
        val cb = currentOffsetShift ?: return
        val next = (currentPeriodOffset + delta).coerceAtMost(0)
        if (next != currentPeriodOffset) {
            selectedIndex = null
            cb(next)
            // 遷移方向に合わせて軽く反対側へ寄せてからスプリングで着地させる。
            if (motionScale > 0f) {
                val entryOffset = if (delta < 0) -maxDragPx * 0.65f else maxDragPx * 0.65f
                scope.launch {
                    chartDragOffsetPx.snapTo(entryOffset)
                    chartDragOffsetPx.animateTo(0f, settleSpring)
                }
            }
        }
    }

    fun updateRubberBandOffset(totalDx: Float) {
        if (motionScale <= 0f) return
        val resisted = when {
            totalDx < 0f && !currentCanGoNext -> totalDx * 0.25f
            else -> totalDx * 0.55f
        }.coerceIn(-maxDragPx, maxDragPx)
        scope.launch { chartDragOffsetPx.snapTo(resisted) }
    }

    fun settleChartDrag() {
        if (chartDragOffsetPx.value == 0f) return
        scope.launch {
            if (motionScale > 0f) {
                chartDragOffsetPx.animateTo(0f, settleSpring)
            } else {
                chartDragOffsetPx.snapTo(0f)
            }
        }
    }

    val primaryInk = HealthPalette.primaryInk(dark)
    val secondaryInk = HealthPalette.secondaryInk(dark)
    val gridColor = HealthPalette.gridLine(dark)
    val dividerDash = HealthPalette.dividerDash(dark)
    val calloutBg = HealthPalette.calloutBackground(dark)
    val hairline = HealthPalette.hairline(dark)
    val yAxisWidth = 52.dp

    Column(modifier = modifier.fillMaxWidth()) {
        // 上段：未選択サマリー ↔ 選択中フローティング数値吹き出し（期間移動は左右の矢印ボタンのみ）
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(94.dp)
                .then(
                    if (activeEntry != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { selectedIndex = null },
                        )
                    } else {
                        Modifier
                    },
                ),
        ) {
            val chartWidthPx = with(density) { (maxWidth - yAxisWidth).toPx().coerceAtLeast(1f) }
            val calloutWidthDp = when (data.period) {
                HealthPeriod.Day -> 196.dp
                HealthPeriod.SixMonths -> 178.dp
                else -> 158.dp
            }
            val calloutWidthPx = with(density) { calloutWidthDp.toPx() }
            val targetCenterFraction = if (safeIndex != null && entries.isNotEmpty()) {
                (safeIndex + 0.5f) / entries.size.toFloat()
            } else {
                0.5f
            }
            val centerX by animateFloatAsState(
                targetValue = targetCenterFraction * chartWidthPx,
                animationSpec = spring(
                    dampingRatio = 0.88f,
                    stiffness = scaledSpringStiffness(440f, motionScale),
                ),
                label = "ヘルスチャート吹き出し位置",
            )
            val clampedLeftPx = (centerX - calloutWidthPx / 2f)
                .coerceIn(0f, (chartWidthPx - calloutWidthPx).coerceAtLeast(0f))

            AnimatedContent(
                targetState = HealthChartHeaderState(
                    selectedEntry = activeEntry,
                    period = data.period,
                    periodOffset = data.periodOffset,
                ),
                contentKey = { state -> Triple(state.selectedEntry != null, state.period, state.periodOffset) },
                transitionSpec = {
                    val dir = if (targetState.periodOffset < initialState.periodOffset) -1 else 1
                    if (targetState.period == initialState.period && targetState.periodOffset != initialState.periodOffset) {
                        (slideInHorizontally(spring(dampingRatio = 0.90f, stiffness = 340f)) { w -> dir * (w / 4) } + fadeIn(tween(150))) togetherWith
                            (slideOutHorizontally(spring(dampingRatio = 0.90f, stiffness = 340f)) { w -> -dir * (w / 4) } + fadeOut(tween(120)))
                    } else {
                        fadeIn(tween(140)) togetherWith fadeOut(tween(100))
                    }
                },
                label = "ヘルスチャート見出し切替",
                modifier = Modifier.fillMaxSize(),
            ) { headerState ->
                val shownEntry = headerState.selectedEntry
                if (shownEntry == null) {
                    // 未選択状態：左の平均サマリー欄は左右スワイプでも期間移動可能、右の矢印は十分な間隔と押しやすさを確保
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 2.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .then(
                                    if (onPeriodOffsetChange != null) {
                                        Modifier.pointerInput(swipeThresholdPx) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                val velocityTracker = VelocityTracker()
                                                velocityTracker.addPosition(down.uptimeMillis, down.position)
                                                var totalDx = 0f
                                                var totalDy = 0f
                                                var lockedHorizontal = false
                                                var triggered = false
                                                while (true) {
                                                    val event = awaitPointerEvent()
                                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                                    if (!change.pressed) {
                                                        if (lockedHorizontal && !triggered) {
                                                            val vx = velocityTracker.calculateVelocity().x
                                                            if ((totalDx >= flickMinDistancePx && vx >= flickVelocityPxPerSec) || totalDx >= swipeThresholdPx) {
                                                                triggered = true
                                                                triggerOffsetShift(-1)
                                                            } else if (currentCanGoNext && ((totalDx <= -flickMinDistancePx && vx <= -flickVelocityPxPerSec) || totalDx <= -swipeThresholdPx)) {
                                                                triggered = true
                                                                triggerOffsetShift(+1)
                                                            } else {
                                                                settleChartDrag()
                                                            }
                                                        } else if (!triggered) {
                                                            settleChartDrag()
                                                        }
                                                        break
                                                    }
                                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                                    val delta = change.position - change.previousPosition
                                                    totalDx += delta.x
                                                    totalDy += delta.y
                                                    if (!lockedHorizontal && abs(totalDx) > viewConfiguration.touchSlop) {
                                                        if (abs(totalDx) > abs(totalDy) * 1.15f) {
                                                            lockedHorizontal = true
                                                        } else if (abs(totalDy) > viewConfiguration.touchSlop) {
                                                            break
                                                        }
                                                    }
                                                    if (lockedHorizontal) {
                                                        change.consume()
                                                        if (!triggered) {
                                                            if (totalDx >= swipeThresholdPx) {
                                                                triggered = true
                                                                triggerOffsetShift(-1)
                                                            } else if (totalDx <= -swipeThresholdPx && currentCanGoNext && currentOffsetShift != null) {
                                                                triggered = true
                                                                triggerOffsetShift(+1)
                                                            } else {
                                                                updateRubberBandOffset(totalDx)
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .testTag("health-summary-swipe-area"),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = data.summaryHeading,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = secondaryInk,
                                maxLines = 1,
                            )
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = data.metric.formatValue(data.summaryValue),
                                    style = HealthPalette.tabularStyle,
                                    fontSize = 34.sp,
                                    lineHeight = 38.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.8).sp,
                                    color = primaryInk,
                                    maxLines = 1,
                                )
                                Text(
                                    text = data.metric.unit,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = secondaryInk,
                                    modifier = Modifier.padding(bottom = 5.dp),
                                )
                            }
                            Text(
                                text = data.summarySubtitle,
                                style = HealthPalette.tabularStyle,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = secondaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (onPeriodOffsetChange != null) {
                            Spacer(Modifier.width(8.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(HealthPalette.cardBackground(dark), RoundedCornerShape(20.dp))
                                        .border(0.7.dp, HealthPalette.softRim(dark), RoundedCornerShape(20.dp))
                                        .pointerInput(Unit) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                down.consume()
                                                val up = waitForUpOrCancellation()
                                                if (up != null) {
                                                    up.consume()
                                                    triggerOffsetShift(-1)
                                                }
                                            }
                                        }
                                        .semantics(mergeDescendants = true) {
                                            role = Role.Button
                                            contentDescription = "前の期間"
                                            onClick {
                                                triggerOffsetShift(-1)
                                                true
                                            }
                                        }
                                        .testTag("health-period-prev"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    HealthChevronGlyph(direction = -1, color = primaryInk, modifier = Modifier.size(14.dp))
                                }
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(
                                            HealthPalette.cardBackground(dark).copy(alpha = if (data.canGoNext) 1f else 0.45f),
                                            RoundedCornerShape(20.dp),
                                        )
                                        .border(0.7.dp, HealthPalette.softRim(dark), RoundedCornerShape(20.dp))
                                        .pointerInput(data.canGoNext) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                down.consume()
                                                val up = waitForUpOrCancellation()
                                                if (up != null && currentCanGoNext) {
                                                    up.consume()
                                                    triggerOffsetShift(+1)
                                                }
                                            }
                                        }
                                        .semantics(mergeDescendants = true) {
                                            role = Role.Button
                                            contentDescription = "次の期間"
                                            onClick {
                                                if (currentCanGoNext) triggerOffsetShift(+1)
                                                true
                                            }
                                        }
                                        .testTag("health-period-next"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    HealthChevronGlyph(
                                        direction = 1,
                                        color = if (data.canGoNext) primaryInk else secondaryInk.copy(alpha = 0.35f),
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // 選択状態：フローティング吹き出し（閉じた瞬間も直前の shownEntry で滑らかにフェードアウトし点滅しない）
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .offset { IntOffset(clampedLeftPx.roundToInt(), 0) }
                                .width(calloutWidthDp)
                                .graphicsLayer {
                                    if (!dark) {
                                        shadowElevation = 6.dp.toPx()
                                        shape = RoundedCornerShape(16.dp)
                                    }
                                }
                                .clip(RoundedCornerShape(16.dp))
                                .background(calloutBg, RoundedCornerShape(16.dp))
                                .border(
                                    width = 0.6.dp,
                                    color = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f),
                                    shape = RoundedCornerShape(16.dp),
                                )
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                text = shownEntry.summaryLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = secondaryInk,
                                maxLines = 1,
                            )
                            if (data.metric == HealthMetric.ActiveTime) {
                                Text(
                                    text = HealthMetric.formatDurationHourMinute(shownEntry.value),
                                    style = HealthPalette.tabularStyle,
                                    fontSize = 30.sp,
                                    lineHeight = 33.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.6).sp,
                                    color = primaryInk,
                                    maxLines = 1,
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = data.metric.formatValue(shownEntry.value),
                                        style = HealthPalette.tabularStyle,
                                        fontSize = 30.sp,
                                        lineHeight = 33.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = (-0.6).sp,
                                        color = primaryInk,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = data.metric.unit,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = secondaryInk,
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                }
                            }
                            Text(
                                text = shownEntry.detailDateLabel,
                                style = HealthPalette.tabularStyle,
                                fontSize = 12.sp,
                                color = secondaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 中段・下段（棒グラフ本体・Y軸・X軸の黒い背景エリア全体）：
        // 未選択時の横スライドで期間を左右移動（指追従＋弾性抵抗＋フリック速度判定）、
        // 選択中の横ドラッグでバー追従スクラブ、タップで詳細吹き出しを表示／解除する。
        // `Column` 内の Y/X 軸領域の横スワイプも捕捉できるよう、子（Canvas）が消費済みの場合は親で二重処理しない。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = chartDragOffsetPx.value }
                .then(
                    if (onPeriodOffsetChange != null) {
                        Modifier.pointerInput(swipeThresholdPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val velocityTracker = VelocityTracker()
                                velocityTracker.addPosition(down.uptimeMillis, down.position)
                                var totalDx = 0f
                                var totalDy = 0f
                                var lockedHorizontal = false
                                var triggered = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed) break
                                    if (!change.pressed) {
                                        if (lockedHorizontal && !triggered) {
                                            val vx = velocityTracker.calculateVelocity().x
                                            if ((totalDx >= flickMinDistancePx && vx >= flickVelocityPxPerSec) || totalDx >= swipeThresholdPx) {
                                                triggered = true
                                                triggerOffsetShift(-1)
                                            } else if (currentCanGoNext && ((totalDx <= -flickMinDistancePx && vx <= -flickVelocityPxPerSec) || totalDx <= -swipeThresholdPx)) {
                                                triggered = true
                                                triggerOffsetShift(+1)
                                            } else {
                                                settleChartDrag()
                                            }
                                        } else if (!triggered) {
                                            settleChartDrag()
                                        }
                                        break
                                    }
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    val delta = change.position - change.previousPosition
                                    totalDx += delta.x
                                    totalDy += delta.y
                                    if (!lockedHorizontal && abs(totalDx) > viewConfiguration.touchSlop) {
                                        if (abs(totalDx) > abs(totalDy) * 1.15f) {
                                            lockedHorizontal = true
                                        } else if (abs(totalDy) > viewConfiguration.touchSlop) {
                                            break
                                        }
                                    }
                                    if (lockedHorizontal) {
                                        change.consume()
                                        if (!triggered) {
                                            if (totalDx >= swipeThresholdPx) {
                                                triggered = true
                                                triggerOffsetShift(-1)
                                            } else if (totalDx <= -swipeThresholdPx && currentCanGoNext && currentOffsetShift != null) {
                                                triggered = true
                                                triggerOffsetShift(+1)
                                            } else {
                                                updateRubberBandOffset(totalDx)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            // 吹き出し下端とグラフ本体の余白（選択時はヘアラインが貫通する）
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp),
            ) {
                val chartWidthPx = with(density) { (maxWidth - yAxisWidth).toPx().coerceAtLeast(1f) }
                if (safeIndex != null && entries.isNotEmpty()) {
                    val xPx = ((safeIndex + 0.5f) / entries.size.toFloat()) * chartWidthPx
                    Canvas(Modifier.fillMaxSize()) {
                        drawLine(
                            color = hairline,
                            start = Offset(xPx, 0f),
                            end = Offset(xPx, size.height),
                            strokeWidth = 1.2.dp.toPx(),
                        )
                    }
                }
            }

            // 中段：縦棒グラフ本体 + 右側 Y 軸ラベル
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(228.dp),
            ) {
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("health-bar-chart-canvas")
                        .pointerInput(swipeThresholdPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val velocityTracker = VelocityTracker()
                                velocityTracker.addPosition(down.uptimeMillis, down.position)
                                val scrubMode = currentSelectedIndex != null || currentOffsetShift == null
                                var totalDx = 0f
                                var totalDy = 0f
                                var lockedHorizontal = false
                                var cancelledByVertical = false
                                var triggered = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        val count = currentEntriesSize
                                        if (!lockedHorizontal && !cancelledByVertical && count > 0) {
                                            // タップ：該当バーの詳細吹き出しを表示／同一バーなら解除
                                            val idx = ((change.position.x / size.width.coerceAtLeast(1)) * count)
                                                .toInt()
                                                .coerceIn(0, count - 1)
                                            selectedIndex = if (currentSelectedIndex == idx) null else idx
                                        } else if (lockedHorizontal && !scrubMode && !triggered) {
                                            val vx = velocityTracker.calculateVelocity().x
                                            if ((totalDx >= flickMinDistancePx && vx >= flickVelocityPxPerSec) || totalDx >= swipeThresholdPx) {
                                                triggered = true
                                                triggerOffsetShift(-1)
                                            } else if (currentCanGoNext && ((totalDx <= -flickMinDistancePx && vx <= -flickVelocityPxPerSec) || totalDx <= -swipeThresholdPx)) {
                                                triggered = true
                                                triggerOffsetShift(+1)
                                            } else {
                                                settleChartDrag()
                                            }
                                        } else if (!triggered) {
                                            settleChartDrag()
                                        }
                                        break
                                    }
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    val delta = change.position - change.previousPosition
                                    totalDx += delta.x
                                    totalDy += delta.y
                                    if (!lockedHorizontal && abs(totalDx) > viewConfiguration.touchSlop) {
                                        if (abs(totalDx) > abs(totalDy) * 1.15f) {
                                            lockedHorizontal = true
                                        } else if (abs(totalDy) > viewConfiguration.touchSlop) {
                                            cancelledByVertical = true
                                            break
                                        }
                                    } else if (!lockedHorizontal && abs(totalDy) > viewConfiguration.touchSlop) {
                                        cancelledByVertical = true
                                        break
                                    }
                                    if (lockedHorizontal) {
                                        change.consume()
                                        val count = currentEntriesSize
                                        if (scrubMode) {
                                            if (count > 0) {
                                                val idx = ((change.position.x / size.width.coerceAtLeast(1)) * count)
                                                    .toInt()
                                                    .coerceIn(0, count - 1)
                                                selectedIndex = idx
                                            }
                                        } else if (!triggered) {
                                            if (totalDx >= swipeThresholdPx) {
                                                triggered = true
                                                triggerOffsetShift(-1)
                                            } else if (totalDx <= -swipeThresholdPx && currentCanGoNext && currentOffsetShift != null) {
                                                triggered = true
                                                triggerOffsetShift(+1)
                                            } else {
                                                updateRubberBandOffset(totalDx)
                                            }
                                        }
                                    }
                                }
                            }
                        },
                ) {
                val w = size.width
                val h = size.height
                val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f)
                val yMax = data.yMax.coerceAtLeast(1.0)

                // 水平グリッド線（目盛りすべてに対応：0は実線、上段は控えめな細線）
                data.yTicks.forEach { tick ->
                    val ratio = (tick / yMax).toFloat().coerceIn(0f, 1f)
                    val y = h * (1f - ratio)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = if (tick == 0.0) 1.dp.toPx() else 0.75.dp.toPx(),
                    )
                }

                if (entries.isEmpty()) return@Canvas
                val slotW = w / entries.size.toFloat()

                // 縦破線区切り（日: 0/6/12/18時、月: 毎週日曜、6か月: 月境界、年/週: 各区分）
                entries.forEachIndexed { idx, entry ->
                    if (entry.showDividerBefore) {
                        val x = idx * slotW
                        drawLine(
                            color = dividerDash,
                            start = Offset(x, 0f),
                            end = Offset(x, h),
                            strokeWidth = 0.8.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                }
                // 右端を閉じる縦破線
                drawLine(
                    color = dividerDash,
                    start = Offset(w, 0f),
                    end = Offset(w, h),
                    strokeWidth = 0.8.dp.toPx(),
                    pathEffect = dash,
                )

                // 選択バー上へつながるヘアライン
                if (safeIndex != null) {
                    val activeCenterX = (safeIndex + 0.5f) * slotW
                    drawLine(
                        color = hairline,
                        start = Offset(activeCenterX, 0f),
                        end = Offset(activeCenterX, h),
                        strokeWidth = 1.2.dp.toPx(),
                    )
                }

                // 期間ごとの棒幅比率（添付の iOS ヘルスケア画像準拠）
                val barWidthRatio = when (data.period) {
                    HealthPeriod.Day -> 0.56f
                    HealthPeriod.Week -> 0.54f
                    HealthPeriod.Month -> 0.54f
                    HealthPeriod.SixMonths -> 0.56f
                    HealthPeriod.Year -> 0.72f
                }
                val barWidth = (slotW * barWidthRatio).coerceAtLeast(3.dp.toPx())
                val corner = CornerRadius(minOf(barWidth * 0.34f, 3.5.dp.toPx()))

                entries.forEachIndexed { idx, entry ->
                    if (entry.value <= 0.0) return@forEachIndexed
                    val ratio = (entry.value / yMax).toFloat().coerceIn(0f, 1f)
                    val barH = (h * ratio).coerceAtLeast(3.dp.toPx())
                    val left = (idx + 0.5f) * slotW - barWidth / 2f
                    val top = h - barH
                    val color = when {
                        safeIndex == null -> HealthPalette.activityCoral
                        idx == safeIndex -> HealthPalette.activityCoral
                        else -> HealthPalette.activityCoral.copy(alpha = 0.90f)
                    }
                    // 下端が水平軸へぴったり接するよう角丸棒を描画
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(left, top),
                        size = Size(barWidth, barH),
                        cornerRadius = corner,
                    )
                    if (barH > corner.y * 2f) {
                        drawRect(
                            color = color,
                            topLeft = Offset(left, h - corner.y),
                            size = Size(barWidth, corner.y),
                        )
                    }
                }
            }

            // 右側 Y 軸ラベル（データに連動する 3〜4 目盛り：0 を含めて水平線と正確に位置合わせ）
            BoxWithConstraints(
                modifier = Modifier
                    .width(yAxisWidth)
                    .fillMaxHeight()
                    .padding(start = 8.dp),
            ) {
                val yMax = data.yMax.coerceAtLeast(1.0)
                val heightPx = with(density) { maxHeight.toPx() }
                val labelHalfPx = with(density) { 7.dp.toPx() }
                val labelHeightPx = with(density) { 14.dp.toPx() }
                data.yTicks.forEach { tick ->
                    val fracFromTop = (1.0 - (tick / yMax)).toFloat().coerceIn(0f, 1f)
                    val yOffset = when {
                        fracFromTop <= 0.02f -> 0
                        fracFromTop >= 0.98f -> (heightPx - labelHeightPx).roundToInt().coerceAtLeast(0)
                        else -> (heightPx * fracFromTop - labelHalfPx).roundToInt()
                    }
                    Text(
                        text = data.metric.formatValue(tick),
                        style = HealthPalette.tabularStyle,
                        fontSize = 11.sp,
                        color = secondaryInk,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .offset { IntOffset(0, yOffset) },
                    )
                }
            }
        }

        Spacer(Modifier.height(5.dp))

        // 下段：X 軸ラベル（日・月・6か月は区切り破線の右側に揃え、週・年はスロット中央揃え）
        when (data.period) {
            HealthPeriod.Week, HealthPeriod.Year -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = yAxisWidth),
                ) {
                    entries.forEach { entry ->
                        Text(
                            text = entry.axisLabel,
                            fontSize = if (data.period == HealthPeriod.Year) 10.sp else 11.sp,
                            lineHeight = 12.sp,
                            color = secondaryInk,
                            textAlign = TextAlign.Center,
                            maxLines = if (data.period == HealthPeriod.Year) 2 else 1,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            else -> {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .padding(end = yAxisWidth),
                ) {
                    val slotWidthPx = if (entries.isNotEmpty()) {
                        with(density) { maxWidth.toPx() } / entries.size.toFloat()
                    } else 0f
                    entries.forEachIndexed { idx, entry ->
                        if (entry.axisLabel.isNotEmpty()) {
                            val leftPx = (idx * slotWidthPx + with(density) { 3.dp.toPx() }).roundToInt()
                            Text(
                                text = entry.axisLabel,
                                style = HealthPalette.tabularStyle,
                                fontSize = 11.sp,
                                color = secondaryInk,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Visible,
                                modifier = Modifier.offset { IntOffset(leftPx, 0) },
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

/** 2期間比較の横棒ハイライトカード（PDF 2–3, 5, 7–10ページ準拠）。 */
@Composable
internal fun HealthComparisonHighlightCard(
    highlight: HealthComparisonHighlight,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val maxVal = maxOf(highlight.currentValue, highlight.previousValue, 0.0001)
    val currentFraction = (highlight.currentValue / maxVal).toFloat().coerceIn(0.18f, 1f)
    val previousFraction = (highlight.previousValue / maxVal).toFloat().coerceIn(0.18f, 1f)
    val cardShape = RoundedCornerShape(18.dp)
    val barShape = RoundedCornerShape(6.dp)
    val primaryInk = HealthPalette.primaryInk(dark)
    val secondaryInk = HealthPalette.secondaryInk(dark)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(HealthPalette.cardBackground(dark), cardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HealthFlameIcon(modifier = Modifier.size(14.dp))
            Text(
                text = highlight.metric.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = HealthPalette.activityCoral,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = highlight.sentence,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = primaryInk,
        )
        ComparisonBarRow(
            valueText = highlight.metric.formatValue(highlight.currentValue),
            unit = highlight.metric.dailyUnit,
            barLabel = highlight.currentLabel,
            fraction = currentFraction,
            barColor = HealthPalette.activityCoral,
            barShape = barShape,
            primaryInk = primaryInk,
            secondaryInk = secondaryInk,
        )
        ComparisonBarRow(
            valueText = highlight.metric.formatValue(highlight.previousValue),
            unit = highlight.metric.dailyUnit,
            barLabel = highlight.previousLabel,
            fraction = previousFraction,
            barColor = HealthPalette.mutedBar(dark),
            barShape = barShape,
            primaryInk = primaryInk,
            secondaryInk = secondaryInk,
        )
    }
}

@Composable
private fun ComparisonBarRow(
    valueText: String,
    unit: String,
    barLabel: String,
    fraction: Float,
    barColor: Color,
    barShape: RoundedCornerShape,
    primaryInk: Color,
    secondaryInk: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = valueText,
                style = HealthPalette.tabularStyle,
                fontSize = 24.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Bold,
                color = primaryInk,
            )
            Text(
                text = unit,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = secondaryInk,
                modifier = Modifier.padding(bottom = 2.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .height(26.dp)
                .clip(barShape)
                .background(barColor, barShape)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = barLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}

/** 過去7日間の平均線付きミニ縦棒ハイライトカード（PDF 2, 4, 7, 9ページ準拠）。 */
@Composable
internal fun HealthWeeklyAverageCard(
    highlight: HealthWeeklyHighlight,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(18.dp)
    val primaryInk = HealthPalette.primaryInk(dark)
    val secondaryInk = HealthPalette.secondaryInk(dark)
    val mutedBar = HealthPalette.mutedBar(dark)
    val yMax = highlight.yMax.coerceAtLeast(1.0)
    val avgFraction = (highlight.averageValue / yMax).toFloat().coerceIn(0.05f, 0.95f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(HealthPalette.cardBackground(dark), cardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HealthFlameIcon(modifier = Modifier.size(14.dp))
            Text(
                text = highlight.metric.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = HealthPalette.activityCoral,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = highlight.sentence,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = primaryInk,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp),
        ) {
            val density = LocalDensity.current
            val chartHeightDp = 128.dp
            val chartHeightPx = with(density) { chartHeightDp.toPx() }
            // 上下ラベルが平均線やカード端と重ならないよう、表示上の線位置を安全域に収める。
            val visualAvgFraction = avgFraction.coerceIn(0.26f, 0.72f)
            val avgYPx = chartHeightPx * (1f - visualAvgFraction)
            val labelGapPx = with(density) { 8.dp.toPx() }
            val headingHeightPx = with(density) { 16.dp.toPx() }

            // 右側ミニ棒グラフ
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(chartHeightDp)
                    .padding(start = 136.dp),
            ) {
                val slotW = size.width / highlight.bars.size.coerceAtLeast(1).toFloat()
                val barW = (slotW * 0.52f).coerceAtLeast(4.dp.toPx())
                val corner = CornerRadius(3.dp.toPx())
                highlight.bars.forEachIndexed { idx, entry ->
                    if (entry.value <= 0.0) return@forEachIndexed
                    val ratio = (entry.value / yMax).toFloat().coerceIn(0f, 1f)
                    val barH = (size.height * ratio).coerceAtLeast(3.dp.toPx())
                    drawRoundRect(
                        color = mutedBar,
                        topLeft = Offset((idx + 0.5f) * slotW - barW / 2f, size.height - barH),
                        size = Size(barW, barH),
                        cornerRadius = corner,
                    )
                }
            }

            // 横断するコーラル色の平均線（左ラベルは上下に完全分離して絶対に文字と重ならない）
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(chartHeightDp),
            ) {
                drawLine(
                    color = HealthPalette.activityCoral,
                    start = Offset(0f, avgYPx),
                    end = Offset(size.width, avgYPx),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // 平均線の上側：「平均歩数」ラベル
            Text(
                text = highlight.metric.averageLabel,
                fontSize = 11.sp,
                color = secondaryInk,
                maxLines = 1,
                modifier = Modifier
                    .width(128.dp)
                    .offset { IntOffset(0, (avgYPx - headingHeightPx - labelGapPx).roundToInt().coerceAtLeast(0)) },
            )
            // 平均線の下側：平均数値＋単位
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier
                    .width(128.dp)
                    .offset { IntOffset(0, (avgYPx + labelGapPx).roundToInt()) },
            ) {
                Text(
                    text = highlight.metric.formatValue(highlight.averageValue),
                    style = HealthPalette.tabularStyle,
                    fontSize = 24.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryInk,
                    maxLines = 1,
                )
                Text(
                    text = highlight.metric.unit,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = secondaryInk,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }

            // 曜日ラベル
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .fillMaxWidth()
                    .padding(start = 136.dp),
            ) {
                highlight.bars.forEach { bar ->
                    Text(
                        text = bar.axisLabel,
                        fontSize = 11.sp,
                        color = secondaryInk,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/**
 * 参照画像準拠の「一目でわかる」Health サマリーヒーローウィジェット。
 * 今日の歩数・目標達成リング・進捗バー・下段3指標タイル（時間 / kcal / 距離）を1枚に集約する。
 */
@Composable
internal fun HealthOverviewHeroWidget(
    record: RunRecord,
    dailyGoal: Long,
    dark: Boolean,
    onOpenMetric: (HealthMetric) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeGoal = dailyGoal.coerceAtLeast(1L)
    val rawRatio = (record.steps.toFloat() / safeGoal.toFloat()).coerceIn(0f, 1f)
    val percent = ((record.steps.toDouble() / safeGoal.toDouble()) * 100.0).toInt().coerceIn(0, 999)
    val motionScale = LocalSystemMotionScale.current
    val animatedRatio by animateFloatAsState(
        targetValue = rawRatio,
        animationSpec = spring(
            dampingRatio = 0.88f,
            stiffness = scaledSpringStiffness(300f, motionScale),
        ),
        label = "Health目標進捗",
    )

    val cardShape = RoundedCornerShape(26.dp)
    val tileShape = RoundedCornerShape(16.dp)
    val primaryInk = HealthPalette.primaryInk(dark)
    val secondaryInk = HealthPalette.secondaryInk(dark)
    val ringTrack = if (dark) Color(0xFF423632) else Color(0xFFEAE3DE)
    val ringDot = if (dark) Color(0xFFA7D4A0) else Color(0xFF4D9F5B)
    val barTrack = if (dark) Color(0xFF423632) else Color(0xFFEAE3DE)
    val mintColor = if (dark) Color(0xFF83D59A) else Color(0xFF16A34A)
    val amberColor = if (dark) Color(0xFFF5B965) else Color(0xFFD97706)
    val blueColor = if (dark) Color(0xFF6DA6FF) else Color(0xFF2563EB)
    val cardBorder = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
    val tileBg = if (dark) Color.White.copy(alpha = 0.04f) else Color(0xFFF6F6FA)
    val tileBorder = if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)

    val backgroundBrush = if (dark) {
        Brush.verticalGradient(listOf(Color(0xD128262F), Color(0xB31D1C23)))
    } else {
        Brush.verticalGradient(listOf(Color(0xEBFFFFFF), Color(0xCCF7F8FB)))
    }

    val minutes = (record.activeMillis / 60_000L).coerceAtLeast(0L)
    val calories = HealthMetric.ActiveEnergy.formatValue(record.calories)
    val distanceMeters = record.distanceMeters.coerceAtLeast(0.0)
    val (distanceValue, distanceUnit) = if (distanceMeters >= 1_000.0) {
        HealthMetric.Distance.formatValue(distanceMeters / 1_000.0) to "km"
    } else {
        HealthMetric.Steps.formatValue(distanceMeters) to "m"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidSoftGlassClickable(cardShape, dark) { onOpenMetric(HealthMetric.Steps) }
            .background(backgroundBrush, cardShape)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 上段：今日の歩数（左）＋ 目標達成リング（右）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = HealthMetric.Steps.formatValue(record.steps.toDouble()),
                    style = HealthPalette.tabularStyle,
                    fontSize = 38.sp,
                    lineHeight = 40.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1.0).sp,
                    color = primaryInk,
                    maxLines = 1,
                )
                Text(
                    text = "歩",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = secondaryInk,
                    modifier = Modifier.padding(bottom = 5.dp),
                )
            }
            Box(
                modifier = Modifier.size(64.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val strokeW = 8.dp.toPx()
                    val inset = strokeW / 2f
                    val arcSize = Size(size.width - strokeW, size.height - strokeW)
                    drawArc(
                        color = ringTrack,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokeW, cap = StrokeCap.Round),
                    )
                    val sweep = (animatedRatio * 360f).coerceIn(0f, 360f)
                    if (sweep > 0.5f) {
                        drawArc(
                            color = ringDot,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokeW, cap = StrokeCap.Round),
                        )
                    } else {
                        // 0%時も上端に控えめな開始ドットを描き、リングの視認性を保つ。
                        drawCircle(
                            color = ringDot,
                            radius = strokeW * 0.42f,
                            center = Offset(size.width / 2f, inset),
                        )
                    }
                }
                Text(
                    text = "$percent%",
                    style = HealthPalette.tabularStyle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryInk,
                    maxLines = 1,
                )
            }
        }

        // 中段：横長プログレスバー（コーラル〜アンバー）
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp),
        ) {
            val radius = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(
                color = barTrack,
                size = size,
                cornerRadius = radius,
            )
            val fillWidth = (size.width * animatedRatio).coerceAtLeast(size.height * 1.6f).coerceAtMost(size.width)
            drawRoundRect(
                brush = Brush.horizontalGradient(listOf(HealthPalette.activityCoral, Color(0xFFF5C370))),
                size = Size(fillWidth, size.height),
                cornerRadius = radius,
            )
        }

        // 下段：3 列サマリータイル（時間 / kcal / 距離）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HeroMetricSubTile(
                unit = "分",
                valueText = HealthMetric.Steps.formatValue(minutes.toDouble()),
                iconTint = mintColor,
                tileBg = tileBg,
                tileBorder = tileBorder,
                tileShape = tileShape,
                primaryInk = primaryInk,
                secondaryInk = secondaryInk,
                dark = dark,
                onClick = { onOpenMetric(HealthMetric.ActiveTime) },
                modifier = Modifier.weight(1f),
                icon = { HealthClockGlyph(tint = mintColor, modifier = Modifier.size(16.dp)) },
            )
            HeroMetricSubTile(
                unit = "kcal",
                valueText = calories,
                iconTint = amberColor,
                tileBg = tileBg,
                tileBorder = tileBorder,
                tileShape = tileShape,
                primaryInk = primaryInk,
                secondaryInk = secondaryInk,
                dark = dark,
                onClick = { onOpenMetric(HealthMetric.ActiveEnergy) },
                modifier = Modifier.weight(1f),
                icon = { HealthFlameIcon(tint = amberColor, modifier = Modifier.size(16.dp)) },
            )
            HeroMetricSubTile(
                unit = distanceUnit,
                valueText = distanceValue,
                iconTint = blueColor,
                tileBg = tileBg,
                tileBorder = tileBorder,
                tileShape = tileShape,
                primaryInk = primaryInk,
                secondaryInk = secondaryInk,
                dark = dark,
                onClick = { onOpenMetric(HealthMetric.Distance) },
                modifier = Modifier.weight(1f),
                icon = { HealthPinGlyph(tint = blueColor, modifier = Modifier.size(16.dp)) },
            )
        }
    }
}

@Composable
private fun HeroMetricSubTile(
    unit: String,
    valueText: String,
    iconTint: Color,
    tileBg: Color,
    tileBorder: Color,
    tileShape: RoundedCornerShape,
    primaryInk: Color,
    secondaryInk: Color,
    dark: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .liquidSoftGlassClickable(tileShape, dark, onClick)
            .background(tileBg, tileShape)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            icon()
            Text(
                text = unit,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = secondaryInk,
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            text = valueText,
            style = HealthPalette.tabularStyle,
            fontSize = 24.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            color = primaryInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HealthClockGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = size.minDimension * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(tint, radius = size.minDimension * 0.42f, style = stroke)
        drawLine(tint, center, Offset(center.x, size.height * 0.28f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        drawLine(tint, center, Offset(size.width * 0.68f, center.y + size.height * 0.06f), strokeWidth = stroke.width, cap = StrokeCap.Round)
    }
}

@Composable
private fun HealthPinGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.5f, h * 0.90f)
            cubicTo(w * 0.18f, h * 0.62f, w * 0.16f, h * 0.36f, w * 0.28f, h * 0.22f)
            cubicTo(w * 0.38f, h * 0.09f, w * 0.62f, h * 0.09f, w * 0.72f, h * 0.22f)
            cubicTo(w * 0.84f, h * 0.36f, w * 0.82f, h * 0.62f, w * 0.5f, h * 0.90f)
            close()
        }
        drawPath(path, color = tint)
        drawCircle(Color(0xFF0E1420), radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.38f))
    }
}

/** 概要タブ用のコンパクトな7日間ミニバー（カード右端用）。 */
@Composable
internal fun HealthMiniWeekBars(
    values: List<Double>,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val muted = HealthPalette.mutedBar(dark)
    val maxVal = (values.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val slotW = size.width / values.size.toFloat()
        val barW = (slotW * 0.56f).coerceAtLeast(3.dp.toPx())
        val corner = CornerRadius(2.dp.toPx())
        values.forEachIndexed { idx, value ->
            val active = idx == values.lastIndex && value > 0.0
            val barH = if (value > 0.0) {
                (size.height * (value / maxVal).toFloat()).coerceAtLeast(3.dp.toPx())
            } else {
                2.dp.toPx()
            }
            drawRoundRect(
                color = when {
                    active -> HealthPalette.activityCoral
                    value > 0.0 -> muted
                    else -> muted.copy(alpha = 0.25f)
                },
                topLeft = Offset((idx + 0.5f) * slotW - barW / 2f, size.height - barH),
                size = Size(barW, barH),
                cornerRadius = corner,
            )
        }
    }
}
