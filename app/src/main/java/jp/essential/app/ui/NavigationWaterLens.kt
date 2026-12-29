package jp.essential.app.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

// カプセルの縁で背面の画素を曲げ、動いている間だけ水滴の屈折を強める。
private const val WATER_LENS_SHADER = """
uniform shader contents;
uniform float2 center;
uniform float2 extent;
uniform float motion;
uniform float grip;
half4 main(float2 p) {
    float2 q = p - center;
    float r = extent.y;
    float2 axis = float2(clamp(q.x, -extent.x + r, extent.x - r), 0.0);
    float2 radial = q - axis;
    float distance = length(radial);
    float2 normal = radial / max(distance, 0.001);
    float edge = smoothstep(0.38 * r, r, distance);
    float bend = edge * edge * r * (0.18 * motion + 0.10 * grip);
    float2 samplePoint = p + normal * bend;
    half4 base = contents.eval(samplePoint);
    half4 red = contents.eval(samplePoint - normal * motion * 1.4);
    half4 blue = contents.eval(samplePoint + normal * motion * 1.4);
    base.r = red.r;
    base.b = blue.b;
    return base;
}
"""

/** 選択タブの水滴レンズの座標・寸法を共通計算する。 */
internal data class WaterLensMetrics(
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
) {
    val left: Float get() = centerX - width / 2f
    val top: Float get() = centerY - height / 2f
}

internal fun computeWaterLensMetrics(
    size: Size,
    margin: Float,
    cellCount: Int,
    position: Float,
    expansion: Float,
    horizontalInset: Float,
    verticalInset: Float,
): WaterLensMetrics {
    val count = cellCount.coerceAtLeast(1)
    val innerWidth = (size.width - margin * 2f).coerceAtLeast(1f)
    val innerHeight = (size.height - margin * 2f).coerceAtLeast(1f)
    val cellWidth = innerWidth / count
    val width = (cellWidth - horizontalInset) * (1f + .2f * expansion)
    val height = (innerHeight - verticalInset) * (1f + .2f * expansion)
    return WaterLensMetrics(
        centerX = margin + cellWidth * (position + .5f),
        centerY = size.height / 2f,
        width = width,
        height = height,
    )
}

/** つかんだ水滴を1.2倍にし、背面だけを内側へ屈折させる。 */
@Composable
internal fun NavigationWaterLens(
    backdrop: GraphicsLayer,
    origin: Offset,
    cellCount: Int,
    position: () -> Float,
    expansion: () -> Float,
    motion: () -> Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val shader = remember {
        if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(WATER_LENS_SHADER) }.getOrNull() else null
    }
    val blurOnlyEffect = remember(density) {
        if (Build.VERSION.SDK_INT >= 31) {
            val radius = with(density) { LiquidGlassStyle.blurRadius.toPx() }
            RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP).asComposeRenderEffect()
        } else null
    }
    // ぼかしと屈折の効果を先に用意し、指の移動や拡大の各フレームで作り直さない。
    val effects = remember(density, shader) {
        List(21) { step ->
            if (Build.VERSION.SDK_INT >= 31) {
                val radius = with(density) { (LiquidGlassStyle.blurRadius.value * (1f - 0.20f * step / 20f)).dp.toPx() }
                val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                if (Build.VERSION.SDK_INT >= 33 && shader != null)
                    RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(shader, "contents"), blur).asComposeRenderEffect()
                else blur.asComposeRenderEffect()
            } else null
        }
    }
    val marginPx = with(density) { 20.dp.roundToPx() }
    val horizontalInsetPx = with(density) { 10.dp.toPx() }
    val verticalInsetPx = with(density) { 12.dp.toPx() }
    val clipPath = remember { Path() }
    Canvas(modifier.layout { measurable, constraints ->
        // 拡大した水滴がバーの上下左右で切れないよう、描画領域だけを整数pxで広げる。
        val expandedConstraints = constraints.copy(
            minWidth = constraints.maxWidth + marginPx * 2,
            maxWidth = constraints.maxWidth + marginPx * 2,
            minHeight = constraints.maxHeight + marginPx * 2,
            maxHeight = constraints.maxHeight + marginPx * 2,
        )
        val placeable = measurable.measure(expandedConstraints)
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-marginPx, -marginPx) }
    }.drawWithContent {
        val margin = marginPx.toFloat()
        val metrics = computeWaterLensMetrics(
            size = size,
            margin = margin,
            cellCount = cellCount,
            position = position(),
            expansion = expansion(),
            horizontalInset = horizontalInsetPx,
            verticalInset = verticalInsetPx,
        )
        clipPath.reset()
        clipPath.addRoundRect(
            RoundRect(
                left = metrics.left,
                top = metrics.top,
                right = metrics.left + metrics.width,
                bottom = metrics.top + metrics.height,
                cornerRadius = CornerRadius(metrics.height / 2f),
            ),
        )
        clipPath(clipPath) { this@drawWithContent.drawContent() }
    }.graphicsLayer {
        val expansion = expansion()
        val motionValue = motion()
        // 静止中は重い AGSL 屈折シェーダーをバイパスし、操作・遷移中だけ光学屈折を動かす。
        val isMoving = expansion > 0.005f || motionValue > 0.005f
        if (!isMoving) {
            renderEffect = blurOnlyEffect
            return@graphicsLayer
        }
        renderEffect = effects[kotlin.math.round(expansion * 20).toInt().coerceIn(0, 20)]
        if (Build.VERSION.SDK_INT >= 33 && shader != null) {
            val metrics = computeWaterLensMetrics(
                size = size,
                margin = marginPx.toFloat(),
                cellCount = cellCount,
                position = position(),
                expansion = expansion,
                horizontalInset = horizontalInsetPx,
                verticalInset = verticalInsetPx,
            )
            shader.setFloatUniform("center", metrics.centerX, metrics.centerY)
            shader.setFloatUniform("extent", metrics.width / 2f, metrics.height / 2f)
            shader.setFloatUniform("motion", motionValue)
            shader.setFloatUniform("grip", expansion)
        }
    }) {
        val margin = marginPx.toFloat()
        translate(origin.x + margin, origin.y + margin) { drawLayer(backdrop) }
    }
}
