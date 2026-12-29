package jp.essential.app.feature.weather

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * リファレンスに調和するリッチな立体感付き天気アイコン（太陽・月・雲・雨・雪・雷・霧）。
 * パス差分は `drawWithCache` でサイズ確定時に 1 回だけ生成し、描画負荷ゼロで表示する。
 */
@Composable
internal fun WeatherConditionIcon(
    condition: WeatherCondition,
    isDay: Boolean,
    dark: Boolean = true,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    val sunBrush = Brush.radialGradient(listOf(Color(0xFFFFF09A), Color(0xFFFFB72B)))
    val sunRayColor = if (dark) Color(0xFFFFCA45) else Color(0xFFE89400)
    val moonBrush = Brush.linearGradient(listOf(Color(0xFFFFE57F), Color(0xFFFFB628)))
    val cloudTop = if (dark) Color(0xFFFFFFFF) else Color(0xFFEAF0F7)
    val cloudBottom = if (dark) Color(0xFFC6D2E3) else Color(0xFF9EB0C4)
    val rainColor = Color(0xFF69C3FF)
    val snowColor = Color(0xFFEAF7FF)
    val boltColor = Color(0xFFFFD84D)

    Spacer(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val u = this.size.minDimension
                val stroke = (u * 0.09f).coerceAtLeast(2.0f)
                val moonSpec = if (!isDay && (condition == WeatherCondition.Clear || condition == WeatherCondition.PartlyCloudy)) {
                    val center = if (condition == WeatherCondition.Clear) Offset(u * 0.50f, u * 0.50f) else Offset(u * 0.65f, u * 0.34f)
                    val radius = if (condition == WeatherCondition.Clear) u * 0.32f else u * 0.20f
                    buildCrescentPath(center, radius) to (center to radius)
                } else null

                onDrawBehind {
                    when (condition) {
                        WeatherCondition.Clear -> {
                            if (isDay) drawRichSun(Offset(u * 0.50f, u * 0.50f), u * 0.22f, u * 0.13f, sunBrush, sunRayColor, stroke)
                            else moonSpec?.let { (path, _) -> drawPath(path, brush = moonBrush) }
                        }
                        WeatherCondition.PartlyCloudy -> {
                            if (isDay) drawRichSun(Offset(u * 0.64f, u * 0.36f), u * 0.15f, u * 0.085f, sunBrush, sunRayColor, stroke * 0.85f)
                            else moonSpec?.let { (path, _) -> drawPath(path, brush = moonBrush) }
                            drawRichCloud(Offset(u * 0.44f, u * 0.64f), u * 0.68f, cloudTop, cloudBottom)
                        }
                        WeatherCondition.Cloudy -> {
                            drawRichCloud(Offset(u * 0.50f, u * 0.56f), u * 0.78f, cloudTop, cloudBottom)
                        }
                        WeatherCondition.Fog -> {
                            drawRichCloud(Offset(u * 0.50f, u * 0.46f), u * 0.70f, cloudTop, cloudBottom)
                            listOf(0.70f, 0.84f).forEachIndexed { idx, y ->
                                val sx = if (idx == 0) 0.18f else 0.28f
                                val ex = if (idx == 0) 0.82f else 0.72f
                                drawLine(
                                    color = cloudBottom.copy(alpha = 0.85f),
                                    start = Offset(u * sx, u * y),
                                    end = Offset(u * ex, u * y),
                                    strokeWidth = stroke * 0.9f,
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                        WeatherCondition.Drizzle -> {
                            drawRichCloud(Offset(u * 0.50f, u * 0.45f), u * 0.72f, cloudTop, cloudBottom)
                            listOf(0.35f, 0.50f, 0.65f).forEachIndexed { idx, x ->
                                val y = if (idx == 1) 0.71f else 0.76f
                                drawCircle(rainColor, radius = u * 0.052f, center = Offset(u * x, u * y))
                            }
                        }
                        WeatherCondition.Rain, WeatherCondition.Showers -> {
                            drawRichCloud(Offset(u * 0.50f, u * 0.43f), u * 0.74f, cloudTop, cloudBottom)
                            listOf(0.33f, 0.50f, 0.67f).forEachIndexed { idx, x ->
                                val y = if (idx == 1) 0.68f else 0.64f
                                drawLine(
                                    color = rainColor,
                                    start = Offset(u * x, u * y),
                                    end = Offset(u * (x - 0.06f), u * (y + 0.20f)),
                                    strokeWidth = stroke * 0.98f,
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                        WeatherCondition.Snow -> {
                            drawRichCloud(Offset(u * 0.50f, u * 0.43f), u * 0.74f, cloudTop, cloudBottom)
                            listOf(0.33f to 0.72f, 0.50f to 0.80f, 0.67f to 0.72f).forEach { (x, y) ->
                                drawCircle(snowColor, radius = u * 0.062f, center = Offset(u * x, u * y))
                            }
                        }
                        WeatherCondition.Thunderstorm -> {
                            drawRichCloud(Offset(u * 0.50f, u * 0.41f), u * 0.74f, cloudTop, cloudBottom)
                            val bolt = Path().apply {
                                moveTo(u * 0.54f, u * 0.58f)
                                lineTo(u * 0.39f, u * 0.76f)
                                lineTo(u * 0.51f, u * 0.76f)
                                lineTo(u * 0.45f, u * 0.94f)
                                lineTo(u * 0.64f, u * 0.70f)
                                lineTo(u * 0.52f, u * 0.70f)
                                close()
                            }
                            drawPath(bolt, color = boltColor)
                        }
                    }
                }
            },
    )
}

private fun buildCrescentPath(center: Offset, radius: Float): Path {
    val outer = Path().apply {
        addOval(Rect(center.x - radius, center.y - radius, center.x + radius, center.y + radius))
    }
    val cutoutRadius = radius * 0.84f
    val cutoutCenter = Offset(center.x + radius * 0.42f, center.y - radius * 0.28f)
    val inner = Path().apply {
        addOval(
            Rect(
                cutoutCenter.x - cutoutRadius,
                cutoutCenter.y - cutoutRadius,
                cutoutCenter.x + cutoutRadius,
                cutoutCenter.y + cutoutRadius,
            ),
        )
    }
    return Path.combine(PathOperation.Difference, outer, inner)
}

private fun DrawScope.drawRichSun(
    center: Offset,
    radius: Float,
    rayLength: Float,
    fillBrush: Brush,
    rayColor: Color,
    strokeWidth: Float,
) {
    val inner = radius + strokeWidth * 1.1f
    val outer = inner + rayLength
    for (i in 0 until 8) {
        val angle = i * (PI / 4.0)
        val dx = cos(angle).toFloat()
        val dy = sin(angle).toFloat()
        drawLine(
            color = rayColor,
            start = Offset(center.x + dx * inner, center.y + dy * inner),
            end = Offset(center.x + dx * outer, center.y + dy * outer),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
    }
    drawCircle(rayColor.copy(alpha = 0.20f), radius = radius * 1.35f, center = center)
    drawCircle(brush = fillBrush, radius = radius, center = center)
}

private fun DrawScope.drawRichCloud(
    center: Offset,
    width: Float,
    topColor: Color,
    bottomColor: Color,
) {
    val bodyH = width * 0.36f
    val bodyW = width * 0.92f
    val bodyTop = center.y - bodyH * 0.35f
    val bodyLeft = center.x - bodyW * 0.5f
    val cloudBrush = Brush.verticalGradient(
        colors = listOf(topColor, bottomColor),
        startY = center.y - width * 0.36f,
        endY = bodyTop + bodyH,
    )
    drawCircle(brush = cloudBrush, radius = width * 0.24f, center = Offset(center.x - width * 0.05f, bodyTop + bodyH * 0.06f))
    drawCircle(brush = cloudBrush, radius = width * 0.17f, center = Offset(center.x + width * 0.19f, bodyTop + bodyH * 0.24f))
    drawRoundRect(
        brush = cloudBrush,
        topLeft = Offset(bodyLeft, bodyTop),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(bodyH * 0.5f),
    )
    // 柔らかな下部シャドウの代わりに微細なリムを1本添えて立体感を出す。
    drawRoundRect(
        color = Color.White.copy(alpha = 0.22f),
        topLeft = Offset(bodyLeft, bodyTop),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(bodyH * 0.5f),
        style = Stroke(width = 0.8f),
    )
}
