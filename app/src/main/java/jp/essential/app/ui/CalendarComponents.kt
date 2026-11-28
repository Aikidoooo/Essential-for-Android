package jp.essential.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.theme.LocalEssentialDark
import java.time.DayOfWeek

/**
 * ガラス背景の絵柄越しでも日付や曜日がくっきり読めるよう、カレンダー盤面専用の保護面を提供する。
 */
@Composable
internal fun CalendarGridPlate(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = LocalEssentialDark.current
    val shape = RoundedCornerShape(20.dp)
    val plateColor = if (dark) Color(0xFF0E121B).copy(alpha = 0.68f) else Color.White.copy(alpha = 0.78f)
    val plateBorder = if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(plateColor)
            .border(1.dp, plateBorder, shape)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

/** 週末色と下部区切り線を備えた、月曜始まりの曜日ヘッダーを描画する。 */
@Composable
internal fun CalendarWeekdayHeader(modifier: Modifier = Modifier) {
    val dark = LocalEssentialDark.current
    val days = listOf("月", "火", "水", "木", "金", "土", "日")
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            days.forEachIndexed { index, label ->
                val color = when (index) {
                    5 -> if (dark) Color(0xFF82BFFF) else Color(0xFF1F6FEB)
                    6 -> if (dark) Color(0xFFFF8E8E) else Color(0xFFD13438)
                    else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f)
                }
                Box(Modifier.weight(1f).height(26.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = color,
                    )
                }
            }
        }
        HorizontalDivider(
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
        )
    }
}

/** 曜日・選択状態・今日に応じて、視認性の高い日付文字色を返す。 */
@Composable
internal fun calendarDayTextColor(
    dayOfWeek: DayOfWeek,
    selected: Boolean,
    isToday: Boolean,
    selectedContentColor: Color = MaterialTheme.colorScheme.onPrimary,
): Color {
    val dark = LocalEssentialDark.current
    return when {
        selected -> selectedContentColor
        isToday -> MaterialTheme.colorScheme.primary
        dayOfWeek == DayOfWeek.SATURDAY -> if (dark) Color(0xFF9ACFFF) else Color(0xFF1F6FEB)
        dayOfWeek == DayOfWeek.SUNDAY -> if (dark) Color(0xFFFFA3A3) else Color(0xFFD13438)
        else -> MaterialTheme.colorScheme.onSurface
    }
}
