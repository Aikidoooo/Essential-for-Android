package jp.essential.app.feature.fastedit

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jp.essential.app.feature.files.*
import jp.essential.app.ui.EssentialMediaPickerContract
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private enum class VideodeskTransitionTarget(val label: String) {
    Boundary("境界"),
    Intro("イントロ"),
    Outro("アウトロ"),
}

private enum class VideodeskTitleStylePreset(
    val label: String,
    val font: String,
    val bold: Boolean,
    val size: Float,
    val color: Int,
    val background: Int,
    val alignment: FilmTitleAlignment,
) {
    Cinematic("シネマティック見出し", "serif", false, 0.09f, -1, 0, FilmTitleAlignment.Center),
    Clean("クリーン字幕", "sans-serif", false, 0.055f, -1, 0x99000000.toInt(), FilmTitleAlignment.Center),
    BoldHighlight("ボールド強調", "sans-serif", true, 0.11f, 0xFFFFD76C.toInt(), 0xCC111111.toInt(), FilmTitleAlignment.Center),
}

private enum class VideodeskCaptionStylePreset(
    val label: String,
    val font: String,
    val bold: Boolean,
    val color: Int,
    val background: Int,
    val size: Float,
) {
    Cinema("シネマ", "serif", false, -1, 0x80000000.toInt(), 0.05f),
    Clean("クリーン", "sans-serif", false, -1, 0x99000000.toInt(), 0.048f),
    Emphasis("イエロー強調", "sans-serif", true, 0xFFFFD76C.toInt(), 0xCC111111.toInt(), 0.058f),
}

private fun filmTransitionCategoryLabel(category: FilmTransitionCategory): String = when (category) {
    FilmTransitionCategory.Cut -> "カット"
    FilmTransitionCategory.Fade -> "フェード"
    FilmTransitionCategory.Slide -> "スライド"
    FilmTransitionCategory.Wipe -> "ワイプ"
    FilmTransitionCategory.Zoom -> "ズーム"
    FilmTransitionCategory.Rotate -> "回転"
    FilmTransitionCategory.Stylized -> "スタイル"
}

/** プロジェクト全体の履歴と素材を保持し、選択中のクリップ編集へ接続する。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilmProjectWorkspace(
    first: ReferencedFile,
    onBack: () -> Unit,
    initialProject: FilmProject? = null,
    initialProjectId: String? = null,
    onProjectSaved: (String, FilmProject) -> Unit = { _, _ -> },
    onProjectChanged: (FilmProject) -> Unit = {},
) {
    val videoScope = rememberCoroutineScope()
    val videoHost = remember(videoScope) { FilmVideoPreviewHost(videoScope) }
    CompositionLocalProvider(LocalFilmVideoPreviewHost provides videoHost) {
        EditorSurface {
            FilmProjectWorkspaceContent(
                first,
                onBack,
                initialProject,
                onProjectChanged,
                initialProjectId,
                onProjectSaved,
            )
        }
    }
}

@Composable
private fun FilmProjectWorkspaceContent(
    first: ReferencedFile,
    onBack: () -> Unit,
    initialProject: FilmProject?,
    onProjectChanged: (FilmProject) -> Unit,
    initialProjectId: String?,
    onProjectSaved: (String, FilmProject) -> Unit,
) {
    val context = LocalContext.current
    val diagnostics = LocalFilmPreviewDiagnostics.current
    val voiceoverFactory = LocalFilmVoiceoverCaptureFactory.current
    val voiceoverPermissionGranted = LocalFilmVoiceoverPermissionGranted.current
    val voiceoverCountdownIntervalMillis = LocalFilmVoiceoverCountdownIntervalMillis.current.coerceAtLeast(1L)
    val scope = rememberCoroutineScope()
    val files = remember { MediaFileEngine(context.applicationContext) }
    var project by remember { mutableStateOf(initialProject ?: FilmProject(listOf(FilmClip(first)))) }
    var savedProjectId by remember(initialProjectId) { mutableStateOf(initialProjectId) }
    val undo = remember { mutableStateListOf<FilmProject>() }
    val redo = remember { mutableStateListOf<FilmProject>() }
    var trimBaseline by remember { mutableStateOf<FilmProject?>(null) }
    var audioBaseline by remember { mutableStateOf<FilmProject?>(null) }
    var visualBaseline by remember { mutableStateOf<FilmProject?>(null) }
    var sourcePosition by remember { mutableLongStateOf(0L) }
    var framePosition by remember { mutableStateOf<Long?>(null) }
    var requestedPosition by remember { mutableStateOf<Long?>(null) }
    var seekSignal by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var autoPlay by remember { mutableStateOf(false) }
    var pauseSignal by remember { mutableIntStateOf(0) }
    var previewHeightFraction by remember { mutableFloatStateOf(FILM_PREVIEW_RATIO_DEFAULT) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    var blankClipPanel by remember { mutableStateOf(false) }
    var voiceoverPanel by remember { mutableStateOf(false) }
    var voiceoverCountdown by remember { mutableIntStateOf(0) }
    var voiceoverRequestId by remember { mutableIntStateOf(0) }
    var voiceoverCancelledThrough by remember { mutableIntStateOf(0) }
    var voiceoverCapture by remember { mutableStateOf<FilmVoiceoverCapture?>(null) }
    var voiceoverPlaySignal by remember { mutableIntStateOf(0) }
    var voiceoverOffset by remember { mutableLongStateOf(0L) }
    var voiceoverLevel by remember { mutableFloatStateOf(0f) }
    var voiceoverWorking by remember { mutableStateOf(false) }
    var voiceoverError by remember { mutableStateOf<String?>(null) }
    var voiceoverCancellationSignal by remember { mutableIntStateOf(0) }

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                playing = false; autoPlay = false; pauseSignal++
                voiceoverPanel = false; voiceoverCountdown = 0; voiceoverCancelledThrough = voiceoverRequestId
                voiceoverCancellationSignal++
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (diagnostics != null) SideEffect { filmPreviewDiagnostic(diagnostics, "project", "project-playing", playing.toString()) }

    var busy by remember { mutableStateOf(false) }
    var autoReframeJob by remember { mutableStateOf<Job?>(null) }
    var replacementTargetId by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var audioPanel by remember { mutableStateOf(false) }
    var soundtrackPanel by remember { mutableStateOf(false) }
    var soundtrackEntries by remember { mutableStateOf<List<FilmSoundtrackEntry>>(emptyList()) }
    var soundtrackLoading by remember { mutableStateOf(false) }
    var soundtrackMessage by remember { mutableStateOf<String?>(null) }
    val soundtrackLibrary = remember { FilmSoundtrackLibraryStore(context.applicationContext) }
    val soundtrackProjectCopies = remember { mutableListOf<File>() }
    DisposableEffect(Unit) {
        onDispose { soundtrackProjectCopies.forEach { it.delete() } }
    }
    LaunchedEffect(soundtrackPanel) {
        if (soundtrackPanel) {
            soundtrackLoading = true
            try {
                soundtrackEntries = soundtrackLibrary.load()
                soundtrackMessage = null
            } catch (_: Exception) {
                soundtrackMessage = "保存済み音源を読み込めませんでした"
            } finally {
                soundtrackLoading = false
            }
        }
    }

    var audioAutomationDraft by remember { mutableStateOf<FilmAudioTrack?>(null) }
    var clipAudioDraft by remember { mutableStateOf<FilmAudioTrack?>(null) }
    var clipFadeDraft by remember { mutableStateOf<FilmClip?>(null) }
    var sourceFadeDraft by remember { mutableStateOf<FilmAudioTrack?>(null) }
    var titleDraft by remember { mutableStateOf<List<FilmTitle>?>(null) }
    var selectedTitleId by remember { mutableStateOf<String?>(null) }
    var titleFonts by remember { mutableStateOf<List<FilmFontEntry>>(emptyList()) }
    var titleFontTarget by remember { mutableStateOf<String?>(null) }
    var titleFontMessage by remember { mutableStateOf<String?>(null) }
    val fontLibrary = remember { FilmFontLibraryStore(context.applicationContext) }
    var captionDraft by remember { mutableStateOf<FilmCaptions?>(null) }
    var captionSession by remember { mutableIntStateOf(0) }
    var captionGeneration by remember { mutableStateOf<Job?>(null) }
    var captionImportSession by remember { mutableIntStateOf(-1) }
    var captionExportSnapshot by remember { mutableStateOf<FilmCaptions?>(null) }
    var captionMessage by remember { mutableStateOf<String?>(null) }
    var visualDraft by remember { mutableStateOf<List<FilmVisualLayer>?>(null) }
    var visualTransform by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var transitionPanel by remember { mutableStateOf(false) }
    var transitionInitialTab by remember { mutableStateOf(VideodeskTransitionTarget.Boundary) }
    var exportPanel by remember { mutableStateOf(false) }
    var freezePosition by remember { mutableStateOf<Long?>(null) }
    var output by remember { mutableStateOf<File?>(null) }
    var preview by remember { mutableStateOf<ReferencedFile?>(null) }
    val generatedReplacementFiles = remember { linkedSetOf<File>() }

    fun push(value: FilmProject) {
        undo.add(value)
        if (undo.size > 40) undo.removeAt(0)
        redo.clear()
    }

    fun change(value: FilmProject) {
        if (busy) return
        val updated = value.followLinkedVisualsFrom(project)
        if (updated == project) return
        push(project)
        project = updated
        framePosition = null
        requestedPosition = null
        autoPlay = false
        playing = false
        pauseSignal++
        message = null
    }

    fun startAutoReframe() {
        val snapshot = project
        val clip = snapshot.selected
        val targetAspect = snapshot.exportSettings.canvasRatio.widthOverHeight ?: return
        if (busy || !snapshot.canAutoReframeSelected()) return
        val outputTimes = filmAutoReframeSampleTimes(clip.durationMillis)
        busy = true; pauseSignal++; playing = false; autoPlay = false; message = "被写体モデルを準備しています"
        autoReframeJob = scope.launch {
            var analysisFile: File? = null
            try {
                val bounds = ArrayList<FilmSubjectBounds?>(outputTimes.size)
                var sourceWidth = 0
                var sourceHeight = 0
                val needsPreparedAnalysis = clip.settings.videoStabilization || clip.settings.manualCrop != FilmManualCrop()
                val analysisVideo = if (needsPreparedAnalysis) {
                    // クロップ後の画素と寸法で被写体を検出し、出力と同じ座標を得る。
                    withContext(Dispatchers.Main.immediate) { message = "解析用の映像を準備しています" }
                    val renderedAnalysis = FastEditEngine(context).render(
                        clip.file,
                        clip.settings.copy(vignette = 0f, grain = 0f, clipEffect = FilmClipEffect.None),
                        snapshot.exportSettings.quality.quantizer,
                    )
                    analysisFile = renderedAnalysis
                    ReferencedFile(Uri.fromFile(renderedAnalysis), renderedAnalysis.name, "video/mp4", ReferencedMediaType.Video, renderedAnalysis.length(), clip.durationMillis)
                } else clip.file
                val analysisTimes = if (analysisFile != null) outputTimes else filmAutoReframeSourceTimes(outputTimes, clip.sourceDurationMillis, clip.settings.start, clip.settings.end, clip.settings.speed)
                files.withSubjectFrameSession(onDownload = { progress ->
                    val status = progress?.let { "被写体モデルを準備しています ${(it * 100).toInt().coerceIn(0, 100)}%" } ?: "被写体モデルを準備しています"
                    message = status
                }) { session ->
                    files.forEachVideoFrame(analysisVideo, analysisTimes) { _, frame ->
                        if (sourceWidth <= 0 || sourceHeight <= 0) { sourceWidth = frame.width; sourceHeight = frame.height }
                        val foreground = session.foregroundBitmap(frame)
                        try {
                            val detected = withContext(Dispatchers.Default) { filmSubjectBoundsFromForeground(foreground) }
                            bounds += if (analysisFile == null && detected != null) filmAutoReframeTransformBounds(detected, clip.settings.rotation, clip.settings.mirror, clip.settings.flip) else detected
                        } finally {
                            foreground.recycle()
                        }
                        val count = bounds.size
                        withContext(Dispatchers.Main.immediate) { message = "被写体を解析しています $count/${outputTimes.size}" }
                    }
                }
                val rotatedRaw = analysisFile == null && clip.settings.rotation.mod(2) == 1
                val width = if (rotatedRaw) sourceHeight else sourceWidth
                val height = if (rotatedRaw) sourceWidth else sourceHeight
                val keyframes = filmAutoReframeKeyframes(bounds, clip.durationMillis, width, height, targetAspect)
                val updated = snapshot.applyAutoReframeSelected(keyframes)
                busy = false
                change(updated)
                message = "自動リフレームを適用しました"
            } catch (error: CancellationException) {
                message = "自動リフレームを中止しました"
                throw error
            } catch (_: Exception) {
                message = "被写体を認識できませんでした"
            } finally {
                analysisFile?.delete(); busy = false; autoReframeJob = null
            }
        }
    }

    val videoHost = LocalFilmVideoPreviewHost.current
    val transitionThumbnails = remember { mutableMapOf<Uri, List<android.graphics.Bitmap>>() }
    fun holdForTransition(targetClipId: String, localPosition: Long = 0L) {
        val targetClip = project.clips.firstOrNull { it.id == targetClipId }
        if (targetClip != null && isFilmBlankClip(targetClip.file)) {
            videoHost?.clearHeldFrame(targetClipId)
            return
        }
        val thumbs = targetClip?.let { transitionThumbnails[it.file.uri] }.orEmpty()
        val thumb = (if (thumbs.isNotEmpty() && targetClip != null && targetClip.durationMillis > 0L) {
            val ratio = (localPosition.toFloat() / targetClip.durationMillis.toFloat()).coerceIn(0f, 1f)
            thumbs[(ratio * (thumbs.size - 1)).roundToInt().coerceIn(0, thumbs.lastIndex)]
        } else thumbs.firstOrNull())?.takeUnless { it.isRecycled }
        videoHost?.holdTransitionFrameFor(
            targetClipId = targetClipId,
            outgoingClipId = project.selected.id,
            fallbackThumbnail = thumb,
        )
    }
    fun select(id: String, play: Boolean = false, localPosition: Long = 0L) {
        if (project.selected.id != id) {
            holdForTransition(id, localPosition)
        }
        project = project.copy(selectedId = id)
        sourcePosition = project.selected.sourceAtLocal(localPosition)
        requestedPosition = sourcePosition; seekSignal++
        if (!play) pauseSignal++
        framePosition = project.offsetOf(id) + localPosition
        autoPlay = play; playing = play
    }

    fun projectPosition(): Long {
        val selected = project.selected
        return framePosition?.coerceIn(0, project.durationMillis) ?: (project.offsetOf(selected.id) + selected.localAtSource(sourcePosition)).coerceIn(0, project.durationMillis)
    }

    fun seekProject(time: Long) {
        val targetTime = time.coerceIn(0, project.durationMillis)
        val target = project.clips.lastOrNull { project.offsetOf(it.id) <= targetTime } ?: project.clips.first()
        val local = (targetTime - project.offsetOf(target.id)).coerceIn(0, target.durationMillis)
        val source = target.sourceAtLocal(local)
        if (project.selected.id != target.id) {
            holdForTransition(target.id, local)
            select(target.id, play = false, localPosition = local)
        }
        framePosition = targetTime; sourcePosition = source; requestedPosition = source; seekSignal++
        autoPlay = false; playing = false; pauseSignal++
    }

    fun finishVoiceover(keepRecording: Boolean) {
        val active = voiceoverCapture
        voiceoverCountdown = 0
        voiceoverCancelledThrough = voiceoverRequestId
        if (active == null) {
            voiceoverPanel = false
            voiceoverError = null
            return
        }
        voiceoverCapture = null
        voiceoverLevel = 0f
        playing = false
        autoPlay = false
        pauseSignal++
        voiceoverWorking = true
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    if (keepRecording) active.finish() else { active.cancel(); null }
                }
                if (file != null) {
                    val track = withContext(Dispatchers.IO) { inspectFilmVoiceover(file, voiceoverOffset) }
                    check(project.audio.size < 8) { "音声は8トラックまでです" }
                    change(project.copy(audio = project.audio + track))
                }
                voiceoverError = null
                voiceoverPanel = false
            } catch (error: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { active.cancel() }
                throw error
            } catch (_: Exception) {
                voiceoverError = if (keepRecording) "録音を保存できませんでした" else null
                message = voiceoverError
            } finally {
                voiceoverWorking = false
            }
        }
    }

    LaunchedEffect(voiceoverCancellationSignal) {
        val active = voiceoverCapture ?: return@LaunchedEffect
        voiceoverCapture = null
        voiceoverLevel = 0f
        voiceoverWorking = true
        try { withContext(NonCancellable + Dispatchers.IO) { active.cancel() } }
        finally { voiceoverWorking = false }
    }
    LaunchedEffect(voiceoverRequestId, voiceoverCancelledThrough) {
        val request = voiceoverRequestId
        if (!voiceoverPanel || request == 0 || request <= voiceoverCancelledThrough || voiceoverCapture != null) return@LaunchedEffect
        try {
            for (value in 3 downTo 1) {
                if (!voiceoverPanel || request <= voiceoverCancelledThrough) return@LaunchedEffect
                voiceoverCountdown = value
                delay(voiceoverCountdownIntervalMillis)
            }
            if (!voiceoverPanel || request <= voiceoverCancelledThrough) return@LaunchedEffect
            voiceoverCountdown = 0
            voiceoverWorking = true
            voiceoverError = null
            var started: FilmVoiceoverCapture? = null
            try {
                started = withContext(NonCancellable + Dispatchers.IO) {
                    voiceoverFactory.create(context).also { it.start() }
                }
                currentCoroutineContext().ensureActive()
                if (!voiceoverPanel || request <= voiceoverCancelledThrough) {
                    withContext(NonCancellable + Dispatchers.IO) { started.cancel() }
                    return@LaunchedEffect
                }
                voiceoverCapture = started
                framePosition = null
                playing = true
                autoPlay = true
                voiceoverPlaySignal++
            } catch (error: CancellationException) {
                started?.let { withContext(NonCancellable + Dispatchers.IO) { it.cancel() } }
                throw error
            } catch (_: Exception) {
                voiceoverError = "録音を開始できませんでした"
            } finally {
                voiceoverWorking = false
            }
        } catch (error: CancellationException) { throw error }
    }
    LaunchedEffect(voiceoverCapture) {
        val active = voiceoverCapture ?: return@LaunchedEffect
        while (true) {
            val amplitude = withContext(Dispatchers.IO) { runCatching { active.amplitude() }.getOrDefault(0) }
            voiceoverLevel = kotlin.math.sqrt((amplitude / 32767f).coerceIn(0f, 1f))
            delay(90)
        }
    }
    LaunchedEffect(project) { onProjectChanged(project) }
    LaunchedEffect(titleDraft != null) {
        if (titleDraft != null) runCatching { titleFonts = fontLibrary.entries() }
    }
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = titleFontTarget
        titleFontTarget = null
        if (uri != null && target != null && !busy) scope.launch {
            busy = true; titleFontMessage = null
            try {
                val entry = withContext(Dispatchers.IO) { fontLibrary.import(uri) }
                titleFonts = fontLibrary.entries()
                titleDraft = titleDraft?.map { if (it.id == target) it.copy(font = entry.fontKey) else it }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { titleFontMessage = error.message?.take(40) ?: "フォントを読み込めませんでした" }
            finally { busy = false }
        }
    }
    fun openCaptions(time: Long? = null) {
        if (time != null) seekProject(time)
        pauseSignal++; playing = false; autoPlay = false; captionSession++; captionDraft = project.captions; captionMessage = null
    }
    val captionPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val session = captionImportSession
        if (uri != null && captionDraft != null && session == captionSession) scope.launch {
            busy = true; captionMessage = "字幕を読み込んでいます"
            try {
                val cues = readFilmCaptionFile(context, uri)
                if (captionDraft != null && session == captionSession) { captionDraft = captionDraft?.copy(cues = cues); captionMessage = null }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (captionDraft != null && session == captionSession) {
                    captionMessage = if (error is IllegalArgumentException) error.message?.take(100) ?: "字幕の形式を確認してください" else "字幕を読み込めませんでした"
                }
            } finally { busy = false }
        }
    }
    val captionWriter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        val snapshot = captionExportSnapshot; captionExportSnapshot = null
        if (uri != null && snapshot != null) scope.launch {
            busy = true
            try { writeFilmCaptionFile(context, uri, snapshot.cues); captionMessage = "SRTを書き出しました" }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { captionMessage = "字幕を書き出せませんでした" }
            finally { busy = false }
        }
    }
    DisposableEffect(Unit) { onDispose { output?.delete(); generatedReplacementFiles.forEach(File::delete); generatedReplacementFiles.clear() } }
    val videoPicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true
            var generatedStill: ReferencedFile? = null
            var attached = false
            try {
                val file = withContext(Dispatchers.IO) { files.inspect(uri) }
                val clip = if (file.type == ReferencedMediaType.Image) {
                    val sourceDimensions = filmSourceDimensions(context, project.clips.first().file)
                    val geometry = project.canvasGeometry(sourceDimensions = sourceDimensions)
                    val stillClip = withContext(Dispatchers.IO) {
                        createFilmStillClip(context, file, canvas = geometry, frameRate = project.exportSettings.frameRate)
                    }
                    generatedStill = stillClip.file
                    stillClip
                } else {
                    require(file.type == ReferencedMediaType.Video && file.durationMillis > 0)
                    FilmClip(file)
                }
                push(project); project = project.copy(clips = project.clips + clip, selectedId = clip.id)
                generatedStill?.uri?.path?.let { generatedReplacementFiles += File(it) }
                attached = true
                select(clip.id); message = null
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "動画を読み込めませんでした" }
            finally {
                if (!attached) generatedStill?.uri?.path?.let { File(it).delete() }
                busy = false
            }
        }
    }
    val replacementPicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        val targetId = replacementTargetId
        replacementTargetId = null
        if (uri != null && !busy && targetId != null) scope.launch {
            busy = true
            var remainder: ReferencedFile? = null
            var generatedReplacement: ReferencedFile? = null
            var attached = false
            try {
                require(project.clips.any { it.id == targetId })
                val file = withContext(Dispatchers.IO) { files.inspect(uri) }
                val targetProject = project.copy(selectedId = targetId)
                val sourceDimensions = filmSourceDimensions(context, targetProject.clips.first().file)
                val geometry = targetProject.canvasGeometry(sourceDimensions = sourceDimensions)
                val replacementFile = if (file.type == ReferencedMediaType.Image) withContext(Dispatchers.IO) {
                    createFilmStillReplacement(
                        context, file, targetProject.replacementTargetDuration(), targetProject.selected.settings.speed,
                        geometry, targetProject.selected.settings.rotation, targetProject.exportSettings.frameRate, targetProject.selected.settings.scaleMode,
                    )
                } else file
                if (file.type == ReferencedMediaType.Image) generatedReplacement = replacementFile
                require(replacementFile.type == ReferencedMediaType.Video && replacementFile.durationMillis > 0)
                val remainderDuration = targetProject.replacementRemainderDuration(replacementFile) ?: error("このクリップは置き換えられません")
                if (remainderDuration > 0) remainder = withContext(Dispatchers.IO) {
                    createFilmReplacementRemainder(context, remainderDuration, geometry, targetProject.exportSettings.frameRate)
                }
                val updated = targetProject.replaceSelected(replacementFile, remainder, file.takeIf { it.type == ReferencedMediaType.Image })
                check(updated != targetProject) { "置き換えられませんでした" }
                videoHost?.holdTransitionFrameFor(targetClipId = targetId, outgoingClipId = project.selected.id)
                push(project)
                project = updated
                generatedReplacement?.uri?.path?.let { generatedReplacementFiles += File(it) }
                attached = true
                select(targetId)
                message = null
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "写真／動画を置き換えませんでした" }
            finally {
                if (!attached) remainder?.uri?.path?.let { File(it).delete() }
                if (!attached) generatedReplacement?.uri?.path?.let { File(it).delete() }
                busy = false
            }
        }
    }
    val audioPicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true
            try {
                val file = withContext(Dispatchers.IO) { files.inspect(uri) }
                require(file.type == ReferencedMediaType.Audio && file.durationMillis > 0)
                push(project); project = project.copy(audio = project.audio + FilmAudioTrack(file))
                message = null
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "音声を読み込めませんでした" }
            finally { busy = false }
        }
    }
    val soundtrackPicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri != null && !soundtrackLoading) scope.launch {
            soundtrackLoading = true
            soundtrackMessage = null
            try {
                val source = withContext(Dispatchers.IO) { files.inspect(uri) }
                require(source.type == ReferencedMediaType.Audio && source.durationMillis > 0L)
                soundtrackLibrary.save(source)
                soundtrackEntries = soundtrackLibrary.load()
            } catch (_: FilmSoundtrackLibraryLimitException) {
                soundtrackMessage = "保存できる音源数の上限です"
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                soundtrackMessage = "音源を保存できませんでした"
            } finally {
                soundtrackLoading = false
            }
        }
    }
    val voiceoverPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (project.audio.size < 8 && projectPosition() < project.durationMillis) {
                voiceoverOffset = projectPosition()
                voiceoverError = null
                audioPanel = false
                voiceoverPanel = true
            } else message = if (project.audio.size >= 8) "音声は8トラックまでです" else "録音開始位置を選んでください"
        } else message = "マイクの使用を許可してください"
    }
    fun requestVoiceover() {
        if (project.audio.size >= 8) { message = "音声は8トラックまでです"; return }
        if (projectPosition() >= project.durationMillis) { message = "録音開始位置を選んでください"; return }
        if (voiceoverPermissionGranted(context)) {
            voiceoverOffset = projectPosition()
            voiceoverError = null
            audioPanel = false
            voiceoverPanel = true
        } else voiceoverPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val visualPicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true
            try {
                val file = withContext(Dispatchers.IO) { files.inspect(uri) }
                require(file.type != ReferencedMediaType.Audio && (file.type == ReferencedMediaType.Image || file.durationMillis > 0))
                val current = visualDraft ?: project.visuals
                require(current.size < 8)
                val offset = project.offsetOf(project.selected.id).coerceAtMost((project.durationMillis - 100).coerceAtLeast(0))
                visualDraft = current + FilmVisualLayer(file, offsetMillis = offset, imageDurationMillis = minOf(3000L, project.durationMillis - offset).coerceAtLeast(1), linkedMainClipId = project.selected.id)
                message = null
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "映像レイヤーを読み込めませんでした" }
            finally { busy = false }
        }
    }
    fun addVideo() { if (project.clips.size < 64) videoPicker.launch(arrayOf("video/*", "image/*")) else message = "動画は64クリップまでです" }
    fun replaceVideo(id: String) {
        if (!busy && project.clips.any { it.id == id && !it.replacementRemainder }) {
            replacementTargetId = id
            replacementPicker.launch(arrayOf("video/*", "image/*"))
        }
    }
    fun render(save: Boolean) {
        if (busy) return
        val snapshot = project
        busy = true; playing = false; autoPlay = false; pauseSignal++
        scope.launch {
            try {
                val rendered = FilmProjectEngine(context).render(snapshot) { phase -> scope.launch { message = phase } }
                try {
                    if (save) {
                        val name = withContext(Dispatchers.IO) { files.publishFile(rendered, "video/mp4") }
                        message = "$name を保存しました"
                    } else {
                        preview = null; output?.delete(); output = rendered
                        preview = snapshot.selected.file.copy(uri = Uri.fromFile(rendered), name = "Videodesk", mimeType = "video/mp4", durationMillis = snapshot.durationMillis)
                        message = null
                    }
                } finally { if (rendered != output) rendered.delete() }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "書き出せませんでした。素材・空き容量を確認してください" }
            finally { busy = false }
        }
    }

    val clip = project.selected
    val freezeCache = remember { FilmFreezePreviewCache(context.applicationContext) }
    DisposableEffect(freezeCache) { onDispose { freezeCache.close() } }
    val playbackFile = rememberFilmPlaybackFile(clip, freezeCache) { message = "フリーズを表示できませんでした"; playing = false; autoPlay = false }
    val timelineCache = remember {
        object : android.util.LruCache<Uri, FilmTimelineAssets>(16 * 1024 * 1024) {
            override fun sizeOf(key: Uri, value: FilmTimelineAssets) =
                value.frames.sumOf { it.allocationByteCount } + (value.waveform?.size ?: 0) * 4
        }
    }
    val timelineAssets = key(playbackFile?.uri) {
        val assets by produceState(FilmTimelineAssets()) {
            val file = playbackFile ?: return@produceState
            if (isFilmBlankClip(file)) { value = FilmTimelineAssets(); return@produceState }
            value = timelineCache.get(file.uri) ?: FilmTimelineAssets()
            if (value.frames.isEmpty()) {
                val frames = FilmTimelineMedia.thumbnails(context, file)
                value = FilmTimelineAssets(frames)
                value = FilmTimelineAssets(frames, if (clip.freeze == null && clip.sourcePhoto == null) FilmTimelineMedia.waveform(context, file) else null)
                timelineCache.put(file.uri, value)
            }
        }
        assets
    }
    // プロジェクト内の全クリップ（分割後の非選択クリップや複数動画）のサムネイル・波形をキャッシュから解決する。
    val projectClipUris = remember(project.clips) { project.clips.map { it.file.uri }.distinct() }
    val clipTimelineAssets by produceState<Map<Uri, FilmTimelineAssets>>(emptyMap(), projectClipUris, timelineAssets) {
        val resolved = mutableMapOf<Uri, FilmTimelineAssets>()
        project.clips.forEach { item ->
            val uri = item.file.uri
            if (uri in resolved || isFilmBlankClip(item.file)) return@forEach
            val cached = timelineCache.get(uri)
            if (cached != null && cached.frames.isNotEmpty()) {
                resolved[uri] = cached
            } else if (!item.replacementRemainder && item.freeze == null) {
                val frames = FilmTimelineMedia.thumbnails(context, item.file)
                val wave = if (item.sourcePhoto == null) FilmTimelineMedia.waveform(context, item.file) else null
                val built = FilmTimelineAssets(frames, wave)
                if (frames.isNotEmpty()) timelineCache.put(uri, built)
                resolved[uri] = built
            }
        }
        value = resolved
    }
    SideEffect {
        transitionThumbnails.clear()
        clipTimelineAssets.forEach { (uri, assets) ->
            if (assets.frames.isNotEmpty()) transitionThumbnails[uri] = assets.frames
        }
        playbackFile?.uri?.let { uri ->
            if (timelineAssets.frames.isNotEmpty()) transitionThumbnails[uri] = timelineAssets.frames
        }
    }
    DisposableEffect(timelineCache) { onDispose { transitionThumbnails.clear(); timelineCache.evictAll() } }

    val globalPosition = projectPosition()
    val preparationFrame = filmPreviewTransitionFrame(project, globalPosition)
    val slotHistory = remember { mutableMapOf<String, Int>() }
    val selectedClipIndex = project.clips.indexOfFirst { it.id == clip.id }.takeIf { it >= 0 } ?: 0
    val partnerClipId = preparationFrame?.let { frame ->
        val other = if (project.clips[frame.incoming].id == clip.id) frame.outgoing else frame.incoming
        project.clips[other].id
    } ?: project.clips.getOrNull(selectedClipIndex + 1)?.id
        ?: project.clips.getOrNull(selectedClipIndex - 1)?.id
    val sequenceSlots = remember(project.clips, clip.id, partnerClipId) {
        resolveStableSequenceSlots(slotHistory, clip.id, partnerClipId).also { resolved ->
            slotHistory.clear()
            slotHistory.putAll(resolved)
        }
    }
    LocalFilmVideoPreviewHost.current?.configureSequence(sequenceSlots)
    if (diagnostics != null) SideEffect { filmPreviewDiagnostic(diagnostics, "project", "project-position", globalPosition.toString()) }

    val displayProject = remember(project, clipAudioDraft, clipFadeDraft, titleDraft, visualDraft, captionDraft, audioAutomationDraft, sourceFadeDraft) {
        project.copy(
            clips = project.clips.map { item ->
                val edited = if (item.id == clipAudioDraft?.id) item.copy(audioKeyframes = clipAudioDraft!!.keyframes) else item
                if (item.id == clipFadeDraft?.id) edited.copy(fades = clipFadeDraft!!.fades) else edited
            },
            titles = titleDraft ?: project.titles,
            visuals = visualDraft ?: project.visuals,
            captions = captionDraft ?: project.captions,
            audio = project.audio.map { if (it.id == audioAutomationDraft?.id) audioAutomationDraft!! else if (it.id == sourceFadeDraft?.id) sourceFadeDraft!! else it },
        )
    }

    val boundary = filmTransitionFrame(project, globalPosition)
    val incoming = boundary?.let { project.selected.id == project.clips[it.incoming].id } ?: false
    val introDurationMs = (project.introTransitionSec * 1000f).toLong().coerceAtLeast(0L)
    val outroDurationMs = (project.outroTransitionSec * 1000f).toLong().coerceAtLeast(0L)
    val boundaryIntroOutroTransform = remember(boundary, globalPosition, project.durationMillis, project.introTransition, introDurationMs, project.outroTransition, outroDurationMs) {
        when {
            boundary != null -> null
            introDurationMs > 0L && project.introTransition != FilmTransition.Cut && globalPosition < introDurationMs -> {
                filmBoundaryTransitionTransform(
                    type = project.introTransition,
                    isIntro = true,
                    progress = (globalPosition.toFloat() / introDurationMs.toFloat()).coerceIn(0f, 1f),
                )
            }
            outroDurationMs > 0L && project.outroTransition != FilmTransition.Cut && project.durationMillis - globalPosition <= outroDurationMs -> {
                val remaining = (project.durationMillis - globalPosition).coerceIn(0L, outroDurationMs)
                filmBoundaryTransitionTransform(
                    type = project.outroTransition,
                    isIntro = false,
                    progress = (1f - remaining.toFloat() / outroDurationMs.toFloat()).coerceIn(0f, 1f),
                )
            }
            else -> null
        }
    }
    val boundaryTransform = boundary?.let { filmTransitionTransform(it.type, incoming, it.progress) }
    val previewAlpha = boundary?.baseAlpha(incoming) ?: boundaryIntroOutroTransform?.alpha ?: 1f
    val (previewShift, previewShiftY) = boundary?.let { filmTransitionShift(it.type, incoming, it.progress) }
        ?: boundaryIntroOutroTransform?.let { it.shiftX to it.shiftY }
        ?: (0f to 0f)
    val previewScale = boundaryTransform?.scale ?: boundaryIntroOutroTransform?.scale ?: 1f
    val previewRotationDeg = boundaryTransform?.rotationDeg ?: boundaryIntroOutroTransform?.rotationDeg ?: 0f
    val previewFlashWhite = boundaryIntroOutroTransform?.flashWhite ?: 0f
    val previewBlurAmount = boundaryTransform?.blurAmount ?: boundaryIntroOutroTransform?.blurAmount ?: 0f

    val sourceDimensions = rememberFilmSourceDimensions(project.clips.first().file)
    val canvasAspect = project.canvasGeometry(sourceDimensions = sourceDimensions).aspect
    displayProject.audio.forEach { track -> key(track.id) { FilmAudioPreview(track, globalPosition, playing && !busy && preview == null, project.durationMillis) } }

    if (playbackFile == null) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (message == null) CircularProgressIndicator() else Text(message.orEmpty())
            TextButton(onClick = { if (undo.isNotEmpty()) { redo.add(project); project = undo.removeAt(undo.lastIndex) } else onBack() }) {
                Text("戻る")
            }
        }
    } else {
        FilmEditWorkspace(
            playbackFile,
            clip.settings,
            busy,
            message,
            previewIdentity = clip.id,
            sourceAudioAvailable = clip.sourcePhoto == null && !isFilmBlankClip(clip.file),
            stabilizationAvailable = clip.sourcePhoto == null && !isFilmBlankClip(clip.file) && clip.file.type == ReferencedMediaType.Video,
            onSettingsChange = { value ->
                if (trimBaseline != null) {
                    val previous = project
                    project = previous.update(value).followLinkedVisualsFrom(previous)
                } else change(project.update(value))
            },
            onBack = { if (!busy) onBack() },
            onImport = ::addVideo,
            onExport = { exportPanel = true; pauseSignal++; playing = false; autoPlay = false },
            onPreview = { render(false) },
            previewHeightFraction = previewHeightFraction,
            onPreviewHeightFractionChange = { previewHeightFraction = it },
            previewScale = previewScale,
            previewRotationDeg = previewRotationDeg,
            previewFlashWhite = previewFlashWhite,
            previewBlurAmount = previewBlurAmount,
            onApplyClipEffectToAll = { effect, intensity ->
                val updatedClips = project.clips.map { item ->
                    item.copy(settings = item.settings.copy(clipEffect = effect, clipEffectIntensity = intensity))
                }
                val linkedIds = updatedClips.mapNotNullTo(HashSet()) { it.mainVisualLayerId }
                val updatedVisuals = if (linkedIds.isEmpty()) project.visuals else project.visuals.map { visual ->
                    if (visual.id in linkedIds) {
                        visual.copy(settings = visual.settings.copy(clipEffect = effect, clipEffectIntensity = intensity))
                    } else visual
                }
                change(project.copy(clips = updatedClips, visuals = updatedVisuals))
            },
            projectControls = { thumbnails, waveform, zoom ->
                Column(Modifier.fillMaxSize().testTag("film-project-controls"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val selectedIndex = (project.clips.indexOfFirst { it.id == project.selectedId }.takeIf { it >= 0 } ?: 0) + 1
                        Row(
                            modifier = Modifier
                                .editorStudioPill(12)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "${filmFrameTime(globalPosition, project.exportSettings.frameRate)} / ${filmFrameTime(project.durationMillis, project.exportSettings.frameRate)}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                color = Color.White.copy(alpha = 0.94f),
                                modifier = Modifier.testTag("film-project-time"),
                            )
                            Text(
                                "${selectedIndex}/${project.clips.size} · ${project.exportSettings.frameRate}fps",
                                fontSize = 10.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                color = EditorAccent,
                            )
                        }
                        Box {
                            val addInteraction = remember { MutableInteractionSource() }
                            Button(
                                onClick = { addMenuExpanded = true },
                                enabled = !busy,
                                interactionSource = addInteraction,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = EditorAccent,
                                    contentColor = Color(0xFF0A0D12),
                                    disabledContainerColor = EditorSurfaceElevated,
                                    disabledContentColor = EditorTextSecondary,
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .height(30.dp)
                                    .editorPressMotion(addInteraction, enabled = !busy, label = "動画追加押下")
                                    .testTag("film-add-clip-menu"),
                            ) { Text("＋ 動画", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            DropdownMenu(
                                expanded = addMenuExpanded,
                                onDismissRequest = { addMenuExpanded = false },
                                containerColor = EditorPanelSurface,
                            ) {
                                DropdownMenuItem(
                                    text = { Text("動画・写真を追加", color = Color.White, fontSize = 13.sp) },
                                    onClick = { addMenuExpanded = false; addVideo() },
                                    modifier = Modifier.testTag("film-add-media"),
                                )
                                DropdownMenuItem(
                                    text = { Text("ブランククリップを追加", color = Color.White, fontSize = 13.sp) },
                                    enabled = project.clips.size < 64,
                                    onClick = {
                                        addMenuExpanded = false
                                        pauseSignal++; playing = false; autoPlay = false
                                        blankClipPanel = true
                                    },
                                    modifier = Modifier.testTag("film-add-blank-clip"),
                                )
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        FilmSequenceTimeline(
                            displayProject,
                            globalPosition,
                            !busy,
                            onSelect = { select(it) },
                            onSeek = ::seekProject,
                            thumbnails = thumbnails,
                            waveform = waveform,
                            zoom = zoom,
                            onCaptions = { openCaptions(it) },
                            onAudioStart = { audioBaseline = project; pauseSignal++; playing = false; autoPlay = false },
                            onAudioChange = { value -> if (audioBaseline != null) project = project.copy(audio = project.audio.map { if (it.id == value.id) value else it }) },
                            onAudioEnd = { cancelled ->
                                audioBaseline?.let { baseline -> if (cancelled) project = baseline else if (baseline != project) push(baseline) }
                                audioBaseline = null
                            },
                            frameRate = project.exportSettings.frameRate,
                            onVisualStart = { visualBaseline = project; pauseSignal++; playing = false; autoPlay = false },
                            onVisualChange = { value ->
                                if (visualBaseline != null) project = project.copy(visuals = project.visuals.map { if (it.id == value.id) value else it })
                            },
                            onVisualEnd = { cancelled ->
                                visualBaseline?.let { baseline -> if (cancelled) project = baseline else if (baseline != project) push(baseline) }
                                visualBaseline = null
                            },
                            onTrimStart = { trimBaseline = project; framePosition = null; pauseSignal++; playing = false; autoPlay = false },
                            onTrimChange = { value ->
                                val previous = project
                                project = previous.update(value).followLinkedVisualsFrom(previous)
                            },
                            onReorderStart = { pauseSignal++; playing = false; autoPlay = false },
                            onReorder = { id, destination ->
                                val reordered = project.move(id, destination)
                                if (reordered != project) {
                                    // 選択中・非選択を問わず、移動対象の現フレームを並び替え直前に保持して一瞬の暗転を防ぐ。
                                    videoHost?.holdPrimaryFrameFor(id)
                                    if (project.selected.id == id) {
                                        val currentLocal = (projectPosition() - project.offsetOf(id)).coerceIn(0, project.selected.durationMillis)
                                        change(reordered)
                                        framePosition = reordered.offsetOf(id) + currentLocal
                                    } else {
                                        change(reordered)
                                        select(id)
                                    }
                                }
                            },
                            onTrimEnd = {
                                trimBaseline?.let { baseline ->
                                    val previous = project
                                    project = previous.update(filmSnapTrim(previous.selected.settings, baseline.selected.settings, previous.selected.sourceDurationMillis, previous.exportSettings.frameRate)).followLinkedVisualsFrom(previous)
                                    if (baseline != project) push(baseline)
                                }
                                trimBaseline = null
                                sourcePosition = project.selected.sourceAtLocal(0)
                                framePosition = project.offsetOf(project.selected.id); requestedPosition = sourcePosition; seekSignal++
                            },
                            clipAssets = clipTimelineAssets,
                            onTextClick = { titleId ->
                                pauseSignal++; playing = false; autoPlay = false
                                selectedTitleId = titleId
                                titleDraft = project.titles
                            },
                            onAddClick = { addMenuExpanded = true },
                        )
                    }
                    val index = project.clips.indexOf(clip)
                    val linkedVisual = clip.mainVisualLayerId?.let { id -> project.visuals.firstOrNull { it.id == id && it.linkedMainClipId == clip.id } }
                    val movingBackToMain = linkedVisual != null && !linkedVisual.mainTrackContent
                    // 再生ヘッド（globalPosition）直下のクリップとソース時刻から分割可否・分割位置を算出する。
                    val splitClip = project.clips.lastOrNull { project.offsetOf(it.id) <= globalPosition } ?: project.selected
                    val splitLocal = (globalPosition - project.offsetOf(splitClip.id)).coerceIn(0, splitClip.durationMillis)
                    val splitSourcePos = if (splitClip.id == project.selected.id && framePosition == null) {
                        sourcePosition
                    } else {
                        splitClip.sourceAtLocal(splitLocal)
                    }
                    val splitCandidateProject = if (splitClip.id == project.selected.id) project else project.copy(selectedId = splitClip.id)
                    val canSplit = !busy && splitCandidateProject.canSplitSelected(splitSourcePos)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF10131A))
                            .border(0.7.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                    ) {
                        FilmTool(FilmIcon.Split, "分割", canSplit, width = 62.dp) {
                            val nextProject = splitCandidateProject.split(splitSourcePos)
                            if (nextProject != splitCandidateProject) {
                                holdForTransition(nextProject.selectedId, 0L)
                                change(nextProject)
                                val splitRight = nextProject.selected
                                val nextSource = splitRight.sourceAtLocal(0L)
                                sourcePosition = nextSource
                                requestedPosition = nextSource
                                seekSignal++
                                framePosition = nextProject.offsetOf(splitRight.id)
                            }
                        }
                        FilmTool(FilmIcon.Previous, "前へ移動", !busy && index > 0, width = 64.dp) {
                            val currentLocal = (projectPosition() - project.offsetOf(clip.id)).coerceIn(0, clip.durationMillis)
                            val reordered = project.move(clip.id, index - 1)
                            videoHost?.holdPrimaryFrameFor(clip.id)
                            change(reordered)
                            framePosition = reordered.offsetOf(clip.id) + currentLocal
                        }
                        FilmTool(FilmIcon.Next, "後へ移動", !busy && index < project.clips.lastIndex, width = 64.dp) {
                            val currentLocal = (projectPosition() - project.offsetOf(clip.id)).coerceIn(0, clip.durationMillis)
                            val reordered = project.move(clip.id, index + 1)
                            videoHost?.holdPrimaryFrameFor(clip.id)
                            change(reordered)
                            framePosition = reordered.offsetOf(clip.id) + currentLocal
                        }
                        FilmTool(FilmIcon.Add, "複製", !busy && project.clips.size < 64, width = 62.dp) {
                            val nextProject = project.duplicateSelected()
                            holdForTransition(nextProject.selectedId, 0L)
                            change(nextProject)
                        }
                        FilmTool(FilmIcon.Eraser, "削除", !busy && project.clips.size > 1, width = 62.dp) {
                            val nextProject = project.removeSelected()
                            holdForTransition(nextProject.selectedId, 0L)
                            change(nextProject)
                        }
                        FilmTool(FilmIcon.Audio, "音声 ${project.audio.size}", !busy, width = 64.dp, active = project.audio.isNotEmpty()) { pauseSignal++; playing = false; audioPanel = true }
                        FilmTool(FilmIcon.File, "置き換え", !busy && !clip.speedCurve && !clip.replacementRemainder, width = 68.dp) { replaceVideo(clip.id) }
                        // 頻用する音声操作までの配置を保ち、追加操作はその後へ置く。
                        FilmTool(FilmIcon.Freeze, "フリーズ", !busy && !isFilmBlankClip(clip.file) && (clip.freeze != null || project.canInsertFreeze(sourcePosition)), width = 68.dp, active = clip.freeze != null) {
                            pauseSignal++; playing = false; autoPlay = false; freezePosition = sourcePosition
                        }
                        FilmTool(FilmIcon.Reverse, if (clip.reverse) "逆再生中" else "逆再生", !busy && !isFilmBlankClip(clip.file) && project.canReverseSelected(), width = 68.dp, active = clip.reverse) {
                            change(project.withReverseSelected())
                        }
                        FilmTool(
                            if (movingBackToMain) FilmIcon.Back else FilmIcon.LayerMove,
                            if (movingBackToMain) "メインへ" else "オーバーレイへ",
                            !busy && if (movingBackToMain) project.canMoveSelectedToMain() else project.canMoveSelectedToOverlay(),
                            width = 88.dp,
                            active = movingBackToMain,
                        ) {
                            change(if (movingBackToMain) project.moveSelectedToMain() else project.moveSelectedToOverlay())
                        }
                        FilmTool(FilmIcon.Transition, "接続", !busy && project.canEditTransitionAfter(index), width = 62.dp, active = clip.transition != FilmTransition.Cut) {
                            pauseSignal++; playing = false; autoPlay = false
                            transitionInitialTab = VideodeskTransitionTarget.Boundary
                            transitionPanel = true
                        }
                        FilmTool(FilmIcon.BoundaryTransition, "イントロ・アウトロ", !busy, width = 94.dp, active = project.introTransition != FilmTransition.Cut || project.outroTransition != FilmTransition.Cut) {
                            pauseSignal++; playing = false; autoPlay = false
                            transitionInitialTab = VideodeskTransitionTarget.Intro
                            transitionPanel = true
                        }
                        FilmTool(FilmIcon.Audio, "音声を分離", !busy && !isFilmBlankClip(clip.file) && !clip.reverse && !clip.speedCurve && clip.freeze == null && clip.sourcePhoto == null && project.audio.size < 8 && clip.settings.volume > 0f, width = 76.dp) {
                            pauseSignal++; playing = false; autoPlay = false
                            scope.launch {
                                busy = true
                                try {
                                    val hasAudio = withContext(Dispatchers.IO) {
                                        jp.essential.app.core.withMetadataRetriever {
                                            it.setDataSource(context, clip.file.uri)
                                            it.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                                        }
                                    }
                                    busy = false
                                    if (hasAudio) change(project.extractSelectedAudio()) else message = "この動画には音声がありません"
                                } catch (error: CancellationException) { throw error }
                                catch (_: Exception) { message = "音声を読み込めませんでした" }
                                finally { busy = false }
                            }
                        }
                        FilmTool(FilmIcon.SaveProject, "プロジェクトを保存", !busy, width = 104.dp) {
                            val snapshot = project
                            scope.launch {
                                busy = true; playing = false; autoPlay = false; pauseSignal++
                                try {
                                    val savedEntry = EditorProjectStore(context).saveFilm(snapshot, existingId = savedProjectId)
                                    savedProjectId = savedEntry.id
                                    onProjectSaved(savedEntry.id, snapshot)
                                    message = "プロジェクトを保存しました"
                                }
                                catch (error: CancellationException) { throw error }
                                catch (_: Exception) { message = "プロジェクトを保存できませんでした" }
                                finally { busy = false }
                            }
                        }
                        FilmTool(FilmIcon.Previous, "範囲の先頭へ", !busy, width = 82.dp) { select(clip.id) }
                        FilmTool(FilmIcon.Next, "範囲の末尾へ", !busy, width = 82.dp) { select(clip.id, localPosition = clip.durationMillis) }
                        FilmTool(FilmIcon.Audio, "クリップ音量キー", !busy && !isFilmBlankClip(clip.file) && !clip.speedCurve && clip.freeze == null && clip.sourcePhoto == null, width = 98.dp, active = clip.audioKeyframes.isNotEmpty()) {
                            pauseSignal++; playing = false; autoPlay = false; clipAudioDraft = project.clipAudioTrack(clip)
                        }
                        FilmTool(FilmIcon.ClipEffect, "フェード", !busy && !clip.speedCurve, width = 68.dp, active = clip.fades.video != null || clip.fades.audio != null) {
                            pauseSignal++; playing = false; autoPlay = false; clipFadeDraft = clip
                        }
                    }
                }
            },
            externalHistory = FilmHistoryControls(
                undo.isNotEmpty(),
                redo.isNotEmpty(),
                { if (!busy && undo.isNotEmpty()) { redo.add(project); project = undo.removeAt(undo.lastIndex); framePosition = null; requestedPosition = null; autoPlay = false; pauseSignal++ } },
                { if (!busy && redo.isNotEmpty()) { undo.add(project); project = redo.removeAt(redo.lastIndex); framePosition = null; requestedPosition = null; autoPlay = false; pauseSignal++ } },
            ),
            onPositionChange = { if (project.selected.id == clip.id && (framePosition == null || playing)) sourcePosition = it },
            onPlayingChange = {
                if (diagnostics != null) filmPreviewDiagnostic(diagnostics, clip.file.name, "playing-report", "${clip.id}:$it")
                if (project.selected.id == clip.id) { playing = it; autoPlay = false; if (it) framePosition = null }
            },
            onEditStart = { trimBaseline = project; framePosition = null },
            onEditEnd = {
                trimBaseline?.let { if (it != project) push(it) }; trimBaseline = null
            },
            autoPlay = autoPlay,
            pauseSignal = pauseSignal,
            playSignal = if (voiceoverCapture != null) voiceoverPlaySignal else 0,
            requestedPosition = requestedPosition,
            seekSignal = seekSignal,
            onPlaybackEnd = {
                if (project.selected.id != clip.id) return@FilmEditWorkspace
                filmPreviewDiagnostic(diagnostics, clip.file.name, "clip-completed", clip.id)
                val index = project.clips.indexOfFirst { it.id == clip.id }
                if (index < project.clips.lastIndex) select(project.clips[index + 1].id, true, project.overlapAfter(index))
                else if (voiceoverCapture != null) finishVoiceover(true)
                else { playing = false; autoPlay = false }
            },
            canvasAspect = canvasAspect,
            previewAlpha = previewAlpha,
            previewShift = previewShift,
            previewShiftY = previewShiftY,
            previewAudioWeight = boundary?.audioWeight(incoming) ?: 1f,
            previewOverlay = { modifier -> FilmOverlayPreview(displayProject, globalPosition, playing && !busy && preview == null, modifier, freezeCache) },
            onText = { pauseSignal++; playing = false; autoPlay = false; selectedTitleId = null; titleDraft = project.titles },
            onCaptions = { openCaptions() },
            onVisualLayers = { pauseSignal++; playing = false; autoPlay = false; visualDraft = project.visuals },
            timelineAssets = timelineAssets,
            editingFrameRate = project.exportSettings.frameRate,
            onAutoReframe = if (project.exportSettings.canvasRatio.widthOverHeight != null && project.canAutoReframeSelected()) ::startAutoReframe else null,
            onCancelAutoReframe = if (autoReframeJob?.isActive == true) ({ autoReframeJob?.cancel() }) else null,
            onFrameStep = { direction ->
                val current = projectPosition()
                val target = filmStepFrame(current, direction, project.exportSettings.frameRate, project.durationMillis)
                if (target != current) seekProject(target)
            },
            canStepBack = filmStepFrame(globalPosition, -1, project.exportSettings.frameRate, project.durationMillis) < globalPosition,
            canStepForward = filmStepFrame(globalPosition, 1, project.exportSettings.frameRate, project.durationMillis) > globalPosition,
            previewSuspended = visualTransform != null,
            audioKeyframes = clipAudioDraft?.takeIf { it.id == clip.id }?.keyframes ?: clip.audioKeyframes,
            videoSourceFade = displayProject.selected.fades.video,
            audioSourceFade = displayProject.selected.fades.audio,
            baseFadeGain = clip.freeze?.gain ?: 1f,
            reverse = clip.reverse,
            speedCurveAvailable = clip.mainVisualLayerId == null && !clip.reverse && clip.freeze == null && clip.sourcePhoto == null && !isFilmBlankClip(clip.file),
        )
    }

    if (blankClipPanel) {
        VideodeskBlankClipSheet(
            ratio = project.exportSettings.canvasRatio,
            onCancel = { blankClipPanel = false },
            onAdd = { durationMs, colorHex ->
                if (project.clips.size < 64) {
                    val blank = createFilmBlankClip(durationMs = durationMs, colorHex = colorHex, ratio = project.exportSettings.canvasRatio)
                    val insertIndex = (project.clips.indexOfFirst { it.id == project.selectedId }.takeIf { it >= 0 } ?: project.clips.lastIndex) + 1
                    val updatedClips = project.clips.toMutableList().apply { add(insertIndex, blank) }
                    change(project.copy(clips = updatedClips, selectedId = blank.id))
                    select(blank.id)
                } else {
                    message = "動画は64クリップまでです"
                }
                blankClipPanel = false
            },
        )
    }

    if (exportPanel) {
        FilmExportSheet(project, { exportPanel = false }) { settings ->
            change(project.copy(exportSettings = settings)); exportPanel = false; render(true)
        }
    }

    freezePosition?.let { position ->
        FilmFreezeSheet(clip.freeze?.durationMillis ?: 2000, { freezePosition = null }) { duration ->
            val next = if (clip.freeze == null) project.insertFreeze(position, duration)
            else project.copy(clips = project.clips.map { if (it.id == clip.id) it.copy(freeze = clip.freeze.copy(durationMillis = duration)) else it })
            freezePosition = null; change(next); select(project.selected.id)
        }
    }

    titleDraft?.let { draft ->
        VideodeskTitleSheet(
            titles = draft,
            duration = project.durationMillis,
            position = globalPosition,
            onChange = { titleDraft = it },
            onCancel = { titleDraft = null; selectedTitleId = null },
            onApply = { change(project.copy(titles = draft)); titleDraft = null; selectedTitleId = null },
            fonts = titleFonts,
            onImportFont = { id ->
                titleFontTarget = id; titleFontMessage = null
                fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream"))
            },
            busy = busy,
            message = titleFontMessage,
            initialSelectedId = selectedTitleId,
        )
    }

    captionDraft?.let { draft ->
        var speechLanguage by remember(captionSession) { mutableStateOf(FilmSpeechLanguage.Japanese) }
        val recognizer = remember(captionSession, context, speechLanguage) { filmValidationSpeechRecognizer(context, speechLanguage) }
        val canGenerate = clip.file.type == ReferencedMediaType.Video && !isFilmBlankClip(clip.file) && clip.freeze == null && clip.sourcePhoto == null && !clip.reverse
        VideodeskCaptionSheet(
            track = draft,
            duration = project.durationMillis,
            position = globalPosition,
            onChange = { captionDraft = it },
            onImport = { captionImportSession = captionSession; captionPicker.launch(arrayOf("application/x-subrip", "text/plain", "text/*", "application/octet-stream")) },
            onExport = { snapshot -> captionExportSnapshot = snapshot; captionWriter.launch("Captions.srt") },
            onSeek = ::seekProject,
            onCancel = { captionDraft = null; captionSession++; captionMessage = null; captionGeneration?.cancel() },
            onApply = { change(project.copy(captions = draft)); captionDraft = null; captionSession++ },
            busy = busy,
            message = captionMessage,
            onStopGeneration = captionGeneration?.let { job -> { captionMessage = "認識を中止しています"; job.cancel() } },
            speechLanguage = speechLanguage,
            onSpeechLanguageChange = { speechLanguage = it },
            onGenerate = if (recognizer != null && canGenerate) ({
                if (!busy) {
                    val session = captionSession
                    val snapshot = project.copy(captions = draft)
                    busy = true
                    captionMessage = "音声を認識しています"
                    captionGeneration = scope.launch {
                        try {
                            val result = generateFilmClipCaptions(context, snapshot, recognizer)
                            if (captionSession == session && captionDraft != null) {
                                captionDraft = result
                                captionMessage = if (result.cues.size == draft.cues.size) "音声から字幕を作成できませんでした" else null
                            }
                        } catch (error: CancellationException) {
                            if (captionSession == session) captionMessage = "音声認識を中止しました"
                            throw error
                        } catch (_: Exception) {
                            if (captionSession == session) captionMessage = "音声を認識できませんでした"
                        } catch (_: LinkageError) {
                            if (captionSession == session) captionMessage = "音声認識を利用できません"
                        } finally {
                            captionGeneration = null
                            busy = false
                        }
                    }
                }
            }) else null,
        )
    }

    visualDraft?.let { draft ->
        FilmVisualSheet(
            draft,
            project.durationMillis,
            { visualDraft = it },
            { visualPicker.launch(arrayOf("video/*", "image/*")) },
            { visualTransform = null; visualDraft = null },
            { change(project.copy(visuals = draft)); visualTransform = null; visualDraft = null },
            globalPosition,
            ::seekProject,
            onTransform = { layer, time -> seekProject(layer.offsetMillis + time); visualTransform = layer.id to time },
            frameRate = project.exportSettings.frameRate,
        )
    }

    visualTransform?.let { request ->
        val target = visualDraft?.firstOrNull { it.id == request.first }
        if (target != null && playbackFile != null) {
            FilmVisualTransformEditor(
                playbackFile, clip.settings, requestedPosition ?: sourcePosition, displayProject, target, request.second, globalPosition, freezeCache,
                onCancel = { visualTransform = null },
                onApply = { value -> visualDraft = visualDraft?.map { if (it.id == value.id) value else it }; visualTransform = null },
            )
        }
    }

    if (transitionPanel) {
        val index = project.clips.indexOf(clip)
        val canEditBoundary = project.canEditTransitionAfter(index)
        val maximum = project.transitionMaximumAfter(index)
        VideodeskTransitionSheet(
            project = project,
            clip = clip,
            maximum = maximum,
            canEditBoundary = canEditBoundary,
            initialTarget = if (canEditBoundary) transitionInitialTab else VideodeskTransitionTarget.Intro,
            onCancel = { transitionPanel = false },
            onApply = { boundaryType, boundaryMillis, introType, introSec, outroType, outroSec ->
                val updatedClips = if (canEditBoundary) {
                    project.clips.map { if (it.id == clip.id) it.copy(transition = boundaryType, transitionMillis = boundaryMillis) else it }
                } else project.clips
                change(
                    project.copy(
                        clips = updatedClips,
                        introTransition = introType,
                        introTransitionSec = introSec,
                        outroTransition = outroType,
                        outroTransitionSec = outroSec,
                    ),
                )
                transitionPanel = false
            },
            onApplyAllBoundaries = { boundaryType, boundaryMillis, introType, introSec, outroType, outroSec ->
                val applied = project.applyTransitionToAll(boundaryType, boundaryMillis).copy(
                    introTransition = introType,
                    introTransitionSec = introSec,
                    outroTransition = outroType,
                    outroTransitionSec = outroSec,
                )
                change(applied)
                transitionPanel = false
            },
        )
    }

    if (audioPanel) {
        EditorToolSheet(onDismissRequest = { audioPanel = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                EditorPanelTitle("音声トラック")
                Button(onClick = { if (project.audio.size < 8) audioPicker.launch(arrayOf("audio/*")) else message = "音声は8トラックまでです" }, enabled = !busy) { Text("音声を追加") }
                Button(
                    onClick = { audioPanel = false; soundtrackMessage = null; soundtrackPanel = true },
                    enabled = !busy,
                    modifier = Modifier.testTag("film-audio-open-soundtrack-library"),
                ) { Text("音源ライブラリ") }
                Button(
                    onClick = ::requestVoiceover,
                    enabled = !busy && project.audio.size < 8 && projectPosition() < project.durationMillis,
                    modifier = Modifier.testTag("film-audio-add-voiceover"),
                ) { Text("ボイスオーバー") }
                project.audio.forEachIndexed { index, track ->
                    key(track.id) {
                        var draft by remember(track) { mutableStateOf(track) }
                        fun commit() { change(project.copy(audio = project.audio.map { if (it.id == track.id) draft else it })) }
                        Text(track.file.name, maxLines = 1)
                        Text("開始 ${filmTime(draft.offsetMillis)}", fontSize = 12.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                        Slider(
                            draft.offsetMillis.toFloat(),
                            { draft = draft.copy(offsetMillis = it.toLong()) },
                            onValueChangeFinished = ::commit,
                            valueRange = 0f..project.durationMillis.coerceAtLeast(1).toFloat(),
                            enabled = !busy,
                            modifier = Modifier.testTag("film-audio-offset"),
                        )
                        Text("音量 ${(draft.volume * 100).toInt()}%", fontSize = 12.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                        Slider(
                            draft.volume,
                            { draft = draft.copy(volume = it) },
                            onValueChangeFinished = ::commit,
                            valueRange = 0f..2f,
                            enabled = !busy,
                            modifier = Modifier.testTag("film-audio-volume"),
                        )
                        Text(
                            "速度 ${String.format(Locale.ROOT, "%.2f", draft.speed)}×",
                            fontSize = 12.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                        Slider(
                            draft.speed,
                            { draft = draft.copy(speed = it) },
                            onValueChangeFinished = ::commit,
                            valueRange = FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM,
                            enabled = !busy,
                            modifier = Modifier.testTag("film-audio-speed-$index"),
                        )
                        FilmAudioEnhancementControls(
                            draft.audioEnhancement,
                            "film-audio-enhancement-$index",
                            { draft = draft.copy(audioEnhancement = it) },
                            ::commit,
                        )
                        Text("使用範囲 ${filmTime(draft.startMillis)} – ${filmTime(draft.endMillis)}", fontSize = 12.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                        RangeSlider(
                            draft.startMillis.toFloat()..draft.endMillis.toFloat(),
                            {
                                if (it.endInclusive - it.start >= 100) draft = draft.copy(startMillis = it.start.toLong(), endMillis = it.endInclusive.toLong())
                            },
                            onValueChangeFinished = ::commit,
                            valueRange = 0f..track.file.durationMillis.toFloat(),
                            enabled = !busy,
                        )
                        FilmAudioFadeControls(draft, project.durationMillis, index, { draft = it }, ::commit)
                        if (draft.sourceFade != null) {
                            TextButton(
                                onClick = { audioPanel = false; pauseSignal++; playing = false; autoPlay = false; sourceFadeDraft = draft },
                                enabled = !busy,
                                modifier = Modifier.testTag("film-audio-source-fade-$index"),
                            ) { Text("素材フェード") }
                        }
                        TextButton(
                            onClick = { audioPanel = false; pauseSignal++; playing = false; autoPlay = false; audioAutomationDraft = draft },
                            enabled = !busy,
                            modifier = Modifier.testTag("film-audio-keyframes-$index"),
                        ) { Text("キーフレーム") }
                        TextButton(onClick = { change(project.copy(audio = project.audio.filterNot { it.id == track.id })) }, enabled = !busy) { Text("トラックを削除") }
                        HorizontalDivider()
                    }
                }
                if (project.audio.any { track -> track.volume * (track.keyframes.maxOfOrNull { it.gain } ?: 1f) > 1f }) {
                    Text("100%を超える増幅は編集結果の確認・書き出しで反映されます", fontSize = 12.sp)
                }
            }
        }
    }

    if (soundtrackPanel) {
        FilmSoundtrackLibrarySheet(
            entries = soundtrackEntries,
            loading = soundtrackLoading,
            canAdd = !busy && project.audio.size < 8,
            message = soundtrackMessage,
            onImport = { if (!soundtrackLoading) soundtrackPicker.launch(arrayOf("audio/*")) },
            onAdd = { entry ->
                if (!busy && project.audio.size < 8) scope.launch {
                    soundtrackLoading = true
                    soundtrackMessage = null
                    var imported: FilmSoundtrackProjectCopy? = null
                    try {
                        val projectCopy = soundtrackLibrary.copyToProject(entry)
                        imported = projectCopy
                        soundtrackProjectCopies += projectCopy.temporaryFile
                        change(project.copy(audio = project.audio + FilmAudioTrack(projectCopy.media)))
                        soundtrackPanel = false
                        audioPanel = true
                    } catch (error: CancellationException) {
                        imported?.temporaryFile?.let { temporary ->
                            soundtrackProjectCopies.remove(temporary)
                            temporary.delete()
                        }
                        throw error
                    } catch (_: Exception) {
                        imported?.temporaryFile?.let { temporary ->
                            soundtrackProjectCopies.remove(temporary)
                            temporary.delete()
                        }
                        soundtrackMessage = "音源を追加できませんでした"
                    } finally {
                        soundtrackLoading = false
                    }
                }
            },
            onRemove = { entry ->
                scope.launch {
                    soundtrackLoading = true
                    try {
                        soundtrackEntries = soundtrackLibrary.remove(entry.id)
                        soundtrackMessage = null
                    } catch (_: Exception) {
                        soundtrackMessage = "音源を削除できませんでした"
                    } finally {
                        soundtrackLoading = false
                    }
                }
            },
            onDismiss = { soundtrackPanel = false },
        )
    }

    if (voiceoverPanel) {
        FilmVoiceoverSheet(
            countdown = voiceoverCountdown,
            recording = voiceoverCapture != null,
            working = voiceoverWorking,
            level = voiceoverLevel,
            error = voiceoverError,
            onStart = { if (voiceoverCapture == null && voiceoverCountdown == 0) { voiceoverError = null; voiceoverRequestId++ } },
            onStop = { finishVoiceover(true) },
            onCancel = { finishVoiceover(false) },
        )
    }

    audioAutomationDraft?.let { draft ->
        FilmAudioAutomationSheet(
            draft,
            globalPosition,
            { value -> if (audioAutomationDraft?.id == value.id) audioAutomationDraft = value },
            onSeek = { value -> if (audioAutomationDraft?.id == draft.id) seekProject(value) },
            onCancel = { audioAutomationDraft = null; audioPanel = true },
            onApply = { change(project.copy(audio = project.audio.map { if (it.id == draft.id) draft else it })); audioAutomationDraft = null; audioPanel = true },
        )
    }

    clipAudioDraft?.let { draft ->
        FilmAudioAutomationSheet(
            draft,
            globalPosition,
            { value -> if (clipAudioDraft?.id == value.id) clipAudioDraft = value },
            onSeek = { value ->
                if (clipAudioDraft?.id == draft.id) {
                    val target = project.clips.firstOrNull { it.id == draft.id }
                    if (target != null) select(target.id, localPosition = (value - draft.offsetMillis).coerceIn(0, target.durationMillis - 1))
                }
            },
            onCancel = { clipAudioDraft = null },
            onApply = { change(project.copy(clips = project.clips.map { if (it.id == draft.id) it.copy(audioKeyframes = draft.keyframes) else it })); clipAudioDraft = null },
        )
    }

    clipFadeDraft?.let { draft ->
        val start = (draft.settings.start * draft.sourceDurationMillis).toLong()
        val end = maxOf(start + 1, (draft.settings.end * draft.sourceDurationMillis).toLong())
        FilmClipFadeSheet(
            draft.fades,
            start,
            end,
            draft.settings.speed,
            sourcePosition,
            onChange = { value -> if (clipFadeDraft?.id == draft.id) clipFadeDraft = draft.copy(fades = value) },
            onSeek = { value -> if (clipFadeDraft?.id == draft.id) select(draft.id, localPosition = draft.localAtSource(value)) },
            onCancel = { clipFadeDraft = null },
            onApply = { change(project.copy(clips = project.clips.map { if (it.id == draft.id) it.copy(fades = draft.fades) else it })); clipFadeDraft = null },
        )
    }

    sourceFadeDraft?.let { draft ->
        FilmClipFadeSheet(
            FilmClipFades(draft.sourceFade, draft.sourceFade),
            draft.startMillis,
            draft.endMillis,
            draft.speed,
            draft.startMillis + ((globalPosition - draft.offsetMillis) * draft.speed).toLong(),
            onChange = { value -> if (sourceFadeDraft?.id == draft.id) sourceFadeDraft = draft.copy(sourceFade = value.audio) },
            onSeek = { value -> if (sourceFadeDraft?.id == draft.id) seekProject(draft.offsetMillis + ((value - draft.startMillis) / draft.speed).toLong()) },
            onCancel = { sourceFadeDraft = null; audioPanel = true },
            onApply = { change(project.copy(audio = project.audio.map { if (it.id == draft.id) draft else it })); sourceFadeDraft = null; audioPanel = true },
            audioOnly = true,
        )
    }

    preview?.let { result ->
        Dialog(onDismissRequest = { preview = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(color = Color.Transparent, contentColor = Color.White, modifier = Modifier.editorGlass(24)) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    TextButton(onClick = { preview = null }) { Text("編集へ戻る") }
                    key(result.uri) { FastEditPreview(result) }
                }
            }
        }
    }
}

/**
 * 境界トランジション（全21種＋全境界一括適用）とイントロ／アウトロトランジションを統合した設定シート。
 */
@Composable
private fun VideodeskTransitionSheet(
    project: FilmProject,
    clip: FilmClip,
    maximum: Long,
    canEditBoundary: Boolean,
    initialTarget: VideodeskTransitionTarget,
    onCancel: () -> Unit,
    onApply: (FilmTransition, Long, FilmTransition, Float, FilmTransition, Float) -> Unit,
    onApplyAllBoundaries: (FilmTransition, Long, FilmTransition, Float, FilmTransition, Float) -> Unit,
) {
    var targetTab by remember(clip.id, initialTarget) { mutableStateOf(initialTarget) }
    var transition by remember(clip.id) { mutableStateOf(clip.transition) }
    var length by remember(clip.id, maximum) {
        mutableLongStateOf(clip.transitionMillis.coerceIn(FILM_TRANSITION_MINIMUM_MILLIS, maximum.coerceAtLeast(FILM_TRANSITION_MINIMUM_MILLIS)))
    }
    var introTransition by remember(project.introTransition) { mutableStateOf(project.introTransition) }
    var introSec by remember(project.introTransitionSec) { mutableFloatStateOf(project.introTransitionSec) }
    var outroTransition by remember(project.outroTransition) { mutableStateOf(project.outroTransition) }
    var outroSec by remember(project.outroTransitionSec) { mutableFloatStateOf(project.outroTransitionSec) }
    var selectedCategory by remember { mutableStateOf<FilmTransitionCategory?>(null) }

    val filteredTransitions = remember(selectedCategory) {
        val cat = selectedCategory
        if (cat == null) FilmTransition.entries
        else listOf(FilmTransition.Cut) + FilmTransition.entries.filter { it != FilmTransition.Cut && filmTransitionCategory(it) == cat }
    }

    val boundaryValid = transition == FilmTransition.Cut || maximum >= FILM_TRANSITION_MINIMUM_MILLIS
    val applyEnabled = when (targetTab) {
        VideodeskTransitionTarget.Boundary -> boundaryValid
        VideodeskTransitionTarget.Intro, VideodeskTransitionTarget.Outro -> true
    }

    EditorToolSheet(onDismissRequest = onCancel) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .navigationBarsPadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorPanelTitle("トランジション")
            // 境界／イントロ／アウトロの切替タブ
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VideodeskTransitionTarget.entries.forEach { tab ->
                    val tabEnabled = tab != VideodeskTransitionTarget.Boundary || canEditBoundary
                    FilterChip(
                        selected = targetTab == tab,
                        onClick = { targetTab = tab },
                        enabled = tabEnabled,
                        label = { Text(tab.label) },
                        modifier = Modifier.weight(1f).testTag("film-transition-tab-${tab.name}"),
                    )
                }
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // カテゴリフィルタ（デフォルト「すべて」）
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("すべて") },
                        modifier = Modifier.testTag("film-transition-category-All"),
                    )
                    FilmTransitionCategory.entries.filter { it != FilmTransitionCategory.Cut }.forEach { category ->
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = { selectedCategory = category },
                            label = { Text(filmTransitionCategoryLabel(category)) },
                            modifier = Modifier.testTag("film-transition-category-${category.name}"),
                        )
                    }
                }

                when (targetTab) {
                    VideodeskTransitionTarget.Boundary -> {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            filteredTransitions.forEach { value ->
                                FilterChip(
                                    selected = transition == value,
                                    onClick = { transition = value },
                                    enabled = value == FilmTransition.Cut || maximum >= FILM_TRANSITION_MINIMUM_MILLIS,
                                    label = { Text(filmTransitionLabel(value)) },
                                    modifier = Modifier.testTag("film-transition-${value.name}"),
                                )
                            }
                        }
                        if (transition != FilmTransition.Cut && maximum >= FILM_TRANSITION_MINIMUM_MILLIS) {
                            PhotoAdjustmentControl(
                                "長さ",
                                filmTime(length),
                                length.toFloat(),
                                FILM_TRANSITION_MINIMUM_MILLIS.toFloat()..maximum.toFloat(),
                                "film-transition-duration",
                            ) { length = it.toLong() }
                        }
                        if (project.clips.size > 1) {
                            val interaction = remember { MutableInteractionSource() }
                            OutlinedButton(
                                onClick = {
                                    onApplyAllBoundaries(transition, length, introTransition, introSec, outroTransition, outroSec)
                                },
                                enabled = boundaryValid,
                                interactionSource = interaction,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .editorPressMotion(interaction, enabled = boundaryValid, label = "全境界トランジション適用")
                                    .testTag("film-transition-apply-all"),
                            ) {
                                Text("すべての境界に適用", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    VideodeskTransitionTarget.Intro -> {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            filteredTransitions.forEach { value ->
                                FilterChip(
                                    selected = introTransition == value,
                                    onClick = { introTransition = value },
                                    label = { Text(filmTransitionLabel(value)) },
                                    modifier = Modifier.testTag("film-intro-transition-${value.name}"),
                                )
                            }
                        }
                        if (introTransition != FilmTransition.Cut) {
                            PhotoAdjustmentControl(
                                "イントロ時間",
                                String.format(Locale.ROOT, "%.2fs", introSec),
                                introSec,
                                0.1f..5f,
                                "film-intro-transition-duration",
                            ) { introSec = it.coerceIn(0f, 5f) }
                        }
                    }
                    VideodeskTransitionTarget.Outro -> {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            filteredTransitions.forEach { value ->
                                FilterChip(
                                    selected = outroTransition == value,
                                    onClick = { outroTransition = value },
                                    label = { Text(filmTransitionLabel(value)) },
                                    modifier = Modifier.testTag("film-outro-transition-${value.name}"),
                                )
                            }
                        }
                        if (outroTransition != FilmTransition.Cut) {
                            PhotoAdjustmentControl(
                                "アウトロ時間",
                                String.format(Locale.ROOT, "%.2fs", outroSec),
                                outroSec,
                                0.1f..5f,
                                "film-outro-transition-duration",
                            ) { outroSec = it.coerceIn(0f, 5f) }
                        }
                    }
                }
            }
            EditorPanelActions(
                onCancel,
                { onApply(transition, length, introTransition, introSec, outroTransition, outroSec) },
                "film-transition-apply",
                enabled = applyEnabled,
            )
        }
    }
}

/**
 * 単色ブランククリップ（黒／白／カスタム色・長さ）を作成してタイムラインへ挿入するシート。
 */
@Composable
internal fun VideodeskBlankClipSheet(
    ratio: FilmCanvasRatio,
    onCancel: () -> Unit,
    onAdd: (Long, String) -> Unit,
) {
    var colorHex by remember { mutableStateOf("#000000") }
    var durationMillis by remember { mutableLongStateOf(3000L) }
    val validColor = parseFilmTitleHexColor(colorHex) != null

    EditorToolSheet(onDismissRequest = onCancel) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .navigationBarsPadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EditorPanelTitle("ブランククリップ")
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf("#000000", "#FFFFFF", "#161B24", "#1A2E4C", "#4D1924", "#1F3326").forEach { presetHex ->
                    val parsed = parseFilmTitleHexColor(presetHex) ?: 0xFF000000.toInt()
                    val selected = colorHex.equals(presetHex, ignoreCase = true)
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable { colorHex = presetHex }
                            .semantics {
                                contentDescription = "ブランク色 $presetHex"
                                this.selected = selected
                            }
                            .testTag("film-blank-color-${presetHex.removePrefix("#")}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(parsed))
                                .border(if (selected) 3.dp else 1.dp, Color.White, CircleShape),
                        )
                    }
                }
            }
            OutlinedTextField(
                value = colorHex,
                onValueChange = { if (it.length <= 7) colorHex = it },
                label = { Text("HEX") },
                singleLine = true,
                isError = !validColor,
                modifier = Modifier.fillMaxWidth().testTag("film-blank-color-hex"),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(1000L, 2000L, 3000L, 5000L, 10000L).forEach { ms ->
                    FilterChip(
                        selected = durationMillis == ms,
                        onClick = { durationMillis = ms },
                        label = { Text("${ms / 1000}s", style = TextStyle(fontFeatureSettings = "tnum")) },
                        modifier = Modifier.testTag("film-blank-duration-$ms"),
                    )
                }
            }
            PhotoAdjustmentControl(
                "長さ",
                String.format(Locale.ROOT, "%.1f 秒", durationMillis / 1000f),
                durationMillis.toFloat(),
                500f..15000f,
                "film-blank-duration-slider",
            ) { durationMillis = it.toLong().coerceIn(500L, 15000L) }
            val (w, h) = remember(ratio) { filmBlankDimensions(ratio) }
            val previewParsed = parseFilmTitleHexColor(colorHex) ?: 0xFF000000.toInt()
            Row(
                Modifier
                    .fillMaxWidth()
                    .editorGlass(14)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(width = 48.dp, height = 28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(previewParsed))
                        .border(0.9.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(8.dp)),
                )
                Text(
                    "$w × $h · ${String.format(Locale.ROOT, "%.1fs", durationMillis / 1000f)}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            }
            EditorPanelActions(
                onCancel = onCancel,
                onApply = { onAdd(durationMillis, colorHex) },
                applyTag = "film-blank-apply",
                enabled = validColor,
                applyLabel = "挿入",
            )
        }
    }
}

/**
 * スタイルプリセット・フォント検索・BYOF カスタムフォント読み込みを備えたテキスト編集シート。
 */
@Composable
private fun VideodeskTitleSheet(
    titles: List<FilmTitle>,
    duration: Long,
    position: Long,
    onChange: (List<FilmTitle>) -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    fonts: List<FilmFontEntry> = emptyList(),
    onImportFont: (String) -> Unit = {},
    busy: Boolean = false,
    message: String? = null,
    initialSelectedId: String? = null,
) {
    var selectedId by remember(initialSelectedId) {
        mutableStateOf(initialSelectedId?.takeIf { id -> titles.any { it.id == id } } ?: titles.lastOrNull()?.id)
    }
    val selected = titles.firstOrNull { it.id == selectedId } ?: titles.lastOrNull()
    var colorHex by remember(selected?.id) { mutableStateOf(selected?.color?.let(::filmTitleColorHex).orEmpty()) }
    LaunchedEffect(selected?.id, selected?.color) {
        val targetColor = selected?.color
        if (targetColor == null) {
            colorHex = ""
        } else if (parseFilmTitleHexColor(colorHex) != targetColor) {
            colorHex = filmTitleColorHex(targetColor)
        }
    }
    var fontQuery by remember { mutableStateOf("") }
    fun update(title: FilmTitle) { onChange(titles.map { if (it.id == title.id) title else it }) }

    EditorToolSheet(onDismissRequest = onCancel) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .navigationBarsPadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EditorPanelTitle("テキスト")
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        val start = position.coerceIn(0, (duration - 100).coerceAtLeast(0))
                        val added = FilmTitle("", start, (start + 3000).coerceAtMost(duration).coerceAtLeast(start + 1))
                        onChange(titles + added); selectedId = added.id
                    },
                    enabled = titles.size < 32,
                    modifier = Modifier.fillMaxWidth().testTag("film-title-add"),
                ) { Text("テキストを追加") }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    titles.forEachIndexed { index, title ->
                        FilterChip(
                            selected = title.id == selected?.id,
                            onClick = { selectedId = title.id },
                            label = { Text(title.text.ifBlank { "テキスト" }, maxLines = 1) },
                            modifier = Modifier.testTag("film-title-$index"),
                        )
                    }
                }
                selected?.let { title ->
                    OutlinedTextField(
                        title.text,
                        { update(title.copy(text = it.take(500))) },
                        label = { Text("テキスト") },
                        modifier = Modifier.fillMaxWidth().testTag("film-title-text"),
                    )
                    Text(
                        "${filmTime(title.startMillis)} — ${filmTime(title.endMillis)}",
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    RangeSlider(
                        title.startMillis.coerceAtMost(duration).toFloat()..title.endMillis.coerceAtMost(duration).toFloat(),
                        { range ->
                            if (range.endInclusive - range.start >= minOf(100L, duration)) {
                                update(title.copy(startMillis = range.start.toLong(), endMillis = range.endInclusive.toLong()))
                            }
                        },
                        valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                        modifier = Modifier.testTag("film-title-range"),
                    )
                    // スタイルプリセット
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        VideodeskTitleStylePreset.entries.forEach { preset ->
                            FilterChip(
                                selected = title.font == preset.font && title.bold == preset.bold && title.color == preset.color && title.background == preset.background,
                                onClick = {
                                    update(
                                        title.copy(
                                            font = preset.font,
                                            bold = preset.bold,
                                            size = preset.size,
                                            color = preset.color,
                                            background = preset.background,
                                            alignment = preset.alignment,
                                        ),
                                    )
                                },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("film-title-preset-${preset.name}"),
                            )
                        }
                    }
                    // フォント検索欄
                    OutlinedTextField(
                        value = fontQuery,
                        onValueChange = { fontQuery = it },
                        placeholder = { Text("フォント検索") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("film-title-font-search"),
                    )
                    val trimmedQuery = fontQuery.trim()
                    val systemFonts = remember(trimmedQuery) {
                        listOf("sans-serif" to "標準", "serif" to "セリフ", "monospace" to "等幅")
                            .filter { (key, label) ->
                                trimmedQuery.isEmpty() || label.contains(trimmedQuery, ignoreCase = true) || key.contains(trimmedQuery, ignoreCase = true)
                            }
                    }
                    val customFonts = remember(fonts, trimmedQuery) {
                        fonts.filter { entry ->
                            trimmedQuery.isEmpty() || entry.name.contains(trimmedQuery, ignoreCase = true)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        systemFonts.forEach { (font, label) ->
                            FilterChip(
                                selected = title.font == font,
                                onClick = { update(title.copy(font = font)) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("film-title-font-$font"),
                            )
                        }
                        customFonts.forEach { entry ->
                            FilterChip(
                                selected = title.font == entry.fontKey,
                                onClick = { update(title.copy(font = entry.fontKey)) },
                                label = { Text(entry.name, maxLines = 1) },
                                modifier = Modifier.testTag("film-title-font-${entry.id}"),
                            )
                        }
                        FilterChip(
                            selected = title.bold,
                            onClick = { update(title.copy(bold = !title.bold)) },
                            label = { Text("太字") },
                            modifier = Modifier.testTag("film-title-bold"),
                        )
                        FilterChip(
                            selected = title.background != 0,
                            onClick = { update(title.copy(background = if (title.background == 0) 0x99000000.toInt() else 0)) },
                            label = { Text("背景") },
                            modifier = Modifier.testTag("film-title-background"),
                        )
                    }
                    if (title.font.startsWith(FILM_CUSTOM_FONT_PREFIX) && fonts.none { it.fontKey == title.font }) {
                        Text("フォントが見つかりません", fontSize = 11.sp, color = Color(0xFFFFB4A8))
                    }
                    TextButton(
                        onClick = { onImportFont(title.id) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("film-title-import-font"),
                    ) { Text("フォントを読み込む") }
                    message?.let { Text(it, fontSize = 11.sp, color = Color(0xFFFFB4A8)) }
                    TextButton(
                        onClick = { onChange(titles.map { it.withAppearanceFrom(title) }) },
                        modifier = Modifier.fillMaxWidth().testTag("film-title-apply-all"),
                    ) { Text("すべてのテキストに適用") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        FilmTitleAlignment.entries.forEach { alignment ->
                            val label = when (alignment) {
                                FilmTitleAlignment.Left -> "左"
                                FilmTitleAlignment.Center -> "中央"
                                FilmTitleAlignment.Right -> "右"
                            }
                            FilterChip(
                                selected = title.alignment == alignment,
                                onClick = { update(title.copy(alignment = alignment)) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("film-title-alignment-${alignment.name.lowercase()}"),
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            title.duplicateAfter(duration)?.let { duplicate ->
                                onChange(titles + duplicate)
                                selectedId = duplicate.id
                            }
                        },
                        enabled = titles.size < 32 && title.endMillis < duration,
                        modifier = Modifier.fillMaxWidth().testTag("film-title-duplicate"),
                    ) { Text("複製") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        listOf(-1, 0xFF111111.toInt(), 0xFFFFD76C.toInt(), 0xFFFF6E82.toInt(), 0xFF77BCFF.toInt()).forEach { color ->
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(color))
                                    .border(if (title.color == color) 3.dp else 1.dp, Color.White, CircleShape)
                                    .clickable { update(title.copy(color = color)) }
                                    .semantics {
                                        contentDescription = "文字色 ${color.toUInt().toString(16)}"
                                        this.selected = title.color == color
                                    },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = colorHex,
                        onValueChange = { value ->
                            if (value.length <= 7) {
                                colorHex = value
                                parseFilmTitleHexColor(value)?.let { update(title.copy(color = it)) }
                            }
                        },
                        label = { Text("HEX") },
                        singleLine = true,
                        isError = parseFilmTitleHexColor(colorHex) == null,
                        supportingText = if (parseFilmTitleHexColor(colorHex) == null) ({ Text("6桁の16進数") }) else null,
                        modifier = Modifier.fillMaxWidth().testTag("film-title-custom-color"),
                    )
                    PhotoAdjustmentControl("大きさ", "${(title.size * 100).roundToInt()}", title.size, .02f.. .3f, "film-title-size") { update(title.copy(size = it)) }
                    PhotoAdjustmentControl("幅", "${(title.textWidth * 100).roundToInt()}%", title.textWidth, FILM_TITLE_TEXT_WIDTH_MINIMUM..1f, "film-title-text-width") { update(title.copy(textWidth = it)) }
                    PhotoAdjustmentControl("横位置", "${(title.x * 100).roundToInt()}", title.x, 0f..1f, "film-title-x") { update(title.copy(x = it)) }
                    PhotoAdjustmentControl("縦位置", "${(title.y * 100).roundToInt()}", title.y, 0f..1f, "film-title-y") { update(title.copy(y = it)) }
                    TextButton(onClick = { onChange(titles.filterNot { it.id == title.id }) }) { Text("削除") }
                }
            }
            EditorPanelActions(
                onCancel,
                onApply,
                "film-title-apply",
                enabled = titles.all { it.text.isNotBlank() } && (selected == null || parseFilmTitleHexColor(colorHex) != null),
                cancelTag = "film-title-cancel",
            )
        }
    }
}

/**
 * クイックタイミング調整とスタイルプリセットを備えた字幕編集シート。
 */
@Composable
private fun VideodeskCaptionSheet(
    track: FilmCaptions,
    duration: Long,
    position: Long,
    onChange: (FilmCaptions) -> Unit,
    onImport: () -> Unit,
    onExport: (FilmCaptions) -> Unit,
    onSeek: (Long) -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    busy: Boolean = false,
    message: String? = null,
    onGenerate: (() -> Unit)? = null,
    onStopGeneration: (() -> Unit)? = null,
    speechLanguage: FilmSpeechLanguage = FilmSpeechLanguage.Japanese,
    onSpeechLanguageChange: (FilmSpeechLanguage) -> Unit = {},
) {
    var selectedId by remember {
        mutableStateOf(
            track.cues.firstOrNull { position >= it.startMillis && position < it.endMillis }?.id
                ?: track.cues.filter { it.startMillis >= position }.minByOrNull { it.startMillis }?.id
                ?: track.cues.lastOrNull()?.id,
        )
    }
    val selected = track.cues.firstOrNull { it.id == selectedId } ?: track.cues.firstOrNull()
    var start by remember(selected?.id) { mutableStateOf(selected?.let { filmCaptionTime(it.startMillis) } ?: "") }
    var end by remember(selected?.id) { mutableStateOf(selected?.let { filmCaptionTime(it.endMillis) } ?: "") }
    LaunchedEffect(selected?.id, selected?.startMillis) {
        val target = selected?.startMillis
        if (target == null) start = ""
        else if (parseFilmCaptionTime(start) != target) start = filmCaptionTime(target)
    }
    LaunchedEffect(selected?.id, selected?.endMillis) {
        val target = selected?.endMillis
        if (target == null) end = ""
        else if (parseFilmCaptionTime(end) != target) end = filmCaptionTime(target)
    }
    val startTime = parseFilmCaptionTime(start)
    val endTime = parseFilmCaptionTime(end)
    val validTimes = selected == null || (startTime != null && endTime != null && endTime > startTime)
    val valid = validTimes && track.cues.all { it.text.isNotBlank() }

    fun update(cue: FilmCaption) = onChange(track.copy(cues = track.cues.map { if (it.id == cue.id) cue else it }))
    fun updateTimes(a: String, b: String) {
        start = a; end = b
        val from = parseFilmCaptionTime(a); val until = parseFilmCaptionTime(b)
        if (selected != null && from != null && until != null && until > from) {
            update(selected.copy(startMillis = from, endMillis = until))
        }
    }

    EditorToolSheet(onDismissRequest = onCancel) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .navigationBarsPadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EditorPanelTitle("字幕")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onImport, enabled = !busy, modifier = Modifier.testTag("film-caption-import")) { Text("SRTを開く") }
                TextButton(onClick = { onExport(track) }, enabled = !busy && valid && track.cues.isNotEmpty(), modifier = Modifier.testTag("film-caption-export")) { Text("SRTで保存") }
                TextButton(
                    onClick = {
                        val from = position.coerceIn(0, (duration - 1).coerceAtLeast(0))
                        val cue = FilmCaption("", from, (from + 2000).coerceAtMost(duration).coerceAtLeast(from + 1))
                        onChange(track.copy(cues = track.cues + cue)); selectedId = cue.id
                    },
                    enabled = !busy && validTimes && track.cues.size < 1000,
                    modifier = Modifier.testTag("film-caption-add"),
                ) { Text("追加") }
            }
            if (onStopGeneration != null) {
                TextButton(onClick = onStopGeneration, modifier = Modifier.testTag("film-caption-stop")) { Text("認識を中止") }
            } else onGenerate?.let { generate ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilmSpeechLanguage.entries.forEach { language ->
                        FilterChip(
                            selected = speechLanguage == language,
                            onClick = { onSpeechLanguageChange(language) },
                            enabled = !busy,
                            label = { Text(language.label) },
                            modifier = Modifier.testTag("film-caption-language-${language.code}"),
                        )
                    }
                }
                TextButton(
                    onClick = generate,
                    enabled = !busy && valid && track.cues.size < 1000,
                    modifier = Modifier.testTag("film-caption-generate"),
                ) { Text("音声から字幕を作成") }
            }
            message?.let { Text(it, fontSize = 12.sp, modifier = Modifier.testTag("film-caption-message")) }
            if (track.cues.isNotEmpty()) LazyColumn(Modifier.fillMaxWidth().heightIn(max = 132.dp).testTag("film-caption-list")) {
                items(track.cues.sortedBy { it.startMillis }, key = { it.id }) { cue ->
                    FilterChip(
                        selected = cue.id == selected?.id,
                        enabled = !busy && validTimes,
                        onClick = { selectedId = cue.id; onSeek(cue.startMillis) },
                        label = {
                            Column {
                                Text(
                                    "${filmCaptionTime(cue.startMillis)} — ${filmCaptionTime(cue.endMillis)}",
                                    fontSize = 10.sp,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                                Text(cue.text.ifBlank { "字幕" }, maxLines = 1)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem(
                                fadeInSpec = null,
                                fadeOutSpec = null,
                                placementSpec = androidx.compose.animation.core.spring(dampingRatio = .9f, stiffness = 500f),
                            )
                            .testTag("film-caption-${cue.id}"),
                    )
                }
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .testTag("film-caption-controls"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                selected?.let { cue ->
                    OutlinedTextField(
                        cue.text,
                        { value ->
                            val text = value.take(500).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
                            update(cue.copy(text = text))
                        },
                        label = { Text("字幕") },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("film-caption-text"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            start,
                            { updateTimes(it, end) },
                            label = { Text("開始") },
                            singleLine = true,
                            isError = !validTimes,
                            enabled = !busy,
                            modifier = Modifier.weight(1f).testTag("film-caption-start"),
                        )
                        OutlinedTextField(
                            end,
                            { updateTimes(start, it) },
                            label = { Text("終了") },
                            singleLine = true,
                            isError = !validTimes,
                            enabled = !busy,
                            modifier = Modifier.weight(1f).testTag("film-caption-end"),
                        )
                    }
                    // 現在位置スナップ＆微調整チップ
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TextButton(
                            onClick = {
                                val nextStart = position.coerceIn(0L, (cue.endMillis - 100L).coerceAtLeast(0L))
                                if (nextStart < cue.endMillis) update(cue.copy(startMillis = nextStart))
                            },
                            enabled = !busy && position < cue.endMillis,
                            modifier = Modifier.testTag("film-caption-snap-start"),
                        ) { Text("現在位置を開始へ", fontSize = 12.sp) }
                        TextButton(
                            onClick = {
                                val nextEnd = position.coerceIn(cue.startMillis + 100L, duration.coerceAtLeast(cue.startMillis + 100L))
                                if (nextEnd > cue.startMillis) update(cue.copy(endMillis = nextEnd))
                            },
                            enabled = !busy && position > cue.startMillis,
                            modifier = Modifier.testTag("film-caption-snap-end"),
                        ) { Text("現在位置を終了へ", fontSize = 12.sp) }
                        listOf(-500L to "-0.5s", -100L to "-0.1s", 100L to "+0.1s", 500L to "+0.5s").forEach { (delta, label) ->
                            FilterChip(
                                selected = false,
                                enabled = !busy,
                                onClick = {
                                    val span = (cue.endMillis - cue.startMillis).coerceAtLeast(100L)
                                    val shiftedStart = (cue.startMillis + delta).coerceIn(0L, (duration - span).coerceAtLeast(0L))
                                    val shiftedEnd = (shiftedStart + span).coerceAtMost(duration.coerceAtLeast(shiftedStart + 100L))
                                    if (shiftedEnd > shiftedStart) update(cue.copy(startMillis = shiftedStart, endMillis = shiftedEnd))
                                },
                                label = { Text(label, style = TextStyle(fontFeatureSettings = "tnum")) },
                            )
                        }
                    }
                    TextButton(
                        onClick = { onChange(track.copy(cues = track.cues.filterNot { it.id == cue.id })); selectedId = null },
                        enabled = !busy,
                        modifier = Modifier.testTag("film-caption-delete"),
                    ) { Text("削除") }
                }
                // 字幕スタイルプリセット
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    VideodeskCaptionStylePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = track.style.font == preset.font && track.style.bold == preset.bold && track.style.color == preset.color && track.style.background == preset.background,
                            onClick = {
                                onChange(
                                    track.copy(
                                        style = track.style.copy(
                                            font = preset.font,
                                            bold = preset.bold,
                                            color = preset.color,
                                            background = preset.background,
                                            size = preset.size,
                                        ),
                                    ),
                                )
                            },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("film-caption-preset-${preset.name}"),
                        )
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = track.enabled, onClick = { onChange(track.copy(enabled = !track.enabled)) }, label = { Text("表示") }, modifier = Modifier.testTag("film-caption-enabled"))
                    FilterChip(selected = track.style.bold, onClick = { onChange(track.copy(style = track.style.copy(bold = !track.style.bold))) }, label = { Text("太字") })
                    FilterChip(selected = track.style.background != 0, onClick = { onChange(track.copy(style = track.style.copy(background = if (track.style.background == 0) 0x99000000.toInt() else 0))) }, label = { Text("背景") })
                    listOf("sans-serif" to "標準", "serif" to "セリフ", "monospace" to "等幅").forEach { (font, label) ->
                        FilterChip(selected = track.style.font == font, onClick = { onChange(track.copy(style = track.style.copy(font = font))) }, label = { Text(label) })
                    }
                }
                PhotoAdjustmentControl("大きさ", "${(track.style.size * 100).roundToInt()}%", track.style.size, .02f.. .12f, "film-caption-size") {
                    onChange(track.copy(style = track.style.copy(size = it)))
                }
                PhotoAdjustmentControl("縦位置", "${(track.style.y * 100).roundToInt()}%", track.style.y, 0f..1f, "film-caption-y") {
                    onChange(track.copy(style = track.style.copy(y = it)))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(-1 to "白", 0xFFFFD76C.toInt() to "黄", 0xFF77BCFF.toInt() to "青").forEach { (color, label) ->
                        FilterChip(selected = track.style.color == color, onClick = { onChange(track.copy(style = track.style.copy(color = color))) }, label = { Text(label) })
                    }
                }
            }
            EditorPanelActions(onCancel, onApply, "film-caption-apply", enabled = !busy && valid)
        }
    }
}
