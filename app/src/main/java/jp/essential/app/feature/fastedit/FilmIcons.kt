package jp.essential.app.feature.fastedit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.scaledSpringStiffness
import kotlin.math.cos
import kotlin.math.sin

internal enum class FilmIcon {
    Home,
    Expand,
    Previous,
    Play,
    Pause,
    Next,
    Undo,
    Redo,
    Add,
    Audio,
    Adjust,
    File,
    Trim,
    Rotate,
    Mirror,
    Flip,
    Reset,
    Back,
    Preview,
    Download,
    Share,
    More,
    Brush,
    Text,
    Eraser,
    Subject,
    Background,
    Animate,
    Auto,
    Enhance,
    Effect,
    Optics,
    Detail,
    Eyedropper,
    Stamp,
    Heal,
    SpotHeal,
    Lighten,
    Darken,
    Info,
    // Videodesk 用の一目で識別できる専用シンボル群
    Zoom,
    ClipEffect,
    Filter,
    Speed,
    Split,
    Reverse,
    Transition,
    BoundaryTransition,
    Freeze,
    Captions,
    LayerMove,
    CropFrame,
    AutoReframe,
    SaveProject,
}

/** 編集操作に使う線画は均一ストロークのベクターとして描画し、高DPI下でも輪郭を保つ。 */
@Composable
internal fun FilmIconImage(icon: FilmIcon, modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier.size(22.dp)) {
        val unit = size.minDimension / 24f
        fun line(x: Float, y: Float, x2: Float, y2: Float) =
            drawLine(tint, Offset(x * unit, y * unit), Offset(x2 * unit, y2 * unit), 1.8f * unit, StrokeCap.Round)
        fun path(vararg values: Float) {
            // Stroke付きPathがネストした描画層で欠落する端末があるため、連続線分として描く。
            for (i in 0 until values.size - 2 step 2) {
                drawLine(
                    tint,
                    Offset(values[i] * unit, values[i + 1] * unit),
                    Offset(values[i + 2] * unit, values[i + 3] * unit),
                    1.8f * unit,
                    StrokeCap.Round,
                )
            }
        }
        fun rect(x: Float, y: Float, w: Float, h: Float, radius: Float = 2f) = drawRoundRect(
            tint,
            Offset(x * unit, y * unit),
            Size(w * unit, h * unit),
            CornerRadius(radius * unit),
            style = Stroke(1.7f * unit),
        )
        when (icon) {
            FilmIcon.Home -> {
                path(3f, 10f, 12f, 3f, 21f, 10f, 21f, 20f, 15f, 20f, 15f, 14f, 9f, 14f, 9f, 20f, 3f, 20f, 3f, 10f)
            }
            FilmIcon.Expand -> {
                path(15f, 3f, 21f, 3f, 21f, 9f)
                line(21f, 3f, 14f, 10f)
                path(9f, 21f, 3f, 21f, 3f, 15f)
                line(3f, 21f, 10f, 14f)
            }
            FilmIcon.Play -> drawPath(
                Path().apply {
                    moveTo(7f * unit, 4f * unit)
                    lineTo(20f * unit, 12f * unit)
                    lineTo(7f * unit, 20f * unit)
                    close()
                },
                tint,
            )
            FilmIcon.Pause -> {
                line(8f, 4.5f, 8f, 19.5f)
                line(16f, 4.5f, 16f, 19.5f)
            }
            FilmIcon.Previous -> {
                path(16f, 5.5f, 7f, 12f, 16f, 18.5f, 16f, 5.5f)
                line(4.5f, 5.5f, 4.5f, 18.5f)
            }
            FilmIcon.Next -> {
                path(8f, 5.5f, 17f, 12f, 8f, 18.5f, 8f, 5.5f)
                line(19.5f, 5.5f, 19.5f, 18.5f)
            }
            FilmIcon.Undo, FilmIcon.Reset -> {
                path(8f, 4f, 3f, 9f, 8f, 14f)
                path(3f, 9f, 14f, 9f, 19f, 12f, 19f, 17f, 16f, 20f, 9f, 20f)
            }
            FilmIcon.Redo -> {
                path(16f, 4f, 21f, 9f, 16f, 14f)
                path(21f, 9f, 10f, 9f, 5f, 12f, 5f, 17f, 8f, 20f, 15f, 20f)
            }
            FilmIcon.Add -> {
                line(12f, 4.5f, 12f, 19.5f)
                line(4.5f, 12f, 19.5f, 12f)
            }
            FilmIcon.Audio -> {
                path(4f, 9.5f, 8f, 9.5f, 13f, 5.5f, 13f, 18.5f, 8f, 14.5f, 4f, 14.5f, 4f, 9.5f)
                drawArc(
                    tint,
                    -55f,
                    110f,
                    false,
                    Offset(11.5f * unit, 5f * unit),
                    Size(9f * unit, 14f * unit),
                    style = Stroke(1.7f * unit, cap = StrokeCap.Round),
                )
            }
            FilmIcon.Adjust -> {
                for (i in 0..2) {
                    val x = 5.5f + i * 6.5f
                    val knobY = if (i % 2 == 0) 8f else 16f
                    line(x, 3.5f, x, 20.5f)
                    drawCircle(Color(0xFF14171D), 2.7f * unit, Offset(x * unit, knobY * unit))
                    drawCircle(tint, 2.3f * unit, Offset(x * unit, knobY * unit), style = Stroke(1.6f * unit))
                }
            }
            FilmIcon.File -> {
                path(5.5f, 3f, 14f, 3f, 19f, 8f, 19f, 21f, 5.5f, 21f, 5.5f, 3f)
                path(14f, 3f, 14f, 8f, 19f, 8f)
            }
            FilmIcon.Trim -> {
                rect(3f, 5f, 18f, 14f, 2.5f)
                line(7.5f, 5f, 7.5f, 19f)
                line(16.5f, 5f, 16.5f, 19f)
            }
            FilmIcon.Rotate -> {
                path(4.5f, 9f, 4.5f, 3.5f, 10f, 3.5f)
                drawArc(
                    tint,
                    -140f,
                    280f,
                    false,
                    Offset(4.5f * unit, 4.5f * unit),
                    Size(15f * unit, 15f * unit),
                    style = Stroke(1.7f * unit, cap = StrokeCap.Round),
                )
            }
            FilmIcon.Mirror -> {
                path(3f, 5.5f, 9f, 12f, 3f, 18.5f, 3f, 5.5f)
                path(21f, 5.5f, 15f, 12f, 21f, 18.5f, 21f, 5.5f)
                for (y in 3..21 step 4) line(12f, y.toFloat(), 12f, y + 1.2f)
            }
            FilmIcon.Flip -> {
                path(5.5f, 3f, 12f, 9f, 18.5f, 3f, 5.5f, 3f)
                path(5.5f, 21f, 12f, 15f, 18.5f, 21f, 5.5f, 21f)
                for (x in 3..21 step 4) line(x.toFloat(), 12f, x + 1.2f, 12f)
            }
            FilmIcon.Back -> path(15.5f, 4.5f, 8f, 12f, 15.5f, 19.5f)
            FilmIcon.Download -> {
                line(12f, 3.5f, 12f, 15f)
                path(7.5f, 11f, 12f, 15.5f, 16.5f, 11f)
                path(3.5f, 16f, 3.5f, 20.5f, 20.5f, 20.5f, 20.5f, 16f)
            }
            FilmIcon.Share -> {
                line(6.5f, 12f, 18f, 5.5f)
                line(6.5f, 12f, 18f, 18.5f)
                for (point in listOf(Offset(5.5f, 12f), Offset(18.5f, 5f), Offset(18.5f, 19f))) {
                    drawCircle(tint, 2.4f * unit, point * unit)
                }
            }
            FilmIcon.More -> {
                for (x in listOf(5f, 12f, 19f)) drawCircle(tint, 1.7f * unit, Offset(x * unit, 12f * unit))
            }
            FilmIcon.Brush -> path(7f, 17f, 19f, 3f, 22f, 6f, 10f, 20f, 3f, 22f, 4f, 16f, 7f, 17f)
            FilmIcon.Eyedropper -> {
                path(4f, 16f, 15f, 5f, 19f, 9f, 8f, 20f, 3f, 21f, 4f, 16f)
                line(12f, 4f, 20f, 12f)
                path(15f, 5f, 18f, 2f, 22f, 6f, 19f, 9f)
            }
            FilmIcon.Text -> {
                path(4f, 6.5f, 4f, 4f, 20f, 4f, 20f, 6.5f)
                line(12f, 4f, 12f, 20f)
                line(8.5f, 20f, 15.5f, 20f)
            }
            FilmIcon.Eraser -> {
                path(3f, 14f, 14f, 3f, 22f, 11f, 12f, 21f, 9f, 21f, 3f, 14f)
                line(8f, 9f, 16f, 17f)
                line(12f, 21f, 22f, 21f)
            }
            FilmIcon.Subject -> {
                drawCircle(tint, 4f * unit, Offset(12f * unit, 7f * unit), style = Stroke(1.7f * unit))
                path(3f, 22f, 4f, 17f, 8f, 13f, 16f, 13f, 20f, 17f, 21f, 22f)
            }
            FilmIcon.Background -> {
                rect(2.5f, 3.5f, 19f, 17f)
                path(3.5f, 18f, 8.5f, 12f, 12.5f, 16f, 17f, 9.5f, 21f, 15f)
            }
            FilmIcon.Animate -> {
                rect(2.5f, 4.5f, 19f, 15f)
                path(10f, 8.5f, 15.5f, 12f, 10f, 15.5f, 10f, 8.5f)
            }
            FilmIcon.Auto -> {
                path(3f, 21f, 15f, 9f, 18f, 12f, 6f, 24f)
                line(15f, 2f, 15f, 6f)
                line(13f, 4f, 17f, 4f)
                line(21f, 5f, 21f, 9f)
                line(19f, 7f, 23f, 7f)
            }
            FilmIcon.Enhance -> {
                drawCircle(tint, 5f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.7f * unit))
                for (i in 0..7) {
                    val angle = i * Math.PI / 4
                    line(
                        (12 + 8 * cos(angle)).toFloat(),
                        (12 + 8 * sin(angle)).toFloat(),
                        (12 + 11 * cos(angle)).toFloat(),
                        (12 + 11 * sin(angle)).toFloat(),
                    )
                }
            }
            FilmIcon.Effect -> {
                drawCircle(tint, 8.5f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.7f * unit))
                line(6.5f, 17.5f, 17.5f, 6.5f)
            }
            FilmIcon.Optics -> {
                drawCircle(tint, 9f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.7f * unit))
                drawCircle(tint, 4f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.5f * unit))
                drawCircle(tint, 1.2f * unit, Offset(12f * unit, 12f * unit))
            }
            FilmIcon.Detail -> {
                drawCircle(tint, 7f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.7f * unit))
                drawCircle(tint, 2f * unit, Offset(12f * unit, 12f * unit))
                line(12f, 2f, 12f, 5f)
                line(12f, 19f, 12f, 22f)
                line(2f, 12f, 5f, 12f)
                line(19f, 12f, 22f, 12f)
            }
            FilmIcon.Stamp -> {
                path(4f, 16f, 8f, 13f, 9f, 9f, 8f, 5f, 10f, 2f, 14f, 2f, 16f, 5f, 15f, 9f, 16f, 13f, 20f, 16f)
                rect(3f, 16f, 18f, 5f)
                line(5f, 23f, 19f, 23f)
            }
            FilmIcon.Heal -> rotate(-45f) {
                rect(2f, 7f, 20f, 10f)
                line(8f, 8f, 8f, 16f)
                line(16f, 8f, 16f, 16f)
                for (x in listOf(5f, 19f)) for (y in listOf(10f, 14f)) drawCircle(tint, .6f * unit, Offset(x * unit, y * unit))
            }
            FilmIcon.SpotHeal -> {
                drawCircle(tint, 8f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.8f * unit))
                line(12f, 7f, 12f, 17f)
                line(7f, 12f, 17f, 12f)
                drawCircle(tint, 1.2f * unit, Offset(19f * unit, 5f * unit))
            }
            FilmIcon.Lighten -> {
                drawCircle(tint, 6f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.7f * unit))
                for (index in 0..7) {
                    val angle = index * Math.PI / 4
                    line(
                        (12 + 8 * cos(angle)).toFloat(),
                        (12 + 8 * sin(angle)).toFloat(),
                        (12 + 11 * cos(angle)).toFloat(),
                        (12 + 11 * sin(angle)).toFloat(),
                    )
                }
            }
            FilmIcon.Darken -> {
                drawArc(tint, -60f, 300f, false, Offset(4f * unit, 3f * unit), Size(17f * unit, 18f * unit), style = Stroke(1.8f * unit))
                path(15f, 4f, 11f, 7f, 10f, 12f, 11f, 17f, 15f, 20f)
            }
            FilmIcon.Info -> {
                drawCircle(tint, 9f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.7f * unit))
                drawCircle(tint, 1f * unit, Offset(12f * unit, 7f * unit))
                line(12f, 10f, 12f, 17f)
            }
            FilmIcon.Preview -> {
                path(2.5f, 12f, 7f, 6.5f, 12f, 4.5f, 17f, 6.5f, 21.5f, 12f, 17f, 17.5f, 12f, 19.5f, 7f, 17.5f, 2.5f, 12f)
                drawCircle(tint, 3f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.6f * unit))
            }
            // タイムライン拡大率
            FilmIcon.Zoom -> {
                drawCircle(tint, 6.5f * unit, Offset(10.5f * unit, 10.5f * unit), style = Stroke(1.7f * unit))
                line(15.5f, 15.5f, 20.5f, 20.5f)
                line(8f, 10.5f, 13f, 10.5f)
                line(10.5f, 8f, 10.5f, 13f)
            }
            // クリップ効果（幾何学プリズム）
            FilmIcon.ClipEffect -> {
                path(12f, 3f, 20f, 12f, 12f, 21f, 4f, 12f, 12f, 3f)
                drawCircle(tint, 2.2f * unit, Offset(12f * unit, 12f * unit), style = Stroke(1.5f * unit))
            }
            // カラーフィルター（重なる3円）
            FilmIcon.Filter -> {
                drawCircle(tint, 5f * unit, Offset(12f * unit, 8.2f * unit), style = Stroke(1.6f * unit))
                drawCircle(tint, 5f * unit, Offset(8.5f * unit, 14.5f * unit), style = Stroke(1.6f * unit))
                drawCircle(tint, 5f * unit, Offset(15.5f * unit, 14.5f * unit), style = Stroke(1.6f * unit))
            }
            // 速度（メーターゲージと針）
            FilmIcon.Speed -> {
                drawArc(
                    tint,
                    -200f,
                    220f,
                    false,
                    Offset(3.5f * unit, 4.5f * unit),
                    Size(17f * unit, 17f * unit),
                    style = Stroke(1.8f * unit, cap = StrokeCap.Round),
                )
                line(12f, 14f, 16.5f, 8.5f)
                drawCircle(tint, 1.8f * unit, Offset(12f * unit, 14.5f * unit))
            }
            // 分割（左右クリップの間を縦線でカット）
            FilmIcon.Split -> {
                line(12f, 3f, 12f, 21f)
                path(8.5f, 6.5f, 4f, 6.5f, 4f, 17.5f, 8.5f, 17.5f)
                path(15.5f, 6.5f, 20f, 6.5f, 20f, 17.5f, 15.5f, 17.5f)
            }
            // 逆再生（反時計回りの巻戻し矢印＋再生軸）
            FilmIcon.Reverse -> {
                drawArc(
                    tint,
                    -30f,
                    -250f,
                    false,
                    Offset(4.5f * unit, 4.5f * unit),
                    Size(15f * unit, 15f * unit),
                    style = Stroke(1.7f * unit, cap = StrokeCap.Round),
                )
                path(16.5f, 4f, 19.5f, 8f, 15f, 8.5f)
                path(13f, 9f, 9f, 12f, 13f, 15f, 13f, 9f)
            }
            // トランジション（隣接2クリップの交差接続）
            FilmIcon.Transition -> {
                path(3f, 6f, 9.5f, 6f, 9.5f, 18f, 3f, 18f, 3f, 6f)
                path(14.5f, 6f, 21f, 6f, 21f, 18f, 14.5f, 18f, 14.5f, 6f)
                line(9.5f, 9.5f, 14.5f, 14.5f)
                line(9.5f, 14.5f, 14.5f, 9.5f)
            }
            // イントロ・アウトロ境界トランジション
            FilmIcon.BoundaryTransition -> {
                rect(5.5f, 5.5f, 13f, 13f, 2.5f)
                path(2.5f, 9f, 2.5f, 15f)
                path(21.5f, 9f, 21.5f, 15f)
                line(8.5f, 12f, 15.5f, 12f)
            }
            // フリーズフレーム
            FilmIcon.Freeze -> {
                rect(4f, 4f, 16f, 16f, 3f)
                line(10f, 8.5f, 10f, 15.5f)
                line(14f, 8.5f, 14f, 15.5f)
            }
            // 字幕（CCフレーム＋2行バー）
            FilmIcon.Captions -> {
                rect(3f, 5f, 18f, 14f, 3f)
                line(7f, 10.5f, 13f, 10.5f)
                line(15.5f, 10.5f, 17.5f, 10.5f)
                line(7f, 14.5f, 10.5f, 14.5f)
                line(13f, 14.5f, 17.5f, 14.5f)
            }
            // メイン／オーバーレイ移動
            FilmIcon.LayerMove -> {
                rect(4f, 4f, 16f, 6.5f, 2f)
                rect(4f, 13.5f, 16f, 6.5f, 2f)
            }
            // クロップ
            FilmIcon.CropFrame -> {
                path(6.5f, 3.5f, 6.5f, 17.5f, 20.5f, 17.5f)
                path(3.5f, 6.5f, 17.5f, 6.5f, 17.5f, 20.5f)
            }
            // 自動リフレーム
            FilmIcon.AutoReframe -> {
                rect(3.5f, 4.5f, 17f, 15f, 2.5f)
                rect(8.5f, 6.5f, 7f, 11f, 1.5f)
            }
            // プロジェクトを保存
            FilmIcon.SaveProject -> {
                path(4f, 4f, 17f, 4f, 20f, 7f, 20f, 20f, 4f, 20f, 4f, 4f)
                rect(8f, 4f, 7f, 5.5f, 1f)
                rect(7.5f, 13.5f, 9f, 6.5f, 1f)
            }
        }
    }
}

/** 編集ドック上の統一ツールボタン。アクティブ状態・押下スプリング・ガラスハイライトを備える。 */
@Composable
internal fun FilmTool(
    icon: FilmIcon,
    label: String,
    enabled: Boolean = true,
    showLabel: Boolean = true,
    width: Dp = if (showLabel) 72.dp else 44.dp,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val motionScale = LocalSystemMotionScale.current
    val tintColor by animateColorAsState(
        targetValue = when {
            active -> EditorAccent
            else -> Color.White
        },
        animationSpec = if (motionScale <= 0f) snap() else spring(
            dampingRatio = 0.9f,
            stiffness = scaledSpringStiffness(520f, motionScale),
        ),
        label = "ツール色遷移",
    )
    val pillBg by animateColorAsState(
        targetValue = when {
            active && pressed -> EditorAccent.copy(alpha = 0.26f)
            active -> EditorAccent.copy(alpha = 0.16f)
            pressed -> Color.White.copy(alpha = 0.11f)
            else -> Color.Transparent
        },
        animationSpec = if (motionScale <= 0f) snap() else spring(
            dampingRatio = 0.92f,
            stiffness = scaledSpringStiffness(560f, motionScale),
        ),
        label = "ツール押下背景",
    )
    val shape = RoundedCornerShape(if (showLabel) 14.dp else 12.dp)
    Box(
        modifier
            .widthIn(min = width)
            .heightIn(min = if (showLabel) 58.dp else 42.dp)
            .editorPressMotion(interaction, enabled)
            .clip(shape)
            .background(pillBg)
            .then(
                if (active) Modifier.border(0.8.dp, EditorAccent.copy(alpha = 0.45f), shape)
                else Modifier,
            )
            .graphicsLayer { alpha = if (enabled) 1f else .34f }
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label }
            .padding(horizontal = if (showLabel) 6.dp else 4.dp, vertical = if (showLabel) 6.dp else 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (active && showLabel) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 1.dp, end = 2.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(EditorAccent),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        ) {
            FilmIconImage(icon, tint = tintColor)
            if (showLabel) {
                Text(
                    text = label,
                    color = if (active) Color(0xFFE6F0FF) else Color.White.copy(alpha = 0.92f),
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
