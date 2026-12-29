package jp.essential.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.imageResource
import jp.essential.app.R
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

private val RulerCharacterMotionSpec = CharacterMeshMotionSpec(
    faceCenterX = .50f,
    faceCenterY = .25f,
    breathCenterY = .35f,
    floatYFraction = .0072f,
    floatXFraction = .0021f,
    breathFraction = .0024f,
    upperPartCutoffY = .36f,
    upperSpreadXFraction = .0066f,
    upperLiftYFraction = .0039f,
    waveStartY = .20f,
    waveFullY = .44f,
    waveXFraction = .0132f,
    hemRippleXFraction = .0072f,
    hemRippleYFraction = .0048f,
)

/** 参照GIFの浮遊・髪裾の揺らぎ・翼の呼吸（60%速度・60%振幅）と大きな背後眼を再現する。 */
@Composable
internal fun RulerOfDeathBackground(dark: Boolean, motionEnabled: Boolean) {
    val rawArtwork = ImageBitmap.imageResource(R.drawable.ruler_of_death_pencil_v1)
    val rawEyeArtwork = ImageBitmap.imageResource(R.drawable.ruler_eye_pencil_v1)
    // 超巨大 WebP 原寸を毎フレーム drawBitmapMesh 補間しないよう、表示上限へ 1 回だけ縮小キャッシュする。
    val maxCharacterEdge = if (lightweightGlass) 900 else 1280
    val maxEyeEdge = if (lightweightGlass) 768 else 1080
    val bitmap = remember(rawArtwork, maxCharacterEdge) {
        downscaleBitmapIfNeeded(rawArtwork.asAndroidBitmap(), maxCharacterEdge)
    }
    val eyeBitmap = remember(rawEyeArtwork, maxEyeEdge) {
        downscaleBitmapIfNeeded(rawEyeArtwork.asAndroidBitmap(), maxEyeEdge)
    }
    val eye = remember { RulerEye() }
    // 4本の独立タイマーが別タイミングで再描画を起こさないよう、単一の共通クロックに統合する。
    val clockPhase = rememberDecorativePhase(
        durationMillis = 30_000,
        enabled = motionEnabled,
        frameIntervalMillis = if (lightweightGlass) 100L else 50L,
    )
    // 64粒のたびに RadialGradient.setLocalMatrix を呼ぶと OpenGL 上でパイプラインフラッシュが起きるため、
    // 単位サイズの発光スプライト Bitmap を 1 回だけ焼いて再利用する。
    val dustBitmap = remember {
        val spriteSize = 64
        android.graphics.Bitmap.createBitmap(spriteSize, spriteSize, android.graphics.Bitmap.Config.ARGB_8888).also { bmp ->
            val half = spriteSize / 2f
            val spriteCanvas = android.graphics.Canvas(bmp)
            val spritePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                shader = android.graphics.RadialGradient(
                    half, half, half,
                    intArrayOf(0xFFFFE5DB.toInt(), 0xFFFF6359.toInt(), 0xB8FF172E.toInt(), 0x00FF172E),
                    floatArrayOf(0f, .12f, .36f, 1f),
                    android.graphics.Shader.TileMode.CLAMP,
                )
            }
            spriteCanvas.drawCircle(half, half, half, spritePaint)
        }
    }
    val dustRect = remember { android.graphics.RectF() }
    val dustPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    }
    // 頂点数を 12x18 に最適化し、見た目の緩やかな揺らぎを保ちながらメッシュ負荷を 1/4 に抑える。
    val columns = 12
    val rows = 18
    val vertices = remember { FloatArray((columns + 1) * (rows + 1) * 2) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG) }
    Canvas(Modifier.fillMaxSize()) {
        val clock = clockPhase.value
        val phase = (clock * 6f) % 1f         // 5,000ms 周期
        val dustPhase = clock                 // 30,000ms 周期
        val eyePhase = (clock * 3.6f) % 1f    // 8,333ms 周期
        val scale = min(size.width * .98f / bitmap.width, size.height * .90f / bitmap.height)
        val width = bitmap.width * scale
        val height = bitmap.height * scale
        val left = (size.width - width) / 2f
        val top = (size.height - height) / 2f
        val angle = phase * (2 * PI).toFloat()
        fillCharacterMeshVertices(
            vertices = vertices,
            columns = columns,
            rows = rows,
            left = left,
            top = top,
            width = width,
            height = height,
            angle = angle,
            spec = RulerCharacterMotionSpec,
        )
        paint.alpha = if (dark) 220 else 180
        // 背後で存在感を保つため、大きな眼を上部の翼の奥へ配置し浅く揺らす。
        val eyeFloatY = sin(angle - .60f) * height * .0018f
        val canvas = drawContext.canvas.nativeCanvas
        eye.draw(canvas, eyeBitmap, size.width * .5f,
            top + height * .138f + eyeFloatY, size.width * 1.18f, eyePhase, eyePhase, dark)
        canvas.drawBitmapMesh(bitmap, columns, rows, vertices, 0, null, 0, paint)
        // 64粒の半数は下端から2/3の高さまでに消す。残りは上端で消す。
        for (index in 0 until 64) {
            val progress = (dustPhase * (1 + index % 2) + index * .618034f) % 1f
            val opacity = rulerDustOpacity(progress, index < 32)
            if (opacity <= 0f) continue
            val seed = (index * .7548777f) % 1f
            val drift = sin(progress * (2 * PI).toFloat() + index) * size.width * .022f
            val x = size.width * (.035f + seed * .93f) + drift
            val y = size.height * (1f - progress)
            val radius = size.width * (.006f + (index % 5) * .0015f)
            dustRect.set(x - radius, y - radius, x + radius, y + radius)
            dustPaint.alpha = (opacity * if (dark) 220f else 185f).toInt()
            canvas.drawBitmap(dustBitmap, null, dustRect, dustPaint)
        }
    }
}

/** 縦横比を維持して最大辺を制限し、メッシュ補間と GPU 転送量を抑える。 */
private fun downscaleBitmapIfNeeded(source: android.graphics.Bitmap, maxEdge: Int): android.graphics.Bitmap {
    val longest = maxOf(source.width, source.height)
    if (longest <= maxEdge) return source
    val scale = maxEdge.toFloat() / longest.toFloat()
    val targetW = (source.width * scale).toInt().coerceAtLeast(1)
    val targetH = (source.height * scale).toInt().coerceAtLeast(1)
    return android.graphics.Bitmap.createScaledBitmap(source, targetW, targetH, true)
}

/** 出現と消滅を滑らかに補間し、短命の粒は指定の高さで完全に消す。 */
internal fun rulerDustOpacity(progress: Float, shortLived: Boolean): Float {
    fun smooth(value: Float): Float {
        val bounded = value.coerceIn(0f, 1f)
        return bounded * bounded * (3f - 2f * bounded)
    }
    val end = if (shortLived) 2f / 3f else 1f
    val fadeStart = if (shortLived) .54f else .86f
    return smooth(progress / .07f) * (1f - smooth((progress - fadeStart) / (end - fadeStart)))
}
