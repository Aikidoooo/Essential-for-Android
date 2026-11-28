package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/** タップ位置から近似色が連続する画素だけを選択する。 */
internal suspend fun photoMagicWandSelection(source: Bitmap, x: Int, y: Int, tolerance: Float): PhotoLayerMask =
    withContext(Dispatchers.Default) {
        require(source.width in 1..4096 && source.height in 1..4096 && source.width.toLong() * source.height <= 16_777_216L)
        require(x in 0 until source.width && y in 0 until source.height)
        require(tolerance.isFinite() && tolerance in 0f..1f)
        val pixelCount = source.width * source.height
        val matching = ByteArray((pixelCount + 7) / 8)
        val rowPixels = IntArray(source.width)
        val seed = source.getPixel(x, y)
        require(seed ushr 24 > 0) { "透明部分からは選択できません" }
        val context = currentCoroutineContext()
        for (row in 0 until source.height) {
            context.ensureActive()
            source.getPixels(rowPixels, 0, source.width, 0, row, source.width, 1)
            for (column in rowPixels.indices) {
                val color = rowPixels[column]
                if (color ushr 24 > 0 && photoMagicWandColorMatches(color, seed, tolerance)) {
                    val index = row * source.width + column
                    matching[index ushr 3] = (matching[index ushr 3].toInt() or (1 shl (index and 7))).toByte()
                }
            }
        }
        val states = photoMagicWandComponent(source.width, source.height, matching, y * source.width + x)
        PhotoLayerMask(rasterAlpha = PhotoRasterAlpha.fromSelectionStates(source.width, source.height, states))
    }

/** 連続タップの領域を既存選択へ加算・減算する。反転済み選択は同値な平坦演算へ変換する。 */
internal fun mergePhotoMagicWandSelection(current:PhotoLayerMask,area:PhotoLayerMask,operation:PhotoMaskOperation):PhotoLayerMask {
    require(operation==PhotoMaskOperation.Add || operation==PhotoMaskOperation.Subtract)
    require(area.components.isEmpty() && !area.linked && area.origin==null && area.pose==null)
    val base=current.copy(linked=false,origin=null,pose=null)
    val next=PhotoMaskComponent(area,operation)
    if(!base.outputInverted) {
        require(base.components.size<16) { "選択領域をこれ以上追加できません" }
        return base.copy(components=base.components+next)
    }
    val translated=base.components.map { component ->
        val mask=component.mask
        when(component.operation) {
            PhotoMaskOperation.Add -> component.copy(mask=mask.copy(outputInverted=!mask.outputInverted),operation=PhotoMaskOperation.Intersect)
            PhotoMaskOperation.Subtract -> component.copy(operation=PhotoMaskOperation.Add)
            PhotoMaskOperation.Intersect -> component.copy(mask=mask.copy(outputInverted=!mask.outputInverted),operation=PhotoMaskOperation.Add)
        }
    }
    val components=listOf(PhotoMaskComponent(base.copy(components=emptyList()),PhotoMaskOperation.Intersect))+translated+next
    require(components.size<=16) { "選択領域をこれ以上追加できません" }
    return PhotoLayerMask(components=components)
}

internal suspend fun renderPhotoMagicWandPreview(source:Bitmap,mask:PhotoLayerMask):Bitmap=withContext(Dispatchers.Default) {
    val cache=PhotoLayerMaskCache()
    var alpha:Bitmap?=null
    try {
        alpha=cache.bitmap(mask,source.width,source.height,source=source)
        checkNotNull(alpha!!.copy(Bitmap.Config.ARGB_8888,false)) { "選択を表示できません" }
    } finally {
        cache.clear()
        alpha?.takeUnless { it.isRecycled }?.recycle()
    }
}

/** 走査線queueで連結成分を抽出し、8bit alphaへ変換する。 */
internal suspend fun photoMagicWandAlpha(width: Int, height: Int, pixels: IntArray, seedX: Int, seedY: Int,
    tolerance: Float): ByteArray {
    require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= 16_777_216L)
    require(pixels.size == width * height && seedX in 0 until width && seedY in 0 until height)
    require(tolerance.isFinite() && tolerance in 0f..1f)
    val seed = pixels[seedY * width + seedX]
    require(seed ushr 24 > 0) { "透明部分からは選択できません" }
    val matching = ByteArray((pixels.size + 7) / 8)
    for (index in pixels.indices) {
        if (pixels[index] ushr 24 > 0 && photoMagicWandColorMatches(pixels[index], seed, tolerance)) {
            matching[index ushr 3] = (matching[index ushr 3].toInt() or (1 shl (index and 7))).toByte()
        }
    }
    val state = photoMagicWandComponent(width, height, matching, seedY * width + seedX)
    return ByteArray(pixels.size) { index -> if (photoMagicWandState(state, index) == 2) 0xff.toByte() else 0 }
}

internal fun photoMagicWandColorMatches(color: Int, seed: Int, tolerance: Float): Boolean {
    val red = (color ushr 16 and 255) - (seed ushr 16 and 255)
    val green = (color ushr 8 and 255) - (seed ushr 8 and 255)
    val blue = (color and 255) - (seed and 255)
    val limit = tolerance * tolerance * 3f * 255f * 255f
    return red * red + green * green + blue * blue <= limit
}

internal fun photoMagicWandMatches(matching: ByteArray, index: Int): Boolean =
    matching[index ushr 3].toInt() and (1 shl (index and 7)) != 0

internal fun photoMagicWandState(states: ByteArray, index: Int): Int {
    val shift = (index and 3) * 2
    return (states[index ushr 2].toInt() ushr shift) and 3
}

private fun setPhotoMagicWandState(states: ByteArray, index: Int, value: Int) {
    val byteIndex = index ushr 2
    val shift = (index and 3) * 2
    states[byteIndex] = ((states[byteIndex].toInt() and (3 shl shift).inv()) or (value shl shift)).toByte()
}

/** 2bit状態と色一致bitsetを使い、画像サイズに比例する一時画素配列を作らない。 */
private suspend fun photoMagicWandComponent(width: Int, height: Int, matching: ByteArray, seedIndex: Int): ByteArray =
    photoMagicWandComponents(width,height,matching,intArrayOf(seedIndex))

/** 複数の筆跡起点から、色が隣接する範囲を一度の走査で選択する。 */
internal suspend fun photoMagicWandComponents(width: Int, height: Int, matching: ByteArray, seedIndices: IntArray): ByteArray {
    val pixelCount = width * height
    require(matching.size == (pixelCount + 7) / 8 && seedIndices.isNotEmpty() &&
        seedIndices.all { it in 0 until pixelCount && photoMagicWandMatches(matching,it) })
    val states = ByteArray((pixelCount + 3) / 4)
    val maximumQueuedRuns = 1_000_000
    var queue = IntArray(min(pixelCount, 1024).coerceAtLeast(1))
    var head = 0
    var tail = 0
    val context = currentCoroutineContext()

    fun enqueue(index: Int) {
        if (tail == queue.size) {
            if (head > 0) {
                val pending = tail - head
                queue.copyInto(queue, 0, head, tail)
                head = 0
                tail = pending
            } else {
                require(queue.size < maximumQueuedRuns) { "選択領域が細かく分かれすぎています" }
                queue = queue.copyOf(min(maximumQueuedRuns, queue.size * 2))
            }
        }
        queue[tail++] = index
    }

    seedIndices.forEach { seedIndex ->
        if(photoMagicWandState(states,seedIndex)==0) {
            setPhotoMagicWandState(states, seedIndex, 1)
            enqueue(seedIndex)
        }
    }
    var selected = 0

    fun scanAdjacentRow(row: Int, startX: Int, endX: Int) {
        var x = startX
        while (x <= endX) {
            val index = row * width + x
            val currentState = photoMagicWandState(states, index)
            if (photoMagicWandMatches(matching, index) && currentState != 2) {
                val runStart = x
                var hasUnqueued = false
                while (x <= endX) {
                    val runIndex = row * width + x
                    val runState = photoMagicWandState(states, runIndex)
                    if (runState == 2 || !photoMagicWandMatches(matching, runIndex)) break
                    if (runState == 0) {
                        setPhotoMagicWandState(states, runIndex, 1)
                        hasUnqueued = true
                    }
                    x++
                }
                if (hasUnqueued) enqueue(row * width + runStart)
                if (x == runStart) x++
                continue
            }
            x++
        }
    }

    while (head < tail) {
        context.ensureActive()
        val index = queue[head++]
        if (photoMagicWandState(states, index) != 1) continue
        val row = index / width
        var left = index % width
        var right = left
        while (left > 0) {
            val next = row * width + left - 1
            if (!photoMagicWandMatches(matching, next) || photoMagicWandState(states, next) == 2) break
            left--
        }
        while (right + 1 < width) {
            val next = row * width + right + 1
            if (!photoMagicWandMatches(matching, next) || photoMagicWandState(states, next) == 2) break
            right++
        }
        for (x in left..right) {
            val selectedIndex = row * width + x
            if (photoMagicWandState(states, selectedIndex) != 2) {
                setPhotoMagicWandState(states, selectedIndex, 2)
                selected++
            }
        }
        if (row > 0) scanAdjacentRow(row - 1, left, right)
        if (row + 1 < height) scanAdjacentRow(row + 1, left, right)
    }
    require(selected > 0) { "選択できる画素がありません" }
    return states
}

/** Photo選択シートから使うタップ式の自動選択画面。 */
@Composable
internal fun PhotoMagicWandEditor(source: Bitmap, initialSelection:PhotoLayerMask?, onCancel: () -> Unit, onApply: (PhotoLayerMask) -> Unit) {
    var tolerance by remember { mutableFloatStateOf(.1f) }
    var selection by remember(source,initialSelection) { mutableStateOf(initialSelection) }
    var mergeMode by remember(source,initialSelection) { mutableStateOf(PhotoSelectionMergeMode.Replace) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var selecting by remember(source,initialSelection) { mutableStateOf(initialSelection!=null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val currentTolerance by rememberUpdatedState(tolerance)
    val currentMergeMode by rememberUpdatedState(mergeMode)
    val currentSelection by rememberUpdatedState(selection)
    val currentSelecting by rememberUpdatedState(selecting)
    val image = remember(source) { source.asImageBitmap() }

    LaunchedEffect(source,initialSelection) {
        val mask=initialSelection ?: return@LaunchedEffect
        try { preview=renderPhotoMagicWandPreview(source,mask) }
        catch(exception:CancellationException) { throw exception }
        catch(exception:Exception) { error=exception.message ?: "選択を表示できませんでした" }
        finally { selecting=false }
    }

    DisposableEffect(preview) {
        val bitmap = preview
        onDispose { bitmap?.let { if (!it.isRecycled) it.recycle() } }
    }
    EditorToolSheet(onDismissRequest=onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max=680.dp).padding(horizontal=18.dp, vertical=8.dp)
            .testTag("photo-selection-magic-wand"), verticalArrangement=Arrangement.spacedBy(8.dp)) {
            EditorPanelTitle("自動選択")
            BoxWithConstraints(Modifier.fillMaxWidth().height(260.dp), contentAlignment=Alignment.Center) {
                val aspect = source.width.toFloat() / source.height
                val width = minOf(maxWidth, maxHeight * aspect)
                Box(Modifier.width(width).aspectRatio(aspect).clipToBounds().testTag("photo-selection-magic-wand-canvas")
                    .pointerInput(source, selecting) {
                        detectTapGestures { position: Offset ->
                            if (!currentSelecting) {
                                selecting = true
                                error = null
                                scope.launch {
                                    try {
                                        val x = (position.x / size.width * source.width).toInt().coerceIn(0, source.width - 1)
                                        val y = (position.y / size.height * source.height).toInt().coerceIn(0, source.height - 1)
                                        val area=photoMagicWandSelection(source,x,y,currentTolerance)
                                        val next=when(currentMergeMode) {
                                            PhotoSelectionMergeMode.Replace -> area
                                            PhotoSelectionMergeMode.Add -> currentSelection?.let { mergePhotoMagicWandSelection(it,area,PhotoMaskOperation.Add) } ?: area
                                            PhotoSelectionMergeMode.Subtract -> currentSelection?.let { mergePhotoMagicWandSelection(it,area,PhotoMaskOperation.Subtract) } ?: area
                                            PhotoSelectionMergeMode.Intersect -> area
                                        }
                                        val nextPreview=renderPhotoMagicWandPreview(source,next)
                                        selection=next
                                        preview=nextPreview
                                    } catch (exception: CancellationException) { throw exception }
                                    catch (exception: Exception) { error = exception.message ?: "選択を更新できませんでした" }
                                    finally { selecting = false }
                                }
                            }
                        }
                    }) {
                    Image(image, null, Modifier.fillMaxSize(), contentScale=ContentScale.FillBounds)
                    preview?.let { bitmap ->
                        Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize().testTag("photo-selection-magic-wand-preview"), contentScale=ContentScale.FillBounds,
                            colorFilter=ColorFilter.tint(Color(0x995AC8FA), BlendMode.SrcIn))
                    }
                    if (selecting) CircularProgressIndicator(Modifier.align(Alignment.Center).testTag("photo-selection-magic-wand-progress"))
                }
            }
            error?.let { Text(it, Modifier.testTag("photo-selection-magic-wand-error")) }
            PhotoAdjustmentControl("許容量", "${(tolerance * 100).roundToInt()}%", tolerance, 0f..1f,
                "photo-selection-magic-wand-tolerance") { tolerance=it }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf(PhotoSelectionMergeMode.Replace,PhotoSelectionMergeMode.Add,PhotoSelectionMergeMode.Subtract).forEach { mode ->
                    FilterChip(selected=mergeMode==mode,onClick={mergeMode=mode},enabled=!selecting && (mode==PhotoSelectionMergeMode.Replace || selection!=null),
                        label={Text(mode.label)},modifier=Modifier.testTag("photo-selection-magic-wand-mode-${mode.name.lowercase()}"))
                }
            }
            EditorPanelActions(onCancel,{ selection?.let(onApply) },"photo-selection-magic-wand-apply",
                enabled=selection!=null && !selecting,cancelTag="photo-selection-magic-wand-cancel")
        }
    }
}
