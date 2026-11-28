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
    val artwork = ImageBitmap.imageResource(R.drawable.ruler_of_death_pencil_v1)
    val bitmap = remember(artwork) { artwork.asAndroidBitmap() }
    val eyeArtwork = ImageBitmap.imageResource(R.drawable.ruler_eye_pencil_v1)
    val eyeBitmap = remember(eyeArtwork) { eyeArtwork.asAndroidBitmap() }
    val eye = remember { RulerEye() }
    val phase = rememberDecorativePhase(5_000, enabled = motionEnabled)
    val dustPhase = rememberDecorativePhase(30_000, enabled = motionEnabled)
    val blinkPhase = rememberDecorativePhase(8_333, enabled = motionEnabled)
    val gazePhase = rememberDecorativePhase(8_333, enabled = motionEnabled)
    val dustPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(0f, 0f, 1f,
                intArrayOf(0xFFFFE5DB.toInt(), 0xFFFF6359.toInt(), 0xB8FF172E.toInt(), 0x00FF172E),
                floatArrayOf(0f, .12f, .36f, 1f), android.graphics.Shader.TileMode.CLAMP)
        }
    }
    // 配列と描画用Paintはフレームごとに生成しない。位相は描画内だけで読む。
    val columns = 24
    val rows = 36
    val vertices = remember { FloatArray((columns + 1) * (rows + 1) * 2) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG) }
    Canvas(Modifier.fillMaxSize()) {
        val scale = min(size.width * .98f / bitmap.width, size.height * .90f / bitmap.height)
        val width = bitmap.width * scale
        val height = bitmap.height * scale
        val left = (size.width - width) / 2f
        val top = (size.height - height) / 2f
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
            spec = RulerCharacterMotionSpec,
        )
        paint.alpha = if (dark) 220 else 180
        // 背後で存在感を保つため、大きな眼を上部の翼の奥へ配置し浅く揺らす。
        val eyeFloatY = sin(angle - .60f) * height * .0018f
        eye.draw(drawContext.canvas.nativeCanvas, eyeBitmap, size.width * .5f,
            top + height * .138f + eyeFloatY, size.width * 1.18f, blinkPhase.value, gazePhase.value, dark)
        drawContext.canvas.nativeCanvas.drawBitmapMesh(bitmap, columns, rows, vertices, 0, null, 0, paint)
        // 64粒の半数は下端から2/3の高さまでに消す。残りは上端で消す。
        // 単位サイズの発光Shaderを共用し、Blurや粒ごとのオブジェクト生成を避ける。
        val canvas = drawContext.canvas.nativeCanvas
        for (index in 0 until 64) {
            val progress = (dustPhase.value * (1 + index % 2) + index * .618034f) % 1f
            val opacity = rulerDustOpacity(progress, index < 32)
            if (opacity <= 0f) continue
            val seed = (index * .7548777f) % 1f
            val drift = sin(progress * (2 * PI).toFloat() + index) * size.width * .022f
            val x = size.width * (.035f + seed * .93f) + drift
            val y = size.height * (1f - progress)
            val radius = size.width * (.006f + (index % 5) * .0015f)
            dustPaint.alpha = (opacity * if (dark) 220f else 185f).toInt()
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(radius, radius)
            canvas.drawCircle(0f, 0f, 1f, dustPaint)
            canvas.restore()
        }
    }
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
