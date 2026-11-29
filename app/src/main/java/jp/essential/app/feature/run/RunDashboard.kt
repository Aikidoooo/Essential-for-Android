package jp.essential.app.feature.run

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.R
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.ProgressiveWidget
import jp.essential.app.ui.readableGlassCard
import jp.essential.app.ui.scaledSpringStiffness
import jp.essential.app.ui.theme.LocalEssentialDark
import java.util.Locale
import kotlin.math.roundToInt

internal val RunOrange = Color(0xFFF87950)
internal val RunMint = Color(0xFF91D8B5)

private val RunAmber = Color(0xFFFFC456)
private val RunGreen = Color(0xFF5CE09B)
private val RunSky = Color(0xFF69B3FF)
private const val DAILY_STEP_GOAL = 8_000f

@Composable
internal fun RunDashboard(record: RunRecord) {
    val dark = LocalEssentialDark.current
    val motionScale = LocalSystemMotionScale.current
    val goalFraction = (record.steps / DAILY_STEP_GOAL).coerceIn(0f, 1f)
    val progress by animateFloatAsState(
        targetValue = goalFraction,
        animationSpec = spring(
            dampingRatio = 0.88f,
            stiffness = scaledSpringStiffness(300f, motionScale),
        ),
        label = "歩数リング",
    )
    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }
    val primaryInk = if (dark) Color.White else Color(0xFF101824)
    val mutedInk = if (dark) Color.White.copy(alpha = 0.62f) else Color(0xFF101824).copy(alpha = 0.58f)
    val containerOverlay = if (dark) Color(0xA60E1420) else Color(0xB8F5F8FD)
    val podSurface = if (dark) Color.White.copy(alpha = 0.075f) else Color.White.copy(alpha = 0.62f)
    val podStroke = if (dark) Color.White.copy(alpha = 0.14f) else Color(0xFF101824).copy(alpha = 0.08f)

    ProgressiveWidget(0) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .readableGlassCard(28.dp)
                .background(containerOverlay, RoundedCornerShape(28.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 上段：歩数を主役にしたヒーロー表示と進捗リング
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "${record.steps} steps、目標8000歩"
                        },
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = record.steps.toString(),
                            style = tnumStyle,
                            color = primaryInk,
                            fontSize = if (record.steps < 100_000) 42.sp else 32.sp,
                            lineHeight = if (record.steps < 100_000) 46.sp else 36.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-1.1).sp,
                            maxLines = 1,
                        )
                        Text(
                            text = "steps",
                            color = mutedInk,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    // 目標達成度を示すスリムな進捗バー
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.86f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(RunOrange.copy(alpha = if (dark) 0.18f else 0.16f)),
                    ) {
                        if (progress > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(progress.coerceAtLeast(0.03f))
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(RunOrange, if (goalFraction >= 1f) RunMint else RunAmber),
                                        ),
                                    ),
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier.size(64.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                        val stroke = size.minDimension * 0.14f
                        val inset = stroke / 2f
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        drawArc(
                            color = RunOrange.copy(alpha = if (dark) 0.18f else 0.16f),
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(stroke, cap = StrokeCap.Round),
                        )
                        if (progress > 0f) {
                            drawArc(
                                brush = Brush.sweepGradient(listOf(RunOrange, RunAmber, RunMint, RunOrange)),
                                startAngle = -90f,
                                sweepAngle = 360f * progress,
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = arcSize,
                                style = Stroke(stroke, cap = StrokeCap.Round),
                            )
                        }
                    }
                    Text(
                        text = "${(goalFraction * 100f).roundToInt()}%",
                        style = tnumStyle,
                        color = if (goalFraction >= 1f) RunMint else primaryInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // 下段：時間・消費カロリー・距離を3列の均等 Bento ポッドに整列
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RunMetricPod(
                    icon = R.drawable.ic_mannaka_clock,
                    tint = RunGreen,
                    value = (record.activeMillis / 60000).toString(),
                    unit = "mins",
                    surfaceColor = podSurface,
                    borderColor = podStroke,
                    primaryInk = primaryInk,
                    mutedInk = mutedInk,
                    tnumStyle = tnumStyle,
                    modifier = Modifier.weight(1f),
                )
                RunMetricPod(
                    icon = R.drawable.ic_run_calories,
                    tint = RunAmber,
                    value = String.format(Locale.getDefault(), "%.0f", record.calories),
                    unit = "kcal",
                    surfaceColor = podSurface,
                    borderColor = podStroke,
                    primaryInk = primaryInk,
                    mutedInk = mutedInk,
                    tnumStyle = tnumStyle,
                    modifier = Modifier.weight(1f),
                )
                RunMetricPod(
                    icon = R.drawable.ic_mannaka_place,
                    tint = RunSky,
                    value = String.format(Locale.getDefault(), "%.0f", record.distanceMeters),
                    unit = "m",
                    surfaceColor = podSurface,
                    borderColor = podStroke,
                    primaryInk = primaryInk,
                    mutedInk = mutedInk,
                    tnumStyle = tnumStyle,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 時間・カロリー・距離をコンパクトかつ高視認性に表示する Bento メトリックセル。 */
@Composable
private fun RunMetricPod(
    icon: Int,
    tint: Color,
    value: String,
    unit: String,
    surfaceColor: Color,
    borderColor: Color,
    primaryInk: Color,
    mutedInk: Color,
    tnumStyle: TextStyle,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(surfaceColor, shape)
            .border(0.8.dp, borderColor, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = unit,
                color = mutedInk,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = value,
            style = tnumStyle,
            color = primaryInk,
            fontSize = 22.sp,
            lineHeight = 25.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
