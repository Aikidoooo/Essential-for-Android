package jp.essential.app.feature.fastedit

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** 切り抜きと向きを同じ下書きへまとめ、固定フッターで一度だけ確定する。 */
@Composable
internal fun PhotoGeometrySheet(
    value: PhotoDocument,
    sourceAspect: Float,
    onChange: (PhotoDocument) -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    onSelectRegion: () -> Unit,
    onAutoStraighten: () -> Unit,
    autoStraightenEnabled: Boolean,
    guiding: Boolean,
    onToggleGuiding: () -> Unit,
    onDeleteGuide: (Int) -> Unit,
    onClearGuides: () -> Unit,
    showGrid: Boolean = true,
    onToggleGrid: () -> Unit = {},
    snapToGuides: Boolean = true,
    onToggleSnap: () -> Unit = {},
    onSelectCanvasPreset: ((PhotoCanvasPreset) -> Unit)? = null,
) {
    val snsPresets = remember { PhotoCanvasPresets.byCategory(PhotoCanvasCategory.Sns) }
    EditorToolSheet(onDismissRequest = onCancel) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EditorPanelTitle("切り抜き")
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = { onChange(value.copy(crop = PhotoRegion())) }) { Text("元の比率") }
                    listOf("1:1" to 1f, "4:3" to 4f / 3, "3:2" to 1.5f, "16:9" to 16f / 9, "9:16" to 9f / 16).forEach { (label, ratio) ->
                        val interaction = remember(label) { MutableInteractionSource() }
                        OutlinedButton(
                            onClick = { onChange(value.copy(crop = photoAspectCrop(value.crop, sourceAspect, ratio, value.rotation))) },
                            interactionSource = interaction,
                            modifier = Modifier.editorPressMotion(interaction).testTag("photo-crop-ratio-$label"),
                        ) { Text(label) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    snsPresets.forEach { preset ->
                        val presetAspect = preset.width.toFloat() / preset.height.toFloat()
                        FilterChip(
                            selected = false,
                            onClick = {
                                onChange(value.copy(crop = photoAspectCrop(value.crop, sourceAspect, presetAspect, value.rotation)))
                                onSelectCanvasPreset?.invoke(preset)
                            },
                            label = { Text("${preset.name} ${preset.width}×${preset.height}", fontSize = 12.sp) },
                            modifier = Modifier.testTag("photo-geometry-canvas-${preset.id}"),
                        )
                    }
                }
                PhotoAdjustmentControl(
                    "角度",
                    java.lang.String.format(java.util.Locale.ROOT, "%+.1f°", value.straighten),
                    value.straighten,
                    -45f..45f,
                    "photo-straighten",
                ) { raw ->
                    val snapped = if (snapToGuides && abs(raw) < 0.8f) 0f else raw
                    onChange(value.copy(straighten = snapped))
                }
                OutlinedButton(
                    onClick = onAutoStraighten,
                    enabled = autoStraightenEnabled,
                    modifier = Modifier.fillMaxWidth().testTag("photo-auto-straighten"),
                ) { Text("自動角度補正") }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = showGrid,
                        onClick = onToggleGrid,
                        label = { Text("三分割グリッド") },
                        modifier = Modifier.testTag("photo-geometry-grid-toggle"),
                    )
                    FilterChip(
                        selected = snapToGuides,
                        onClick = onToggleSnap,
                        label = { Text("スナップ") },
                        modifier = Modifier.testTag("photo-geometry-snap-toggle"),
                    )
                    FilterChip(
                        selected = guiding,
                        onClick = onToggleGuiding,
                        label = { Text(if (guiding) "ガイド描画中 ${value.guidedLines.size}/4" else "遠近ガイド ${value.guidedLines.size}/4") },
                        modifier = Modifier.testTag("photo-guided-perspective-toggle"),
                    )
                    value.guidedWarp?.let { warp ->
                        val canConstrain = constrainedPhotoWarp(warp, photoGeometryOutputAspect(value, sourceAspect)) != null
                        FilterChip(
                            selected = value.constrainCrop,
                            onClick = { onChange(value.copy(constrainCrop = !value.constrainCrop)) },
                            enabled = canConstrain,
                            label = { Text("空白を切り取る") },
                            modifier = Modifier.testTag("photo-constrain-crop-toggle"),
                        )
                    }
                    if (value.guidedLines.isNotEmpty()) {
                        TextButton(onClick = onClearGuides, modifier = Modifier.testTag("photo-guided-perspective-clear")) { Text("全消去") }
                    }
                }
                if (value.guidedLines.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        value.guidedLines.forEachIndexed { index, line ->
                            FilterChip(
                                selected = false,
                                onClick = { onDeleteGuide(index) },
                                label = { Text("${index + 1} ${if (line.axis == PhotoGuideAxis.Horizontal) "横" else "縦"}") },
                                modifier = Modifier
                                    .testTag("photo-guided-perspective-line-$index")
                                    .semantics { contentDescription = "ガイド線${index + 1}を削除" },
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    FilmTool(FilmIcon.Rotate, "90°回転") { onChange(value.copy(rotation = (value.rotation + 1).mod(4))) }
                    FilmTool(FilmIcon.Mirror, "ミラー") { onChange(value.copy(mirror = !value.mirror)) }
                    FilmTool(FilmIcon.Flip, "上下反転") { onChange(value.copy(flip = !value.flip)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = onSelectRegion) { Text("範囲を選択") }
                    TextButton(
                        onClick = {
                            onChange(
                                value.copy(
                                    crop = PhotoRegion(),
                                    straighten = 0f,
                                    rotation = 0,
                                    mirror = false,
                                    flip = false,
                                    guidedLines = emptyList(),
                                    guidedWarp = null,
                                    constrainCrop = false,
                                ),
                            )
                        },
                    ) { Text("リセット") }
                }
            }
            EditorPanelActions(onCancel, onApply, applyTag = "photo-geometry-apply")
        }
    }
}
