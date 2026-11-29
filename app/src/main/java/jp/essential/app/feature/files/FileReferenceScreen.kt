package jp.essential.app.feature.files

import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.elasticListEdges

import jp.essential.app.ui.FeatureHeader
import jp.essential.app.ui.GlassFeatureTitle

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import jp.essential.app.ui.liquidGlass
import jp.essential.app.ui.readableGlassCard
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import jp.essential.app.ui.progressiveItem
import jp.essential.app.ui.GlassSlider
import jp.essential.app.ui.EssentialMediaPickerContract
import android.widget.VideoView
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.ViewOutlineProvider

private enum class FileBatchOperation(val title: String, val runnableInBatch: Boolean = true) {
    Compress("圧縮"),
    ImageUpscale("画像高画質化"),
    BackgroundRemoval("背景透過"),
    VideoExtension("拡張子を変更"),
    DolbyVisionConversion("Dolby Vision 変換"),
    FrameExtraction("フレーム切り取り"),
    MakeGif("GIF化"),
    AudioKey("キー変更"),
    AudioTrim("音声切り取り", runnableInBatch = false),
    AudioMixer("ボーカル・楽器ミキサー", runnableInBatch = false),
}

@Composable
fun FileReferenceScreen(initialFile: ReferencedFile? = null, onBack: () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        FileReferenceContent(initialFile, onBack)
    }
}

@Composable
private fun FileReferenceContent(initialFile: ReferencedFile?, onBack: () -> Unit) {
    val context = LocalContext.current
    val engine = remember(context) { MediaFileEngine(context.applicationContext) }
    val editor = remember(context) { MediaEditEngine(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var referencedFile by remember { mutableStateOf<ReferencedFile?>(initialFile) }
    var frameEditorFile by remember { mutableStateOf<ReferencedFile?>(null) }
    var selectedOperations by remember(referencedFile?.uri) { mutableStateOf(emptySet<FileBatchOperation>()) }

    var targetMegabytes by remember { mutableIntStateOf(20) }
    var upscaleMode by remember { mutableStateOf(UpscaleMode.entries.first()) }
    var audioKey by remember { mutableIntStateOf(0) }
    var gifPreset by remember { mutableStateOf(GifPreset.Standard) }
    var videoFormat by rememberSaveable { mutableStateOf(VideoContainerFormat.MP4) }
    var frameExtractMillis by remember(referencedFile?.uri) { mutableLongStateOf(0L) }
    LaunchedEffect(referencedFile?.uri) {
        videoFormat = VideoContainerFormat.MP4
        frameExtractMillis = 0L
    }
    var processingLabel by remember { mutableStateOf<String?>(null) }
    var resultMessage by remember { mutableStateOf<String?>(null) }

    var editorMode by remember { mutableStateOf<MediaEditorMode?>(null) }
    if (editorMode != null && referencedFile != null) {
        MediaEditorScreen(referencedFile!!, editorMode!!, onBack = { editorMode = null })
        return
    }
    frameEditorFile?.let { file ->
        FrameExtractionScreen(
            file = file,
            engine = engine,
            onBack = { frameEditorFile = null },
        )
        return
    }

    fun toggleOperation(operation: FileBatchOperation) {
        selectedOperations = if (operation in selectedOperations) {
            selectedOperations - operation
        } else {
            selectedOperations + operation
        }
    }

    val availableOperations = when (referencedFile?.type) {
        ReferencedMediaType.Image -> listOf(
            FileBatchOperation.Compress,
            FileBatchOperation.ImageUpscale,
            FileBatchOperation.BackgroundRemoval,
        )
        ReferencedMediaType.Video -> listOf(
            FileBatchOperation.Compress,
            FileBatchOperation.VideoExtension,
            FileBatchOperation.DolbyVisionConversion,
            FileBatchOperation.FrameExtraction,
            FileBatchOperation.MakeGif,
            FileBatchOperation.AudioTrim,
            FileBatchOperation.AudioMixer,
        )
        ReferencedMediaType.Audio -> listOf(
            FileBatchOperation.Compress,
            FileBatchOperation.AudioKey,
            FileBatchOperation.AudioTrim,
            FileBatchOperation.AudioMixer,
        )
        null -> emptyList()
    }
    val mixerExclusiveActive = FileBatchOperation.AudioMixer in selectedOperations
    val runnableSelected = if (mixerExclusiveActive) {
        emptyList()
    } else {
        availableOperations.filter { it in selectedOperations && it.runnableInBatch }
    }

    fun executeSelectedBatch(file: ReferencedFile) {
        if (processingLabel != null || runnableSelected.isEmpty()) return
        val targets = runnableSelected
        val snapshotMegabytes = targetMegabytes
        val snapshotUpscale = upscaleMode
        val snapshotFormat = videoFormat
        val snapshotFrameMillis = frameExtractMillis
        val snapshotGif = gifPreset
        val snapshotKey = audioKey
        scope.launch {
            resultMessage = null
            val savedNames = mutableListOf<String>()
            var failureMessage: String? = null
            for (op in targets) {
                processingLabel = op.title
                val outcome = runCatching {
                    when (op) {
                        FileBatchOperation.Compress -> engine.compress(file, snapshotMegabytes)
                        FileBatchOperation.ImageUpscale -> editor.upscale(file, snapshotUpscale) { stage, _ ->
                            processingLabel = stage
                        }
                        FileBatchOperation.BackgroundRemoval -> engine.removeBackground(file) { value ->
                            processingLabel = if (value == 1f) op.title else "${op.title}（準備中）"
                        }
                        FileBatchOperation.VideoExtension -> engine.convertVideoExtension(file, snapshotFormat)
                        FileBatchOperation.DolbyVisionConversion -> engine.convertDolbyVisionToStandard(file, snapshotFormat)
                        FileBatchOperation.FrameExtraction -> engine.extractFrame(file, snapshotFrameMillis)
                        FileBatchOperation.MakeGif -> engine.makeGif(file, snapshotGif)
                        FileBatchOperation.AudioKey -> engine.changeAudioKey(file, snapshotKey)
                        FileBatchOperation.AudioTrim, FileBatchOperation.AudioMixer -> error("専用画面から実行してください")
                    }
                }
                if (outcome.isSuccess) {
                    savedNames += outcome.getOrThrow()
                } else {
                    failureMessage = outcome.exceptionOrNull()?.message ?: "${op.title} に失敗しました"
                    break
                }
            }
            processingLabel = null
            resultMessage = when {
                failureMessage != null && savedNames.isNotEmpty() ->
                    "${savedNames.joinToString(", ")} を保存（中断: $failureMessage）"
                failureMessage != null -> failureMessage
                else -> "${savedNames.joinToString(", ")} をDownload/Essentialへ保存しました"
            }
        }
    }

    val picker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri != null) scope.launch {
            try {
                referencedFile = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    // 永続権限を返すプロバイダーの場合だけ、次回以降の読込権限を維持する。
                    runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    engine.inspect(uri)
                }
                resultMessage = null
            } catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: Exception) { resultMessage = error.message ?: "ファイルを参照できませんでした" }
        }
    }
    val density = LocalDensity.current
    val topSafePadding = maxOf(32.dp, with(density) {
        maxOf(
            WindowInsets.safeDrawing.getTop(this),
            WindowInsets.statusBars.getTop(this),
            WindowInsets.displayCutout.getTop(this),
        ).toDp()
    })
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topSafePadding)
            .consumeWindowInsets(PaddingValues(top = topSafePadding)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .testTag("fixed-feature-header"),
        ) {
            FileTopBar(
                onBack = onBack,
                canChangeFile = referencedFile != null,
                changeEnabled = processingLabel == null,
                onChangeFile = { picker.launch(arrayOf("image/*", "video/*", "audio/*")) },
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
        ) {
            LazyColumn(
                overscrollEffect = null,
                modifier = Modifier
                    .elasticListEdges()
                    .fillMaxSize()
                    .testTag("file-reference-list"),
                contentPadding = PaddingValues(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                var motionIndex = 0
                referencedFile?.let { file ->
                    progressiveItem(motionIndex++) { MediaFilePreview(file) }
                }
        if (referencedFile == null) {
            progressiveItem(motionIndex++) {
                Box(Modifier.fillMaxWidth().height(176.dp).liquidGlass(RoundedCornerShape(24.dp))
                    .drawWithCache {
                        val stroke = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx())))
                        onDrawWithContent {
                            drawContent()
                            drawRoundRect(Color.White.copy(alpha = .35f), cornerRadius = CornerRadius(24.dp.toPx()), style = stroke)
                        }
                    }.clickable(enabled = processingLabel == null) { picker.launch(arrayOf("image/*", "video/*", "audio/*")) }, contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(54.dp).liquidGlass(CircleShape), contentAlignment = Alignment.Center) { Text("↑", style = MaterialTheme.typography.headlineLarge) }
                        Text("ファイルを参照", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        referencedFile?.let { file ->
            val otherToolsEnabled = processingLabel == null && !mixerExclusiveActive
            progressiveItem(motionIndex++) {
                SelectableToolCard(
                    title = FileBatchOperation.Compress.title,
                    checked = FileBatchOperation.Compress in selectedOperations,
                    enabled = otherToolsEnabled,
                    dimmed = mixerExclusiveActive,
                    tag = "file-tool-compress",
                    onToggle = { toggleOperation(FileBatchOperation.Compress) },
                ) {
                    OptionButtons(
                        values = listOf(20, 50, 100, 500),
                        selected = targetMegabytes,
                        label = { "${it}MB以下" },
                        onSelected = { targetMegabytes = it },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${targetMegabytes}MB以下", fontWeight = FontWeight.SemiBold)
                        EditableSliderNumberField(
                            value = targetMegabytes.toString(),
                            unit = "MB",
                            enabled = otherToolsEnabled,
                            testTag = "file-compress-number-input",
                            onCommit = { raw ->
                                raw.toIntOrNull()?.let { targetMegabytes = it.coerceIn(1, 500) }
                            },
                        )
                    }
                    GlassSlider(
                        value = targetMegabytes.toFloat(),
                        onValueChange = { targetMegabytes = it.toInt().coerceIn(1, 500) },
                        valueRange = 1f..500f,
                        enabled = otherToolsEnabled,
                    )
                }
            }
            when (file.type) {
                ReferencedMediaType.Image -> {
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.ImageUpscale.title,
                            checked = FileBatchOperation.ImageUpscale in selectedOperations,
                            enabled = otherToolsEnabled,
                            dimmed = mixerExclusiveActive,
                            tag = "file-tool-upscale",
                            onToggle = { toggleOperation(FileBatchOperation.ImageUpscale) },
                        ) {
                            OptionButtons(UpscaleMode.entries.toList(), upscaleMode, { it.label }) { upscaleMode = it }
                            GlassMediaButton(
                                label = "詳細画面を開く",
                                enabled = otherToolsEnabled,
                                modifier = Modifier.testTag("file-open-image-editor"),
                            ) { editorMode = MediaEditorMode.Image }
                        }
                    }
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.BackgroundRemoval.title,
                            checked = FileBatchOperation.BackgroundRemoval in selectedOperations,
                            enabled = otherToolsEnabled,
                            dimmed = mixerExclusiveActive,
                            tag = "file-tool-background-removal",
                            onToggle = { toggleOperation(FileBatchOperation.BackgroundRemoval) },
                        )
                    }
                }
                ReferencedMediaType.Video -> {
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.VideoExtension.title,
                            checked = FileBatchOperation.VideoExtension in selectedOperations,
                            enabled = otherToolsEnabled,
                            dimmed = mixerExclusiveActive,
                            tag = "file-tool-video-extension",
                            onToggle = { toggleOperation(FileBatchOperation.VideoExtension) },
                        ) {
                            OptionButtons(
                                values = VideoContainerFormat.entries,
                                selected = videoFormat,
                                label = { it.label },
                                columns = 4,
                            ) { videoFormat = it }
                        }
                    }
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.DolbyVisionConversion.title,
                            checked = FileBatchOperation.DolbyVisionConversion in selectedOperations,
                            enabled = otherToolsEnabled,
                            dimmed = mixerExclusiveActive,
                            tag = "file-tool-dolby-vision",
                            onToggle = { toggleOperation(FileBatchOperation.DolbyVisionConversion) },
                        ) {
                            val dvTargetFormat = if (videoFormat.isAudioOnly) VideoContainerFormat.MP4 else videoFormat
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (file.isDolbyVision) "Dolby Vision 検出" else "Dolby Vision 未使用",
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (file.isDolbyVision) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    dvTargetFormat.label,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.FrameExtraction.title,
                            checked = FileBatchOperation.FrameExtraction in selectedOperations,
                            enabled = otherToolsEnabled,
                            dimmed = mixerExclusiveActive,
                            tag = "file-tool-frame-extraction",
                            onToggle = { toggleOperation(FileBatchOperation.FrameExtraction) },
                        ) {
                            val maxMillis = file.durationMillis.coerceAtLeast(1L)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${formatTime(frameExtractMillis)} / ${formatTime(file.durationMillis)}",
                                    fontWeight = FontWeight.SemiBold,
                                )
                                EditableSliderNumberField(
                                    value = String.format(Locale.US, "%.2f", frameExtractMillis / 1000.0),
                                    unit = "秒",
                                    enabled = otherToolsEnabled && file.durationMillis > 0L,
                                    allowDecimal = true,
                                    testTag = "file-frame-number-input",
                                    onCommit = { raw ->
                                        raw.toDoubleOrNull()?.let { seconds ->
                                            frameExtractMillis = (seconds * 1000.0).toLong().coerceIn(0L, maxMillis)
                                        }
                                    },
                                )
                            }
                            GlassSlider(
                                value = frameExtractMillis.toFloat(),
                                onValueChange = { frameExtractMillis = kotlin.math.round(it).toLong().coerceIn(0L, maxMillis) },
                                valueRange = 0f..maxMillis.toFloat(),
                                enabled = otherToolsEnabled && file.durationMillis > 0L,
                            )
                            GlassMediaButton(
                                label = "時刻を選ぶ",
                                enabled = otherToolsEnabled,
                                modifier = Modifier.testTag("file-open-frame-editor"),
                            ) { frameEditorFile = file }
                        }
                    }
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.MakeGif.title,
                            checked = FileBatchOperation.MakeGif in selectedOperations,
                            enabled = otherToolsEnabled,
                            dimmed = mixerExclusiveActive,
                            tag = "file-tool-make-gif",
                            onToggle = { toggleOperation(FileBatchOperation.MakeGif) },
                        ) {
                            OptionButtons(GifPreset.entries, gifPreset, GifPreset::label, columns = 3) { gifPreset = it }
                        }
                    }
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.AudioTrim.title,
                            checked = FileBatchOperation.AudioTrim in selectedOperations,
                            enabled = otherToolsEnabled,
                            dimmed = mixerExclusiveActive,
                            tag = "file-tool-audio-trim",
                            onToggle = { toggleOperation(FileBatchOperation.AudioTrim) },
                        ) {
                            GlassMediaButton(
                                label = "音声切り取りを開く",
                                enabled = otherToolsEnabled,
                                modifier = Modifier.testTag("file-open-audio-trim"),
                            ) { editorMode = MediaEditorMode.Trim }
                        }
                    }
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.AudioMixer.title,
                            checked = FileBatchOperation.AudioMixer in selectedOperations,
                            enabled = processingLabel == null,
                            tag = "file-tool-audio-mixer",
                            onToggle = { toggleOperation(FileBatchOperation.AudioMixer) },
                        ) {
                            GlassMediaButton(
                                label = "ミキサーを開く",
                                enabled = processingLabel == null,
                                modifier = Modifier.testTag("file-open-audio-mixer"),
                            ) { editorMode = MediaEditorMode.Mixer }
                        }
                    }
                }
                ReferencedMediaType.Audio -> {
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.AudioKey.title,
                            checked = FileBatchOperation.AudioKey in selectedOperations,
                            enabled = otherToolsEnabled,
                            dimmed = mixerExclusiveActive,
                            tag = "file-tool-audio-key",
                            onToggle = { toggleOperation(FileBatchOperation.AudioKey) },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("カラオケキー　${if (audioKey > 0) "+$audioKey" else "$audioKey"}", fontWeight = FontWeight.SemiBold)
                                EditableSliderNumberField(
                                    value = audioKey.toString(),
                                    unit = "半音",
                                    enabled = otherToolsEnabled,
                                    allowNegative = true,
                                    testTag = "file-audiokey-number-input",
                                    onCommit = { raw ->
                                        raw.toIntOrNull()?.let { audioKey = it.coerceIn(-10, 10) }
                                    },
                                )
                            }
                            GlassSlider(
                                value = audioKey.toFloat(),
                                onValueChange = { audioKey = kotlin.math.round(it).toInt().coerceIn(-10, 10) },
                                valueRange = -10f..10f,
                                steps = 19,
                                enabled = otherToolsEnabled,
                            )
                        }
                    }
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.AudioTrim.title,
                            checked = FileBatchOperation.AudioTrim in selectedOperations,
                            enabled = otherToolsEnabled,
                            dimmed = mixerExclusiveActive,
                            tag = "file-tool-audio-trim",
                            onToggle = { toggleOperation(FileBatchOperation.AudioTrim) },
                        ) {
                            GlassMediaButton(
                                label = "音声切り取りを開く",
                                enabled = otherToolsEnabled,
                                modifier = Modifier.testTag("file-open-audio-trim"),
                            ) { editorMode = MediaEditorMode.Trim }
                        }
                    }
                    progressiveItem(motionIndex++) {
                        SelectableToolCard(
                            title = FileBatchOperation.AudioMixer.title,
                            checked = FileBatchOperation.AudioMixer in selectedOperations,
                            enabled = processingLabel == null,
                            tag = "file-tool-audio-mixer",
                            onToggle = { toggleOperation(FileBatchOperation.AudioMixer) },
                        ) {
                            GlassMediaButton(
                                label = "ミキサーを開く",
                                enabled = processingLabel == null,
                                modifier = Modifier.testTag("file-open-audio-mixer"),
                            ) { editorMode = MediaEditorMode.Mixer }
                        }
                    }
                }
            }
            progressiveItem(motionIndex++) {
                GlassButton(
                    onClick = { executeSelectedBatch(file) },
                    enabled = processingLabel == null && runnableSelected.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().height(54.dp).testTag("file-execute-batch"),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Text(
                        if (runnableSelected.isEmpty()) "実行" else "実行（${runnableSelected.size}件）",
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        progressiveItem(motionIndex++) {
            androidx.compose.animation.AnimatedVisibility(visible = processingLabel != null || resultMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (processingLabel != null) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(processingLabel?.let { "$it を処理しています" } ?: resultMessage.orEmpty())
                    }
                }
            }
        }
            }
        }
    }
}

@Composable
private fun FrameExtractionScreen(
    file: ReferencedFile,
    engine: MediaFileEngine,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var positionMillis by rememberSaveable(file.uri.toString()) { mutableLongStateOf(0L) }
    var prepared by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf(false) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var playing by remember { mutableStateOf(false) }
    var processing by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    val durationMillis = file.durationMillis.coerceAtLeast(1L)
    val fps = file.frameRate.takeIf { it > 0f } ?: 30f
    val frameDurationMillis = (1000f / fps).toLong().coerceAtLeast(1L)

    BackHandler(onBack = onBack)
    DisposableEffect(Unit) {
        onDispose {
            videoView?.stopPlayback()
            previewBitmap?.recycle()
        }
    }
    LaunchedEffect(playing, prepared) {
        while (playing && prepared) {
            videoView?.let { view ->
                positionMillis = view.currentPosition.toLong().coerceIn(0L, durationMillis)
                if (!view.isPlaying) playing = false
            }
            delay(50L)
        }
    }
    LaunchedEffect(positionMillis, playing) {
        if (playing) return@LaunchedEffect
        delay(90L)
        runCatching { engine.previewFrame(file, positionMillis) }
            .onSuccess { frame ->
                val previous = previewBitmap
                previewBitmap = frame
                delay(20L)
                previous?.takeIf { it !== frame }?.recycle()
            }
    }

    fun seekTo(targetMillis: Long) {
        val target = targetMillis.coerceIn(0L, durationMillis)
        positionMillis = target
        videoView?.seekTo(target.toInt())
    }

    val controlsReady = prepared || previewBitmap != null
    // 実際に描画したフレーム寸法を優先し、メタデータと表示方向が異なる動画にも追従する。
    val previewWidth = previewBitmap?.width?.takeIf { it > 0 } ?: file.widthPixels.takeIf { it > 0 } ?: 16
    val previewHeight = previewBitmap?.height?.takeIf { it > 0 } ?: file.heightPixels.takeIf { it > 0 } ?: 9
    val targetPreviewAspectRatio = adaptivePreviewAspectRatio(previewWidth, previewHeight)
    val previewAspectRatio by animateFloatAsState(
        targetValue = targetPreviewAspectRatio,
        animationSpec = tween(360),
        label = "動画縦横比",
    )
    val portraitVideo = isPortraitPreview(targetPreviewAspectRatio)
    val previewShape = RoundedCornerShape(if (portraitVideo) 34.dp else 28.dp)
    val mediaShape = RoundedCornerShape(if (portraitVideo) 28.dp else 21.dp)

    val density = LocalDensity.current
    val topSafePadding = maxOf(32.dp, with(density) {
        maxOf(
            WindowInsets.safeDrawing.getTop(this),
            WindowInsets.statusBars.getTop(this),
            WindowInsets.displayCutout.getTop(this),
        ).toDp()
    })

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topSafePadding)
            .consumeWindowInsets(PaddingValues(top = topSafePadding)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .testTag("fixed-feature-header"),
        ) {
            FrameTopBar(onBack)
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
        ) {
            LazyColumn(
                overscrollEffect = null,
                modifier = Modifier
                    .elasticListEdges()
                    .fillMaxSize()
                    .testTag("file-frame-extraction-list"),
                contentPadding = PaddingValues(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp),
            ) {
                var motionIndex = 0
                progressiveItem(motionIndex++) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val widthFraction by animateFloatAsState(
                    targetValue = if (portraitVideo) 0.66f else 1f,
                    animationSpec = tween(360),
                    label = "動画プレビュー幅",
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth(widthFraction)
                        .aspectRatio(previewAspectRatio)
                        .clip(previewShape)
                        .semantics {
                            contentDescription = if (portraitVideo) {
                                "角丸の縦動画プレビュー ${previewWidth}×${previewHeight}"
                            } else {
                                "角丸の横動画プレビュー ${previewWidth}×${previewHeight}"
                            }
                        },
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                    shape = previewShape,
                    shadowElevation = 8.dp,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(8.dp).clip(mediaShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        AndroidView(
                            factory = { context ->
                                VideoView(context).apply {
                                    videoView = this
                                    background = GradientDrawable().apply {
                                        setColor(android.graphics.Color.BLACK)
                                        cornerRadius = 28f * context.resources.displayMetrics.density
                                    }
                                    outlineProvider = ViewOutlineProvider.BACKGROUND
                                    clipToOutline = true
                                    setVideoURI(file.uri)
                                    setOnPreparedListener { player ->
                                        player.isLooping = false
                                        prepared = true
                                        playbackError = false
                                        seekTo(positionMillis.toInt())
                                    }
                                    setOnErrorListener { _, _, _ ->
                                        playbackError = true
                                        prepared = false
                                        playing = false
                                        true
                                    }
                                    setOnCompletionListener {
                                        playing = false
                                        positionMillis = durationMillis
                                    }
                                }
                            },
                            update = { view ->
                                if (!playing && abs(view.currentPosition.toLong() - positionMillis) > 80L) {
                                    view.seekTo(positionMillis.toInt())
                                }
                            },
                            modifier = Modifier.fillMaxSize().clip(mediaShape),
                        )
                        if (!playing) {
                            previewBitmap?.let { frame ->
                                Image(
                                    bitmap = frame.asImageBitmap(),
                                    contentDescription = "選択中の動画フレーム",
                                    modifier = Modifier.fillMaxSize().clip(mediaShape),
                                    contentScale = ContentScale.Fit,
                                )
                            }
                        }
                        if (!controlsReady) CircularProgressIndicator()
                    }
                }
            }
        }
        progressiveItem(motionIndex++) {
            ToolCard {
                val playColor by animateColorAsState(
                    targetValue = if (playing) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer,
                    animationSpec = tween(320),
                    label = "再生ボタン色",
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(formatTime(positionMillis), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "約${(positionMillis / 1000f * fps).toLong()}フレーム / ${formatTime(durationMillis)}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        modifier = Modifier.size(58.dp).clickable(enabled = prepared) {
                            videoView?.let { view ->
                                if (playing) view.pause() else view.start()
                                playing = !playing
                            }
                        },
                        color = playColor.copy(alpha = 0.9f),
                        shape = CircleShape,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(if (playing) "Ⅱ" else "▶", fontWeight = FontWeight.Black)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassSlider(
                        value = positionMillis.toFloat(),
                        onValueChange = { seekTo(it.toLong()) },
                        valueRange = 0f..durationMillis.toFloat(),
                        enabled = controlsReady,
                        modifier = Modifier.weight(1f),
                    )
                    EditableSliderNumberField(
                        value = String.format(Locale.US, "%.2f", positionMillis / 1000.0),
                        unit = "秒",
                        enabled = controlsReady,
                        allowDecimal = true,
                        onCommit = { raw ->
                            raw.toDoubleOrNull()?.let { sec ->
                                seekTo((sec * 1000.0).toLong().coerceIn(0L, durationMillis))
                            }
                        },
                    )
                }
                AnimatedVisibility(playbackError) {
                    Text(
                        "この動画は端末の標準再生に非対応です。フレーム画像でプレビューしています。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassMediaButton(
                        label = "−1フレーム",
                        enabled = controlsReady,
                        modifier = Modifier.weight(1f),
                    ) { seekTo(positionMillis - frameDurationMillis) }
                    GlassMediaButton(
                        label = "＋1フレーム",
                        enabled = controlsReady,
                        modifier = Modifier.weight(1f),
                    ) { seekTo(positionMillis + frameDurationMillis) }
                }
            }
        }
        progressiveItem(motionIndex++) {
            ToolCard {
                Text("この瞬間を保存", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                GlassMediaButton(
                    label = if (processing) "PNGを作成中" else "このフレームを写真にする",
                    enabled = controlsReady && !processing,
                ) {
                    if (processing) return@GlassMediaButton
                    videoView?.pause()
                    playing = false
                    scope.launch {
                        processing = true
                        resultMessage = null
                        runCatching { engine.extractFrame(file, positionMillis) }
                            .onSuccess { resultMessage = "$it をDownload/Essentialへ保存しました" }
                            .onFailure { resultMessage = it.message ?: "フレーム切り取りに失敗しました" }
                        processing = false
                    }
                }
                AnimatedVisibility(resultMessage != null) {
                    Text(
                        resultMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
            }
        }
    }
}

@Composable
private fun FrameTopBar(onBack: () -> Unit) {
    FeatureHeader("フレーム切り取り", onBack)
}

@Composable
private fun ToolCard(content: @Composable ColumnScope.() -> Unit) {
    MediaGlassCard(content)
}

/** 機能名とチェック状態だけを示し、チェック時のみ下の詳細欄を滑らかに開くマルチセレクトカード。 */
@Composable
private fun SelectableToolCard(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    dimmed: Boolean = false,
    tag: String,
    onToggle: () -> Unit,
    detail: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val primary = MaterialTheme.colorScheme.primary
    val activeAlpha = if (dimmed) 0.36f else 1f
    val boxBorder by animateColorAsState(
        targetValue = if (checked) primary.copy(alpha = activeAlpha) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.36f * activeAlpha),
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 520f),
        label = "チェック枠色",
    )
    val boxFill by animateColorAsState(
        targetValue = if (checked) primary.copy(alpha = activeAlpha) else Color.Transparent,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 520f),
        label = "チェック塗色",
    )
    val checkScale by animateFloatAsState(
        targetValue = if (checked) 1f else 0.88f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 540f),
        label = "チェック拡縮",
    )
    val cardAlpha by animateFloatAsState(
        targetValue = if (dimmed) 0.42f else 1f,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 500f),
        label = "カード透過率",
    )
    MediaGlassCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = cardAlpha }
                .clip(RoundedCornerShape(14.dp))
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                )
                .testTag(tag)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer { scaleX = checkScale; scaleY = checkScale }
                    .clip(RoundedCornerShape(7.dp))
                    .background(boxFill)
                    .border(1.5.dp, boxBorder, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Canvas(Modifier.size(14.dp)) {
                        val path = Path().apply {
                            moveTo(size.width * 0.18f, size.height * 0.52f)
                            lineTo(size.width * 0.42f, size.height * 0.76f)
                            lineTo(size.width * 0.84f, size.height * 0.26f)
                        }
                        drawPath(
                            path = path,
                            color = Color.White.copy(alpha = if (dimmed) 0.65f else 1f),
                            style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (checked && !dimmed) 1f else if (dimmed) 0.55f else 0.9f),
                modifier = Modifier.weight(1f),
            )
        }
        if (detail != null) {
            AnimatedVisibility(
                visible = checked && !dimmed,
                enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = 460f)) + fadeIn(),
                exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 500f)) + fadeOut(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = detail,
                )
            }
        }
    }
}

@Composable
private fun <T> OptionButtons(
    values: List<T>,
    selected: T,
    label: (T) -> String,
    columns: Int = 2,
    onSelected: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        values.chunked(columns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { value ->
                    val isSelected = value == selected
                    Surface(
                        onClick = { onSelected(value) },
                        modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                        },
                        contentColor = if (isSelected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        border = androidx.compose.foundation.BorderStroke(
                            width = 1.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
                            },
                        ),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label(value),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                repeat(columns - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FileTopBar(
    onBack: () -> Unit,
    canChangeFile: Boolean = false,
    changeEnabled: Boolean = true,
    onChangeFile: () -> Unit = {},
) {
    FeatureHeader(
        title = "ファイル参照",
        onBack = onBack,
        actions = {
            if (canChangeFile) {
                CompactFileChangeButton(
                    enabled = changeEnabled,
                    onClick = onChangeFile,
                )
            }
        },
    )
}

/** 参照済みファイルをワンタップで差し替えるヘッダー内のコンパクトなガラスボタン。 */
@Composable
private fun CompactFileChangeButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    val contentColor = if (jp.essential.app.ui.theme.LocalEssentialDark.current) {
        Color.White
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .height(40.dp)
            .clip(shape)
            .liquidGlass(shape)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp)
            .testTag("file-change-button")
            .semantics { contentDescription = "参照ファイルを変更" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Canvas(Modifier.size(14.dp)) {
            val u = size.minDimension / 24f
            val strokeWidth = 2.1f * u
            // 差し替えを表す上下逆向きのコンパクト矢印を線分で描画する。
            drawLine(contentColor, androidx.compose.ui.geometry.Offset(5f * u, 8f * u), androidx.compose.ui.geometry.Offset(19f * u, 8f * u), strokeWidth, StrokeCap.Round)
            drawLine(contentColor, androidx.compose.ui.geometry.Offset(15f * u, 4f * u), androidx.compose.ui.geometry.Offset(19f * u, 8f * u), strokeWidth, StrokeCap.Round)
            drawLine(contentColor, androidx.compose.ui.geometry.Offset(15f * u, 12f * u), androidx.compose.ui.geometry.Offset(19f * u, 8f * u), strokeWidth, StrokeCap.Round)
            drawLine(contentColor, androidx.compose.ui.geometry.Offset(19f * u, 16f * u), androidx.compose.ui.geometry.Offset(5f * u, 16f * u), strokeWidth, StrokeCap.Round)
            drawLine(contentColor, androidx.compose.ui.geometry.Offset(9f * u, 12f * u), androidx.compose.ui.geometry.Offset(5f * u, 16f * u), strokeWidth, StrokeCap.Round)
            drawLine(contentColor, androidx.compose.ui.geometry.Offset(9f * u, 20f * u), androidx.compose.ui.geometry.Offset(5f * u, 16f * u), strokeWidth, StrokeCap.Round)
        }
        Text(
            text = "変更",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun formatTime(millis: Long): String = mediaTime(millis.coerceAtLeast(0L))
