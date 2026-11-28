package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.*

/**
 * 8bit RGBA 色表現（各チャネル 0..255）。
 */
internal data class PhotoColorRgb(
    val r: Int,
    val g: Int,
    val b: Int,
    val alpha: Int = 255,
) {
    init {
        require(r in 0..255 && g in 0..255 && b in 0..255 && alpha in 0..255) {
            "RGB各チャネルは0〜255で指定してください"
        }
    }

    fun toArgb(): Int = (alpha shl 24) or (r shl 16) or (g shl 8) or b
}

/**
 * CMYK 色表現（各成分 0..1）。
 */
internal data class PhotoColorCmyk(
    val c: Float,
    val m: Float,
    val y: Float,
    val k: Float,
    val alpha: Float = 1f,
) {
    init {
        require(listOf(c, m, y, k, alpha).all { it.isFinite() && it in 0f..1f }) {
            "CMYK各成分は0〜1で指定してください"
        }
    }

    fun toArgb(): Int = photoCmykToRgb(c, m, y, k, alpha).toArgb()
}

/** CIE Labの下書きを保持し、確定色は既存の8bit sRGBに変換する。 */
private data class PhotoColorLab(val lightness: Float, val a: Float, val b: Float) {
    fun toArgb(alpha: Int): Int = ColorUtils.setAlphaComponent(
        ColorUtils.LABToColor(lightness.toDouble(), a.toDouble(), b.toDouble()),
        alpha,
    )

    companion object {
        fun fromArgb(argb: Int): PhotoColorLab {
            val channels = DoubleArray(3)
            ColorUtils.colorToLAB(argb, channels)
            return PhotoColorLab(
                channels[0].toFloat().coerceIn(0f, 100f),
                channels[1].toFloat().coerceIn(-128f, 127f),
                channels[2].toFloat().coerceIn(-128f, 127f),
            )
        }
    }
}

/**
 * グレースケール色表現（輝度 0..1、不透明度 0..1）。
 */
internal data class PhotoColorGrayscale(
    val gray: Float,
    val alpha: Float = 1f,
) {
    init {
        require(gray.isFinite() && gray in 0f..1f && alpha.isFinite() && alpha in 0f..1f) {
            "グレースケール値は0〜1で指定してください"
        }
    }

    fun toArgb(): Int {
        val gByte = (gray * 255f).roundToInt().coerceIn(0, 255)
        val aByte = (alpha * 255f).roundToInt().coerceIn(0, 255)
        return (aByte shl 24) or (gByte shl 16) or (gByte shl 8) or gByte
    }
}

/** ARGB から [PhotoColorRgb] へ変換する。 */
internal fun photoArgbToRgb(argb: Int): PhotoColorRgb = PhotoColorRgb(
    r = (argb ushr 16) and 0xFF,
    g = (argb ushr 8) and 0xFF,
    b = argb and 0xFF,
    alpha = (argb ushr 24) and 0xFF,
)

/** RGB チャネルから ARGB 整数を生成する。 */
internal fun photoRgbToArgb(r: Int, g: Int, b: Int, alpha: Int = 255): Int =
    PhotoColorRgb(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255), alpha.coerceIn(0, 255)).toArgb()

/** ARGB から HSB ([PhotoColorValue]) へ変換する。 */
internal fun photoArgbToHsb(argb: Int): PhotoColorValue = PhotoColorValue.fromArgb(argb)

/** HSB 各値から ARGB 整数を生成する。 */
internal fun photoHsbToArgb(hue: Float, saturation: Float, value: Float, alpha: Float = 1f): Int =
    PhotoColorValue(
        hue = ((hue % 360f) + 360f) % 360f,
        saturation = saturation.coerceIn(0f, 1f),
        value = value.coerceIn(0f, 1f),
        alpha = alpha.coerceIn(0f, 1f),
    ).argb()

/** RGB (0..255) から CMYK (0..1) へ変換する。 */
internal fun photoRgbToCmyk(r: Int, g: Int, b: Int, alpha: Int = 255): PhotoColorCmyk {
    val rf = r.coerceIn(0, 255) / 255f
    val gf = g.coerceIn(0, 255) / 255f
    val bf = b.coerceIn(0, 255) / 255f
    val k = (1f - maxOf(rf, gf, bf)).coerceIn(0f, 1f)
    val denom = 1f - k
    val c = if (denom <= 1e-6f) 0f else ((denom - rf) / denom).coerceIn(0f, 1f)
    val m = if (denom <= 1e-6f) 0f else ((denom - gf) / denom).coerceIn(0f, 1f)
    val y = if (denom <= 1e-6f) 0f else ((denom - bf) / denom).coerceIn(0f, 1f)
    return PhotoColorCmyk(c, m, y, k, (alpha.coerceIn(0, 255) / 255f))
}

/** CMYK (0..1) から [PhotoColorRgb] へ変換する。 */
internal fun photoCmykToRgb(c: Float, m: Float, y: Float, k: Float, alpha: Float = 1f): PhotoColorRgb {
    val cf = c.coerceIn(0f, 1f)
    val mf = m.coerceIn(0f, 1f)
    val yf = y.coerceIn(0f, 1f)
    val kf = k.coerceIn(0f, 1f)
    val invK = 1f - kf
    val r = ((1f - cf) * invK * 255f).roundToInt().coerceIn(0, 255)
    val g = ((1f - mf) * invK * 255f).roundToInt().coerceIn(0, 255)
    val b = ((1f - yf) * invK * 255f).roundToInt().coerceIn(0, 255)
    val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return PhotoColorRgb(r, g, b, a)
}

/** ARGB から [PhotoColorCmyk] へ変換する。 */
internal fun photoArgbToCmyk(argb: Int): PhotoColorCmyk {
    val rgb = photoArgbToRgb(argb)
    return photoRgbToCmyk(rgb.r, rgb.g, rgb.b, rgb.alpha)
}

/** ARGB から ITU-R BT.709 相対輝度ベースの [PhotoColorGrayscale] へ変換する。 */
internal fun photoArgbToGrayscale(argb: Int): PhotoColorGrayscale {
    val rgb = photoArgbToRgb(argb)
    val luma = (0.2126f * rgb.r + 0.7152f * rgb.g + 0.0722f * rgb.b) / 255f
    return PhotoColorGrayscale(luma.coerceIn(0f, 1f), rgb.alpha / 255f)
}

/** グレースケールから ARGB 整数へ変換する。 */
internal fun photoGrayscaleToArgb(gray: Float, alpha: Float = 1f): Int =
    PhotoColorGrayscale(gray.coerceIn(0f, 1f), alpha.coerceIn(0f, 1f)).toArgb()

/** HSB から CMYK へ変換する。 */
internal fun photoHsbToCmyk(hsv: PhotoColorValue): PhotoColorCmyk = photoArgbToCmyk(hsv.argb())

/** CMYK から HSB へ変換する。 */
internal fun photoCmykToHsb(cmyk: PhotoColorCmyk): PhotoColorValue = photoArgbToHsb(cmyk.toArgb())

private enum class PhotoColorCanvasMode(val label: String) {
    Eyedropper("スポイト"),
    Wheel("ホイール"),
}

private enum class PhotoColorSliderTab(val label: String) {
    Hsb("HSB"),
    Rgb("RGB"),
    Cmyk("CMYK"),
    Lab("Lab"),
    Grayscale("グレー"),
    Swatches("スウォッチ"),
}

private val defaultPaletteSwatches = listOf(
    0xFFFFFFFF.toInt(),
    0xFFD1D5DB.toInt(),
    0xFF6B7280.toInt(),
    0xFF111827.toInt(),
    0xFF000000.toInt(),
    0xFFEF4444.toInt(),
    0xFFF97316.toInt(),
    0xFFF59E0B.toInt(),
    0xFF10B981.toInt(),
    0xFF06B6D4.toInt(),
    0xFF3B82F6.toInt(),
    0xFF6366F1.toInt(),
    0xFFEC4899.toInt(),
    0xFFA855F7.toInt(),
)

@Composable
internal fun PhotoColorButton(color: Int, tag: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .padding(4.dp)
            .size(44.dp)
            .editorPressMotion(interaction, label = "色選択の押下")
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF343944))
            .border(1.dp, Color.LightGray, RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                contentDescription = "色を選択"
                stateDescription = photoColorHex(color)
            }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize().background(Color(color)))
        FilmIconImage(
            FilmIcon.Eyedropper,
            tint = if (color ushr 24 >= 128 && (color ushr 16 and 255) + (color ushr 8 and 255) + (color and 255) > 400) {
                Color.Black
            } else {
                Color.White
            },
        )
    }
}

/** 表示済みの合成画像を読み取り専用で保持し、採色・ホイール・数値調整を下書きへまとめる。 */
@Composable
internal fun PhotoColorPicker(
    image: Bitmap?,
    initial: Int,
    onCancel: () -> Unit,
    onApply: (Int) -> Unit,
    swatchStore: PhotoSwatchStore? = null,
) {
    val context = LocalContext.current
    val store = remember(swatchStore, context) { swatchStore ?: PhotoSwatchStore(context) }
    val scope = rememberCoroutineScope()
    var swatches by remember { mutableStateOf<List<Int>>(emptyList()) }
    var paletteReady by remember { mutableStateOf(false) }
    var paletteBusy by remember { mutableStateOf(false) }
    var paletteMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(store) {
        try {
            swatches = store.load()
            paletteReady = true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            paletteMessage = "保存色を読み込めませんでした"
        }
    }

    var sample by remember { mutableStateOf(image) }
    LaunchedEffect(image) { if (sample == null && image != null) sample = image }

    var color by remember { mutableIntStateOf(initial) }
    var hsv by remember { mutableStateOf(PhotoColorValue.fromArgb(initial)) }
    var cmyk by remember { mutableStateOf(photoArgbToCmyk(initial)) }
    var lab by remember { mutableStateOf(PhotoColorLab.fromArgb(initial)) }
    var hex by remember { mutableStateOf(photoColorHex(initial)) }
    var point by remember { mutableStateOf<PhotoPoint?>(null) }
    var canvasMode by remember {
        mutableStateOf(if (image != null) PhotoColorCanvasMode.Eyedropper else PhotoColorCanvasMode.Wheel)
    }
    var sliderTab by remember { mutableStateOf(PhotoColorSliderTab.Hsb) }
    val tnumStyle = remember { TextStyle(fontFeatureSettings = "tnum") }

    fun setArgb(value: Int) {
        color = value
        hsv = PhotoColorValue.fromArgb(value)
        cmyk = photoArgbToCmyk(value)
        lab = PhotoColorLab.fromArgb(value)
    }

    fun select(value: Int) {
        setArgb(value)
        hex = photoColorHex(value)
    }

    fun adjustHsb(value: PhotoColorValue) {
        select(value.argb())
        hsv = value
        point = null
    }

    fun adjustArgb(argb: Int) {
        select(argb)
        point = null
    }

    fun adjustCmyk(value: PhotoColorCmyk) {
        adjustArgb(value.toArgb())
        // 同じRGBを表せるCMYKの組は複数あるため、編集中は入力した成分を保持する。
        cmyk = value
    }

    fun adjustLab(value: PhotoColorLab) {
        adjustArgb(value.toArgb(color ushr 24))
        // sRGB色域外で表示色が丸められても、スライダーの入力値は保持する。
        lab = value
    }

    fun persist(remove: Boolean) {
        if (!paletteReady || paletteBusy) return
        val snapshot = color
        paletteBusy = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                swatches = if (remove) store.remove(snapshot) else store.save(snapshot)
                paletteMessage = null
            } catch (error: CancellationException) {
                throw error
            } catch (_: PhotoSwatchLimitException) {
                paletteMessage = "保存色は32色までです"
            } catch (_: Exception) {
                paletteMessage = "保存色を更新できませんでした"
            } finally {
                paletteBusy = false
            }
        }
    }

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        DisposableEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            val status = controller?.isAppearanceLightStatusBars
            val navigation = controller?.isAppearanceLightNavigationBars
            controller?.isAppearanceLightStatusBars = false
            controller?.isAppearanceLightNavigationBars = false
            onDispose {
                if (status != null) controller?.isAppearanceLightStatusBars = status
                if (navigation != null) controller?.isAppearanceLightNavigationBars = navigation
            }
        }
        EditorSurface {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .background(EditorBackground)
                    .safeDrawingPadding()
                    .imePadding()
                    .padding(16.dp)
                    .testTag("photo-color-picker"),
            ) {
                val controlsHeight = maxHeight * 0.50f
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        EditorPanelTitle("色")
                    }

                    // スポイト（画像）とカラーホイールの切替チップ
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = canvasMode == PhotoColorCanvasMode.Eyedropper,
                            onClick = { canvasMode = PhotoColorCanvasMode.Eyedropper },
                            label = { Text("スポイト") },
                            modifier = Modifier.padding(end = 8.dp).testTag("photo-color-mode-eyedropper"),
                        )
                        FilterChip(
                            selected = canvasMode == PhotoColorCanvasMode.Wheel,
                            onClick = { canvasMode = PhotoColorCanvasMode.Wheel },
                            label = { Text("ホイール") },
                            modifier = Modifier.testTag("photo-color-mode-wheel"),
                        )
                    }

                    // 上部ビジュアル採色エリア
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (canvasMode == PhotoColorCanvasMode.Wheel) {
                            PhotoColorWheel(
                                hsv = hsv,
                                onChange = { adjustHsb(it) },
                                modifier = Modifier
                                    .size(minOf(maxWidth, maxHeight).coerceAtLeast(140.dp))
                                    .testTag("photo-color-wheel"),
                            )
                        } else {
                            val bitmap = sample
                            if (bitmap == null) {
                                Text("画像がありません", color = EditorTextSecondary, fontSize = 13.sp)
                            } else {
                                val aspect = bitmap.width.toFloat() / bitmap.height
                                val width = minOf(maxWidth, maxHeight * aspect)
                                Box(
                                    Modifier
                                        .width(width)
                                        .aspectRatio(aspect)
                                        .clipToBounds()
                                        .testTag("photo-color-canvas")
                                        .semantics {
                                            contentDescription = "画像から色を拾う"
                                            stateDescription = photoColorHex(color)
                                        }
                                        .pointerInput(bitmap) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown()
                                                down.consume()
                                                val before = color
                                                val beforePoint = point
                                                val beforeHsv = hsv
                                                val beforeCmyk = cmyk
                                                val beforeLab = lab
                                                val beforeHex = hex
                                                fun pick(offset: Offset) {
                                                    val position = PhotoPoint(
                                                        (offset.x / size.width).coerceIn(0f, 1f),
                                                        (offset.y / size.height).coerceIn(0f, 1f),
                                                    )
                                                    select(
                                                        bitmap.getPixel(
                                                            photoPixelIndex(position.x, bitmap.width),
                                                            photoPixelIndex(position.y, bitmap.height),
                                                        ),
                                                    )
                                                    point = position
                                                }
                                                var completed = false
                                                pick(down.position)
                                                try {
                                                    while (true) {
                                                        val event = awaitPointerEvent()
                                                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                                                        if (pointer.isConsumed) break
                                                        pick(pointer.position)
                                                        pointer.consume()
                                                        if (!pointer.pressed) {
                                                            completed = true
                                                            break
                                                        }
                                                    }
                                                } finally {
                                                    if (!completed) {
                                                        color = before
                                                        hsv = beforeHsv
                                                        cmyk = beforeCmyk
                                                        lab = beforeLab
                                                        hex = beforeHex
                                                        point = beforePoint
                                                    }
                                                }
                                            }
                                        },
                                ) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        val tile = 12.dp.toPx()
                                        for (y in 0..(size.height / tile).toInt()) {
                                            for (x in 0..(size.width / tile).toInt()) {
                                                drawRect(
                                                    if ((x + y) % 2 == 0) Color(0xFF30343D) else Color(0xFF50545C),
                                                    Offset(x * tile, y * tile),
                                                    Size(tile, tile),
                                                )
                                            }
                                        }
                                    }
                                    Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                                    Canvas(Modifier.fillMaxSize()) {
                                        point?.let { value ->
                                            val center = Offset(value.x * size.width, value.y * size.height)
                                            drawCircle(Color.Black, 12.dp.toPx(), center, style = Stroke(4.dp.toPx()))
                                            drawCircle(Color.White, 12.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
                                            val lens = Offset(
                                                center.x.coerceIn(24.dp.toPx(), maxOf(24.dp.toPx(), size.width - 24.dp.toPx())),
                                                (center.y - 48.dp.toPx()).coerceAtLeast(24.dp.toPx()),
                                            )
                                            drawCircle(Color(color), 20.dp.toPx(), lens)
                                            drawCircle(Color.White, 20.dp.toPx(), lens, style = Stroke(2.dp.toPx()))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 下部コントロール領域
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = controlsHeight).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PhotoSwatchStrip(
                            swatches,
                            color,
                            paletteReady && !paletteBusy && photoParseColorHex(hex) != null,
                            {
                                select(it)
                                point = null
                            },
                            { persist(false) },
                            { persist(true) },
                        )
                        paletteMessage?.let { Text(it, fontSize = 12.sp) }

                        // HEX と変更前後スウォッチ
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .background(Color(initial), RoundedCornerShape(10.dp))
                                    .border(1.dp, Color.Gray, RoundedCornerShape(10.dp)),
                            )
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .background(Color(color), RoundedCornerShape(10.dp))
                                    .border(1.dp, Color.White, RoundedCornerShape(10.dp))
                                    .testTag("photo-color-value")
                                    .semantics { stateDescription = photoColorHex(color) },
                            )
                            OutlinedTextField(
                                value = hex,
                                onValueChange = { value ->
                                    hex = value.take(9)
                                    photoParseColorHex(hex)?.let {
                                        setArgb(it)
                                        point = null
                                    }
                                },
                                label = { Text("HEX") },
                                singleLine = true,
                                textStyle = tnumStyle,
                                isError = photoParseColorHex(hex) == null,
                                modifier = Modifier.weight(1f).testTag("photo-color-hex"),
                            )
                        }

                        // スライダー・スウォッチモード切替タブ
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PhotoColorSliderTab.entries.forEach { tab ->
                                FilterChip(
                                    selected = sliderTab == tab,
                                    onClick = { sliderTab = tab },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag("photo-color-tab-${tab.name.lowercase()}"),
                                )
                            }
                        }

                        when (sliderTab) {
                            PhotoColorSliderTab.Hsb -> {
                                PhotoAdjustmentControl("色相", "${hsv.hue.roundToInt()}°", hsv.hue, 0f..360f, "photo-color-hue") {
                                    adjustHsb(hsv.copy(hue = it))
                                }
                                PhotoAdjustmentControl("彩度", "${(hsv.saturation * 100).roundToInt()}%", hsv.saturation, 0f..1f, "photo-color-saturation") {
                                    adjustHsb(hsv.copy(saturation = it))
                                }
                                PhotoAdjustmentControl("明度", "${(hsv.value * 100).roundToInt()}%", hsv.value, 0f..1f, "photo-color-brightness") {
                                    adjustHsb(hsv.copy(value = it))
                                }
                            }

                            PhotoColorSliderTab.Rgb -> {
                                val rgb = photoArgbToRgb(color)
                                PhotoAdjustmentControl("R", "${rgb.r}", rgb.r.toFloat(), 0f..255f, "photo-color-rgb-r") {
                                    adjustArgb(photoRgbToArgb(it.roundToInt(), rgb.g, rgb.b, rgb.alpha))
                                }
                                PhotoAdjustmentControl("G", "${rgb.g}", rgb.g.toFloat(), 0f..255f, "photo-color-rgb-g") {
                                    adjustArgb(photoRgbToArgb(rgb.r, it.roundToInt(), rgb.b, rgb.alpha))
                                }
                                PhotoAdjustmentControl("B", "${rgb.b}", rgb.b.toFloat(), 0f..255f, "photo-color-rgb-b") {
                                    adjustArgb(photoRgbToArgb(rgb.r, rgb.g, it.roundToInt(), rgb.alpha))
                                }
                            }

                            PhotoColorSliderTab.Cmyk -> {
                                PhotoAdjustmentControl("C", "${(cmyk.c * 100).roundToInt()}%", cmyk.c, 0f..1f, "photo-color-cmyk-c") {
                                    adjustCmyk(cmyk.copy(c = it))
                                }
                                PhotoAdjustmentControl("M", "${(cmyk.m * 100).roundToInt()}%", cmyk.m, 0f..1f, "photo-color-cmyk-m") {
                                    adjustCmyk(cmyk.copy(m = it))
                                }
                                PhotoAdjustmentControl("Y", "${(cmyk.y * 100).roundToInt()}%", cmyk.y, 0f..1f, "photo-color-cmyk-y") {
                                    adjustCmyk(cmyk.copy(y = it))
                                }
                                PhotoAdjustmentControl("K", "${(cmyk.k * 100).roundToInt()}%", cmyk.k, 0f..1f, "photo-color-cmyk-k") {
                                    adjustCmyk(cmyk.copy(k = it))
                                }
                            }

                            PhotoColorSliderTab.Lab -> {
                                PhotoAdjustmentControl("L* 明度", "${lab.lightness.roundToInt()}", lab.lightness, 0f..100f, "photo-color-lab-l") {
                                    adjustLab(lab.copy(lightness = it))
                                }
                                PhotoAdjustmentControl("a*", "${lab.a.roundToInt()}", lab.a, -128f..127f, "photo-color-lab-a") {
                                    adjustLab(lab.copy(a = it))
                                }
                                PhotoAdjustmentControl("b*", "${lab.b.roundToInt()}", lab.b, -128f..127f, "photo-color-lab-b") {
                                    adjustLab(lab.copy(b = it))
                                }
                            }

                            PhotoColorSliderTab.Grayscale -> {
                                val gs = photoArgbToGrayscale(color)
                                PhotoAdjustmentControl("輝度", "${(gs.gray * 100).roundToInt()}%", gs.gray, 0f..1f, "photo-color-gray-value") {
                                    adjustArgb(photoGrayscaleToArgb(it, gs.alpha))
                                }
                            }

                            PhotoColorSliderTab.Swatches -> {
                                FlowRowSwatches(
                                    colors = (swatches + defaultPaletteSwatches).distinct(),
                                    selected = color,
                                    onSelect = {
                                        select(it)
                                        point = null
                                    },
                                )
                            }
                        }

                        // 不透明度はすべてのモードで常に操作可能
                        PhotoAdjustmentControl("不透明度", "${(hsv.alpha * 100).roundToInt()}%", hsv.alpha, 0f..1f, "photo-color-alpha") {
                            hsv = hsv.copy(alpha = it)
                            cmyk = cmyk.copy(alpha = it)
                            color = ColorUtils.setAlphaComponent(color, (it * 255).roundToInt())
                            hex = photoColorHex(color)
                            point = null
                        }
                    }

                    EditorPanelActions(onCancel, { onApply(color) }, "photo-color-apply", enabled = photoParseColorHex(hex) != null)
                }
            }
        }
    }
}

@Composable
private fun PhotoColorWheel(
    hsv: PhotoColorValue,
    onChange: (PhotoColorValue) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentHsv by rememberUpdatedState(hsv)
    Canvas(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                val cx = w * 0.5f
                val cy = h * 0.5f
                val outerR = minOf(w, h) * 0.48f
                val ringWidth = (outerR * 0.20f).coerceAtLeast(14f)
                val innerR = (outerR - ringWidth).coerceAtLeast(10f)
                val boxHalf = innerR * 0.66f

                val downDx = down.position.x - cx
                val downDy = down.position.y - cy
                val downDist = hypot(downDx, downDy)
                val draggingHue = downDist >= innerR - 4f

                fun update(pos: Offset) {
                    val dx = pos.x - cx
                    val dy = pos.y - cy
                    if (draggingHue) {
                        val deg = ((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()) + 360f) % 360f
                        onChange(currentHsv.copy(hue = deg))
                    } else {
                        val sat = ((dx + boxHalf) / (boxHalf * 2f)).coerceIn(0f, 1f)
                        val bri = (1f - (dy + boxHalf) / (boxHalf * 2f)).coerceIn(0f, 1f)
                        onChange(currentHsv.copy(saturation = sat, value = bri))
                    }
                }

                update(down.position)
                while (true) {
                    val event = awaitPointerEvent()
                    val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!pointer.pressed) break
                    update(pointer.position)
                    pointer.consume()
                }
            }
        },
    ) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val outerR = minOf(size.width, size.height) * 0.48f
        val ringWidth = (outerR * 0.20f).coerceAtLeast(14f)
        val innerR = (outerR - ringWidth).coerceAtLeast(10f)
        val midR = (outerR + innerR) * 0.5f

        val hueStops = List(13) { i ->
            val deg = (i * 30f) % 360f
            Color(photoHsbToArgb(deg, 1f, 1f))
        }
        drawCircle(
            brush = Brush.sweepGradient(hueStops, Offset(cx, cy)),
            radius = midR,
            center = Offset(cx, cy),
            style = Stroke(width = ringWidth),
        )

        // 色相インジケータ
        val hueRad = Math.toRadians(hsv.hue.toDouble())
        val hueIndicator = Offset(cx + (cos(hueRad) * midR).toFloat(), cy + (sin(hueRad) * midR).toFloat())
        drawCircle(Color.Black, ringWidth * 0.36f, hueIndicator, style = Stroke(3.dp.toPx()))
        drawCircle(Color.White, ringWidth * 0.36f, hueIndicator, style = Stroke(1.5.dp.toPx()))

        // 内接 SV 正方形
        val boxHalf = innerR * 0.66f
        val topLeft = Offset(cx - boxHalf, cy - boxHalf)
        val boxSize = Size(boxHalf * 2f, boxHalf * 2f)
        val pureHueColor = Color(photoHsbToArgb(hsv.hue, 1f, 1f))
        drawRect(
            brush = Brush.horizontalGradient(listOf(Color.White, pureHueColor), topLeft.x, topLeft.x + boxSize.width),
            topLeft = topLeft,
            size = boxSize,
        )
        drawRect(
            brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), topLeft.y, topLeft.y + boxSize.height),
            topLeft = topLeft,
            size = boxSize,
        )
        drawRect(Color.White.copy(alpha = 0.35f), topLeft, boxSize, style = Stroke(1.dp.toPx()))

        // SV インジケータ
        val svPoint = Offset(
            topLeft.x + hsv.saturation * boxSize.width,
            topLeft.y + (1f - hsv.value) * boxSize.height,
        )
        drawCircle(Color.Black, 8.dp.toPx(), svPoint, style = Stroke(3.dp.toPx()))
        drawCircle(Color.White, 8.dp.toPx(), svPoint, style = Stroke(1.5.dp.toPx()))
    }
}

@Composable
private fun FlowRowSwatches(
    colors: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        colors.forEach { swatch ->
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFF4B5563))
                    .background(Color(swatch))
                    .border(
                        if (swatch == selected) 2.dp else 1.dp,
                        if (swatch == selected) Color.White else Color.Gray,
                        RoundedCornerShape(9.dp),
                    )
                    .clickable { onSelect(swatch) }
                    .testTag("photo-palette-preset-${photoColorHex(swatch)}"),
            )
        }
    }
}
