package jp.essential.app.feature.fastedit

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * クリップの手動クロップおよび 2D 幾何補正（ズーム・パン・水平傾き）操作群を描画する。
 *
 * Premiere の CropProps2d 互換パラメータを等幅数値バッジ（tnum）付きで直接調整できる。
 */
@Composable
internal fun FilmManualCropControls(crop: FilmManualCrop, onChange: (FilmManualCrop) -> Unit) {
    val width = crop.right - crop.left
    val height = crop.bottom - crop.top
    val isModified = crop != FilmManualCrop()

    fun resize(size: Float, center: Float): Pair<Float, Float> {
        val start = (center - size / 2f).coerceIn(0f, 1f - size)
        return start to (start + size).coerceAtMost(1f)
    }

    fun percent(value: Float): String = "${(value * 100f).roundToInt()}%"
    fun signedPercent(value: Float): String {
        val rounded = (value * 100f).roundToInt()
        return if (rounded > 0) "+${rounded}%" else "${rounded}%"
    }
    fun degrees(value: Float): String {
        val normalized = if (abs(value) < 0.05f) 0f else value
        return if (normalized > 0f) {
            String.format(Locale.ROOT, "+%.1f°", normalized)
        } else {
            String.format(Locale.ROOT, "%.1f°", normalized)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // クロップ枠の基本寸法と位置
        CropNumericSlider(
            label = "幅",
            formatted = percent(width),
            value = width,
            range = .05f..1f,
            tag = "film-crop-width",
        ) { size ->
            val (left, right) = resize(size, (crop.left + crop.right) / 2f)
            onChange(crop.copy(left = left, right = right))
        }
        CropNumericSlider(
            label = "高さ",
            formatted = percent(height),
            value = height,
            range = .05f..1f,
            tag = "film-crop-height",
        ) { size ->
            val (top, bottom) = resize(size, (crop.top + crop.bottom) / 2f)
            onChange(crop.copy(top = top, bottom = bottom))
        }
        if (width < 1f) {
            val room = 1f - width
            CropNumericSlider(
                label = "横位置",
                formatted = percent(crop.left / room),
                value = (crop.left / room).coerceIn(0f, 1f),
                range = 0f..1f,
                tag = "film-crop-x",
            ) {
                val left = room * it
                onChange(crop.copy(left = left, right = (left + width).coerceAtMost(1f)))
            }
        }
        if (height < 1f) {
            val room = 1f - height
            CropNumericSlider(
                label = "縦位置",
                formatted = percent(crop.top / room),
                value = (crop.top / room).coerceIn(0f, 1f),
                range = 0f..1f,
                tag = "film-crop-y",
            ) {
                val top = room * it
                onChange(crop.copy(top = top, bottom = (top + height).coerceAtMost(1f)))
            }
        }

        // 2D ズーム・パン・水平傾き補正（Premiere CropProps2d 対応）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .editorGlass(14)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CropNumericSlider(
                label = "ズーム",
                formatted = String.format(Locale.ROOT, "%.2f×", crop.zoom),
                value = crop.zoom,
                range = 1f..4f,
                tag = "film-crop-zoom",
            ) { zoomValue ->
                onChange(crop.copy(zoom = zoomValue.coerceIn(1f, 4f)))
            }
            CropNumericSlider(
                label = "パン X",
                formatted = signedPercent(crop.panX),
                value = crop.panX,
                range = -1f..1f,
                tag = "film-crop-pan-x",
            ) { panXValue ->
                onChange(crop.copy(panX = panXValue.coerceIn(-1f, 1f)))
            }
            CropNumericSlider(
                label = "パン Y",
                formatted = signedPercent(crop.panY),
                value = crop.panY,
                range = -1f..1f,
                tag = "film-crop-pan-y",
            ) { panYValue ->
                onChange(crop.copy(panY = panYValue.coerceIn(-1f, 1f)))
            }
            CropNumericSlider(
                label = "水平傾き",
                formatted = degrees(crop.straightenDeg),
                value = crop.straightenDeg,
                range = -45f..45f,
                tag = "film-crop-straighten",
            ) { angle ->
                onChange(crop.copy(straightenDeg = angle.coerceIn(-45f, 45f)))
            }
        }

        val resetInteraction = remember { MutableInteractionSource() }
        OutlinedButton(
            onClick = { onChange(FilmManualCrop()) },
            enabled = isModified,
            interactionSource = resetInteraction,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .editorPressMotion(resetInteraction, enabled = isModified, label = "クロップリセット押下")
                .testTag("film-crop-reset"),
        ) {
            Text("リセット", fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** 等幅数値バッジ（tnum）を備えたコンパクトなクロップ用スライダー行。 */
@Composable
private fun CropNumericSlider(
    label: String,
    formatted: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, fontSize = 13.sp, color = Color.White.copy(alpha = 0.92f))
            Surface(
                color = EditorSurfaceElevated,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    text = formatted,
                    color = Color(0xFFD1DFFF),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag)
                .semantics { contentDescription = label },
        )
    }
}
