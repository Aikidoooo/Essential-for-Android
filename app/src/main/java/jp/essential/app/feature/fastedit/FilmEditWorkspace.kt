package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.media.MediaPlayer
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.scaledSpringStiffness
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class FilmPanel { Trim, Audio, Adjust, Filter, ClipEffect, Crop, Speed }

internal const val FILM_PREVIEW_RATIO_MIN = 0.25f
internal const val FILM_PREVIEW_RATIO_MAX = 0.62f
internal const val FILM_PREVIEW_RATIO_DEFAULT = 0.40f

/** 素材を中心に据えた単一クリップの編集画面。確定した編集だけを履歴に積む。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilmEditWorkspace(
    file: ReferencedFile,
    settings: FastEditSettings,
    busy: Boolean,
    message: String?,
    onSettingsChange: (FastEditSettings) -> Unit,
    onBack: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onPreview: () -> Unit,
    projectControls: (@Composable (List<Bitmap>, FloatArray?, Float) -> Unit)? = null,
    externalHistory: FilmHistoryControls? = null,
    onPositionChange: (Long) -> Unit = {},
    onEditStart: () -> Unit = {},
    onEditEnd: () -> Unit = {},
    onPlaybackEnd: () -> Unit = {},
    onPlayingChange: (Boolean) -> Unit = {},
    autoPlay: Boolean = false,
    pauseSignal: Int = 0,
    playSignal: Int = 0,
    requestedPosition: Long? = null,
    seekSignal: Int = 0,
    canvasAspect: Float? = null,
    previewAlpha: Float = 1f,
    previewShift: Float = 0f,
    previewShiftY: Float = 0f,
    previewAudioWeight: Float = 1f,
    previewOverlay: (@Composable (Modifier) -> Unit)? = null,
    onText: (() -> Unit)? = null,
    onVisualLayers: (() -> Unit)? = null,
    timelineAssets: FilmTimelineAssets? = null,
    editingFrameRate: Int? = null,
    onFrameStep: ((Int) -> Unit)? = null,
    canStepBack: Boolean = true,
    canStepForward: Boolean = true,
    canvasEditing: Boolean = false,
    canvasHeader: (@Composable () -> Unit)? = null,
    previewSuspended: Boolean = false,
    onCaptions: (() -> Unit)? = null,
    audioKeyframes: List<FilmAudioKeyframe> = emptyList(),
    videoSourceFade: FilmSourceFade? = null,
    audioSourceFade: FilmSourceFade? = null,
    baseFadeGain: Float = 1f,
    previewIdentity: String? = null,
    sourceAudioAvailable: Boolean = true,
    stabilizationAvailable: Boolean = file.type == jp.essential.app.feature.files.ReferencedMediaType.Video,
    onAutoReframe: (() -> Unit)? = null,
    onCancelAutoReframe: (() -> Unit)? = null,
    reverse: Boolean = false,
    speedCurveAvailable: Boolean = true,
    previewHeightFraction: Float? = null,
    onPreviewHeightFractionChange: ((Float) -> Unit)? = null,
    onApplyClipEffectToAll: ((FilmClipEffect, Float) -> Unit)? = null,
    previewScale: Float = 1f,
    previewRotationDeg: Float = 0f,
    previewFlashWhite: Float = 0f,
    previewBlurAmount: Float = 0f,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val motionScale = LocalSystemMotionScale.current
    val isBlankClip = remember(file.uri, file.mimeType) { isFilmBlankClip(file) }
    val blankColor = remember(file.name, isBlankClip) {
        if (isBlankClip) {
            val hex = filmBlankClipColor(file)
            parseFilmTitleHexColor(hex ?: "#000000")?.let { Color(it) } ?: Color.Black
        } else {
            Color.Black
        }
    }

    var player by remember(file.uri, previewIdentity) { mutableStateOf<MediaPlayer?>(null) }
    var decodedSize by remember(file.uri, previewIdentity) { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var ready by remember(file.uri, previewIdentity) { mutableStateOf(false) }
    var playing by remember(file.uri, previewIdentity) { mutableStateOf(false) }
    var consumedPlaySignal by remember(file.uri, previewIdentity) { mutableIntStateOf(0) }
    var seeking by remember(file.uri, previewIdentity) { mutableStateOf(false) }
    val playbackRun = remember(file.uri, previewIdentity) { FilmPlaybackRun() }
    val localVisibility = remember(file.uri, previewIdentity) { FilmPreviewVisibility() }
    val visibility = previewIdentity?.let { LocalFilmVideoPreviewHost.current?.visibilityFor(FilmVideoPreviewIdentity(it, file.uri, true)) } ?: localVisibility
    val carrierAlpha = visibility.carrierAlpha(previewAlpha)
    val active by rememberFilmPreviewActive()
    val diagnostics = LocalFilmPreviewDiagnostics.current
    var position by remember(file.uri, previewIdentity) { mutableLongStateOf(requestedPosition ?: (settings.start * file.durationMillis).toLong()) }
    var selected by remember(file.uri, previewIdentity) { mutableStateOf(projectControls != null) }
    var expanded by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panel by remember(file.uri, previewIdentity) { mutableStateOf<FilmPanel?>(null) }
    var smoothSpeedCurve by remember(file.uri, previewIdentity) { mutableStateOf(true) }
    var colorDraft by remember(file.uri, previewIdentity) { mutableStateOf<FastEditSettings?>(null) }
    var previewFailed by remember(file.uri, previewIdentity) { mutableStateOf(false) }
    var filteredAudioReady by remember(file.uri, previewIdentity) { mutableStateOf(false) }
    LaunchedEffect(settings.audioEnhancement) { filteredAudioReady = false }
    var frameReady by remember(file.uri, previewIdentity) { mutableStateOf(false) }
    var awaitingInitialSeek by remember(file.uri, previewIdentity) { mutableStateOf(false) }
    LaunchedEffect(awaitingInitialSeek, file.uri, previewIdentity) {
        if (awaitingInitialSeek) {
            kotlinx.coroutines.delay(700L)
            awaitingInitialSeek = false
        }
    }
    val undo = remember(file.uri, previewIdentity) { mutableStateListOf<FastEditSettings>() }
    val redo = remember(file.uri, previewIdentity) { mutableStateListOf<FastEditSettings>() }
    var trimBaseline by remember(file.uri, previewIdentity) { mutableStateOf<FastEditSettings?>(null) }
    var trimLatest by remember(file.uri, previewIdentity) { mutableStateOf<FastEditSettings?>(null) }

    val localAssets by produceState(FilmTimelineAssets(), file.uri, timelineAssets, isBlankClip) {
        if (timelineAssets != null) value = timelineAssets
        else if (isBlankClip) value = FilmTimelineAssets()
        else {
            value = FilmTimelineAssets()
            val frames = FilmTimelineMedia.thumbnails(context, file)
            value = FilmTimelineAssets(frames)
            value = FilmTimelineAssets(frames, FilmTimelineMedia.waveform(context, file))
        }
    }
    val thumbnails = (timelineAssets ?: localAssets).frames
    val waveform = (timelineAssets ?: localAssets).waveform
    val start = (settings.start * file.durationMillis).toLong()
    val end = (settings.end * file.durationMillis).toLong()
    val clipEffectSegments = remember(start, end, reverse, settings.speed, settings.speedKeyframes) {
        if (!reverse && end > start && settings.speedKeyframes.isNotEmpty()) {
            filmSpeedSegments(start, end, settings.speedKeyframes, settings.speed)
        } else null
    }

    fun pause() {
        playbackRun.cancel()
        runCatching { player?.let { if (it.isPlaying) it.pause() } }
        playing = false
    }

    fun seek(time: Long) {
        pause()
        position = time.coerceIn(0, file.durationMillis.coerceAtLeast(0))
        if (ready && !isBlankClip) {
            seeking = true
            runCatching { player?.seekTo(position, MediaPlayer.SEEK_CLOSEST) }.onFailure { seeking = false }
        }
    }

    fun rememberUndo(value: FastEditSettings) {
        if (externalHistory != null) return
        undo.add(value)
        if (undo.size > 50) undo.removeAt(0)
        redo.clear()
    }

    fun commit(value: FastEditSettings) {
        if (value == settings || busy) return
        rememberUndo(settings)
        pause()
        onSettingsChange(value)
        seek(((if (reverse) value.end else value.start) * file.durationMillis).toLong())
    }

    val notifyPosition by key(file.uri, previewIdentity) { rememberUpdatedState(onPositionChange) }
    val notifyPlaying by key(file.uri, previewIdentity) { rememberUpdatedState(onPlayingChange) }
    val notifyEnded by key(file.uri, previewIdentity) { rememberUpdatedState(onPlaybackEnd) }

    fun finishPlayback(force: Boolean = false) {
        if (!active || (!force && seeking) || !playbackRun.finish()) return
        pause()
        position = if (reverse) start else end
        filmPreviewDiagnostic(diagnostics, file.name, "playback-finished", position.toString())
        notifyEnded()
    }

    // ブランククリップ選択時はデコーダーを使わず即座に表示準備完了とする
    LaunchedEffect(isBlankClip, previewSuspended, file.uri, previewIdentity) {
        if (isBlankClip && !previewSuspended) {
            ready = true
            frameReady = true
            previewFailed = false
            seeking = false
            if (autoPlay && active) {
                playbackRun.request()
                playing = true
            }
        }
    }

    DisposableEffect(playbackRun) { onDispose { playbackRun.cancel() } }
    LaunchedEffect(position) {
        notifyPosition(position)
        if (diagnostics != null) filmPreviewDiagnostic(diagnostics, file.name, "master-position", position.toString())
    }
    LaunchedEffect(playing, ready, autoPlay) {
        // 自動引継ぎの準備待ちは、一時停止の要求として親へ返さない。
        if (playing || ready || !autoPlay) notifyPlaying(playing)
    }
    LaunchedEffect(playSignal, ready, frameReady, active) {
        if (playSignal > consumedPlaySignal && ready && frameReady && active) {
            consumedPlaySignal = playSignal
            playbackRun.request()
            playing = true
        }
    }
    BackHandler {
        when {
            busy -> Unit
            canvasEditing -> onBack()
            panel != null -> { panel = null; colorDraft = null }
            expanded -> expanded = false
            selected && projectControls == null -> selected = false
            else -> onBack()
        }
    }
    LaunchedEffect(busy) { if (busy) pause() }
    LaunchedEffect(pauseSignal) {
        pause()
        filmPreviewDiagnostic(diagnostics, file.name, "pause-command", pauseSignal.toString())
    }
    LaunchedEffect(previewSuspended) {
        if (previewSuspended) {
            pause()
            player = null
            ready = false
            frameReady = false
        }
    }
    LaunchedEffect(requestedPosition, ready, seekSignal) {
        if (ready && requestedPosition != null && !autoPlay) seek(requestedPosition)
    }
    LaunchedEffect(settings.volume, ready, previewAudioWeight, audioKeyframes, position, audioSourceFade, settings.audioEnhancement, filteredAudioReady) {
        if (ready && !isBlankClip) runCatching {
            val gain = if (settings.audioEnhancement.enabled && filteredAudioReady) 0f
            else settings.volume * previewAudioWeight * filmAudioKeyframeGain(audioKeyframes, position.toDouble()) * (audioSourceFade?.gain(position.toDouble()) ?: 1f)
            val volume = gain.coerceIn(0f, 1f)
            player?.setVolume(volume, volume)
        }
    }
    LaunchedEffect(playing, ready, seeking, frameReady, active, settings.speed, settings.speedKeyframes, isBlankClip) {
        if (isBlankClip) return@LaunchedEffect
        // 逆再生はMediaPlayerが負の速度を扱えないため、反転時刻へのシークで表示する。
        if (!reverse && playing && ready && !seeking && frameReady && active) runCatching {
            player?.let { media ->
                val startSpeed = if (settings.speedKeyframes.isEmpty()) settings.speed else
                    filmSpeedAtSource((settings.start * file.durationMillis).toLong(), (settings.end * file.durationMillis).toLong(), settings.speedKeyframes, settings.speed, position)
                if (filmApplyPlaybackSpeed(media, startSpeed)) filmPreviewDiagnostic(diagnostics, file.name, "playback-speed-applied", startSpeed.toString())
                if (!media.isPlaying) media.start()
                filmPreviewDiagnostic(diagnostics, file.name, "playback-started", position.toString())
            }
        }.onFailure { previewFailed = true; pause() }
        else if (playing) runCatching { player?.let { if (it.isPlaying) it.pause() } }
    }
    // 速度カーブは再生位置の速度を短い間隔で反映する。音声はMediaPlayerのピッチ保持へ任せる。
    LaunchedEffect(playing, ready, seeking, frameReady, active, settings.speedKeyframes, file.durationMillis, settings.start, settings.end, isBlankClip) {
        if (isBlankClip || settings.speedKeyframes.isEmpty() || reverse || !playing || !ready || !active) return@LaunchedEffect
        val startMillis = (settings.start * file.durationMillis).toLong()
        val endMillis = (settings.end * file.durationMillis).toLong()
        var lastAt = 0L
        while (playing) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastAt >= 100L) {
                lastAt = now
                if (!seeking) runCatching {
                    player?.let { media ->
                        val speed = filmSpeedAtSource(startMillis, endMillis, settings.speedKeyframes, settings.speed, media.currentPosition.toLong())
                        if (filmApplyPlaybackSpeed(media, speed)) filmPreviewDiagnostic(diagnostics, file.name, "playback-speed-applied", speed.toString())
                    }
                }
            }
            withFrameNanos { }
        }
    }
    LaunchedEffect(playing, ready, end, reverse, active, settings.speed, editingFrameRate, isBlankClip) {
        if (isBlankClip || reverse || !playing || !ready || !active) return@LaunchedEffect
        while (playing) {
            if (seeking) { withFrameNanos { }; continue }
            val current = runCatching { player?.currentPosition?.toLong() }.getOrNull() ?: break
            // 完了直前にNativePlayerの時計が戻っても、再生中の表示時計は後退させない。
            position = current.coerceAtLeast(position)
            if (current >= end) { finishPlayback(); break }
            withFrameNanos { }
        }
    }
    // ブランククリップの再生時計（MediaPlayer非依存）
    LaunchedEffect(playing, ready, start, end, reverse, active, settings.speed, isBlankClip) {
        if (!isBlankClip || !playing || !ready || !active) return@LaunchedEffect
        val from = position.coerceIn(start, end)
        val clock = SystemClock.elapsedRealtime()
        while (playing) {
            val elapsed = ((SystemClock.elapsedRealtime() - clock) * settings.speed.toDouble()).toLong()
            val target = if (reverse) from - elapsed else from + elapsed
            if ((!reverse && target >= end) || (reverse && target <= start)) {
                position = if (reverse) start else end
                finishPlayback(true)
                break
            }
            position = target
            withFrameNanos { }
        }
    }
    // 逆再生は1フレーム相当ずつ素材時刻を戻して描画し、音声は出さない。
    LaunchedEffect(playing, ready, end, reverse, active, settings.speed, editingFrameRate, isBlankClip) {
        if (isBlankClip || !reverse || !playing || !ready || !active) return@LaunchedEffect
        runCatching { player?.let { if (it.isPlaying) it.pause() } }
        val speed = settings.speed.toDouble()
        val stepMillis = (1000.0 / (editingFrameRate ?: 30)).toLong().coerceAtLeast(40L)
        val from = position.coerceIn(start, end)
        val clock = SystemClock.elapsedRealtime()
        var issuedAt = -stepMillis
        while (playing) {
            val elapsed = SystemClock.elapsedRealtime() - clock
            if (elapsed - issuedAt >= stepMillis) {
                issuedAt = elapsed
                val target = from - (elapsed * speed).toLong()
                if (target <= start) { position = start; finishPlayback(true); break }
                seeking = true
                runCatching { player?.seekTo(target, MediaPlayer.SEEK_CLOSEST) }.onFailure { seeking = false; previewFailed = true; pause(); break }
                position = target
            }
            withFrameNanos { }
        }
    }

    CompositionLocalProvider(LocalContentColor provides Color.White) {
        EditorSurface {
            val keyboardFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { keyboardFocus.requestFocus() }
            fun togglePlayback() {
                if (playing) pause() else {
                    if (reverse) {
                        if (position <= start + 50) {
                            position = end
                            if (!isBlankClip) { seeking = true; player?.seekTo(end, MediaPlayer.SEEK_CLOSEST) }
                        }
                    } else if (position < start || position >= end - 50) {
                        position = start
                        if (!isBlankClip) { seeking = true; player?.seekTo(start, MediaPlayer.SEEK_CLOSEST) }
                    }
                    playbackRun.request()
                    playing = true
                }
            }
            val canTogglePlayback = ready && active && (playing || frameReady) && !busy
            val canMoveBack = ready && !busy && (onFrameStep == null || canStepBack)
            val canMoveForward = ready && !busy && (onFrameStep == null || canStepForward)
            fun moveBack() { if (onFrameStep == null) seek(start) else onFrameStep(-1) }
            fun moveForward() { if (onFrameStep == null) seek(end) else onFrameStep(1) }
            val canUndo = !busy && (externalHistory?.canUndo ?: undo.isNotEmpty())
            val canRedo = !busy && (externalHistory?.canRedo ?: redo.isNotEmpty())
            fun undoEdit() {
                pause()
                if (externalHistory != null) externalHistory.undo()
                else { redo.add(settings); onSettingsChange(undo.removeAt(undo.lastIndex)) }
            }
            fun redoEdit() {
                pause()
                if (externalHistory != null) externalHistory.redo()
                else { undo.add(settings); onSettingsChange(redo.removeAt(redo.lastIndex)) }
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .testTag("film-edit-workspace")
                    .onKeyEvent { event ->
                        if (event.isAltPressed || event.isMetaPressed ||
                            panel != null || canvasEditing || previewSuspended || !active
                        ) {
                            false
                        } else {
                            val action: (() -> Unit)? = if (event.isCtrlPressed && event.key == Key.Z) {
                                if (event.isShiftPressed) {
                                    if (canRedo) ::redoEdit else null
                                } else {
                                    if (canUndo) ::undoEdit else null
                                }
                            } else if (event.isCtrlPressed || event.isShiftPressed) null else when (event.key) {
                                Key.Spacebar -> if (canTogglePlayback) ::togglePlayback else null
                                Key.DirectionLeft -> if (onFrameStep != null && canMoveBack) ::moveBack else null
                                Key.DirectionRight -> if (onFrameStep != null && canMoveForward) ::moveForward else null
                                else -> null
                            }
                            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) action?.invoke()
                            action != null
                        }
                    }
                    .focusRequester(keyboardFocus)
                    .focusable(),
            ) {
                if (canvasHeader != null) {
                    canvasHeader()
                } else {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(EditorBackground)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilmTool(FilmIcon.Home, "編集を閉じる", !busy, showLabel = false, width = 44.dp, onClick = onBack)
                        FilmTool(
                            FilmIcon.Expand,
                            if (expanded) "編集画面に戻す" else "プレビューを拡大",
                            !busy,
                            showLabel = false,
                            width = 44.dp,
                            active = expanded,
                        ) { expanded = !expanded }
                        Spacer(Modifier.weight(1f))
                        FilmTool(FilmIcon.Preview, "編集結果を確認", !busy, showLabel = false, width = 44.dp) { pause(); onPreview() }
                        Spacer(Modifier.width(6.dp))
                        val exportInteraction = remember { MutableInteractionSource() }
                        Button(
                            onClick = { pause(); onExport() },
                            enabled = !busy,
                            interactionSource = exportInteraction,
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF0A0D12),
                                disabledContainerColor = EditorSurfaceElevated,
                                disabledContentColor = EditorTextSecondary,
                            ),
                            modifier = Modifier
                                .height(34.dp)
                                .editorPressMotion(exportInteraction, enabled = !busy, label = "書き出し押下")
                                .testTag("film-export"),
                        ) {
                            Text(if (busy) "処理中…" else "書き出し", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }

                // プレビュー・再生操作・タイムラインの本体領域
                val activeSettings = colorDraft ?: settings
                val splitEnabled = previewHeightFraction != null
                val fractionAnim = remember { Animatable((previewHeightFraction ?: FILM_PREVIEW_RATIO_DEFAULT).coerceIn(FILM_PREVIEW_RATIO_MIN, FILM_PREVIEW_RATIO_MAX)) }
                var isDraggingSplit by remember { mutableStateOf(false) }

                LaunchedEffect(previewHeightFraction, motionScale) {
                    val target = previewHeightFraction ?: return@LaunchedEffect
                    if (!isDraggingSplit) {
                        val clamped = target.coerceIn(FILM_PREVIEW_RATIO_MIN, FILM_PREVIEW_RATIO_MAX)
                        if (motionScale <= 0f) fractionAnim.snapTo(clamped)
                        else fractionAnim.animateTo(
                            clamped,
                            spring(dampingRatio = 0.85f, stiffness = scaledSpringStiffness(440f, motionScale)),
                        )
                    }
                }

                @Composable
                fun PreviewBox(modifier: Modifier) {
                    BoxWithConstraints(
                        modifier
                            .fillMaxWidth()
                            .background(EditorBackground)
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .testTag("film-preview"),
                        contentAlignment = Alignment.Center,
                    ) {
                        val hasStoredSize = file.widthPixels > 0 && file.heightPixels > 0
                        val width = if (hasStoredSize) file.widthPixels else decodedSize.width
                        val height = if (hasStoredSize) file.heightPixels else decodedSize.height
                        val aspect = if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f
                        val turned = settings.rotation % 2 != 0
                        val crop = activeSettings.manualCrop
                        val (left, top, right, bottom) = remember(crop, turned, width, height) {
                            if (turned) crop.previewEdges(height, width) else crop.previewEdges(width, height)
                        }
                        val cropWidth = right - left
                        val cropHeight = bottom - top
                        val mediaAspect = (if (turned) 1f / aspect else aspect) * cropWidth / cropHeight
                        val displayAspect = canvasAspect ?: mediaAspect
                        val displayWidth = minOf(maxWidth, maxHeight * displayAspect)
                        val displayHeight = displayWidth / displayAspect
                        val scaleFrame = filmScalePreviewFrame(displayWidth.value, displayHeight.value, mediaAspect, settings.scaleMode)
                        val videoWidth = scaleFrame.width.dp / cropWidth
                        val videoHeight = scaleFrame.height.dp / cropHeight
                        val clipOpacity = activeSettings.opacity.coerceIn(0f, 1f)
                        val previewShape = RoundedCornerShape(6.dp)

                        Box(
                            Modifier
                                .requiredSize(displayWidth, displayHeight)
                                .clip(previewShape)
                                .background(Color.Black)
                                .border(0.6.dp, Color.White.copy(alpha = 0.10f), previewShape)
                                .testTag("film-preview-content")
                                .semantics { stateDescription = if (frameReady) "映像を表示中" else "映像を準備中" },
                            contentAlignment = Alignment.Center,
                        ) {
                            val frameHost = LocalFilmVideoPreviewHost.current
                            val fallbackThumb = remember(file.uri, isBlankClip, thumbnails) {
                                if (isBlankClip) null else thumbnails.firstOrNull()?.takeUnless { it.isRecycled }
                            }
                            val heldFrame = frameHost?.heldFrameFor(previewIdentity)
                            val bridgeFrame = heldFrame ?: if (!frameReady || seeking || awaitingInitialSeek) fallbackThumb else null
                            val holdBlocking = !previewSuspended && bridgeFrame != null && (!frameReady || seeking || awaitingInitialSeek)
                            // シーク完了後の実描画確定（および並び替え時のSurface再接続）まで、常に背景へ静止画を残して暗転を防ぐ。
                            LaunchedEffect(heldFrame, previewIdentity, frameReady, seeking, awaitingInitialSeek) {
                                if (heldFrame != null && frameReady && !seeking && !awaitingInitialSeek) {
                                    androidx.compose.runtime.withFrameNanos { }
                                    androidx.compose.runtime.withFrameNanos { }
                                    frameHost.clearHeldFrame(previewIdentity)
                                }
                            }
                            if (!previewSuspended && bridgeFrame != null) {
                                val bridgeBitmap = remember(bridgeFrame) { bridgeFrame.asImageBitmap() }
                                Image(
                                    bridgeBitmap,
                                    null,
                                    Modifier.fillMaxSize().graphicsLayer { alpha = clipOpacity },
                                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                )
                            }
                            if (!previewSuspended) key(file.uri) {
                                Box(
                                    Modifier
                                        .requiredSize(scaleFrame.width.dp, scaleFrame.height.dp)
                                        .graphicsLayer {
                                            translationX = (displayWidth.toPx() * previewShift).roundToInt().toFloat()
                                            translationY = (displayHeight.toPx() * previewShiftY).roundToInt().toFloat()
                                            scaleX = previewScale
                                            scaleY = previewScale
                                            rotationZ = previewRotationDeg
                                            renderEffect = if (previewBlurAmount > 0.01f && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                                                val radiusPx = (previewBlurAmount * 14f).coerceAtLeast(0.5f)
                                                android.graphics.RenderEffect.createBlurEffect(
                                                    radiusPx,
                                                    radiusPx,
                                                    android.graphics.Shader.TileMode.CLAMP,
                                                ).asComposeRenderEffect()
                                            } else null
                                            clip = true
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isBlankClip) {
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .graphicsLayer {
                                                    alpha = carrierAlpha * clipOpacity
                                                    rotationZ = crop.straightenDeg
                                                    scaleX = if (settings.mirror) -1f else 1f
                                                    scaleY = if (settings.flip) -1f else 1f
                                                }
                                                .background(blankColor),
                                        )
                                    } else {
                                        FilmVideoPreview(
                                            file,
                                            Modifier
                                                .requiredSize(if (turned) videoHeight else videoWidth, if (turned) videoWidth else videoHeight)
                                                .graphicsLayer {
                                                    alpha = (if (holdBlocking) 0f else carrierAlpha) * clipOpacity
                                                    translationX = videoWidth.toPx() * (.5f - (left + right) / 2f)
                                                    translationY = videoHeight.toPx() * (.5f - (top + bottom) / 2f)
                                                    rotationZ = settings.rotation * 90f + crop.straightenDeg
                                                    scaleX = if (settings.mirror) -1f else 1f
                                                    scaleY = if (settings.flip) -1f else 1f
                                                },
                                            onPrepared = {
                                                if (!hasStoredSize) decodedSize = androidx.compose.ui.unit.IntSize(it.videoWidth, it.videoHeight)
                                                if (!autoPlay || !frameReady) it.setVolume(0f, 0f)
                                                if (!autoPlay && it.isPlaying) it.pause()
                                                player = it; ready = true; previewFailed = false
                                                it.setOnSeekCompleteListener {
                                                    seeking = false
                                                    awaitingInitialSeek = false
                                                    filmPreviewDiagnostic(diagnostics, file.name, "main-seek-complete", position.toString())
                                                }
                                                seeking = true
                                                val initialPosition = (requestedPosition ?: start).coerceIn(start, end)
                                                // 接続相手として既に再生中なら、その素材時計を主映像へ引き継ぐ。
                                                if (autoPlay && frameReady && (it.currentPosition.toLong() == initialPosition || it.isPlaying && it.currentPosition.toLong() in initialPosition until end)) {
                                                    seeking = false; awaitingInitialSeek = false; position = it.currentPosition.toLong()
                                                } else {
                                                    awaitingInitialSeek = true
                                                    it.seekTo(initialPosition, MediaPlayer.SEEK_CLOSEST)
                                                    position = initialPosition
                                                }
                                                if (autoPlay && active) { playbackRun.request(); playing = true }
                                            },
                                            onStopped = { pause(); notifyPlaying(false) },
                                            onError = { previewFailed = true; ready = false; frameReady = false; awaitingInitialSeek = false; pause(); notifyPlaying(false) },
                                            onEnded = { finishPlayback() },
                                            onFrameAvailable = {
                                                frameReady = true
                                            },
                                            brightness = activeSettings.brightness,
                                            saturation = activeSettings.saturation,
                                            grading = activeSettings.grading,
                                            outputVisible = previewAlpha > 0f,
                                            onFrameUnavailable = { frameReady = false },
                                            identity = previewIdentity,
                                            primaryPreview = true,
                                            contrast = activeSettings.contrast,
                                            filterPreset = activeSettings.filterPreset,
                                            filterIntensity = activeSettings.filterIntensity,
                                            vignette = activeSettings.vignette,
                                            grain = activeSettings.grain,
                                            shadows = activeSettings.shadows,
                                            midtones = activeSettings.midtones,
                                            highlights = activeSettings.highlights,
                                            mixer = activeSettings.mixer,
                                            clipEffect = filmClipEffectFrame(activeSettings, position, start, end, reverse, clipEffectSegments)
                                                .forCrop(
                                                    videoWidth.value,
                                                    videoHeight.value,
                                                    FilmClipSampleBounds(left, top, right, bottom),
                                                    settings.rotation,
                                                    settings.mirror,
                                                    settings.flip,
                                                ),
                                        )
                                    }
                                }
                            }
                            if (!previewSuspended && (videoSourceFade?.active == true || baseFadeGain < 1f)) {
                                val gain = (videoSourceFade?.gain(position.toDouble()) ?: 1f) * baseFadeGain
                                Canvas(
                                    Modifier
                                        .fillMaxSize()
                                        .testTag("film-clip-fade-preview")
                                        .semantics { stateDescription = "${(gain * 100).toInt()}%" },
                                ) { drawRect(Color.Black.copy(alpha = 1 - gain)) }
                            }
                            if (!previewSuspended) previewOverlay?.invoke(Modifier.fillMaxSize())
                            if (!previewSuspended && previewFlashWhite > 0.001f) {
                                Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = previewFlashWhite.coerceIn(0f, 1f))))
                            }
                        }
                        if (previewFailed) {
                            Box(
                                Modifier
                                    .editorStudioPill(14)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("この形式はプレビューできません", color = Color.White, fontSize = 12.sp)
                            }
                        }
                        if (busy) {
                            Box(
                                Modifier
                                    .editorStudioPill(18, accented = true)
                                    .padding(10.dp),
                            ) {
                                CircularProgressIndicator(color = EditorAccent, modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                            }
                        }
                        // アクティブな編集状態（速度・逆再生・エフェクト・LUT）だけをプレビュー外周に重ならない最小ピルで示す
                        val telemetryChips = buildList {
                            if (reverse) add("逆再生")
                            if (activeSettings.speed != 1f) add(String.format(Locale.ROOT, "%.2g×", activeSettings.speed))
                            if (activeSettings.clipEffect != FilmClipEffect.None) add(filmClipEffectDescriptor(activeSettings.clipEffect).label)
                            if (activeSettings.filterPreset != FilmFilterPreset.Original) add(activeSettings.filterPreset.label)
                        }
                        if (telemetryChips.isNotEmpty() && !previewFailed) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp)
                                    .editorStudioPill(12)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                telemetryChips.forEachIndexed { idx, chip ->
                                    if (idx > 0) Text("·", color = EditorTextSecondary, fontSize = 10.sp)
                                    Text(
                                        text = chip,
                                        color = Color(0xFFDCEBFF),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                            }
                        }
                    }
                }

                @Composable
                fun TransportBar() {
                    if (!canvasEditing) BoxWithConstraints(
                        Modifier
                            .fillMaxWidth()
                            .background(EditorBackground)
                            .padding(horizontal = 12.dp, vertical = 3.dp),
                    ) {
                        val controlWidth = minOf(42.dp, maxWidth / 8)
                        Row(
                            Modifier
                                .align(Alignment.CenterStart)
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilmTool(FilmIcon.Zoom, "タイムラインの拡大率を変更", !busy, showLabel = false, width = 34.dp) {
                                zoom = if (zoom >= 2f) .5f else zoom * 2
                            }
                            Text(
                                text = if (zoom < 1f) "0.5×" else "${zoom.toInt()}×",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.80f),
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                modifier = Modifier.padding(end = 4.dp),
                            )
                        }
                        Row(
                            Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilmTool(
                                FilmIcon.Previous,
                                if (onFrameStep == null) "範囲の先頭へ" else "1フレーム戻る",
                                canMoveBack,
                                showLabel = false,
                                width = controlWidth,
                                onClick = ::moveBack,
                            )
                            val playInteraction = remember { MutableInteractionSource() }
                            Box(
                                Modifier
                                    .size(width = controlWidth, height = 36.dp)
                                    .editorPressMotion(playInteraction, enabled = canTogglePlayback, label = "再生押下")
                                    .clip(CircleShape)
                                    .background(if (playing) EditorAccent else Color.White)
                                    .graphicsLayer { alpha = if (canTogglePlayback) 1f else 0.34f }
                                    .clickable(
                                        enabled = canTogglePlayback,
                                        interactionSource = playInteraction,
                                        indication = null,
                                        role = androidx.compose.ui.semantics.Role.Button,
                                        onClick = ::togglePlayback,
                                    )
                                    .semantics { contentDescription = if (playing) "一時停止" else "再生" },
                                contentAlignment = Alignment.Center,
                            ) {
                                FilmIconImage(
                                    if (playing) FilmIcon.Pause else FilmIcon.Play,
                                    tint = Color(0xFF05070B),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            FilmTool(
                                FilmIcon.Next,
                                if (onFrameStep == null) "範囲の末尾へ" else "1フレーム進む",
                                canMoveForward,
                                showLabel = false,
                                width = controlWidth,
                                onClick = ::moveForward,
                            )
                        }
                        Row(
                            Modifier
                                .align(Alignment.CenterEnd)
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilmTool(FilmIcon.Undo, "元に戻す", canUndo, showLabel = false, width = 36.dp, onClick = ::undoEdit)
                            FilmTool(FilmIcon.Redo, "やり直す", canRedo, showLabel = false, width = 36.dp, onClick = ::redoEdit)
                        }
                    }
                }

                @Composable
                fun ToolsAndTimeline(timelineContainerModifier: Modifier, fillProjectTimeline: Boolean) {
                    val hasCustomTrim = settings.start > 0.001f || settings.end < 0.999f
                    val hasAudioMod = sourceAudioAvailable && (settings.volume != 1f || settings.audioEnhancement.enabled)
                    val hasAdjustMod = settings.brightness != 0f || settings.contrast != 1f ||
                        !settings.grading.isIdentity || !settings.mixer.isIdentity || settings.saturation != 1f || settings.shadows != 0f || settings.midtones != 0f ||
                        settings.highlights != 0f || settings.vignette > 0f || settings.grain > 0f ||
                        settings.opacity < 1f || settings.videoStabilization
                    val hasFilterMod = settings.filterPreset != FilmFilterPreset.Original
                    val hasEffectMod = settings.clipEffect != FilmClipEffect.None
                    val hasCropMod = settings.manualCrop != FilmManualCrop()
                    val hasSpeedMod = settings.speed != 1f || settings.speedKeyframes.isNotEmpty()
                    Column(timelineContainerModifier) {
                        if (projectControls == null) {
                            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                                Row(
                                    Modifier
                                        .align(Alignment.Center)
                                        .editorStudioPill(12)
                                        .padding(horizontal = 10.dp, vertical = 3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = filmTime(position),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                        modifier = Modifier.testTag("film-playhead-time"),
                                    )
                                    Text("/", fontSize = 11.sp, color = EditorTextSecondary)
                                    Text(
                                        text = filmTime(file.durationMillis),
                                        fontSize = 11.sp,
                                        color = EditorTextSecondary,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                            }
                        }
                        if (fillProjectTimeline && projectControls != null) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                projectControls.invoke(thumbnails, waveform, zoom)
                            }
                        } else {
                            projectControls?.invoke(thumbnails, waveform, zoom)
                        }
                        if (projectControls == null) {
                            FilmTimeline(
                                file.durationMillis,
                                position,
                                settings,
                                thumbnails,
                                waveform,
                                selected,
                                !busy,
                                zoom,
                                onSelect = { selected = true },
                                onSeek = ::seek,
                                onTrimStart = { pause(); trimBaseline = settings; trimLatest = settings; onEditStart() },
                                onTrimChange = { trimLatest = it; onSettingsChange(it) },
                                onTrimEnd = {
                                    val final = trimLatest ?: settings
                                    trimBaseline?.let { if (it != final) rememberUndo(it) }
                                    trimBaseline = null; trimLatest = null
                                    onEditEnd()
                                    seek(((if (reverse) final.end else final.start) * file.durationMillis).toLong())
                                },
                                onImport = { pause(); onImport() },
                                height = 206.dp,
                            )
                        }
                        message?.let {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 3.dp)
                                    .editorStudioPill(12, accented = true)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    it,
                                    color = Color(0xFFDCEBFF),
                                    fontSize = 11.sp,
                                    maxLines = 2,
                                )
                            }
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .editorStudioPill(18)
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (selected && projectControls == null) {
                                FilmTool(FilmIcon.Back, "選択を解除", !busy, showLabel = false, width = 36.dp) { selected = false }
                            }
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("film-tools"),
                                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                            ) {
                                if (selected) FilmTool(FilmIcon.Trim, "トリミング", !busy, active = hasCustomTrim) { panel = FilmPanel.Trim }
                                FilmTool(FilmIcon.Audio, "オーディオ", !busy && sourceAudioAvailable, active = hasAudioMod) { panel = FilmPanel.Audio }
                                FilmTool(FilmIcon.Adjust, "調整", !busy, active = hasAdjustMod) { panel = FilmPanel.Adjust }
                                FilmTool(FilmIcon.Filter, "フィルター", !busy, active = hasFilterMod) { panel = FilmPanel.Filter }
                                if (file.type == jp.essential.app.feature.files.ReferencedMediaType.Video) {
                                    FilmTool(
                                        FilmIcon.ClipEffect,
                                        "クリップ効果",
                                        !busy,
                                        active = hasEffectMod,
                                        modifier = Modifier.testTag("film-clip-effect"),
                                    ) { panel = FilmPanel.ClipEffect }
                                    FilmTool(
                                        FilmIcon.CropFrame,
                                        "クロップ",
                                        !busy,
                                        active = hasCropMod,
                                        modifier = Modifier.testTag("film-manual-crop"),
                                    ) { panel = FilmPanel.Crop }
                                }
                                FilmTool(FilmIcon.Speed, "速度", !busy, active = hasSpeedMod) { pause(); panel = FilmPanel.Speed }
                                onAutoReframe?.let { action ->
                                    FilmTool(FilmIcon.AutoReframe, "自動リフレーム", !busy, modifier = Modifier.testTag("film-auto-reframe")) { pause(); action() }
                                }
                                onCancelAutoReframe?.let { action ->
                                    FilmTool(FilmIcon.Back, "解析を中止", true, active = true, modifier = Modifier.testTag("film-auto-reframe-cancel"), onClick = action)
                                }
                                onText?.let { action -> FilmTool(FilmIcon.Text, "テキスト", !busy) { pause(); action() } }
                                onVisualLayers?.let { action -> FilmTool(FilmIcon.LayerMove, "レイヤー", !busy) { pause(); action() } }
                                onCaptions?.let { action -> FilmTool(FilmIcon.Captions, "字幕", !busy) { pause(); action() } }
                                if (selected) {
                                    if (canvasAspect != null) {
                                        FilmTool(
                                            FilmIcon.Expand,
                                            if (settings.scaleMode == FilmScaleMode.Fill) "フィル" else "フィット",
                                            !busy,
                                            active = settings.scaleMode == FilmScaleMode.Fill,
                                            modifier = Modifier.testTag("film-scale-mode"),
                                        ) {
                                            commit(settings.copy(scaleMode = if (settings.scaleMode == FilmScaleMode.Fill) FilmScaleMode.Fit else FilmScaleMode.Fill))
                                        }
                                    }
                                    FilmTool(FilmIcon.Mirror, "ミラー", !busy, active = settings.mirror) { commit(settings.copy(mirror = !settings.mirror)) }
                                    FilmTool(FilmIcon.Flip, "反転", !busy, active = settings.flip) { commit(settings.copy(flip = !settings.flip)) }
                                    FilmTool(FilmIcon.Rotate, "回転", !busy, active = settings.rotation != 0) { commit(settings.copy(rotation = (settings.rotation + 1) % 4)) }
                                    FilmTool(FilmIcon.Reset, "リセット", !busy) { commit(FastEditSettings()) }
                                }
                                if (projectControls == null) {
                                    FilmTool(FilmIcon.File, if (selected) "置き換え" else "ファイル", !busy) { pause(); onImport() }
                                }
                                if (!selected) {
                                    FilmTool(FilmIcon.Trim, "トリミング", !busy, active = hasCustomTrim) { selected = true; panel = FilmPanel.Trim }
                                }
                            }
                        }
                    }
                }

                if (splitEnabled) {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val density = LocalDensity.current
                        val bodyHeight = maxHeight
                        val bodyHeightPx = with(density) { bodyHeight.toPx() }.coerceAtLeast(1f)
                        Column(Modifier.fillMaxSize()) {
                            if (expanded || canvasEditing) {
                                PreviewBox(Modifier.weight(1f))
                                TransportBar()
                            } else {
                                val maxPreviewHeight = (bodyHeight - 210.dp).coerceAtLeast(120.dp)
                                val previewHeight = (bodyHeight * fractionAnim.value).coerceIn(110.dp, maxPreviewHeight)
                                PreviewBox(Modifier.height(previewHeight))
                                TransportBar()
                                // プレビュー／タイムライン境界のガラスピルドラッグハンドル（Progressive Motion）
                                val pillWidthScale by animateFloatAsState(
                                    targetValue = if (isDraggingSplit) 1.28f else 1f,
                                    animationSpec = if (motionScale <= 0f) snap() else spring(
                                        dampingRatio = 0.8f,
                                        stiffness = scaledSpringStiffness(520f, motionScale),
                                    ),
                                    label = "境界ハンドル幅",
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(22.dp)
                                        .pointerInput(bodyHeightPx, onPreviewHeightFractionChange) {
                                            detectTapGestures(
                                                onDoubleTap = {
                                                    onPreviewHeightFractionChange?.invoke(FILM_PREVIEW_RATIO_DEFAULT)
                                                    scope.launch {
                                                        if (motionScale <= 0f) fractionAnim.snapTo(FILM_PREVIEW_RATIO_DEFAULT)
                                                        else fractionAnim.animateTo(
                                                            FILM_PREVIEW_RATIO_DEFAULT,
                                                            spring(dampingRatio = 0.84f, stiffness = scaledSpringStiffness(420f, motionScale)),
                                                        )
                                                    }
                                                },
                                            )
                                        }
                                        .pointerInput(bodyHeightPx, onPreviewHeightFractionChange) {
                                            val tracker = VelocityTracker()
                                            detectVerticalDragGestures(
                                                onDragStart = {
                                                    isDraggingSplit = true
                                                    tracker.resetTracking()
                                                },
                                                onVerticalDrag = { change, dragAmount ->
                                                    change.consume()
                                                    tracker.addPosition(change.uptimeMillis, change.position)
                                                    val current = fractionAnim.value
                                                    val delta = dragAmount / bodyHeightPx
                                                    val raw = current + delta
                                                    // 境界外は控えめな弾性抵抗を掛けて跳ね戻りを演出する。
                                                    val resisted = when {
                                                        raw < FILM_PREVIEW_RATIO_MIN -> FILM_PREVIEW_RATIO_MIN - (FILM_PREVIEW_RATIO_MIN - raw) * 0.25f
                                                        raw > FILM_PREVIEW_RATIO_MAX -> FILM_PREVIEW_RATIO_MAX + (raw - FILM_PREVIEW_RATIO_MAX) * 0.25f
                                                        else -> raw
                                                    }
                                                    scope.launch {
                                                        fractionAnim.snapTo(resisted.coerceIn(0.18f, 0.70f))
                                                    }
                                                    onPreviewHeightFractionChange?.invoke(raw.coerceIn(FILM_PREVIEW_RATIO_MIN, FILM_PREVIEW_RATIO_MAX))
                                                },
                                                onDragEnd = {
                                                    isDraggingSplit = false
                                                    val velocityFraction = tracker.calculateVelocity().y / bodyHeightPx
                                                    val projected = (fractionAnim.value + velocityFraction * 0.06f)
                                                        .coerceIn(FILM_PREVIEW_RATIO_MIN, FILM_PREVIEW_RATIO_MAX)
                                                    val snapped = if (abs(projected - FILM_PREVIEW_RATIO_DEFAULT) < 0.02f) {
                                                        FILM_PREVIEW_RATIO_DEFAULT
                                                    } else {
                                                        projected
                                                    }
                                                    onPreviewHeightFractionChange?.invoke(snapped)
                                                    scope.launch {
                                                        if (motionScale <= 0f) fractionAnim.snapTo(snapped)
                                                        else fractionAnim.animateTo(
                                                            targetValue = snapped,
                                                            animationSpec = spring(
                                                                dampingRatio = 0.84f,
                                                                stiffness = scaledSpringStiffness(420f, motionScale),
                                                            ),
                                                            initialVelocity = velocityFraction,
                                                        )
                                                    }
                                                },
                                                onDragCancel = {
                                                    isDraggingSplit = false
                                                    val clamped = fractionAnim.value.coerceIn(FILM_PREVIEW_RATIO_MIN, FILM_PREVIEW_RATIO_MAX)
                                                    onPreviewHeightFractionChange?.invoke(clamped)
                                                    scope.launch {
                                                        if (motionScale <= 0f) fractionAnim.snapTo(clamped)
                                                        else fractionAnim.animateTo(
                                                            clamped,
                                                            spring(dampingRatio = 0.84f, stiffness = scaledSpringStiffness(420f, motionScale)),
                                                        )
                                                    }
                                                },
                                            )
                                        }
                                        .testTag("film-preview-split-handle"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width((44f * pillWidthScale).dp)
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(if (isDraggingSplit) EditorAccent else Color.White.copy(alpha = 0.36f)),
                                    )
                                }
                                AnimatedVisibility(
                                    visible = !expanded && !canvasEditing,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    enter = expandVertically(animationSpec = spring(dampingRatio = 1f, stiffness = 380f)) + fadeIn(animationSpec = spring(stiffness = 380f)),
                                    exit = shrinkVertically(animationSpec = spring(dampingRatio = 1f, stiffness = 380f)) + fadeOut(animationSpec = spring(stiffness = 380f)),
                                ) {
                                    ToolsAndTimeline(Modifier.fillMaxSize(), fillProjectTimeline = true)
                                }
                            }
                        }
                    }
                } else {
                    PreviewBox(Modifier.weight(if (expanded || canvasEditing) 1f else 1.2f))
                    TransportBar()
                    AnimatedVisibility(
                        visible = !expanded && !canvasEditing,
                        enter = expandVertically(animationSpec = spring(dampingRatio = 1f, stiffness = 380f)) + fadeIn(animationSpec = spring(stiffness = 380f)),
                        exit = shrinkVertically(animationSpec = spring(dampingRatio = 1f, stiffness = 380f)) + fadeOut(animationSpec = spring(stiffness = 380f)),
                    ) {
                        ToolsAndTimeline(Modifier.fillMaxWidth(), fillProjectTimeline = false)
                    }
                }
            }

            panel?.let { activePanel ->
                var draft by remember(activePanel) { mutableStateOf(settings) }
                var speedKeyTime by remember(activePanel) { mutableStateOf<Long?>(null) }
                var selectedEffectCategory by remember(activePanel) { mutableStateOf<FilmClipEffectCategory?>(null) }
                var selectedSpeedPreset by remember(activePanel) { mutableStateOf<FilmSpeedCurvePreset?>(null) }

                EditorToolSheet(onDismissRequest = { panel = null; colorDraft = null }) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 560.dp)
                            .navigationBarsPadding()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        EditorPanelTitle(
                            when (activePanel) {
                                FilmPanel.Trim -> "トリミング"
                                FilmPanel.Audio -> "オーディオ"
                                FilmPanel.Adjust -> "調整"
                                FilmPanel.Filter -> "フィルター"
                                FilmPanel.ClipEffect -> "クリップ効果"
                                FilmPanel.Crop -> "クロップ"
                                FilmPanel.Speed -> "速度"
                            },
                        )
                        Column(
                            Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            when (activePanel) {
                                FilmPanel.Speed -> {
                                    val windowStart = (draft.start * file.durationMillis).toLong()
                                    val windowEnd = (draft.end * file.durationMillis).toLong()
                                    if (draft.speedKeyframes.isEmpty()) {
                                        Text(
                                            text = String.format(Locale.ROOT, "%.2f×", draft.speed),
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Slider(
                                            draft.speed,
                                            { draft = draft.copy(speed = it) },
                                            valueRange = FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM,
                                            modifier = Modifier.testTag("film-speed-slider"),
                                        )
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                            listOf(.1f, .5f, 1f, 2f, 10f).forEach { speed ->
                                                TextButton(onClick = { draft = draft.copy(speed = speed) }) {
                                                    Text("${speed}×", style = TextStyle(fontFeatureSettings = "tnum"))
                                                }
                                            }
                                        }
                                        if (speedCurveAvailable) {
                                            Row(
                                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                FilmSpeedCurvePreset.entries.forEach { preset ->
                                                    FilterChip(
                                                        selected = selectedSpeedPreset == preset,
                                                        onClick = {
                                                            selectedSpeedPreset = preset
                                                            val generated = generateSpeedCurveKeyframes(
                                                                preset = preset,
                                                                smooth = smoothSpeedCurve,
                                                                windowStartMillis = windowStart,
                                                                windowEndMillis = windowEnd,
                                                            )
                                                            draft = draft.copy(speedKeyframes = generated)
                                                            speedKeyTime = generated.firstOrNull()?.sourceMillis
                                                        },
                                                        label = { Text(preset.label) },
                                                        modifier = Modifier.testTag("film-speed-preset-${preset.name}"),
                                                    )
                                                }
                                            }
                                            TextButton(
                                                onClick = {
                                                    draft = draft.copy(
                                                        speedKeyframes = defaultFilmSpeedKeyframes(windowStart, windowEnd, draft.speed),
                                                    )
                                                    speedKeyTime = draft.speedKeyframes.firstOrNull()?.sourceMillis
                                                },
                                                modifier = Modifier.fillMaxWidth().testTag("film-speed-curve-add"),
                                            ) { Text("速度カーブを追加") }
                                        }
                                    } else {
                                        val curve = draft.speedKeyframes
                                        val selectedKey = curve.firstOrNull { it.sourceMillis == speedKeyTime } ?: curve.first()
                                        Row(
                                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            FilmSpeedCurvePreset.entries.forEach { preset ->
                                                FilterChip(
                                                    selected = selectedSpeedPreset == preset,
                                                    onClick = {
                                                        selectedSpeedPreset = preset
                                                        val generated = generateSpeedCurveKeyframes(
                                                            preset = preset,
                                                            smooth = smoothSpeedCurve,
                                                            windowStartMillis = windowStart,
                                                            windowEndMillis = windowEnd,
                                                        )
                                                        draft = draft.copy(speedKeyframes = generated)
                                                        speedKeyTime = generated.firstOrNull()?.sourceMillis
                                                    },
                                                    label = { Text(preset.label) },
                                                    modifier = Modifier.testTag("film-speed-preset-${preset.name}"),
                                                )
                                            }
                                        }
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text("スムーズ補間", fontSize = 13.sp)
                                            Switch(
                                                checked = smoothSpeedCurve,
                                                onCheckedChange = { enabled ->
                                                    smoothSpeedCurve = enabled
                                                    selectedSpeedPreset?.let { preset ->
                                                        val generated = generateSpeedCurveKeyframes(
                                                            preset = preset,
                                                            smooth = enabled,
                                                            windowStartMillis = windowStart,
                                                            windowEndMillis = windowEnd,
                                                        )
                                                        draft = draft.copy(speedKeyframes = generated)
                                                        speedKeyTime = generated.firstOrNull()?.sourceMillis
                                                    }
                                                },
                                                modifier = Modifier.testTag("film-speed-curve-smooth"),
                                            )
                                        }
                                        Canvas(Modifier.fillMaxWidth().height(72.dp).testTag("film-speed-curve")) {
                                            val width = size.width.coerceAtLeast(1f)
                                            val height = size.height.coerceAtLeast(1f)
                                            fun x(millis: Long) = ((millis - windowStart).toFloat() / (windowEnd - windowStart).coerceAtLeast(1L)) * width
                                            fun y(speed: Float) = height - (speed - FILM_SPEED_MINIMUM) / (FILM_SPEED_MAXIMUM - FILM_SPEED_MINIMUM) * height
                                            drawLine(Color(0x55FFFFFF), Offset(0f, y(1f)), Offset(width, y(1f)), strokeWidth = 1f)
                                            curve.zipWithNext().forEach { (left, right) ->
                                                drawLine(
                                                    Color.White,
                                                    Offset(x(left.sourceMillis), y(left.speed)),
                                                    Offset(x(right.sourceMillis), y(right.speed)),
                                                    strokeWidth = 2f,
                                                )
                                            }
                                            curve.forEach { key ->
                                                drawCircle(
                                                    if (key == selectedKey) Color(0xFFFFC857) else Color.White,
                                                    4f,
                                                    Offset(x(key.sourceMillis), y(key.speed)),
                                                )
                                            }
                                        }
                                        Row(
                                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            curve.forEachIndexed { index, key ->
                                                FilterChip(
                                                    selected = key == selectedKey,
                                                    onClick = { speedKeyTime = key.sourceMillis },
                                                    label = {
                                                        Text(
                                                            "${filmTime(key.sourceMillis)} ${String.format(Locale.ROOT, "%.2f", key.speed)}×",
                                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                                        )
                                                    },
                                                    modifier = Modifier.testTag("film-speed-key-$index"),
                                                )
                                            }
                                        }
                                        Text(
                                            "${filmTime(selectedKey.sourceMillis)} — ${String.format(Locale.ROOT, "%.2f", selectedKey.speed)}×",
                                            fontSize = 12.sp,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                        )
                                        Slider(
                                            selectedKey.speed,
                                            { value ->
                                                selectedSpeedPreset = null
                                                draft = draft.copy(
                                                    speedKeyframes = curve.map { if (it.sourceMillis == selectedKey.sourceMillis) it.copy(speed = value) else it },
                                                )
                                            },
                                            valueRange = FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM,
                                            modifier = Modifier.testTag("film-speed-key-speed"),
                                        )
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TextButton(
                                                onClick = {
                                                    selectedSpeedPreset = null
                                                    val target = position.coerceIn(windowStart, windowEnd)
                                                    val speed = filmSpeedAtSource(windowStart, windowEnd, curve, draft.speed, target)
                                                    val next = (curve.filterNot { abs(it.sourceMillis - target) < 50 } + FilmSpeedKeyframe(target, speed)).sortedBy { it.sourceMillis }
                                                    if (next.size <= FILM_SPEED_KEYFRAME_MAXIMUM) {
                                                        draft = draft.copy(speedKeyframes = next)
                                                        speedKeyTime = target
                                                    }
                                                },
                                                modifier = Modifier.testTag("film-speed-key-add"),
                                            ) { Text("現在位置にキー") }
                                            TextButton(
                                                onClick = {
                                                    if (curve.size > 1) {
                                                        selectedSpeedPreset = null
                                                        val next = curve.filterNot { it.sourceMillis == selectedKey.sourceMillis }
                                                        draft = draft.copy(speedKeyframes = next)
                                                        speedKeyTime = next.firstOrNull()?.sourceMillis
                                                    }
                                                },
                                                enabled = curve.size > 1,
                                                modifier = Modifier.testTag("film-speed-key-remove"),
                                            ) { Text("このキーを削除") }
                                        }
                                        TextButton(
                                            onClick = {
                                                selectedSpeedPreset = null
                                                draft = draft.copy(speedKeyframes = emptyList())
                                                speedKeyTime = null
                                            },
                                            modifier = Modifier.fillMaxWidth().testTag("film-speed-curve-clear"),
                                        ) { Text("カーブを解除") }
                                    }
                                }
                                FilmPanel.Trim -> {
                                    Text(
                                        "${filmTime((draft.start * file.durationMillis).toLong())} — ${filmTime((draft.end * file.durationMillis).toLong())}",
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                    val minimum = editingFrameRate?.let { filmMinimumFraction(file.durationMillis, draft.speed, it) } ?: .01f
                                    RangeSlider(
                                        value = draft.start..draft.end,
                                        onValueChange = {
                                            if (it.endInclusive - it.start >= minimum.coerceAtMost(draft.end - draft.start)) {
                                                draft = draft.copy(start = it.start, end = it.endInclusive)
                                            }
                                        },
                                    )
                                }
                                FilmPanel.Audio -> {
                                    Text(
                                        "音量 ${(draft.volume * 100).toInt()}%",
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                    Slider(
                                        draft.volume,
                                        { draft = draft.copy(volume = it) },
                                        valueRange = 0f..2f,
                                        modifier = Modifier.testTag("film-volume-slider"),
                                    )
                                    if (draft.volume > 1f) Text("100%を超える増幅は書き出し時に反映されます", fontSize = 11.sp, color = Color.LightGray)
                                    TextButton(onClick = { draft = draft.copy(volume = if (draft.volume == 0f) 1f else 0f) }) {
                                        Text(if (draft.volume == 0f) "消音を解除" else "消音")
                                    }
                                    FilmAudioEnhancementControls(
                                        value = draft.audioEnhancement,
                                        tag = "film-audio-enhancement",
                                        onChange = { draft = draft.copy(audioEnhancement = it) },
                                    )
                                }
                                FilmPanel.Adjust -> {
                                    PhotoAdjustmentControl("明るさ", "${(draft.brightness * 100).toInt()}%", draft.brightness, -.5f.. .5f, "film-brightness-slider") {
                                        draft = draft.copy(brightness = it); colorDraft = draft
                                    }
                                    PhotoAdjustmentControl("コントラスト", "${(draft.contrast * 100).toInt()}%", draft.contrast, 0f..2f, "film-contrast-slider") {
                                        draft = draft.copy(contrast = it); colorDraft = draft
                                    }
                                    PhotoAdjustmentControl("シャドウ", "${(draft.shadows * 100).toInt()}", draft.shadows, -1f..1f, "film-shadows-slider") {
                                        draft = draft.copy(shadows = it); colorDraft = draft
                                    }
                                    PhotoAdjustmentControl("中間調", "${(draft.midtones * 100).toInt()}", draft.midtones, -1f..1f, "film-midtones-slider") {
                                        draft = draft.copy(midtones = it); colorDraft = draft
                                    }
                                    PhotoAdjustmentControl("ハイライト", "${(draft.highlights * 100).toInt()}", draft.highlights, -1f..1f, "film-highlights-slider") {
                                        draft = draft.copy(highlights = it); colorDraft = draft
                                    }
                                    PhotoAdjustmentControl("彩度", "${(draft.saturation * 100).toInt()}%", draft.saturation, 0f..2f, "film-saturation-slider") {
                                        draft = draft.copy(saturation = it); colorDraft = draft
                                    }
                                    if (file.type == jp.essential.app.feature.files.ReferencedMediaType.Video) {
                                        var showGrading by remember { mutableStateOf(false) }
                                        TextButton(onClick = { showGrading = !showGrading }, modifier = Modifier.testTag("film-grading-open")) {
                                            Text(if (showGrading) "グレーディングを閉じる" else "カラーグレーディング")
                                        }
                                        if (showGrading) PhotoGradingControls(draft.grading) {
                                            draft = draft.copy(grading = it)
                                            colorDraft = draft
                                        }
                                        var showColorMix by remember { mutableStateOf(false) }
                                        TextButton(onClick = { showColorMix = !showColorMix }, modifier = Modifier.testTag("film-color-mix-open")) {
                                            Text(if (showColorMix) "カラーミックスを閉じる" else "カラーミックス")
                                        }
                                        if (showColorMix) PhotoMixerControls(draft.mixer) {
                                            draft = draft.copy(mixer = it)
                                            colorDraft = draft
                                        }
                                    }
                                    PhotoAdjustmentControl("周辺光量", "${(draft.vignette * 100).toInt()}%", draft.vignette, 0f..1f, "film-vignette-slider") {
                                        draft = draft.copy(vignette = it); colorDraft = draft
                                    }
                                    PhotoAdjustmentControl("粒子", "${(draft.grain * 100).toInt()}%", draft.grain, 0f..1f, "film-grain-slider") {
                                        draft = draft.copy(grain = it); colorDraft = draft
                                    }
                                    PhotoAdjustmentControl("不透明度", "${(draft.opacity * 100).roundToInt()}%", draft.opacity, 0f..1f, "film-opacity-slider") {
                                        draft = draft.copy(opacity = it); colorDraft = draft
                                    }
                                    if (stabilizationAvailable && file.type == jp.essential.app.feature.files.ReferencedMediaType.Video) {
                                        Row(
                                            Modifier.fillMaxWidth().testTag("film-stabilization"),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text("手ぶれ補正")
                                            Switch(
                                                checked = draft.videoStabilization,
                                                onCheckedChange = { draft = draft.copy(videoStabilization = it) },
                                                modifier = Modifier.testTag("film-stabilization-toggle"),
                                            )
                                        }
                                    }
                                }
                                FilmPanel.Crop -> FilmManualCropControls(draft.manualCrop) {
                                    draft = draft.copy(manualCrop = it)
                                    colorDraft = draft
                                }
                                FilmPanel.ClipEffect -> {
                                    // カテゴリタブ（デフォルト「すべて」で全38種＋なしを横スクロール可能にする）
                                    Row(
                                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        FilterChip(
                                            selected = selectedEffectCategory == null,
                                            onClick = { selectedEffectCategory = null },
                                            label = { Text("すべて") },
                                            modifier = Modifier.testTag("film-clip-effect-category-All"),
                                        )
                                        FilmClipEffectCategory.entries.forEach { category ->
                                            FilterChip(
                                                selected = selectedEffectCategory == category,
                                                onClick = { selectedEffectCategory = category },
                                                label = { Text(category.label) },
                                                modifier = Modifier.testTag("film-clip-effect-category-${category.name}"),
                                            )
                                        }
                                    }
                                    val visibleDescriptors = remember(selectedEffectCategory) {
                                        val category = selectedEffectCategory
                                        if (category == null) allFilmClipEffectDescriptors(includeNone = true)
                                        else listOf(filmClipEffectDescriptor(FilmClipEffect.None)) + filmClipEffectsByCategory(category)
                                    }
                                    Row(
                                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        visibleDescriptors.forEach { descriptor ->
                                            val effect = descriptor.effect
                                            FilterChip(
                                                selected = draft.clipEffect == effect,
                                                onClick = {
                                                    val intensity = if (draft.clipEffect == FilmClipEffect.None && effect != FilmClipEffect.None) 50f
                                                    else draft.clipEffectIntensity
                                                    draft = draft.copy(clipEffect = effect, clipEffectIntensity = intensity)
                                                    colorDraft = draft
                                                },
                                                label = { Text(descriptor.label) },
                                                modifier = Modifier.testTag("film-clip-effect-${effect.name}"),
                                            )
                                        }
                                    }
                                    if (draft.clipEffect != FilmClipEffect.None) {
                                        PhotoAdjustmentControl(
                                            "強度",
                                            "${draft.clipEffectIntensity.toInt()}%",
                                            draft.clipEffectIntensity,
                                            0f..100f,
                                            "film-clip-effect-intensity",
                                        ) {
                                            draft = draft.copy(clipEffectIntensity = it)
                                            colorDraft = draft
                                        }
                                    }
                                    onApplyClipEffectToAll?.let { applyAll ->
                                        val interaction = remember { MutableInteractionSource() }
                                        OutlinedButton(
                                            onClick = {
                                                applyAll(draft.clipEffect, draft.clipEffectIntensity)
                                                panel = null
                                                colorDraft = null
                                            },
                                            interactionSource = interaction,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(40.dp)
                                                .editorPressMotion(interaction, label = "全クリップエフェクト適用")
                                                .testTag("film-clip-effect-apply-all"),
                                        ) {
                                            Text("全クリップへ適用", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                                FilmPanel.Filter -> {
                                    FilmFilterControls(draft, "film-filter") { draft = it; colorDraft = it }
                                    val photoPresets = remember { mutableStateOf(emptyList<PhotoPreset>()) }
                                    LaunchedEffect(Unit) { photoPresets.value = PhotoPresetStore(context).load() }
                                    Text("プロファイル")
                                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        PhotoBuiltInProfiles.all.forEach { profile ->
                                            FilterChip(
                                                selected = false,
                                                onClick = { val next = profile.toFilmSettings(draft); draft = next; colorDraft = next },
                                                label = { Text(profile.name) },
                                                modifier = Modifier.testTag("film-photo-profile-${profile.id}"),
                                            )
                                        }
                                    }
                                    if (photoPresets.value.isNotEmpty()) {
                                        Text("プリセット")
                                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            photoPresets.value.filterNot { it.hidden }.forEachIndexed { idx, preset ->
                                                FilterChip(
                                                    selected = false,
                                                    onClick = { val next = preset.toFilmSettings(draft); draft = next; colorDraft = next },
                                                    label = { Text(preset.name) },
                                                    modifier = Modifier.testTag("film-photo-preset-$idx"),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        EditorPanelActions(
                            { panel = null; colorDraft = null },
                            {
                                val final = if (activePanel == FilmPanel.Trim && editingFrameRate != null) {
                                    filmSnapTrim(draft, settings, file.durationMillis, editingFrameRate)
                                } else draft
                                commit(final); panel = null; colorDraft = null
                            },
                            "film-apply-adjustment",
                        )
                    }
                }
            }
        }
        if (!isBlankClip && settings.audioEnhancement.enabled && settings.speedKeyframes.isEmpty() && file.type == jp.essential.app.feature.files.ReferencedMediaType.Video) {
            val sourceStart = (settings.start * file.durationMillis).toLong()
            val sourceEnd = (settings.end * file.durationMillis).toLong()
            val outputPosition = ((position - sourceStart).coerceAtLeast(0) / settings.speed.toDouble()).toLong()
            val audioTrack = remember(file.uri, previewIdentity, sourceStart, sourceEnd, settings.volume, settings.speed, settings.audioEnhancement, audioKeyframes, audioSourceFade) {
                FilmAudioTrack(
                    file.copy(type = jp.essential.app.feature.files.ReferencedMediaType.Audio),
                    startMillis = sourceStart,
                    endMillis = sourceEnd,
                    volume = settings.volume,
                    id = previewIdentity ?: file.uri.toString(),
                    speed = settings.speed,
                    keyframes = audioKeyframes,
                    sourceFade = audioSourceFade,
                    audioEnhancement = settings.audioEnhancement,
                )
            }
            FilmAudioPreview(
                audioTrack,
                outputPosition,
                playing && !busy && active,
                (sourceEnd - sourceStart).div(settings.speed.toDouble()).toLong().coerceAtLeast(1),
                mixWeight = previewAudioWeight,
                onPrepared = { filteredAudioReady = true },
                onFailure = { filteredAudioReady = false },
            )
        }
    }
}
