package jp.essential.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.imageResource
import jp.essential.app.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val PyroCharacterMotionSpec = CharacterMeshMotionSpec(
    faceCenterX = .45f,
    faceCenterY = .21f,
    breathCenterY = .44f,
    floatYFraction = .0072f,
    floatXFraction = .0021f,
    breathFraction = .0024f,
    upperPartCutoffY = .35f,
    upperSpreadXFraction = .0060f,
    upperLiftYFraction = .0038f,
    waveStartY = .10f,
    waveFullY = .34f,
    waveXFraction = .0135f,
    hemRippleXFraction = .0066f,
    hemRippleYFraction = .0045f,
)

/** Pyro Essential（マーヴィカ）の色鉛筆立ち絵を大きく配置し、下からの炎光差し込みと飛翔する火の粉を描く。 */
@Composable
internal fun PyroEssentialBackground(dark: Boolean, motionEnabled: Boolean) {
    val artwork = ImageBitmap.imageResource(R.drawable.pyro_mavuika_pencil_v1)
    val bitmap = remember(artwork) { artwork.asAndroidBitmap() }
    val phase = rememberDecorativePhase(5_000, enabled = motionEnabled)
    val flamePhase = rememberDecorativePhase(7_200, enabled = motionEnabled)
    val emberPhase = rememberDecorativePhase(16_000, enabled = motionEnabled)
    val emberPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0xFFFFFCE8.toInt(), 0xFFFF9C38.toInt(), 0xD4EB2E14.toInt(), 0x00EB2E14),
                floatArrayOf(0f, .20f, .52f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
    }
    val columns = 24
    val rows = 36
    val vertices = remember { FloatArray((columns + 1) * (rows + 1) * 2) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG) }
    val bottomGlowPaint = remember(dark) {
        Brush.verticalGradient(
            0f to Color.Transparent,
            .34f to Color.Transparent,
            .68f to Color(if (dark) 0xFFCC2814 else 0xFFFF7D3B).copy(alpha = if (dark) .18f else .14f),
            .88f to Color(if (dark) 0xFFFF5A1F else 0xFFFF9A42).copy(alpha = if (dark) .34f else .24f),
            1f to Color(if (dark) 0xFFFFB24D else 0xFFFFC56B).copy(alpha = if (dark) .46f else .30f),
        )
    }
    val bloomColors = remember(dark) {
        val baseAlpha = if (dark) .36f else .22f
        listOf(
            Color(0xFFFFD87D).copy(alpha = baseAlpha),
            Color(0xFFFF5A1C).copy(alpha = baseAlpha * .68f),
            Color(0xFFD61D12).copy(alpha = baseAlpha * .24f),
            Color.Transparent,
        )
    }
    val cachedBloomDim = remember(dark) { FloatArray(1) { -1f } }
    val cachedBlooms = remember(dark) { arrayOfNulls<Brush>(3) }
    Canvas(Modifier.fillMaxSize()) {
        val flameAngle = flamePhase.value * (2 * PI).toFloat()
        val pulse = .88f + .12f * sin(flameAngle)
        val secondaryPulse = .86f + .14f * cos(flameAngle * 1.5f)
        // 画面下部に燃える炎があるかのように、暖かな赤橙〜金色の照り返しを上方へ差し込ませる。
        drawRect(brush = bottomGlowPaint, alpha = pulse)
        // 下端から揺らぎながら差し込む炎の光源ブルーム（中央・左・右、シェーダーはサイズ変更時のみ生成）。
        val dim = size.maxDimension
        if (cachedBloomDim[0] != dim || cachedBlooms[0] == null) {
            cachedBloomDim[0] = dim
            cachedBlooms[0] = Brush.radialGradient(bloomColors, center = Offset.Zero, radius = dim * .56f)
            cachedBlooms[1] = Brush.radialGradient(bloomColors, center = Offset.Zero, radius = dim * .42f)
            cachedBlooms[2] = Brush.radialGradient(bloomColors, center = Offset.Zero, radius = dim * .44f)
        }
        val centerBloom = cachedBlooms[0]!!
        val leftBloom = cachedBlooms[1]!!
        val rightBloom = cachedBlooms[2]!!
        drawContext.canvas.save()
        drawContext.canvas.translate(size.width * (.50f + .04f * sin(flameAngle)), size.height * .98f)
        drawCircle(brush = centerBloom, radius = dim * .56f, center = Offset.Zero, alpha = pulse)
        drawContext.canvas.restore()
        drawContext.canvas.save()
        drawContext.canvas.translate(size.width * (.22f + .03f * cos(flameAngle * 1.3f)), size.height * 1.02f)
        drawCircle(brush = leftBloom, radius = dim * .42f, center = Offset.Zero, alpha = secondaryPulse)
        drawContext.canvas.restore()
        drawContext.canvas.save()
        drawContext.canvas.translate(size.width * (.78f - .03f * sin(flameAngle * 1.7f)), size.height * 1.01f)
        drawCircle(brush = rightBloom, radius = dim * .44f, center = Offset.Zero, alpha = secondaryPulse)
        drawContext.canvas.restore()

        val scale = min(size.width * 1.24f / bitmap.width, size.height * .82f / bitmap.height)
        val width = bitmap.width * scale
        val height = bitmap.height * scale
        val left = (size.width - width) / 2f
        val top = (size.height - height) * .46f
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
            spec = PyroCharacterMotionSpec,
        )
        paint.alpha = if (dark) 242 else 224
        val canvas = drawContext.canvas.nativeCanvas
        canvas.drawBitmapMesh(bitmap, columns, rows, vertices, 0, null, 0, paint)

        // 下方の炎から勢いよく舞い上がる大小の火の粉を描く。
        for (index in 0 until 72) {
            val speed = 1 + index % 3
            val progress = (emberPhase.value * speed + index * .618034f) % 1f
            val opacity = pyroEmberOpacity(progress, index % 3 == 0)
            if (opacity <= 0f) continue
            val seed = (index * .7548777f) % 1f
            val swirl = sin(progress * (2 * PI).toFloat() * (1.4f + (index % 3) * .35f) + index) *
                size.width * (.022f + progress * .018f)
            val x = size.width * (.05f + seed * .90f) + swirl
            // 下端直下（1.04）から発生し、上方へ舞い上がる。
            val y = size.height * (1.04f - progress * 1.08f)
            val sizeDecay = 1f - progress * .38f
            val radius = size.width * (.0065f + (index % 5) * .0020f) * sizeDecay
            emberPaint.alpha = (opacity * if (dark) 235f else 195f).toInt()
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(radius, radius * (1.15f + (index % 2) * .20f))
            canvas.drawCircle(0f, 0f, 1f, emberPaint)
            canvas.restore()
        }
    }
}

/** 下端から出た瞬間に強く光り、上昇とともに滑らかに消える火の粉の不透明度を返す。 */
internal fun pyroEmberOpacity(progress: Float, shortLived: Boolean): Float {
    val end = if (shortLived) .72f else 1f
    if (progress <= 0f || progress >= end) return 0f
    val fadeIn = smoothStepRange(0f, .06f, progress)
    val fadeOutStart = if (shortLived) .44f else .76f
    val fadeOut = 1f - smoothStepRange(fadeOutStart, end, progress)
    return fadeIn * fadeOut
}
