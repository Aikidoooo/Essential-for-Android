package jp.essential.app.feature.schedule

import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.elasticListEdges

import jp.essential.app.ui.LiquidGlassStyle

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jp.essential.app.ui.CalendarGridPlate
import jp.essential.app.ui.CalendarWeekdayHeader
import jp.essential.app.ui.calendarDayTextColor
import jp.essential.app.ui.liquidGlass
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** 画面幅に合わせた七列の専用カレンダーで日付範囲を選ぶ。 */
@Composable
internal fun EssentialCalendar(startDate: String, endDate: String, onDismiss: () -> Unit, onSelected: (String, String) -> Unit) {
    val formatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }
    var start by remember { mutableStateOf(runCatching { LocalDate.parse(startDate, formatter) }.getOrNull()) }
    var end by remember { mutableStateOf(runCatching { LocalDate.parse(endDate, formatter) }.getOrNull()) }
    var month by remember { mutableStateOf(YearMonth.from(start ?: LocalDate.now())) }
    // 別ウィンドウで背面の共有レイヤーを再描画せず、透明な面越しに実際の背面を見せる。
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val view = LocalView.current
        DisposableEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window
            val previousDim = window?.attributes?.dimAmount
            val activity = generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>().firstOrNull()
            // ダイアログの前面は鮮明に保ち、背面の文字だけをぼかして色の透過を残す。
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val radius = LiquidGlassStyle.blurRadius.value * view.resources.displayMetrics.density
                activity?.window?.decorView?.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(radius, radius, android.graphics.Shader.TileMode.CLAMP))
            }
            window?.setDimAmount(0.14f)
            onDispose {
                previousDim?.let { window?.setDimAmount(it) }
                if (android.os.Build.VERSION.SDK_INT >= 31) activity?.window?.decorView?.setRenderEffect(null)
            }
        }
        val glassShape = RoundedCornerShape(32.dp)
        Surface(modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(18.dp)
            .liquidGlass(glassShape)
            .border(1.dp, Brush.linearGradient(LiquidGlassStyle.edge), glassShape),
            shape = glassShape, color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp, shadowElevation = 12.dp) {
            Column(Modifier.elasticListEdges().verticalScroll(rememberScrollState(), overscrollEffect = null).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("カレンダー", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("開始日、終了日の順に選択", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { month = month.minusMonths(1) },
                        modifier = Modifier.clip(CircleShape).liquidGlass(CircleShape),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("前月", fontWeight = FontWeight.Bold) }
                    Text(
                        text = "${month.year}年${month.monthValue}月",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    TextButton(
                        onClick = { month = month.plusMonths(1) },
                        modifier = Modifier.clip(CircleShape).liquidGlass(CircleShape),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("翌月", fontWeight = FontWeight.Bold) }
                }
                CalendarGridPlate {
                    CalendarWeekdayHeader()
                    val offset = month.atDay(1).dayOfWeek.value - 1
                    val today = LocalDate.now()
                    repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            repeat(7) { column ->
                                val day = week * 7 + column - offset + 1
                                if (day !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(46.dp))
                                else {
                                    val date = month.atDay(day)
                                    val selected = date == start || date == end
                                    val inRange = start != null && end != null && date >= start && date <= end
                                    val isToday = date == today
                                    val dayColor by animateColorAsState(
                                        when {
                                            selected -> Color(0xFF008CFF)
                                            inRange -> Color(0xFF008CFF).copy(alpha = 0.24f)
                                            isToday -> Color(0xFF008CFF).copy(alpha = 0.12f)
                                            else -> Color.Transparent
                                        },
                                        animationSpec = spring(dampingRatio = .92f, stiffness = 520f), label = "カレンダーの日付選択",
                                    )
                                    val cellShape = RoundedCornerShape(14.dp)
                                    TextButton(onClick = {
                                        if (start == null || end != null || date < start) { start = date; end = null }
                                        else end = date
                                    }, modifier = Modifier.weight(1f).height(46.dp)
                                        .clip(cellShape)
                                        .background(dayColor)
                                        .border(
                                            width = if (selected || isToday) 1.5.dp else 0.dp,
                                            color = when {
                                                selected -> Color.White.copy(alpha = 0.55f)
                                                isToday -> Color(0xFF008CFF)
                                                else -> Color.Transparent
                                            },
                                            shape = cellShape,
                                        ),
                                        colors = ButtonDefaults.textButtonColors(
                                            contentColor = calendarDayTextColor(date.dayOfWeek, selected, isToday, Color.White),
                                        ),
                                        contentPadding = PaddingValues(0.dp)) {
                                        Text(
                                            text = day.toString(),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = if (selected || isToday || inRange) FontWeight.Bold else FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Text(start?.format(formatter)?.let { "$it 〜 ${(end ?: start)?.format(formatter)}" } ?: "日付を選択してください", style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, modifier = Modifier.clip(CircleShape).liquidGlass(CircleShape)) { Text("キャンセル") }
                    Spacer(Modifier.width(8.dp))
                    GlassButton(enabled = start != null, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF008CFF), contentColor = Color.White),
                        onClick = { onSelected(start!!.format(formatter), (end ?: start!!).format(formatter)) }) { Text("決定") }
                }
            }
        }
    }

}
