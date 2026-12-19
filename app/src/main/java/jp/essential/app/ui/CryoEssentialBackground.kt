package jp.essential.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import jp.essential.app.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** 人物イラストのメッシュ変形パラメータを共通化する仕様。 */
internal data class CharacterMeshMotionSpec(
    val faceCenterX: Float,
    val faceCenterY: Float,
    val breathCenterY: Float,
    val floatYFraction: Float,
    val floatXFraction: Float,
    val breathFraction: Float,
    val upperPartCutoffY: Float,
    val upperSpreadXFraction: Float,
    val upperLiftYFraction: Float,
    val waveStartY: Float,
    val waveFullY: Float,
    val waveXFraction: Float,
    val hemRippleXFraction: Float,
    val hemRippleYFraction: Float,
)

/** 顔周辺を保護しつつ、全身浮遊・呼吸・上部装飾・髪裾の進行波をメッシュ頂点へ反映する。 */
internal fun fillCharacterMeshVertices(
    vertices: FloatArray,
    columns: Int,
    rows: Int,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    angle: Float,
    spec: CharacterMeshMotionSpec,
) {
    val floatY = sin(angle) * height * spec.floatYFraction
    val floatX = -cos(angle) * width * spec.floatXFraction
    val bodyBreath = 1f + sin(angle - .35f) * spec.breathFraction
    for (row in 0..rows) {
        val y = row.toFloat() / rows
        for (column in 0..columns) {
            val x = column.toFloat() / columns
            val distanceX = abs(x - spec.faceCenterX)
            val outerX = smoothStepRange(.10f, .44f, distanceX)
            val faceLock = smoothStepRange(.09f, .24f, hypot(x - spec.faceCenterX, (y - spec.faceCenterY) * 1.4f))
            val upperMask = (1f - smoothStepRange(spec.upperPartCutoffY * .55f, spec.upperPartCutoffY, y)) * outerX
            val upperSpreadX = (if (x >= spec.faceCenterX) 1f else -1f) *
                sin(angle - .45f) * width * spec.upperSpreadXFraction * upperMask
            val upperLiftY = sin(angle - .55f) * height * spec.upperLiftYFraction * upperMask
            val hairSkirtMask = smoothStepRange(spec.waveStartY, spec.waveFullY, y) * outerX
            val hemMask = smoothStepRange(.42f, .92f, y) * smoothStepRange(.06f, .36f, distanceX)
            val waveX = sin(angle - y * 3.4f + (x - spec.faceCenterX) * 1.6f) * width * spec.waveXFraction * hairSkirtMask
            val hemRippleX = sin(angle - y * 2.8f) * width * spec.hemRippleXFraction * hemMask
            val hemRippleY = cos(angle - y * 2.6f - distanceX * 2.0f) * height * spec.hemRippleYFraction *
                smoothStepRange(.36f, .92f, y) * (.35f + .65f * outerX)
            val index = (row * (columns + 1) + column) * 2
            vertices[index] = left + (spec.faceCenterX + (x - spec.faceCenterX) * bodyBreath) * width + floatX +
                upperSpreadX + (waveX + hemRippleX) * faceLock
            vertices[index + 1] = top + (spec.breathCenterY + (y - spec.breathCenterY) * bodyBreath) * height + floatY +
                upperLiftY + hemRippleY * faceLock
        }
    }
}

internal fun smoothStepRange(edge0: Float, edge1: Float, value: Float): Float {
    val bounded = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return bounded * bounded * (3f - 2f * bounded)
}

private val CryoCharacterMotionSpec = CharacterMeshMotionSpec(
    faceCenterX = .525f,
    faceCenterY = .15f,
    breathCenterY = .32f,
    floatYFraction = .0072f,
    floatXFraction = .0021f,
    breathFraction = .0024f,
    upperPartCutoffY = .34f,
    upperSpreadXFraction = .0055f,
    upperLiftYFraction = .0035f,
    waveStartY = .16f,
    waveFullY = .40f,
    waveXFraction = .0132f,
    hemRippleXFraction = .0072f,
    hemRippleYFraction = .0048f,
)

/** Cryo Essential（アナスターシャ）の色鉛筆イラストをGIF準拠のモーションと透過雪紋章で表示する。 */
@Composable
internal fun CryoEssentialBackground(dark: Boolean, motionEnabled: Boolean) {
    val artwork = ImageBitmap.imageResource(R.drawable.cryo_anastasya_pencil_v1)
    val bitmap = remember(artwork) { artwork.asAndroidBitmap() }
    val crest = ImageBitmap.imageResource(R.drawable.cryo_snowflake_crest_v1)
    val phase = rememberDecorativePhase(5_000, enabled = motionEnabled)
    val crestPhase = rememberDecorativePhase(48_000, enabled = motionEnabled)
    val columns = 24
    val rows = 36
    val vertices = remember { FloatArray((columns + 1) * (rows + 1) * 2) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG) }
    val crestMainTint = remember(dark) {
        ColorFilter.tint(if (dark) Color(0xFFE2F8FF) else Color(0xFF1B6B9B))
    }
    val crestGlowTint = remember(dark) {
        ColorFilter.tint(if (dark) Color(0xFF6ED0FF) else Color(0xFF5CAEE0))
    }
    val cachedCrestHalo = remember(dark) { arrayOfNulls<Brush>(1) }
    val cachedCrestRadius = remember(dark) { FloatArray(1) { -1f } }
    Canvas(Modifier.fillMaxSize()) {
        val crestCenter = Offset(size.width * .5f, size.height * .36f)
        val crestSize = min(size.width * 1.12f, size.height * .56f)
        val haloRadius = crestSize * .56f
        val shimmer = .88f + .12f * sin(crestPhase.value * (2 * PI).toFloat() * 4f)
        val haloBrush = cachedCrestHalo[0]?.takeIf { cachedCrestRadius[0] == haloRadius } ?: Brush.radialGradient(
            colors = listOf(
                Color(if (dark) 0xFF9EE6FF else 0xFF58AEDB).copy(alpha = if (dark) .22f else .15f),
                Color(if (dark) 0xFF3E9FD6 else 0xFF2E81B5).copy(alpha = if (dark) .10f else .07f),
                Color.Transparent,
            ),
            center = crestCenter,
            radius = haloRadius,
        ).also {
            cachedCrestHalo[0] = it
            cachedCrestRadius[0] = haloRadius
        }
        // 背後の透過雪紋章を包む氷光ハロー（alpha のみ shimmer で変化させ、シェーダーは再利用する）。
        drawCircle(
            brush = haloBrush,
            radius = haloRadius,
            center = crestCenter,
            alpha = shimmer,
        )
        val crestDstSize = IntSize(crestSize.toInt(), crestSize.toInt())
        val crestDstOffset = IntOffset(
            (crestCenter.x - crestDstSize.width / 2f).toInt(),
            (crestCenter.y - crestDstSize.height / 2f).toInt(),
        )
        val glowExpand = (crestSize * .022f).toInt()
        val glowDstSize = IntSize(crestDstSize.width + glowExpand * 2, crestDstSize.height + glowExpand * 2)
        val glowDstOffset = IntOffset(crestDstOffset.x - glowExpand, crestDstOffset.y - glowExpand)
        rotate(degrees = crestPhase.value * 360f, pivot = crestCenter) {
            drawImage(
                image = crest,
                dstOffset = glowDstOffset,
                dstSize = glowDstSize,
                alpha = (if (dark) .26f else .16f) * shimmer,
                colorFilter = crestGlowTint,
            )
            drawImage(
                image = crest,
                dstOffset = crestDstOffset,
                dstSize = crestDstSize,
                alpha = if (dark) .72f else .56f,
                colorFilter = crestMainTint,
            )
        }

        val scale = min(size.width * 1.12f / bitmap.width, size.height * 1.02f / bitmap.height)
        val width = bitmap.width * scale
        val height = bitmap.height * scale
        val left = (size.width - width) / 2f
        val top = (size.height - height) * .48f
        val angle = phase.value * (2 * PI).toFloat()
        fillCharacterMeshVertices(
            vertices = vertices,
            columns = columns,
            rows = rows,
            left = left,
            top = top,
            width = width,
            height = height,
            angle = angle,
            spec = CryoCharacterMotionSpec,
        )
        paint.alpha = if (dark) 242 else 224
        drawContext.canvas.nativeCanvas.drawBitmapMesh(bitmap, columns, rows, vertices, 0, null, 0, paint)
    }
}
