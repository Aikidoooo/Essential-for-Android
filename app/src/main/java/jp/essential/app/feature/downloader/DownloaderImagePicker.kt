package jp.essential.app.feature.downloader

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jp.essential.app.R
import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.liquidGlass
import jp.essential.app.ui.theme.LocalEssentialDark
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 候補画像の選択数と複数枚時の「全選択」のみを配置したコンパクトなツールバー。
 */
@Composable
internal fun ImageSelectionToolbar(
    totalCount: Int,
    selectedCount: Int,
    enabled: Boolean,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onMuted = MaterialTheme.colorScheme.onSurfaceVariant
    val allSelected = totalCount > 0 && selectedCount >= totalCount
    val shape = RoundedCornerShape(18.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = "$selectedCount",
                style = MaterialTheme.typography.titleMedium.merge(
                    TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold),
                ),
                color = if (selectedCount > 0) accent else onSurface,
                maxLines = 1,
            )
            Text(
                text = "/ $totalCount",
                style = MaterialTheme.typography.bodyMedium.merge(
                    TextStyle(fontFeatureSettings = "tnum"),
                ),
                color = onMuted,
                maxLines = 1,
            )
        }

        if (totalCount > 1 && !allSelected) {
            ToolbarSelectAllPill(
                enabled = enabled,
                emphasized = selectedCount == 0,
                onClick = onSelectAll,
            )
        }
    }
}

@Composable
private fun ToolbarSelectAllPill(
    enabled: Boolean,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    val isDark = LocalEssentialDark.current
    val accent = MaterialTheme.colorScheme.primary
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "全選択ピル押下",
    )
    val containerColor = when {
        emphasized -> accent.copy(alpha = if (isDark) 0.24f else 0.16f)
        isDark -> Color.White.copy(alpha = 0.09f)
        else -> Color.Black.copy(alpha = 0.06f)
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        emphasized -> accent
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(containerColor)
            .border(
                width = 0.8.dp,
                color = if (emphasized) accent.copy(alpha = 0.45f) else Color.White.copy(alpha = if (isDark) 0.14f else 0.35f),
                shape = CircleShape,
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "全選択",
            style = MaterialTheme.typography.labelLarge.merge(
                TextStyle(fontWeight = FontWeight.Medium),
            ),
            color = contentColor,
            maxLines = 1,
        )
    }
}

/**
 * 読み込み中のグリッド骨格。候補画像と同じ2列比率でレイアウトの揺れを防ぐ。
 */
@Composable
internal fun ImageSelectionLoadingGrid(
    columns: Int = 2,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalEssentialDark.current
    val placeholderColor = if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f)
    val tileAspect = 0.9f

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DownloaderProgressBar(modifier = Modifier.fillMaxWidth(), progress = null)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(columns) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(tileAspect)
                        .clip(RoundedCornerShape(18.dp))
                        .background(placeholderColor)
                        .liquidGlass(RoundedCornerShape(18.dp)),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(columns) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(tileAspect)
                        .clip(RoundedCornerShape(18.dp))
                        .background(placeholderColor.copy(alpha = if (isDark) 0.04f else 0.03f)),
                )
            }
        }
    }
}

/**
 * 取得エラーまたは未取得時に表示する静かな状態カード。
 */
@Composable
internal fun ImageSelectionNoticeCard(
    message: String,
    isError: Boolean,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalEssentialDark.current
    val shape = RoundedCornerShape(18.dp)
    val accent = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(shape)
            .border(
                width = if (isError) 1.dp else 0.dp,
                color = if (isError) accent.copy(alpha = if (isDark) 0.45f else 0.35f) else Color.Transparent,
                shape = shape,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isError) accent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionLabel != null && onAction != null) {
            GlassButton(
                onClick = onAction,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(actionLabel)
            }
        }
    }
}

/**
 * 写真そのものを主役にしたサムネイルタイル。
 * タップで選択切替、長押しでUIのない全画面プレビューを開く。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ImageCandidateCard(
    candidate: ImageCandidate,
    selected: Boolean,
    enabled: Boolean,
    loadPreview: suspend (ImageCandidate) -> Bitmap?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    previewKey: String = "",
    loadExpandedPreview: suspend (ImageCandidate) -> Bitmap? = loadPreview,
    selectionOrder: Int? = null,
    onOpenGalleryPreview: (() -> Unit)? = null,
) {
    var showLocalPreview by remember(candidate.url) { mutableStateOf(false) }
    var previewFailed by remember(candidate.url) { mutableStateOf(false) }
    val preview by produceState<Bitmap?>(null, candidate.url) {
        try {
            value = loadPreview(candidate)
            previewFailed = value == null
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            previewFailed = true
        }
    }

    val isDark = LocalEssentialDark.current
    val accent = MaterialTheme.colorScheme.primary
    val outerShape = RoundedCornerShape(18.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.968f
            selected -> 0.988f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 620f),
        label = "画像タイル押下スケール",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) accent else Color.White.copy(alpha = if (isDark) 0.14f else 0.40f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 480f),
        label = "画像タイル枠色",
    )
    val openPreview = {
        if (onOpenGalleryPreview != null) onOpenGalleryPreview() else showLocalPreview = true
    }
    val metaLabel = buildMetaLabel(candidate)

    Box(
        modifier = modifier
            .aspectRatio(0.9f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(outerShape)
            .background(if (isDark) Color(0xFF14161A) else Color(0xFFEBEEF3))
            .liquidGlass(outerShape, sampleBackdrop = false)
            .border(
                width = if (selected) 2.5.dp else 0.8.dp,
                color = borderColor,
                shape = outerShape,
            ),
    ) {
        val bitmap = preview
        Box(
            modifier = Modifier
                .fillMaxSize()
                .combinedClickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true),
                    onClick = onToggle,
                    onLongClick = openPreview,
                    onLongClickLabel = "拡大プレビュー",
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = candidate.label,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else if (previewFailed) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .padding(10.dp)
                        .semantics { contentDescription = candidate.label },
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "読込失敗",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            } else {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(26.dp)
                        .semantics { contentDescription = candidate.label },
                    strokeWidth = 2.5.dp,
                    color = accent,
                    trackColor = Color.White.copy(alpha = 0.18f),
                )
            }
        }

        // 選択時だけごく控えめなティントを重ね、写真の視認性を落とさない。
        if (selected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(accent.copy(alpha = 0.08f)),
            )
        }

        // 下部メタ用の薄いグラデーションスクリム。
        if (metaLabel != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(42.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)),
                        ),
                    ),
            )
        }

        // 右上の番号付き選択バッジ（`isToggleable()` として独立操作可能）。
        SelectionOrderBadge(
            selected = selected,
            order = selectionOrder,
            enabled = enabled,
            onToggle = onToggle,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
        )

        // 左下: 解像度・種別の最小メタ情報。
        if (metaLabel != null) {
            Text(
                text = metaLabel,
                style = MaterialTheme.typography.labelSmall.merge(
                    TextStyle(
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.Medium,
                    ),
                ),
                color = Color.White.copy(alpha = 0.94f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 9.dp, vertical = 9.dp),
            )
        }
    }

    if (showLocalPreview) {
        ImageExpandedPreviewDialog(
            candidates = listOf(candidate),
            initialIndex = 0,
            previewKey = previewKey,
            loadExpandedPreview = loadExpandedPreview,
            onDismiss = { showLocalPreview = false },
        )
    }
}

@Composable
private fun SelectionOrderBadge(
    selected: Boolean,
    order: Int?,
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.0f else 0.94f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 640f),
        label = "選択バッジスケール",
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) accent else Color.Black.copy(alpha = 0.34f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
        label = "選択バッジ背景",
    )

    Box(
        modifier = modifier
            .size(28.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(bgColor)
            .border(
                width = if (selected) 1.dp else 1.5.dp,
                color = if (selected) Color.White.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.86f),
                shape = CircleShape,
            )
            .toggleable(
                value = selected,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = { onToggle() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            if (order != null) {
                Text(
                    text = order.toString(),
                    style = MaterialTheme.typography.labelSmall.merge(
                        TextStyle(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                    ),
                    color = onAccent,
                    maxLines = 1,
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_task_check),
                    contentDescription = null,
                    tint = onAccent,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

private fun buildMetaLabel(candidate: ImageCandidate): String? {
    val isVideoThumb = candidate.label.contains("サムネイル")
    val dims = when {
        candidate.width != null && candidate.height != null -> "${candidate.width}×${candidate.height}"
        candidate.width != null -> "${candidate.width}px"
        else -> null
    }
    return when {
        isVideoThumb && dims != null -> "サムネイル · $dims"
        isVideoThumb -> "動画サムネイル"
        dims != null -> dims
        else -> null
    }
}

/**
 * UIを一切置かず画像だけを全画面表示するプレビュービューア。
 * ピンチ・ダブルタップズーム、下スワイプ縮小クローズ、空白部分タップクローズに対応する。
 */
@Composable
internal fun ImageExpandedPreviewDialog(
    candidates: List<ImageCandidate>,
    initialIndex: Int,
    previewKey: String,
    loadExpandedPreview: suspend (ImageCandidate) -> Bitmap?,
    onDismiss: () -> Unit,
) {
    if (candidates.isEmpty()) return
    val safeInitial = initialIndex.coerceIn(0, candidates.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { candidates.size })
    var isZoomed by remember { mutableStateOf(false) }
    var dismissDragFraction by remember { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val backdropAlpha = (1f - dismissDragFraction * 0.78f).coerceIn(0.22f, 1f)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = backdropAlpha)),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !isZoomed && dismissDragFraction <= 0.001f,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val item = candidates[page]
                ZoomablePreviewPage(
                    candidate = item,
                    previewKey = previewKey,
                    loadExpandedPreview = loadExpandedPreview,
                    onZoomChanged = { zoomed ->
                        if (page == pagerState.currentPage) isZoomed = zoomed
                    },
                    onDismissDragChanged = { fraction ->
                        if (page == pagerState.currentPage) dismissDragFraction = fraction
                    },
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

/** `ContentScale.Fit` で描画される画像の実際の表示矩形を算出する。 */
private fun calculateFitImageBounds(containerSize: IntSize, bitmap: Bitmap?): Rect {
    if (bitmap == null || containerSize.width <= 0 || containerSize.height <= 0 ||
        bitmap.width <= 0 || bitmap.height <= 0
    ) {
        return Rect.Zero
    }
    val cw = containerSize.width.toFloat()
    val ch = containerSize.height.toFloat()
    val scale = minOf(cw / bitmap.width.toFloat(), ch / bitmap.height.toFloat())
    val drawnWidth = bitmap.width * scale
    val drawnHeight = bitmap.height * scale
    val left = (cw - drawnWidth) / 2f
    val top = (ch - drawnHeight) / 2f
    return Rect(left, top, left + drawnWidth, top + drawnHeight)
}

@Composable
private fun ZoomablePreviewPage(
    candidate: ImageCandidate,
    previewKey: String,
    loadExpandedPreview: suspend (ImageCandidate) -> Bitmap?,
    onZoomChanged: (Boolean) -> Unit,
    onDismissDragChanged: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissDistancePx = with(density) { 140.dp.toPx() }
    val dismissVelocityPx = with(density) { 820.dp.toPx() }

    var failed by remember(candidate.url, previewKey) { mutableStateOf(false) }
    val expanded by produceState<Bitmap?>(null, candidate.url, previewKey) {
        try {
            value = loadExpandedPreview(candidate)
            failed = value == null
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            failed = true
        } catch (_: OutOfMemoryError) {
            failed = true
        }
    }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var targetZoom by remember(candidate.url, previewKey) { mutableFloatStateOf(1f) }
    val zoomAnim = remember(candidate.url, previewKey) { Animatable(1f) }
    val offsetXAnim = remember(candidate.url, previewKey) { Animatable(0f) }
    val offsetYAnim = remember(candidate.url, previewKey) { Animatable(0f) }
    val dismissOffsetY = remember(candidate.url, previewKey) { Animatable(0f) }

    fun updateDismissFraction(offsetY: Float) {
        val divisor = (containerSize.height * 0.45f).coerceAtLeast(1f)
        onDismissDragChanged((offsetY / divisor).coerceIn(0f, 1f))
    }

    fun clampOffset(x: Float, y: Float, zoom: Float): Pair<Float, Float> {
        val maxX = (containerSize.width * (zoom - 1f)) / 2f
        val maxY = (containerSize.height * (zoom - 1f)) / 2f
        return x.coerceIn(-maxX, maxX) to y.coerceIn(-maxY, maxY)
    }

    var lastImageTapTime by remember(candidate.url, previewKey) { mutableStateOf(0L) }
    var lastImageTapPosition by remember(candidate.url, previewKey) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            // ピンチズーム（常時）・拡大中パン・下スワイプ縮小クローズ・空白即タップクローズ・画像内ダブルタップを単一経路で処理する。
            .pointerInput(candidate.url, previewKey, containerSize, expanded) {
                val touchSlop = viewConfiguration.touchSlop
                val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                val doubleTapSlop = viewConfiguration.touchSlop * 4f
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPosition = down.position
                    val downTime = down.uptimeMillis
                    val velocityTracker = VelocityTracker()
                    var totalDx = 0f
                    var totalDy = 0f
                    var movedBeyondSlop = false
                    var draggingDismiss = false
                    var pinching = false
                    var lastUpTime = downTime

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            event.changes.firstOrNull()?.let { lastUpTime = it.uptimeMillis }
                            break
                        }

                        if (pressed.size >= 2) {
                            pinching = true
                            movedBeyondSlop = true
                            draggingDismiss = false
                            val gestureZoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val nextZoom = (targetZoom * gestureZoom).coerceIn(1f, 4f)
                            targetZoom = nextZoom
                            val (clampedX, clampedY) = if (nextZoom <= 1.02f) {
                                0f to 0f
                            } else {
                                clampOffset(offsetXAnim.value + pan.x, offsetYAnim.value + pan.y, nextZoom)
                            }
                            scope.launch {
                                zoomAnim.snapTo(nextZoom)
                                offsetXAnim.snapTo(clampedX)
                                offsetYAnim.snapTo(clampedY)
                                dismissOffsetY.snapTo(0f)
                            }
                            updateDismissFraction(0f)
                            onZoomChanged(nextZoom > 1.05f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (!pinching) {
                            val change = pressed.first()
                            val pan = event.calculatePan()
                            totalDx += pan.x
                            totalDy += pan.y
                            if (!movedBeyondSlop && (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop)) {
                                movedBeyondSlop = true
                            }
                            if (targetZoom > 1.05f) {
                                val (clampedX, clampedY) = clampOffset(
                                    offsetXAnim.value + pan.x,
                                    offsetYAnim.value + pan.y,
                                    targetZoom,
                                )
                                scope.launch {
                                    offsetXAnim.snapTo(clampedX)
                                    offsetYAnim.snapTo(clampedY)
                                }
                                if (change.positionChanged()) change.consume()
                            } else {
                                if (!draggingDismiss && totalDy > touchSlop && abs(totalDy) > abs(totalDx) * 1.15f) {
                                    draggingDismiss = true
                                }
                                if (draggingDismiss) {
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    val nextY = max(0f, dismissOffsetY.value + pan.y)
                                    scope.launch { dismissOffsetY.snapTo(nextY) }
                                    updateDismissFraction(nextY)
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                    }

                    if (!pinching && !movedBeyondSlop && !draggingDismiss) {
                        val imageRect = calculateFitImageBounds(containerSize, expanded)
                        val tappedOutside = targetZoom <= 1.05f &&
                            (imageRect == Rect.Zero || !imageRect.contains(downPosition))
                        if (tappedOutside) {
                            // 空白部分のタップはダブルタップ待ちを挟まず即座に縮小して閉じる。
                            onDismiss()
                            return@awaitEachGesture
                        }
                        val dt = lastUpTime - lastImageTapTime
                        val dist = (downPosition - lastImageTapPosition).getDistance()
                        if (dt in 1..doubleTapTimeout && dist <= doubleTapSlop) {
                            lastImageTapTime = 0L
                            scope.launch {
                                if (zoomAnim.value > 1.05f) {
                                    targetZoom = 1f
                                    onZoomChanged(false)
                                    launch { zoomAnim.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 420f)) }
                                    launch { offsetXAnim.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 420f)) }
                                    launch { offsetYAnim.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 420f)) }
                                } else {
                                    val nextZoom = 2.5f
                                    targetZoom = nextZoom
                                    onZoomChanged(true)
                                    val centerX = containerSize.width / 2f
                                    val centerY = containerSize.height / 2f
                                    val rawX = (centerX - downPosition.x) * (nextZoom - 1f)
                                    val rawY = (centerY - downPosition.y) * (nextZoom - 1f)
                                    val (clampedX, clampedY) = clampOffset(rawX, rawY, nextZoom)
                                    launch { zoomAnim.animateTo(nextZoom, spring(dampingRatio = 0.85f, stiffness = 420f)) }
                                    launch { offsetXAnim.animateTo(clampedX, spring(dampingRatio = 0.85f, stiffness = 420f)) }
                                    launch { offsetYAnim.animateTo(clampedY, spring(dampingRatio = 0.85f, stiffness = 420f)) }
                                }
                            }
                        } else {
                            lastImageTapTime = lastUpTime
                            lastImageTapPosition = downPosition
                        }
                    }

                    if (draggingDismiss) {
                        val velocityY = velocityTracker.calculateVelocity().y
                        if (dismissOffsetY.value > dismissDistancePx || velocityY > dismissVelocityPx) {
                            onDismissDragChanged(1f)
                            onDismiss()
                        } else {
                            scope.launch {
                                dismissOffsetY.animateTo(0f, spring(dampingRatio = 0.84f, stiffness = 460f)) {
                                    updateDismissFraction(value)
                                }
                                onDismissDragChanged(0f)
                            }
                        }
                    }
                    if (targetZoom <= 1.05f) {
                        targetZoom = 1f
                        onZoomChanged(false)
                        scope.launch {
                            zoomAnim.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 420f))
                            offsetXAnim.snapTo(0f)
                            offsetYAnim.snapTo(0f)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val dragOffset = dismissOffsetY.value
        val dragFraction = (dragOffset / (containerSize.height * 0.45f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val combinedScale = zoomAnim.value * (1f - dragFraction * 0.22f)

        val bitmap = expanded
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "拡大プレビュー",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = combinedScale
                        scaleY = combinedScale
                        translationX = offsetXAnim.value
                        translationY = offsetYAnim.value + dragOffset
                    },
            )
        } else if (failed) {
            Text(
                text = "プレビューを読み込めませんでした",
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.5.dp,
                trackColor = Color.White.copy(alpha = 0.20f),
            )
        }
    }
}
