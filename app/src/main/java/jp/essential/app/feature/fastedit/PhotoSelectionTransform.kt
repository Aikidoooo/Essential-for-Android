package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class PhotoSelectionTransform(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotation: Float = 0f
) {
    init {
        require(listOf(offsetX, offsetY, scaleX, scaleY, rotation).all { it.isFinite() })
        require(offsetX in -2f..2f && offsetY in -2f..2f)
        require(scaleX in .05f..20f && scaleY in .05f..20f)
    }

    val isIdentity get() = offsetX == 0f && offsetY == 0f && scaleX == 1f && scaleY == 1f && rotation == 0f

    fun plane(aspect: Float): PhotoPlane {
        require(aspect.isFinite() && aspect > 0f)
        return PhotoPlane.translate((.5f + offsetX).toDouble(), (.5f + offsetY).toDouble()) *
            PhotoPlane.affine(0f, 0f, 1f, rotation, aspect) *
            PhotoPlane.scale(scaleX.toDouble(), scaleY.toDouble()) *
            PhotoPlane.translate(-.5, -.5)
    }

    /** 指の焦点を保ちながら移動・拡大縮小・回転を現在値へ連続して加える。 */
    fun applyGesture(centroidX: Float, centroidY: Float, panX: Float, panY: Float, zoom: Float,
        rotationChange: Float, viewportWidth: Int, viewportHeight: Int, aspect: Float): PhotoSelectionTransform {
        require(centroidX.isFinite() && centroidY.isFinite() && panX.isFinite() && panY.isFinite() &&
            zoom.isFinite() && rotationChange.isFinite() && aspect.isFinite())
        require(viewportWidth > 0 && viewportHeight > 0 && zoom > 0f && aspect > 0f)
        val pointX = centroidX.toDouble() / viewportWidth - .5
        val pointY = centroidY.toDouble() / viewportHeight - .5
        val aspectRatio = aspect.toDouble()
        val oldAngle = Math.toRadians(rotation.toDouble())
        val oldCos = cos(oldAngle)
        val oldSin = sin(oldAngle)
        val oldScaledX = pointX * scaleX
        val oldScaledY = pointY * scaleY
        val beforeX = oldCos * oldScaledX - oldSin / aspectRatio * oldScaledY + .5 + offsetX
        val beforeY = oldSin * aspectRatio * oldScaledX + oldCos * oldScaledY + .5 + offsetY

        val nextScaleX = (scaleX * zoom).coerceIn(.1f, 4f)
        val nextScaleY = (scaleY * zoom).coerceIn(.1f, 4f)
        val nextRotation = (rotation + rotationChange).coerceIn(-180f, 180f)
        val panNormalizedX = panX.toDouble() / viewportWidth
        val panNormalizedY = panY.toDouble() / viewportHeight
        val nextOffsetX = (offsetX + panNormalizedX).coerceIn(-.5, .5)
        val nextOffsetY = (offsetY + panNormalizedY).coerceIn(-.5, .5)
        val nextAngle = Math.toRadians(nextRotation.toDouble())
        val nextCos = cos(nextAngle)
        val nextSin = sin(nextAngle)
        val nextScaledX = pointX * nextScaleX
        val nextScaledY = pointY * nextScaleY
        val afterX = nextCos * nextScaledX - nextSin / aspectRatio * nextScaledY + .5 + nextOffsetX
        val afterY = nextSin * aspectRatio * nextScaledX + nextCos * nextScaledY + .5 + nextOffsetY
        val desiredX = beforeX + panNormalizedX
        val desiredY = beforeY + panNormalizedY
        return copy(
            offsetX = (nextOffsetX + desiredX - afterX).coerceIn(-.5, .5).toFloat(),
            offsetY = (nextOffsetY + desiredY - afterY).coerceIn(-.5, .5).toFloat(),
            scaleX = nextScaleX,
            scaleY = nextScaleY,
            rotation = nextRotation
        )
    }
}

/** 選択maskの座標だけを変換し、画像や選択alphaの元データは保持する。 */
internal fun PhotoLayerMask.transformSelection(value: PhotoSelectionTransform, aspect: Float): PhotoLayerMask {
    if (value.isIdentity) return this
    val current = if (origin != null && pose != null) pose.matrix(aspect) * origin.matrix(aspect).inverse() else PhotoPlane.Identity
    val next = value.plane(aspect) * current
    val anchor = PhotoMaskTransform(.5f, .5f, 1f, 0f, PhotoPlane.Identity)
    val transformedPose = PhotoMaskTransform(.5f, .5f, 1f, 0f, next)
    return copy(linked = false, origin = anchor, pose = transformedPose)
}

/** 選択範囲の四隅を射影し、元の形状を保ったまま変形行列へ合成する。 */
internal fun PhotoLayerMask.reshapeSelection(sourceCorners: List<PhotoPoint>, targetCorners: List<PhotoPoint>, aspect: Float): PhotoLayerMask {
    val reshape = photoPlaneBetweenQuads(sourceCorners, targetCorners, aspect)
    val current = if (origin != null && pose != null) pose.matrix(aspect) * origin.matrix(aspect).inverse() else PhotoPlane.Identity
    val next = reshape * current
    val anchor = PhotoMaskTransform(.5f, .5f, 1f, 0f, PhotoPlane.Identity)
    val transformedPose = PhotoMaskTransform(.5f, .5f, 1f, 0f, next)
    return copy(linked = false, origin = anchor, pose = transformedPose)
}

/** 四角形から四角形への射影を、座標系を保って作る。 */
internal fun photoPlaneBetweenQuads(sourceCorners: List<PhotoPoint>, targetCorners: List<PhotoPoint>, aspect: Float): PhotoPlane {
    require(aspect.isFinite() && aspect > 0f)
    val sourceToUnit = PhotoWarp(sourceCorners, aspect).unitPlane().inverse()
    val unitToTarget = PhotoWarp(targetCorners, aspect).unitPlane()
    return unitToTarget * sourceToUnit
}

@Composable
internal fun PhotoSelectionTransformEditor(
    source: Bitmap,
    selection: PhotoLayerMask,
    onCancel: () -> Unit,
    onApply: (PhotoLayerMask) -> Unit
) {
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var scaleXValue by remember { mutableFloatStateOf(1f) }
    var scaleYValue by remember { mutableFloatStateOf(1f) }
    var rotationDegrees by remember { mutableFloatStateOf(0f) }
    var overlay by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val cache = remember { PhotoLayerMaskCache() }
    val aspect = source.width.toFloat() / source.height
    val sourceImage = remember(source) { source.asImageBitmap() }
    val gesture by rememberUpdatedState<(Float, Float, Float, Float, Float, Float, Int, Int) -> Unit> {
        centroidX, centroidY, panX, panY, zoom, rotationChange, width, height ->
        val current = PhotoSelectionTransform(offsetX, offsetY, scaleXValue, scaleYValue, rotationDegrees)
        val next = current.applyGesture(centroidX, centroidY, panX, panY, zoom, rotationChange, width, height, aspect)
        offsetX = next.offsetX
        offsetY = next.offsetY
        scaleXValue = next.scaleX
        scaleYValue = next.scaleY
        rotationDegrees = next.rotation
    }

    LaunchedEffect(source, selection) {
        loading = true
        failed = false
        var generated: Bitmap? = null
        try {
            generated = withContext(Dispatchers.Default) {
                val divisor = max(1f, max(source.width, source.height) / 960f)
                val width = max(1, (source.width / divisor).roundToInt())
                val height = max(1, (source.height / divisor).roundToInt())
                val alpha = cache.bitmap(selection, width, height, source = source)
                val alphaRow = IntArray(width)
                val overlayRow = IntArray(width)
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { result ->
                    try {
                        for (y in 0 until height) {
                            currentCoroutineContext().ensureActive()
                            alpha.getPixels(alphaRow, 0, width, 0, y, width, 1)
                            for (x in 0 until width) {
                                val coverage = alphaRow[x] ushr 24
                                val tintAlpha = coverage * 128 / 255
                                overlayRow[x] = (tintAlpha shl 24) or 0x009DC5FF
                            }
                            result.setPixels(overlayRow, 0, width, 0, y, width, 1)
                        }
                    } catch (error: Throwable) {
                        result.recycle()
                        throw error
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            overlay = generated
            generated = null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        } finally {
            generated?.takeUnless { it.isRecycled }?.recycle()
            loading = false
        }
    }
    DisposableEffect(cache) { onDispose { cache.clear() } }
    DisposableEffect(overlay) {
        val bitmap = overlay
        onDispose { bitmap?.takeUnless { it.isRecycled }?.recycle() }
    }

    EditorToolSheet(onDismissRequest = onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp).testTag("photo-selection-transform"),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EditorPanelTitle("変形")
            BoxWithConstraints(Modifier.fillMaxWidth().height(220.dp).background(Color(0xFF24262E)), contentAlignment = Alignment.Center) {
                val width = minOf(maxWidth, maxHeight * aspect)
                Box(Modifier.width(width).aspectRatio(aspect).clipToBounds().testTag("photo-selection-transform-preview")) {
                    Image(sourceImage, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    overlay?.let { bitmap ->
                        val image = remember(bitmap) { bitmap.asImageBitmap() }
                        Image(image, null, Modifier.fillMaxSize().graphicsLayer {
                            translationX = offsetX * size.width
                            translationY = offsetY * size.height
                            scaleX = scaleXValue
                            scaleY = scaleYValue
                            rotationZ = rotationDegrees
                            transformOrigin = TransformOrigin.Center
                        }.pointerInput(aspect) {
                            detectTransformGestures { centroid, pan, zoom, rotationChange ->
                                if (size.width > 0 && size.height > 0) {
                                    gesture(centroid.x, centroid.y, pan.x, pan.y, zoom, rotationChange,
                                        size.width, size.height)
                                }
                            }
                        }, contentScale = ContentScale.FillBounds)
                    }
                    if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center).testTag("photo-selection-transform-loading"))
                    if (failed) Text("選択範囲を表示できませんでした", Modifier.align(Alignment.Center).testTag("photo-selection-transform-error"))
                }
            }
            PhotoAdjustmentControl("横位置", "${(offsetX * 100).roundToInt()}%", offsetX, -.5f.. .5f, "photo-selection-transform-x") { offsetX = it }
            PhotoAdjustmentControl("縦位置", "${(offsetY * 100).roundToInt()}%", offsetY, -.5f.. .5f, "photo-selection-transform-y") { offsetY = it }
            PhotoAdjustmentControl("横幅", "${(scaleXValue * 100).roundToInt()}%", scaleXValue, .1f..4f, "photo-selection-transform-scale-x") { scaleXValue = it }
            PhotoAdjustmentControl("高さ", "${(scaleYValue * 100).roundToInt()}%", scaleYValue, .1f..4f, "photo-selection-transform-scale-y") { scaleYValue = it }
            PhotoAdjustmentControl("回転", "${rotationDegrees.roundToInt()}°", rotationDegrees, -180f..180f, "photo-selection-transform-rotation") { rotationDegrees = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { offsetX = 0f; offsetY = 0f; scaleXValue = 1f; scaleYValue = 1f; rotationDegrees = 0f },
                    modifier = Modifier.testTag("photo-selection-transform-reset")) { Text("リセット") }
            }
            EditorPanelActions(onCancel, {
                val value = PhotoSelectionTransform(offsetX, offsetY, scaleXValue, scaleYValue, rotationDegrees)
                onApply(selection.transformSelection(value, aspect))
            }, "photo-selection-transform-apply", enabled = !loading && !failed, cancelTag = "photo-selection-transform-cancel")
        }
    }
}
