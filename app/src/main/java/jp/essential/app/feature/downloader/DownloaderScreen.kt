package jp.essential.app.feature.downloader

import androidx.compose.material3.IconButton
import jp.essential.app.ui.GlassInput
import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.elasticListEdges

import jp.essential.app.ui.fixedHeader
import jp.essential.app.ui.fixedHeaderMask
import jp.essential.app.ui.FeatureHeader
import jp.essential.app.ui.GlassFeatureTitle
import jp.essential.app.ui.liquidGlass

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.util.UUID
import jp.essential.app.R
import jp.essential.app.ui.progressiveItem
import jp.essential.app.ui.EssentialBubblyProgressBar

private data class DownloadTask(val id: String, val url: String, val state: DownloadState)

@Composable
fun DownloaderScreen(
    initialUrl: String?,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val engine = remember(context) { YtDlpDownloadEngine(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf(initialUrl.orEmpty()) }
    var mediaType by rememberSaveable { mutableStateOf(DownloadMediaType.Video) }
    var videoResolution by rememberSaveable { mutableStateOf(VideoResolution.P1080) }
    var frameRate by rememberSaveable { mutableStateOf(FrameRate.Fps60) }
    var videoFormat by rememberSaveable { mutableStateOf(VideoFormat.Mp4) }
    var audioQuality by rememberSaveable { mutableStateOf(AudioQuality.High) }
    var audioFormat by rememberSaveable { mutableStateOf(AudioFormat.Mp3) }
    var imageQuality by rememberSaveable { mutableStateOf(ImageQuality.P4K) }
    var imageFormat by rememberSaveable { mutableStateOf(ImageFormat.Png) }
    var candidates by remember { mutableStateOf<List<ImageCandidate>>(emptyList()) }
    var selectedCandidateIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var state by remember { mutableStateOf<DownloadState>(DownloadState.Idle) }
    var pendingDownload by remember { mutableStateOf<DownloaderSelection?>(null) }
    val downloadTasks = remember { mutableStateListOf<DownloadTask>() }
    var imageLoading by remember { mutableStateOf(false) }
    var imageError by remember { mutableStateOf<String?>(null) }
    var analyzedUrl by remember { mutableStateOf("") }
    var imageReload by remember { mutableStateOf(0) }

    val isBusy = downloadTasks.any { it.state is DownloadState.Preparing || it.state is DownloadState.Running }
    fun enqueueDownload(selection: DownloaderSelection) {
        val id = UUID.randomUUID().toString()
        downloadTasks.add(0, DownloadTask(id, selection.url, DownloadState.Preparing("ダウンロードを開始しています")))
        startDownload(scope, engine, selection) { updated ->
            // エンジンのコールバックはIOスレッドから届くため、画面更新をMainへ戻す。
            scope.launch {
                val index = downloadTasks.indexOfFirst { it.id == id }
                if (index >= 0) downloadTasks[index] = downloadTasks[index].copy(state = updated)
            }
        }
    }
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val selection = pendingDownload
        pendingDownload = null
        if (granted && selection != null) {
            enqueueDownload(selection)
        } else if (!granted) {
            state = DownloadState.Failed("Android 8で保存するにはストレージ権限が必要です")
        }
    }

    LaunchedEffect(initialUrl) {
        if (!initialUrl.isNullOrBlank()) url = initialUrl
    }

    LaunchedEffect(url, mediaType, imageReload) {
        candidates = emptyList()
        selectedCandidateIds = emptySet()
        analyzedUrl = ""
        imageError = null
        imageLoading = false
        if (mediaType == DownloadMediaType.Image && url.isNotBlank()) {
            imageLoading = true
            try {
                delay(400)
                val requestedUrl = url
                val result = engine.analyzeImages(requestedUrl)
                // URL変更や画面離脱後に古い解析結果を反映しない。
                coroutineContext.ensureActive()
                result.fold(onSuccess = {
                    candidates = it
                    analyzedUrl = requestedUrl
                }, onFailure = { imageError = it.message ?: "画像を読み込めませんでした" })
            } finally { imageLoading = false }
        }
    }

    LazyColumn(
        overscrollEffect = null, modifier = Modifier.fixedHeaderMask().elasticListEdges().fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        var motionIndex = 0
        fixedHeader {
            FeatureTopBar(
                title = "ダウンローダー",
                subtitle = "yt-dlp + FFmpeg・端末内処理",
                onBack = onBack,
            )
        }
        progressiveItem(motionIndex++) {
            MotionSurface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface,
                enabled = !isBusy,
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 17.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("yt-dlpのアップデート", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "現在のバージョン確認と安定版への更新",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("設定へ", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }
        }
        progressiveItem(motionIndex++) {
            GlassInput(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = true,
                shape = RoundedCornerShape(22.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                placeholder = { Text("公開URL") },
                singleLine = true,
                trailingIcon = {
                    Row {
                        IconButton(
                            enabled = true,
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                url = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim { it.isWhitespace() || it == '\u0000' }
                            },
                        ) {
                            Icon(painterResource(R.drawable.ic_content_paste),
                                contentDescription = "クリップボードから貼り付け",
                                tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(
                            enabled = url.isNotEmpty(),
                            onClick = { url = "" },
                        ) {
                            Icon(painterResource(R.drawable.ic_close),
                                contentDescription = "URLを削除")
                        }
                    }
                },
            )
        }
        progressiveItem(motionIndex++) {
            LabeledOptions(
                label = "種類",
                values = DownloadMediaType.entries,
                selected = mediaType,
                text = DownloadMediaType::label,
                enabled = true,
                onSelected = {
                    mediaType = it
                    state = DownloadState.Idle
                },
            )
        }
        progressiveItem(motionIndex++) {
            AnimatedContent(
                targetState = mediaType,
                transitionSpec = {
                    (fadeIn() + slideInVertically { it / 5 }) togetherWith
                        (fadeOut() + slideOutVertically { -it / 5 })
                },
                label = "ダウンロード設定",
            ) { type ->
                when (type) {
                    DownloadMediaType.Video -> VideoOptions(
                        resolution = videoResolution,
                        onResolution = { videoResolution = it },
                        frameRate = frameRate,
                        onFrameRate = { frameRate = it },
                        format = videoFormat,
                        onFormat = { videoFormat = it },
                        enabled = true,
                    )
                    DownloadMediaType.Audio -> AudioOptions(
                        quality = audioQuality,
                        onQuality = { audioQuality = it },
                        format = audioFormat,
                        onFormat = { audioFormat = it },
                        enabled = true,
                    )
                    DownloadMediaType.Image -> ImageOptions(
                        quality = imageQuality,
                        onQuality = { imageQuality = it },
                        format = imageFormat,
                        onFormat = { imageFormat = it },
                        enabled = !imageLoading,
                        onAnalyze = { imageReload++ },
                    )
                }
            }
        }
        if (mediaType == DownloadMediaType.Image) {
            progressiveItem(motionIndex++) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (imageLoading) {
                        EssentialBubblyProgressBar(modifier = Modifier.fillMaxWidth())
                        Text("URL内の画像を読み込んでいます")
                    }
                    imageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (candidates.isNotEmpty()) Text("${candidates.size}枚の画像・${selectedCandidateIds.size}枚選択中")
                    Text("横にスワイプして確認・タップで選択・長押しで拡大プレビュー", style = MaterialTheme.typography.bodyMedium)
                }
            }
            progressiveItem(motionIndex++) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(candidates, key = { it.url }) { candidate ->
                ImageCandidateCard(candidate, candidate.id in selectedCandidateIds, analyzedUrl == url,
                    modifier = Modifier.width(168.dp),
                    loadPreview = engine::preview,
                    previewKey = "$imageQuality-$imageFormat",
                    loadExpandedPreview = { engine.expandedPreview(it, imageQuality, imageFormat) },
                    onToggle = {
                        selectedCandidateIds = if (candidate.id in selectedCandidateIds) selectedCandidateIds - candidate.id
                        else selectedCandidateIds + candidate.id
                    })
                }
                }
            }
        }
        progressiveItem(motionIndex++) {
            DownloadStatus(state)
        }
        progressiveItem(motionIndex++) {
            GlassButton(
                onClick = {
                    val selection = DownloaderSelection(
                        url = url,
                        mediaType = mediaType,
                        videoResolution = videoResolution,
                        frameRate = frameRate,
                        videoFormat = videoFormat,
                        audioQuality = audioQuality,
                        audioFormat = audioFormat,
                        imageQuality = imageQuality,
                        imageFormat = imageFormat,
                        selectedImages = candidates.filter { it.id in selectedCandidateIds },
                    )
                    if (
                        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                    ) {
                        pendingDownload = selection
                        storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    } else {
                        enqueueDownload(selection)
                    }
                },
                enabled = pendingDownload == null && url.isNotBlank() &&
                    (mediaType != DownloadMediaType.Image || (!imageLoading && analyzedUrl == url && selectedCandidateIds.isNotEmpty())),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(20.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    disabledContainerColor = Color.Transparent,
                    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)),
            ) {
                Text(if (mediaType == DownloadMediaType.Image) "選択した${selectedCandidateIds.size}枚を保存" else if (Build.VERSION.SDK_INT < 29) "Download/Essentialへ保存" else if (mediaType == DownloadMediaType.Video) "Movies/Essentialへ保存" else "Music/Essentialへ保存")
            }
        }
        items(downloadTasks, key = { it.id }) { task ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(task.url, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                DownloadStatus(task.state)
            }
        }
    }
}

private fun startDownload(
    scope: kotlinx.coroutines.CoroutineScope,
    engine: YtDlpDownloadEngine,
    selection: DownloaderSelection,
    onState: (DownloadState) -> Unit,
) {
    scope.launch {
        engine.download(selection, onState)
    }
}

@Composable
private fun VideoOptions(
    resolution: VideoResolution,
    onResolution: (VideoResolution) -> Unit,
    frameRate: FrameRate,
    onFrameRate: (FrameRate) -> Unit,
    format: VideoFormat,
    onFormat: (VideoFormat) -> Unit,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LabeledOptions("解像度", VideoResolution.entries, resolution, VideoResolution::label, enabled, onResolution)
        LabeledOptions("フレームレート", FrameRate.entries, frameRate, FrameRate::label, enabled, onFrameRate)
        LabeledOptions("形式", VideoFormat.entries, format, VideoFormat::label, enabled, onFormat)
    }
}

@Composable
private fun AudioOptions(
    quality: AudioQuality,
    onQuality: (AudioQuality) -> Unit,
    format: AudioFormat,
    onFormat: (AudioFormat) -> Unit,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("音質", style = MaterialTheme.typography.titleMedium)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OptionRow(AudioQuality.entries.take(3), quality, AudioQuality::label, enabled, onQuality)
            OptionRow(AudioQuality.entries.drop(3), quality, AudioQuality::label, enabled, onQuality)
        }
        LabeledOptions("形式", AudioFormat.entries, format, AudioFormat::label, enabled, onFormat)
    }
}

@Composable
private fun ImageOptions(
    quality: ImageQuality,
    onQuality: (ImageQuality) -> Unit,
    format: ImageFormat,
    onFormat: (ImageFormat) -> Unit,
    enabled: Boolean,
    onAnalyze: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        LabeledOptions("最大画質", ImageQuality.entries, quality, ImageQuality::label, enabled, onQuality)
        LabeledOptions("形式", ImageFormat.entries, format, ImageFormat::label, enabled, onFormat)
        GlassButton(
            onClick = onAnalyze,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(18.dp),
        ) {
            Text("画像一覧を再読み込み")
        }
    }
}

@Composable
internal fun ImageCandidateCard(
    candidate: ImageCandidate,
    selected: Boolean,
    enabled: Boolean,
    loadPreview: suspend (ImageCandidate) -> android.graphics.Bitmap?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    previewKey: String = "",
    loadExpandedPreview: suspend (ImageCandidate) -> android.graphics.Bitmap? = loadPreview,
) {
    var showPreview by remember(candidate.url) { mutableStateOf(false) }
    var previewFailed by remember(candidate.url) { mutableStateOf(false) }
    val preview by produceState<android.graphics.Bitmap?>(null, candidate.url) {
        try {
            value = loadPreview(candidate)
            previewFailed = value == null
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            previewFailed = true
        }
    }
    MotionSurface(
        shape = RoundedCornerShape(22.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        enabled = enabled, onClick = onToggle, onLongClick = { showPreview = true }, modifier = modifier,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                val bitmap = preview
                if (bitmap != null) Image(bitmap.asImageBitmap(), candidate.label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else if (previewFailed) Text("プレビューを読み込めませんでした", style = MaterialTheme.typography.bodySmall)
                else CircularProgressIndicator(Modifier.size(28.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = selected, onCheckedChange = { onToggle() }, enabled = enabled)
                Text(candidate.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (showPreview) {
        var expandedFailed by remember(candidate.url, previewKey) { mutableStateOf(false) }
        val expanded by produceState<android.graphics.Bitmap?>(null, candidate.url, previewKey) {
            try {
                value = loadExpandedPreview(candidate)
                expandedFailed = value == null
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                expandedFailed = true
            } catch (_: OutOfMemoryError) {
                expandedFailed = true
            }
        }
        Dialog(onDismissRequest = { showPreview = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val backgroundInteraction = remember { MutableInteractionSource() }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable(
                        interactionSource = backgroundInteraction,
                        indication = null,
                        onClick = { showPreview = false },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = expanded
                if (bitmap != null) {
                    val density = LocalDensity.current
                    val availableWidth = with(density) { maxWidth.toPx() }
                    val availableHeight = with(density) { maxHeight.toPx() }
                    val aspect = bitmap.width.toFloat() / bitmap.height.toFloat()
                    val imageWidth = minOf(availableWidth, availableHeight * aspect)
                    val imageHeight = minOf(availableHeight, availableWidth / aspect)
                    val imageInteraction = remember { MutableInteractionSource() }
                    Image(
                        bitmap.asImageBitmap(),
                        "画像プレビュー",
                        Modifier
                            .size(
                                with(density) { imageWidth.toDp() },
                                with(density) { imageHeight.toDp() },
                            )
                            .clickable(
                                interactionSource = imageInteraction,
                                indication = null,
                                onClick = {},
                            ),
                        contentScale = ContentScale.Fit,
                    )
                } else if (expandedFailed) {
                    Text("プレビューを読み込めませんでした", color = Color.White)
                } else {
                    CircularProgressIndicator(color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun <T> LabeledOptions(
    label: String,
    values: List<T>,
    selected: T,
    text: (T) -> String,
    enabled: Boolean,
    onSelected: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        OptionRow(values, selected, text, enabled, onSelected)
    }
}

@Composable
private fun <T> OptionRow(
    values: List<T>,
    selected: T,
    text: (T) -> String,
    enabled: Boolean,
    onSelected: (T) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        values.forEach { value ->
            val isSelected = value == selected
            MotionSurface(
                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                shape = CircleShape,
                enabled = enabled,
                onClick = { onSelected(value) },
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text(value),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadStatus(state: DownloadState) {
    AnimatedVisibility(state !is DownloadState.Idle) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (state) {
                DownloadState.Idle -> Unit
                is DownloadState.Preparing -> {
                    EssentialBubblyProgressBar(modifier = Modifier.fillMaxWidth())
                    Text(state.message, style = MaterialTheme.typography.bodyMedium)
                }
                is DownloadState.Running -> {
                    if (state.progress != null) {
                        EssentialBubblyProgressBar(
                            progress = state.progress / 100f,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        EssentialBubblyProgressBar(modifier = Modifier.fillMaxWidth())
                    }
                    Text(state.message, style = MaterialTheme.typography.bodyMedium)
                }
                is DownloadState.Completed -> {
                    Text("保存完了", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    state.savedNames.forEach { Text("・$it", style = MaterialTheme.typography.bodyMedium) }
                }
                is DownloadState.Failed -> {
                    Text("完了できませんでした", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    Text(state.message, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun FeatureTopBar(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
) {
    FeatureHeader(title, onBack)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MotionSurface(
    shape: Shape,
    color: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 700f),
        label = "形状に沿う押下モーション",
    )
    Surface(
        color = color,
        contentColor = contentColor,
        shape = shape,
        modifier = modifier
            .graphicsLayer(scaleX = scale, scaleY = scale)
            .liquidGlass(shape)
            .combinedClickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = if (onLongClick != null) "拡大プレビュー" else null,
            ),
        content = content,
    )
}
