package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.ui.liquidGlass
import jp.essential.app.ui.readableGlassCard
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * 新規キャンバスのプリセット分類。
 */
internal enum class PhotoCanvasCategory(val label: String) {
    Sns("SNS"),
    Print("印刷"),
    Device("デバイス"),
    Custom("カスタム"),
}

/**
 * 新規キャンバスの初期背景種別。
 */
internal sealed interface PhotoCanvasBackground {
    data object Transparent : PhotoCanvasBackground
    data object White : PhotoCanvasBackground
    data object Black : PhotoCanvasBackground
    data class CustomColor(val argb: Int) : PhotoCanvasBackground

    /** 背景に対応する ARGB_8888 値を返す。 */
    fun resolveArgb(): Int = when (this) {
        Transparent -> 0x00000000
        White -> 0xFFFFFFFF.toInt()
        Black -> 0xFF000000.toInt()
        is CustomColor -> argb
    }
}

/**
 * 新規キャンバスのサイズ・DPIプリセット定義。
 */
internal data class PhotoCanvasPreset(
    val id: String,
    val name: String,
    val category: PhotoCanvasCategory,
    val width: Int,
    val height: Int,
    val dpi: Int = 72,
) {
    init {
        require(id.isNotBlank())
        require(width in PHOTO_CANVAS_MIN_SIZE..PHOTO_CANVAS_MAX_SIZE)
        require(height in PHOTO_CANVAS_MIN_SIZE..PHOTO_CANVAS_MAX_SIZE)
        require(dpi > 0)
    }
}

internal const val PHOTO_CANVAS_MIN_SIZE = 16
internal const val PHOTO_CANVAS_MAX_SIZE = 4096

/**
 * キャンバス辺長を 16..4096px へクランプする。
 */
internal fun clampPhotoCanvasSize(size: Int): Int =
    size.coerceIn(PHOTO_CANVAS_MIN_SIZE, PHOTO_CANVAS_MAX_SIZE)

/**
 * クランプ済みの新規キャンバス生成パラメータ。
 */
internal data class PhotoNewCanvasSpec(
    val rawWidth: Int,
    val rawHeight: Int,
    val background: PhotoCanvasBackground = PhotoCanvasBackground.White,
) {
    val width: Int = clampPhotoCanvasSize(rawWidth)
    val height: Int = clampPhotoCanvasSize(rawHeight)
}

/**
 * 標準キャンバスプリセット集。
 */
internal object PhotoCanvasPresets {
    val all: List<PhotoCanvasPreset> = listOf(
        PhotoCanvasPreset("sns_square", "正方形", PhotoCanvasCategory.Sns, 1080, 1080),
        PhotoCanvasPreset("sns_ig_story", "Instagram Story", PhotoCanvasCategory.Sns, 1080, 1920),
        PhotoCanvasPreset("sns_ig_portrait", "Instagram 4:5", PhotoCanvasCategory.Sns, 1080, 1350),
        PhotoCanvasPreset("sns_yt_thumb", "YouTube サムネイル", PhotoCanvasCategory.Sns, 1280, 720),
        PhotoCanvasPreset("sns_x_header", "X ヘッダー", PhotoCanvasCategory.Sns, 1500, 500),
        PhotoCanvasPreset("print_a4", "A4 300dpi", PhotoCanvasCategory.Print, 2480, 3508, dpi = 300),
        PhotoCanvasPreset("print_a5", "A5 300dpi", PhotoCanvasCategory.Print, 1748, 2480, dpi = 300),
        PhotoCanvasPreset("print_postcard", "ポストカード", PhotoCanvasCategory.Print, 1181, 1748, dpi = 300),
        PhotoCanvasPreset("print_l", "L判写真", PhotoCanvasCategory.Print, 1051, 1500, dpi = 300),
        PhotoCanvasPreset("device_4k", "4K UHD", PhotoCanvasCategory.Device, 3840, 2160),
        PhotoCanvasPreset("device_fhd", "Full HD", PhotoCanvasCategory.Device, 1920, 1080),
        PhotoCanvasPreset("device_mobile", "モバイル縦長", PhotoCanvasCategory.Device, 1290, 2796),
        PhotoCanvasPreset("custom_default", "カスタム", PhotoCanvasCategory.Custom, 1080, 1080),
    )

    fun byCategory(category: PhotoCanvasCategory): List<PhotoCanvasPreset> =
        all.filter { it.category == category }
}

/**
 * 指定サイズ（16..4096 にクランプ）と背景色で ARGB 画素配列を生成する。
 */
internal fun createPhotoCanvasPixels(
    width: Int,
    height: Int,
    background: PhotoCanvasBackground = PhotoCanvasBackground.White,
): IntArray {
    val w = clampPhotoCanvasSize(width)
    val h = clampPhotoCanvasSize(height)
    val argb = background.resolveArgb()
    return IntArray(w * h) { argb }
}

/**
 * 指定サイズ（16..4096 にクランプ）と背景色から純粋 Kotlin で標準 RGBA PNG バイナリを生成する。
 */
internal fun encodePhotoCanvasPng(
    width: Int,
    height: Int,
    background: PhotoCanvasBackground = PhotoCanvasBackground.White,
): ByteArray {
    val w = clampPhotoCanvasSize(width)
    val h = clampPhotoCanvasSize(height)
    val argb = background.resolveArgb()
    val a = ((argb ushr 24) and 0xFF).toByte()
    val r = ((argb ushr 16) and 0xFF).toByte()
    val g = ((argb ushr 8) and 0xFF).toByte()
    val b = (argb and 0xFF).toByte()

    val rowBytes = 1 + w * 4
    val singleRow = ByteArray(rowBytes)
    singleRow[0] = 0 // Filter type: None
    for (x in 0 until w) {
        val base = 1 + x * 4
        singleRow[base] = r
        singleRow[base + 1] = g
        singleRow[base + 2] = b
        singleRow[base + 3] = a
    }

    val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
    val idatOut = ByteArrayOutputStream(1024)
    val buf = ByteArray(4096)
    try {
        for (y in 0 until h) {
            deflater.setInput(singleRow)
            while (!deflater.needsInput()) {
                val n = deflater.deflate(buf)
                if (n > 0) idatOut.write(buf, 0, n)
            }
        }
        deflater.finish()
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) idatOut.write(buf, 0, n)
        }
    } finally {
        deflater.end()
    }

    val out = ByteArrayOutputStream(idatOut.size() + 64)
    // PNG シグネチャ
    out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

    // IHDR
    val ihdr = ByteArrayOutputStream(13)
    ihdr.writeIntBE(w)
    ihdr.writeIntBE(h)
    ihdr.write(8) // bit depth = 8
    ihdr.write(6) // color type = 6 (RGBA)
    ihdr.write(0) // compression
    ihdr.write(0) // filter
    ihdr.write(0) // interlace
    out.writePngChunk("IHDR", ihdr.toByteArray())

    // IDAT
    out.writePngChunk("IDAT", idatOut.toByteArray())

    // IEND
    out.writePngChunk("IEND", ByteArray(0))
    return out.toByteArray()
}

/**
 * 指定ディレクトリへ実 PNG ファイルを作成して返す。
 */
internal fun createPhotoCanvasPngFile(
    directory: File,
    width: Int,
    height: Int,
    background: PhotoCanvasBackground = PhotoCanvasBackground.White,
    fileName: String = "PhotoCanvas-${UUID.randomUUID()}.png",
): File {
    if (!directory.exists()) directory.mkdirs()
    val safeName = fileName.ifBlank { "PhotoCanvas-${UUID.randomUUID()}.png" }
    val target = File(directory, safeName)
    target.writeBytes(encodePhotoCanvasPng(width, height, background))
    return target
}

/**
 * Liquid Glass スタイルの新規キャンバス・プリセット作成シート。
 */
@Composable
internal fun PhotoNewCanvasSheet(
    initialPreset: PhotoCanvasPreset = PhotoCanvasPresets.all.first(),
    initialBackground: PhotoCanvasBackground = PhotoCanvasBackground.White,
    onDismiss: () -> Unit,
    onCreate: (width: Int, height: Int, background: PhotoCanvasBackground) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf(initialPreset.category) }
    var selectedPresetId by remember { mutableStateOf<String?>(initialPreset.id) }
    var widthInput by remember { mutableStateOf(initialPreset.width.toString()) }
    var heightInput by remember { mutableStateOf(initialPreset.height.toString()) }
    var background by remember { mutableStateOf(initialBackground) }
    var customColor by remember {
        mutableIntStateOf((initialBackground as? PhotoCanvasBackground.CustomColor)?.argb ?: 0xFF1E293B.toInt())
    }
    var pickingCustomColor by remember { mutableStateOf(false) }

    val parsedW = widthInput.toIntOrNull()?.let(::clampPhotoCanvasSize)
    val parsedH = heightInput.toIntOrNull()?.let(::clampPhotoCanvasSize)
    val canCreate = parsedW != null && parsedH != null
    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }

    if (pickingCustomColor) {
        PhotoColorPicker(
            image = null,
            initial = customColor,
            onCancel = { pickingCustomColor = false },
            onApply = { argb ->
                customColor = argb
                background = PhotoCanvasBackground.CustomColor(argb)
                pickingCustomColor = false
            },
        )
    }

    EditorToolSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .testTag("photo-new-canvas-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EditorPanelTitle("新規キャンバス")

            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            // カテゴリ選択
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PhotoCanvasCategory.entries.forEach { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        label = { Text(category.label) },
                        modifier = Modifier.testTag("photo-canvas-category-${category.name.lowercase()}"),
                    )
                }
            }

            // プリセット一覧（比率ビジュアル + 数値のみで伝える）
            val presets = PhotoCanvasPresets.byCategory(selectedCategory)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                presets.forEach { preset ->
                    val isSelected = selectedPresetId == preset.id &&
                        parsedW == preset.width && parsedH == preset.height
                    val interaction = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .width(126.dp)
                            .editorPressMotion(interaction, label = preset.name)
                            .then(
                                if (isSelected) {
                                    Modifier.readableGlassCard(14.dp).border(1.5.dp, Color(0xFF7CB4FF), RoundedCornerShape(14.dp))
                                } else {
                                    Modifier.liquidGlass(14.dp)
                                },
                            )
                            .clickable(
                                interactionSource = interaction,
                                indication = LocalIndication.current,
                                role = Role.Button,
                            ) {
                                selectedPresetId = preset.id
                                widthInput = preset.width.toString()
                                heightInput = preset.height.toString()
                            }
                            .padding(12.dp)
                            .testTag("photo-canvas-preset-${preset.id}")
                            .semantics { selected = isSelected },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            val ratio = preset.width.toFloat() / preset.height.toFloat()
                            val boxW = if (ratio >= 1f) 40.dp else (40.dp * ratio).coerceAtLeast(14.dp)
                            val boxH = if (ratio <= 1f) 40.dp else (40.dp / ratio).coerceAtLeast(14.dp)
                            Box(
                                Modifier
                                    .size(boxW, boxH)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .border(1.dp, Color.White.copy(alpha = 0.55f), RoundedCornerShape(4.dp)),
                            )
                        }
                        Text(
                            preset.name,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${preset.width} × ${preset.height}",
                            style = tnumStyle,
                            fontSize = 11.sp,
                            color = Color(0xFFD1DFFF),
                            maxLines = 1,
                        )
                    }
                }
            }

            // サイズ入力 + 縦横入替
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = widthInput,
                    onValueChange = { input ->
                        if (input.length <= 4 && input.all { it in '0'..'9' }) {
                            widthInput = input
                            selectedPresetId = null
                            selectedCategory = PhotoCanvasCategory.Custom
                        }
                    },
                    label = { Text("幅") },
                    suffix = { Text("px") },
                    singleLine = true,
                    textStyle = tnumStyle,
                    isError = widthInput.toIntOrNull() == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("photo-canvas-width"),
                )
                IconButton(
                    onClick = {
                        val tmp = widthInput
                        widthInput = heightInput
                        heightInput = tmp
                        selectedPresetId = null
                    },
                    modifier = Modifier.testTag("photo-canvas-swap").semantics { contentDescription = "縦横入替" },
                ) {
                    FilmIconImage(FilmIcon.Rotate)
                }
                OutlinedTextField(
                    value = heightInput,
                    onValueChange = { input ->
                        if (input.length <= 4 && input.all { it in '0'..'9' }) {
                            heightInput = input
                            selectedPresetId = null
                            selectedCategory = PhotoCanvasCategory.Custom
                        }
                    },
                    label = { Text("高さ") },
                    suffix = { Text("px") },
                    singleLine = true,
                    textStyle = tnumStyle,
                    isError = heightInput.toIntOrNull() == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("photo-canvas-height"),
                )
            }

            // 背景選択
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("背景", fontSize = 13.sp, modifier = Modifier.padding(end = 4.dp))
                val bgOptions = listOf(
                    Triple("透明", PhotoCanvasBackground.Transparent, "transparent"),
                    Triple("白", PhotoCanvasBackground.White, "white"),
                    Triple("黒", PhotoCanvasBackground.Black, "black"),
                )
                bgOptions.forEach { (label, bg, key) ->
                    val isSelected = background == bg
                    FilterChip(
                        selected = isSelected,
                        onClick = { background = bg },
                        leadingIcon = {
                            Canvas(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp))) {
                                if (bg == PhotoCanvasBackground.Transparent) {
                                    val half = size.width / 2f
                                    drawRect(Color(0xFF4B5563), Offset.Zero, Size(half, half))
                                    drawRect(Color(0xFF9CA3AF), Offset(half, 0f), Size(half, half))
                                    drawRect(Color(0xFF9CA3AF), Offset(0f, half), Size(half, half))
                                    drawRect(Color(0xFF4B5563), Offset(half, half), Size(half, half))
                                } else {
                                    drawRect(Color(bg.resolveArgb()))
                                }
                            }
                        },
                        label = { Text(label) },
                        modifier = Modifier.testTag("photo-canvas-bg-$key"),
                    )
                }
                val isCustom = background is PhotoCanvasBackground.CustomColor
                FilterChip(
                    selected = isCustom,
                    onClick = { pickingCustomColor = true },
                    leadingIcon = {
                        Box(
                            Modifier
                                .size(14.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(customColor))
                                .border(0.8.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(3.dp)),
                        )
                    },
                    label = { Text("色") },
                    modifier = Modifier.testTag("photo-canvas-bg-custom"),
                )
            }
            }

            EditorPanelActions(
                onCancel = onDismiss,
                onApply = {
                    if (parsedW != null && parsedH != null) {
                        onCreate(parsedW, parsedH, background)
                    }
                },
                applyTag = "photo-canvas-create",
                enabled = canCreate,
                applyLabel = "作成",
                cancelTag = "photo-canvas-cancel",
            )
        }
    }
}

private fun ByteArrayOutputStream.writeIntBE(value: Int) {
    write((value ushr 24) and 0xFF)
    write((value ushr 16) and 0xFF)
    write((value ushr 8) and 0xFF)
    write(value and 0xFF)
}

private fun ByteArrayOutputStream.writePngChunk(type: String, data: ByteArray) {
    val typeBytes = type.toByteArray(Charsets.US_ASCII)
    writeIntBE(data.size)
    write(typeBytes)
    write(data)
    val crc = CRC32().apply {
        update(typeBytes)
        update(data)
    }
    writeIntBE(crc.value.toInt())
}
