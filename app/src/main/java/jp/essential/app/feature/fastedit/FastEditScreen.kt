package jp.essential.app.feature.fastedit

import android.graphics.BitmapFactory
import android.os.Build
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import jp.essential.app.feature.files.*
import jp.essential.app.feature.widgets.WidgetGlass
import jp.essential.app.feature.widgets.WidgetButton
import jp.essential.app.ui.EssentialMediaPickerContract
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale

enum class FastEditLaunchMode { All, Premiere, Photoshop, Lightroom }

@Composable
fun FastEditScreen(
    onBack: () -> Unit,
    sharedPhotoUri: String? = null,
    sharedPhotoRevision: Int = 0,
    onSharedPhotoConsumed: () -> Unit = {},
    openPhotoLibraryOnLaunch: Boolean = false,
    launchMode: FastEditLaunchMode = FastEditLaunchMode.All,
) = FastEditScreenContent(onBack, null, sharedPhotoUri, sharedPhotoRevision, onSharedPhotoConsumed, openPhotoLibraryOnLaunch, launchMode)

internal data class FastEditPickerLaunchOverrides(
    val photos: (PickVisualMediaRequest, (Uri?) -> Unit) -> Unit,
    val files: (Array<String>, (Uri?) -> Unit) -> Unit,
)

@Composable
internal fun FastEditScreenForPickerTest(
    onBack: () -> Unit,
    overrides: FastEditPickerLaunchOverrides,
    launchMode: FastEditLaunchMode = FastEditLaunchMode.All,
) {
    FastEditScreenContent(onBack, overrides, null, 0, {}, false, launchMode)
}

@Composable
private fun FastEditScreenContent(
    onBack: () -> Unit,
    pickerOverrides: FastEditPickerLaunchOverrides?,
    sharedPhotoUri: String?,
    sharedPhotoRevision: Int,
    onSharedPhotoConsumed: () -> Unit,
    openPhotoLibraryOnLaunch: Boolean,
    launchMode: FastEditLaunchMode,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val files = remember { MediaFileEngine(context.applicationContext) }
    val engine = remember { FastEditEngine(context.applicationContext) }
    val projectStore = remember { EditorProjectStore(context.applicationContext) }
    var projectEntries by remember { mutableStateOf<List<EditorProjectEntry>>(emptyList()) }
    var adjustmentClipboard by remember { mutableStateOf<PhotoAdjustmentClipboard?>(null) }
    var batchPasteMode by remember { mutableStateOf(false) }
    var selectedBatchProjects by remember { mutableStateOf<Set<String>>(emptySet()) }
    var batchPasteGroups by remember { mutableStateOf<Set<PhotoAdjustmentCopyGroup>>(emptySet()) }
    var batchPasteConfirm by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<EditorProjectEntry?>(null) }
    var projectName by remember { mutableStateOf("") }
    var loadedProject by remember { mutableStateOf<LoadedEditorProject?>(null) }
    var file by remember { mutableStateOf<ReferencedFile?>(null) }
    var importRevision by remember { mutableIntStateOf(0) }
    var cameraOpen by remember { mutableStateOf(false) }
    var cameraPhotoFile by remember { mutableStateOf<File?>(null) }
    var settings by remember { mutableStateOf(FastEditSettings()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ReferencedFile?>(null) }
    var rendered by remember { mutableStateOf<File?>(null) }
    var generatedStillFile by remember { mutableStateOf<File?>(null) }
    var pendingSharedPhoto by remember { mutableStateOf<Uri?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            rendered?.delete()
            cameraPhotoFile?.delete()
            generatedStillFile?.delete()
        }
    }
    suspend fun preparePickedForEditor(selected: ReferencedFile): Pair<ReferencedFile, LoadedEditorProject?> {
        if (launchMode == FastEditLaunchMode.Premiere && selected.type == ReferencedMediaType.Image) {
            val clip = withContext(Dispatchers.IO) { createFilmStillClip(context, selected) }
            generatedStillFile?.delete()
            generatedStillFile = clip.file.uri.path?.let(::File)
            val filmProject = FilmProject(listOf(clip))
            return clip.file to LoadedEditorProject(clip.file, film = filmProject)
        }
        generatedStillFile?.delete()
        generatedStillFile = null
        return selected to null
    }
    LaunchedEffect(file) {
        if (file == null) {
            projectEntries = projectStore.entries()
            adjustmentClipboard = runCatching { projectStore.loadPhotoAdjustmentClipboard() }.getOrNull()
        }
    }
    BackHandler {
        if (!busy && !cameraOpen) {
            if (batchPasteMode) {
                batchPasteMode = false
                selectedBatchProjects = emptySet()
                batchPasteConfirm = false
            } else if (file != null && launchMode != FastEditLaunchMode.All && sharedPhotoUri == null) {
                file = null
                loadedProject = null
            } else onBack()
        }
    }
    fun applyPhotoBatchPaste() {
        val clipboard = adjustmentClipboard ?: return
        val projectIds = selectedBatchProjects.toList()
        val groups = batchPasteGroups
        if (busy || projectIds.isEmpty() || groups.isEmpty()) return
        batchPasteConfirm = false
        scope.launch {
            busy = true
            message = null
            try {
                val report = projectStore.pastePhotoAdjustments(projectIds, clipboard, groups)
                projectEntries = projectStore.entries()
                selectedBatchProjects = report.failedIds.toSet()
                val completedCount = report.appliedIds.size + report.unchangedIds.size
                message = when {
                    report.failedIds.isEmpty() && report.unchangedIds.isEmpty() -> "${completedCount}件の写真へ貼り付けました"
                    report.failedIds.isEmpty() -> "${completedCount}件の写真へ貼り付けました（変更なし ${report.unchangedIds.size}件）"
                    completedCount == 0 -> "写真へ貼り付けできませんでした"
                    else -> "${completedCount}件に貼り付けました。${report.failedIds.size}件は失敗しました"
                }
                if (report.failedIds.isEmpty()) batchPasteMode = false
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = "写真へ貼り付けできませんでした"
            } finally {
                busy = false
            }
        }
    }
    fun manageProject(successMessage: String, action: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            message = null
            try {
                action()
                projectEntries = projectStore.entries()
                message = successMessage
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "プロジェクトを更新できませんでした" }
            finally { busy = false }
        }
    }
    val acceptPickedFile: (Uri?) -> Unit = { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true
            try {
                val selected = withContext(Dispatchers.IO) { files.inspect(uri) }
                if ((launchMode == FastEditLaunchMode.Photoshop || launchMode == FastEditLaunchMode.Lightroom) &&
                    selected.type != ReferencedMediaType.Image
                ) {
                    message = "画像ファイルを選択してください"
                    return@launch
                }
                val (preparedFile, preparedProject) = preparePickedForEditor(selected)
                loadedProject = preparedProject; file = preparedFile; importRevision++; settings = FastEditSettings(); result = null
                rendered?.delete(); rendered = null; message = null
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "素材を読み込めませんでした。別のファイルを選択してください" }
            finally { busy = false }
        }
    }
    val picker = rememberLauncherForActivityResult(EssentialMediaPickerContract(), acceptPickedFile)
    val acceptPickedPhoto: (Uri?) -> Unit = { uri ->
        if (uri != null && !busy) scope.launch {
            busy = true
            try {
                retainPickedPhotoReadAccess(context, uri)
                val selected = requireNotNull(resolvePickedPhotoForNewDocument(uri) { files.inspect(it) })
                val (preparedFile, preparedProject) = preparePickedForEditor(selected)
                loadedProject = preparedProject
                file = preparedFile
                importRevision++
                settings = FastEditSettings()
                result = null
                rendered?.delete()
                rendered = null
                message = null
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "写真を読み込めませんでした。別の画像を選択してください" }
            finally { busy = false }
        }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), acceptPickedPhoto)
    val mediaLibraryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            retainPickedPhotoReadAccess(context, uri)
            acceptPickedFile(uri)
        }
    }
    var launchedPhotoLibrary by remember { mutableStateOf(false) }
    LaunchedEffect(openPhotoLibraryOnLaunch, sharedPhotoUri) {
        if (openPhotoLibraryOnLaunch && !launchedPhotoLibrary && sharedPhotoUri.isNullOrBlank() && file == null && !busy) {
            launchedPhotoLibrary = true
            val mediaType = when (launchMode) {
                FastEditLaunchMode.Premiere -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
                FastEditLaunchMode.Photoshop, FastEditLaunchMode.Lightroom -> ActivityResultContracts.PickVisualMedia.ImageOnly
                FastEditLaunchMode.All -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
            }
            val request = PickVisualMediaRequest(mediaType)
            if (pickerOverrides != null) pickerOverrides.photos(request) { uri -> if (uri != null) acceptPickedFile(uri) }
            else runCatching { mediaLibraryPicker.launch(request) }
        }
    }
    LaunchedEffect(sharedPhotoUri, sharedPhotoRevision) {
        val incomingPhotoUri = sharedPhotoUri?.takeIf { it.isNotBlank() }?.let(Uri::parse)
        if (sharedPhotoRevision > 0 && incomingPhotoUri != null) {
            // 共有画像の取込中にURIが消費されても、自動ピッカーを開かない。
            launchedPhotoLibrary = true
            pendingSharedPhoto = incomingPhotoUri
            onSharedPhotoConsumed()
        }
    }
    LaunchedEffect(pendingSharedPhoto, busy) {
        if (!busy) pendingSharedPhoto?.let { incomingPhotoUri ->
            pendingSharedPhoto = null
            acceptPickedPhoto(incomingPhotoUri)
        }
    }
    fun process(save: Boolean) {
        val selected = file ?: return
        val snapshot = settings
        if (busy) return
        scope.launch {
            busy = true; message = null
            try {
                val output = engine.render(selected, snapshot)
                try {
                    val mime = when (selected.type) { ReferencedMediaType.Image -> "image/png"; ReferencedMediaType.Video -> "video/mp4"; else -> "audio/mp4" }
                    if (save) {
                        val name = withContext(Dispatchers.IO) { files.publishFile(output, mime) }
                        message = "$name を${if (Build.VERSION.SDK_INT >= 29) "Download/Essential" else "アプリ専用Download/Essential"}へ保存しました"
                    } else {
                        result = null; rendered?.delete(); rendered = output
                        result = selected.copy(uri = android.net.Uri.fromFile(output), name = "編集結果", mimeType = mime,
                            durationMillis = (selected.durationMillis * (snapshot.end - snapshot.start)).toLong())
                        message = "編集結果を作成しました。下のプレビューで確認できます"
                    }
                } finally { if (rendered != output) output.delete() }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "編集できませんでした。形式・空き容量・選択範囲を確認してください" }
            finally { busy = false }
        }
    }
    fun importFile() {
        val types = when (launchMode) {
            FastEditLaunchMode.Premiere -> arrayOf("video/*", "image/*")
            FastEditLaunchMode.Photoshop, FastEditLaunchMode.Lightroom -> arrayOf("image/*")
            FastEditLaunchMode.All -> arrayOf("video/*", "audio/*", "image/*")
        }
        if (pickerOverrides != null) pickerOverrides.files(types, acceptPickedFile)
        else picker.launch(types)
    }
    fun createPhotoFromPhotos() {
        if (busy) return
        val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        if (pickerOverrides != null) pickerOverrides.photos(request, acceptPickedPhoto)
        else photoPicker.launch(request)
    }
    fun acceptCameraPhoto(photo: ReferencedFile, photoFile: File) {
        cameraPhotoFile?.delete()
        cameraPhotoFile = photoFile
        cameraOpen = false
        if (launchMode == FastEditLaunchMode.Premiere && photo.type == ReferencedMediaType.Image) {
            scope.launch {
                busy = true
                try {
                    val (preparedFile, preparedProject) = preparePickedForEditor(photo)
                    loadedProject = preparedProject
                    file = preparedFile
                    importRevision++
                    settings = FastEditSettings()
                    result = null
                    rendered?.delete()
                    rendered = null
                    message = null
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    message = "写真を読み込めませんでした。別の画像を選択してください"
                } finally {
                    busy = false
                }
            }
            return
        }
        generatedStillFile?.delete()
        generatedStillFile = null
        loadedProject = null
        file = photo
        importRevision++
        settings = FastEditSettings()
        result = null
        rendered?.delete()
        rendered = null
        message = null
    }
    suspend fun restoreProject(id: String) {
        val restored = projectStore.load(id)
        generatedStillFile?.delete()
        generatedStillFile = null
        loadedProject = restored
        file = restored.file
        importRevision++
        message = null
    }
    fun createBlankFilm() {
        if (busy) return
        val blankClip = createFilmBlankClip(
            durationMs = 3000L,
            colorHex = "#000000",
            ratio = FilmCanvasRatio.Landscape,
        )
        generatedStillFile?.delete()
        generatedStillFile = null
        loadedProject = LoadedEditorProject(blankClip.file, film = FilmProject(listOf(blankClip)))
        file = blankClip.file
        importRevision++
        settings = FastEditSettings()
        result = null
        rendered?.delete()
        rendered = null
        message = null
    }
    fun createNewCanvas(width: Int, height: Int, background: PhotoCanvasBackground) {
        if (busy) return
        scope.launch {
            busy = true
            message = null
            try {
                val pngFile = withContext(Dispatchers.IO) {
                    val canvasDir = File(context.filesDir, "photo-canvases")
                    createPhotoCanvasPngFile(canvasDir, width, height, background)
                }
                generatedStillFile?.delete()
                generatedStillFile = null
                val canvasRef = ReferencedFile(
                    uri = Uri.fromFile(pngFile),
                    name = pngFile.name,
                    mimeType = "image/png",
                    type = ReferencedMediaType.Image,
                    sizeBytes = pngFile.length(),
                    widthPixels = clampPhotoCanvasSize(width),
                    heightPixels = clampPhotoCanvasSize(height),
                )
                loadedProject = null
                file = canvasRef
                importRevision++
                settings = FastEditSettings()
                result = null
                rendered?.delete()
                rendered = null
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = "新規キャンバスを作成できませんでした"
            } finally {
                busy = false
            }
        }
    }
    fun openScannedPhoto(scanned: File, preferences: PhotoPreferences) {
        if (busy || !scanned.isFile) return
        scope.launch {
            busy = true
            message = null
            try {
                val (scannedRef, initialDoc) = withContext(Dispatchers.IO) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(scanned.absolutePath, bounds)
                    val ext = scanned.extension.lowercase(Locale.ROOT)
                    val mime = when (ext) {
                        "dng" -> "image/x-adobe-dng"
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        "heic" -> "image/heic"
                        "heif" -> "image/heif"
                        "tif", "tiff" -> "image/tiff"
                        else -> "image/jpeg"
                    }
                    val ref = ReferencedFile(
                        uri = Uri.fromFile(scanned),
                        name = scanned.name,
                        mimeType = mime,
                        type = ReferencedMediaType.Image,
                        sizeBytes = scanned.length(),
                        widthPixels = bounds.outWidth.coerceAtLeast(0),
                        heightPixels = bounds.outHeight.coerceAtLeast(0),
                    )
                    val presets = runCatching { PhotoPresetStore(context.applicationContext).load() }.getOrDefault(emptyList())
                    val doc = applyRawImportDefaults(PhotoDocument(), scanned.name, preferences, presets)
                    ref to doc
                }
                generatedStillFile?.delete()
                generatedStillFile = null
                loadedProject = LoadedEditorProject(scannedRef, photo = initialDoc)
                file = scannedRef
                importRevision++
                settings = FastEditSettings()
                result = null
                rendered?.delete()
                rendered = null
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = "スキャンした写真を読み込めませんでした"
            } finally {
                busy = false
            }
        }
    }
    if (cameraOpen) {
        PhotoCaptureScreen(onBack = { cameraOpen = false }, onCaptured = ::acceptCameraPhoto)
        return
    }
    val editorTitle = when (file?.type) {
        ReferencedMediaType.Image -> when (launchMode) {
            FastEditLaunchMode.Premiere -> "Videodesk"
            FastEditLaunchMode.Lightroom -> "Lightdesk"
            else -> "Photodesk"
        }
        null -> when (launchMode) {
            FastEditLaunchMode.Premiere -> "Videodesk"
            FastEditLaunchMode.Photoshop -> "Photodesk"
            FastEditLaunchMode.Lightroom -> "Lightdesk"
            FastEditLaunchMode.All -> "Essential Desk"
        }
        else -> "Videodesk"
    }
    val photoWorkspaceMode = when (launchMode) {
        FastEditLaunchMode.Photoshop -> PhotoWorkspaceMode.Photoshop
        FastEditLaunchMode.Lightroom -> PhotoWorkspaceMode.Lightroom
        else -> PhotoWorkspaceMode.All
    }
    val returnToDeskOrExit: () -> Unit = {
        if (launchMode != FastEditLaunchMode.All && sharedPhotoUri == null) {
            file = null
            loadedProject = null
        } else {
            onBack()
        }
    }
    val photo = file?.takeIf { it.type == ReferencedMediaType.Image }
    if (photo != null) {
        key(photo.uri, importRevision) {
            PhotoEditWorkspace(
                photo, returnToDeskOrExit, ::importFile,
                initialDocument = loadedProject?.photo ?: PhotoDocument(),
                initialMask = loadedProject?.mask,
                onOpenProject = ::restoreProject,
                workspaceMode = photoWorkspaceMode,
            )
        }
        return
    }
    val video = file?.takeIf { it.type == ReferencedMediaType.Video }
    if (video != null) {
        key(video.uri, importRevision) {
            FilmProjectWorkspace(
                video,
                onBack = returnToDeskOrExit,
                initialProject = loadedProject?.film,
                initialProjectId = loadedProject?.projectId,
                onProjectSaved = { savedId, savedFilm ->
                    loadedProject = LoadedEditorProject(savedFilm.selected.file, film = savedFilm, projectId = savedId)
                },
            )
        }
        return
    }
    DeskHomeScreen(
        launchMode = launchMode,
        editorTitle = editorTitle,
        busy = busy,
        hasFile = file != null,
        projectEntries = projectEntries,
        adjustmentClipboard = adjustmentClipboard,
        batchPasteMode = batchPasteMode,
        selectedBatchProjects = selectedBatchProjects,
        batchPasteGroups = batchPasteGroups,
        message = message,
        onBack = {
            if (!busy) {
                if (batchPasteMode) {
                    batchPasteMode = false
                    selectedBatchProjects = emptySet()
                    batchPasteConfirm = false
                } else onBack()
            }
        },
        onImportFile = ::importFile,
        onCreatePhotoFromPhotos = ::createPhotoFromPhotos,
        onOpenCamera = { cameraOpen = true },
        onCreateBlankFilm = ::createBlankFilm,
        onCreateNewCanvas = ::createNewCanvas,
        onOpenScannedPhoto = ::openScannedPhoto,
        onOpenProject = { entry ->
            if (!busy) scope.launch {
                busy = true
                try {
                    restoreProject(entry.id)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    message = "プロジェクトを開けませんでした"
                } finally {
                    busy = false
                }
            }
        },
        onRenameProject = { entry ->
            projectName = entry.name
            renameTarget = entry
        },
        onDuplicateProject = { entry ->
            manageProject("プロジェクトを複製しました") { projectStore.duplicate(entry.id) }
        },
        onDeleteProject = { entry ->
            manageProject("プロジェクトを削除しました") { deleteEditorProjectEntry(context.applicationContext, entry.id) }
        },
        onStartBatchPaste = {
            batchPasteMode = true
            selectedBatchProjects = emptySet()
            batchPasteGroups = adjustmentClipboard?.groups.orEmpty()
        },
        onCancelBatchPaste = {
            batchPasteMode = false
            selectedBatchProjects = emptySet()
            batchPasteConfirm = false
        },
        onToggleBatchProject = { entryId, checked ->
            selectedBatchProjects = if (checked) selectedBatchProjects + entryId else selectedBatchProjects - entryId
        },
        onBatchGroupsChange = { batchPasteGroups = it },
        onConfirmBatchPaste = { batchPasteConfirm = true },
        extraContent = {
            file?.let { selected ->
                item(key = "fastedit-selected-preview") {
                    key(selected.uri) { FastEditPreview(selected) }
                }
                item(key = "fastedit-selected-tools") {
                    WidgetGlass(1) {
                        Text("編集ツール", style = MaterialTheme.typography.titleLarge)
                        if (selected.type != ReferencedMediaType.Image) {
                            Text("範囲  ${String.format(Locale.JAPAN, "%.2f – %.2f 秒", settings.start * selected.durationMillis / 1000, settings.end * selected.durationMillis / 1000)}")
                            RangeSlider(value = settings.start..settings.end, onValueChange = {
                                if (it.endInclusive - it.start >= 0.01f) settings = settings.copy(start = it.start, end = it.endInclusive)
                            }, enabled = !busy && selected.durationMillis > 0)
                        }
                        if (selected.type != ReferencedMediaType.Audio) {
                            Text("明るさ  ${String.format(Locale.JAPAN, "%+.0f%%", settings.brightness * 100)}")
                            Slider(settings.brightness, { settings = settings.copy(brightness = it) }, enabled = !busy, valueRange = -0.5f..0.5f)
                            Text("彩度  ${String.format(Locale.JAPAN, "%.0f%%", settings.saturation * 100)}")
                            Slider(settings.saturation, { settings = settings.copy(saturation = it) }, enabled = !busy, valueRange = 0f..2f)
                            WidgetButton("右に90°回転（${settings.rotation * 90}°）", !busy) { settings = settings.copy(rotation = (settings.rotation + 1) % 4) }
                        }
                        if (selected.type != ReferencedMediaType.Image) {
                            Text("音量  ${String.format(Locale.JAPAN, "%.0f%%", settings.volume * 100)}（0%で消音）")
                            Slider(settings.volume, { settings = settings.copy(volume = it) }, enabled = !busy, valueRange = 0f..2f)
                        }
                        WidgetButton("調整をリセット", !busy) { settings = FastEditSettings() }
                        WidgetButton("編集結果を確認", !busy) { process(false) }
                        WidgetButton("別ファイルへ書き出す", !busy) { process(true) }
                    }
                }
            }
            result?.let { preview ->
                item(key = "fastedit-result-preview") {
                    key(preview.uri) { FastEditPreview(preview) }
                }
            }
        },
    )
    if (batchPasteConfirm) AlertDialog(
        onDismissRequest = { if (!busy) batchPasteConfirm = false },
        title = { Text("選択した写真へ貼り付け") },
        text = { Text("${selectedBatchProjects.size}件の写真に、選択した調整を適用します") },
        confirmButton = {
            TextButton(
                onClick = ::applyPhotoBatchPaste,
                enabled = !busy && selectedBatchProjects.isNotEmpty() && batchPasteGroups.isNotEmpty(),
                modifier = Modifier.testTag("photo-batch-paste-confirm")
            ) { Text("貼り付け") }
        },
        dismissButton = { TextButton(onClick = { batchPasteConfirm = false }, enabled = !busy) { Text("キャンセル") } }
    )
    renameTarget?.let { target ->
        val validName = projectName.trim().isNotEmpty() && projectName.trim().length <= 80 && projectName.none(Character::isISOControl)
        AlertDialog(
            onDismissRequest = { if (!busy) renameTarget = null },
            title = { Text("プロジェクト名を変更") },
            text = {
                OutlinedTextField(
                    value = projectName,
                    onValueChange = { projectName = it.take(80) },
                    label = { Text("プロジェクト名") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.semantics { contentDescription = "プロジェクト名入力" }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = projectName
                    manageProject("プロジェクト名を変更しました") {
                        projectStore.rename(target.id, name)
                        renameTarget = null
                    }
                }, enabled = !busy && validName) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }, enabled = !busy) { Text("キャンセル") } }
        )
    }
}

@Composable
internal fun FastEditPreview(file: ReferencedFile) {
    MediaFilePreview(file)
    if (file.type == ReferencedMediaType.Video) {
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        var player by remember(file.uri) { mutableStateOf<android.widget.VideoView?>(null) }
        var error by remember(file.uri) { mutableStateOf(false) }
        androidx.compose.ui.viewinterop.AndroidView(
            modifier = Modifier.fillMaxWidth().height(220.dp).testTag("film-final-preview-video"),
            factory = { context -> android.widget.VideoView(context).apply {
                player = this
                setMediaController(android.widget.MediaController(context).also { it.setAnchorView(this) })
                setOnErrorListener { _, _, _ -> error = true; true }
                setVideoURI(file.uri)
            } },
        )
        if (error) Text("この形式は端末で再生できません。書き出し後のMP4で確認してください")
        DisposableEffect(file.uri, lifecycle) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) player?.pause()
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer); player?.stopPlayback() }
        }
    }
}
