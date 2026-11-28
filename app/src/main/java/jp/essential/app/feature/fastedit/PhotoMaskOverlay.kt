package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal enum class PhotoMaskOverlayMode(val label: String, val shortLabel: String) {
    EditedPhoto("編集結果", "結果"),
    ColorOverlay("カラーオーバーレイ", "カラー"),
    ColorOverlayOnMonochrome("カラーオーバーレイ＋白黒", "色＋白黒"),
    ImageOnMonochrome("画像＋白黒", "画像＋白黒"),
    ImageOnBlack("画像＋黒", "画像＋黒"),
    ImageOnWhite("画像＋白", "画像＋白"),
    WhiteOnBlack("白／黒", "白／黒");

    val usesColorOverlay get() = this == ColorOverlay || this == ColorOverlayOnMonochrome
}

internal enum class PhotoMaskOverlayColor(val color: Int, val label: String) {
    Red(0xFFFF3B30.toInt(), "赤"),
    Yellow(0xFFFFCC00.toInt(), "黄"),
    Blue(0xFF2485FF.toInt(), "青")
}

internal fun photoMaskOverlayPreviewMode(mode: PhotoMaskOverlayMode, showAlways: Boolean): PhotoMaskOverlayMode =
    if (showAlways) mode else PhotoMaskOverlayMode.EditedPhoto

@Composable
internal fun PhotoMaskOverlayPicker(
    mode: PhotoMaskOverlayMode,
    onModeChange: (PhotoMaskOverlayMode) -> Unit,
    color: Int,
    onColorChange: (Int) -> Unit,
    opacity: Float,
    onOpacityChange: (Float) -> Unit,
    showAlways: Boolean,
    onShowAlwaysChange: (Boolean) -> Unit,
    enabled: Boolean,
    testTag: String,
    source: Bitmap
) {
    var expanded by remember { mutableStateOf(false) }
    var editingColor by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = mode != PhotoMaskOverlayMode.EditedPhoto,
            onClick = { expanded = !expanded },
            enabled = enabled,
            label = { Text(mode.shortLabel) },
            modifier = Modifier.testTag(testTag).semantics { contentDescription = mode.label }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Column(Modifier.widthIn(min = 224.dp).heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                DropdownMenuItem(
                    text = { Text("常に表示") },
                    onClick = { onShowAlwaysChange(!showAlways) },
                    modifier = Modifier.testTag("$testTag-show-always"),
                    trailingIcon = { if (showAlways) Text("✓") }
                )
                HorizontalDivider()
                PhotoMaskOverlayMode.entries.forEach { candidate ->
                    DropdownMenuItem(
                        text = { Text(candidate.label) },
                        onClick = {
                            onModeChange(candidate)
                            expanded = candidate.usesColorOverlay
                        },
                        modifier = Modifier.testTag("$testTag-${candidate.name}"),
                        trailingIcon = { if (candidate == mode) Text("✓") }
                    )
                }
                if (mode.usesColorOverlay) {
                    HorizontalDivider()
                    Text("色", Modifier.padding(start = 16.dp, top = 8.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PhotoColorButton(color,"$testTag-custom-color") { editingColor = true }
                        PhotoMaskOverlayColor.entries.forEach { candidate ->
                            FilterChip(
                                selected = candidate.color == color,
                                onClick = { onColorChange(candidate.color) },
                                label = { Text(candidate.label) },
                                modifier = Modifier.testTag("$testTag-color-${candidate.name}")
                            )
                        }
                    }
                    PhotoAdjustmentControl(
                        "不透明度", "${(opacity * 100).roundToInt()}%", opacity, 0f..1f, "$testTag-opacity"
                    ) { onOpacityChange(it) }
                }
            }
        }
        if (editingColor) {
            PhotoColorPicker(source,color,onCancel={editingColor=false},onApply={ value -> onColorChange(value);editingColor=false })
        }
    }
}

internal suspend fun renderPhotoMaskEditorPreview(
    engine: PhotoEditEngine,
    source: Bitmap,
    document: PhotoDocument,
    layer: PhotoLayer,
    mask: PhotoLayerMask,
    subjectMask: Bitmap?,
    selectionEditing: Boolean,
    mode: PhotoMaskOverlayMode,
    overlayColor: Int,
    overlayOpacity: Float
): Bitmap {
    val editedDocument = if (selectionEditing) {
        document.copy(selection = null, selectionMask = mask).preservePhotoEditRegionsFrom(document)
    } else {
        document.copy(layerMasks = document.layerMasks + (layer.key to mask))
    }
    if (mode == PhotoMaskOverlayMode.EditedPhoto) return engine.render(source, editedDocument, subjectMask)

    val backgroundDocument = if (selectionEditing) {
        document.copy(selection = null, selectionMask = null).preservePhotoEditRegionsFrom(document)
    } else {
        document.copy(layerMasks = document.layerMasks - layer.key)
    }
    val background = engine.render(source, backgroundDocument, subjectMask)
    var coverage: Bitmap? = null
    try {
        coverage = engine.maskPreview(source, document, layer, mask, selectionEditing)
        return renderPhotoMaskOverlay(background, coverage, mode, overlayColor, overlayOpacity)
    } finally {
        background.recycle()
        coverage?.recycle()
    }
}

internal suspend fun renderPhotoMaskOverlay(
    source: Bitmap,
    coverage: Bitmap,
    mode: PhotoMaskOverlayMode,
    overlayColor: Int,
    overlayOpacity: Float
): Bitmap = withContext(Dispatchers.Default) {
    require(mode != PhotoMaskOverlayMode.EditedPhoto)
    require(source.width == coverage.width && source.height == coverage.height)
    require(!source.isRecycled && !coverage.isRecycled)
    val opacity = overlayOpacity.coerceIn(0f, 1f)
    val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    try {
        val sourceRow = IntArray(source.width)
        val coverageRow = IntArray(source.width)
        val outputRow = IntArray(source.width)
        for (y in 0 until source.height) {
            currentCoroutineContext().ensureActive()
            source.getPixels(sourceRow, 0, source.width, 0, y, source.width, 1)
            coverage.getPixels(coverageRow, 0, source.width, 0, y, source.width, 1)
            for (x in sourceRow.indices) {
                val pixel = sourceRow[x]
                val amount = AndroidColor.red(coverageRow[x]) / 255f
                val imageAmount = amount * (AndroidColor.alpha(pixel) / 255f)
                val tintAmount = amount * opacity * (AndroidColor.alpha(overlayColor) / 255f)
                val gray = luminance(pixel)
                val red = when (mode) {
                    PhotoMaskOverlayMode.ColorOverlay -> mix(AndroidColor.red(pixel), AndroidColor.red(overlayColor), tintAmount)
                    PhotoMaskOverlayMode.ColorOverlayOnMonochrome -> mix(gray, AndroidColor.red(overlayColor), tintAmount)
                    PhotoMaskOverlayMode.ImageOnMonochrome -> mix(gray, AndroidColor.red(pixel), amount)
                    PhotoMaskOverlayMode.ImageOnBlack -> mix(0, AndroidColor.red(pixel), imageAmount)
                    PhotoMaskOverlayMode.ImageOnWhite -> mix(255, AndroidColor.red(pixel), imageAmount)
                    PhotoMaskOverlayMode.WhiteOnBlack -> mix(0, 255, amount)
                    PhotoMaskOverlayMode.EditedPhoto -> error("編集結果は重ね合わせ画像ではありません")
                }
                val green = when (mode) {
                    PhotoMaskOverlayMode.ColorOverlay -> mix(AndroidColor.green(pixel), AndroidColor.green(overlayColor), tintAmount)
                    PhotoMaskOverlayMode.ColorOverlayOnMonochrome -> mix(gray, AndroidColor.green(overlayColor), tintAmount)
                    PhotoMaskOverlayMode.ImageOnMonochrome -> mix(gray, AndroidColor.green(pixel), amount)
                    PhotoMaskOverlayMode.ImageOnBlack -> mix(0, AndroidColor.green(pixel), imageAmount)
                    PhotoMaskOverlayMode.ImageOnWhite -> mix(255, AndroidColor.green(pixel), imageAmount)
                    PhotoMaskOverlayMode.WhiteOnBlack -> mix(0, 255, amount)
                    PhotoMaskOverlayMode.EditedPhoto -> error("編集結果は重ね合わせ画像ではありません")
                }
                val blue = when (mode) {
                    PhotoMaskOverlayMode.ColorOverlay -> mix(AndroidColor.blue(pixel), AndroidColor.blue(overlayColor), tintAmount)
                    PhotoMaskOverlayMode.ColorOverlayOnMonochrome -> mix(gray, AndroidColor.blue(overlayColor), tintAmount)
                    PhotoMaskOverlayMode.ImageOnMonochrome -> mix(gray, AndroidColor.blue(pixel), amount)
                    PhotoMaskOverlayMode.ImageOnBlack -> mix(0, AndroidColor.blue(pixel), imageAmount)
                    PhotoMaskOverlayMode.ImageOnWhite -> mix(255, AndroidColor.blue(pixel), imageAmount)
                    PhotoMaskOverlayMode.WhiteOnBlack -> mix(0, 255, amount)
                    PhotoMaskOverlayMode.EditedPhoto -> error("編集結果は重ね合わせ画像ではありません")
                }
                val alpha = if (mode == PhotoMaskOverlayMode.ColorOverlay || mode == PhotoMaskOverlayMode.ColorOverlayOnMonochrome || mode == PhotoMaskOverlayMode.ImageOnMonochrome) AndroidColor.alpha(pixel) else 255
                outputRow[x] = AndroidColor.argb(alpha, red, green, blue)
            }
            output.setPixels(outputRow, 0, source.width, 0, y, source.width, 1)
        }
        output
    } catch (error: Throwable) {
        output.recycle()
        throw error
    }
}

private fun luminance(color: Int): Int =
    (AndroidColor.red(color) * .2126f + AndroidColor.green(color) * .7152f + AndroidColor.blue(color) * .0722f).roundToInt().coerceIn(0, 255)

private fun mix(start: Int, end: Int, amount: Float): Int =
    (start + (end - start) * amount).roundToInt().coerceIn(0, 255)
