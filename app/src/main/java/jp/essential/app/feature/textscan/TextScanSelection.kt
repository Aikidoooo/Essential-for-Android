package jp.essential.app.feature.textscan

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.feature.scanner.scannerSafeArea
import jp.essential.app.ui.GlassBackButton
import jp.essential.app.ui.GlassBackdropScope
import jp.essential.app.ui.GlassFeatureTitle
import jp.essential.app.ui.LocalRadialGestureGate
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.liquidGlass
import jp.essential.app.ui.scaledSpringStiffness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** 読み取り範囲の指定方式。手描き囲み（円・自由曲線）と Windows 風の矩形ドラッグ選択を提供する。 */
internal enum class ScanSelectionTool(val label: String) {
    Lasso("囲み"),
    Rectangle("四角"),
}

private val regionsSaver = listSaver<List<ScanRegion>, ArrayList<Float>>(
    save = { regions -> regions.map { region -> ArrayList(region.points.flatMap { listOf(it.x, it.y) }) } },
    restore = { values -> values.map { values -> ScanRegion(values.chunked(2).map { ScanPoint(it[0], it[1]) }) } },
)

@Composable
internal fun TextScanSelectionScreen(uri: Uri, busy: Boolean, error: String?,
    onBack: () -> Unit, onRead: (Bitmap, List<ScanRegion>) -> Unit) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var failure by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri) {
        try { bitmap = withContext(Dispatchers.IO) { decodeScanPhoto(context, uri) } }
        catch (cause: Exception) {
            if (cause is kotlinx.coroutines.CancellationException) throw cause
            failure = true
        }
    }
    if (bitmap != null) ScanRegionEditor(bitmap!!, uri.toString(), busy, error, onBack, onRead)
    else Surface(Modifier.fillMaxSize(), color = Color(0xFF101623), contentColor = Color.White) {
        BackHandler(onBack = onBack)
        Column(Modifier.fillMaxSize().scannerSafeArea().padding(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            GlassBackButton(onClick = onBack)
            if (failure) Text("写真を開けませんでした。別の写真を選んでください。")
            else { CircularProgressIndicator(); Text("写真を準備しています") }
        }
    }
}

@Composable
internal fun ScanRegionEditor(photo: Bitmap, photoKey: String, busy: Boolean, error: String?,
    onBack: () -> Unit, onRead: (Bitmap, List<ScanRegion>) -> Unit) {
    var regions by rememberSaveable(photoKey, stateSaver = regionsSaver) { mutableStateOf(emptyList<ScanRegion>()) }
    var selectionTool by rememberSaveable(photoKey) { mutableStateOf(ScanSelectionTool.Lasso) }
    var stroke by remember(photoKey) { mutableStateOf(emptyList<ScanPoint>()) }
    var rectangleDrag by remember(photoKey) { mutableStateOf<Pair<ScanPoint, ScanPoint>?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var warning by remember { mutableStateOf<String?>(null) }
    val tint = Color(0xFF8DDEFA)
    val image = remember(photo) { photo.asImageBitmap() }
    val scale = min(viewport.width.toFloat() / photo.width, viewport.height.toFloat() / photo.height)
    val width = photo.width * scale
    val height = photo.height * scale
    val bounds = Rect((viewport.width - width) / 2, (viewport.height - height) / 2,
        (viewport.width + width) / 2, (viewport.height + height) / 2)
    fun normalized(point: Offset) = ScanPoint(((point.x - bounds.left) / bounds.width).coerceIn(0f, 1f),
        ((point.y - bounds.top) / bounds.height).coerceIn(0f, 1f))

    // 読み取り判定の囲み・選択操作中は、円を描いたときのアプリドロワー誤発動を無効化する。
    val radialGate = LocalRadialGestureGate.current
    DisposableEffect(radialGate) {
        radialGate?.acquireSuppression()
        onDispose { radialGate?.releaseSuppression() }
    }

    BackHandler { if (!busy) onBack() }
    GlassBackdropScope(Modifier.fillMaxSize(), background = {
        Box(Modifier.fillMaxSize().background(Color(0xFF101623)))
    }) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(
                Modifier.fillMaxSize().scannerSafeArea().padding(horizontal = 18.dp, vertical = 14.dp).testTag("text-scan-selection"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassBackButton(onClick = { if (!busy) onBack() })
                    GlassFeatureTitle("読み取り範囲", Modifier.testTag("text-scan-title"))
                }
                Box(Modifier.fillMaxWidth().weight(1f).onSizeChanged { viewport = it }) {
                    Canvas(Modifier.fillMaxSize().testTag("text-scan-photo").semantics {
                        contentDescription = if (selectionTool == ScanSelectionTool.Rectangle) {
                            "写真上で読み取りたい範囲を四角くドラッグ"
                        } else {
                            "写真上で読み取りたい範囲を指で囲む"
                        }
                    }.pointerInput(photoKey, viewport, busy, selectionTool) {
                        if (!busy && bounds.width > 0 && bounds.height > 0) awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (!bounds.contains(down.position)) {
                                stroke = emptyList()
                                rectangleDrag = null
                                return@awaitEachGesture
                            }
                            warning = null
                            val anchor = normalized(down.position)
                            val firstDrag = awaitTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                            } ?: run {
                                stroke = emptyList()
                                rectangleDrag = null
                                return@awaitEachGesture
                            }
                            val firstPoint = normalized(firstDrag.position)
                            if (selectionTool == ScanSelectionTool.Rectangle) {
                                stroke = emptyList()
                                rectangleDrag = anchor to firstPoint
                            } else {
                                rectangleDrag = null
                                stroke = if (firstPoint == anchor) listOf(anchor) else listOf(anchor, firstPoint)
                            }
                            val finished = drag(firstDrag.id) { change ->
                                change.consume()
                                val point = normalized(change.position)
                                if (selectionTool == ScanSelectionTool.Rectangle) {
                                    rectangleDrag = anchor to point
                                } else if (stroke.isNotEmpty()) {
                                    val previous = stroke.last()
                                    if (stroke.size < 2048 && (kotlin.math.abs(previous.x - point.x) + kotlin.math.abs(previous.y - point.y)) > .001f) {
                                        stroke = stroke + point
                                    }
                                }
                            }
                            if (!finished) {
                                stroke = emptyList()
                                rectangleDrag = null
                                return@awaitEachGesture
                            }
                            if (selectionTool == ScanSelectionTool.Rectangle) {
                                rectangleDrag?.let { (a, b) ->
                                    val left = min(a.x, b.x)
                                    val right = max(a.x, b.x)
                                    val top = min(a.y, b.y)
                                    val bottom = max(a.y, b.y)
                                    val region = ScanRegion(
                                        listOf(
                                            ScanPoint(left, top),
                                            ScanPoint(right, top),
                                            ScanPoint(right, bottom),
                                            ScanPoint(left, bottom),
                                        ),
                                    )
                                    if (region.isValid() && regions.size < 30) {
                                        regions = regions + region
                                    } else {
                                        warning = if (regions.size >= 30) "一度に選べる範囲は30個までです。" else "読み取りたい文字が入るように四角くドラッグしてください。"
                                    }
                                }
                                rectangleDrag = null
                            } else {
                                if (stroke.isNotEmpty()) {
                                    val region = ScanRegion(stroke)
                                    if (region.isValid() && regions.size < 30) regions = regions + region
                                    else warning = if (regions.size >= 30) "一度に選べる範囲は30個までです。" else "文字の周りをぐるっと囲んでください。"
                                }
                                stroke = emptyList()
                            }
                        }
                    }) {
                        if (bounds.width <= 0 || bounds.height <= 0) return@Canvas
                        drawImage(image, dstOffset = IntOffset(bounds.left.toInt(), bounds.top.toInt()),
                            dstSize = IntSize(bounds.width.toInt(), bounds.height.toInt()))
                        fun path(points: List<ScanPoint>, closed: Boolean): Path = Path().apply {
                            points.forEachIndexed { index, point ->
                                val x = bounds.left + point.x * bounds.width
                                val y = bounds.top + point.y * bounds.height
                                if (index == 0) moveTo(x, y) else lineTo(x, y)
                            }
                            if (closed) close()
                        }
                        regions.forEach { region ->
                            val path = path(region.points, true)
                            drawPath(path, tint.copy(alpha = .18f))
                            drawPath(path, tint, style = Stroke(2.5.dp.toPx()))
                        }
                        if (stroke.size > 1) drawPath(path(stroke, false), tint, style = Stroke(2.5.dp.toPx()))
                        rectangleDrag?.let { (a, b) ->
                            val left = bounds.left + min(a.x, b.x) * bounds.width
                            val right = bounds.left + max(a.x, b.x) * bounds.width
                            val top = bounds.top + min(a.y, b.y) * bounds.height
                            val bottom = bounds.top + max(a.y, b.y) * bounds.height
                            val topLeft = Offset(left, top)
                            val rectSize = Size((right - left).coerceAtLeast(1f), (bottom - top).coerceAtLeast(1f))
                            drawRect(tint.copy(alpha = .18f), topLeft, rectSize)
                            drawRect(
                                color = tint,
                                topLeft = topLeft,
                                size = rectSize,
                                style = Stroke(
                                    width = 2.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                                ),
                            )
                            val cornerStroke = 2.6.dp.toPx()
                            val cornerLen = min(10.dp.toPx(), min(rectSize.width, rectSize.height) / 2f)
                            if (cornerLen >= 2f) {
                                // 四隅マーカーで Windows 範囲選択らしいドラッグ境界を明確にする。
                                listOf(
                                    Triple(Offset(left, top), 1f, 1f),
                                    Triple(Offset(right, top), -1f, 1f),
                                    Triple(Offset(left, bottom), 1f, -1f),
                                    Triple(Offset(right, bottom), -1f, -1f),
                                ).forEach { (corner, dx, dy) ->
                                    drawLine(Color.White, corner, Offset(corner.x + dx * cornerLen, corner.y), cornerStroke, StrokeCap.Round)
                                    drawLine(Color.White, corner, Offset(corner.x, corner.y + dy * cornerLen), cornerStroke, StrokeCap.Round)
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("選択した範囲：${regions.size}個", Modifier.testTag("text-scan-selection-count"), color = tint)
                    ScanSelectionModeToggle(
                        selected = selectionTool,
                        enabled = !busy,
                        accent = tint,
                        onSelect = { selectionTool = it; stroke = emptyList(); rectangleDrag = null },
                    )
                }
                (warning ?: error)?.let { Text(it, color = Color(0xFFFFC8A8), style = MaterialTheme.typography.bodySmall) }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                ) {
                    ScanGlassButton("ひとつ戻す", !busy && regions.isNotEmpty(), Modifier.weight(1f)) { regions = regions.dropLast(1) }
                    ScanGlassButton("すべて解除", !busy && regions.isNotEmpty(), Modifier.weight(1f)) { regions = emptyList() }
                }
                ScanGlassButton(
                    if (busy) "読み取り中…" else "選択範囲を読み取る",
                    !busy && regions.isNotEmpty(),
                    Modifier.align(Alignment.CenterHorizontally).widthIn(min = 200.dp).testTag("text-scan-read"),
                ) { onRead(photo, regions) }
            }
        }
    }
}

/** なぞり（囲み）と四角範囲選択を切り替えるコンパクトな Liquid Glass トグル。 */
@Composable
private fun ScanSelectionModeToggle(
    selected: ScanSelectionTool,
    enabled: Boolean,
    accent: Color,
    onSelect: (ScanSelectionTool) -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val motionScale = LocalSystemMotionScale.current
    Row(
        modifier = Modifier
            .liquidGlass(shape)
            .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ScanSelectionTool.entries.forEach { tool ->
            val isSelected = selected == tool
            val chipBg by animateColorAsState(
                targetValue = if (isSelected) accent.copy(alpha = 0.24f) else Color.Transparent,
                animationSpec = if (motionScale <= 0f) snap() else spring(
                    dampingRatio = 0.9f,
                    stiffness = scaledSpringStiffness(520f, motionScale),
                ),
                label = "スキャン選択方式色",
            )
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed && enabled) 0.97f else 1f,
                animationSpec = if (motionScale <= 0f) snap() else spring(stiffness = scaledSpringStiffness(560f, motionScale)),
                label = "スキャン選択方式押下",
            )
            Row(
                modifier = Modifier
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .clip(RoundedCornerShape(18.dp))
                    .background(chipBg)
                    .then(
                        if (isSelected) Modifier.border(0.8.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(18.dp))
                        else Modifier,
                    )
                    .clickable(
                        enabled = enabled,
                        interactionSource = interaction,
                        indication = null,
                        role = Role.RadioButton,
                        onClick = { onSelect(tool) },
                    )
                    .testTag("text-scan-mode-${tool.name.lowercase()}")
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Canvas(Modifier.size(14.dp)) {
                    val iconTint = if (isSelected) accent else Color.White.copy(alpha = 0.78f)
                    if (tool == ScanSelectionTool.Lasso) {
                        drawCircle(iconTint, size.minDimension * 0.36f, center, style = Stroke(1.6.dp.toPx()))
                    } else {
                        drawRect(
                            color = iconTint,
                            topLeft = Offset(size.width * 0.16f, size.height * 0.18f),
                            size = Size(size.width * 0.68f, size.height * 0.64f),
                            style = Stroke(
                                width = 1.6.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())),
                            ),
                        )
                    }
                }
                Text(
                    text = tool.label,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelected) Color.White else Color.White.copy(alpha = 0.78f),
                )
            }
        }
    }
}

/** 写真操作のボタンも、既存の軽いばね押下に合わせる。 */
@Composable
internal fun ScanGlassButton(label: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .98f else 1f,
        spring(dampingRatio = .9f, stiffness = 520f), label = "文字スキャンの押下")
    TextButton(
        onClick,
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }.liquidGlass(24.dp),
        enabled = enabled,
        interactionSource = interaction,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF8DDEFA), disabledContentColor = Color(0xFF8DDEFA).copy(alpha = .4f)),
    ) {
        Text(label)
    }
}
