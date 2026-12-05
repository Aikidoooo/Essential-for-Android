package jp.essential.app.feature.lovepdf

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.GlassOutlinedButton
import jp.essential.app.ui.GlassSwitch
import kotlinx.coroutines.launch

/** 複数 PDF を順番指定で結合する画面。 */
@Composable
internal fun MergePdfWorkspace(
    engine: LovePdfEngine,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<PdfPickedItem>() }
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<PdfTempOutput?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            busyLabel = "PDF を読み込み中..."
            errorMessage = null
            savedMessage = null
            output = null
            for (uri in uris) {
                runCatching { engine.inspectPdfUri(uri) }
                    .onSuccess { items.add(it) }
                    .onFailure { errorMessage = it.message ?: "PDF を読み込めませんでした" }
            }
            busy = false
            busyLabel = ""
        }
    }

    LovePdfScaffoldList(
        title = LovePdfTool.Merge.title,
        onBack = onBack,
        modifier = Modifier.testTag("lovepdf-merge-screen"),
    ) {
        item(key = "merge-actions") {
            LovePdfGlassSection {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassButton(
                        onClick = { picker.launch(arrayOf("application/pdf")) },
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lovepdf-merge-add"),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text(if (items.isEmpty()) "PDF を選択" else "PDF を追加")
                    }
                    if (items.isNotEmpty()) {
                        GlassOutlinedButton(
                            onClick = {
                                items.clear()
                                output = null
                                errorMessage = null
                                savedMessage = null
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Text("クリア")
                        }
                    }
                }
                if (items.isNotEmpty()) {
                    val totalPages = items.sumOf { it.pageCount }
                    val totalBytes = items.sumOf { it.sizeBytes }
                    Text(
                        text = "${items.size} ファイル · 合計 $totalPages ページ · ${LovePdfEngine.formatBytes(totalBytes)}",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (items.isNotEmpty()) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                ReorderableFileRow(
                    index = index,
                    totalCount = items.size,
                    title = item.name,
                    subtitle = "${item.pageCount} ページ · ${LovePdfEngine.formatBytes(item.sizeBytes)}",
                    thumbnail = item.thumbnail,
                    onMoveUp = {
                        if (index > 0) {
                            val moved = items.removeAt(index)
                            items.add(index - 1, moved)
                            output = null
                        }
                    },
                    onMoveDown = {
                        if (index < items.lastIndex) {
                            val moved = items.removeAt(index)
                            items.add(index + 1, moved)
                            output = null
                        }
                    },
                    onSwapOffset = { delta ->
                        val target = (index + delta).coerceIn(0, items.lastIndex)
                        if (target != index) {
                            val moved = items.removeAt(index)
                            items.add(target, moved)
                            output = null
                        }
                    },
                    onRemove = {
                        items.removeAt(index)
                        output = null
                    },
                )
            }

            item(key = "merge-run") {
                GlassButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            busyLabel = "PDF を結合中..."
                            errorMessage = null
                            savedMessage = null
                            output = null
                            runCatching { engine.mergePdfs(items.toList()) }
                                .onSuccess { output = it }
                                .onFailure { errorMessage = it.message ?: "結合に失敗しました" }
                            busy = false
                            busyLabel = ""
                        }
                    },
                    enabled = items.size >= 2 && !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lovepdf-merge-execute"),
                    shape = RoundedCornerShape(22.dp),
                ) {
                    Text(
                        text = if (items.size < 2) "2 つ以上の PDF を選択してください" else "この順番で結合する",
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        item(key = "merge-result") {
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

/** 複数画像を順番指定で 1 つの PDF へ結合する画面。 */
@Composable
internal fun ImagesToPdfWorkspace(
    engine: LovePdfEngine,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<ImagePickedItem>() }
    var pageSize by remember { mutableStateOf(ImageToPdfPageSize.A4Auto) }
    var margin by remember { mutableStateOf(ImageToPdfMargin.Standard) }
    var highQuality by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<PdfTempOutput?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    fun handlePickedImageUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            busy = true
            busyLabel = "画像を読み込み中..."
            errorMessage = null
            savedMessage = null
            output = null
            for (uri in uris) {
                runCatching { engine.inspectImageUri(uri) }
                    .onSuccess { items.add(it) }
                    .onFailure { errorMessage = it.message ?: "画像を読み込めませんでした" }
            }
            busy = false
            busyLabel = ""
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50),
    ) { uris: List<Uri> ->
        handlePickedImageUris(uris)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        handlePickedImageUris(uris)
    }

    LovePdfScaffoldList(
        title = LovePdfTool.ImagesToPdf.title,
        onBack = onBack,
        modifier = Modifier.testTag("lovepdf-images-screen"),
    ) {
        item(key = "images-actions") {
            LovePdfGlassSection {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassButton(
                        onClick = {
                            mediaPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lovepdf-images-add"),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text(if (items.isEmpty()) "写真を選択" else "写真を追加")
                    }
                    GlassOutlinedButton(
                        onClick = { filePicker.launch(arrayOf("image/*")) },
                        enabled = !busy,
                        modifier = Modifier.testTag("lovepdf-images-add-files"),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text("ファイル")
                    }
                    if (items.isNotEmpty()) {
                        GlassOutlinedButton(
                            onClick = {
                                items.clear()
                                output = null
                                errorMessage = null
                                savedMessage = null
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Text("クリア")
                        }
                    }
                }
                if (items.isNotEmpty()) {
                    Text(
                        text = "${items.size} 枚選択中",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item(key = "images-options") {
            LovePdfGlassSection {
                Text("ページ設定", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ImageToPdfPageSize.entries.forEach { sizeOption ->
                        LovePdfSelectableTile(
                            label = sizeOption.label,
                            selected = pageSize == sizeOption,
                            onClick = { pageSize = sizeOption; output = null },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ImageToPdfMargin.entries.forEach { marginOption ->
                        LovePdfSelectableTile(
                            label = marginOption.label,
                            selected = margin == marginOption,
                            onClick = { margin = marginOption; output = null },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("高画質（長辺 2400px）", style = MaterialTheme.typography.bodyMedium)
                    GlassSwitch(checked = highQuality, onCheckedChange = { highQuality = it; output = null })
                }
            }
        }

        if (items.isNotEmpty()) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                ReorderableFileRow(
                    index = index,
                    totalCount = items.size,
                    title = item.name,
                    subtitle = "${item.width} × ${item.height}",
                    thumbnail = item.thumbnail,
                    onMoveUp = {
                        if (index > 0) {
                            val moved = items.removeAt(index)
                            items.add(index - 1, moved)
                            output = null
                        }
                    },
                    onMoveDown = {
                        if (index < items.lastIndex) {
                            val moved = items.removeAt(index)
                            items.add(index + 1, moved)
                            output = null
                        }
                    },
                    onSwapOffset = { delta ->
                        val target = (index + delta).coerceIn(0, items.lastIndex)
                        if (target != index) {
                            val moved = items.removeAt(index)
                            items.add(target, moved)
                            output = null
                        }
                    },
                    onRemove = {
                        items.removeAt(index)
                        output = null
                    },
                )
            }

            item(key = "images-execute") {
                GlassButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            busyLabel = "PDF を作成中..."
                            errorMessage = null
                            savedMessage = null
                            output = null
                            runCatching { engine.imagesToPdf(items.toList(), pageSize, margin, highQuality) }
                                .onSuccess { output = it }
                                .onFailure { errorMessage = it.message ?: "PDF 化に失敗しました" }
                            busy = false
                            busyLabel = ""
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lovepdf-images-execute"),
                    shape = RoundedCornerShape(22.dp),
                ) {
                    Text("PDF に変換する", fontWeight = FontWeight.Bold)
                }
            }
        }

        item(key = "images-result") {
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
