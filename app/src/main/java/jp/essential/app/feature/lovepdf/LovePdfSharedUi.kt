package jp.essential.app.feature.lovepdf

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import jp.essential.app.ui.FeatureHeader
import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.GlassOutlinedButton
import jp.essential.app.ui.LiquidGlassStyle
import jp.essential.app.ui.elasticListEdges
import jp.essential.app.ui.fixedHeader
import jp.essential.app.ui.fixedHeaderMask
import jp.essential.app.ui.glassPressHighlight
import jp.essential.app.ui.readableGlassCard
import jp.essential.app.ui.theme.LocalEssentialDark
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** L❤VE PDF 専用のアクセントカラー（クリムゾンローズ系）。 */
internal val LovePdfAccent = Color(0xFFE5486D)

/** サブ画面共通のスクロール骨格。固定ヘッダーとガラス背景調和を維持する。 */
@Composable
internal fun LovePdfScaffoldList(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    val bottomPadding = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + 28.dp
    LazyColumn(
        overscrollEffect = null,
        modifier = modifier
            .fillMaxSize()
            .fixedHeaderMask()
            .elasticListEdges(),
        contentPadding = PaddingValues(
            start = 20.dp,
            top = 12.dp,
            end = 20.dp,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        fixedHeader {
            FeatureHeader(title = title, onBack = onBack)
        }
        content()
    }
}

/** L❤VE PDF 内の標準ガラスカード。 */
@Composable
internal fun LovePdfGlassSection(
    modifier: Modifier = Modifier,
    radius: Dp = 26.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .readableGlassCard(radius)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** 押下追従アニメーション付きの選択チップ／トグルタイル。 */
@Composable
internal fun LovePdfSelectableTile(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    testTag: String? = null,
) {
    val dark = LocalEssentialDark.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 580f),
        label = "タイル押下",
    )
    val shape = RoundedCornerShape(18.dp)
    val bgColor = when {
        selected -> LovePdfAccent.copy(alpha = if (dark) 0.28f else 0.16f)
        dark -> Color.White.copy(alpha = 0.08f)
        else -> Color.White.copy(alpha = 0.54f)
    }
    val borderColor = if (selected) LovePdfAccent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Column(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(bgColor, shape)
            .border(if (selected) 1.4.dp else 0.8.dp, borderColor, shape)
            .glassPressHighlight(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        horizontalAlignment = if (detail.isNullOrBlank()) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected && !dark) Color(0xFF9F1239) else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 処理中・完了・エラーを統一表示するステータスカード + 保存操作群。 */
@Composable
internal fun LovePdfResultPanel(
    busy: Boolean,
    busyLabel: String,
    output: PdfTempOutput?,
    errorMessage: String?,
    savedMessage: String?,
    allowOverwrite: Boolean,
    engine: LovePdfEngine,
    onSaved: (String) -> Unit,
    onError: (String) -> Unit,
    onBusyChange: (Boolean, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(output?.mimeType ?: "application/pdf"),
    ) { uri: Uri? ->
        val current = output ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            onBusyChange(true, "保存中...")
            runCatching { engine.writeTempToUri(current, uri) }
                .onSuccess { onSaved("指定した場所へ保存しました") }
                .onFailure { onError(it.message ?: "保存に失敗しました") }
            onBusyChange(false, "")
        }
    }

    AnimatedVisibility(
        visible = busy || output != null || errorMessage != null || savedMessage != null,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        LovePdfGlassSection {
            if (busy) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = LovePdfAccent,
                    )
                    Text(
                        text = busyLabel.ifBlank { "処理中..." },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape),
                    color = LovePdfAccent,
                )
            }

            errorMessage?.let { err ->
                Text(
                    text = err,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            savedMessage?.let { msg ->
                Text(
                    text = msg,
                    color = if (LocalEssentialDark.current) Color(0xFF86EFAC) else Color(0xFF15803D),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (!busy && output != null) {
                val orig = output.originalSizeBytes
                val ratioText = if (orig != null && orig > 0L) {
                    val diff = orig - output.sizeBytes
                    val pct = ((diff.toDouble() / orig.toDouble()) * 100.0).roundToInt()
                    if (pct > 0) {
                        "${LovePdfEngine.formatBytes(orig)} → ${LovePdfEngine.formatBytes(output.sizeBytes)} (-$pct%)"
                    } else {
                        "${LovePdfEngine.formatBytes(orig)} → ${LovePdfEngine.formatBytes(output.sizeBytes)}"
                    }
                } else {
                    "${output.pageCount} ページ · ${LovePdfEngine.formatBytes(output.sizeBytes)}"
                }
                Text(
                    text = ratioText,
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                )
                output.extraMessage?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (allowOverwrite && output.sourceUri != null) {
                    GlassButton(
                        onClick = {
                            scope.launch {
                                onBusyChange(true, "上書き保存中...")
                                runCatching { engine.overwriteSourcePdf(output) }
                                    .onSuccess { onSaved("元ファイルを上書き保存しました") }
                                    .onFailure { onError(it.message ?: "上書き保存できませんでした") }
                                onBusyChange(false, "")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lovepdf-overwrite-button"),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text("上書き保存", fontWeight = FontWeight.Bold)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassButton(
                        onClick = {
                            scope.launch {
                                onBusyChange(true, "Downloads へ保存中...")
                                runCatching { engine.publishTempToDownloads(output) }
                                    .onSuccess { savedName -> onSaved("Downloads/Essential/$savedName に保存しました") }
                                    .onFailure { onError(it.message ?: "保存に失敗しました") }
                                onBusyChange(false, "")
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lovepdf-save-downloads"),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text("端末へ保存", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    GlassOutlinedButton(
                        onClick = { createDocLauncher.launch(output.suggestedName) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lovepdf-save-as"),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text("別名で保存", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** ドラッグ並び替え・上下ボタン移動に対応した順番リスト行。 */
@Composable
internal fun ReorderableFileRow(
    index: Int,
    totalCount: Int,
    title: String,
    subtitle: String,
    thumbnail: Bitmap?,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onSwapOffset: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val dark = LocalEssentialDark.current
    val rowHeightPx = with(density) { 82.dp.toPx() }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val dragScale by animateFloatAsState(
        targetValue = if (dragging) 1.025f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 540f),
        label = "ドラッグ浮上",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer {
                translationY = dragOffsetY
                scaleX = dragScale
                scaleY = dragScale
            }
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (dark) Color.White.copy(alpha = if (dragging) 0.14f else 0.07f)
                else Color.White.copy(alpha = if (dragging) 0.82f else 0.56f),
            )
            .border(
                width = if (dragging) 1.2.dp else 0.7.dp,
                color = if (dragging) LovePdfAccent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                shape = RoundedCornerShape(18.dp),
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ドラッグハンドル（上下ドラッグで即座に順番入替）
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .pointerInput(index, totalCount) {
                    detectDragGestures(
                        onDragStart = {
                            dragging = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onDragEnd = {
                            dragging = false
                            dragOffsetY = 0f
                        },
                        onDragCancel = {
                            dragging = false
                            dragOffsetY = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragOffsetY += dragAmount.y
                            if (dragOffsetY > rowHeightPx * 0.58f && index < totalCount - 1) {
                                dragOffsetY -= rowHeightPx
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSwapOffset(1)
                            } else if (dragOffsetY < -rowHeightPx * 0.58f && index > 0) {
                                dragOffsetY += rowHeightPx
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSwapOffset(-1)
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "${index + 1}",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                color = LovePdfAccent,
            )
        }

        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 56.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail != null && !thumbnail.isRecycled) {
                val img = remember(thumbnail) { thumbnail.asImageBitmap() }
                Image(
                    bitmap = img,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SmallStepButton(label = "↑", enabled = index > 0, description = "上へ移動", onClick = onMoveUp)
            SmallStepButton(label = "↓", enabled = index < totalCount - 1, description = "下へ移動", onClick = onMoveDown)
        }

        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                .clickable(onClick = onRemove)
                .semantics { contentDescription = "削除" },
            contentAlignment = Alignment.Center,
        ) {
            Text("✕", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun SmallStepButton(
    label: String,
    enabled: Boolean,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 30.dp, height = 24.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (enabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                else Color.Transparent,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
        )
    }
}

/** 7つのサブツールそれぞれを象徴する線画シンボル。 */
@Composable
internal fun LovePdfToolGlyph(
    tool: LovePdfTool,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = size.minDimension * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        when (tool) {
            LovePdfTool.Merge -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.16f), Size(w * 0.44f, h * 0.54f), CornerRadius(w * 0.1f), style = stroke)
                drawRoundRect(tint, Offset(w * 0.40f, h * 0.30f), Size(w * 0.44f, h * 0.54f), CornerRadius(w * 0.1f), style = stroke)
            }
            LovePdfTool.ImagesToPdf -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.18f), Size(w * 0.72f, h * 0.64f), CornerRadius(w * 0.12f), style = stroke)
                drawLine(tint, Offset(w * 0.24f, h * 0.68f), Offset(w * 0.44f, h * 0.46f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.46f), Offset(w * 0.58f, h * 0.60f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.58f, h * 0.60f), Offset(w * 0.72f, h * 0.48f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.72f, h * 0.48f), Offset(w * 0.80f, h * 0.68f), stroke.width, StrokeCap.Round)
            }
            LovePdfTool.Compress -> {
                drawLine(tint, Offset(w * 0.22f, h * 0.22f), Offset(w * 0.44f, h * 0.44f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.22f), Offset(w * 0.56f, h * 0.44f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.22f, h * 0.78f), Offset(w * 0.44f, h * 0.56f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.78f), Offset(w * 0.56f, h * 0.56f), stroke.width, StrokeCap.Round)
                drawRoundRect(tint, Offset(w * 0.36f, h * 0.36f), Size(w * 0.28f, h * 0.28f), CornerRadius(w * 0.06f), style = stroke)
            }
            LovePdfTool.Rotate -> {
                drawArc(tint, -40f, 270f, false, Offset(w * 0.18f, h * 0.18f), Size(w * 0.64f, h * 0.64f), style = stroke)
                val arrow = Path().apply {
                    moveTo(w * 0.70f, h * 0.14f)
                    lineTo(w * 0.84f, h * 0.28f)
                    lineTo(w * 0.64f, h * 0.32f)
                }
                drawPath(arrow, tint, style = stroke)
            }
            LovePdfTool.HtmlToPdf -> {
                drawLine(tint, Offset(w * 0.34f, h * 0.30f), Offset(w * 0.14f, h * 0.50f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.34f, h * 0.70f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.66f, h * 0.30f), Offset(w * 0.86f, h * 0.50f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.86f, h * 0.50f), Offset(w * 0.66f, h * 0.70f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.56f, h * 0.24f), Offset(w * 0.44f, h * 0.76f), stroke.width, StrokeCap.Round)
            }
            LovePdfTool.ScanPro -> {
                val c = w * 0.22f
                val l = w * 0.14f
                val r = w * 0.86f
                val t = h * 0.14f
                val b = h * 0.86f
                drawLine(tint, Offset(l, t + c), Offset(l, t), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(l, t), Offset(l + c, t), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(r - c, t), Offset(r, t), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(r, t), Offset(r, t + c), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(l, b - c), Offset(l, b), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(l, b), Offset(l + c, b), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(r - c, b), Offset(r, b), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(r, b), Offset(r, b - c), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.38f), Offset(w * 0.72f, h * 0.38f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.52f), Offset(w * 0.64f, h * 0.52f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.66f), Offset(w * 0.54f, h * 0.66f), stroke.width, StrokeCap.Round)
            }
            LovePdfTool.Convert -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.34f), Offset(w * 0.80f, h * 0.34f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.66f, h * 0.20f), Offset(w * 0.80f, h * 0.34f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.82f, h * 0.66f), Offset(w * 0.20f, h * 0.66f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.34f, h * 0.80f), Offset(w * 0.20f, h * 0.66f), stroke.width, StrokeCap.Round)
            }
        }
    }
}
