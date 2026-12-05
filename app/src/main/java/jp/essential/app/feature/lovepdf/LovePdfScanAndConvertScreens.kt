package jp.essential.app.feature.lovepdf

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import jp.essential.app.ui.GlassBackButton
import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.GlassFeatureTitle
import jp.essential.app.ui.GlassInput
import jp.essential.app.ui.GlassOutlinedButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.min

/**
 * PDF Scan Pro ワークスペース。
 * カメラ撮影または写真選択 → 四隅透視補正 → 文字打ち直し＆表・図形ベクター化＆イラスト切り抜き PDF 生成。
 */
@Composable
internal fun PdfScanProWorkspace(
    engine: LovePdfEngine,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var cameraMode by remember { mutableStateOf(false) }
    var permissionGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var pendingSourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cropQuad by remember { mutableStateOf(NormalizedQuad()) }
    val scannedPages = remember { mutableStateListOf<ScannedDocumentPage>() }
    var previewIndex by remember { mutableIntStateOf(0) }
    var showOriginalSource by remember { mutableStateOf(false) }
    var renderedPdfPreview by remember { mutableStateOf<Bitmap?>(null) }
    var editingLinePair by remember { mutableStateOf<Pair<String, ScannedTextLine>?>(null) }
    var editingLineText by remember { mutableStateOf("") }

    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<PdfTempOutput?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionGranted = granted
        if (granted) cameraMode = true
        else errorMessage = "カメラ撮影にはカメラ権限が必要です"
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            busyLabel = "文書画像を読み込み中..."
            errorMessage = null
            savedMessage = null
            runCatching {
                val bmp = PdfScanProEngine.decodeCorrectedSourceBitmap(context, uri, maxEdgePx = 2400)
                val quad = withContext(Dispatchers.Default) { PdfScanProEngine.detectDocumentQuad(bmp) }
                bmp to quad
            }.onSuccess { (bmp, quad) ->
                pendingSourceBitmap?.takeIf { !it.isRecycled }?.recycle()
                pendingSourceBitmap = bmp
                cropQuad = quad
            }.onFailure {
                errorMessage = it.message ?: "画像を読み込めませんでした"
            }
            busy = false
            busyLabel = ""
        }
    }

    suspend fun rebuildPdfFromScannedPages() {
        if (scannedPages.isEmpty()) {
            output = null
            renderedPdfPreview = null
            return
        }
        val outFile = File(context.cacheDir, "Essential-ScanPro-${UUID.randomUUID()}.pdf")
        PdfScanProEngine.renderScannedPagesToPdf(scannedPages.toList(), outFile)
        val previewBmp = engine.renderLocalPdfPreview(outFile.absolutePath, previewIndex.coerceIn(0, scannedPages.lastIndex), maxEdgePx = 960)
        renderedPdfPreview = previewBmp
        output = PdfTempOutput(
            filePath = outFile.absolutePath,
            suggestedName = "Essential-ScanPro-${System.currentTimeMillis() % 1_000_000}.pdf",
            mimeType = "application/pdf",
            pageCount = scannedPages.size,
            sizeBytes = outFile.length(),
        )
    }

    LaunchedEffect(scannedPages.size, previewIndex) {
        if (scannedPages.isNotEmpty() && output != null) {
            renderedPdfPreview = runCatching {
                engine.renderLocalPdfPreview(output!!.filePath, previewIndex.coerceIn(0, scannedPages.lastIndex), maxEdgePx = 960)
            }.getOrNull()
        }
    }

    if (cameraMode) {
        BackHandler { cameraMode = false }
        ScanProCameraCaptureView(
            onCapturedFile = { capturedFile ->
                cameraMode = false
                scope.launch {
                    busy = true
                    busyLabel = "撮影画像を解析準備中..."
                    errorMessage = null
                    runCatching {
                        val uri = Uri.fromFile(capturedFile)
                        val bmp = PdfScanProEngine.decodeCorrectedSourceBitmap(context, uri, maxEdgePx = 2400)
                        val quad = withContext(Dispatchers.Default) { PdfScanProEngine.detectDocumentQuad(bmp) }
                        capturedFile.delete()
                        bmp to quad
                    }.onSuccess { (bmp, quad) ->
                        pendingSourceBitmap?.takeIf { !it.isRecycled }?.recycle()
                        pendingSourceBitmap = bmp
                        cropQuad = quad
                    }.onFailure {
                        capturedFile.delete()
                        errorMessage = it.message ?: "撮影画像の読み込みに失敗しました"
                    }
                    busy = false
                    busyLabel = ""
                }
            },
            onClose = { cameraMode = false },
        )
        return
    }

    LovePdfScaffoldList(
        title = LovePdfTool.ScanPro.title,
        onBack = onBack,
        modifier = Modifier.testTag("lovepdf-scanpro-screen"),
    ) {
        item(key = "scan-capture-actions") {
            LovePdfGlassSection {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassButton(
                        onClick = {
                            errorMessage = null
                            if (permissionGranted) cameraMode = true
                            else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lovepdf-scanpro-camera"),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text("カメラで撮影", fontWeight = FontWeight.Bold)
                    }
                    GlassOutlinedButton(
                        onClick = { photoPicker.launch(arrayOf("image/*")) },
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lovepdf-scanpro-pick-photo"),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text("写真を選択")
                    }
                }
            }
        }

        pendingSourceBitmap?.takeIf { !it.isRecycled }?.let { srcBmp ->
            item(key = "scan-crop-editor") {
                LovePdfGlassSection {
                    Text("範囲・傾き調整", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    QuadCropEditor(
                        bitmap = srcBmp,
                        quad = cropQuad,
                        onQuadChange = { cropQuad = it },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassOutlinedButton(
                            onClick = {
                                srcBmp.recycle()
                                pendingSourceBitmap = null
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Text("破棄")
                        }
                        GlassButton(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    busyLabel = "レイアウト・文字・図表をデータ化中..."
                                    errorMessage = null
                                    savedMessage = null
                                    runCatching {
                                        val warped = withContext(Dispatchers.Default) {
                                            PdfScanProEngine.warpDocumentPerspective(srcBmp, cropQuad)
                                        }
                                        val reconstructed = PdfScanProEngine.analyzeAndReconstruct(warped)
                                        scannedPages.add(reconstructed)
                                        previewIndex = scannedPages.lastIndex
                                        rebuildPdfFromScannedPages()
                                    }.onSuccess {
                                        srcBmp.recycle()
                                        pendingSourceBitmap = null
                                    }.onFailure {
                                        errorMessage = it.message ?: "文書データ化に失敗しました"
                                    }
                                    busy = false
                                    busyLabel = ""
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier
                                .weight(1.4f)
                                .testTag("lovepdf-scanpro-reconstruct"),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Text("データ化してPDF化", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (scannedPages.isNotEmpty()) {
            val activeIdx = previewIndex.coerceIn(0, scannedPages.lastIndex)
            val activePage = scannedPages[activeIdx]

            item(key = "scan-preview-card") {
                LovePdfGlassSection {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "ページ ${activeIdx + 1} / ${scannedPages.size}",
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            LovePdfSelectableTile(
                                label = if (showOriginalSource) "データ化PDF" else "元補正画像",
                                selected = showOriginalSource,
                                onClick = { showOriginalSource = !showOriginalSource },
                            )
                        }
                    }

                    val displayBmp = if (showOriginalSource) activePage.correctedPreview else (renderedPdfPreview ?: activePage.correctedPreview)
                    if (!displayBmp.isRecycled) {
                        val img = remember(displayBmp) { displayBmp.asImageBitmap() }
                        Image(
                            bitmap = img,
                            contentDescription = "スキャンデータ化プレビュー",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(320.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White),
                        )
                    }

                    val totalLines = activePage.blocks.sumOf { it.lines.size }
                    Text(
                        text = "テキスト $totalLines 行 · 表 ${activePage.tables.size} · 罫線 ${activePage.lines.size} · 切抜図版 ${activePage.graphics.size}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (scannedPages.size > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            GlassOutlinedButton(
                                onClick = { if (previewIndex > 0) previewIndex-- },
                                enabled = previewIndex > 0,
                                shape = RoundedCornerShape(16.dp),
                            ) { Text("前ページ") }
                            GlassOutlinedButton(
                                onClick = {
                                    scope.launch {
                                        scannedPages.removeAt(activeIdx)
                                        previewIndex = (activeIdx - 1).coerceAtLeast(0)
                                        rebuildPdfFromScannedPages()
                                    }
                                },
                                shape = RoundedCornerShape(16.dp),
                            ) { Text("このページ削除") }
                            GlassOutlinedButton(
                                onClick = { if (previewIndex < scannedPages.lastIndex) previewIndex++ },
                                enabled = previewIndex < scannedPages.lastIndex,
                                shape = RoundedCornerShape(16.dp),
                            ) { Text("次ページ") }
                        }
                    }
                }
            }

            // 認識テキストの微修正セクション
            val allLines = activePage.blocks.flatMap { block -> block.lines.map { block.id to it } }
            if (allLines.isNotEmpty()) {
                item(key = "scan-text-header") {
                    LovePdfGlassSection {
                        Text("打ち直しテキスト（タップで修正）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        editingLinePair?.let { (blockId, targetLine) ->
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                GlassInput(
                                    value = editingLineText,
                                    onValueChange = { editingLineText = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("文字を修正") },
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    GlassOutlinedButton(
                                        onClick = { editingLinePair = null },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(16.dp),
                                    ) { Text("キャンセル") }
                                    GlassButton(
                                        onClick = {
                                            val updatedBlocks = activePage.blocks.map { blk ->
                                                if (blk.id != blockId) blk
                                                else blk.copy(
                                                    lines = blk.lines.map { ln ->
                                                        if (ln.id == targetLine.id) ln.copy(text = editingLineText) else ln
                                                    },
                                                )
                                            }
                                            scannedPages[activeIdx] = activePage.copy(blocks = updatedBlocks)
                                            editingLinePair = null
                                            scope.launch {
                                                busy = true
                                                busyLabel = "修正を PDF に反映中..."
                                                runCatching { rebuildPdfFromScannedPages() }
                                                    .onFailure { errorMessage = it.message }
                                                busy = false
                                                busyLabel = ""
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(16.dp),
                                    ) { Text("反映") }
                                }
                            }
                        }
                    }
                }

                itemsIndexed(allLines.take(40), key = { _, pair -> pair.second.id }) { _, (blockId, line) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f))
                            .clickable {
                                editingLinePair = blockId to line
                                editingLineText = line.text
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = line.text,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (line.isBold) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${line.fontSizePt.toInt()}pt",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item(key = "scan-result") {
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

/** 4隅ハンドルをドラッグして文書領域をリアルタイム調整できるビュー。 */
@Composable
private fun QuadCropEditor(
    bitmap: Bitmap,
    quad: NormalizedQuad,
    onQuadChange: (NormalizedQuad) -> Unit,
) {
    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 28.dp.toPx() }
    var activeHandle by remember { mutableIntStateOf(-1) } // 0:TL, 1:TR, 2:BR, 3:BL
    val aspect = (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.45f, 1.8f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black),
    ) {
        val img = remember(bitmap) { bitmap.asImageBitmap() }
        Image(
            bitmap = img,
            contentDescription = "スキャン対象",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(quad) {
                    detectDragGestures(
                        onDragStart = { pos ->
                            val pts = listOf(
                                Offset(quad.topLeftX * size.width, quad.topLeftY * size.height),
                                Offset(quad.topRightX * size.width, quad.topRightY * size.height),
                                Offset(quad.bottomRightX * size.width, quad.bottomRightY * size.height),
                                Offset(quad.bottomLeftX * size.width, quad.bottomLeftY * size.height),
                            )
                            activeHandle = pts.indices
                                .minByOrNull { hypot(pts[it].x - pos.x, pts[it].y - pos.y) }
                                ?.takeIf { hypot(pts[it].x - pos.x, pts[it].y - pos.y) <= hitRadiusPx * 1.6f }
                                ?: -1
                        },
                        onDragEnd = { activeHandle = -1 },
                        onDragCancel = { activeHandle = -1 },
                        onDrag = { change, dragAmount ->
                            if (activeHandle < 0) return@detectDragGestures
                            change.consume()
                            val dx = dragAmount.x / size.width.coerceAtLeast(1)
                            val dy = dragAmount.y / size.height.coerceAtLeast(1)
                            val updated = when (activeHandle) {
                                0 -> quad.copy(
                                    topLeftX = (quad.topLeftX + dx).coerceIn(0f, quad.topRightX - 0.1f),
                                    topLeftY = (quad.topLeftY + dy).coerceIn(0f, quad.bottomLeftY - 0.1f),
                                )
                                1 -> quad.copy(
                                    topRightX = (quad.topRightX + dx).coerceIn(quad.topLeftX + 0.1f, 1f),
                                    topRightY = (quad.topRightY + dy).coerceIn(0f, quad.bottomRightY - 0.1f),
                                )
                                2 -> quad.copy(
                                    bottomRightX = (quad.bottomRightX + dx).coerceIn(quad.bottomLeftX + 0.1f, 1f),
                                    bottomRightY = (quad.bottomRightY + dy).coerceIn(quad.topRightY + 0.1f, 1f),
                                )
                                else -> quad.copy(
                                    bottomLeftX = (quad.bottomLeftX + dx).coerceIn(0f, quad.bottomRightX - 0.1f),
                                    bottomLeftY = (quad.bottomLeftY + dy).coerceIn(quad.topLeftY + 0.1f, 1f),
                                )
                            }
                            onQuadChange(updated)
                        },
                    )
                },
        ) {
            val tl = Offset(quad.topLeftX * size.width, quad.topLeftY * size.height)
            val tr = Offset(quad.topRightX * size.width, quad.topRightY * size.height)
            val br = Offset(quad.bottomRightX * size.width, quad.bottomRightY * size.height)
            val bl = Offset(quad.bottomLeftX * size.width, quad.bottomLeftY * size.height)

            val quadPath = Path().apply {
                moveTo(tl.x, tl.y)
                lineTo(tr.x, tr.y)
                lineTo(br.x, br.y)
                lineTo(bl.x, bl.y)
                close()
            }
            drawPath(quadPath, LovePdfAccent.copy(alpha = 0.14f))
            drawPath(
                quadPath,
                LovePdfAccent,
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            listOf(tl, tr, br, bl).forEach { pt ->
                drawCircle(Color.White, radius = 9.dp.toPx(), center = pt)
                drawCircle(LovePdfAccent, radius = 6.dp.toPx(), center = pt)
            }
        }
    }
}

/** PDF Scan Pro 内蔵 CameraX 撮影画面。 */
@Composable
private fun ScanProCameraCaptureView(
    onCapturedFile: (File) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var taking by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                factory = { ctx ->
                    val previewView = PreviewView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                    val future = ProcessCameraProvider.getInstance(ctx)
                    future.addListener(
                        {
                            val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }
                            val imageCapture = ImageCapture.Builder()
                                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                                .build()
                            runCatching {
                                provider.unbindAll()
                                provider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    imageCapture,
                                )
                                capture = imageCapture
                            }
                        },
                        ContextCompat.getMainExecutor(ctx),
                    )
                    previewView
                },
                modifier = Modifier.fillMaxSize(),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassBackButton(onClick = onClose)
                GlassFeatureTitle("文書を撮影")
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 32.dp)
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = if (taking) 0.45f else 0.92f))
                    .clickable(enabled = !taking && capture != null) {
                        val cap = capture ?: return@clickable
                        taking = true
                        val file = File(context.cacheDir, "Essential-cam-${UUID.randomUUID()}.jpg")
                        val options = ImageCapture.OutputFileOptions.Builder(file).build()
                        cap.takePicture(
                            options,
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                    taking = false
                                    onCapturedFile(file)
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    taking = false
                                    file.delete()
                                }
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(CircleShape)
                        .background(LovePdfAccent),
                )
            }
        }
    }
}

/** PDF ⇄ Word (.docx) / PowerPoint (.pptx) / Excel (.xlsx) / JPEG 相互変換ワークスペース。 */
@Composable
internal fun PdfConvertWorkspace(
    engine: LovePdfEngine,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var direction by remember { mutableStateOf(PdfConvertDirection.PdfToOther) }
    var format by remember { mutableStateOf(PdfConvertFormat.Word) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var pickedName by remember { mutableStateOf<String?>(null) }
    var pickedSize by remember { mutableLongStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var output by remember { mutableStateOf<PdfTempOutput?>(null) }
    var jpegSummary by remember { mutableStateOf<PdfMultiSaveSummary?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var savedMessage by remember { mutableStateOf<String?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val (name, size) = engine.queryDisplayNameAndSize(uri)
            pickedUri = uri
            pickedName = name
            pickedSize = size
            output = null
            jpegSummary = null
            errorMessage = null
            savedMessage = null
        }
    }

    LovePdfScaffoldList(
        title = LovePdfTool.Convert.title,
        onBack = onBack,
        modifier = Modifier.testTag("lovepdf-convert-screen"),
    ) {
        item(key = "convert-direction") {
            LovePdfGlassSection {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PdfConvertDirection.entries.forEach { dir ->
                        LovePdfSelectableTile(
                            label = dir.label,
                            selected = direction == dir,
                            onClick = {
                                direction = dir
                                pickedUri = null
                                pickedName = null
                                output = null
                                jpegSummary = null
                                errorMessage = null
                                savedMessage = null
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Text("形式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfConvertFormat.entries.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            pair.forEach { fmt ->
                                LovePdfSelectableTile(
                                    label = fmt.label,
                                    selected = format == fmt,
                                    onClick = {
                                        format = fmt
                                        if (direction == PdfConvertDirection.OtherToPdf) {
                                            pickedUri = null
                                            pickedName = null
                                        }
                                        output = null
                                        jpegSummary = null
                                        errorMessage = null
                                        savedMessage = null
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "convert-pick") {
            LovePdfGlassSection {
                val pickLabel = if (direction == PdfConvertDirection.PdfToOther) {
                    if (pickedName == null) "PDF を選択" else "別の PDF を選ぶ"
                } else {
                    if (pickedName == null) "${format.label} を選択" else "別のファイルを選ぶ"
                }
                GlassButton(
                    onClick = {
                        val mimes = if (direction == PdfConvertDirection.PdfToOther) {
                            arrayOf("application/pdf")
                        } else if (format == PdfConvertFormat.Jpeg) {
                            arrayOf("image/jpeg", "image/*")
                        } else {
                            arrayOf(format.mimeType, "application/zip", "application/octet-stream", "*/*")
                        }
                        filePicker.launch(mimes)
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lovepdf-convert-pick"),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Text(pickLabel)
                }

                pickedName?.let { name ->
                    Text(
                        text = if (pickedSize > 0L) "$name · ${LovePdfEngine.formatBytes(pickedSize)}" else name,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (pickedUri != null) {
                    GlassButton(
                        onClick = {
                            val uri = pickedUri ?: return@GlassButton
                            val name = pickedName ?: "Essential-file"
                            scope.launch {
                                busy = true
                                busyLabel = if (direction == PdfConvertDirection.PdfToOther) {
                                    "PDF を ${format.label} へ変換中..."
                                } else {
                                    "${format.label} を PDF へ変換中..."
                                }
                                errorMessage = null
                                savedMessage = null
                                output = null
                                jpegSummary = null
                                runCatching {
                                    if (direction == PdfConvertDirection.PdfToOther) {
                                        if (format == PdfConvertFormat.Jpeg) {
                                            jpegSummary = engine.convertPdfToJpegAndSaveAll(uri, name)
                                        } else {
                                            output = engine.convertPdfToOoxml(uri, name, format)
                                        }
                                    } else {
                                        output = engine.convertOtherToPdf(uri, name, format)
                                    }
                                }.onFailure {
                                    errorMessage = it.message ?: "変換に失敗しました"
                                }
                                busy = false
                                busyLabel = ""
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lovepdf-convert-execute"),
                        shape = RoundedCornerShape(22.dp),
                    ) {
                        Text("変換を実行する", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        jpegSummary?.let { summary ->
            item(key = "convert-jpeg-summary") {
                LovePdfGlassSection {
                    Text(
                        text = "${summary.savedDisplayNames.size} 枚を Downloads/Essential に保存しました",
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "合計 ${LovePdfEngine.formatBytes(summary.totalBytes)}",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    summary.savedDisplayNames.take(6).forEach { fname ->
                        Text(fname, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item(key = "convert-result") {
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
