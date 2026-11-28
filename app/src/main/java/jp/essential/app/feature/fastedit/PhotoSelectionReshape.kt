package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.Image
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class PhotoSelectionReshapePreview(val bitmap: Bitmap, val corners: List<PhotoPoint>)

/** 選択範囲の角を指に追従させ、射影四角形へ変形する。 */
@Composable
internal fun PhotoSelectionReshapeEditor(
    source: Bitmap,
    selection: PhotoLayerMask,
    onCancel: () -> Unit,
    onApply: (PhotoLayerMask) -> Unit
) {
    var preview by remember { mutableStateOf<PhotoSelectionReshapePreview?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val cache = remember { PhotoLayerMaskCache() }
    val aspect = source.width.toFloat() / source.height
    val sourceImage = remember(source) { source.asImageBitmap() }
    val previewBitmap = preview?.bitmap
    val sourceCorners = preview?.corners
    var targetCorners by remember(sourceCorners) { mutableStateOf(sourceCorners ?: PhotoWarp.UnitCorners) }
    val currentCorners by rememberUpdatedState(targetCorners)
    val density = LocalDensity.current
    val dragRadius = with(density) { 38.dp.toPx() }

    LaunchedEffect(source, selection) {
        loading = true
        failed = false
        var generated: PhotoSelectionReshapePreview? = null
        try {
            generated = withContext(Dispatchers.Default) {
                val divisor = max(1f, max(source.width, source.height) / 960f)
                val width = max(1, (source.width / divisor).roundToInt())
                val height = max(1, (source.height / divisor).roundToInt())
                val alpha = cache.bitmap(selection, width, height, source = source)
                val alphaRow = IntArray(width)
                var left = width
                var top = height
                var right = -1
                var bottom = -1
                for (y in 0 until height) {
                    currentCoroutineContext().ensureActive()
                    alpha.getPixels(alphaRow, 0, width, 0, y, width, 1)
                    for (x in 0 until width) {
                        if ((alphaRow[x] ushr 24) > 0) {
                            left = min(left, x)
                            top = min(top, y)
                            right = max(right, x)
                            bottom = max(bottom, y)
                        }
                    }
                }
                require(right >= left && bottom >= top) { "選択範囲が空です" }
                left = (left - 1).coerceAtLeast(0)
                top = (top - 1).coerceAtLeast(0)
                right = (right + 2).coerceAtMost(width)
                bottom = (bottom + 2).coerceAtMost(height)
                val cropWidth = right - left
                val cropHeight = bottom - top
                val cropped = Bitmap.createBitmap(cropWidth, cropHeight, Bitmap.Config.ARGB_8888)
                val croppedRow = IntArray(cropWidth)
                try {
                    for (y in 0 until cropHeight) {
                        currentCoroutineContext().ensureActive()
                        alpha.getPixels(alphaRow, 0, width, left, top + y, cropWidth, 1)
                        for (x in 0 until cropWidth) {
                            val tintAlpha = (alphaRow[x] ushr 24) * 128 / 255
                            croppedRow[x] = (tintAlpha shl 24) or 0x009DC5FF
                        }
                        cropped.setPixels(croppedRow, 0, cropWidth, 0, y, cropWidth, 1)
                    }
                    val corners = listOf(
                        PhotoPoint(left.toFloat() / width, top.toFloat() / height),
                        PhotoPoint(right.toFloat() / width, top.toFloat() / height),
                        PhotoPoint(right.toFloat() / width, bottom.toFloat() / height),
                        PhotoPoint(left.toFloat() / width, bottom.toFloat() / height)
                    )
                    PhotoSelectionReshapePreview(cropped, corners)
                } catch (error: Throwable) {
                    cropped.recycle()
                    throw error
                }
            }
            currentCoroutineContext().ensureActive()
            preview = generated
            generated = null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        } finally {
            generated?.bitmap?.takeUnless { it.isRecycled }?.recycle()
            loading = false
        }
    }
    DisposableEffect(cache) { onDispose { cache.clear() } }
    DisposableEffect(previewBitmap) {
        val bitmap = previewBitmap
        onDispose { bitmap?.takeUnless { it.isRecycled }?.recycle() }
    }

    EditorToolSheet(onDismissRequest = onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(horizontal = 18.dp, vertical = 8.dp)
            .testTag("photo-selection-reshape"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EditorPanelTitle("四隅")
            BoxWithConstraints(Modifier.fillMaxWidth().height(240.dp).background(Color(0xFF24262E)), contentAlignment = Alignment.Center) {
                val stageWidth = minOf(maxWidth, maxHeight * aspect)
                val stageHeight = stageWidth / aspect
                Box(Modifier.width(stageWidth).height(stageHeight).clipToBounds()) {
                    Image(sourceImage, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    if (previewBitmap != null && sourceCorners != null) {
                        Canvas(Modifier.fillMaxSize().testTag("photo-selection-reshape-preview")
                            .semantics { contentDescription = "選択範囲の四隅" }
                            .pointerInput(aspect, sourceCorners) {
                                var activeCorner = -1
                                var startCorner = PhotoPoint(0f, 0f)
                                var accumulated = Offset.Zero
                                detectDragGestures(
                                    onDragStart = { down ->
                                        activeCorner = currentCorners.indices.minByOrNull { index ->
                                            val corner = currentCorners[index]
                                            val dx = corner.x * size.width - down.x
                                            val dy = corner.y * size.height - down.y
                                            dx * dx + dy * dy
                                        }?.takeIf { index ->
                                            val corner = currentCorners[index]
                                            val dx = corner.x * size.width - down.x
                                            val dy = corner.y * size.height - down.y
                                            dx * dx + dy * dy <= dragRadius * dragRadius
                                        } ?: -1
                                        if (activeCorner >= 0) startCorner = currentCorners[activeCorner]
                                        accumulated = Offset.Zero
                                    },
                                    onDragEnd = { activeCorner = -1 },
                                    onDragCancel = { activeCorner = -1 },
                                    onDrag = { change, delta ->
                                        change.consume()
                                        if (activeCorner >= 0 && size.width > 0 && size.height > 0) {
                                            accumulated += delta
                                            val candidate = currentCorners.toMutableList().also { points ->
                                                points[activeCorner] = PhotoPoint(
                                                    (startCorner.x + accumulated.x / size.width).coerceIn(0f, 1f),
                                                    (startCorner.y + accumulated.y / size.height).coerceIn(0f, 1f)
                                                )
                                            }
                                            runCatching {
                                                val plane = PhotoWarp(candidate, aspect).unitPlane()
                                                plane.inverse()
                                            }.onSuccess { targetCorners = candidate }
                                        }
                                    }
                                )
                            }) {
                            val image = previewBitmap
                            val corners = targetCorners
                            val points = floatArrayOf(0f, 0f, image.width.toFloat(), 0f,
                                image.width.toFloat(), image.height.toFloat(), 0f, image.height.toFloat())
                            val destination = FloatArray(8)
                            for (index in 0..3) {
                                destination[index * 2] = corners[index].x * size.width
                                destination[index * 2 + 1] = corners[index].y * size.height
                            }
                            val matrix = Matrix()
                            if (matrix.setPolyToPoly(points, 0, destination, 0, 4)) {
                                drawIntoCanvas { canvas ->
                                    canvas.nativeCanvas.drawBitmap(image, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                                }
                            }
                            for (index in 0..3) {
                                val start = corners[index]
                                val end = corners[(index + 1) % 4]
                                drawLine(Color.White.copy(alpha = .9f), Offset(start.x * size.width, start.y * size.height),
                                    Offset(end.x * size.width, end.y * size.height), strokeWidth = 2.dp.toPx())
                                drawCircle(Color(0xFF61A8FF), 8.dp.toPx(), Offset(start.x * size.width, start.y * size.height))
                                drawCircle(Color.White, 4.dp.toPx(), Offset(start.x * size.width, start.y * size.height))
                            }
                        }
                        targetCorners.forEachIndexed { index, corner ->
                            val handleSize = 44.dp
                            val handlePx = with(density) { handleSize.toPx() }
                            val stageWidthPx = with(density) { stageWidth.toPx() }
                            val stageHeightPx = with(density) { stageHeight.toPx() }
                            val x = (corner.x * stageWidthPx - handlePx / 2).roundToInt().coerceIn(0, (stageWidthPx - handlePx).roundToInt().coerceAtLeast(0))
                            val y = (corner.y * stageHeightPx - handlePx / 2).roundToInt().coerceIn(0, (stageHeightPx - handlePx).roundToInt().coerceAtLeast(0))
                            val label = listOf("左上の角", "右上の角", "右下の角", "左下の角")[index]
                            Box(Modifier.offset { IntOffset(x, y) }.size(handleSize)
                                .semantics { contentDescription = label }
                                .testTag("photo-selection-reshape-corner-$index"), contentAlignment = Alignment.Center) {
                                Box(Modifier.size(18.dp).background(Color.White, CircleShape))
                            }
                        }
                    }
                    if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center).testTag("photo-selection-reshape-loading"))
                    if (failed) Text("選択範囲を表示できませんでした", Modifier.align(Alignment.Center).testTag("photo-selection-reshape-error"))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { sourceCorners?.let { targetCorners = it } }, enabled = sourceCorners != null,
                    modifier = Modifier.testTag("photo-selection-reshape-reset")) { Text("リセット") }
            }
            EditorPanelActions(onCancel, {
                val corners = requireNotNull(sourceCorners)
                onApply(selection.reshapeSelection(corners, targetCorners, aspect))
            }, "photo-selection-reshape-apply", enabled = !loading && !failed, cancelTag = "photo-selection-reshape-cancel")
        }
    }
}
