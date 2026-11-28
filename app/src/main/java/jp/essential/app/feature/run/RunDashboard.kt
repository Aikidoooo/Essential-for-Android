package jp.essential.app.feature.run

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.R
import jp.essential.app.ui.ProgressiveWidget
import jp.essential.app.ui.liquidGlass
import java.util.Locale

internal val RunOrange = Color(0xFFF87950)
internal val RunMint = Color(0xFF91D8B5)

@Composable
internal fun RunDashboard(record: RunRecord) {
    val progress by animateFloatAsState((record.steps / 10000f).coerceIn(0f, 1f),
        spring(dampingRatio = 1f, stiffness = 380f), label = "歩数リング")
    ProgressiveWidget(0) {
        BoxWithConstraints(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(30.dp))
            .background(Color(0xE50C1016), RoundedCornerShape(30.dp)).padding(14.dp)) {
            val diameter = (maxWidth * .44f).coerceAtMost(210.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.size(diameter).semantics { contentDescription = "${record.steps} steps、目標10000歩" },
                    contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize().padding(7.dp)) {
                        val stroke = size.minDimension * .095f
                        val inset = stroke / 2
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        drawArc(RunOrange.copy(alpha = .17f), -90f, 360f, false, Offset(inset, inset), arcSize,
                            style = Stroke(stroke, cap = StrokeCap.Round))
                        if (progress > 0) drawArc(RunOrange, -90f, 360f * progress, false,
                            Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(record.steps.toString(), color = Color.White,
                            fontSize = if (record.steps < 100000) 34.sp else 26.sp,
                            fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold)
                        Text("steps", color = Color(0xFF9BA0A9), fontSize = 13.sp,
                            fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    RunMetric(R.drawable.ic_run_calories, Color(0xFFFFC95B),
                        String.format(Locale.getDefault(), "%.0f", record.calories), "kcal", diameter / 3 - 6.dp)
                    RunMetric(R.drawable.ic_mannaka_clock, Color(0xFF68D99F),
                        (record.activeMillis / 60000).toString(), "mins", diameter / 3 - 6.dp)
                    RunMetric(R.drawable.ic_mannaka_place, Color(0xFF70ADFF),
                        String.format(Locale.getDefault(), "%.0f", record.distanceMeters), "m", diameter / 3 - 6.dp)
                }
            }
        }
    }
}

@Composable
private fun RunMetric(icon: Int, tint: Color, value: String, unit: String, height: androidx.compose.ui.unit.Dp) {
    Row(Modifier.fillMaxWidth().heightIn(min = height).background(Color(0xFF1B2028), RoundedCornerShape(16.dp))
        .padding(horizontal = 10.dp, vertical = 8.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        Text(value, modifier = Modifier.weight(1f), color = Color.White, fontSize = 21.sp,
            fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold)
        Text(unit, color = Color(0xFF9BA0A9), fontSize = 12.sp, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic)
    }
}
