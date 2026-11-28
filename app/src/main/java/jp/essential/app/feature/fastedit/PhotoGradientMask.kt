package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jp.essential.app.ui.GlassBackdropScope
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.liquidGlass
import jp.essential.app.ui.readableGlassCard
import jp.essential.app.ui.scaledSpringStiffness
import jp.essential.app.ui.theme.EssentialTheme
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** グラデーションマスクの種別。 */
internal enum class PhotoGradientMaskKind(val label: String) {
    Linear("線形"),
    Radial("円形"),
}

/** グラデーションマスク領域へ適用するローカル調整パラメータ。 */
internal data class PhotoMaskAdjustments(
    val exposure: Float = 0f,
    val contrast: Float = 1f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val saturation: Float = 1f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val clarity: Float = 0f,
    val blur: Float = 0f,
) {
    init {
        require(exposure.isFinite() && exposure in -3f..3f)
        require(contrast.isFinite() && contrast in 0f..2f)
        require(saturation.isFinite() && saturation in 0f..2f)
        require(listOf(highlights, shadows, temperature, tint, clarity).all { it.isFinite() && it in -1f..1f })
        require(blur.isFinite() && blur in 0f..1f)
    }

    /** すべてのパラメータが初期値（無変更）であるかを返す。 */
    val isIdentity: Boolean
        get() = exposure == 0f &&
            contrast == 1f &&
            highlights == 0f &&
            shadows == 0f &&
            saturation == 1f &&
            temperature == 0f &&
            tint == 0f &&
            clarity == 0f &&
            blur == 0f

    /** 既存の全体調整モデルへ変換する。 */
    fun toPhotoAdjustments(): PhotoAdjustments = PhotoAdjustments(
        exposure = exposure,
        contrast = contrast,
        highlights = highlights,
        shadows = shadows,
        saturation = saturation,
        temperature = temperature,
        tint = tint,
        effects = PhotoEffects(clarity = clarity),
    )
}

/** 線形グラデーションマスクの定義。start 側を 1.0、end 側を 0.0 として減衰する。 */
internal data class PhotoLinearGradientMask(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "線形グラデーション",
    val startX: Float = 0.5f,
    val startY: Float = 0.2f,
    val endX: Float = 0.5f,
    val endY: Float = 0.8f,
    val feather: Float = 0.5f,
    val inverted: Boolean = false,
    val visible: Boolean = true,
    val adjustments: PhotoMaskAdjustments = PhotoMaskAdjustments(),
) {
    init {
        require(id.isNotBlank() && id.length <= 128)
        require(name.isNotBlank() && name.length <= 80)
        require(listOf(startX, startY, endX, endY).all { it.isFinite() && it in -2f..3f })
        require(feather.isFinite() && feather in 0f..1f)
    }
}

/** 円形（楕円）グラデーションマスクの定義。 */
internal data class PhotoRadialGradientMask(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "円形グラデーション",
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val radiusX: Float = 0.3f,
    val radiusY: Float = 0.3f,
    val rotationDeg: Float = 0f,
    val feather: Float = 0.5f,
    val inverted: Boolean = false,
    val visible: Boolean = true,
    val adjustments: PhotoMaskAdjustments = PhotoMaskAdjustments(),
) {
    init {
        require(id.isNotBlank() && id.length <= 128)
        require(name.isNotBlank() && name.length <= 80)
        require(centerX.isFinite() && centerX in -1f..2f)
        require(centerY.isFinite() && centerY in -1f..2f)
        require(radiusX.isFinite() && radiusX in 0.01f..3f)
        require(radiusY.isFinite() && radiusY in 0.01f..3f)
        require(rotationDeg.isFinite() && rotationDeg in -360f..360f)
        require(feather.isFinite() && feather in 0f..1f)
    }
}

/**
 * 任意の正規化座標 (x, y) に対する線形グラデーションマスクのカバレッジ（0f..1f）を算出する。
 * visible が false の場合は常に 0f を返す。
 */
internal fun computeLinearGradientCoverage(
    mask: PhotoLinearGradientMask,
    x: Float,
    y: Float,
    aspect: Float = 1f,
): Float {
    if (!mask.visible) return 0f
    val safeAspect = aspect.coerceAtLeast(0.01f)
    val vx = (mask.endX - mask.startX) * safeAspect
    val vy = mask.endY - mask.startY
    val lengthSq = vx * vx + vy * vy
    val raw = if (lengthSq <= 1e-8f) {
        1f
    } else {
        val px = (x - mask.startX) * safeAspect
        val py = y - mask.startY
        val t = (px * vx + py * vy) / lengthSq
        val halfFeather = mask.feather.coerceIn(0f, 1f) * 0.5f
        val startT = 0.5f - halfFeather
        val endT = 0.5f + halfFeather
        when {
            t <= startT -> 1f
            t >= endT -> 0f
            halfFeather <= 1e-5f -> if (t <= 0.5f) 1f else 0f
            else -> {
                val u = ((t - startT) / (endT - startT)).coerceIn(0f, 1f)
                1f - smoothStep(u)
            }
        }
    }
    return (if (mask.inverted) 1f - raw else raw).coerceIn(0f, 1f)
}

/**
 * 任意の正規化座標 (x, y) に対する円形グラデーションマスクのカバレッジ（0f..1f）を算出する。
 * visible が false の場合は常に 0f を返す。
 */
internal fun computeRadialGradientCoverage(
    mask: PhotoRadialGradientMask,
    x: Float,
    y: Float,
    aspect: Float = 1f,
): Float {
    if (!mask.visible) return 0f
    val safeAspect = aspect.coerceAtLeast(0.01f)
    val dx = (x - mask.centerX) * safeAspect
    val dy = y - mask.centerY
    val rad = mask.rotationDeg * (PI / 180.0)
    val cosA = cos(rad).toFloat()
    val sinA = sin(rad).toFloat()
    val localX = dx * cosA + dy * sinA
    val localY = -dx * sinA + dy * cosA
    val rx = (mask.radiusX * safeAspect).coerceAtLeast(1e-4f)
    val ry = mask.radiusY.coerceAtLeast(1e-4f)
    val normalizedDist = hypot(localX / rx, localY / ry)
    val inner = 1f - mask.feather.coerceIn(0f, 1f)
    val raw = when {
        normalizedDist <= inner -> 1f
        normalizedDist >= 1f -> 0f
        inner >= 1f - 1e-5f -> if (normalizedDist <= 1f) 1f else 0f
        else -> {
            val u = ((normalizedDist - inner) / (1f - inner)).coerceIn(0f, 1f)
            1f - smoothStep(u)
        }
    }
    return (if (mask.inverted) 1f - raw else raw).coerceIn(0f, 1f)
}

/** 線形グラデーションマスクのカバレッジ配列（0f..1f）を生成する。 */
internal fun computeLinearGradientMaskArray(
    mask: PhotoLinearGradientMask,
    width: Int,
    height: Int,
    aspectOverride: Float? = null,
    pointMapper: ((Float, Float, FloatArray) -> Unit)? = null,
): FloatArray {
    require(width > 0 && height > 0)
    val aspect = aspectOverride ?: (width.toFloat() / height.toFloat())
    val output = FloatArray(width * height)
    if (!mask.visible) return output
    val mapped = if (pointMapper != null) FloatArray(2) else null
    for (py in 0 until height) {
        val ny = (py + 0.5f) / height.toFloat()
        val rowOffset = py * width
        for (px in 0 until width) {
            val nx = (px + 0.5f) / width.toFloat()
            val mx: Float
            val my: Float
            if (pointMapper != null && mapped != null) {
                pointMapper(nx, ny, mapped)
                mx = mapped[0]
                my = mapped[1]
            } else {
                mx = nx
                my = ny
            }
            output[rowOffset + px] = computeLinearGradientCoverage(mask, mx, my, aspect)
        }
    }
    return output
}

/** 円形グラデーションマスクのカバレッジ配列（0f..1f）を生成する。 */
internal fun computeRadialGradientMaskArray(
    mask: PhotoRadialGradientMask,
    width: Int,
    height: Int,
    aspectOverride: Float? = null,
    pointMapper: ((Float, Float, FloatArray) -> Unit)? = null,
): FloatArray {
    require(width > 0 && height > 0)
    val aspect = aspectOverride ?: (width.toFloat() / height.toFloat())
    val output = FloatArray(width * height)
    if (!mask.visible) return output
    val mapped = if (pointMapper != null) FloatArray(2) else null
    for (py in 0 until height) {
        val ny = (py + 0.5f) / height.toFloat()
        val rowOffset = py * width
        for (px in 0 until width) {
            val nx = (px + 0.5f) / width.toFloat()
            val mx: Float
            val my: Float
            if (pointMapper != null && mapped != null) {
                pointMapper(nx, ny, mapped)
                mx = mapped[0]
                my = mapped[1]
            } else {
                mx = nx
                my = ny
            }
            output[rowOffset + px] = computeRadialGradientCoverage(mask, mx, my, aspect)
        }
    }
    return output
}

/** カバレッジ配列から PhotoMaskOverlay 互換のグレースケール ARGB ピクセル配列を生成する。 */
internal fun gradientCoverageToMaskPixels(coverage: FloatArray): IntArray {
    val pixels = IntArray(coverage.size)
    for (i in coverage.indices) {
        val gray = (coverage[i].coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        pixels[i] = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
    }
    return pixels
}

/** 線形グラデーションのソフトマスク ARGB ピクセル配列を生成する。 */
internal fun generateLinearGradientMaskPixels(
    mask: PhotoLinearGradientMask,
    width: Int,
    height: Int,
): IntArray = gradientCoverageToMaskPixels(computeLinearGradientMaskArray(mask, width, height))

/** 円形グラデーションのソフトマスク ARGB ピクセル配列を生成する。 */
internal fun generateRadialGradientMaskPixels(
    mask: PhotoRadialGradientMask,
    width: Int,
    height: Int,
): IntArray = gradientCoverageToMaskPixels(computeRadialGradientMaskArray(mask, width, height))

/** カバレッジ配列に従って画素配列へローカル調整を適用する。 */
internal fun applyPhotoGradientMaskToPixels(
    pixels: IntArray,
    width: Int,
    height: Int,
    coverage: FloatArray,
    adjustments: PhotoMaskAdjustments,
) {
    require(pixels.size == width * height && coverage.size == pixels.size)
    if (adjustments.isIdentity) return

    val working = if (adjustments.blur > 0f || adjustments.clarity != 0f) pixels.copyOf() else pixels
    val exposureGain = Math.pow(2.0, adjustments.exposure.toDouble()).toFloat()
    val contrastSlope = adjustments.contrast
    val satSlope = adjustments.saturation
    val tempShift = adjustments.temperature * 28f
    val tintShift = adjustments.tint * 24f

    for (y in 0 until height) {
        val row = y * width
        for (x in 0 until width) {
            val idx = row + x
            val cov = coverage[idx].coerceIn(0f, 1f)
            if (cov <= 1e-4f) continue

            val p = working[idx]
            val a = p and 0xFF000000.toInt()
            var r = ((p ushr 16) and 0xFF).toFloat()
            var g = ((p ushr 8) and 0xFF).toFloat()
            var b = (p and 0xFF).toFloat()

            // ぼかし／明瞭度は近傍平均との差分から軽量に近似する
            if (adjustments.blur > 0f || adjustments.clarity != 0f) {
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var count = 0
                for (dy in -1..1) {
                    val ny = (y + dy).coerceIn(0, height - 1)
                    val nRow = ny * width
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, width - 1)
                        val np = working[nRow + nx]
                        sumR += (np ushr 16) and 0xFF
                        sumG += (np ushr 8) and 0xFF
                        sumB += np and 0xFF
                        count++
                    }
                }
                val avgR = sumR / count
                val avgG = sumG / count
                val avgB = sumB / count
                if (adjustments.blur > 0f) {
                    val mixBlur = adjustments.blur.coerceIn(0f, 1f)
                    r += (avgR - r) * mixBlur
                    g += (avgG - g) * mixBlur
                    b += (avgB - b) * mixBlur
                }
                if (adjustments.clarity != 0f) {
                    val detailGain = adjustments.clarity * 0.45f
                    r += (r - avgR) * detailGain
                    g += (g - avgG) * detailGain
                    b += (b - avgB) * detailGain
                }
            }

            if (adjustments.exposure != 0f) {
                r *= exposureGain
                g *= exposureGain
                b *= exposureGain
            }
            if (contrastSlope != 1f) {
                r = (r - 128f) * contrastSlope + 128f
                g = (g - 128f) * contrastSlope + 128f
                b = (b - 128f) * contrastSlope + 128f
            }

            val luma01 = ((r * 0.299f + g * 0.587f + b * 0.114f) / 255f).coerceIn(0f, 1f)
            if (adjustments.highlights != 0f && luma01 > 0.5f) {
                val hw = ((luma01 - 0.5f) * 2f).coerceIn(0f, 1f)
                val delta = adjustments.highlights * 48f * hw
                r += delta
                g += delta
                b += delta
            }
            if (adjustments.shadows != 0f && luma01 < 0.5f) {
                val sw = ((0.5f - luma01) * 2f).coerceIn(0f, 1f)
                val delta = adjustments.shadows * 48f * sw
                r += delta
                g += delta
                b += delta
            }

            if (tempShift != 0f || tintShift != 0f) {
                r += tempShift + tintShift * 0.5f
                g -= tintShift
                b -= tempShift - tintShift * 0.5f
            }

            if (satSlope != 1f) {
                val luma = r * 0.299f + g * 0.587f + b * 0.114f
                r = luma + (r - luma) * satSlope
                g = luma + (g - luma) * satSlope
                b = luma + (b - luma) * satSlope
            }

            val origR = ((p ushr 16) and 0xFF).toFloat()
            val origG = ((p ushr 8) and 0xFF).toFloat()
            val origB = (p and 0xFF).toFloat()
            val ri = (origR + (r - origR) * cov).roundToInt().coerceIn(0, 255)
            val gi = (origG + (g - origG) * cov).roundToInt().coerceIn(0, 255)
            val bi = (origB + (b - origB) * cov).roundToInt().coerceIn(0, 255)
            pixels[idx] = a or (ri shl 16) or (gi shl 8) or bi
        }
    }
}

/** Bitmap へ線形グラデーションマスクを適用した新規 Bitmap を返す。 */
internal fun applyLinearGradientMaskToBitmap(
    source: Bitmap,
    mask: PhotoLinearGradientMask,
): Bitmap {
    require(!source.isRecycled && source.width > 0 && source.height > 0)
    val output = source.copy(Bitmap.Config.ARGB_8888, true)
    if (!mask.visible || mask.adjustments.isIdentity) return output
    val pixels = IntArray(output.width * output.height)
    output.getPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
    val coverage = computeLinearGradientMaskArray(mask, output.width, output.height)
    applyPhotoGradientMaskToPixels(pixels, output.width, output.height, coverage, mask.adjustments)
    output.setPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
    return output
}

/** Bitmap へ円形グラデーションマスクを適用した新規 Bitmap を返す。 */
internal fun applyRadialGradientMaskToBitmap(
    source: Bitmap,
    mask: PhotoRadialGradientMask,
): Bitmap {
    require(!source.isRecycled && source.width > 0 && source.height > 0)
    val output = source.copy(Bitmap.Config.ARGB_8888, true)
    if (!mask.visible || mask.adjustments.isIdentity) return output
    val pixels = IntArray(output.width * output.height)
    output.getPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
    val coverage = computeRadialGradientMaskArray(mask, output.width, output.height)
    applyPhotoGradientMaskToPixels(pixels, output.width, output.height, coverage, mask.adjustments)
    output.setPixels(pixels, 0, output.width, 0, 0, output.width, output.height)
    return output
}

private fun smoothStep(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return c * c * (3f - 2f * c)
}

private enum class LinearHandle { Start, End, Move }
private enum class RadialHandle { Center, RadiusX, RadiusY, Rotate }

/**
 * 線形／円形グラデーションマスクのハンドルを直接ドラッグ操作するオーバーレイ。
 */
@Composable
internal fun PhotoGradientMaskOverlay(
    kind: PhotoGradientMaskKind,
    linearMask: PhotoLinearGradientMask,
    radialMask: PhotoRadialGradientMask,
    onLinearMaskChange: (PhotoLinearGradientMask) -> Unit,
    onRadialMaskChange: (PhotoRadialGradientMask) -> Unit,
    modifier: Modifier = Modifier,
    snapToGuides: Boolean = true,
) {
    var activeHandleIndex by remember { mutableStateOf(-1) }
    val motionScale = LocalSystemMotionScale.current
    val handleScale by animateFloatAsState(
        targetValue = if (activeHandleIndex >= 0) 1.18f else 1f,
        animationSpec = if (motionScale <= 0f) snap() else spring(
            dampingRatio = 0.82f,
            stiffness = scaledSpringStiffness(620f, motionScale),
        ),
        label = "グラデーションハンドル拡大",
    )

    val currentLinear by rememberUpdatedState(linearMask)
    val currentRadial by rememberUpdatedState(radialMask)
    val currentOnLinearChange by rememberUpdatedState(onLinearMaskChange)
    val currentOnRadialChange by rememberUpdatedState(onRadialMaskChange)
    val currentSnap by rememberUpdatedState(snapToGuides)

    Box(
        modifier
            .fillMaxSize()
            .testTag("photo-gradient-mask-overlay")
            .semantics { contentDescription = "グラデーションマスク操作領域" }
            .pointerInput(kind) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val threshold = 32.dp.toPx()

                    if (kind == PhotoGradientMaskKind.Linear) {
                        val initial = currentLinear
                        val startPx = Offset(initial.startX * w, initial.startY * h)
                        val endPx = Offset(initial.endX * w, initial.endY * h)
                        val midPx = (startPx + endPx) * 0.5f
                        val startDist = (down.position - startPx).getDistance()
                        val endDist = (down.position - endPx).getDistance()
                        val midDist = (down.position - midPx).getDistance()
                        val target = when {
                            startDist <= threshold && startDist <= endDist -> LinearHandle.Start
                            endDist <= threshold -> LinearHandle.End
                            midDist <= threshold * 1.4f -> LinearHandle.Move
                            else -> null
                        } ?: return@awaitEachGesture

                        down.consume()
                        activeHandleIndex = target.ordinal
                        val downNorm = Offset(down.position.x / w, down.position.y / h)
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!pointer.pressed) break
                                val nx = (pointer.position.x / w).coerceIn(-0.5f, 1.5f)
                                val ny = (pointer.position.y / h).coerceIn(-0.5f, 1.5f)
                                fun snap(v: Float): Float =
                                    if (currentSnap && abs(v - 0.5f) < 0.025f) 0.5f else v
                                val updated = when (target) {
                                    LinearHandle.Start -> initial.copy(startX = snap(nx), startY = snap(ny))
                                    LinearHandle.End -> initial.copy(endX = snap(nx), endY = snap(ny))
                                    LinearHandle.Move -> {
                                        val dx = nx - downNorm.x
                                        val dy = ny - downNorm.y
                                        initial.copy(
                                            startX = (initial.startX + dx).coerceIn(-0.5f, 1.5f),
                                            startY = (initial.startY + dy).coerceIn(-0.5f, 1.5f),
                                            endX = (initial.endX + dx).coerceIn(-0.5f, 1.5f),
                                            endY = (initial.endY + dy).coerceIn(-0.5f, 1.5f),
                                        )
                                    }
                                }
                                currentOnLinearChange(updated)
                                pointer.consume()
                            }
                        } finally {
                            activeHandleIndex = -1
                        }
                    } else {
                        val initial = currentRadial
                        val centerPx = Offset(initial.centerX * w, initial.centerY * h)
                        val rad = initial.rotationDeg * (PI / 180.0)
                        val cosA = cos(rad).toFloat()
                        val sinA = sin(rad).toFloat()
                        val rxHandlePx = centerPx + Offset(initial.radiusX * w * cosA, initial.radiusX * w * sinA)
                        val ryHandlePx = centerPx + Offset(-initial.radiusY * h * sinA, initial.radiusY * h * cosA)
                        val rotDist = initial.radiusY * h + 28.dp.toPx()
                        val rotHandlePx = centerPx + Offset(rotDist * sinA, -rotDist * cosA)

                        val dCenter = (down.position - centerPx).getDistance()
                        val dRx = (down.position - rxHandlePx).getDistance()
                        val dRy = (down.position - ryHandlePx).getDistance()
                        val dRot = (down.position - rotHandlePx).getDistance()

                        val target = when {
                            dCenter <= threshold -> RadialHandle.Center
                            dRx <= threshold -> RadialHandle.RadiusX
                            dRy <= threshold -> RadialHandle.RadiusY
                            dRot <= threshold -> RadialHandle.Rotate
                            else -> null
                        } ?: return@awaitEachGesture

                        down.consume()
                        activeHandleIndex = target.ordinal
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!pointer.pressed) break
                                val nx = (pointer.position.x / w).coerceIn(-0.5f, 1.5f)
                                val ny = (pointer.position.y / h).coerceIn(-0.5f, 1.5f)
                                fun snap(v: Float): Float =
                                    if (currentSnap && abs(v - 0.5f) < 0.025f) 0.5f else v
                                val updated = when (target) {
                                    RadialHandle.Center -> initial.copy(centerX = snap(nx), centerY = snap(ny))
                                    RadialHandle.RadiusX -> {
                                        val pxDx = pointer.position.x - centerPx.x
                                        val pxDy = pointer.position.y - centerPx.y
                                        val projPx = pxDx * cosA + pxDy * sinA
                                        initial.copy(radiusX = (abs(projPx) / w).coerceIn(0.03f, 1.5f))
                                    }
                                    RadialHandle.RadiusY -> {
                                        val pxDx = pointer.position.x - centerPx.x
                                        val pxDy = pointer.position.y - centerPx.y
                                        val projPx = -pxDx * sinA + pxDy * cosA
                                        initial.copy(radiusY = (abs(projPx) / h).coerceIn(0.03f, 1.5f))
                                    }
                                    RadialHandle.Rotate -> {
                                        val angle = atan2(
                                            (pointer.position.x - centerPx.x).toDouble(),
                                            -(pointer.position.y - centerPx.y).toDouble(),
                                        ) * 180.0 / PI
                                        val snapped = if (currentSnap && abs(angle) < 4.0) 0f else angle.toFloat()
                                        initial.copy(rotationDeg = snapped.coerceIn(-180f, 180f))
                                    }
                                }
                                currentOnRadialChange(updated)
                                pointer.consume()
                            }
                        } finally {
                            activeHandleIndex = -1
                        }
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val guideColor = Color(0xFF8CC2FF)
            val dash = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx()))
            if (kind == PhotoGradientMaskKind.Linear) {
                val start = Offset(linearMask.startX * w, linearMask.startY * h)
                val end = Offset(linearMask.endX * w, linearMask.endY * h)
                val mid = (start + end) * 0.5f
                drawLine(guideColor.copy(alpha = 0.85f), start, end, strokeWidth = 2.dp.toPx())

                // フェザー境界ライン（開始側と終了側に直交線を描画）
                val dir = end - start
                val len = dir.getDistance().coerceAtLeast(1f)
                val perp = Offset(-dir.y / len, dir.x / len) * maxOf(w, h)
                val halfFeather = linearMask.feather * 0.5f
                val tStart = Offset(
                    start.x + dir.x * (0.5f - halfFeather),
                    start.y + dir.y * (0.5f - halfFeather),
                )
                val tEnd = Offset(
                    start.x + dir.x * (0.5f + halfFeather),
                    start.y + dir.y * (0.5f + halfFeather),
                )
                drawLine(Color.White.copy(alpha = 0.55f), tStart - perp, tStart + perp, 1.2.dp.toPx(), pathEffect = dash)
                drawLine(Color.White.copy(alpha = 0.55f), mid - perp, mid + perp, 1.5.dp.toPx())
                drawLine(Color.White.copy(alpha = 0.55f), tEnd - perp, tEnd + perp, 1.2.dp.toPx(), pathEffect = dash)

                val sRadius = 9.dp.toPx() * if (activeHandleIndex == LinearHandle.Start.ordinal) handleScale else 1f
                val eRadius = 9.dp.toPx() * if (activeHandleIndex == LinearHandle.End.ordinal) handleScale else 1f
                drawCircle(Color.Black.copy(alpha = 0.6f), sRadius + 2.dp.toPx(), start)
                drawCircle(guideColor, sRadius, start)
                drawCircle(Color.Black.copy(alpha = 0.6f), eRadius + 2.dp.toPx(), end)
                drawCircle(Color.White, eRadius, end)
                drawCircle(Color.White.copy(alpha = 0.85f), 5.dp.toPx(), mid)
            } else {
                val center = Offset(radialMask.centerX * w, radialMask.centerY * h)
                val rxPx = radialMask.radiusX * w
                val ryPx = radialMask.radiusY * h
                rotate(radialMask.rotationDeg, pivot = center) {
                    val topLeft = Offset(center.x - rxPx, center.y - ryPx)
                    val ovalSize = androidx.compose.ui.geometry.Size(rxPx * 2f, ryPx * 2f)
                    drawOval(
                        color = guideColor,
                        topLeft = topLeft,
                        size = ovalSize,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                    val innerScale = (1f - radialMask.feather).coerceIn(0f, 1f)
                    if (innerScale > 0.02f && innerScale < 0.99f) {
                        val irx = rxPx * innerScale
                        val iry = ryPx * innerScale
                        drawOval(
                            color = Color.White.copy(alpha = 0.55f),
                            topLeft = Offset(center.x - irx, center.y - iry),
                            size = androidx.compose.ui.geometry.Size(irx * 2f, iry * 2f),
                            style = Stroke(width = 1.2.dp.toPx(), pathEffect = dash),
                        )
                    }
                    val rxPoint = Offset(center.x + rxPx, center.y)
                    val ryPoint = Offset(center.x, center.y + ryPx)
                    val rotPoint = Offset(center.x, center.y - ryPx - 28.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.6f), Offset(center.x, center.y - ryPx), rotPoint, 1.5.dp.toPx())
                    listOf(
                        rxPoint to (activeHandleIndex == RadialHandle.RadiusX.ordinal),
                        ryPoint to (activeHandleIndex == RadialHandle.RadiusY.ordinal),
                        rotPoint to (activeHandleIndex == RadialHandle.Rotate.ordinal),
                    ).forEach { (pt, active) ->
                        val r = 7.dp.toPx() * if (active) handleScale else 1f
                        drawCircle(Color.Black.copy(alpha = 0.6f), r + 2.dp.toPx(), pt)
                        drawCircle(Color.White, r, pt)
                    }
                }
                val cRadius = 8.dp.toPx() * if (activeHandleIndex == RadialHandle.Center.ordinal) handleScale else 1f
                drawCircle(Color.Black.copy(alpha = 0.6f), cRadius + 2.dp.toPx(), center)
                drawCircle(guideColor, cRadius, center)
            }
        }
    }
}

/**
 * edge-to-edge・Liquid Glass スタイルのグラデーションマスク編集ダイアログ。
 */
@Composable
internal fun PhotoGradientMaskEditor(
    source: Bitmap,
    initialKind: PhotoGradientMaskKind = PhotoGradientMaskKind.Linear,
    initialLinearMask: PhotoLinearGradientMask = PhotoLinearGradientMask(),
    initialRadialMask: PhotoRadialGradientMask = PhotoRadialGradientMask(),
    snapToGuides: Boolean = true,
    onCancel: () -> Unit,
    onApplyLinear: (PhotoLinearGradientMask) -> Unit = {},
    onApplyRadial: (PhotoRadialGradientMask) -> Unit = {},
) {
    var kind by remember { mutableStateOf(initialKind) }
    var linearMask by remember { mutableStateOf(initialLinearMask) }
    var radialMask by remember { mutableStateOf(initialRadialMask) }

    val previewBitmap = remember(source, kind, linearMask, radialMask) {
        if (kind == PhotoGradientMaskKind.Linear) {
            applyLinearGradientMaskToBitmap(source, linearMask)
        } else {
            applyRadialGradientMaskToBitmap(source, radialMask)
        }
    }
    DisposableEffect(previewBitmap) {
        onDispose {
            if (previewBitmap !== source && !previewBitmap.isRecycled) {
                previewBitmap.recycle()
            }
        }
    }

    val currentAdjustments = if (kind == PhotoGradientMaskKind.Linear) linearMask.adjustments else radialMask.adjustments
    fun updateAdjustments(next: PhotoMaskAdjustments) {
        if (kind == PhotoGradientMaskKind.Linear) linearMask = linearMask.copy(adjustments = next)
        else radialMask = radialMask.copy(adjustments = next)
    }

    val displayAspect = (source.width.toFloat() / source.height.toFloat()).coerceAtLeast(0.1f)
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        EssentialTheme(darkTheme = true) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
        GlassBackdropScope(
            modifier = Modifier
                .fillMaxSize()
                .background(EditorBackground)
                .testTag("photo-gradient-mask-editor"),
            background = {
                BoxWithConstraints(
                    Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .padding(start = 12.dp, top = 64.dp, end = 12.dp, bottom = 268.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val width = minOf(maxWidth, maxHeight * displayAspect)
                    Box(
                        Modifier
                            .width(width)
                            .aspectRatio(displayAspect)
                            .clipToBounds(),
                    ) {
                        androidx.compose.foundation.Image(
                            bitmap = previewBitmap.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                        PhotoGradientMaskOverlay(
                            kind = kind,
                            linearMask = linearMask,
                            radialMask = radialMask,
                            onLinearMaskChange = { linearMask = it },
                            onRadialMaskChange = { radialMask = it },
                            snapToGuides = snapToGuides,
                        )
                    }
                }
            },
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                val cancelInteraction = remember { MutableInteractionSource() }
                val applyInteraction = remember { MutableInteractionSource() }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .liquidGlass(RoundedCornerShape(24.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onCancel,
                        interactionSource = cancelInteraction,
                        modifier = Modifier
                            .editorPressMotion(cancelInteraction)
                            .testTag("photo-gradient-mask-cancel"),
                    ) { Text("キャンセル") }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PhotoGradientMaskKind.entries.forEach { candidate ->
                            FilterChip(
                                selected = kind == candidate,
                                onClick = { kind = candidate },
                                label = { Text(candidate.label) },
                                modifier = Modifier.testTag("photo-gradient-kind-${candidate.name.lowercase(Locale.ROOT)}"),
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            if (kind == PhotoGradientMaskKind.Linear) onApplyLinear(linearMask)
                            else onApplyRadial(radialMask)
                        },
                        interactionSource = applyInteraction,
                        modifier = Modifier
                            .editorPressMotion(applyInteraction)
                            .testTag("photo-gradient-mask-apply"),
                    ) { Text("適用") }
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .readableGlassCard(24.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val feather = if (kind == PhotoGradientMaskKind.Linear) linearMask.feather else radialMask.feather
                    val inverted = if (kind == PhotoGradientMaskKind.Linear) linearMask.inverted else radialMask.inverted
                    val visible = if (kind == PhotoGradientMaskKind.Linear) linearMask.visible else radialMask.visible

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("反転", fontSize = 13.sp, color = Color.White)
                            Switch(
                                checked = inverted,
                                onCheckedChange = { v ->
                                    if (kind == PhotoGradientMaskKind.Linear) linearMask = linearMask.copy(inverted = v)
                                    else radialMask = radialMask.copy(inverted = v)
                                },
                                modifier = Modifier.testTag("photo-gradient-mask-invert"),
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("表示", fontSize = 13.sp, color = Color.White)
                            Switch(
                                checked = visible,
                                onCheckedChange = { v ->
                                    if (kind == PhotoGradientMaskKind.Linear) linearMask = linearMask.copy(visible = v)
                                    else radialMask = radialMask.copy(visible = v)
                                },
                                modifier = Modifier.testTag("photo-gradient-mask-visible"),
                            )
                        }
                        TextButton(
                            onClick = { updateAdjustments(PhotoMaskAdjustments()) },
                            modifier = Modifier.testTag("photo-gradient-mask-reset"),
                        ) { Text("リセット") }
                    }

                    PhotoMaskSliderRow(
                        label = "境界のぼかし",
                        formatted = "${(feather * 100f).roundToInt()}%",
                        value = feather,
                        range = 0f..1f,
                        tag = "photo-gradient-mask-feather",
                    ) { v ->
                        if (kind == PhotoGradientMaskKind.Linear) linearMask = linearMask.copy(feather = v)
                        else radialMask = radialMask.copy(feather = v)
                    }
                    PhotoMaskSliderRow(
                        label = "露出",
                        formatted = String.format(Locale.US, "%+.2f", currentAdjustments.exposure),
                        value = currentAdjustments.exposure,
                        range = -3f..3f,
                        tag = "photo-gradient-mask-exposure",
                    ) { updateAdjustments(currentAdjustments.copy(exposure = it)) }
                    PhotoMaskSliderRow(
                        label = "コントラスト",
                        formatted = "${(currentAdjustments.contrast * 100f).roundToInt()}%",
                        value = currentAdjustments.contrast,
                        range = 0f..2f,
                        tag = "photo-gradient-mask-contrast",
                    ) { updateAdjustments(currentAdjustments.copy(contrast = it)) }
                    PhotoMaskSliderRow(
                        label = "ハイライト",
                        formatted = "${(currentAdjustments.highlights * 100f).roundToInt()}",
                        value = currentAdjustments.highlights,
                        range = -1f..1f,
                        tag = "photo-gradient-mask-highlights",
                    ) { updateAdjustments(currentAdjustments.copy(highlights = it)) }
                    PhotoMaskSliderRow(
                        label = "シャドウ",
                        formatted = "${(currentAdjustments.shadows * 100f).roundToInt()}",
                        value = currentAdjustments.shadows,
                        range = -1f..1f,
                        tag = "photo-gradient-mask-shadows",
                    ) { updateAdjustments(currentAdjustments.copy(shadows = it)) }
                    PhotoMaskSliderRow(
                        label = "彩度",
                        formatted = "${(currentAdjustments.saturation * 100f).roundToInt()}%",
                        value = currentAdjustments.saturation,
                        range = 0f..2f,
                        tag = "photo-gradient-mask-saturation",
                    ) { updateAdjustments(currentAdjustments.copy(saturation = it)) }
                    PhotoMaskSliderRow(
                        label = "色温度",
                        formatted = "${(currentAdjustments.temperature * 100f).roundToInt()}",
                        value = currentAdjustments.temperature,
                        range = -1f..1f,
                        tag = "photo-gradient-mask-temperature",
                    ) { updateAdjustments(currentAdjustments.copy(temperature = it)) }
                    PhotoMaskSliderRow(
                        label = "色かぶり",
                        formatted = "${(currentAdjustments.tint * 100f).roundToInt()}",
                        value = currentAdjustments.tint,
                        range = -1f..1f,
                        tag = "photo-gradient-mask-tint",
                    ) { updateAdjustments(currentAdjustments.copy(tint = it)) }
                    PhotoMaskSliderRow(
                        label = "明瞭度",
                        formatted = "${(currentAdjustments.clarity * 100f).roundToInt()}",
                        value = currentAdjustments.clarity,
                        range = -1f..1f,
                        tag = "photo-gradient-mask-clarity",
                    ) { updateAdjustments(currentAdjustments.copy(clarity = it)) }
                    PhotoMaskSliderRow(
                        label = "ぼかし",
                        formatted = "${(currentAdjustments.blur * 100f).roundToInt()}%",
                        value = currentAdjustments.blur,
                        range = 0f..1f,
                        tag = "photo-gradient-mask-blur",
                    ) { updateAdjustments(currentAdjustments.copy(blur = it)) }
                }
            }
        }
            }
        }
    }
}

@Composable
private fun PhotoMaskSliderRow(
    label: String,
    formatted: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 13.sp, color = Color.White)
            Text(formatted, fontSize = 13.sp, color = Color(0xFFD1DFFF), style = TextStyle(fontFeatureSettings = "tnum"))
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag)
                .semantics { contentDescription = label },
        )
    }
}
