package jp.essential.app.update

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.liquidGlass

/** 設定のバージョン直下に、保留中の更新への入口を残す。 */
@Composable
internal fun PendingUpdateButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .98f else 1f, spring(dampingRatio = .86f, stiffness = 650f), label = "保留した更新ボタン")
    Box(Modifier.fillMaxWidth(.8f).heightIn(min = 56.dp).graphicsLayer { scaleX = scale; scaleY = scale }
        .liquidGlass(RoundedCornerShape(20.dp))
        .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
        .testTag("settings-pending-update").padding(horizontal = 20.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
        Text("アップデート", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
    }
}

/** 操作領域を固定したまま、取得率をボタンの塗りとして表示する。 */
@Composable
internal fun AppUpdateDownloadButton(
    busy: Boolean, downloading: Boolean, progress: Float?, downloaded: Boolean, failed: Boolean,
    onClick: () -> Unit, modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .98f else 1f, spring(dampingRatio = .86f, stiffness = 650f), label = "更新操作の押下")
    val fraction = (progress ?: 0f).coerceIn(0f, 1f)
    val displayed by animateFloatAsState(fraction, spring(dampingRatio = 1f, stiffness = 380f), label = "更新ファイルの取得率")
    val label = when {
        downloading && fraction >= 1f -> "ファイルを検証中"
        downloading -> "ダウンロード中 ${(fraction * 100).toInt()}%"
        busy -> "更新を確認中"
        downloaded -> "インストールへ進む"
        failed -> "再試行"
        else -> "アップデートをダウンロード"
    }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    Button(onClick, enabled = !busy, interactionSource = interaction, shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary,
            disabledContainerColor = if (downloading) Color(0xFF565E6F) else colors.surfaceVariant,
            disabledContentColor = if (downloading) Color.White else colors.onSurface),
        contentPadding = PaddingValues(0.dp),
        modifier = modifier.heightIn(min = 60.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .testTag("app-update-action").semantics {
                if (downloading) {
                    progressBarRangeInfo = if (fraction >= 1f) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(fraction, 0f..1f)
                    liveRegion = LiveRegionMode.Polite
                }
            },
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(shape).drawBehind {
            if (downloading) drawRect(Color(0xFF286CEC), size = Size(size.width * displayed, size.height))
        }.padding(horizontal = 16.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
            Text(label, fontWeight = FontWeight.Bold)
        }
    }
}
