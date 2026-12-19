package jp.essential.app.feature.downloader

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.remember
import jp.essential.app.ui.rememberDecorativePhase
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.ui.liquidGlass
import jp.essential.app.ui.theme.LocalEssentialDark
import kotlin.math.roundToInt

/** 統一された減速カーブ（Unslop原則の単一イージング）。 */
private val DownloaderEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** 処理メッセージから現在のフェーズ段階（0: 準備, 1: 取得, 2: 変換・保存）を推定する。 */
private fun resolveDownloadStageIndex(state: DownloadState): Int {
    return when (state) {
        is DownloadState.Preparing -> 0
        is DownloadState.Running -> {
            val msg = state.message
            when {
                msg.contains("保存") || msg.contains("書き出") || msg.contains("完了") ||
                    msg.contains("結合") || msg.contains("変換") || msg.contains("エンコード") ||
                    msg.contains("音声") && msg.contains("映像") -> 2
                else -> 1
            }
        }
        is DownloadState.Completed -> 3
        is DownloadState.Failed, DownloadState.Idle -> 0
    }
}

/** 現在の進捗状態に対応する短いステージ見出しを返す。 */
private fun resolveStageTitle(state: DownloadState): String {
    return when (state) {
        is DownloadState.Preparing -> "準備中"
        is DownloadState.Running -> {
            when (resolveDownloadStageIndex(state)) {
                2 -> "変換・保存中"
                else -> "ダウンロード中"
            }
        }
        is DownloadState.Completed -> "保存完了"
        is DownloadState.Failed -> "完了できませんでした"
        DownloadState.Idle -> ""
    }
}

/**
 * ダウンローダー専用の高視認性リニアプログレスバー。
 * 固定の紫・泡装飾を廃止し、Liquid Glass の静かなトラックとテーマアクセントで進捗を一目で把握させる。
 */
@Composable
internal fun DownloaderProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalEssentialDark.current
    val accent = MaterialTheme.colorScheme.primary
    val trackColor = if (isDark) {
        Color.White.copy(alpha = 0.10f)
    } else {
        Color.Black.copy(alpha = 0.08f)
    }
    val highlightColor = Color.White.copy(alpha = if (isDark) 0.30f else 0.45f)

    // 確定進捗は物理スプリングで途切れず滑らかに追従させる（描画ラムダ内だけで読み、再コンポーズを避ける）。
    val animatedFraction = animateFloatAsState(
        targetValue = (progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f),
        label = "ダウンローダー進捗補間",
    )

    // 不定進捗のときだけアニメーションを駆動し、確定進捗中やモーション軽減時は停止させる。
    val sweep = rememberDecorativePhase(
        durationMillis = 1280,
        initialValue = -0.35f,
        targetValue = 1.0f,
        repeatMode = RepeatMode.Restart,
        enabled = progress == null,
    )
    val sheenBrush = remember(highlightColor) {
        Brush.verticalGradient(colors = listOf(highlightColor, Color.Transparent))
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(CircleShape),
    ) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(
            color = trackColor,
            size = size,
            cornerRadius = radius,
        )

        if (progress != null) {
            val fraction = animatedFraction.value
            val fillWidth = (size.width * fraction).coerceAtLeast(
                if (fraction > 0.001f) size.height else 0f,
            )
            if (fillWidth > 0f) {
                val fillSize = Size(fillWidth.coerceAtMost(size.width), size.height)
                drawRoundRect(
                    color = accent,
                    size = fillSize,
                    cornerRadius = radius,
                )
                // 上端の極細いガラスハイライトで立体感を控えめに添える。
                val sheenHeight = (size.height * 0.28f).coerceAtLeast(1.5f)
                drawRoundRect(
                    brush = sheenBrush,
                    topLeft = Offset(0f, 0.5f),
                    size = Size(fillSize.width, sheenHeight),
                    cornerRadius = radius,
                )
            }
        } else {
            val sweepValue = sweep.value
            val segWidth = size.width * 0.36f
            val left = (size.width * sweepValue).coerceIn(0f, size.width)
            val right = (size.width * sweepValue + segWidth).coerceIn(0f, size.width)
            val drawnWidth = right - left
            if (drawnWidth > 1f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.25f),
                            accent,
                            accent.copy(alpha = 0.25f),
                        ),
                        startX = left,
                        endX = right,
                    ),
                    topLeft = Offset(left, 0f),
                    size = Size(drawnWidth, size.height),
                    cornerRadius = radius,
                )
            }
        }
    }
}

/**
 * 保存クリック後のダウンロード進捗・完了・失敗を明快に表示するステータスカード。
 */
@Composable
internal fun DownloaderProgressCard(
    state: DownloadState,
    url: String? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalEssentialDark.current
    val accent = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onMuted = MaterialTheme.colorScheme.onSurfaceVariant
    val successColor = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
    val errorColor = MaterialTheme.colorScheme.error
    val stageIndex = resolveDownloadStageIndex(state)
    val progressRatio = (state as? DownloadState.Running)?.progress?.div(100f)?.coerceIn(0f, 1f)
    val percentText = progressRatio?.let { "${(it * 100f).roundToInt()}%" }

    val borderColor = when (state) {
        is DownloadState.Completed -> successColor.copy(alpha = 0.35f)
        is DownloadState.Failed -> errorColor.copy(alpha = 0.38f)
        else -> onSurface.copy(alpha = if (isDark) 0.12f else 0.08f)
    }

    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(shape)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 対象URLがある場合は1行で静かに表示する。
        if (!url.isNullOrBlank()) {
            Text(
                text = url,
                style = MaterialTheme.typography.labelMedium,
                color = onMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        when (state) {
            DownloadState.Idle -> Unit

            is DownloadState.Preparing,
            is DownloadState.Running,
            -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                        Text(
                            text = resolveStageTitle(state),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = onSurface,
                        )
                    }
                    Text(
                        text = percentText ?: "処理中",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFeatureSettings = "tnum",
                            fontSize = if (percentText != null) 20.sp else 13.sp,
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = if (percentText != null) accent else onMuted,
                    )
                }

                DownloaderProgressBar(progress = progressRatio)

                val detailMessage = when (state) {
                    is DownloadState.Preparing -> state.message
                    is DownloadState.Running -> state.message
                    else -> ""
                }
                if (detailMessage.isNotBlank()) {
                    Text(
                        text = detailMessage,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = onMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // 3段階のミニステップ表示（準備 / 取得 / 保存）
                DownloaderStageDots(currentStage = stageIndex, accent = accent)
            }

            is DownloadState.Completed -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    DownloaderCheckMark(
                        color = successColor,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "保存完了",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = successColor,
                    )
                }
                // 完了状態をフル進捗バーで視覚的に確定させる。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(successColor.copy(alpha = 0.85f)),
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    state.savedNames.forEach { savedName ->
                        Text(
                            text = savedName,
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurface.copy(alpha = 0.88f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            is DownloadState.Failed -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(errorColor),
                    )
                    Text(
                        text = "完了できませんでした",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = errorColor,
                    )
                }
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = onMuted,
                )
            }
        }
    }
}

/** 3段階の処理ステップ（準備・取得・保存）を静かに示すミニインジケータ。 */
@Composable
private fun DownloaderStageDots(
    currentStage: Int,
    accent: Color,
) {
    val labels = listOf("準備", "取得", "変換・保存")
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onMuted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val reached = index <= currentStage
            val active = index == currentStage
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(if (active) 7.dp else 5.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                active -> accent
                                reached -> accent.copy(alpha = 0.55f)
                                else -> onSurface.copy(alpha = 0.20f)
                            },
                        ),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) onSurface else onMuted.copy(alpha = if (reached) 0.85f else 0.55f),
                )
            }
            if (index < labels.lastIndex) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .height(1.dp)
                        .background(
                            if (index < currentStage) accent.copy(alpha = 0.45f)
                            else onSurface.copy(alpha = 0.12f),
                        ),
                )
            }
        }
    }
}

/** 完了時に表示するシャープな線画チェックアイコン。 */
@Composable
private fun DownloaderCheckMark(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(
            color = color.copy(alpha = 0.18f),
            radius = w * 0.48f,
        )
        val path = Path().apply {
            moveTo(w * 0.28f, h * 0.52f)
            lineTo(w * 0.44f, h * 0.67f)
            lineTo(w * 0.72f, h * 0.35f)
        }
        drawPath(path = path, color = color, style = stroke)
    }
}
