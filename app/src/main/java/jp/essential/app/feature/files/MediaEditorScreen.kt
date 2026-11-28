package jp.essential.app.feature.files

import jp.essential.app.ui.GlassSlider
import jp.essential.app.ui.elasticListEdges
import jp.essential.app.ui.readableGlassCard

import android.graphics.Bitmap
import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import jp.essential.app.ui.FeatureHeader
import jp.essential.app.ui.fixedHeader
import jp.essential.app.ui.fixedHeaderMask
import jp.essential.app.ui.liquidGlass
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class MediaEditorMode { Image, Trim, Mixer }

@Composable
internal fun MediaEditorScreen(file: ReferencedFile, mode: MediaEditorMode, onBack: () -> Unit) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        MediaEditorContent(file, mode, onBack)
    }
}

@Composable
private fun MediaEditorContent(file: ReferencedFile, mode: MediaEditorMode, onBack: () -> Unit) {
    val context = LocalContext.current
    val engine = remember { MediaFileEngine(context.applicationContext) }
    val editor = remember { MediaEditEngine(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf<Float?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var upscaleMode by remember { mutableStateOf(UpscaleMode.Quality) }
    var peaks by remember { mutableStateOf(FloatArray(0)) }
    var filmstripFrames by remember(file.uri) { mutableStateOf<List<Bitmap>>(emptyList()) }
    var range by remember { mutableStateOf(0f..1f) }
    var stems by remember { mutableStateOf<InstrumentStems?>(null) }
    var gains by remember { mutableStateOf(InstrumentStem.entries.associateWith { 1f }) }
    var instruments by remember { mutableFloatStateOf(1f) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var preview by remember { mutableStateOf<StemPreviewPlayer?>(null) }
    val duration = file.durationMillis.coerceAtLeast(1L)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val density = LocalDensity.current
    val topSafePadding = maxOf(32.dp, with(density) {
        maxOf(WindowInsets.safeDrawing.getTop(this), WindowInsets.statusBars.getTop(this), WindowInsets.displayCutout.getTop(this)).toDp()
    })
    BackHandler(onBack = onBack)

    fun report(label: String, value: Float?) {
        scope.launch(Dispatchers.Main.immediate) { stage = label; progress = value }
    }
    fun process(action: suspend () -> String) {
        if (busy) return
        scope.launch {
            busy = true; message = null; progress = null
            try { message = action() } catch (error: kotlinx.coroutines.CancellationException) { throw error }
            catch (error: OutOfMemoryError) { message = "端末のメモリが不足しました。他のアプリを閉じて再実行してください" }
            catch (error: Exception) { message = error.message ?: "処理に失敗しました" }
            finally { busy = false }
        }
    }
    LaunchedEffect(file.uri, mode) {
        if (file.type != ReferencedMediaType.Image) {
            runCatching { editor.waveform(file) }.onSuccess { peaks = it }.onFailure { message = it.message }
        }
        if (mode == MediaEditorMode.Trim && file.type == ReferencedMediaType.Video) {
            runCatching {
                withContext(Dispatchers.IO) {
                    val count = 10
                    val span = file.durationMillis.coerceAtLeast(1L)
                    val positions = (0 until count).map { idx -> (span * idx) / count.coerceAtLeast(1) }
                    val collected = mutableListOf<Bitmap>()
                    engine.forEachVideoFrame(file, positions, maxDimension = 160) { _, sample ->
                        collected += sample.copy(Bitmap.Config.ARGB_8888, false)
                    }
                    collected
                }
            }.onSuccess { loaded ->
                filmstripFrames.forEach { it.recycle() }
                filmstripFrames = loaded
            }
        }
    }
    DisposableEffect(file.uri) {
        onDispose {
            filmstripFrames.forEach { it.recycle() }
            filmstripFrames = emptyList()
        }
    }
    DisposableEffect(file.uri, mode) {
        onDispose { player?.release(); player = null; preview?.close(); stems?.close() }
    }
    LaunchedEffect(file.uri, mode) {
        if (mode != MediaEditorMode.Trim) return@LaunchedEffect
        val mediaPlayer = MediaPlayer()
        player = mediaPlayer
        val opened = runCatching {
            withContext(Dispatchers.IO) { mediaPlayer.setDataSource(context, file.uri) }
            mediaPlayer.setOnPreparedListener { prepared = true }
            mediaPlayer.setOnCompletionListener { playing = false }
            mediaPlayer.setOnErrorListener { _, _, _ -> playing = false; message = "音声を再生できませんでした"; true }
            mediaPlayer.prepareAsync()
            true
        }.getOrElse {
            mediaPlayer.release()
            if (player === mediaPlayer) player = null
            message = "音声を開けませんでした"
            false
        }
        if (!opened) return@LaunchedEffect
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { runCatching { player?.pause() }; preview?.pause(); playing = false }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(stems, gains, instruments) {
        preview?.gains = InstrumentStem.entries.map { (gains[it] ?: 1f) * if (it == InstrumentStem.Vocals) 1f else instruments }.toFloatArray()
    }
    LaunchedEffect(playing) {
        while (playing) {
            if (mode == MediaEditorMode.Trim) {
                position = player?.currentPosition?.toLong() ?: 0
                if (position >= (duration * range.endInclusive).toLong()) { player?.pause(); playing = false }
            } else {
                position = preview?.positionMillis ?: 0
                preview?.error?.let { message = it }
                if (preview?.playing != true) playing = false
            }
            delay(40)
        }
    }
    fun seekTo(millis: Long) {
        position = millis.coerceIn(0, duration)
        if (mode == MediaEditorMode.Trim && prepared) player?.seekTo(position.toInt()) else preview?.seekTo(position)
    }

    LazyColumn(overscrollEffect = null, modifier = Modifier.fixedHeaderMask().elasticListEdges().fillMaxSize().padding(top = topSafePadding)
        .consumeWindowInsets(PaddingValues(top = topSafePadding)).testTag("media-editor"),
        contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        fixedHeader { FeatureHeader(when (mode) { MediaEditorMode.Image -> "AI画像編集"; MediaEditorMode.Trim -> "音声切り取り"; MediaEditorMode.Mixer -> "ボーカル・楽器ミキサー" }, onBack) }
        item { MediaFilePreview(file, allowPlayback = false) }
        if (busy) item { MediaGlassCard {
            MediaProcessingProgress(stage, progress)
        } }
        if (mode == MediaEditorMode.Image) {
            item { MediaGlassCard {
                Text("AI画像高画質化", style = MaterialTheme.typography.titleLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    UpscaleMode.entries.forEachIndexed { index, value ->
                        SegmentedButton(selected = value == upscaleMode, onClick = { if (!busy) upscaleMode = value }, shape = SegmentedButtonDefaults.itemShape(index, 3)) { Text(value.label) }
                    }
                }
                Text("${upscaleMode.scale}倍へ拡大・長辺2048px超の入力は先に縮小", style = MaterialTheme.typography.bodySmall)
                GlassMediaButton("高画質化して保存", !busy) { process {
                    val name = editor.upscale(file, upscaleMode, ::report)
                    "$name をDownload/Essentialへ保存しました"
                } }
            } }
            item { MediaGlassCard {
                Text("AI背景透過", style = MaterialTheme.typography.titleLarge)
                GlassMediaButton("背景を透明にして保存", !busy) { process {
                    report("背景透過モデルをダウンロード", null)
                    val name = engine.removeBackground(file) { value -> report(if (value == 1f) "背景透過を処理" else "背景透過モデルをダウンロード", if (value == 1f) null else value) }
                    "$name をDownload/Essentialへ保存しました"
                } }
            } }
        } else {
            item { MediaGlassCard {
                Text(if (mode == MediaEditorMode.Trim) "Filmstrip Timeline" else "合成プレビュー", style = MaterialTheme.typography.titleMedium)
                WaveformTimeline(
                    peaks = peaks,
                    range = if (mode == MediaEditorMode.Trim) range else 0f..1f,
                    position = position.toFloat() / duration,
                    editable = mode == MediaEditorMode.Trim,
                    durationMillis = duration,
                    filmstripFrames = if (mode == MediaEditorMode.Trim) filmstripFrames else emptyList(),
                    onRange = {
                        range = it
                        seekTo((duration * it.start).toLong())
                    },
                )
                if (mode == MediaEditorMode.Trim) {
                    val durationSec = (duration / 1000.0).coerceAtLeast(0.001)
                    val minSpanFrac = (0.05 / durationSec).toFloat().coerceIn(0.002f, 0.5f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                "開始",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            EditableSliderNumberField(
                                value = String.format(Locale.US, "%.2f", (duration * range.start) / 1000.0),
                                unit = "秒",
                                enabled = !busy,
                                allowDecimal = true,
                                testTag = "trim-start-number-input",
                                onCommit = { raw ->
                                    raw.toDoubleOrNull()?.let { sec ->
                                        val frac = (sec / durationSec).toFloat()
                                            .coerceIn(0f, (range.endInclusive - minSpanFrac).coerceAtLeast(0f))
                                        range = frac..range.endInclusive
                                        seekTo((duration * frac).toLong())
                                    }
                                },
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                "終了",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            EditableSliderNumberField(
                                value = String.format(Locale.US, "%.2f", (duration * range.endInclusive) / 1000.0),
                                unit = "秒",
                                enabled = !busy,
                                allowDecimal = true,
                                testTag = "trim-end-number-input",
                                onCommit = { raw ->
                                    raw.toDoubleOrNull()?.let { sec ->
                                        val frac = (sec / durationSec).toFloat()
                                            .coerceIn((range.start + minSpanFrac).coerceAtMost(1f), 1f)
                                        range = range.start..frac
                                    }
                                },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${mediaTime(position)} / ${mediaTime(duration)}")
                    EditableSliderNumberField(
                        value = String.format(Locale.US, "%.2f", position / 1000.0),
                        unit = "秒",
                        enabled = if (mode == MediaEditorMode.Trim) prepared else preview != null,
                        allowDecimal = true,
                        testTag = "media-position-number-input",
                        onCommit = { raw ->
                            raw.toDoubleOrNull()?.let { sec ->
                                seekTo((sec * 1000.0).toLong())
                            }
                        },
                    )
                }
                GlassSlider(value = position.toFloat() / duration, onValueChange = { seekTo((it * duration).toLong()) }, enabled = if (mode == MediaEditorMode.Trim) prepared else preview != null)
                GlassMediaButton(if (playing) "一時停止" else "再生", if (mode == MediaEditorMode.Trim) prepared else preview != null) {
                    if (playing) { player?.pause(); preview?.pause(); playing = false }
                    else {
                        if (mode == MediaEditorMode.Trim) {
                            if (position < duration * range.start || position >= duration * range.endInclusive) seekTo((duration * range.start).toLong())
                            player?.start()
                        } else preview?.play()
                        playing = true
                    }
                }
                if (mode == MediaEditorMode.Trim) GlassMediaButton("選択範囲を切り取って保存", !busy) { process {
                    report("音声を切り取り", null)
                    val name = engine.trimAudio(file, (duration * range.start).toLong(), (duration * range.endInclusive).toLong())
                    "$name をDownload/Essentialへ保存しました"
                } }
            } }
            if (mode == MediaEditorMode.Mixer) {
                item { MediaGlassCard {
                    Text("ボーカルと5種類の楽器", style = MaterialTheme.typography.titleLarge)
                    if (stems == null) GlassMediaButton("AIで分離する", !busy) { process {
                        val result = InstrumentSeparationEngine(context.applicationContext).separate(file, ::report)
                        stems = result
                        preview = StemPreviewPlayer(result, scope)
                        "分離が完了しました。音量を変えながら再生できます"
                    } }
                    if (stems != null) {
                        GainControl("楽器全体", instruments) { instruments = it }
                        val order = listOf(InstrumentStem.Vocals, InstrumentStem.Piano, InstrumentStem.Guitar, InstrumentStem.Bass, InstrumentStem.Drums, InstrumentStem.Other)
                        order.forEach { stem -> GainControl(stem.label, gains.getValue(stem)) { gains = gains + (stem to it) } }
                        GlassMediaButton(if (file.type == ReferencedMediaType.Video) "調整した音量で動画を保存" else "調整した音量で1つのWAVに合成", !busy) { process {
                            report("音声を合成", null)
                            val name = editor.mix(stems!!, gains, instruments, file)
                            "$name をDownload/Essentialへ保存しました"
                        } }
                    }
                } }
            }
        }
        if (message != null) item { MediaGlassCard {
            message?.let { Text(it) }
        } }
    }
}

/** ダウンロード完了でnullへ切り替わっても、描画中の値を変えない。 */
@Composable
internal fun MediaProcessingProgress(stage: String, progress: Float?) {
    Text(stage + (progress?.let { " ${(it * 100).roundToInt()}%" } ?: ""))
    if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun MediaGlassCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().readableGlassCard(24.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
internal fun GlassMediaButton(
    label: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    action: () -> Unit,
) {
    Surface(
        onClick = action,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.08f else 0.03f),
        contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.4f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.18f else 0.08f),
        ),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, maxLines = 1)
        }
    }
}

@Composable
internal fun EditableSliderNumberField(
    value: String,
    unit: String,
    enabled: Boolean = true,
    allowNegative: Boolean = false,
    allowDecimal: Boolean = false,
    testTag: String? = null,
    onCommit: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var text by remember(value) { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value, focused) {
        if (!focused && text != value) {
            text = value
        }
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.08f else 0.04f),
        border = BorderStroke(
            width = 1.dp,
            color = if (focused) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
        ),
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicTextField(
                value = text,
                onValueChange = { raw ->
                    val filtered = buildString {
                        var hasDot = false
                        raw.forEachIndexed { index, ch ->
                            when {
                                ch.isDigit() -> append(ch)
                                allowNegative && ch == '-' && index == 0 -> append(ch)
                                allowDecimal && ch == '.' && !hasDot -> {
                                    hasDot = true
                                    append(ch)
                                }
                            }
                        }
                    }
                    text = filtered
                    onCommit(filtered)
                },
                enabled = enabled,
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.45f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (allowDecimal) KeyboardType.Decimal else KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        onCommit(text)
                        focusManager.clearFocus()
                    },
                ),
                modifier = Modifier
                    .widthIn(min = 36.dp, max = 64.dp)
                    .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
                    .onFocusChanged { state ->
                        if (focused && !state.isFocused) {
                            onCommit(text)
                            text = value
                        }
                        focused = state.isFocused
                    },
            )
            if (unit.isNotEmpty()) {
                Text(
                    text = unit,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun GainControl(label: String, gain: Float, changed: (Float) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        EditableSliderNumberField(
            value = (gain * 100).roundToInt().toString(),
            unit = "%",
            onCommit = { raw ->
                raw.toIntOrNull()?.let { pct ->
                    changed((pct.coerceIn(0, 200)) / 100f)
                }
            },
        )
    }
    GlassSlider(gain, changed, valueRange = 0f..2f)
}

@Composable
internal fun MediaFilePreview(file: ReferencedFile, allowPlayback: Boolean = true) {
    val context = LocalContext.current
    var bitmap by remember(file.uri) { mutableStateOf<Bitmap?>(null) }
    var error by remember(file.uri) { mutableStateOf<String?>(null) }
    LaunchedEffect(file.uri) {
        if (file.type != ReferencedMediaType.Audio) runCatching {
            withContext(Dispatchers.IO) {
                if (file.type == ReferencedMediaType.Image) loadMediaImage(context, file, 1024)
                else MediaFileEngine(context).previewFrame(file, 0)
            }
        }.onSuccess { bitmap = it }.onFailure { error = "プレビューを読み込めませんでした" }
    }
    DisposableEffect(file.uri) { onDispose { bitmap?.recycle() } }
    MediaGlassCard {
        Text(
            text = formatMediaSummary(file),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("media-preview-summary"),
        )
        bitmap?.let { image ->
            val imageBitmap = remember(image) { image.asImageBitmap() }
            Image(imageBitmap, file.name, Modifier.fillMaxWidth().heightIn(max = 260.dp).aspectRatio(image.width.toFloat() / image.height), contentScale = ContentScale.Fit)
        }
        if (file.type == ReferencedMediaType.Audio) Text("♫", style = MaterialTheme.typography.displayLarge)
        Text(file.name, style = MaterialTheme.typography.titleMedium)
        if (file.type == ReferencedMediaType.Audio && allowPlayback) AudioFilePreview(file)
        error?.let { Text(it) }
    }
}

@Composable
private fun AudioFilePreview(file: ReferencedFile) {
    val context = LocalContext.current
    var peaks by remember { mutableStateOf(FloatArray(0)) }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var error by remember { mutableStateOf<String?>(null) }
    val player = remember { MediaPlayer() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(file.uri) {
        runCatching { MediaEditEngine(context).waveform(file) }.onSuccess { peaks = it }.onFailure { error = it.message }
    }
    DisposableEffect(file.uri, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { runCatching { player.pause() }; playing = false }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); player.release() }
    }
    LaunchedEffect(file.uri) {
        runCatching {
            withContext(Dispatchers.IO) { player.setDataSource(context, file.uri) }
            player.setOnPreparedListener { ready = true }
            player.setOnCompletionListener { playing = false }
            player.setOnErrorListener { _, _, _ -> playing = false; error = "音声を再生できませんでした"; true }
            player.prepareAsync()
        }.onFailure { error = "音声を開けませんでした" }
    }
    LaunchedEffect(playing) {
        while (playing) { position = player.currentPosition.toLong(); delay(50) }
    }
    WaveformTimeline(
        peaks = peaks,
        range = 0f..1f,
        position = position.toFloat() / file.durationMillis.coerceAtLeast(1),
        editable = false,
        durationMillis = file.durationMillis.coerceAtLeast(1L),
    ) {}
    GlassMediaButton(if (playing) "プレビューを停止" else "音声をプレビュー", ready) {
        if (playing) player.pause() else player.start()
        playing = !playing
    }
    error?.let { Text(it) }
}

/** Filmstrip Timeline 形式で音声・動画の切り取り両端を選択できるタイムライン。 */
@Composable
internal fun WaveformTimeline(
    peaks: FloatArray,
    range: ClosedFloatingPointRange<Float>,
    position: Float,
    editable: Boolean,
    durationMillis: Long = 1_000L,
    filmstripFrames: List<Bitmap> = emptyList(),
    onRange: (ClosedFloatingPointRange<Float>) -> Unit,
) {
    val currentRange by rememberUpdatedState(range)
    val callback by rememberUpdatedState(onRange)
    val frameBitmaps = remember(filmstripFrames) { filmstripFrames.map { it.asImageBitmap() } }
    val primary = MaterialTheme.colorScheme.primary
    val safeDuration = durationMillis.coerceAtLeast(1L)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0E1117))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(mediaTime(0L), color = Color.White.copy(alpha = 0.55f), fontSize = 10.sp)
            Text(mediaTime(safeDuration / 2L), color = Color.White.copy(alpha = 0.55f), fontSize = 10.sp)
            Text(mediaTime(safeDuration), color = Color.White.copy(alpha = 0.55f), fontSize = 10.sp)
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (editable) 92.dp else 74.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF161B26))
                .testTag("waveform-timeline")
                .pointerInput(editable) {
                    if (editable) {
                        var startHandle = true
                        detectDragGestures(onDragStart = { point ->
                            startHandle = abs(point.x - currentRange.start * size.width) <
                                abs(point.x - currentRange.endInclusive * size.width)
                        }) { change, _ ->
                            change.consume()
                            val value = (change.position.x / size.width).coerceIn(0f, 1f)
                            val selected = currentRange
                            callback(
                                if (startHandle) {
                                    value.coerceAtMost(selected.endInclusive - 0.005f)..selected.endInclusive
                                } else {
                                    selected.start..value.coerceAtLeast(selected.start + 0.005f)
                                },
                            )
                        }
                    }
                },
        ) {
            val cellCount = 10
            val cellWidth = size.width / cellCount
            if (frameBitmaps.isNotEmpty()) {
                for (index in 0 until cellCount) {
                    val bmp = frameBitmaps[(index * frameBitmaps.size) / cellCount]
                    val left = (index * cellWidth).roundToInt()
                    val right = ((index + 1) * cellWidth).roundToInt().coerceAtLeast(left + 1)
                    drawImage(
                        image = bmp,
                        dstOffset = IntOffset(left, 0),
                        dstSize = IntSize(right - left, size.height.roundToInt().coerceAtLeast(1)),
                    )
                }
            }
            // Filmstrip コマ境界とスプロケット演出
            for (index in 1 until cellCount) {
                val x = index * cellWidth
                drawLine(Color.White.copy(alpha = 0.10f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            }
            for (index in 0 until (cellCount * 2)) {
                val x = (index + 0.25f) * (size.width / (cellCount * 2))
                val holeW = (cellWidth * 0.16f).coerceAtLeast(3.dp.toPx())
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.14f),
                    topLeft = Offset(x, 3.dp.toPx()),
                    size = Size(holeW, 3.dp.toPx()),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.14f),
                    topLeft = Offset(x, size.height - 6.dp.toPx()),
                    size = Size(holeW, 3.dp.toPx()),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
            }

            val start = range.start * size.width
            val end = range.endInclusive * size.width
            if (peaks.isNotEmpty()) {
                peaks.forEachIndexed { index, peak ->
                    val x = (index + 0.5f) / peaks.size * size.width
                    val h = maxOf(3.dp.toPx(), peak * size.height * 0.68f)
                    val color = if (x in start..end) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.24f)
                    drawLine(
                        color = color,
                        start = Offset(x, (size.height - h) / 2f),
                        end = Offset(x, (size.height + h) / 2f),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
            }
            if (editable) {
                if (start > 0f) {
                    drawRect(Color.Black.copy(alpha = 0.56f), Offset.Zero, Size(start, size.height))
                }
                if (end < size.width) {
                    drawRect(Color.Black.copy(alpha = 0.56f), Offset(end, 0f), Size(size.width - end, size.height))
                }
                drawRect(
                    color = primary.copy(alpha = 0.14f),
                    topLeft = Offset(start, 0f),
                    size = Size((end - start).coerceAtLeast(1f), size.height),
                )
                drawRect(
                    color = Color.White,
                    topLeft = Offset(start, 0f),
                    size = Size((end - start).coerceAtLeast(1f), size.height),
                    style = Stroke(2.dp.toPx()),
                )
                val handleWidth = 10.dp.toPx()
                val handleHeight = size.height * 0.52f
                val handleTop = (size.height - handleHeight) / 2f
                listOf(start, end).forEach { edgeX ->
                    val clampedEdge = edgeX.coerceIn(handleWidth / 2f, size.width - handleWidth / 2f)
                    drawLine(Color.White, Offset(clampedEdge, 0f), Offset(clampedEdge, size.height), 3.dp.toPx())
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(clampedEdge - handleWidth / 2f, handleTop),
                        size = Size(handleWidth, handleHeight),
                        cornerRadius = CornerRadius(4.dp.toPx()),
                    )
                    drawLine(
                        color = Color(0xFF0E1117),
                        start = Offset(clampedEdge, handleTop + 6.dp.toPx()),
                        end = Offset(clampedEdge, handleTop + handleHeight - 6.dp.toPx()),
                        strokeWidth = 1.6.dp.toPx(),
                    )
                }
            }
            val cursor = position.coerceIn(0f, 1f) * size.width
            drawLine(Color(0xFFFACC15), Offset(cursor, 0f), Offset(cursor, size.height), 2.dp.toPx())
        }
        if (editable) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = mediaTime((safeDuration * range.start).toLong()),
                    color = Color(0xFF38BDF8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = mediaTime((safeDuration * (range.endInclusive - range.start).coerceAtLeast(0f)).toLong()),
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                )
                Text(
                    text = mediaTime((safeDuration * range.endInclusive).toLong()),
                    color = Color(0xFF38BDF8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

internal fun formatMediaBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.JAPAN, "%.2fGB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.JAPAN, "%.1fMB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.JAPAN, "%.1fKB", bytes / 1024.0)
}

internal fun formatMediaSummary(file: ReferencedFile): String = buildString {
    append(file.type.label)
    append("・")
    append(formatMediaBytes(file.sizeBytes))
    if (file.durationMillis > 0L) {
        append("・")
        append(mediaTime(file.durationMillis))
    }
    if (file.isDolbyVision) {
        append("・Dolby Vision")
    }
}

internal fun mediaTime(millis: Long): String = String.format(Locale.JAPAN, "%02d:%02d.%03d", millis / 60000, millis / 1000 % 60, millis % 1000)
