package jp.essential.app.feature.lovepdf

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.GlassInput
import jp.essential.app.ui.GlassOutlinedButton
import kotlinx.coroutines.launch

/** PDF の最良品質を保ったまま容量を削減・最適化する画面（上書き保存対応）。 */
@Composable
internal fun CompressPdfWorkspace(
    engine: LovePdfEngine,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<PdfPickedItem?>(null) }
    var quality by remember { mutableStateOf(PdfCompressionQuality.Balanced) }
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<PdfTempOutput?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            busyLabel = "PDF を解析中..."
            errorMessage = null
            savedMessage = null
            output = null
            runCatching { engine.inspectPdfUri(uri) }
                .onSuccess { picked = it }
                .onFailure { errorMessage = it.message ?: "PDF を開けませんでした" }
            busy = false
            busyLabel = ""
        }
    }

    LovePdfScaffoldList(
        title = LovePdfTool.Compress.title,
        onBack = onBack,
        modifier = Modifier.testTag("lovepdf-compress-screen"),
    ) {
        item(key = "compress-pick") {
            LovePdfGlassSection {
                GlassButton(
                    onClick = { picker.launch(arrayOf("application/pdf")) },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lovepdf-compress-pick"),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Text(if (picked == null) "PDF を選択" else "別の PDF を選ぶ")
                }

                picked?.let { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item.thumbnail?.takeIf { !it.isRecycled }?.let { thumb ->
                            val img = remember(thumb) { thumb.asImageBitmap() }
                            Image(
                                bitmap = img,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 56.dp, height = 74.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White),
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${item.pageCount} ページ · ${LovePdfEngine.formatBytes(item.sizeBytes)}",
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        item(key = "compress-quality") {
            LovePdfGlassSection {
                Text("最適化モード", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                PdfCompressionQuality.entries.forEach { preset ->
                    LovePdfSelectableTile(
                        label = preset.label,
                        detail = preset.summary,
                        selected = quality == preset,
                        onClick = { quality = preset; output = null },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (picked != null) {
            item(key = "compress-run") {
                GlassButton(
                    onClick = {
                        val target = picked ?: return@GlassButton
                        scope.launch {
                            busy = true
                            busyLabel = "PDF を最適化中..."
                            errorMessage = null
                            savedMessage = null
                            output = null
                            runCatching { engine.compressPdf(target.uri, target.name, quality) }
                                .onSuccess { output = it }
                                .onFailure { errorMessage = it.message ?: "圧縮に失敗しました" }
                            busy = false
                            busyLabel = ""
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lovepdf-compress-execute"),
                    shape = RoundedCornerShape(22.dp),
                ) {
                    Text("圧縮を実行する", fontWeight = FontWeight.Bold)
                }
            }
        }

        item(key = "compress-result") {
            LovePdfResultPanel(
                busy = busy,
                busyLabel = busyLabel,
                output = output,
                errorMessage = errorMessage,
                savedMessage = savedMessage,
                allowOverwrite = true,
                engine = engine,
                onSaved = { savedMessage = it },
                onError = { errorMessage = it },
                onBusyChange = { b, l -> busy = b; busyLabel = l },
            )
        }
    }
}

/** PDF を回転し保存・上書き保存する画面（リアルタイムスプリング回転プレビュー付き）。 */
@Composable
internal fun RotatePdfWorkspace(
    engine: LovePdfEngine,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<PdfPickedItem?>(null) }
    var currentPageIndex by remember { mutableIntStateOf(0) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var rotationDegrees by remember { mutableIntStateOf(0) }
    var scopeMode by remember { mutableStateOf(PdfRotationScope.AllPages) }
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<PdfTempOutput?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    val animatedRotation by animateFloatAsState(
        targetValue = rotationDegrees.toFloat(),
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f),
        label = "PDF回転プレビュー",
    )

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            busyLabel = "PDF を読み込み中..."
            errorMessage = null
            savedMessage = null
            output = null
            rotationDegrees = 0
            currentPageIndex = 0
            runCatching { engine.inspectPdfUri(uri) }
                .onSuccess { picked = it }
                .onFailure { errorMessage = it.message ?: "PDF を開けませんでした" }
            busy = false
            busyLabel = ""
        }
    }

    LaunchedEffect(picked?.id, currentPageIndex) {
        val target = picked ?: return@LaunchedEffect
        previewBitmap = runCatching { engine.renderPdfPagePreview(target.uri, currentPageIndex, maxEdgePx = 880) }.getOrNull()
    }

    LovePdfScaffoldList(
        title = LovePdfTool.Rotate.title,
        onBack = onBack,
        modifier = Modifier.testTag("lovepdf-rotate-screen"),
    ) {
        item(key = "rotate-pick") {
            LovePdfGlassSection {
                GlassButton(
                    onClick = { picker.launch(arrayOf("application/pdf")) },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lovepdf-rotate-pick"),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Text(if (picked == null) "PDF を選択" else "別の PDF を選ぶ")
                }
                picked?.let { item ->
                    Text(
                        text = "${item.name} · ${item.pageCount} ページ",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        picked?.let { item ->
            item(key = "rotate-preview") {
                LovePdfGlassSection {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.Black.copy(alpha = 0.08f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        previewBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
                            val img = remember(bmp) { bmp.asImageBitmap() }
                            Image(
                                bitmap = img,
                                contentDescription = "回転プレビュー",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(14.dp)
                                    .graphicsLayer { rotationZ = animatedRotation },
                            )
                        }
                    }

                    if (item.pageCount > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassOutlinedButton(
                                onClick = { if (currentPageIndex > 0) currentPageIndex-- },
                                enabled = currentPageIndex > 0,
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text("前のページ")
                            }
                            Text(
                                text = "${currentPageIndex + 1} / ${item.pageCount}",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            )
                            GlassOutlinedButton(
                                onClick = { if (currentPageIndex < item.pageCount - 1) currentPageIndex++ },
                                enabled = currentPageIndex < item.pageCount - 1,
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text("次のページ")
                            }
                        }
                    }

                    val normalizedAngle = (((rotationDegrees % 360) + 360) % 360)
                    Text(
                        text = "現在の回転角: ${normalizedAngle}°",
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassOutlinedButton(
                            onClick = { rotationDegrees -= 90; output = null },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Text("左 90°")
                        }
                        GlassOutlinedButton(
                            onClick = { rotationDegrees += 180; output = null },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Text("180°")
                        }
                        GlassOutlinedButton(
                            onClick = { rotationDegrees += 90; output = null },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Text("右 90°")
                        }
                    }

                    if (item.pageCount > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PdfRotationScope.entries.forEach { scopeOption ->
                                LovePdfSelectableTile(
                                    label = scopeOption.label,
                                    selected = scopeMode == scopeOption,
                                    onClick = { scopeMode = scopeOption; output = null },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "rotate-execute") {
                val effectiveDelta = (((rotationDegrees % 360) + 360) % 360)
                GlassButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            busyLabel = "回転を適用中..."
                            errorMessage = null
                            savedMessage = null
                            output = null
                            val pagesSet = if (scopeMode == PdfRotationScope.AllPages || item.pageCount <= 1) {
                                emptySet()
                            } else {
                                setOf(currentPageIndex)
                            }
                            runCatching { engine.rotatePdf(item.uri, item.name, effectiveDelta, pagesSet) }
                                .onSuccess { output = it }
                                .onFailure { errorMessage = it.message ?: "回転処理に失敗しました" }
                            busy = false
                            busyLabel = ""
                        }
                    },
                    enabled = effectiveDelta != 0 && !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lovepdf-rotate-execute"),
                    shape = RoundedCornerShape(22.dp),
                ) {
                    Text(
                        text = if (effectiveDelta == 0) "回転角を選んでください" else "回転を確定する",
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        item(key = "rotate-result") {
            LovePdfResultPanel(
                busy = busy,
                busyLabel = busyLabel,
                output = output,
                errorMessage = errorMessage,
                savedMessage = savedMessage,
                allowOverwrite = true,
                engine = engine,
                onSaved = { savedMessage = it },
                onError = { errorMessage = it },
                onBusyChange = { b, l -> busy = b; busyLabel = l },
            )
        }
    }
}

private enum class HtmlSourceMode(val label: String) {
    Url("サイト URL"),
    FileOrHtml("HTML 参照 / 入力"),
}

/** HTML ファイルまたは HTTPS サイト URL をマルチページ PDF に変換する画面。 */
@Composable
internal fun HtmlToPdfWorkspace(
    engine: LovePdfEngine,
    onBack: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(HtmlSourceMode.Url) }
    var urlInput by remember { mutableStateOf("") }
    var htmlContent by remember { mutableStateOf("") }
    var pickedHtmlName by remember { mutableStateOf<String?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<PdfTempOutput?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    val htmlPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            busyLabel = "HTML を読み込み中..."
            errorMessage = null
            savedMessage = null
            output = null
            runCatching {
                val (name, _) = engine.queryDisplayNameAndSize(uri)
                val text = HtmlToPdfEngine.readHtmlFromUri(context, uri)
                name to text
            }.onSuccess { (name, text) ->
                pickedHtmlName = name
                htmlContent = text
            }.onFailure {
                errorMessage = it.message ?: "HTML ファイルを開けませんでした"
            }
            busy = false
            busyLabel = ""
        }
    }

    LaunchedEffect(output?.filePath) {
        val path = output?.filePath
        previewBitmap = if (path != null) {
            runCatching { engine.renderLocalPdfPreview(path, 0, maxEdgePx = 880) }.getOrNull()
        } else null
    }

    LovePdfScaffoldList(
        title = LovePdfTool.HtmlToPdf.title,
        onBack = onBack,
        modifier = Modifier.testTag("lovepdf-html-screen"),
    ) {
        item(key = "html-mode") {
            LovePdfGlassSection {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HtmlSourceMode.entries.forEach { m ->
                        LovePdfSelectableTile(
                            label = m.label,
                            selected = mode == m,
                            onClick = { mode = m; errorMessage = null; output = null },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (mode == HtmlSourceMode.Url) {
                    GlassInput(
                        value = urlInput,
                        onValueChange = { urlInput = it; output = null },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lovepdf-html-url-input"),
                        label = { Text("HTTPS URL") },
                        placeholder = { Text("https://example.com") },
                        singleLine = true,
                        trailingIcon = {
                            Row {
                                TextButton(onClick = {
                                    clipboard.getText()?.text?.let { urlInput = it }
                                }) {
                                    Text("貼付")
                                }
                                if (urlInput.isNotEmpty()) {
                                    TextButton(onClick = { urlInput = "" }) {
                                        Text("✕")
                                    }
                                }
                            }
                        },
                    )
                } else {
                    GlassButton(
                        onClick = { htmlPicker.launch(arrayOf("text/html", "application/xhtml+xml", "text/plain")) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text(if (pickedHtmlName == null) "HTML ファイルを参照" else "別の HTML を選ぶ")
                    }
                    pickedHtmlName?.let { name ->
                        Text(
                            text = name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    GlassInput(
                        value = htmlContent,
                        onValueChange = { htmlContent = it; output = null },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .testTag("lovepdf-html-code-input"),
                        label = { Text("HTML ソース") },
                        placeholder = { Text("<html><body><h1>Title</h1>...</body></html>") },
                    )
                }

                GlassButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            busyLabel = "HTML を PDF へ変換中..."
                            errorMessage = null
                            savedMessage = null
                            output = null
                            runCatching {
                                if (mode == HtmlSourceMode.Url) {
                                    HtmlToPdfEngine.convertToPdf(
                                        context = context,
                                        url = urlInput,
                                        suggestedOutputName = "Essential-Web-${System.currentTimeMillis() % 1_000_000}.pdf",
                                    )
                                } else {
                                    val base = pickedHtmlName?.substringBeforeLast('.')?.ifBlank { "Essential-Html" } ?: "Essential-Html"
                                    HtmlToPdfEngine.convertToPdf(
                                        context = context,
                                        rawHtml = htmlContent,
                                        suggestedOutputName = "$base.pdf",
                                    )
                                }
                            }.onSuccess { output = it }
                                .onFailure { errorMessage = it.message ?: "HTML の PDF 化に失敗しました" }
                            busy = false
                            busyLabel = ""
                        }
                    },
                    enabled = !busy && (if (mode == HtmlSourceMode.Url) urlInput.isNotBlank() else htmlContent.isNotBlank()),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lovepdf-html-execute"),
                    shape = RoundedCornerShape(22.dp),
                ) {
                    Text("PDF に変換する", fontWeight = FontWeight.Bold)
                }
            }
        }

        previewBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            item(key = "html-preview") {
                LovePdfGlassSection {
                    Text("プレビュー（1ページ目）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val img = remember(bmp) { bmp.asImageBitmap() }
                    Image(
                        bitmap = img,
                        contentDescription = "HTML PDF プレビュー",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White),
                    )
                }
            }
        }

        item(key = "html-result") {
            LovePdfResultPanel(
                busy = busy,
                busyLabel = busyLabel,
                output = output,
                errorMessage = errorMessage,
                savedMessage = savedMessage,
                allowOverwrite = false,
                engine = engine,
                onSaved = { savedMessage = it },
                onError = { errorMessage = it },
                onBusyChange = { b, l -> busy = b; busyLabel = l },
            )
        }
    }
}
