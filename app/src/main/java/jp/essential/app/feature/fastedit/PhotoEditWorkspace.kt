package jp.essential.app.feature.fastedit

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import jp.essential.app.ui.EssentialMediaPickerContract
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import jp.essential.app.ui.readableGlassCard
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import jp.essential.app.feature.files.*
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID
import kotlin.math.*

internal enum class PhotoWorkspaceMode { All, Photoshop, Lightroom }
private enum class PhotoMode { View, Paint, Eyedropper, Erase, Select, Crop, CloneSource, Clone, SpotHeal, Lighten, Darken, ColorMix, Liquify }
private enum class PhotoSheet { Adjust, Effects, Details, LensBlur, Optics, Profile, Hdr, Preferences, Text, Layer, Preset, Search, Diagnostics, Export, CopySettings, PasteSettings, GradientMask }
private enum class PhotoMaskAction { Subject, Background, BackgroundBlur, Remove }
private enum class LightdeskPrimaryTab(val label: String) { Actions("アクション"), Presets("プリセット"), Crop("切り抜き"), Edit("編集"), Mask("マスク"), Retouch("修復") }
private enum class LightdeskEditSubTab(val label: String) { Light("ライト"), Color("カラー"), Blur("ぼかし"), Effects("効果"), Details("ディテール"), Lens("レンズ"), Profile("プロファイル"), Hdr("HDR") }
private val LightdeskBlue = Color(0xFF2979FF)
private data class PhotoColorRequest(val color:Int,val apply:(Int)->Unit)
private data class PhotoWhiteBalancePickerRequest(val image:Bitmap,val apply:(PhotoWhiteBalance)->Unit)
private val PhotoPreviewSpring = spring<Float>(dampingRatio = 1f, stiffness = 380f)

/** 大規模ワークスペースを小関数へ分割しても単一ソース状態を共有するための状態・操作ブリッジ。 */
private class PhotoWorkspaceUiBridge(
    val file: ReferencedFile,
    var showPhotoshopTools: Boolean,
    var showLightroomTools: Boolean,
    var isLightdeskOnly: Boolean,
    val context: android.content.Context,
    val scope: CoroutineScope,
    val engine: PhotoEditEngine,
    val projectStore: EditorProjectStore,
    val preferencesStore: PhotoPreferencesStore,
    val profileStore: PhotoProfileStore,
    val watermarkPresetStore: PhotoWatermarkPresetStore,
    val fontLibrary: FilmFontLibraryStore,
    val initialDocument: PhotoDocument,
) {
    var whiteBalanceProvider: PhotoWhiteBalanceProvider = ::automaticPhotoWhiteBalance
    var maskProvider: (suspend (Bitmap) -> Bitmap)? = null
    var onBack: () -> Unit = {}
    var onImport: () -> Unit = {}
    var onDocumentChanged: (PhotoDocument) -> Unit = {}
    var onPreviewDocumentChanged: (PhotoDocument?) -> Unit = {}
    var onOpenProject: (suspend (String) -> Unit)? = null
    var launchLayerPicker: () -> Unit = {}

    val sessionBaseline: PhotoDocument = initialDocument.copy(versions = emptyList())
    val lightdeskPrimaryState = mutableStateOf(LightdeskPrimaryTab.Edit)
    val lightdeskEditSubState = mutableStateOf<LightdeskEditSubTab?>(null)
    val lightdeskInlineAdjustState = mutableStateOf(initialDocument.all)
    val lightdeskInlineColorTabState = mutableIntStateOf(0)
    val lightdeskInlineGradingBandState = mutableIntStateOf(0)
    val lightdeskLightCurveModeState = mutableStateOf(false)
    val documentState = mutableStateOf(initialDocument)
    val adjustmentClipboardState = mutableStateOf<PhotoAdjustmentClipboard?>(null)
    val copyGroupsState = mutableStateOf(PhotoAdjustmentCopy.defaultGroups)
    val pasteGroupsState = mutableStateOf(emptySet<PhotoAdjustmentCopyGroup>())
    val opticsDraftState = mutableStateOf(initialDocument.optics)
    val lensBlurDraftState = mutableStateOf(initialDocument.lensBlur)
    val lensBlurDepthOverlayState = mutableStateOf(false)
    val placingLensBlurFocusState = mutableStateOf(false)
    val faceEditingState = mutableStateOf(false)
    val faceDraftState = mutableStateOf(initialDocument.faceLiquify)
    val profileDraftIdState = mutableStateOf(initialDocument.profileId)
    val profileDraftIntensityState = mutableFloatStateOf(initialDocument.profileIntensity)
    val hdrDraftState = mutableStateOf(initialDocument.hdr)
    val preferencesState = mutableStateOf(PhotoPreferences())
    val preferencesDraftState = mutableStateOf(PhotoPreferences())
    val profileState = mutableStateOf(PhotoProfileStore.State())
    val customFontsState = mutableStateOf<List<FilmFontEntry>>(emptyList())
    val watermarkPresetsState = mutableStateOf<List<PhotoWatermarkPreset>>(emptyList())
    val watermarkPresetNameState = mutableStateOf("")
    val photoWatermarkModeState = mutableStateOf(PhotoWatermarkMode.Text)
    val photoGraphicWatermarkState = mutableStateOf(PhotoGraphicWatermarkSettings())
    val showGeometryGridState = mutableStateOf(true)
    val snapGeometryToGuidesState = mutableStateOf(true)
    val selectionPreviewModeState = mutableStateOf(PhotoSelectionPreviewMode.MarchingAnts)
    val selectionPreviewOverlayState = mutableStateOf<Bitmap?>(null)
    val editingLinearMaskIdState = mutableStateOf<String?>(null)
    val editingRadialMaskIdState = mutableStateOf<String?>(null)
    val editingGradientKindState = mutableStateOf<PhotoGradientMaskKind?>(null)
    val liquifyModeState = mutableStateOf(PhotoLiquifyMode.Push)
    val liquifyRadiusRatioState = mutableFloatStateOf(0.12f)
    val liquifyStrengthState = mutableFloatStateOf(0.5f)
    val liquifyDraftState = mutableStateOf<PhotoDocument?>(null)
    val liquifyUndoStack = mutableStateListOf<PhotoDocument>()
    val brushHardnessState = mutableFloatStateOf(1f)
    val brushOpacityState = mutableFloatStateOf(1f)
    val brushRoundnessState = mutableFloatStateOf(1f)
    val brushAngleState = mutableFloatStateOf(0f)
    val brushSmartScaleState = mutableStateOf(true)
    val previewDocumentState = mutableStateOf<PhotoDocument?>(null)
    val undo = mutableStateListOf<PhotoDocument>()
    val redo = mutableStateListOf<PhotoDocument>()
    val sourceState = mutableStateOf<Bitmap?>(null)
    val renderedState = mutableStateOf<Bitmap?>(null)
    val selectionOutlineState = mutableStateOf<Bitmap?>(null)
    val renderedRequestState = mutableStateOf<Triple<Bitmap?, PhotoDocument, Bitmap?>?>(null)
    val maskState = mutableStateOf<Bitmap?>(null)
    val modeState = mutableStateOf(PhotoMode.View)
    val targetState = mutableStateOf(PhotoTarget.All)
    val sheetState = mutableStateOf<PhotoSheet?>(null)
    val photoInfoPanelState = mutableStateOf(false)
    val photoVersionsPanelState = mutableStateOf(false)
    val maskBrushKeyState = mutableStateOf<String?>(null)
    val polygonMaskKeyState = mutableStateOf<String?>(null)
    val maskFrameKeyState = mutableStateOf<String?>(null)
    val maskSetKeyState = mutableStateOf<String?>(null)
    val selectionPanelState = mutableStateOf(false)
    val transformLayerIdState = mutableStateOf<String?>(null)
    val transformTextIdState = mutableStateOf<String?>(null)
    val transformStrokeIdState = mutableStateOf<String?>(null)
    val transformGroupIdState = mutableStateOf<String?>(null)
    val layerSessionState = mutableStateOf<PhotoDocument?>(null)
    val geometryDraftState = mutableStateOf<PhotoDocument?>(null)
    val cropFrameEditingState = mutableStateOf(false)
    val guidingPhotoState = mutableStateOf(false)
    val liveGuideState = mutableStateOf<PhotoGuidedLine?>(null)
    val guideMessageState = mutableStateOf<String?>(null)
    val colorRequestState = mutableStateOf<PhotoColorRequest?>(null)
    val whiteBalancePickerState = mutableStateOf<PhotoWhiteBalancePickerRequest?>(null)
    val menuState = mutableStateOf(false)
    val expandedState = mutableStateOf(false)
    val comparingState = mutableStateOf(false)
    val holdingBeforeAfterState = mutableStateOf(false)
    val photoExportOptionsState = mutableStateOf(PhotoExportOptions())
    val photoWatermarkEnabledState = mutableStateOf(false)
    val photoWatermarkTextState = mutableStateOf("")
    val photoWatermarkPlacementState = mutableStateOf(PhotoWatermarkPlacement.BottomRight)
    val photoWatermarkOpacityState = mutableFloatStateOf(85f)
    val photoWatermarkColorState = mutableIntStateOf(0xFFFFFFFF.toInt())
    val photoWatermarkSizeState = mutableFloatStateOf(6f)
    val photoWatermarkBoldState = mutableStateOf(false)
    val photoWatermarkItalicState = mutableStateOf(false)
    val photoWatermarkRotationState = mutableFloatStateOf(0f)
    val photoWatermarkShadowState = mutableStateOf(true)
    val photoWatermarkOffsetXState = mutableFloatStateOf(0f)
    val photoWatermarkOffsetYState = mutableFloatStateOf(0f)
    val photoWatermarkFontFamilyState = mutableStateOf("sans-serif")
    val busyState = mutableStateOf(false)
    val jobState = mutableStateOf<Job?>(null)
    val messageState = mutableStateOf<String?>(null)
    val savedDocumentState = mutableStateOf(initialDocument)
    val savedMaskState = mutableStateOf<Bitmap?>(null)
    val pendingMaskState = mutableStateOf<PhotoMaskAction?>(null)
    val liveState = mutableStateOf<List<PhotoPoint>>(emptyList())
    val mixerTargetStartState = mutableStateOf<PhotoAdjustments?>(null)
    val mixerTargetDraftState = mutableStateOf<PhotoAdjustments?>(null)
    val mixerTargetParameterState = mutableStateOf(PhotoMixerParameter.Hue)
    val mixerTargetMessageState = mutableStateOf<String?>(null)
    val brushColorState = mutableIntStateOf(android.graphics.Color.WHITE)
    val brushSizeState = mutableFloatStateOf(.025f)
    val cloneSourceState = mutableStateOf<PhotoPoint?>(null)
    val cloneOffsetState = mutableStateOf<PhotoPoint?>(null)
    val cloneCursorState = mutableStateOf<PhotoPoint?>(null)
    val cloneAlignedState = mutableStateOf(true)
    val cloneOpacityState = mutableFloatStateOf(1f)
    val cloneHardnessState = mutableFloatStateOf(1f)
    val healingState = mutableStateOf(false)
    val spotDraftState = mutableStateOf<PhotoDocument?>(null)
    val retouchRangeState = mutableStateOf(PhotoRetouchRange.Midtones)
    val retouchExposureState = mutableFloatStateOf(.5f)
    val retouchHardnessState = mutableFloatStateOf(1f)
    val retouchRoundnessState = mutableFloatStateOf(1f)
    val retouchAngleState = mutableFloatStateOf(0f)
    val retouchProtectTonesState = mutableStateOf(false)
    val zoomState = mutableFloatStateOf(1f)
    val panState = mutableStateOf(Offset.Zero)
    val histogramStatsState = mutableStateOf<PhotoHistogramStats?>(null)
    val lightdeskActiveHudState = mutableStateOf<Pair<String, String>?>(null)

    var displayed: Bitmap? = null
    var renderRequest: Triple<Bitmap?, PhotoDocument, Bitmap?>? = null
    var replaySteps: List<PhotoDocument> = emptyList()
    var replayCount: Int = 0
    val keyboardFocus = FocusRequester()
    var workspaceHasKeyboardFocus: Boolean = false
    var restoreKeyboardFocusAfterOverlay: Boolean = false

    val showingOriginal: Boolean
        get() = photoBeforeAfterShowsOriginal(comparingState.value, holdingBeforeAfterState.value)

    val photoOverlayActive: Boolean
        get() = menuState.value || sheetState.value != null || geometryDraftState.value != null || selectionPanelState.value ||
            photoInfoPanelState.value || photoVersionsPanelState.value || expandedState.value || previewDocumentState.value != null ||
            maskBrushKeyState.value != null || polygonMaskKeyState.value != null || maskFrameKeyState.value != null ||
            maskSetKeyState.value != null || transformLayerIdState.value != null || transformTextIdState.value != null ||
            transformStrokeIdState.value != null || transformGroupIdState.value != null || layerSessionState.value != null ||
            cropFrameEditingState.value || guidingPhotoState.value || liveGuideState.value != null ||
            whiteBalancePickerState.value != null || colorRequestState.value != null ||
            placingLensBlurFocusState.value || editingGradientKindState.value != null

    val keyboardOverlayActive: Boolean
        get() = photoOverlayActive || spotDraftState.value != null || liquifyDraftState.value != null

    val compactPreview: Boolean
        get() {
            val activeSheet = sheetState.value
            val sheetCompacts = when (activeSheet) {
                PhotoSheet.Adjust, PhotoSheet.Effects, PhotoSheet.Details, PhotoSheet.LensBlur, PhotoSheet.Optics,
                PhotoSheet.Profile, PhotoSheet.Hdr, PhotoSheet.Preferences, PhotoSheet.Layer, PhotoSheet.Preset,
                PhotoSheet.Search, PhotoSheet.Diagnostics, PhotoSheet.CopySettings,
                PhotoSheet.PasteSettings, PhotoSheet.GradientMask -> true
                else -> false
            }
            return sheetCompacts || faceEditingState.value ||
                (geometryDraftState.value != null && !guidingPhotoState.value) || selectionPanelState.value
        }

    val hasUnsavedProjectChanges: () -> Boolean = {
        val doc = documentState.value
        val current = doc.copy(versions = doc.versions.filter { it.kind == PhotoEditVersionKind.Named })
        val savedDoc = savedDocumentState.value
        val saved = savedDoc.copy(versions = savedDoc.versions.filter { it.kind == PhotoEditVersionKind.Named })
        current != saved || maskState.value !== savedMaskState.value
    }

    val applyPeopleQuickRetouchAction: () -> Unit = { applyPeopleQuickRetouchInternal() }
    val shareEditReplay: () -> Unit = { shareEditReplayInternal() }

    fun commit(next: PhotoDocument, preserveRegions: Boolean = true) {
        val doc = documentState.value
        if (next == doc) return
        if (spotDraftState.value != null && next != spotDraftState.value) {
            spotDraftState.value = null; previewDocumentState.value = null
            modeState.value = PhotoMode.View; liveState.value = emptyList()
        }
        if (liquifyDraftState.value != null && next != liquifyDraftState.value) {
            liquifyDraftState.value = null; liquifyUndoStack.clear()
            previewDocumentState.value = null; modeState.value = PhotoMode.View; liveState.value = emptyList()
        }
        undo.add(doc)
        if (undo.size > 40) undo.removeAt(0)
        redo.clear()
        previewDocumentState.value = null
        documentState.value = if (preserveRegions) next.preservePhotoEditRegionsFrom(doc) else next
        comparingState.value = false
        holdingBeforeAfterState.value = false
        messageState.value = null
    }

    fun selectMode(next: PhotoMode) {
        val currentMode = modeState.value
        if (currentMode == PhotoMode.SpotHeal && next != PhotoMode.SpotHeal) {
            spotDraftState.value = null; previewDocumentState.value = null
        }
        if (currentMode == PhotoMode.Liquify && next != PhotoMode.Liquify) {
            liquifyDraftState.value = null; liquifyUndoStack.clear(); previewDocumentState.value = null
        }
        if (currentMode == PhotoMode.ColorMix && next != PhotoMode.ColorMix) {
            previewDocumentState.value = null
            mixerTargetStartState.value = null
            mixerTargetDraftState.value = null
            mixerTargetMessageState.value = null
        }
        comparingState.value = false
        holdingBeforeAfterState.value = false
        modeState.value = next
        if (next == PhotoMode.View) {
            zoomState.floatValue = 1f
            panState.value = Offset.Zero
        }
        liveState.value = emptyList()
    }

    fun brushScaleDivisor(): Float = if (brushSmartScaleState.value) zoomState.floatValue.coerceAtLeast(1f) else 1f

    fun cloneStroke(points: List<PhotoPoint>) {
        val anchor = cloneSourceState.value ?: return
        val original = sourceState.value ?: return
        if (points.isEmpty()) return
        val doc = documentState.value
        if (doc.strokes.size >= 10000) { messageState.value = "描画は10000本までです"; return }
        val first = points.first()
        val aligned = cloneAlignedState.value
        val offset = cloneOffsetState.value
        val sample = if (aligned && offset != null) PhotoPoint(first.x - offset.x, first.y - offset.y) else anchor
        val cropSize = min(original.width * (doc.crop.right - doc.crop.left), original.height * (doc.crop.bottom - doc.crop.top))
        val width = brushSizeState.floatValue * cropSize / min(original.width, original.height) /
            photoStraightenScale(doc, original.width.toFloat() / original.height) / brushScaleDivisor()
        commit(
            doc.appendSelectedStroke(
                PhotoStroke(
                    points, width, android.graphics.Color.WHITE,
                    opacity = cloneOpacityState.floatValue, cloneSource = sample,
                    cloneHardness = cloneHardnessState.floatValue, healing = healingState.value,
                ),
            ),
        )
        if (aligned) cloneOffsetState.value = PhotoPoint(first.x - sample.x, first.y - sample.y)
        cloneCursorState.value = points.last()
    }

    fun draftSpotHealing(points: List<PhotoPoint>) {
        val original = sourceState.value ?: return
        if (points.isEmpty()) return
        val doc = documentState.value
        if (doc.strokes.size >= 10000) { messageState.value = "描画は10000本までです"; return }
        val cropSize = min(original.width * (doc.crop.right - doc.crop.left), original.height * (doc.crop.bottom - doc.crop.top))
        val width = brushSizeState.floatValue * cropSize / min(original.width, original.height) /
            photoStraightenScale(doc, original.width.toFloat() / original.height) / brushScaleDivisor()
        val diameter = width * min(original.width, original.height)
        val length = points.zipWithNext().fold(0f) { total, (from, to) -> total + hypot((to.x - from.x) * original.width, (to.y - from.y) * original.height) }
        if (length > max(diameter * 5f, 24f)) { messageState.value = "短くドラッグしてください"; return }
        val spacing = max(diameter * .22f, 1f)
        val path = mutableListOf(points.first())
        var remaining = spacing
        points.zipWithNext().forEach { (from, to) ->
            val dx = (to.x - from.x) * original.width
            val dy = (to.y - from.y) * original.height
            val distance = hypot(dx, dy)
            if (distance <= .01f) return@forEach
            var traversed = 0f
            while (distance - traversed >= remaining && path.size < 63) {
                traversed += remaining
                val fraction = (traversed / distance).coerceIn(0f, 1f)
                path += PhotoPoint(from.x + (to.x - from.x) * fraction, from.y + (to.y - from.y) * fraction)
                remaining = spacing
            }
            remaining -= (distance - traversed)
            if (remaining <= .01f) remaining = spacing
        }
        val last = points.last()
        if (path.size < 64 && hypot((last.x - path.last().x) * original.width, (last.y - path.last().y) * original.height) > .5f) path += last
        var next = spotDraftState.value ?: doc
        if (next.strokes.size < 10000) {
            next = next.appendSelectedStroke(PhotoStroke(path, width, android.graphics.Color.WHITE, cloneHardness = cloneHardnessState.floatValue, spotHealing = true))
        }
        if (next != doc) { spotDraftState.value = next; previewDocumentState.value = next; messageState.value = null }
    }

    fun retouchStroke(points: List<PhotoPoint>) {
        val original = sourceState.value ?: return
        if (points.isEmpty()) return
        val doc = documentState.value
        if (doc.strokes.size >= 10000) { messageState.value = "描画は10000本までです"; return }
        val cropSize = min(original.width * (doc.crop.right - doc.crop.left), original.height * (doc.crop.bottom - doc.crop.top))
        val width = brushSizeState.floatValue * cropSize / min(original.width, original.height) /
            photoStraightenScale(doc, original.width.toFloat() / original.height) / brushScaleDivisor()
        val direction = if (modeState.value == PhotoMode.Lighten) PhotoRetouchDirection.Lighten else PhotoRetouchDirection.Darken
        val settings = PhotoRetouchSettings(
            direction, retouchRangeState.value, retouchExposureState.floatValue,
            retouchHardnessState.floatValue, retouchRoundnessState.floatValue,
            retouchAngleState.floatValue, retouchProtectTonesState.value,
        )
        commit(doc.appendSelectedStroke(PhotoStroke(points, width, android.graphics.Color.WHITE, opacity = brushOpacityState.floatValue, retouch = settings)))
    }

    private fun applyPeopleQuickRetouchInternal() {
        val original = sourceState.value ?: return
        if (busyState.value) return
        val doc = documentState.value
        jobState.value = scope.launch {
            busyState.value = true
            messageState.value = "人物を認識しています"
            try {
                val faces = runCatching { detectPhotoFaces(original) }.getOrDefault(emptyList())
                val next = applyPeopleQuickRetouch(doc, faces)
                commit(next)
                messageState.value = if (faces.isEmpty()) "人物向け補正を適用しました" else "人物(${faces.size}名)を補正しました"
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                messageState.value = "人物補正を適用できませんでした"
            } finally {
                busyState.value = false
            }
        }
    }

    fun autoStraighten() {
        val original = sourceState.value ?: return
        val snapshot = geometryDraftState.value ?: return
        if (busyState.value) return
        jobState.value = scope.launch {
            busyState.value = true
            messageState.value = "水平線を調べています"
            try {
                val correction = withContext(Dispatchers.Default) { photoAutoStraightenCorrection(original, snapshot) }
                if (geometryDraftState.value == snapshot) {
                    if (correction == null) messageState.value = "補正できる水平線が見つかりませんでした"
                    else {
                        val next = snapshot.copy(straighten = correction, guidedLines = emptyList(), guidedWarp = null, constrainCrop = false)
                        geometryDraftState.value = next
                        previewDocumentState.value = next
                        guideMessageState.value = null
                        messageState.value = null
                    }
                }
            } catch (error: CancellationException) {
                messageState.value = "自動角度補正をキャンセルしました"
                throw error
            } catch (_: Exception) {
                messageState.value = "自動角度補正を行えませんでした"
            } finally {
                busyState.value = false
            }
        }
    }

    fun replacePhotoGuides(nextLines: List<PhotoGuidedLine>, aspect: Float) {
        val current = geometryDraftState.value ?: return
        val resolution = resolvePhotoGuides(nextLines, aspect)
        if (resolution.status == PhotoGuidedStatus.Invalid) {
            guideMessageState.value = "無効なガイド"
            return
        }
        val constrained = resolution.warp?.let { constrainedPhotoWarp(it, photoGeometryOutputAspect(current, aspect)) }
        val next = current.copy(
            guidedLines = nextLines,
            guidedWarp = resolution.warp,
            constrainCrop = current.constrainCrop && constrained != null,
        )
        geometryDraftState.value = next
        previewDocumentState.value = next
        guideMessageState.value = if (resolution.status == PhotoGuidedStatus.NeedMore && nextLines.isNotEmpty()) "あと1本" else null
    }

    fun finishMask(action: PhotoMaskAction) {
        when (action) {
            PhotoMaskAction.Remove -> commit(documentState.value.capturePhotoCutout())
            PhotoMaskAction.Subject -> { targetState.value = PhotoTarget.Subject; sheetState.value = PhotoSheet.Adjust }
            PhotoMaskAction.Background -> { targetState.value = PhotoTarget.Background; sheetState.value = PhotoSheet.Adjust }
            PhotoMaskAction.BackgroundBlur -> { targetState.value = PhotoTarget.Background; sheetState.value = PhotoSheet.Effects }
        }
    }

    fun ensureMask(action: PhotoMaskAction) {
        if (busyState.value) return
        val original = sourceState.value ?: return
        val doc = documentState.value
        val hasBlurFallback = action == PhotoMaskAction.BackgroundBlur && doc.backgroundBlurFallbackMask != null
        val hasSavedRegionalSelection = (action == PhotoMaskAction.Subject || action == PhotoMaskAction.Background) &&
            doc.regionalCaptured && (doc.regionalMask != null || doc.regionalRectangle != null)
        if (hasSavedRegionalSelection || hasBlurFallback || doc.backgroundBlurSubjectMask != null ||
            doc.selectionMask != null || doc.selection != null || maskState.value != null) {
            finishMask(action); return
        }
        jobState.value = scope.launch {
            busyState.value = true
            messageState.value = "被写体を選択しています。初回は認識モジュールを準備します"
            try {
                maskState.value = maskProvider?.invoke(original) ?: engine.subjectMask(original)
                messageState.value = null
                finishMask(action)
            } catch (error: Exception) {
                if (error is CancellationException) {
                    messageState.value = "自動選択をキャンセルしました"; throw error
                }
                pendingMaskState.value = action
                selectMode(PhotoMode.Select)
                messageState.value = "自動選択を利用できません。画像上で範囲をドラッグしてください"
            } finally {
                busyState.value = false
            }
        }
    }

    fun export(
        share: Boolean,
        animate: Boolean,
        original: Boolean = false,
        overrideOptions: PhotoExportOptions? = null,
        applyWatermark: Boolean = true,
    ) {
        if (busyState.value || sourceState.value == null) return
        val wmEnabled = photoWatermarkEnabledState.value
        val wmMode = photoWatermarkModeState.value
        val wmText = photoWatermarkTextState.value
        val wmGraphic = photoGraphicWatermarkState.value
        val needsTextWatermark = !original && !animate && applyWatermark && wmEnabled && wmMode != PhotoWatermarkMode.Graphic
        val needsGraphicWatermark = !original && !animate && applyWatermark && wmEnabled && wmMode != PhotoWatermarkMode.Text
        if (needsTextWatermark && wmText.isBlank()) {
            messageState.value = "透かし文字を入力してください"; return
        }
        if (needsGraphicWatermark && !wmGraphic.hasSource) {
            messageState.value = "透かし画像を選択してください"; return
        }
        val snapshot = documentState.value
        val snapshotMask = maskState.value
        val baseOptions = overrideOptions ?: photoExportOptionsState.value
        val snapshotExportOptions = baseOptions.copy(
            watermark = if (needsTextWatermark) {
                PhotoExportWatermark(
                    wmText.trim(),
                    photoWatermarkPlacementState.value,
                    photoWatermarkOpacityState.floatValue.roundToInt(),
                    photoWatermarkColorState.intValue,
                    photoWatermarkSizeState.floatValue.roundToInt(),
                    photoWatermarkBoldState.value,
                    photoWatermarkItalicState.value,
                    photoWatermarkRotationState.floatValue,
                    photoWatermarkShadowState.value,
                    photoWatermarkOffsetXState.floatValue.roundToInt(),
                    photoWatermarkOffsetYState.floatValue.roundToInt(),
                    photoWatermarkFontFamilyState.value,
                )
            } else null,
            graphicWatermark = if (needsGraphicWatermark) wmGraphic else null,
        )
        sheetState.value = null
        jobState.value = scope.launch {
            busyState.value = true
            messageState.value = if (animate) "アニメーションを作成しています" else "画像を書き出しています"
            var sharedOutput = false
            try {
                val output = if (original) engine.exportOriginal(file)
                else engine.export(file, snapshot, snapshotMask, animate, snapshotExportOptions)
                try {
                    val shareTarget = if (original) PhotoShareTarget(file.mimeType, "PhotoOriginal")
                    else photoShareTarget(snapshotExportOptions.format, animate)
                    val mime = shareTarget.mimeType
                    if (share) {
                        val directory = File(context.cacheDir, "photo-edit-share").apply { mkdirs() }
                        withContext(Dispatchers.IO) {
                            directory.listFiles().orEmpty().filter { it.isFile && it.lastModified() < System.currentTimeMillis() - 86_400_000L }.forEach { it.delete() }
                        }
                        val sharedName = if (!original && !snapshotExportOptions.customFileName.isNullOrBlank()) {
                            output.name
                        } else {
                            "${shareTarget.fileNamePrefix}-${UUID.randomUUID()}.${output.extension}"
                        }
                        val shared = File(directory, sharedName)
                        if (output.canonicalFile == shared.canonicalFile) {
                            sharedOutput = true
                        } else {
                            withContext(Dispatchers.IO) { output.copyTo(shared, overwrite = true) }
                        }
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", shared)
                        context.startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND).apply {
                                    val appLabel = if (isLightdeskOnly) "Lightdesk" else "Photodesk"
                                    type = mime; putExtra(Intent.EXTRA_STREAM, uri)
                                    clipData = android.content.ClipData.newUri(context.contentResolver, appLabel, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                },
                                "編集結果を共有",
                            ),
                        )
                        messageState.value = null
                    } else {
                        val name = withContext(Dispatchers.IO) { MediaFileEngine(context).publishFile(output, mime) }
                        messageState.value = "$name を保存しました"
                    }
                } finally { if (!sharedOutput) output.delete() }
            } catch (error: Exception) {
                if (error is CancellationException) { messageState.value = "処理をキャンセルしました"; throw error }
                messageState.value = error.message ?: "書き出せませんでした。空き容量と画像形式を確認してください"
            } finally { busyState.value = false }
        }
    }

    private fun shareEditReplayInternal() {
        if (busyState.value || sourceState.value == null || replaySteps.size < 2) return
        val snapshotSteps = replaySteps
        val snapshotMask = maskState.value
        sheetState.value = null
        jobState.value = scope.launch {
            busyState.value = true
            messageState.value = "編集リプレイを作成しています"
            try {
                val output = engine.exportReplay(file, snapshotSteps, snapshotMask)
                try {
                    val directory = File(context.cacheDir, "photo-edit-share").apply { mkdirs() }
                    withContext(Dispatchers.IO) {
                        directory.listFiles().orEmpty().filter { it.isFile && it.lastModified() < System.currentTimeMillis() - 86_400_000L }.forEach { it.delete() }
                    }
                    val shared = File(directory, "PhotoEdit-Replay-${UUID.randomUUID()}.mp4")
                    withContext(Dispatchers.IO) { output.copyTo(shared) }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", shared)
                    context.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = "video/mp4"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                clipData = android.content.ClipData.newUri(context.contentResolver, "編集リプレイ", uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            },
                            "編集リプレイを共有",
                        ),
                    )
                    messageState.value = null
                } finally {
                    output.delete()
                }
            } catch (error: Exception) {
                if (error is CancellationException) {
                    messageState.value = "編集リプレイの作成をキャンセルしました"
                    throw error
                }
                messageState.value = error.message ?: "編集リプレイを作成できませんでした。空き容量と画像形式を確認してください"
            } finally {
                busyState.value = false
            }
        }
    }

    fun persistAutomaticVersions(versions: List<PhotoEditVersion>) {
        jobState.value = scope.launch {
            try { projectStore.saveAutomaticVersions(file.uri, versions) }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { messageState.value = "Autoバージョンを保存できませんでした" }
        }
    }

    fun finishEditingSession() {
        if (busyState.value) return
        val current = documentState.value
        if (current.copy(versions = emptyList()) == sessionBaseline) { onBack(); return }
        val automatic = (current.versions.filter { it.kind == PhotoEditVersionKind.Auto } + current.createAutomaticVersion())
            .sortedBy { it.createdAt }.takeLast(MAX_PHOTO_AUTO_VERSIONS)
        val next = current.copy(versions = current.versions.filter { it.kind == PhotoEditVersionKind.Named } + automatic)
        jobState.value = scope.launch {
            busyState.value = true
            try {
                projectStore.saveAutomaticVersions(file.uri, automatic)
                documentState.value = next
                onDocumentChanged(next)
                onBack()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                messageState.value = "Autoバージョンを保存できませんでした。空き容量を確認してください"
            } finally { busyState.value = false }
        }
    }

    fun syncLightdeskInlineFrom(targetDoc: PhotoDocument) {
        if (!isLightdeskOnly) return
        val target = targetState.value
        lightdeskInlineAdjustState.value = targetDoc.adjustments(target)
        lensBlurDraftState.value = targetDoc.lensBlur
        opticsDraftState.value = targetDoc.optics
        profileDraftIdState.value = targetDoc.profileId
        profileDraftIntensityState.floatValue = targetDoc.profileIntensity
        hdrDraftState.value = targetDoc.hdr
        previewDocumentState.value = null
    }

    fun undoEdit() {
        if (undo.isEmpty()) return
        redo.add(documentState.value)
        val previous = undo.removeAt(undo.lastIndex)
        documentState.value = previous
        syncLightdeskInlineFrom(previous)
    }

    fun redoEdit() {
        if (redo.isEmpty()) return
        undo.add(documentState.value)
        val next = redo.removeAt(redo.lastIndex)
        documentState.value = next
        syncLightdeskInlineFrom(next)
    }

    fun openCopySettings() {
        copyGroupsState.value = PhotoAdjustmentCopy.defaultGroups
        previewDocumentState.value = null
        sheetState.value = PhotoSheet.CopySettings
        menuState.value = false
    }

    fun openPasteSettings() {
        val clipboard = adjustmentClipboardState.value ?: return
        pasteGroupsState.value = clipboard.groups
        previewDocumentState.value = PhotoAdjustmentCopy.apply(documentState.value, clipboard, clipboard.groups)
        sheetState.value = PhotoSheet.PasteSettings
        menuState.value = false
    }
}

/** 元画像と編集指示を分離し、保存／共有まで同じレンダラーを通す。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhotoEditWorkspace(
    file: ReferencedFile,
    onBack: () -> Unit,
    onImport: () -> Unit,
    maskProvider: (suspend (Bitmap) -> Bitmap)? = null,
    initialDocument: PhotoDocument = PhotoDocument(),
    initialMask: ReferencedFile? = null,
    whiteBalanceProvider: PhotoWhiteBalanceProvider = ::automaticPhotoWhiteBalance,
    onDocumentChanged: (PhotoDocument) -> Unit = {},
    onPreviewDocumentChanged: (PhotoDocument?) -> Unit = {},
    onOpenProject: (suspend (String) -> Unit)? = null,
    workspaceMode: PhotoWorkspaceMode = PhotoWorkspaceMode.All,
) {
    val showPhotoshopTools = workspaceMode == PhotoWorkspaceMode.All || workspaceMode == PhotoWorkspaceMode.Photoshop
    val showLightroomTools = workspaceMode == PhotoWorkspaceMode.All || workspaceMode == PhotoWorkspaceMode.Lightroom
    val isLightdeskOnly = showLightroomTools && !showPhotoshopTools
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { PhotoEditEngine(context.applicationContext) }
    val projectStore = remember { EditorProjectStore(context.applicationContext) }
    val preferencesStore = remember { PhotoPreferencesStore(context.applicationContext) }
    val profileStore = remember { PhotoProfileStore(context.applicationContext) }
    val watermarkPresetStore = remember { PhotoWatermarkPresetStore(context.applicationContext) }
    val fontLibrary = remember { FilmFontLibraryStore(context.applicationContext) }
    val uiBridge = remember(file.uri) {
        PhotoWorkspaceUiBridge(
            file = file,
            showPhotoshopTools = showPhotoshopTools,
            showLightroomTools = showLightroomTools,
            isLightdeskOnly = isLightdeskOnly,
            context = context,
            scope = scope,
            engine = engine,
            projectStore = projectStore,
            preferencesStore = preferencesStore,
            profileStore = profileStore,
            watermarkPresetStore = watermarkPresetStore,
            fontLibrary = fontLibrary,
            initialDocument = initialDocument,
        )
    }
    val layerPicker = rememberLauncherForActivityResult(EssentialMediaPickerContract()) { uri ->
        if (uri != null && !uiBridge.busyState.value) {
            scope.launch {
                uiBridge.busyState.value = true
                try {
                    val imported = withContext(Dispatchers.IO) { MediaFileEngine(context).inspect(uri) }
                    val base = uiBridge.layerSessionState.value ?: uiBridge.documentState.value
                    require(imported.type == ReferencedMediaType.Image && base.imageLayers.size < 8)
                    uiBridge.layerSessionState.value = base.appendImage(PhotoImageLayer(imported))
                    uiBridge.sheetState.value = PhotoSheet.Layer
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    uiBridge.messageState.value = "画像レイヤーを読み込めませんでした"
                } finally {
                    uiBridge.busyState.value = false
                }
            }
        }
    }
    uiBridge.showPhotoshopTools = showPhotoshopTools
    uiBridge.showLightroomTools = showLightroomTools
    uiBridge.isLightdeskOnly = isLightdeskOnly
    uiBridge.whiteBalanceProvider = whiteBalanceProvider
    uiBridge.maskProvider = maskProvider
    uiBridge.onBack = onBack
    uiBridge.onImport = onImport
    uiBridge.onDocumentChanged = onDocumentChanged
    uiBridge.onPreviewDocumentChanged = onPreviewDocumentChanged
    uiBridge.onOpenProject = onOpenProject
    uiBridge.launchLayerPicker = { layerPicker.launch(arrayOf("image/*")) }

    val document by uiBridge.documentState
    val replayHistory = uiBridge.undo.toList()
    val replaySteps = remember(document, replayHistory) { PhotoEditReplay.steps(document, replayHistory) }
    uiBridge.replaySteps = replaySteps
    uiBridge.replayCount = replaySteps.size

    val previewDocument by uiBridge.previewDocumentState
    val displayedDocument = (previewDocument ?: document).preservePhotoEditRegionsFrom(document)
    val source by uiBridge.sourceState
    val mask by uiBridge.maskState
    val renderRequest = Triple(source, displayedDocument, mask)
    uiBridge.renderRequest = renderRequest

    DisposableEffect(engine) { onDispose { engine.releaseLayerCache() } }
    PhotoWorkspaceSideEffects(uiBridge, initialMask, displayedDocument, renderRequest)
    PhotoWorkspaceBackHandler(uiBridge)

    EditorSurface {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .testTag("photo-edit-workspace")
                .onFocusChanged { focusState ->
                    uiBridge.workspaceHasKeyboardFocus = focusState.hasFocus
                    if (focusState.hasFocus && uiBridge.keyboardOverlayActive) {
                        uiBridge.restoreKeyboardFocusAfterOverlay = true
                    }
                }
                .onKeyEvent { event ->
                    if (uiBridge.busyState.value || uiBridge.spotDraftState.value != null || uiBridge.keyboardOverlayActive ||
                        uiBridge.previewDocumentState.value != null || uiBridge.modeState.value != PhotoMode.View ||
                        event.type != KeyEventType.KeyDown || !event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
                        false
                    } else {
                        val action: (() -> Unit)? = when (event.key) {
                            Key.Z -> ({
                                if (event.isShiftPressed && uiBridge.redo.isNotEmpty()) uiBridge.redoEdit()
                                if (!event.isShiftPressed && uiBridge.undo.isNotEmpty()) uiBridge.undoEdit()
                            })
                            Key.C -> if (!event.isShiftPressed && source != null) uiBridge::openCopySettings else null
                            Key.V -> if (!event.isShiftPressed && source != null && uiBridge.adjustmentClipboardState.value != null) uiBridge::openPasteSettings else null
                            else -> null
                        }
                        if (event.nativeKeyEvent.repeatCount == 0) action?.invoke()
                        action != null
                    }
                }
                .focusRequester(uiBridge.keyboardFocus)
                .focusable(),
        ) {
            PhotoEditTopActionBar(uiBridge)
            PhotoEditCanvasStage(uiBridge)
            if (uiBridge.showingOriginal) {
                Text(
                    "元画像",
                    color = Color.LightGray,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("photo-version-original-indicator"),
                )
            }
            if (uiBridge.modeState.value != PhotoMode.View) {
                PhotoModeContextBar(uiBridge)
            }
            PhotoWorkspaceStatusBanner(uiBridge)
            if (isLightdeskOnly) {
                LightdeskInlineWorkspaceBar(uiBridge)
            } else {
                PhotodeskBottomToolBars(uiBridge)
            }
        }
        PhotoWorkspaceInlineOverlays(uiBridge)
    }
    PhotoWorkspaceModalOverlays(uiBridge)
}

/** ワークスペースの戻る操作を現在の作業段階に応じて段階的に処理する。 */
@Composable
private fun PhotoWorkspaceBackHandler(bridge: PhotoWorkspaceUiBridge) {
    val busy by bridge.busyState
    val job by bridge.jobState
    var editingGradientKind by bridge.editingGradientKindState
    var editingLinearMaskId by bridge.editingLinearMaskIdState
    var editingRadialMaskId by bridge.editingRadialMaskIdState
    var photoVersionsPanel by bridge.photoVersionsPanelState
    var photoInfoPanel by bridge.photoInfoPanelState
    var whiteBalancePicker by bridge.whiteBalancePickerState
    var colorRequest by bridge.colorRequestState
    var placingLensBlurFocus by bridge.placingLensBlurFocusState
    var faceEditing by bridge.faceEditingState
    var geometryDraft by bridge.geometryDraftState
    var guidingPhoto by bridge.guidingPhotoState
    var liveGuide by bridge.liveGuideState
    var sheet by bridge.sheetState
    var lightdeskEditSub by bridge.lightdeskEditSubState
    var lightdeskPrimary by bridge.lightdeskPrimaryState
    var previewDocument by bridge.previewDocumentState
    val mode by bridge.modeState
    var expanded by bridge.expandedState

    BackHandler {
        when {
            busy -> job?.cancel()
            editingGradientKind != null -> { editingGradientKind = null; editingLinearMaskId = null; editingRadialMaskId = null }
            photoVersionsPanel -> photoVersionsPanel = false
            photoInfoPanel -> photoInfoPanel = false
            whiteBalancePicker != null -> whiteBalancePicker = null
            colorRequest != null -> colorRequest = null
            placingLensBlurFocus -> placingLensBlurFocus = false
            faceEditing -> { previewDocument = null; faceEditing = false }
            geometryDraft != null -> { guidingPhoto = false; liveGuide = null; geometryDraft = null; previewDocument = null }
            sheet != null -> { previewDocument = null; sheet = null }
            bridge.isLightdeskOnly && (lightdeskEditSub != null || lightdeskPrimary == LightdeskPrimaryTab.Presets || lightdeskPrimary == LightdeskPrimaryTab.Mask) -> {
                lightdeskEditSub = null
                if (lightdeskPrimary == LightdeskPrimaryTab.Presets || lightdeskPrimary == LightdeskPrimaryTab.Mask) {
                    lightdeskPrimary = LightdeskPrimaryTab.Edit
                }
                previewDocument = null
            }
            mode == PhotoMode.Eyedropper -> bridge.selectMode(PhotoMode.Paint)
            mode != PhotoMode.View -> bridge.selectMode(PhotoMode.View)
            expanded -> expanded = false
            else -> bridge.finishEditingSession()
        }
    }
}

/** 画像読み込み・自動保存・レンダリング・選択範囲・HUD などの非同期副作用。 */
@Composable
private fun PhotoWorkspaceSideEffects(
    bridge: PhotoWorkspaceUiBridge,
    initialMask: ReferencedFile?,
    displayedDocument: PhotoDocument,
    renderRequest: Triple<Bitmap?, PhotoDocument, Bitmap?>,
) {
    val file = bridge.file
    var document by bridge.documentState
    val previewDocument by bridge.previewDocumentState
    val preferencesState by bridge.preferencesState
    var message by bridge.messageState
    val target by bridge.targetState
    val lightdeskEditSub by bridge.lightdeskEditSubState
    val lightdeskInlineAdjust by bridge.lightdeskInlineAdjustState
    val lensBlurDraft by bridge.lensBlurDraftState
    val profileDraftIntensity by bridge.profileDraftIntensityState
    val hdrDraft by bridge.hdrDraftState

    LaunchedEffect(file.uri) {
        val loadedPrefs = bridge.preferencesStore.load()
        bridge.preferencesState.value = loadedPrefs
        bridge.snapGeometryToGuidesState.value = loadedPrefs.snapToGuides
        bridge.profileState.value = bridge.profileStore.loadState()
        bridge.customFontsState.value = runCatching { bridge.fontLibrary.entries() }.getOrDefault(emptyList())
        withContext(Dispatchers.IO) {
            bridge.watermarkPresetsState.value = bridge.watermarkPresetStore.loadAll()
            bridge.watermarkPresetStore.loadGraphic()?.let { bridge.photoGraphicWatermarkState.value = it }
        }
    }
    LaunchedEffect(bridge.projectStore) {
        bridge.adjustmentClipboardState.value = runCatching { bridge.projectStore.loadPhotoAdjustmentClipboard() }.getOrNull()
    }
    LaunchedEffect(document) { bridge.onDocumentChanged(document) }
    LaunchedEffect(previewDocument) { bridge.onPreviewDocumentChanged(previewDocument) }

    var lastAutoSavedContent by remember(file.uri) { mutableStateOf<PhotoDocument?>(null) }
    LaunchedEffect(document, preferencesState.autoSaveEdits) {
        if (!preferencesState.autoSaveEdits) return@LaunchedEffect
        val contentSnapshot = document.copy(versions = emptyList())
        if (contentSnapshot == bridge.sessionBaseline || contentSnapshot == lastAutoSavedContent) return@LaunchedEffect
        delay(1200)
        val automatic = (document.versions.filter { it.kind == PhotoEditVersionKind.Auto } +
            document.createAutomaticVersion()).sortedBy { it.createdAt }.takeLast(MAX_PHOTO_AUTO_VERSIONS)
        runCatching {
            bridge.projectStore.saveAutomaticVersions(file.uri, automatic)
            lastAutoSavedContent = contentSnapshot
        }
    }
    LaunchedEffect(file.uri) {
        try {
            val restoredSource = bridge.engine.load(file)
            val restoredMask = initialMask?.let { bridge.engine.load(it) }
            bridge.maskState.value = restoredMask
            bridge.savedMaskState.value = restoredMask
            bridge.sourceState.value = restoredSource
            // RAW写真かつ未編集ドキュメントの場合は、設定済みのRAW既定値を自動適用する。
            if (bridge.initialDocument == PhotoDocument() && isRawPhotoFile(file.name)) {
                val prefs = bridge.preferencesStore.load()
                if (prefs.rawDefaultMode != PhotoRawDefaultMode.AdobeDefault) {
                    val userPresets = PhotoPresetStore(bridge.context.applicationContext).load()
                    val allPresets = userPresets + PhotoBuiltInPresets.all
                    val defaulted = applyRawImportDefaults(document, file.name, prefs, allPresets)
                    if (defaulted != document) {
                        document = defaulted
                        bridge.savedDocumentState.value = defaulted
                    }
                }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            message = "画像を読み込めませんでした。別の素材を参照してください"
        }
        try {
            val storedAutoVersions = bridge.projectStore.loadAutomaticVersions(file.uri)
            val latest = document
            val merged = (latest.versions.filter { it.kind == PhotoEditVersionKind.Named } +
                latest.versions.filter { it.kind == PhotoEditVersionKind.Auto } + storedAutoVersions).distinctBy { it.id }
            if (merged != latest.versions) document = latest.copy(versions = merged)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            message = "Autoバージョンを読み込めませんでした"
        }
    }
    LaunchedEffect(bridge.sourceState.value, displayedDocument, bridge.maskState.value) {
        val original = bridge.sourceState.value ?: return@LaunchedEffect
        delay(60)
        try {
            bridge.renderedState.value = bridge.engine.render(original, displayedDocument, bridge.maskState.value)
            bridge.renderedRequestState.value = renderRequest
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            message = error.message ?: "編集結果を表示できませんでした"
        }
    }
    LaunchedEffect(
        bridge.sourceState.value,
        displayedDocument.selection,
        displayedDocument.selectionMask,
        displayedDocument.crop,
        displayedDocument.rotation,
        displayedDocument.mirror,
        displayedDocument.flip,
        displayedDocument.straighten,
        displayedDocument.optics,
        bridge.selectionPanelState.value,
        bridge.geometryDraftState.value,
        bridge.comparingState.value,
        bridge.holdingBeforeAfterState.value,
        bridge.selectionPreviewModeState.value,
        bridge.renderedState.value,
    ) {
        val original = bridge.sourceState.value ?: return@LaunchedEffect
        if (bridge.geometryDraftState.value != null || bridge.showingOriginal) {
            bridge.selectionOutlineState.value = null
            bridge.selectionPreviewOverlayState.value = null
            return@LaunchedEffect
        }
        val activeSelection = displayedDocument.selectionMask ?: displayedDocument.selection?.let(::PhotoLayerMask)
        if (activeSelection == null) {
            bridge.selectionOutlineState.value = null
            bridge.selectionPreviewOverlayState.value = null
            return@LaunchedEffect
        }
        delay(60)
        try {
            val previewMode = bridge.selectionPreviewModeState.value
            if (previewMode == PhotoSelectionPreviewMode.MarchingAnts) {
                bridge.selectionPreviewOverlayState.value = null
                bridge.selectionOutlineState.value = if (bridge.selectionPanelState.value) null else bridge.engine.selectionOutline(original, displayedDocument)
            } else {
                bridge.selectionOutlineState.value = null
                val dummyLayer = PhotoLayer.Adjustment(PhotoAdjustmentLayer(id = "selection-preview"))
                val coverage = bridge.engine.maskPreview(original, displayedDocument, dummyLayer, activeSelection, selectionEditing = true)
                try {
                    val overlayMode = if (previewMode == PhotoSelectionPreviewMode.RedOverlay) {
                        PhotoMaskOverlayMode.ColorOverlay
                    } else {
                        PhotoMaskOverlayMode.WhiteOnBlack
                    }
                    val renderedBmp = bridge.renderedState.value
                    val baseImage = renderedBmp?.takeIf { it.width == coverage.width && it.height == coverage.height } ?: original
                    val previewBase = if (baseImage.width == coverage.width && baseImage.height == coverage.height) {
                        baseImage
                    } else {
                        Bitmap.createScaledBitmap(baseImage, coverage.width, coverage.height, true)
                    }
                    try {
                        bridge.selectionPreviewOverlayState.value = renderPhotoMaskOverlay(
                            source = previewBase,
                            coverage = coverage,
                            mode = overlayMode,
                            overlayColor = 0xFFFF3B30.toInt(),
                            overlayOpacity = 0.55f,
                        )
                    } finally {
                        if (previewBase !== baseImage && previewBase !== original && previewBase !== renderedBmp && !previewBase.isRecycled) {
                            previewBase.recycle()
                        }
                    }
                } finally {
                    if (!coverage.isRecycled) coverage.recycle()
                }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            bridge.selectionOutlineState.value = null
            bridge.selectionPreviewOverlayState.value = null
        }
    }
    LaunchedEffect(bridge.keyboardOverlayActive) {
        if (bridge.keyboardOverlayActive) {
            if (bridge.workspaceHasKeyboardFocus) bridge.restoreKeyboardFocusAfterOverlay = true
        } else if (bridge.restoreKeyboardFocusAfterOverlay) {
            withFrameNanos { }
            if (!bridge.keyboardOverlayActive && !bridge.workspaceHasKeyboardFocus) bridge.keyboardFocus.requestFocus()
            bridge.restoreKeyboardFocusAfterOverlay = false
        }
    }
    val displayed = if (bridge.showingOriginal) bridge.sourceState.value else bridge.renderedState.value ?: bridge.sourceState.value
    bridge.displayed = displayed
    LaunchedEffect(displayed, preferencesState.showHistogram, preferencesState.showClippingWarnings) {
        val bitmap = displayed
        if (bitmap == null || bitmap.isRecycled || (!preferencesState.showHistogram && !preferencesState.showClippingWarnings)) {
            bridge.histogramStatsState.value = null
            return@LaunchedEffect
        }
        delay(80)
        bridge.histogramStatsState.value = withContext(Dispatchers.Default) {
            computePhotoHistogramAndClipping(bitmap, generateWarningOverlay = preferencesState.showClippingWarnings)
        }
    }
    if (bridge.isLightdeskOnly) {
        var prevAdjust by remember(file.uri, lightdeskEditSub, target) { mutableStateOf(lightdeskInlineAdjust) }
        var prevBlurAmount by remember(file.uri, lightdeskEditSub) { mutableFloatStateOf(lensBlurDraft.amount) }
        var prevProfileIntensity by remember(file.uri, lightdeskEditSub) { mutableFloatStateOf(profileDraftIntensity) }
        var prevHdrHeadroom by remember(file.uri, lightdeskEditSub) { mutableFloatStateOf(hdrDraft.headroom) }
        LaunchedEffect(lightdeskInlineAdjust, lensBlurDraft.amount, profileDraftIntensity, hdrDraft.headroom, lightdeskEditSub) {
            val sub = lightdeskEditSub
            if (sub == null) {
                bridge.lightdeskActiveHudState.value = null
                return@LaunchedEffect
            }
            fun fmtSigned(v: Float, scale: Float = 100f): String {
                val n = (v * scale).roundToInt()
                return if (n > 0) "+$n" else n.toString()
            }
            val changed: Pair<String, String>? = when {
                lightdeskInlineAdjust.exposure != prevAdjust.exposure ->
                    "露光量" to String.format(java.util.Locale.ROOT, "%+.2f", lightdeskInlineAdjust.exposure)
                lightdeskInlineAdjust.contrast != prevAdjust.contrast ->
                    "コントラスト" to fmtSigned(lightdeskInlineAdjust.contrast - 1f)
                lightdeskInlineAdjust.highlights != prevAdjust.highlights ->
                    "ハイライト" to fmtSigned(lightdeskInlineAdjust.highlights)
                lightdeskInlineAdjust.shadows != prevAdjust.shadows ->
                    "シャドウ" to fmtSigned(lightdeskInlineAdjust.shadows)
                lightdeskInlineAdjust.whites != prevAdjust.whites ->
                    "白レベル" to fmtSigned(lightdeskInlineAdjust.whites)
                lightdeskInlineAdjust.blacks != prevAdjust.blacks ->
                    "黒レベル" to fmtSigned(lightdeskInlineAdjust.blacks)
                lightdeskInlineAdjust.temperature != prevAdjust.temperature ->
                    "色温度" to fmtSigned(lightdeskInlineAdjust.temperature)
                lightdeskInlineAdjust.tint != prevAdjust.tint ->
                    "色かぶり補正" to fmtSigned(lightdeskInlineAdjust.tint)
                lightdeskInlineAdjust.vibrance != prevAdjust.vibrance ->
                    "自然な彩度" to fmtSigned(lightdeskInlineAdjust.vibrance)
                lightdeskInlineAdjust.saturation != prevAdjust.saturation ->
                    "彩度" to fmtSigned(lightdeskInlineAdjust.saturation - 1f)
                lightdeskInlineAdjust.effects.texture != prevAdjust.effects.texture ->
                    "テクスチャ" to fmtSigned(lightdeskInlineAdjust.effects.texture)
                lightdeskInlineAdjust.effects.clarity != prevAdjust.effects.clarity ->
                    "明瞭度" to fmtSigned(lightdeskInlineAdjust.effects.clarity)
                lightdeskInlineAdjust.effects.dehaze != prevAdjust.effects.dehaze ->
                    "かすみの除去" to fmtSigned(lightdeskInlineAdjust.effects.dehaze)
                lightdeskInlineAdjust.effects.vignette != prevAdjust.effects.vignette ->
                    "周辺光量" to fmtSigned(lightdeskInlineAdjust.effects.vignette)
                lightdeskInlineAdjust.grain != prevAdjust.grain ->
                    "粒子" to "${(lightdeskInlineAdjust.grain * 100f).roundToInt()}"
                lightdeskInlineAdjust.details.sharpening != prevAdjust.details.sharpening ->
                    "シャープ" to "${(lightdeskInlineAdjust.details.sharpening * 100f).roundToInt()}"
                lightdeskInlineAdjust.details.luminanceNoiseReduction != prevAdjust.details.luminanceNoiseReduction ->
                    "ノイズ軽減" to "${(lightdeskInlineAdjust.details.luminanceNoiseReduction * 100f).roundToInt()}"
                lightdeskInlineAdjust.details.colorNoiseReduction != prevAdjust.details.colorNoiseReduction ->
                    "カラーノイズ軽減" to "${(lightdeskInlineAdjust.details.colorNoiseReduction * 100f).roundToInt()}"
                lensBlurDraft.amount != prevBlurAmount ->
                    "ぼかし量" to "${(lensBlurDraft.amount * 100f).roundToInt()}"
                profileDraftIntensity != prevProfileIntensity ->
                    "適用量" to "${(profileDraftIntensity * 100f).roundToInt()}"
                hdrDraft.headroom != prevHdrHeadroom ->
                    "HDR" to "${(hdrDraft.headroom * 100f).roundToInt()}%"
                else -> null
            }
            prevAdjust = lightdeskInlineAdjust
            prevBlurAmount = lensBlurDraft.amount
            prevProfileIntensity = profileDraftIntensity
            prevHdrHeadroom = hdrDraft.headroom
            if (changed != null) {
                bridge.lightdeskActiveHudState.value = changed
                delay(950)
                if (bridge.lightdeskActiveHudState.value == changed) bridge.lightdeskActiveHudState.value = null
            }
        }
    }
}

/** 画面上部の共通操作バー（ホーム・戻る・やり直す・書出・情報・その他メニュー）。 */
@Composable
private fun PhotoEditTopActionBar(bridge: PhotoWorkspaceUiBridge) {
    val isLightdeskOnly = bridge.isLightdeskOnly
    val showPhotoshopTools = bridge.showPhotoshopTools
    val showLightroomTools = bridge.showLightroomTools
    val document by bridge.documentState
    val source by bridge.sourceState
    val mask by bridge.maskState
    val spotDraft by bridge.spotDraftState
    val adjustmentClipboard by bridge.adjustmentClipboardState
    var busy by bridge.busyState
    var job by bridge.jobState
    var message by bridge.messageState
    var expanded by bridge.expandedState
    var comparing by bridge.comparingState
    var sheet by bridge.sheetState
    var photoInfoPanel by bridge.photoInfoPanelState
    var photoVersionsPanel by bridge.photoVersionsPanelState
    var menu by bridge.menuState

    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (isLightdeskOnly) {
                    Modifier.background(Color.Black).padding(horizontal = 12.dp, vertical = 6.dp)
                } else {
                    Modifier
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .then(if (showPhotoshopTools) Modifier.editorStudioPill(24) else Modifier.editorGlass(22))
                        .padding(horizontal = 6.dp)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilmTool(if (expanded) FilmIcon.Back else FilmIcon.Home, if (expanded) "編集画面に戻る" else "編集を閉じる", !busy, false, width = 42.dp) {
            if (expanded) expanded = false else bridge.finishEditingSession()
        }
        Spacer(Modifier.weight(1f))
        if (expanded) {
            FilmTool(FilmIcon.Share, "共有", !busy && spotDraft == null && source != null, false, width = 42.dp) { bridge.export(true, false) }
        } else {
            FilmTool(FilmIcon.Undo, "元に戻す", !busy && spotDraft == null && bridge.undo.isNotEmpty(), false, width = 40.dp, modifier = Modifier.testTag("photo-undo"), onClick = bridge::undoEdit)
            FilmTool(FilmIcon.Redo, "やり直す", !busy && spotDraft == null && bridge.redo.isNotEmpty(), false, width = 40.dp, modifier = Modifier.testTag("photo-redo"), onClick = bridge::redoEdit)
        }
        FilmTool(FilmIcon.Download, "書き出し", !busy && spotDraft == null && source != null, false, width = 40.dp, active = (showPhotoshopTools || isLightdeskOnly) && source != null && !busy) { sheet = PhotoSheet.Export }
        FilmTool(FilmIcon.Auto, "自動補正", !busy && spotDraft == null && source != null, false, width = 40.dp) { bridge.commit(document.copy(all = document.all.copy(automatic = !document.all.automatic))) }
        FilmTool(FilmIcon.Info, "写真情報", !busy && source != null, false, width = 40.dp) { photoInfoPanel = true }
        Box {
            FilmTool(FilmIcon.More, "その他", !busy && spotDraft == null, false, width = 40.dp) { menu = true }
            DropdownMenu(menu, { menu = false }, modifier = Modifier.editorGlass(20), containerColor = Color.Transparent, tonalElevation = 0.dp, shadowElevation = 0.dp) {
                DropdownMenuItem(text = { Text("プロジェクトを保存") }, enabled = !busy && spotDraft == null && source != null, onClick = {
                    menu = false
                    val snapshot = document
                    val snapshotMask = mask
                    job = bridge.scope.launch {
                        busy = true
                        try {
                            bridge.projectStore.savePhoto(bridge.file, snapshot, snapshotMask)
                            bridge.savedDocumentState.value = snapshot
                            bridge.savedMaskState.value = snapshotMask
                            message = "プロジェクトを保存しました"
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            message = "プロジェクトを保存できませんでした"
                        } finally {
                            busy = false
                        }
                    }
                })
                DropdownMenuItem(text = { Text("調整をコピー") }, enabled = !busy && source != null, onClick = bridge::openCopySettings, modifier = Modifier.testTag("photo-copy-settings-open"))
                DropdownMenuItem(text = { Text("調整を貼り付け") }, enabled = !busy && source != null && adjustmentClipboard != null, onClick = bridge::openPasteSettings, modifier = Modifier.testTag("photo-paste-settings-open"))
                DropdownMenuItem(text = { Text("バージョン") }, enabled = !busy && source != null, onClick = { photoVersionsPanel = true; menu = false }, modifier = Modifier.testTag("photo-versions-open"))
                if (showLightroomTools) {
                    DropdownMenuItem(
                        text = { Text("プリセット") },
                        enabled = !busy && (source != null || bridge.file.name.endsWith(".dng", ignoreCase = true)),
                        onClick = { sheet = PhotoSheet.Preset; menu = false },
                        modifier = Modifier.testTag("photo-preset-open"),
                    )
                    DropdownMenuItem(text = { Text("ライブラリ検索") }, enabled = !busy, onClick = { sheet = PhotoSheet.Search; menu = false }, modifier = Modifier.testTag("photo-library-search-open"))
                }
                DropdownMenuItem(text = { Text("診断情報") }, enabled = !busy && source != null, onClick = { sheet = PhotoSheet.Diagnostics; menu = false }, modifier = Modifier.testTag("photo-diagnostics-open"))
                DropdownMenuItem(text = { Text("編集リプレイを共有") }, enabled = !busy && source != null && bridge.replayCount > 1, onClick = { menu = false; bridge.shareEditReplay() }, modifier = Modifier.testTag("photo-edit-replay-share-menu"))
                DropdownMenuItem(text = { Text("共有") }, onClick = { menu = false; bridge.export(true, false) })
                DropdownMenuItem(text = { Text(if (comparing) "編集結果に戻る" else "元画像と比較") }, onClick = { val nextCompare = !comparing; bridge.selectMode(PhotoMode.View); comparing = nextCompare; menu = false })
                DropdownMenuItem(text = { Text("プレビューを拡大") }, onClick = { expanded = true; menu = false }, modifier = Modifier.testTag("photo-expand-preview"))
                DropdownMenuItem(text = { Text("ミラー") }, onClick = { bridge.commit(document.copy(mirror = !document.mirror)); menu = false })
                DropdownMenuItem(text = { Text("上下反転") }, onClick = { bridge.commit(document.copy(flip = !document.flip)); menu = false })
                DropdownMenuItem(text = { Text("90°回転") }, onClick = { bridge.commit(document.copy(rotation = (document.rotation + 1) % 4)); menu = false })
                DropdownMenuItem(text = { Text("リセット") }, onClick = { bridge.commit(PhotoDocument()); bridge.selectMode(PhotoMode.View); menu = false })
            }
        }
    }
}

/** ガイド線描画や処理中ステータス表示を行う補助バナー。 */
@Composable
private fun PhotoWorkspaceStatusBanner(bridge: PhotoWorkspaceUiBridge) {
    var guidingPhoto by bridge.guidingPhotoState
    var liveGuide by bridge.liveGuideState
    val guideMessage by bridge.guideMessageState
    val geometryDraft by bridge.geometryDraftState
    val busy by bridge.busyState
    val job by bridge.jobState
    val message by bridge.messageState

    if (guidingPhoto) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).editorGlass(18).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val status = guideMessage ?: if ((geometryDraft?.guidedLines?.size ?: 0) < 2) "あと${2 - (geometryDraft?.guidedLines?.size ?: 0)}本" else "${geometryDraft?.guidedLines?.size ?: 0}/4"
            Text(status, Modifier.weight(1f).testTag("photo-guided-perspective-status").semantics { stateDescription = status }, fontSize = 12.sp)
            TextButton(onClick = { guidingPhoto = false; liveGuide = null }, modifier = Modifier.testTag("photo-guided-perspective-finish")) { Text("完了") }
        }
    }
    if (busy) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).editorGlass(18).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), color = Color.White)
            Text(message.orEmpty(), Modifier.weight(1f).padding(10.dp), fontSize = 11.sp, maxLines = 2)
            TextButton(onClick = { job?.cancel() }) { Text("キャンセル") }
        }
    } else {
        message?.let { Text(it, color = Color(0xFFBBD5FF), fontSize = 11.sp, maxLines = 2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
    }
}

/** メインプレビュー領域（キャンバス・ヒストグラム・HUD・フロートドック）。 */
@Composable
private fun ColumnScope.PhotoEditCanvasStage(bridge: PhotoWorkspaceUiBridge) {
    val displayed = bridge.displayed
    val previewProgress = animateFloatAsState(if (bridge.compactPreview) 1f else 0f, PhotoPreviewSpring, label = "補正プレビューの配置")
    val histogramStats by bridge.histogramStatsState
    val lightdeskActiveHud by bridge.lightdeskActiveHudState
    val preferencesState by bridge.preferencesState
    val guidingPhoto by bridge.guidingPhotoState
    val mode by bridge.modeState
    val expanded by bridge.expandedState
    val sheet by bridge.sheetState
    val faceEditing by bridge.faceEditingState
    val geometryDraft by bridge.geometryDraftState
    val source by bridge.sourceState
    val lightdeskPrimary by bridge.lightdeskPrimaryState

    Box(Modifier.weight(1f).fillMaxWidth()) {
        Layout(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            content = {
                displayed?.let { bitmap ->
                    PhotoCanvasInteractiveLayer(bridge, bitmap, histogramStats)
                } ?: CircularProgressIndicator(color = Color.White)
            },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            // 進行度は計測時だけ購読し、描画やタッチが使うプレビュー座標を揃える。
            val fraction = previewProgress.value.coerceIn(0f, 1f)
            val previewConstraints = if (displayed == null) {
                constraints.copy(minWidth = 0, minHeight = 0)
            } else {
                val aspect = displayed.width.toFloat() / displayed.height
                val previewWidth = minOf(width.toFloat(), height * (1f - .5f * fraction) * aspect).roundToInt()
                val previewHeight = (previewWidth / aspect).roundToInt().coerceIn(0, height)
                Constraints.fixed(previewWidth, previewHeight)
            }
            val preview = measurables.single().measure(previewConstraints)
            layout(width, height) {
                val x = ((width - preview.width) * .5f).roundToInt()
                val y = ((height - preview.height) * .5f * (1f - fraction)).roundToInt()
                preview.placeRelative(x, y)
            }
        }
        if (preferencesState.showHistogram && !guidingPhoto) {
            histogramStats?.let { stats -> PhotoHistogramOverlayBadge(stats) }
        }
        if (bridge.isLightdeskOnly) {
            LightdeskLiveValueHud(
                label = lightdeskActiveHud?.first,
                valueText = lightdeskActiveHud?.second,
                visible = lightdeskActiveHud != null,
            )
        }
        if (bridge.showPhotoshopTools && mode == PhotoMode.View && !expanded && !guidingPhoto && sheet == null && !faceEditing && geometryDraft == null) {
            PhotoFloatingLayerDock(bridge)
        }
        if (bridge.isLightdeskOnly && lightdeskPrimary == LightdeskPrimaryTab.Mask && mode == PhotoMode.View && !expanded && !guidingPhoto && sheet == null && source != null) {
            LightdeskMaskAddFab(bridge)
        }
    }
}

/** プレビュー画像とタッチジェスチャ・オーバーレイ描画を担うキャンバス層。 */
@Composable
private fun PhotoCanvasInteractiveLayer(
    bridge: PhotoWorkspaceUiBridge,
    bitmap: Bitmap,
    histogramStats: PhotoHistogramStats?,
) {
    val zoom by bridge.zoomState
    val pan by bridge.panState
    val renderedRequest by bridge.renderedRequestState
    val preferencesState by bridge.preferencesState
    val sheet by bridge.sheetState
    val lightdeskEditSub by bridge.lightdeskEditSubState
    val lensBlurDepthOverlay by bridge.lensBlurDepthOverlayState
    val placingLensBlurFocus by bridge.placingLensBlurFocusState
    val selectionPreviewOverlay by bridge.selectionPreviewOverlayState
    val selectionOutline by bridge.selectionOutlineState
    val busy by bridge.busyState
    var expanded by bridge.expandedState
    val source by bridge.sourceState
    val document by bridge.documentState
    val lensBlurDraft by bridge.lensBlurDraftState

    Box(
        Modifier
            .then(
                if (bridge.isLightdeskOnly) Modifier
                else Modifier.border(1.dp, if (bridge.showPhotoshopTools) Color(0xFF2F6BFF) else Color(0xFF6279EE)),
            )
            .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y }
            .testTag("photo-canvas")
            .semantics { stateDescription = if (renderedRequest == bridge.renderRequest) "表示中" else "更新中" }
            .photoBeforeAfterPointer(bridge)
            .photoCanvasGesturePointer(bridge, bitmap),
    ) {
        val checkerShader = remember {
            val tilePx = 24
            val bmp = Bitmap.createBitmap(tilePx * 2, tilePx * 2, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            val p = android.graphics.Paint()
            p.color = 0xFF24262E.toInt(); c.drawRect(0f, 0f, tilePx.toFloat(), tilePx.toFloat(), p); c.drawRect(tilePx.toFloat(), tilePx.toFloat(), (tilePx * 2).toFloat(), (tilePx * 2).toFloat(), p)
            p.color = 0xFF373943.toInt(); c.drawRect(tilePx.toFloat(), 0f, (tilePx * 2).toFloat(), tilePx.toFloat(), p); c.drawRect(0f, tilePx.toFloat(), tilePx.toFloat(), (tilePx * 2).toFloat(), p)
            ShaderBrush(android.graphics.BitmapShader(bmp, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT))
        }
        Canvas(Modifier.fillMaxSize().clipToBounds()) { drawRect(checkerShader) }
        val renderedImageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
        Image(renderedImageBitmap, null, Modifier.fillMaxSize().testTag("photo-rendered-image"), contentScale = ContentScale.Fit)
        if (preferencesState.showClippingWarnings) {
            histogramStats?.warningOverlay?.takeUnless { it.isRecycled }?.let { overlay ->
                val warningImage = remember(overlay) { overlay.asImageBitmap() }
                Image(warningImage, "クリッピング警告", Modifier.fillMaxSize().testTag("photo-clipping-overlay"), contentScale = ContentScale.Fit)
            }
        }
        if ((sheet == PhotoSheet.LensBlur || (bridge.isLightdeskOnly && lightdeskEditSub == LightdeskEditSubTab.Blur)) && (lensBlurDepthOverlay || placingLensBlurFocus)) {
            Canvas(Modifier.fillMaxSize().clipToBounds().testTag("photo-lens-blur-depth-overlay-canvas")) {
                val aspect = source?.let { it.width.toFloat() / it.height } ?: 1f
                val focus = PhotoDisplayGeometry(document, aspect).display(PhotoPoint(lensBlurDraft.focusX, lensBlurDraft.focusY))
                val center = Offset(focus.x * size.width, focus.y * size.height)
                val radius = maxOf(
                    hypot(center.x, center.y),
                    hypot(size.width - center.x, center.y),
                    hypot(center.x, size.height - center.y),
                    hypot(size.width - center.x, size.height - center.y),
                ).coerceAtLeast(1f)
                val focusStop = lensBlurDraft.focusRange.coerceIn(.04f, .92f)
                if (lensBlurDepthOverlay) {
                    drawRect(
                        Brush.radialGradient(
                            colorStops = arrayOf(
                                0f to Color.White.copy(alpha = .28f),
                                focusStop to Color.White.copy(alpha = .28f),
                                (focusStop + .05f) to Color(0x99FFB45C),
                                1f to Color(0x8869A7FF),
                            ),
                            center = center,
                            radius = radius,
                        ),
                    )
                }
                drawCircle(Color.Black.copy(alpha = .8f), 10.dp.toPx(), center, style = Stroke(4.dp.toPx()))
                drawCircle(Color.White, 10.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
                if (lensBlurDepthOverlay) drawCircle(Color.White.copy(alpha = .85f), radius * focusStop, center, style = Stroke(1.dp.toPx()))
            }
        }
        selectionPreviewOverlay?.takeUnless { it.isRecycled }?.let { overlay ->
            val previewImage = remember(overlay) { overlay.asImageBitmap() }
            Image(previewImage, "選択範囲プレビュー", Modifier.fillMaxSize().testTag("photo-selection-preview-overlay"), contentScale = ContentScale.Fit)
        }
        selectionOutline?.takeUnless { it.isRecycled }?.let { outline ->
            val outlineImage = remember(outline) { outline.asImageBitmap() }
            Image(outlineImage, "選択範囲", Modifier.fillMaxSize().testTag("photo-selection-outline"), contentScale = ContentScale.Fit)
        }
        PhotoCanvasOverlayDrawing(bridge)
        Box(Modifier.align(Alignment.BottomEnd).padding(7.dp).editorGlass(24)) {
            FilmTool(FilmIcon.Expand, "プレビューを拡大", !busy, false) { expanded = !expanded }
        }
    }
}

/** 長押しによる編集前後の比較プレビュー用ポインタ修飾子。 */
private fun Modifier.photoBeforeAfterPointer(bridge: PhotoWorkspaceUiBridge): Modifier =
    pointerInput(
        bridge.modeState.value,
        bridge.busyState.value,
        bridge.sourceState.value,
        bridge.comparingState.value,
        bridge.photoOverlayActive,
        bridge.renderedRequestState.value == bridge.renderRequest,
    ) {
        val previewIsCurrent = bridge.renderedRequestState.value == bridge.renderRequest
        if (!photoBeforeAfterPressEnabled(
                bridge.modeState.value == PhotoMode.View,
                bridge.busyState.value,
                bridge.sourceState.value != null,
                previewIsCurrent,
                bridge.comparingState.value,
                bridge.photoOverlayActive,
            )) {
            return@pointerInput
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val canceledBeforeHold = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent()
                    val pointer = event.changes.firstOrNull { it.id == down.id }
                    val moved = pointer?.let { (it.position - down.position).getDistance() > viewConfiguration.touchSlop } ?: true
                    val another = event.changes.any { it.id != down.id && it.pressed }
                    if (pointer?.pressed != true || moved || another || event.changes.any { it.isConsumed }) {
                        return@withTimeoutOrNull true
                    }
                }
                false
            }
            if (canceledBeforeHold == null) {
                bridge.holdingBeforeAfterState.value = true
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                        val moved = (pointer.position - down.position).getDistance() > viewConfiguration.touchSlop
                        val another = event.changes.any { it.id != down.id && it.pressed }
                        if (!pointer.pressed || moved || another || event.changes.any { it.isConsumed }) break
                    }
                } finally {
                    bridge.holdingBeforeAfterState.value = false
                }
            }
        }
    }

/** キャンバス上の各種ペイント・スポイト・リキッド・パンズーム等のジェスチャ入力修飾子。 */
private fun Modifier.photoCanvasGesturePointer(bridge: PhotoWorkspaceUiBridge, bitmap: Bitmap): Modifier =
    pointerInput(
        bridge.modeState.value,
        bridge.busyState.value,
        bridge.guidingPhotoState.value,
        bridge.geometryDraftState.value,
        bridge.mixerTargetStartState.value,
        bridge.mixerTargetParameterState.value,
        bridge.placingLensBlurFocusState.value,
        bridge.preferencesState.value.stylusOnlyPainting,
        bridge.liquifyModeState.value,
        bridge.liquifyRadiusRatioState.floatValue,
        bridge.liquifyStrengthState.floatValue,
        bridge.zoomState.floatValue,
        bridge.brushOpacityState.floatValue,
        bridge.brushSmartScaleState.value,
    ) {
        if (bridge.busyState.value) return@pointerInput
        fun stylusAllowed(type: PointerType): Boolean =
            !bridge.preferencesState.value.stylusOnlyPainting || type == PointerType.Stylus || type == PointerType.Eraser
        val mode = bridge.modeState.value
        val document = bridge.documentState.value
        val source = bridge.sourceState.value

        if (bridge.placingLensBlurFocusState.value) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                fun updateFocus(position: Offset) {
                    val point = photoSourcePoint(PhotoPoint((position.x / size.width).coerceIn(0f, 1f), (position.y / size.height).coerceIn(0f, 1f)), document, bitmap.width.toFloat() / bitmap.height)
                    val nextBlur = bridge.lensBlurDraftState.value.copy(focusX = point.x, focusY = point.y)
                    bridge.lensBlurDraftState.value = nextBlur
                    if (bridge.isLightdeskOnly && bridge.lightdeskEditSubState.value == LightdeskEditSubTab.Blur) {
                        bridge.previewDocumentState.value = document.copy(lensBlur = nextBlur)
                    }
                }
                updateFocus(down.position)
                while (true) {
                    val event = awaitPointerEvent()
                    val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                    updateFocus(pointer.position)
                    pointer.consume()
                    if (!pointer.pressed) { bridge.placingLensBlurFocusState.value = false; break }
                }
            }
            return@pointerInput
        }
        if (bridge.guidingPhotoState.value && bridge.geometryDraftState.value != null) {
            val guideDocument = bridge.geometryDraftState.value ?: return@pointerInput
            val aspect = bitmap.width.toFloat() / bitmap.height
            var start: PhotoPoint? = null
            var end: PhotoPoint? = null
            fun basePoint(offset: Offset): PhotoPoint =
                photoGuideBasePoint(PhotoPoint((offset.x / size.width).coerceIn(0f, 1f), (offset.y / size.height).coerceIn(0f, 1f)), guideDocument, aspect)
            fun line(to: PhotoPoint): PhotoGuidedLine? {
                val from = start ?: return null
                if (hypot((to.x - from.x) * bitmap.width, (to.y - from.y) * bitmap.height) < 3f) return null
                val axis = if (abs(to.x - from.x) * bitmap.width >= abs(to.y - from.y) * bitmap.height) PhotoGuideAxis.Horizontal else PhotoGuideAxis.Vertical
                return PhotoGuidedLine(from, to, axis)
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                val downPosition = down.position
                down.consume()
                start = null; end = null; bridge.liveGuideState.value = null
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.any { it.id != down.id && it.pressed }) {
                        start = null; end = null; bridge.liveGuideState.value = null; bridge.guideMessageState.value = null
                        break
                    }
                    val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                    val position = pointer.position
                    if ((position - downPosition).getDistance() >= 3.dp.toPx()) {
                        if (start == null) { start = basePoint(downPosition); bridge.guideMessageState.value = "ガイド線を描画中" }
                        end = basePoint(position)
                        bridge.liveGuideState.value = end?.let(::line)
                    }
                    pointer.consume()
                    if (!pointer.pressed) {
                        val candidate = end?.let(::line)
                        if (candidate != null && guideDocument.guidedLines.size < 4) bridge.replacePhotoGuides(guideDocument.guidedLines + candidate, aspect)
                        else if (guideDocument.guidedLines.size >= 4) bridge.guideMessageState.value = "ガイド線は4本までです"
                        else if (start != null) bridge.guideMessageState.value = "線を長く描いてください"
                        else bridge.guideMessageState.value = null
                        start = null; end = null; bridge.liveGuideState.value = null
                        break
                    }
                }
            }
            return@pointerInput
        }
        val inputMode = mode
        if (mode == PhotoMode.View) {
            detectTransformGestures { _, offset, scale, _ ->
                val nextZoom = (bridge.zoomState.floatValue * scale).coerceIn(1f, 4f)
                bridge.zoomState.floatValue = nextZoom
                bridge.panState.value = if (nextZoom == 1f) Offset.Zero else (bridge.panState.value + offset).let {
                    Offset(
                        it.x.coerceIn(-size.width * (nextZoom - 1) / 2, size.width * (nextZoom - 1) / 2),
                        it.y.coerceIn(-size.height * (nextZoom - 1) / 2, size.height * (nextZoom - 1) / 2),
                    )
                }
            }
        } else if (mode == PhotoMode.ColorMix) {
            val initial = bridge.mixerTargetStartState.value ?: return@pointerInput
            val parameter = bridge.mixerTargetParameterState.value
            awaitEachGesture {
                val down = awaitFirstDown()
                val origin = down.position
                val sampled = PhotoColorValue.fromArgb(
                    bitmap.getPixel(photoPixelIndex(origin.x / size.width, bitmap.width), photoPixelIndex(origin.y / size.height, bitmap.height)),
                )
                val targetHue = sampled.hue.takeIf { sampled.saturation > .015f }
                val gestureStart = bridge.mixerTargetDraftState.value ?: initial
                var dragAxis: PhotoMixerDragAxis? = null
                bridge.mixerTargetMessageState.value = if (targetHue == null) "色がある位置を選択" else "${parameter.label}をドラッグ"
                bridge.liveState.value = listOf(PhotoPoint((origin.x / size.width).coerceIn(0f, 1f), (origin.y / size.height).coerceIn(0f, 1f)))
                down.consume()
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.id != down.id && it.pressed }) break
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                        val position = pointer.position
                        val offset = position - origin
                        if (dragAxis == null && offset.getDistance() >= viewConfiguration.touchSlop) {
                            dragAxis = if (abs(offset.x) >= abs(offset.y)) PhotoMixerDragAxis.Horizontal else PhotoMixerDragAxis.Vertical
                        }
                        val point = PhotoPoint((position.x / size.width).coerceIn(0f, 1f), (position.y / size.height).coerceIn(0f, 1f))
                        bridge.liveState.value = listOf(point)
                        dragAxis?.let { axis ->
                            pointer.consume()
                            targetHue?.let { hue ->
                                val delta = photoColorMixerTargetDelta(offset.x, offset.y, axis, size.width.toFloat(), size.height.toFloat())
                                val adjusted = gestureStart.copy(mixer = gestureStart.mixer.adjustAtHue(hue, parameter, delta))
                                bridge.mixerTargetDraftState.value = adjusted
                                val sign = if (delta >= 0f) "+" else ""
                                bridge.mixerTargetMessageState.value = "${parameter.label} $sign${(delta * 100).roundToInt()}"
                                bridge.previewDocumentState.value = document.withPhotoRegionalAdjustments(bridge.targetState.value, adjusted)
                            }
                        }
                        if (!pointer.pressed) break
                    }
                } finally {
                    bridge.liveState.value = emptyList()
                }
            }
        } else if (mode == PhotoMode.Eyedropper) {
            detectTapGestures { offset ->
                bridge.brushColorState.intValue = bitmap.getPixel(
                    photoPixelIndex(offset.x / size.width, bitmap.width),
                    photoPixelIndex(offset.y / size.height, bitmap.height),
                )
                bridge.selectMode(PhotoMode.Paint)
            }
        } else if (mode == PhotoMode.CloneSource) {
            detectTapGestures { offset ->
                bridge.cloneSourceState.value = photoSourcePoint(PhotoPoint((offset.x / size.width).coerceIn(0f, 1f), (offset.y / size.height).coerceIn(0f, 1f)), document, source?.let { it.width.toFloat() / it.height } ?: 1f)
                bridge.cloneOffsetState.value = null
                bridge.cloneCursorState.value = null
                bridge.selectMode(PhotoMode.Clone)
            }
        } else if (mode == PhotoMode.Liquify) {
            val aspect = source?.let { it.width.toFloat() / it.height } ?: 1f
            fun normPoint(offset: Offset) = PhotoPoint((offset.x / size.width).coerceIn(0f, 1f), (offset.y / size.height).coerceIn(0f, 1f))
            awaitEachGesture {
                val down = awaitFirstDown()
                if (!stylusAllowed(down.type)) return@awaitEachGesture
                val snapshotBefore = bridge.liquifyDraftState.value ?: document
                var workingDoc = snapshotBefore
                var lastDisp = normPoint(down.position)
                var lastSrc = photoSourcePoint(lastDisp, document, aspect)
                bridge.liveState.value = listOf(lastDisp)
                var strokeAdded = false
                fun appendAction(action: PhotoLiquifyBrushAction) {
                    if (workingDoc.liquifyStrokes.size >= 512) return
                    if (!strokeAdded) {
                        bridge.liquifyUndoStack.add(snapshotBefore)
                        if (bridge.liquifyUndoStack.size > 40) bridge.liquifyUndoStack.removeAt(0)
                        strokeAdded = true
                    }
                    workingDoc = workingDoc.copy(liquifyStrokes = workingDoc.liquifyStrokes + action)
                    bridge.liquifyDraftState.value = workingDoc
                    bridge.previewDocumentState.value = workingDoc
                }
                val liqMode = bridge.liquifyModeState.value
                val liqRadius = bridge.liquifyRadiusRatioState.floatValue
                val liqStrength = bridge.liquifyStrengthState.floatValue
                if (liqMode != PhotoLiquifyMode.Push) {
                    appendAction(PhotoLiquifyBrushAction(liqMode, lastSrc.x, lastSrc.y, liqRadius, liqStrength))
                }
                down.consume()
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.id != down.id && it.pressed }) break
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                        val curDisp = normPoint(pointer.position)
                        bridge.liveState.value = listOf(curDisp)
                        val curSrc = photoSourcePoint(curDisp, document, aspect)
                        val dist = hypot(curSrc.x - lastSrc.x, curSrc.y - lastSrc.y)
                        if (dist >= 0.012f) {
                            if (liqMode == PhotoLiquifyMode.Push) {
                                appendAction(PhotoLiquifyBrushAction(PhotoLiquifyMode.Push, lastSrc.x, lastSrc.y, liqRadius, liqStrength, curSrc.x, curSrc.y))
                            } else {
                                appendAction(PhotoLiquifyBrushAction(liqMode, curSrc.x, curSrc.y, liqRadius, liqStrength))
                            }
                            lastDisp = curDisp
                            lastSrc = curSrc
                        }
                        pointer.consume()
                        if (!pointer.pressed) break
                    }
                } finally {
                    bridge.liveState.value = emptyList()
                }
            }
        } else {
            fun point(offset: Offset) = PhotoPoint((offset.x / size.width).coerceIn(0f, 1f), (offset.y / size.height).coerceIn(0f, 1f))
            awaitEachGesture {
                val down = awaitFirstDown()
                val isBrushMode = mode in setOf(PhotoMode.Paint, PhotoMode.Erase, PhotoMode.Clone, PhotoMode.SpotHeal, PhotoMode.Lighten, PhotoMode.Darken)
                if (isBrushMode && !stylusAllowed(down.type)) return@awaitEachGesture
                val downPos = down.position
                var dragging = false
                var canceled = false
                val points = mutableListOf(point(downPos))
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.id != down.id && it.pressed }) { canceled = true; break }
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (pointer.isConsumed) { canceled = true; break }
                        if (!dragging && (pointer.position - downPos).getDistance() > viewConfiguration.touchSlop) {
                            dragging = true
                            bridge.liveState.value = points.toList()
                        }
                        if (dragging) {
                            pointer.consume()
                            if (mode == PhotoMode.Clone && points.size >= 2048) {
                                val thinned = points.filterIndexed { index, _ -> index % 2 == 0 }
                                points.clear(); points.addAll(thinned)
                            }
                            if (points.size < 2048) points.add(point(pointer.position))
                            bridge.liveState.value = points.toList()
                        }
                        if (!pointer.pressed) {
                            if (!dragging && isBrushMode) {
                                val tapPoint = photoSourcePoint(point(downPos), document, source?.let { it.width.toFloat() / it.height } ?: 1f)
                                when (mode) {
                                    PhotoMode.Clone -> bridge.cloneStroke(listOf(tapPoint))
                                    PhotoMode.SpotHeal -> bridge.draftSpotHealing(listOf(tapPoint))
                                    PhotoMode.Lighten, PhotoMode.Darken -> bridge.retouchStroke(listOf(tapPoint))
                                    else -> {
                                        val strokeWidth = bridge.brushSizeState.floatValue * min(document.crop.right - document.crop.left, document.crop.bottom - document.crop.top) / photoStraightenScale(document, source?.let { it.width.toFloat() / it.height } ?: 1f) / bridge.brushScaleDivisor()
                                        bridge.commit(document.appendSelectedStroke(PhotoStroke(listOf(tapPoint), strokeWidth, bridge.brushColorState.intValue, mode == PhotoMode.Erase, opacity = if (mode == PhotoMode.Erase) 1f else bridge.brushOpacityState.floatValue, hardness = bridge.brushHardnessState.floatValue, roundness = bridge.brushRoundnessState.floatValue, angle = bridge.brushAngleState.floatValue)))
                                    }
                                }
                            }
                            break
                        }
                    }
                    if (!canceled && dragging && points.isNotEmpty() && mode == inputMode) {
                        val mapped = points.map { photoSourcePoint(it, document, source?.let { value -> value.width.toFloat() / value.height } ?: 1f) }
                        if (mode == PhotoMode.Clone) bridge.cloneStroke(mapped)
                        else if (mode == PhotoMode.SpotHeal) bridge.draftSpotHealing(mapped)
                        else if (mode == PhotoMode.Lighten || mode == PhotoMode.Darken) bridge.retouchStroke(mapped)
                        else if (mode == PhotoMode.Paint || mode == PhotoMode.Erase) {
                            val strokeWidth = bridge.brushSizeState.floatValue * min(document.crop.right - document.crop.left, document.crop.bottom - document.crop.top) / photoStraightenScale(document, source?.let { it.width.toFloat() / it.height } ?: 1f) / bridge.brushScaleDivisor()
                            bridge.commit(document.appendSelectedStroke(PhotoStroke(mapped, strokeWidth, bridge.brushColorState.intValue, mode == PhotoMode.Erase, opacity = if (mode == PhotoMode.Erase) 1f else bridge.brushOpacityState.floatValue, hardness = bridge.brushHardnessState.floatValue, roundness = bridge.brushRoundnessState.floatValue, angle = bridge.brushAngleState.floatValue)))
                        } else if (mapped.size > 1) {
                            val a = mapped.first(); val b = mapped.last()
                            val region = PhotoRegion(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
                            if (region.right - region.left > .01f && region.bottom - region.top > .01f) {
                                if (mode == PhotoMode.Crop) bridge.commit(document.copy(crop = region))
                                else {
                                    bridge.commit(document.copy(selection = region, selectionMask = null))
                                    bridge.finishMask(bridge.pendingMaskState.value ?: PhotoMaskAction.Subject)
                                    bridge.pendingMaskState.value = null
                                }
                            }
                            bridge.selectMode(PhotoMode.View)
                        }
                    }
                } finally {
                    bridge.liveState.value = emptyList()
                }
            }
        }
    }

/** キャンバス上にガイド線・グリッド・スナップ線・ブラシストロークを描画する。 */
@Composable
private fun PhotoCanvasOverlayDrawing(bridge: PhotoWorkspaceUiBridge) {
    val geometryDraft by bridge.geometryDraftState
    val guidingPhoto by bridge.guidingPhotoState
    val liveGuide by bridge.liveGuideState
    val source by bridge.sourceState
    val document by bridge.documentState
    val mode by bridge.modeState
    val cloneSource by bridge.cloneSourceState
    val cloneOffset by bridge.cloneOffsetState
    val cloneCursor by bridge.cloneCursorState
    val live by bridge.liveState
    val showGeometryGrid by bridge.showGeometryGridState
    val snapGeometryToGuides by bridge.snapGeometryToGuidesState
    val preferencesState by bridge.preferencesState
    val liquifyRadiusRatio by bridge.liquifyRadiusRatioState
    val brushColor by bridge.brushColorState
    val brushOpacity by bridge.brushOpacityState
    val brushSize by bridge.brushSizeState

    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        val guideDocument = geometryDraft
        if (guideDocument != null && (guidingPhoto || guideDocument.guidedLines.isNotEmpty())) {
            val aspect = source?.let { it.width.toFloat() / it.height } ?: 1f
            val plane = effectivePhotoGuidedWarp(guideDocument, photoGeometryOutputAspect(guideDocument, aspect))?.unitPlane()
            (guideDocument.guidedLines + listOfNotNull(liveGuide)).forEach { guide ->
                val start = plane?.point(guide.start) ?: guide.start
                val end = plane?.point(guide.end) ?: guide.end
                val from = Offset(start.x * size.width, start.y * size.height)
                val to = Offset(end.x * size.width, end.y * size.height)
                drawLine(Color(0xFF61E8FF), from, to, 3.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(Color.White, 5.dp.toPx(), from)
                drawCircle(Color.White, 5.dp.toPx(), to)
            }
        }
        if ((mode == PhotoMode.Clone || mode == PhotoMode.CloneSource) && cloneSource != null) {
            val aspect = source?.let { it.width.toFloat() / it.height } ?: 1f
            val geometry = PhotoDisplayGeometry(document, aspect)
            val cursor = live.lastOrNull()?.let { photoSourcePoint(it, document, aspect) } ?: cloneCursor
            val delta = cloneOffset ?: live.firstOrNull()?.let { val start = photoSourcePoint(it, document, aspect); PhotoPoint(start.x - cloneSource!!.x, start.y - cloneSource!!.y) }
            val sample = if (cursor != null && delta != null) PhotoPoint(cursor.x - delta.x, cursor.y - delta.y) else cloneSource!!
            val location = geometry.display(sample)
            val center = Offset(location.x * size.width, location.y * size.height)
            drawCircle(Color.Black, 8.dp.toPx(), center, style = Stroke(3.dp.toPx()))
            drawCircle(Color.White, 8.dp.toPx(), center, style = Stroke(1.dp.toPx()))
            drawLine(Color.White, center - Offset(11.dp.toPx(), 0f), center + Offset(11.dp.toPx(), 0f), 1.dp.toPx())
            drawLine(Color.White, center - Offset(0f, 11.dp.toPx()), center + Offset(0f, 11.dp.toPx()), 1.dp.toPx())
        }
        if ((guideDocument != null && showGeometryGrid) || (guideDocument == null && preferencesState.showGridOverlay)) {
            for (index in 1..2) {
                val x = size.width * index / 3
                val y = size.height * index / 3
                val alpha = if (guideDocument != null) .6f else .28f
                drawLine(Color.White.copy(alpha = alpha), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                drawLine(Color.White.copy(alpha = alpha), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
        }
        if (guideDocument != null && snapGeometryToGuides) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val snappedCenterColor = if (abs(guideDocument.straighten) < 0.01f) Color(0xFF61E8FF).copy(alpha = 0.75f) else Color.White.copy(alpha = 0.25f)
            drawLine(snappedCenterColor, Offset(cx, 0f), Offset(cx, size.height), 1.dp.toPx())
            drawLine(snappedCenterColor, Offset(0f, cy), Offset(size.width, cy), 1.dp.toPx())
        }
        if (live.isNotEmpty()) {
            val a = live.first(); val b = live.last()
            if (mode == PhotoMode.Liquify) {
                val center = Offset(b.x * size.width, b.y * size.height)
                drawCircle(Color(0xFF61E8FF).copy(alpha = 0.85f), liquifyRadiusRatio * size.minDimension, center, style = Stroke(2.dp.toPx()))
            } else if (mode == PhotoMode.ColorMix) {
                val center = Offset(b.x * size.width, b.y * size.height)
                drawCircle(Color.Black.copy(alpha = .7f), 13.dp.toPx(), center, style = Stroke(4.dp.toPx()))
                drawCircle(Color.White, 11.dp.toPx(), center, style = Stroke(2.dp.toPx()))
                drawLine(Color.White, center - Offset(18.dp.toPx(), 0f), center + Offset(18.dp.toPx(), 0f), 1.dp.toPx())
                drawLine(Color.White, center - Offset(0f, 18.dp.toPx()), center + Offset(0f, 18.dp.toPx()), 1.dp.toPx())
            } else if (mode == PhotoMode.Crop || mode == PhotoMode.Select) {
                drawRect(
                    Color(0xFF8097FF),
                    Offset(min(a.x, b.x) * size.width, min(a.y, b.y) * size.height),
                    androidx.compose.ui.geometry.Size(abs(a.x - b.x) * size.width, abs(a.y - b.y) * size.height),
                    style = Stroke(2.dp.toPx()),
                )
            } else {
                val path = Path().apply { moveTo(a.x * size.width, a.y * size.height); live.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) } }
                drawPath(
                    path,
                    if (mode == PhotoMode.Clone) Color.Cyan.copy(alpha = .4f) else if (mode == PhotoMode.Erase) Color.White.copy(alpha = .4f) else Color(brushColor).copy(alpha = brushOpacity),
                    style = Stroke(brushSize * size.minDimension / bridge.brushScaleDivisor(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

/** キャンバス右上の RGB ヒストグラムとクリッピング警告バッジ。 */
@Composable
private fun BoxScope.PhotoHistogramOverlayBadge(stats: PhotoHistogramStats) {
    Row(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .editorGlass(14)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("photo-histogram-overlay"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(if (stats.shadowClippedFraction > 0.005f) Color(0xFF3B82F6) else Color.White.copy(alpha = 0.2f)),
        )
        Canvas(Modifier.width(76.dp).height(26.dp)) {
            fun buildChannelPath(values: FloatArray): Path = Path().apply {
                moveTo(0f, size.height)
                val last = (values.size - 1).coerceAtLeast(1)
                for (i in values.indices) {
                    val x = size.width * i / last
                    val y = size.height * (1f - values[i].coerceIn(0f, 1f))
                    lineTo(x, y)
                }
                lineTo(size.width, size.height)
                close()
            }
            drawPath(buildChannelPath(stats.red), Color(0x66FF5252))
            drawPath(buildChannelPath(stats.green), Color(0x664ADE80))
            drawPath(buildChannelPath(stats.blue), Color(0x6660A5FA))
            drawPath(buildChannelPath(stats.luma), Color.White.copy(alpha = 0.35f))
        }
        Box(
            Modifier
                .size(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(if (stats.highlightClippedFraction > 0.005f) Color(0xFFFF3B30) else Color.White.copy(alpha = 0.2f)),
        )
    }
}

/** 顔リキッド・ジオメトリ・ツールシート等のインライン展開オーバーレイ群。 */
@Composable
private fun PhotoWorkspaceInlineOverlays(bridge: PhotoWorkspaceUiBridge) {
    val source by bridge.sourceState
    val document by bridge.documentState
    val mask by bridge.maskState
    val busy by bridge.busyState
    var faceEditing by bridge.faceEditingState
    var faceDraft by bridge.faceDraftState
    var previewDocument by bridge.previewDocumentState
    var geometryDraft by bridge.geometryDraftState
    var cropFrameEditing by bridge.cropFrameEditingState
    var guidingPhoto by bridge.guidingPhotoState
    var liveGuide by bridge.liveGuideState
    var guideMessage by bridge.guideMessageState
    var showGeometryGrid by bridge.showGeometryGridState
    var snapGeometryToGuides by bridge.snapGeometryToGuidesState
    var photoExportOptions by bridge.photoExportOptionsState
    val sheet by bridge.sheetState

    if (faceEditing && source != null) {
        PhotoFaceLiquifySheet(
            source = source!!,
            initial = faceDraft,
            onChange = { next ->
                faceDraft = next
                previewDocument = document.copy(faceLiquify = next)
            },
            onCancel = {
                previewDocument = null
                faceEditing = false
            },
            onApply = {
                bridge.commit(document.copy(faceLiquify = faceDraft))
                previewDocument = null
                faceEditing = false
            },
        )
    }
    geometryDraft?.let { draft ->
        if (cropFrameEditing && source != null) {
            PhotoCropFrameEditor(
                source!!, draft, mask,
                { cropFrameEditing = false },
                { region ->
                    geometryDraft = draft.copy(crop = region, guidedLines = emptyList(), guidedWarp = null, constrainCrop = false)
                    previewDocument = geometryDraft
                    cropFrameEditing = false
                },
            )
        } else if (!guidingPhoto) {
            PhotoGeometrySheet(
                draft,
                source?.let { it.width.toFloat() / it.height } ?: 1f,
                { next ->
                    val changedBase = next.crop != draft.crop || next.straighten != draft.straighten || next.rotation != draft.rotation || next.mirror != draft.mirror || next.flip != draft.flip
                    val value = if (changedBase) next.copy(guidedLines = emptyList(), guidedWarp = null, constrainCrop = false) else next
                    geometryDraft = value
                    previewDocument = value
                    if (changedBase) guideMessage = null
                },
                { guidingPhoto = false; liveGuide = null; geometryDraft = null; previewDocument = null; guideMessage = null },
                { guidingPhoto = false; liveGuide = null; bridge.commit(draft); geometryDraft = null; previewDocument = null; guideMessage = null },
                {
                    guidingPhoto = false; liveGuide = null
                    val base = draft.copy(guidedLines = emptyList(), guidedWarp = null, constrainCrop = false)
                    geometryDraft = base; previewDocument = base
                    if (source != null) cropFrameEditing = true
                },
                { bridge.autoStraighten() }, !busy && source != null, guidingPhoto,
                { guidingPhoto = true; guideMessage = if (draft.guidedLines.size == 1) "あと1本" else null },
                { index -> bridge.replacePhotoGuides(draft.guidedLines.filterIndexed { current, _ -> current != index }, source?.let { it.width.toFloat() / it.height } ?: 1f) },
                { val cleared = draft.copy(guidedLines = emptyList(), guidedWarp = null, constrainCrop = false); geometryDraft = cleared; previewDocument = cleared; guideMessage = null },
                showGrid = showGeometryGrid,
                onToggleGrid = { showGeometryGrid = !showGeometryGrid },
                snapToGuides = snapGeometryToGuides,
                onToggleSnap = { snapGeometryToGuides = !snapGeometryToGuides },
                onSelectCanvasPreset = { preset ->
                    val targetSide = maxOf(preset.width, preset.height).coerceIn(PhotoExportOptions.LONG_SIDE_RANGE)
                    photoExportOptions = photoExportOptions.copy(longSide = targetSide)
                },
            )
        }
    }
    sheet?.let { active -> PhotoActiveToolSheet(active = active, bridge = bridge) }
}

/** 写真情報・バージョン・色選択・WB 採取等のモーダルシート群。 */
@Composable
private fun PhotoWorkspaceModalOverlays(bridge: PhotoWorkspaceUiBridge) {
    val file = bridge.file
    val source by bridge.sourceState
    val document by bridge.documentState
    val rendered by bridge.renderedState
    val renderedRequest by bridge.renderedRequestState
    var photoInfoPanel by bridge.photoInfoPanelState
    var photoVersionsPanel by bridge.photoVersionsPanelState
    var comparing by bridge.comparingState
    var colorRequest by bridge.colorRequestState
    var whiteBalancePicker by bridge.whiteBalancePickerState

    if (photoInfoPanel) {
        var editedLocation by remember(file.uri, photoInfoPanel) { mutableStateOf<Triple<String, Double?, Double?>?>(null) }
        PhotoInfoSheet(
            file,
            source?.width ?: file.widthPixels,
            source?.height ?: file.heightPixels,
            document,
            onDocumentChange = { value ->
                val mergedMeta = editedLocation?.let { (locName, lat, lon) ->
                    (value.metadata ?: PhotoMetadata()).copy(locationName = locName, latitude = lat, longitude = lon)
                } ?: value.metadata
                bridge.commit(value.copy(metadata = mergedMeta))
            },
            onDismissRequest = { photoInfoPanel = false },
            onLocationChange = { locationName, latitude, longitude ->
                editedLocation = Triple(locationName, latitude, longitude)
            },
        )
    }
    if (photoVersionsPanel) {
        PhotoVersionsSheet(
            document,
            onDocumentChange = { value, preserveRegions -> bridge.commit(value, preserveRegions) },
            onAutomaticVersionsChange = bridge::persistAutomaticVersions,
            onShowOriginal = { bridge.selectMode(PhotoMode.View); comparing = true },
            onShowCurrent = { bridge.selectMode(PhotoMode.View); comparing = false },
            onDismissRequest = { photoVersionsPanel = false },
        )
    }
    PhotoLayerTransformAndMaskOverlays(bridge)
    colorRequest?.let { request ->
        PhotoColorPicker(
            if (bridge.showingOriginal) source else if (renderedRequest == bridge.renderRequest) rendered else null,
            request.color,
            onCancel = { colorRequest = null },
            onApply = { request.apply(it); colorRequest = null },
        )
    }
    whiteBalancePicker?.let { request ->
        PhotoWhiteBalancePicker(
            request.image,
            onCancel = { whiteBalancePicker = null },
            onApply = { sample -> request.apply(sample); whiteBalancePicker = null },
        )
    }
}

/** レイヤー変形・選択範囲・グラデーションマスク・ブラシマスク等の個別エディタ。 */
@Composable
private fun PhotoLayerTransformAndMaskOverlays(bridge: PhotoWorkspaceUiBridge) {
    val source by bridge.sourceState
    val document by bridge.documentState
    val rendered by bridge.renderedState
    var mask by bridge.maskState
    var layerSession by bridge.layerSessionState
    var comparing by bridge.comparingState
    var previewDocument by bridge.previewDocumentState
    var sheet by bridge.sheetState
    var transformStrokeId by bridge.transformStrokeIdState
    var transformTextId by bridge.transformTextIdState
    var transformLayerId by bridge.transformLayerIdState
    var transformGroupId by bridge.transformGroupIdState
    var selectionPanel by bridge.selectionPanelState
    var pendingMask by bridge.pendingMaskState
    var selectionPreviewMode by bridge.selectionPreviewModeState
    var editingGradientKind by bridge.editingGradientKindState
    var editingLinearMaskId by bridge.editingLinearMaskIdState
    var editingRadialMaskId by bridge.editingRadialMaskIdState
    val snapGeometryToGuides by bridge.snapGeometryToGuidesState
    var maskBrushKey by bridge.maskBrushKeyState
    var polygonMaskKey by bridge.polygonMaskKeyState
    var maskFrameKey by bridge.maskFrameKeyState
    var maskSetKey by bridge.maskSetKeyState

    transformStrokeId?.let { id ->
        val draft = layerSession ?: document
        val layer = draft.strokes.firstOrNull { it.id == id }
        val original = source
        if (layer != null && original != null) {
            PhotoStrokeTransformEditor(original, draft, layer, mask, onCancel = { transformStrokeId = null }, onApply = { value -> layerSession = draft.updateLayer(PhotoLayer.Stroke(value)); transformStrokeId = null })
        }
    }
    transformTextId?.let { id ->
        val draft = layerSession ?: document
        val layer = draft.texts.firstOrNull { it.id == id }
        val original = source
        if (layer != null && original != null) {
            PhotoTextTransformEditor(original, draft, layer, mask, onCancel = { transformTextId = null }, onApply = { value -> layerSession = draft.updateLayer(PhotoLayer.Text(value)); transformTextId = null })
        }
    }
    transformLayerId?.let { id ->
        val draft = layerSession ?: document
        val layer = draft.imageLayers.firstOrNull { it.id == id }
        val original = source
        if (layer != null && original != null) {
            PhotoLayerTransformEditor(original, draft, layer, mask, onCancel = { transformLayerId = null }, onApply = { value -> layerSession = draft.updateLayer(PhotoLayer.Image(value)); transformLayerId = null })
        }
    }
    transformGroupId?.let { id ->
        val draft = layerSession ?: document
        val layer = draft.groups.firstOrNull { it.id == id }
        val original = source
        if (layer != null && original != null) {
            PhotoGroupTransformEditor(
                original, draft, layer, mask,
                onCancel = { transformGroupId = null },
                onApply = { value ->
                    val aspect = original.width.toFloat() / original.height
                    layerSession = draft.withGroupTransform("group:${layer.id}", value, aspect)
                    transformGroupId = null
                },
            )
        }
    }
    if (selectionPanel) {
        source?.let { original ->
            PhotoSelectionSheet(
                original, document, mask,
                onDraft = { value -> comparing = false; previewDocument = document.copy(selection = null, selectionMask = value) },
                onCancel = { selectionPanel = false; previewDocument = null },
                onApply = { value ->
                    selectionPanel = false; previewDocument = null
                    bridge.commit(document.copy(selection = null, selectionMask = value))
                    bridge.selectMode(PhotoMode.View)
                    bridge.finishMask(pendingMask ?: PhotoMaskAction.Subject)
                    pendingMask = null
                },
                subjectMaskProvider = { image -> bridge.maskProvider?.invoke(image) ?: bridge.engine.subjectMask(image) },
                onSubjectMaskReady = { value -> mask = value },
                initialPreviewMode = selectionPreviewMode,
                onPreviewModeChange = { selectionPreviewMode = it },
            )
        }
    }
    editingGradientKind?.let { kind ->
        source?.let { original ->
            val initialLinear = document.linearMasks.firstOrNull { it.id == editingLinearMaskId }
                ?: PhotoLinearGradientMask(id = editingLinearMaskId ?: UUID.randomUUID().toString(), name = "線形 ${document.linearMasks.size + 1}")
            val initialRadial = document.radialMasks.firstOrNull { it.id == editingRadialMaskId }
                ?: PhotoRadialGradientMask(id = editingRadialMaskId ?: UUID.randomUUID().toString(), name = "円形 ${document.radialMasks.size + 1}")
            PhotoGradientMaskEditor(
                source = rendered ?: original,
                initialKind = kind,
                initialLinearMask = initialLinear,
                initialRadialMask = initialRadial,
                snapToGuides = snapGeometryToGuides,
                onCancel = {
                    editingGradientKind = null; editingLinearMaskId = null; editingRadialMaskId = null
                    if (!bridge.isLightdeskOnly) sheet = PhotoSheet.GradientMask
                },
                onApplyLinear = { updated ->
                    val exists = document.linearMasks.any { it.id == updated.id }
                    val nextList = if (exists) document.linearMasks.map { if (it.id == updated.id) updated else it } else document.linearMasks + updated
                    bridge.commit(document.copy(linearMasks = nextList))
                    editingGradientKind = null; editingLinearMaskId = null; editingRadialMaskId = null
                    if (!bridge.isLightdeskOnly) sheet = PhotoSheet.GradientMask
                },
                onApplyRadial = { updated ->
                    val exists = document.radialMasks.any { it.id == updated.id }
                    val nextList = if (exists) document.radialMasks.map { if (it.id == updated.id) updated else it } else document.radialMasks + updated
                    bridge.commit(document.copy(radialMasks = nextList))
                    editingGradientKind = null; editingLinearMaskId = null; editingRadialMaskId = null
                    if (!bridge.isLightdeskOnly) sheet = PhotoSheet.GradientMask
                },
            )
        }
    }
    maskBrushKey?.let { key ->
        val draft = layerSession ?: document
        val layer = draft.layers().firstOrNull { it.key == key }
        val original = source
        if (layer != null && original != null) PhotoMaskBrushEditor(original, draft, layer, mask, onCancel = { maskBrushKey = null }, onApply = { value -> layerSession = draft.setLayerMask(key, value); maskBrushKey = null })
    }
    polygonMaskKey?.let { key ->
        val draft = layerSession ?: document
        val layer = draft.layers().firstOrNull { it.key == key }
        val original = source
        if (layer != null && original != null) PhotoPolygonMaskEditor(original, draft, layer, mask, onCancel = { polygonMaskKey = null }, onApply = { value -> layerSession = draft.setLayerMask(key, value); polygonMaskKey = null })
    }
    maskFrameKey?.let { key ->
        val draft = layerSession ?: document
        val layer = draft.layers().firstOrNull { it.key == key }
        val original = source
        if (layer != null && original != null) PhotoMaskFrameEditor(original, draft, layer, mask, onCancel = { maskFrameKey = null }, onApply = { value -> layerSession = draft.setLayerMask(key, value); maskFrameKey = null })
    }
    maskSetKey?.let { key ->
        val draft = layerSession ?: document
        val layer = draft.layers().firstOrNull { it.key == key }
        val original = source
        if (layer != null && original != null) PhotoMaskSetEditor(original, draft, layer, mask, onCancel = { maskSetKey = null }, onApply = { value -> layerSession = draft.setLayerMask(key, value); maskSetKey = null })
    }
}

/** 設定シートの項目群を描画する。 */
@Composable
private fun PhotoPreferencesSheetContent(
    preferences: PhotoPreferences,
    onPreferencesChange: (PhotoPreferences) -> Unit,
) {
    val context = LocalContext.current
    val prefPresetStore = remember { PhotoPresetStore(context) }
    var prefPresets by remember { mutableStateOf<List<PhotoPreset>>(emptyList()) }
    LaunchedEffect(Unit) { prefPresets = prefPresetStore.load() + PhotoBuiltInPresets.all }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("編集を自動保存")
        Switch(preferences.autoSaveEdits, { onPreferencesChange(preferences.copy(autoSaveEdits = it)) }, modifier = Modifier.testTag("photo-pref-autosave"))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("部分互換プリセットを隠す")
        Switch(preferences.hidePartiallyCompatiblePresets, { onPreferencesChange(preferences.copy(hidePartiallyCompatiblePresets = it)) }, modifier = Modifier.testTag("photo-pref-hide-partial-presets"))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("端末写真を自動追加")
        Switch(preferences.autoAddPhotos, { onPreferencesChange(preferences.copy(autoAddPhotos = it)) }, modifier = Modifier.testTag("photo-pref-autoadd"))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("画像グリッド表示")
        Switch(preferences.showGridOverlay, { onPreferencesChange(preferences.copy(showGridOverlay = it)) }, modifier = Modifier.testTag("photo-pref-grid-overlay"))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("ガイドへスナップ")
        Switch(preferences.snapToGuides, { onPreferencesChange(preferences.copy(snapToGuides = it)) }, modifier = Modifier.testTag("photo-pref-snap-guides"))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("スタイラスペンのみ描画")
        Switch(preferences.stylusOnlyPainting, { onPreferencesChange(preferences.copy(stylusOnlyPainting = it)) }, modifier = Modifier.testTag("photo-pref-stylus-only"))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("ヒストグラム表示")
        Switch(preferences.showHistogram, { onPreferencesChange(preferences.copy(showHistogram = it)) }, modifier = Modifier.testTag("photo-pref-histogram"))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("クリッピング警告")
        Switch(preferences.showClippingWarnings, { onPreferencesChange(preferences.copy(showClippingWarnings = it)) }, modifier = Modifier.testTag("photo-pref-clipping"))
    }
    Text("RAW既定値")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PhotoRawDefaultMode.entries.forEach { modeItem ->
            val label = when (modeItem) {
                PhotoRawDefaultMode.AdobeDefault -> "標準"
                PhotoRawDefaultMode.CameraSettings -> "カメラ設定"
                PhotoRawDefaultMode.Preset -> "プリセット"
            }
            FilterChip(
                selected = preferences.rawDefaultMode == modeItem,
                onClick = { onPreferencesChange(preferences.copy(rawDefaultMode = modeItem)) },
                label = { Text(label) },
                modifier = Modifier.testTag("photo-pref-raw-${modeItem.name}"),
            )
        }
    }
    if (preferences.rawDefaultMode == PhotoRawDefaultMode.Preset && prefPresets.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            prefPresets.forEach { preset ->
                FilterChip(
                    selected = preferences.rawDefaultPresetId == preset.id,
                    onClick = { onPreferencesChange(preferences.copy(rawDefaultPresetId = preset.id)) },
                    label = { Text(preset.name) },
                )
            }
        }
    }
}

/** 部分補正グラデーションマスクの一覧・追加・削除シート内容を描画する。 */
@Composable
private fun PhotoGradientMaskListContent(
    document: PhotoDocument,
    hasSource: Boolean,
    onAddLinear: () -> Unit,
    onAddRadial: () -> Unit,
    onEditLinear: (String) -> Unit,
    onEditRadial: (String) -> Unit,
    onCommit: (PhotoDocument) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onAddLinear,
            enabled = document.linearMasks.size < 16 && hasSource,
            modifier = Modifier.weight(1f).testTag("photo-gradient-add-linear"),
        ) { Text("線形を追加") }
        Button(
            onClick = onAddRadial,
            enabled = document.radialMasks.size < 16 && hasSource,
            modifier = Modifier.weight(1f).testTag("photo-gradient-add-radial"),
        ) { Text("円形を追加") }
    }
    if (document.linearMasks.isEmpty() && document.radialMasks.isEmpty()) {
        Text("マスクはありません", fontSize = 12.sp, color = Color.LightGray)
    }
    document.linearMasks.forEachIndexed { index, lm ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(lm.name, Modifier.weight(1f), maxLines = 1)
            TextButton(onClick = { onEditLinear(lm.id) }, modifier = Modifier.testTag("photo-gradient-linear-edit-$index")) { Text("編集") }
            TextButton(
                onClick = {
                    onCommit(document.copy(linearMasks = document.linearMasks.map { if (it.id == lm.id) it.copy(visible = !it.visible) else it }))
                },
                modifier = Modifier.testTag("photo-gradient-linear-toggle-$index"),
            ) { Text(if (lm.visible) "非表示" else "表示") }
            TextButton(
                onClick = { onCommit(document.copy(linearMasks = document.linearMasks.filterNot { it.id == lm.id })) },
                modifier = Modifier.testTag("photo-gradient-linear-delete-$index"),
            ) { Text("削除") }
        }
    }
    document.radialMasks.forEachIndexed { index, rm ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(rm.name, Modifier.weight(1f), maxLines = 1)
            TextButton(onClick = { onEditRadial(rm.id) }, modifier = Modifier.testTag("photo-gradient-radial-edit-$index")) { Text("編集") }
            TextButton(
                onClick = {
                    onCommit(document.copy(radialMasks = document.radialMasks.map { if (it.id == rm.id) it.copy(visible = !it.visible) else it }))
                },
                modifier = Modifier.testTag("photo-gradient-radial-toggle-$index"),
            ) { Text(if (rm.visible) "非表示" else "表示") }
            TextButton(
                onClick = { onCommit(document.copy(radialMasks = document.radialMasks.filterNot { it.id == rm.id })) },
                modifier = Modifier.testTag("photo-gradient-radial-delete-$index"),
            ) { Text("削除") }
        }
    }
}

private suspend fun readPhotoPresetDng(
    context: android.content.Context,
    uri: android.net.Uri,
    name: String,
): PhotoPreset? = withContext(Dispatchers.IO) {
    if (uri.scheme == "file") {
        return@withContext uri.path?.let { importPresetFromDng(File(it), name) }
    }
    val dng = File.createTempFile("photo-preset-", ".dng", context.cacheDir)
    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            dng.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
            importPresetFromDng(dng, name)
        }
    } finally {
        dng.delete()
    }
}

/** プリセット管理・DNG取込・組み込みプリセット一覧を描画する。 */
@Composable
private fun PhotoPresetSheetContent(
    file: ReferencedFile,
    canUseCurrentAdjustments: Boolean,
    canUseEmbeddedDng: Boolean,
    document: PhotoDocument,
    preferencesState: PhotoPreferences,
    onApplyAdjustments: (PhotoAdjustments) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val presetStore = remember { PhotoPresetStore(context) }
    var presets by remember { mutableStateOf(emptyList<PhotoPreset>()) }
    var presetName by remember { mutableStateOf("") }
    var presetGroupInput by remember { mutableStateOf("ユーザー") }
    var presetTransfer by remember { mutableStateOf("") }
    var presetBusy by remember { mutableStateOf(false) }
    var presetAmount by remember { mutableFloatStateOf(1f) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var showHiddenUserPresets by remember { mutableStateOf(false) }
    var editingPresetId by remember { mutableStateOf<String?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var groupInput by remember { mutableStateOf("") }
    var embeddedPreset by remember(file.uri) { mutableStateOf<PhotoPreset?>(null) }
    var embeddedSelected by remember(file.uri) { mutableStateOf(false) }
    var embeddedLoading by remember(file.uri) { mutableStateOf(canUseEmbeddedDng) }
    LaunchedEffect(file.uri, canUseEmbeddedDng) {
        if (!canUseEmbeddedDng) return@LaunchedEffect
        try {
            embeddedPreset = readPhotoPresetDng(context, file.uri, "DNGプリセット")
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            embeddedPreset = null
        } finally {
            embeddedLoading = false
        }
    }
    val useDngSettings = embeddedSelected || !canUseCurrentAdjustments
    var selectedDngFields by remember(embeddedPreset) { mutableStateOf<Set<PhotoPresetField>?>(null) }
    var dngScopeMenu by remember(file.uri) { mutableStateOf(false) }
    var expandedDngGroup by remember(file.uri) { mutableStateOf<PhotoPresetFieldGroup?>(null) }
    val dngFields = embeddedPreset?.let { selectedDngFields ?: PhotoPresetFieldScope.Default.fields(it) }.orEmpty()
    val dngPresetPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !presetBusy) scope.launch {
            presetBusy = true
            try {
                val fallbackName = presetName.ifBlank { "DNGプリセット" }
                val imported = readPhotoPresetDng(context, uri, fallbackName)
                if (imported != null) {
                    presets = presetStore.save(imported)
                    onMessage("${imported.name} をDNGから取り込みました")
                } else {
                    onMessage("DNG内にプリセット情報が見つかりませんでした")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                onMessage("DNGからプリセットを読み込めませんでした")
            } finally {
                presetBusy = false
            }
        }
    }
    LaunchedEffect(Unit) { presets = presetStore.load() }
    val isRaw = isRawPhotoFile(file.name)
    val visiblePresets = presets.filter { preset ->
        (showHiddenUserPresets || !preset.hidden) &&
            (!preferencesState.hidePartiallyCompatiblePresets || preset.isFullyCompatible(isRaw, document.hdr.enabled)) &&
            (selectedCategory == null || preset.group == selectedCategory)
    }
    val builtInCategories = PhotoBuiltInPresets.all.map { it.group }.distinct()
    val userCategories = presets.map { it.group }.distinct()
    val allCategories = (builtInCategories + userCategories).distinct()
    val visibleBuiltInPresets = PhotoBuiltInPresets.all.filter { preset ->
        (!preferencesState.hidePartiallyCompatiblePresets || preset.isFullyCompatible(isRaw, document.hdr.enabled)) &&
            (selectedCategory == null || preset.group == selectedCategory)
    }

    if (canUseEmbeddedDng && (embeddedLoading || embeddedPreset != null || !canUseCurrentAdjustments)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !useDngSettings,
                onClick = { embeddedSelected = false },
                enabled = canUseCurrentAdjustments,
                label = { Text("現在の調整") },
            )
            FilterChip(
                selected = useDngSettings,
                onClick = { embeddedSelected = true },
                enabled = embeddedPreset != null,
                label = { Text(if (embeddedLoading) "DNGを確認中" else "DNG内の調整") },
                modifier = Modifier.testTag("photo-preset-source-dng"),
            )
        }
        if (!embeddedLoading && embeddedPreset == null && !canUseCurrentAdjustments) {
            Text("DNG内に保存できる調整がありません。", color = Color.LightGray)
        }
    }
    if (useDngSettings && embeddedPreset != null) {
        Box {
            OutlinedButton(
                onClick = { dngScopeMenu = true },
                modifier = Modifier.testTag("photo-preset-dng-scope"),
            ) { Text("保存する調整  ${dngFields.size}件") }
            DropdownMenu(expanded = dngScopeMenu, onDismissRequest = { dngScopeMenu = false }) {
                PhotoPresetFieldScope.entries.forEach { choice ->
                    DropdownMenuItem(
                        text = { Text(choice.label) },
                        onClick = {
                            embeddedPreset?.let { selectedDngFields = choice.fields(it) }
                            dngScopeMenu = false
                        },
                        modifier = Modifier.testTag("photo-preset-dng-scope-${choice.name}"),
                    )
                }
            }
        }
        PhotoPresetFieldGroup.entries.forEach { group ->
            val fields = PhotoPresetField.entries.filter { it.group == group }
            val count = fields.count { it in dngFields }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = count == fields.size,
                    onClick = { selectedDngFields = if (count == fields.size) dngFields - fields.toSet() else dngFields + fields },
                    label = { Text("${group.label}  $count/${fields.size}") },
                )
                TextButton(onClick = { expandedDngGroup = if (expandedDngGroup == group) null else group }) {
                    Text("${group.label}の項目")
                }
            }
            if (expandedDngGroup == group) {
                fields.forEach { field ->
                    FilterChip(
                        selected = field in dngFields,
                        onClick = {
                            selectedDngFields = if (field in dngFields) dngFields - field else dngFields + field
                        },
                        label = { Text(field.label) },
                        modifier = Modifier.testTag("photo-preset-dng-field-${field.name}"),
                    )
                }
            }
        }
    }
    val canSavePreset = presetName.isNotBlank() && !presetBusy &&
        if (useDngSettings) dngFields.isNotEmpty() else canUseCurrentAdjustments
    OutlinedTextField(presetName, { presetName = it.take(80) }, label = { Text("プリセット名") },
        singleLine = true, modifier = Modifier.fillMaxWidth().testTag("photo-preset-name"))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = presetGroupInput,
            onValueChange = { presetGroupInput = it.take(40) },
            label = { Text("グループ") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("photo-preset-group"),
        )
        Button(
            onClick = {
                if (canSavePreset) {
                    val name = presetName.trim()
                    val group = presetGroupInput.trim().ifBlank { "ユーザー" }
                    val created = if (useDngSettings) {
                        val embedded = embeddedPreset ?: return@Button
                        embedded.copy(
                            name = name,
                            group = group,
                            id = java.util.UUID.randomUUID().toString(),
                            includedFields = dngFields,
                        )
                    } else {
                        PhotoPreset.from(document.all, name).copy(group = group)
                    }
                    scope.launch {
                        presetBusy = true
                        try {
                            presets = presetStore.save(created)
                            presetName = ""
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            onMessage("プリセットを保存できませんでした")
                        } finally {
                            presetBusy = false
                        }
                    }
                }
            },
            enabled = canSavePreset,
            modifier = Modifier.weight(1f).align(Alignment.CenterVertically).testTag("photo-preset-save"),
        ) { Text("プリセットを保存") }
    }
    PhotoAdjustmentControl("適用量", "${(presetAmount * 100).roundToInt()}%", presetAmount, 0f..2f, "photo-preset-amount") { presetAmount = it }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { presetTransfer = presetStore.exportJson(presets) },
            enabled = presets.isNotEmpty(), modifier = Modifier.testTag("photo-preset-export")) { Text("JSON書出") }
        TextButton(onClick = { presetTransfer = presets.firstOrNull()?.let(PhotoPresetCodec::encodeXmp).orEmpty() },
            enabled = presets.isNotEmpty(), modifier = Modifier.testTag("photo-preset-export-xmp")) { Text("XMP書出") }
        TextButton(onClick = {
            if (presetTransfer.isNotBlank()) scope.launch {
                presetBusy = true
                try {
                    presets = if (presetTransfer.contains("<x:xmpmeta") || presetTransfer.contains("crs:"))
                        presetStore.importXmp(presetTransfer, presetName.ifBlank { "XMPプリセット" })
                    else presetStore.importJson(presetTransfer)
                    presetTransfer = ""
                } catch (_: Exception) { onMessage("プリセットを取り込めませんでした") }
                finally { presetBusy = false }
            }
        }, enabled = presetTransfer.isNotBlank() && !presetBusy,
            modifier = Modifier.testTag("photo-preset-import")) { Text("取り込み") }
        TextButton(
            onClick = { dngPresetPicker.launch(arrayOf("*/*")) },
            enabled = !presetBusy,
            modifier = Modifier.testTag("photo-preset-import-dng"),
        ) { Text("DNG取込") }
        if (presets.any { it.hidden }) {
            TextButton(
                onClick = { scope.launch { runCatching { presetStore.unhideAll() }.onSuccess { presets = it } } },
                modifier = Modifier.testTag("photo-preset-unhide-all"),
            ) { Text("非表示を戻す") }
            FilterChip(
                selected = showHiddenUserPresets,
                onClick = { showHiddenUserPresets = !showHiddenUserPresets },
                label = { Text("非表示を表示") },
                modifier = Modifier.testTag("photo-preset-show-hidden"),
            )
        }
    }
    if (presetTransfer.isNotBlank()) OutlinedTextField(presetTransfer, { presetTransfer = it },
        label = { Text("プリセットJSON / XMP") }, maxLines = 4,
        modifier = Modifier.fillMaxWidth().testTag("photo-preset-transfer"))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = selectedCategory == null,
            onClick = { selectedCategory = null },
            label = { Text("すべて") },
            modifier = Modifier.testTag("photo-preset-cat-all"),
        )
        allCategories.forEach { category ->
            FilterChip(
                selected = selectedCategory == category,
                onClick = { selectedCategory = category },
                label = { Text(category) },
                modifier = Modifier.testTag("photo-preset-cat-$category"),
            )
        }
    }
    if (visiblePresets.isEmpty() && visibleBuiltInPresets.isEmpty()) {
        Text("保存したプリセットはありません", fontSize = 12.sp, color = Color.LightGray)
    }
    visiblePresets.forEachIndexed { index, preset ->
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(preset.name + if (preset.hidden) " (非表示)" else "", maxLines = 1)
                    Text("${preset.group}・露出 ${preset.exposure} / コントラスト ${preset.contrast} / 彩度 ${preset.saturation}",
                        fontSize = 11.sp, color = Color.LightGray, maxLines = 1)
                }
                TextButton(onClick = { onApplyAdjustments(preset.applyTo(document.all, presetAmount)) },
                    enabled = canUseCurrentAdjustments,
                    modifier = Modifier.testTag("photo-preset-apply-$index")) { Text("適用") }
                TextButton(onClick = {
                    scope.launch {
                        try {
                            val updated = PhotoPreset.from(document.all, preset.name).copy(
                                group = preset.group,
                                hidden = preset.hidden,
                                includedFields = preset.includedFields,
                            )
                            presets = presetStore.update(preset.id, updated)
                        }
                        catch (_: Exception) { onMessage("プリセットを更新できませんでした") }
                    }
                }, enabled = canUseCurrentAdjustments, modifier = Modifier.testTag("photo-preset-update-$index")) { Text("上書き") }
                TextButton(onClick = {
                    if (editingPresetId == preset.id) {
                        editingPresetId = null
                    } else {
                        editingPresetId = preset.id
                        renameInput = preset.name
                        groupInput = preset.group
                    }
                }, modifier = Modifier.testTag("photo-preset-edit-$index")) { Text("編集") }
                TextButton(onClick = {
                    scope.launch {
                        try {
                            presets = if (showHiddenUserPresets) presetStore.toggleHidden(preset.id)
                            else presetStore.setHidden(preset.id, true)
                        } catch (_: Exception) { onMessage("プリセットを非表示にできませんでした") }
                    }
                }, modifier = Modifier.testTag("photo-preset-hide-$index")) {
                    Text(if (preset.hidden) "表示" else "非表示")
                }
                TextButton(onClick = {
                    scope.launch {
                        try { presets = presetStore.delete(preset.id) }
                        catch (_: Exception) { onMessage("プリセットを削除できませんでした") }
                    }
                }, modifier = Modifier.testTag("photo-preset-delete-$index")) { Text("削除") }
            }
            if (editingPresetId == preset.id) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(renameInput, { renameInput = it.take(80) }, label = { Text("名前") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(groupInput, { groupInput = it.take(40) }, label = { Text("グループ") }, singleLine = true, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        scope.launch {
                            try {
                                presets = presetStore.rename(preset.id, renameInput)
                                presets = presetStore.setGroup(preset.id, groupInput)
                                editingPresetId = null
                            } catch (_: Exception) {
                                onMessage("プリセット名を変更できませんでした")
                            }
                        }
                    }) { Text("保存") }
                }
            }
        }
    }
    if (visibleBuiltInPresets.isNotEmpty()) {
        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
        Text("組み込みプリセット", fontSize = 12.sp, color = Color.LightGray)
        visibleBuiltInPresets.forEach { preset ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(preset.name, maxLines = 1)
                    Text(preset.group, fontSize = 11.sp, color = Color.LightGray, maxLines = 1)
                }
                TextButton(
                    onClick = { onApplyAdjustments(preset.applyTo(document.all, presetAmount)) },
                    enabled = canUseCurrentAdjustments,
                    modifier = Modifier.testTag("photo-builtin-preset-apply-${preset.id}"),
                ) { Text("適用") }
            }
        }
    }
}

/** プロファイル設定シートを描画する。 */
@Composable
private fun PhotoProfileSheetControls(
    profileState: PhotoProfileStore.State,
    profileDraftId: String?,
    profileDraftIntensity: Float,
    onProfileDraftIdChange: (String?) -> Unit,
    onProfileDraftIntensityChange: (Float) -> Unit,
    onProfileStateChange: (PhotoProfileStore.State) -> Unit,
) {
    val visibleProfiles = PhotoBuiltInProfiles.all.filter { it.id !in profileState.hiddenIds }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = profileDraftId == null,
            onClick = { onProfileDraftIdChange(null) },
            label = { Text("なし") },
            modifier = Modifier.testTag("photo-profile-none"),
        )
        visibleProfiles.forEach { profile ->
            FilterChip(
                selected = profileDraftId == profile.id,
                onClick = { onProfileDraftIdChange(profile.id) },
                label = { Text(profile.name) },
                modifier = Modifier.testTag("photo-profile-${profile.id}"),
            )
        }
    }
    if (profileDraftId != null) {
        PhotoAdjustmentControl(
            "強度",
            "${(profileDraftIntensity * 100).roundToInt()}%",
            profileDraftIntensity,
            0f..1.5f,
            "photo-profile-intensity",
            onChange = onProfileDraftIntensityChange,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val isFav = profileDraftId in profileState.favoriteIds
            TextButton(onClick = {
                val next = if (isFav) profileState.favoriteIds - profileDraftId else profileState.favoriteIds + profileDraftId
                onProfileStateChange(profileState.copy(favoriteIds = next))
            }) { Text(if (isFav) "お気に入り解除" else "お気に入り") }
            TextButton(onClick = {
                val next = profileState.copy(hiddenIds = profileState.hiddenIds + profileDraftId)
                onProfileDraftIdChange(null)
                onProfileStateChange(next)
            }) { Text("非表示") }
        }
    }
}

/** HDR 編集・書き出しシートを描画する。 */
@Composable
private fun PhotoHdrSheetControls(
    file: ReferencedFile,
    busy: Boolean,
    hdrDraft: PhotoHdrSettings,
    onHdrDraftChange: (PhotoHdrSettings) -> Unit,
    onBusyChange: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
    onLaunchJob: (suspend () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("HDR編集・書き出し")
        Switch(
            checked = hdrDraft.enabled,
            onCheckedChange = { onHdrDraftChange(hdrDraft.copy(enabled = it)) },
            modifier = Modifier.testTag("photo-hdr-toggle"),
        )
    }
    if (hdrDraft.enabled) {
        PhotoAdjustmentControl(
            "ヘッドルーム",
            "${(hdrDraft.headroom * 100).roundToInt()}%",
            hdrDraft.headroom,
            0f..1f,
            "photo-hdr-headroom",
        ) { onHdrDraftChange(hdrDraft.copy(headroom = it)) }
    }
    val companionDng = remember(file.uri) {
        if (file.uri.scheme == "file") {
            file.uri.path?.let { path ->
                val src = File(path)
                File(src.parentFile, src.nameWithoutExtension + ".dng").takeIf { it.isFile }
            }
        } else null
    }
    if (companionDng != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    if (busy) return@OutlinedButton
                    scope.launch {
                        onBusyChange(true)
                        try {
                            val savedName = withContext(Dispatchers.IO) {
                                MediaFileEngine(context).publishFile(companionDng, "image/x-adobe-dng")
                            }
                            onMessage("$savedName を保存しました")
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { onMessage("32-bit DNGを保存できませんでした") }
                        finally { onBusyChange(false) }
                    }
                },
                enabled = !busy,
                modifier = Modifier.weight(1f).testTag("photo-hdr-save-dng"),
            ) { Text("32-bit DNG保存") }
            OutlinedButton(
                onClick = {
                    if (busy) return@OutlinedButton
                    onLaunchJob {
                        onBusyChange(true)
                        try {
                            val shared = withContext(Dispatchers.IO) {
                                val directory = File(context.cacheDir, "photo-edit-share").apply { mkdirs() }
                                directory.listFiles().orEmpty().filter { it.isFile && it.lastModified() < System.currentTimeMillis() - 86_400_000L }.forEach { it.delete() }
                                companionDng.copyTo(File(directory, "PhotoHDR-${UUID.randomUUID()}.dng"))
                            }
                            val shareUri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", shared)
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "image/x-adobe-dng"
                                putExtra(Intent.EXTRA_STREAM, shareUri)
                                clipData = android.content.ClipData.newRawUri("32-bit Linear DNG", shareUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, "32-bit DNGを共有"))
                            onMessage(null)
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            onMessage("32-bit DNGを共有できませんでした")
                        } finally {
                            onBusyChange(false)
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.weight(1f).testTag("photo-hdr-share-dng"),
            ) { Text("DNG共有") }
        }
    }
}

/** テキスト追加シートを描画する。 */
@Composable
private fun PhotoTextSheetControls(
    text: String,
    onTextChange: (String) -> Unit,
    textFont: String,
    onTextFontChange: (String) -> Unit,
    textFontQuery: String,
    onTextFontQueryChange: (String) -> Unit,
    textColor: Int,
    onPickTextColor: () -> Unit,
    tx: Float,
    onTxChange: (Float) -> Unit,
    ty: Float,
    onTyChange: (Float) -> Unit,
    fontLibrary: FilmFontLibraryStore,
    customFonts: List<FilmFontEntry>,
    onCustomFontsChange: (List<FilmFontEntry>) -> Unit,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val textFontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val entry = fontLibrary.import(uri)
                onCustomFontsChange(fontLibrary.entries())
                onTextFontChange(entry.fontKey)
            }.onFailure { onMessage("フォントを読み込めませんでした") }
        }
    }
    OutlinedTextField(text, { onTextChange(it.take(500)) }, label = { Text("文字を入力") }, modifier = Modifier.fillMaxWidth().testTag("photo-text-input"))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = textFontQuery,
            onValueChange = { onTextFontQueryChange(it.take(40)) },
            label = { Text("書体検索") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("photo-text-font-search"),
        )
        TextButton(
            onClick = { textFontPicker.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf", "*/*")) },
            modifier = Modifier.testTag("photo-text-font-import"),
        ) { Text("書体追加") }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val normalizedQuery = textFontQuery.trim().lowercase()
        listOf("sans-serif" to "標準", "serif" to "セリフ", "monospace" to "等幅")
            .filter { (_, label) -> normalizedQuery.isEmpty() || label.lowercase().contains(normalizedQuery) }
            .forEach { (font, label) ->
                FilterChip(selected = textFont == font, onClick = { onTextFontChange(font) }, label = { Text(label) })
            }
        customFonts
            .filter { entry -> normalizedQuery.isEmpty() || entry.name.lowercase().contains(normalizedQuery) }
            .forEach { entry ->
                FilterChip(
                    selected = textFont == entry.fontKey,
                    onClick = { onTextFontChange(entry.fontKey) },
                    label = { Text(entry.name) },
                    modifier = Modifier.testTag("photo-text-custom-font-${entry.id}"),
                )
            }
    }
    PhotoColorButton(textColor, "photo-text-color-picker", onPickTextColor)
    Text("横位置"); Slider(tx, onTxChange, valueRange = .05f.. .95f)
    Text("縦位置"); Slider(ty, onTyChange, valueRange = .05f.. .95f)
}

/** ライブラリ検索シートを描画する。 */
@Composable
private fun PhotoSearchSheetContent(
    busy: Boolean,
    hasUnsavedProjectChanges: () -> Boolean,
    onOpenProject: (suspend (String) -> Unit)?,
    onBusyChange: (Boolean) -> Unit,
    onLaunchJob: (suspend () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val projectStore = remember { EditorProjectStore(context) }
    var queryInput by remember { mutableStateOf(TextFieldValue()) }
    val query = queryInput.text
    val queryFocus = remember { FocusRequester() }
    var fieldMenu by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf<String?>("photo") }
    var sort by remember { mutableStateOf(PhotoLibrarySearch.Sort.Newest) }
    var items by remember { mutableStateOf<List<PhotoLibrarySearchItem>?>(null) }
    var minimumRating by remember { mutableIntStateOf(0) }
    var flag by remember { mutableStateOf<PhotoReviewFlag?>(null) }
    var ratingMenu by remember { mutableStateOf(false) }
    var flagMenu by remember { mutableStateOf(false) }
    var pendingProject by remember { mutableStateOf<EditorProjectEntry?>(null) }
    var openError by remember { mutableStateOf(false) }
    fun openProject(entry: EditorProjectEntry) {
        val open = onOpenProject ?: return
        if (busy) return
        onBusyChange(true)
        openError = false
        onLaunchJob {
            try { open(entry.id) }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { openError = true }
            finally { onBusyChange(false) }
        }
    }
    LaunchedEffect(projectStore) { items = projectStore.librarySearchItems() }
    val photoFiltersActive = kind != "film" && (minimumRating > 0 || flag != null)
    val searchKind = if (photoFiltersActive) "photo" else kind
    val results = remember(items, query, searchKind, sort, minimumRating, flag) {
        PhotoLibrarySearch.filterDetailed(
            items.orEmpty(), query, searchKind,
            if (photoFiltersActive) minimumRating else 0,
            if (photoFiltersActive) flag else null,
            sort = sort,
        ).map { it.entry }
    }
    val suggestions = remember(items, query, searchKind, photoFiltersActive, minimumRating, flag) {
        val candidates = items.orEmpty().filter {
            (searchKind == null || it.entry.kind == searchKind) &&
                (!photoFiltersActive || (it.rating >= minimumRating && (flag == null || it.reviewFlag == flag)))
        }
        PhotoLibrarySearch.suggestions(candidates, query)
    }
    OutlinedTextField(
        queryInput, { if (it.text.length <= 80) queryInput = it },
        label = { Text("ライブラリを検索") },
        trailingIcon = {
            Box {
                TextButton(onClick = { fieldMenu = true }) { Text("項目") }
                DropdownMenu(fieldMenu, { fieldMenu = false }) {
                    PhotoLibrarySearch.fieldLabels.forEach { label ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            val prefix = "$label:"
                            queryInput = TextFieldValue(prefix, TextRange(prefix.length))
                            fieldMenu = false
                            queryFocus.requestFocus()
                        })
                    }
                }
            }
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().focusRequester(queryFocus).testTag("photo-library-search-query"),
    )
    suggestions.forEach { suggestion ->
        TextButton(
            onClick = { queryInput = TextFieldValue(suggestion, TextRange(suggestion.length)) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(suggestion.substringAfter(':'), maxLines = 1, modifier = Modifier.fillMaxWidth()) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = kind == "photo", onClick = { kind = "photo" }, label = { Text("写真") },
            modifier = Modifier.testTag("photo-library-kind-photo"))
        FilterChip(selected = kind == "film", onClick = { kind = "film" }, label = { Text("動画") },
            modifier = Modifier.testTag("photo-library-kind-film"))
        FilterChip(selected = kind == null, onClick = { kind = null }, label = { Text("すべて") },
            modifier = Modifier.testTag("photo-library-kind-all"))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = sort == PhotoLibrarySearch.Sort.Newest, onClick = { sort = PhotoLibrarySearch.Sort.Newest },
            label = { Text("新しい順") }, modifier = Modifier.testTag("photo-library-sort-newest"))
        FilterChip(selected = sort == PhotoLibrarySearch.Sort.Oldest, onClick = { sort = PhotoLibrarySearch.Sort.Oldest },
            label = { Text("古い順") }, modifier = Modifier.testTag("photo-library-sort-oldest"))
        FilterChip(selected = sort == PhotoLibrarySearch.Sort.Name, onClick = { sort = PhotoLibrarySearch.Sort.Name },
            label = { Text("名前順") }, modifier = Modifier.testTag("photo-library-sort-name"))
    }
    if (kind != "film") Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            FilterChip(minimumRating > 0, { ratingMenu = true },
                { Text(if (minimumRating == 0) "評価" else "評価 ${minimumRating}以上") })
            DropdownMenu(ratingMenu, { ratingMenu = false }) {
                for (rating in 0..5) DropdownMenuItem(
                    text = { Text(if (rating == 0) "すべての評価" else "${rating}以上") },
                    onClick = { minimumRating = rating; ratingMenu = false },
                )
            }
        }
        Box {
            val flags = mapOf(null to "フラグ", PhotoReviewFlag.Picked to "採用",
                PhotoReviewFlag.Unflagged to "未設定", PhotoReviewFlag.Rejected to "除外")
            FilterChip(flag != null, { flagMenu = true }, { Text(flags.getValue(flag)) })
            DropdownMenu(flagMenu, { flagMenu = false }) {
                flags.forEach { (value, label) -> DropdownMenuItem(
                    text = { Text(if (value == null) "すべてのフラグ" else label) },
                    onClick = { flag = value; flagMenu = false },
                ) }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (items == null) "読み込み中" else "${results.size}件", fontSize = 12.sp,
            color = Color.LightGray, modifier = Modifier.testTag("photo-library-search-count"))
    }
    if (openError) Text("プロジェクトを開けませんでした")
    if (items != null && results.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .readableGlassCard(16.dp)
                .padding(horizontal = 14.dp, vertical = 14.dp)
                .testTag("photo-library-search-empty"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("一致するプロジェクトがありません", fontSize = 13.sp, color = Color.White.copy(alpha = 0.85f))
            if (queryInput.text.isNotBlank() || kind != null || minimumRating > 0 || flag != null) {
                TextButton(
                    onClick = { queryInput = TextFieldValue(""); kind = null; minimumRating = 0; flag = null },
                    modifier = Modifier.testTag("photo-library-search-reset"),
                ) { Text("絞り込みを解除") }
            }
        }
    }
    results.forEach { entry ->
        if (onOpenProject == null) {
            Text(entry.name, maxLines = 1, modifier = Modifier.fillMaxWidth())
        } else {
            TextButton(
                onClick = {
                    if (hasUnsavedProjectChanges()) pendingProject = entry
                    else openProject(entry)
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().testTag("photo-library-result-${entry.id}"),
            ) {
                Text(entry.name, maxLines = 1, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    pendingProject?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingProject = null },
            title = { Text("プロジェクトを切り替えますか？") },
            text = { Text("現在のプロジェクトの未保存の変更は失われます。") },
            confirmButton = { TextButton(onClick = { pendingProject = null; openProject(entry) }) { Text("切り替える") } },
            dismissButton = { TextButton(onClick = { pendingProject = null }) { Text("キャンセル") } },
        )
    }
}

/** 書き出し設定（形式・ファイル名・メタデータ・透かしプリセット・グラフィック透かし）を描画する。 */
@Composable
private fun PhotoExportSheetContent(
    photoExportOptions: PhotoExportOptions,
    onExportOptionsChange: (PhotoExportOptions) -> Unit,
    photoWatermarkEnabled: Boolean,
    onWatermarkEnabledChange: (Boolean) -> Unit,
    photoWatermarkMode: PhotoWatermarkMode,
    onWatermarkModeChange: (PhotoWatermarkMode) -> Unit,
    photoWatermarkText: String,
    onWatermarkTextChange: (String) -> Unit,
    photoWatermarkPlacement: PhotoWatermarkPlacement,
    onWatermarkPlacementChange: (PhotoWatermarkPlacement) -> Unit,
    photoWatermarkOpacity: Float,
    onWatermarkOpacityChange: (Float) -> Unit,
    photoWatermarkColor: Int,
    onWatermarkColorChange: (Int) -> Unit,
    photoWatermarkSize: Float,
    onWatermarkSizeChange: (Float) -> Unit,
    photoWatermarkBold: Boolean,
    onWatermarkBoldChange: (Boolean) -> Unit,
    photoWatermarkItalic: Boolean,
    onWatermarkItalicChange: (Boolean) -> Unit,
    photoWatermarkRotation: Float,
    onWatermarkRotationChange: (Float) -> Unit,
    photoWatermarkShadow: Boolean,
    onWatermarkShadowChange: (Boolean) -> Unit,
    photoWatermarkOffsetX: Float,
    onWatermarkOffsetXChange: (Float) -> Unit,
    photoWatermarkOffsetY: Float,
    onWatermarkOffsetYChange: (Float) -> Unit,
    photoWatermarkFontFamily: String,
    onWatermarkFontFamilyChange: (String) -> Unit,
    photoGraphicWatermark: PhotoGraphicWatermarkSettings,
    onGraphicWatermarkChange: (PhotoGraphicWatermarkSettings) -> Unit,
    watermarkPresets: List<PhotoWatermarkPreset>,
    onWatermarkPresetsChange: (List<PhotoWatermarkPreset>) -> Unit,
    watermarkPresetName: String,
    onWatermarkPresetNameChange: (String) -> Unit,
    watermarkPresetStore: PhotoWatermarkPresetStore,
    busy: Boolean,
    canReplay: Boolean,
    onExport: (share: Boolean, animate: Boolean, original: Boolean) -> Unit,
    onShareReplay: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val graphicWatermarkPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            retainPickedPhotoReadAccess(context, uri)
            val updated = photoGraphicWatermark.copy(imageUri = uri.toString())
            onGraphicWatermarkChange(updated)
            scope.launch(Dispatchers.IO) { watermarkPresetStore.saveGraphic(updated) }
        }
    }
    OutlinedTextField(
        value = photoExportOptions.customFileName.orEmpty(),
        onValueChange = { value ->
            val sanitized = value.filterNot(Char::isISOControl).take(80)
            onExportOptionsChange(photoExportOptions.copy(customFileName = sanitized.ifBlank { null }))
        },
        label = { Text("ファイル名（任意）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("photo-export-custom-filename"),
    )
    Text("メタデータ書出")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PhotoMetadataExport.entries.forEach { metaMode ->
            FilterChip(
                selected = photoExportOptions.metadataExport == metaMode,
                onClick = { onExportOptionsChange(photoExportOptions.copy(metadataExport = metaMode)) },
                label = { Text(metaMode.label) },
                modifier = Modifier.testTag("photo-export-metadata-${metaMode.name.lowercase()}"),
            )
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("透かし")
        Switch(checked = photoWatermarkEnabled, onCheckedChange = onWatermarkEnabledChange, modifier = Modifier.testTag("photo-export-watermark-enabled"))
    }
    if (photoWatermarkEnabled) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(PhotoWatermarkMode.Text to "テキスト", PhotoWatermarkMode.Graphic to "画像", PhotoWatermarkMode.Both to "両方").forEach { (wmMode, label) ->
                FilterChip(
                    selected = photoWatermarkMode == wmMode,
                    onClick = { onWatermarkModeChange(wmMode) },
                    label = { Text(label) },
                    modifier = Modifier.testTag("photo-export-watermark-mode-${wmMode.name.lowercase()}"),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = watermarkPresetName,
                onValueChange = { onWatermarkPresetNameChange(it.filterNot(Char::isISOControl).take(80)) },
                label = { Text("透かしプリセット名") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("photo-export-watermark-preset-name"),
            )
            TextButton(
                onClick = {
                    val name = watermarkPresetName.trim()
                    if (name.isNotEmpty()) {
                        val textWm = if (photoWatermarkMode != PhotoWatermarkMode.Graphic && photoWatermarkText.isNotBlank()) {
                            PhotoExportWatermark(
                                photoWatermarkText.trim(), photoWatermarkPlacement, photoWatermarkOpacity.roundToInt(),
                                photoWatermarkColor, photoWatermarkSize.roundToInt(), photoWatermarkBold, photoWatermarkItalic,
                                photoWatermarkRotation, photoWatermarkShadow, photoWatermarkOffsetX.roundToInt(),
                                photoWatermarkOffsetY.roundToInt(), photoWatermarkFontFamily,
                            )
                        } else null
                        val graphicWm = if (photoWatermarkMode != PhotoWatermarkMode.Text && photoGraphicWatermark.hasSource) {
                            photoGraphicWatermark
                        } else null
                        if (textWm != null || graphicWm != null) {
                            val preset = PhotoWatermarkPreset(name = name, mode = photoWatermarkMode, textWatermark = textWm, graphicWatermark = graphicWm)
                            scope.launch(Dispatchers.IO) {
                                val saved = watermarkPresetStore.save(preset)
                                withContext(Dispatchers.Main) {
                                    onWatermarkPresetsChange(saved)
                                    onWatermarkPresetNameChange("")
                                }
                            }
                        }
                    }
                },
                enabled = watermarkPresetName.isNotBlank(),
                modifier = Modifier.testTag("photo-export-watermark-preset-save"),
            ) { Text("保存") }
        }
        if (watermarkPresets.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                watermarkPresets.forEachIndexed { idx, preset ->
                    FilterChip(
                        selected = false,
                        onClick = {
                            onWatermarkModeChange(preset.mode)
                            preset.textWatermark?.let { tw ->
                                onWatermarkTextChange(tw.text)
                                onWatermarkPlacementChange(tw.placement)
                                onWatermarkOpacityChange(tw.opacityPercent.toFloat())
                                onWatermarkColorChange(tw.colorArgb)
                                onWatermarkSizeChange(tw.sizePercent.toFloat())
                                onWatermarkBoldChange(tw.bold)
                                onWatermarkItalicChange(tw.italic)
                                onWatermarkRotationChange(tw.rotationDegrees)
                                onWatermarkShadowChange(tw.shadow)
                                onWatermarkOffsetXChange(tw.offsetXPercent.toFloat())
                                onWatermarkOffsetYChange(tw.offsetYPercent.toFloat())
                                onWatermarkFontFamilyChange(tw.fontFamily)
                            }
                            preset.graphicWatermark?.let(onGraphicWatermarkChange)
                        },
                        label = { Text(preset.name) },
                        modifier = Modifier.testTag("photo-export-watermark-preset-$idx"),
                    )
                    TextButton(
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val updated = watermarkPresetStore.delete(preset.id)
                                withContext(Dispatchers.Main) { onWatermarkPresetsChange(updated) }
                            }
                        },
                        modifier = Modifier.testTag("photo-export-watermark-preset-delete-$idx"),
                    ) { Text("×") }
                }
            }
        }
        if (photoWatermarkMode != PhotoWatermarkMode.Text) {
            OutlinedButton(
                onClick = { graphicWatermarkPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.fillMaxWidth().testTag("photo-export-graphic-watermark-pick"),
            ) { Text(if (photoGraphicWatermark.hasSource) "透かし画像を変更" else "透かし画像を選択") }
            if (photoGraphicWatermark.hasSource) {
                PhotoAdjustmentControl("画像サイズ", "${photoGraphicWatermark.sizePercent}%", photoGraphicWatermark.sizePercent.toFloat(), 2f..60f, "photo-export-graphic-size") {
                    onGraphicWatermarkChange(photoGraphicWatermark.copy(sizePercent = it.roundToInt()))
                }
                PhotoAdjustmentControl("画像不透明度", "${photoGraphicWatermark.opacityPercent}%", photoGraphicWatermark.opacityPercent.toFloat(), 0f..100f, "photo-export-graphic-opacity") {
                    onGraphicWatermarkChange(photoGraphicWatermark.copy(opacityPercent = it.roundToInt()))
                }
                PhotoAdjustmentControl("余白", "${photoGraphicWatermark.marginPercent}%", photoGraphicWatermark.marginPercent.toFloat(), 0f..25f, "photo-export-graphic-margin") {
                    onGraphicWatermarkChange(photoGraphicWatermark.copy(marginPercent = it.roundToInt()))
                }
                PhotoWatermarkPlacement.entries.chunked(3).forEach { placements ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        placements.forEach { placement ->
                            FilterChip(
                                selected = photoGraphicWatermark.placement == placement,
                                onClick = { onGraphicWatermarkChange(photoGraphicWatermark.copy(placement = placement)) },
                                label = { Text(placement.label) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
        if (photoWatermarkMode != PhotoWatermarkMode.Graphic) {
            OutlinedTextField(
                value = photoWatermarkText,
                onValueChange = { value -> onWatermarkTextChange(value.filterNot(Char::isISOControl).take(PhotoExportWatermark.MAX_TEXT_LENGTH)) },
                label = { Text("文字") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("photo-export-watermark-text"),
            )
            Text("位置")
            PhotoWatermarkPlacement.entries.chunked(3).forEach { placements ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    placements.forEach { placement ->
                        FilterChip(
                            selected = photoWatermarkPlacement == placement,
                            onClick = { onWatermarkPlacementChange(placement) },
                            label = { Text(placement.label) },
                            modifier = Modifier.weight(1f).testTag("photo-export-watermark-position-${placement.name.lowercase()}"),
                        )
                    }
                }
            }
            Text("不透明度 ${photoWatermarkOpacity.roundToInt()}%", style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.testTag("photo-export-watermark-opacity-value"))
            Slider(
                value = photoWatermarkOpacity,
                onValueChange = onWatermarkOpacityChange,
                valueRange = PhotoExportWatermark.OPACITY_RANGE.first.toFloat()..PhotoExportWatermark.OPACITY_RANGE.last.toFloat(),
                modifier = Modifier.testTag("photo-export-watermark-opacity"),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = photoWatermarkBold, onClick = { onWatermarkBoldChange(!photoWatermarkBold) }, label = { Text("太字") },
                    modifier = Modifier.testTag("photo-export-watermark-bold"))
                FilterChip(selected = photoWatermarkItalic, onClick = { onWatermarkItalicChange(!photoWatermarkItalic) }, label = { Text("斜体") },
                    modifier = Modifier.testTag("photo-export-watermark-italic"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf<Triple<String, Int, String>>(
                    Triple("photo-export-watermark-color-white", 0xFFFFFFFF.toInt(), "白"),
                    Triple("photo-export-watermark-color-black", 0xFF000000.toInt(), "黒"),
                ).forEach { (tag, color, label) ->
                    FilterChip(selected = photoWatermarkColor == color, onClick = { onWatermarkColorChange(color) },
                        label = { Text(label) }, modifier = Modifier.weight(1f).testTag(tag))
                }
            }
            Text("大きさ ${photoWatermarkSize.roundToInt()}%", style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.testTag("photo-export-watermark-size-value"))
            Slider(value = photoWatermarkSize, onValueChange = onWatermarkSizeChange,
                valueRange = PhotoExportWatermark.SIZE_RANGE.first.toFloat()..PhotoExportWatermark.SIZE_RANGE.last.toFloat(),
                modifier = Modifier.testTag("photo-export-watermark-size"))
            Text("回転 ${photoWatermarkRotation.roundToInt()}°", style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.testTag("photo-export-watermark-rotation-value"))
            Slider(value = photoWatermarkRotation, onValueChange = onWatermarkRotationChange,
                valueRange = PhotoExportWatermark.ROTATION_RANGE.start..PhotoExportWatermark.ROTATION_RANGE.endInclusive,
                modifier = Modifier.testTag("photo-export-watermark-rotation"))
            Text("横位置 ${photoWatermarkOffsetX.roundToInt()}%", style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.testTag("photo-export-watermark-offset-x-value"))
            Slider(value = photoWatermarkOffsetX, onValueChange = onWatermarkOffsetXChange,
                valueRange = PhotoExportWatermark.OFFSET_RANGE.first.toFloat()..PhotoExportWatermark.OFFSET_RANGE.last.toFloat(),
                modifier = Modifier.testTag("photo-export-watermark-offset-x"))
            Text("縦位置 ${photoWatermarkOffsetY.roundToInt()}%", style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.testTag("photo-export-watermark-offset-y-value"))
            Slider(value = photoWatermarkOffsetY, onValueChange = onWatermarkOffsetYChange,
                valueRange = PhotoExportWatermark.OFFSET_RANGE.first.toFloat()..PhotoExportWatermark.OFFSET_RANGE.last.toFloat(),
                modifier = Modifier.testTag("photo-export-watermark-offset-y"))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("影")
                Switch(checked = photoWatermarkShadow, onCheckedChange = onWatermarkShadowChange, modifier = Modifier.testTag("photo-export-watermark-shadow"))
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("sans-serif" to "標準", "serif" to "セリフ", "monospace" to "等幅").forEach { (family, label) ->
                    FilterChip(
                        selected = photoWatermarkFontFamily == family,
                        onClick = { onWatermarkFontFamilyChange(family) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("photo-export-watermark-font-$family"),
                    )
                }
            }
        }
    }
    Text("形式")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PhotoExportFormat.entries.forEach { format ->
            FilterChip(
                selected = photoExportOptions.format == format,
                onClick = { onExportOptionsChange(photoExportOptions.copy(format = format)) },
                label = { Text(format.label) },
                modifier = Modifier.testTag("photo-export-format-${format.name.lowercase()}"),
            )
        }
    }
    var longSideInput by remember { mutableStateOf(photoExportOptions.longSide.toString()) }
    val validLongSide = longSideInput.toIntOrNull()?.let { it in PhotoExportOptions.LONG_SIDE_RANGE } == true
    OutlinedTextField(
        value = longSideInput,
        onValueChange = { input ->
            if (input.length <= 4 && input.all { it in '0'..'9' }) {
                longSideInput = input
                input.toIntOrNull()?.takeIf { it in PhotoExportOptions.LONG_SIDE_RANGE }?.let {
                    onExportOptionsChange(photoExportOptions.copy(longSide = it))
                }
            }
        },
        label = { Text("長辺") },
        suffix = { Text("px") },
        supportingText = if (validLongSide) null else ({ Text("512〜4096pxで入力") }),
        isError = !validLongSide,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth().testTag("photo-export-size-custom"),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PhotoExportOptions.LONG_SIDE_PRESETS.forEach { side ->
            FilterChip(
                selected = validLongSide && photoExportOptions.longSide == side,
                onClick = {
                    longSideInput = side.toString()
                    onExportOptionsChange(photoExportOptions.copy(longSide = side))
                },
                label = { Text("${side}px") },
                modifier = Modifier.weight(1f).testTag("photo-export-size-$side"),
            )
        }
    }
    if (photoExportOptions.format in setOf(PhotoExportFormat.Jpeg, PhotoExportFormat.Avif)) {
        Text("品質 ${photoExportOptions.quality}%", style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.testTag("photo-export-quality-value"))
        Slider(
            value = photoExportOptions.quality.toFloat(),
            onValueChange = { onExportOptionsChange(photoExportOptions.copy(quality = it.roundToInt())) },
            valueRange = PhotoExportOptions.QUALITY_RANGE.first.toFloat()..PhotoExportOptions.QUALITY_RANGE.last.toFloat(),
            modifier = Modifier.testTag("photo-export-quality"),
        )
    }
    if (photoExportOptions.format == PhotoExportFormat.Tiff) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("透明部分を保持")
            Switch(
                checked = photoExportOptions.tiffPreserveTransparency,
                onCheckedChange = { onExportOptionsChange(photoExportOptions.copy(tiffPreserveTransparency = it)) },
                modifier = Modifier.testTag("photo-tiff-transparency").semantics { contentDescription = "透明部分を保持" },
            )
        }
        Text("圧縮")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PhotoTiffCompression.entries.forEach { compression ->
                FilterChip(
                    selected = photoExportOptions.tiffCompression == compression,
                    onClick = { onExportOptionsChange(photoExportOptions.copy(tiffCompression = compression)) },
                    label = { Text(compression.label) },
                    modifier = Modifier.testTag("photo-tiff-compression-${compression.argument}"),
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onExport(false, false, true) }, modifier = Modifier.weight(1f).testTag("photo-save-original")) { Text("元画像を保存") }
        Button(onClick = { onExport(true, false, true) }, modifier = Modifier.weight(1f).testTag("photo-share-original")) { Text("元画像を共有") }
    }
    Button(onClick = onShareReplay, enabled = !busy && canReplay, modifier = Modifier.fillMaxWidth().testTag("photo-edit-replay-share")) {
        Text("編集リプレイを共有")
    }
    Button(onClick = { onExport(false, true, false) }, modifier = Modifier.fillMaxWidth().testTag("photo-save-animation")) {
        Text("アニメーションを保存")
    }
}

/** Photodesk 編集画面右端に配置するフロートレイヤードック。 */
@Composable
private fun BoxScope.PhotoFloatingLayerDock(bridge: PhotoWorkspaceUiBridge) {
    val document by bridge.documentState
    val busy by bridge.busyState
    var layerSession by bridge.layerSessionState
    var sheet by bridge.sheetState
    var floatingLayerMenu by remember { mutableStateOf(false) }
    var floatingLayersExpanded by remember { mutableStateOf(true) }
    val layers = document.layers()
    val topLayer = layers.lastOrNull()

    Column(
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .padding(end = 10.dp, bottom = 68.dp)
            .editorStudioPill(20)
            .padding(horizontal = 6.dp, vertical = 8.dp)
            .testTag("photo-floating-layer-dock"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = !busy) { floatingLayersExpanded = !floatingLayersExpanded }
                .padding(horizontal = 6.dp, vertical = 2.dp)
                .testTag("photo-floating-layer-collapse"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(if (floatingLayersExpanded) "⌄" else "⌃", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text("${layers.size + 1}", color = EditorTextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
        if (floatingLayersExpanded) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !busy) { layerSession = document; sheet = PhotoSheet.Layer }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .testTag("photo-floating-layers-open"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("≡", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            layers.takeLast(2).reversed().forEach { stackLayer ->
                val tagLabel = when (stackLayer) {
                    is PhotoLayer.Adjustment -> "調"
                    is PhotoLayer.Text -> "T"
                    is PhotoLayer.Stroke -> "描"
                    is PhotoLayer.Group -> "群"
                    is PhotoLayer.Image -> "画"
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0xFF232630))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(9.dp))
                        .clickable(enabled = !busy) { layerSession = document; sheet = PhotoSheet.Layer },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tagLabel, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            bridge.displayed?.let { bitmap ->
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1E2028))
                        .border(2.dp, Color(0xFF2F6BFF), RoundedCornerShape(10.dp))
                        .clickable(enabled = !busy) { layerSession = document; sheet = PhotoSheet.Layer },
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap.asImageBitmap(),
                        "画像レイヤー",
                        Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
        }
        if (topLayer != null) {
            Box {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 22.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0xFF262830))
                        .clickable(enabled = !busy) { floatingLayerMenu = true }
                        .testTag("photo-floating-layer-menu"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("•••", color = Color.White, fontSize = 10.sp)
                }
                DropdownMenu(
                    expanded = floatingLayerMenu,
                    onDismissRequest = { floatingLayerMenu = false },
                    modifier = Modifier.editorGlass(18),
                    containerColor = Color.Transparent,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                ) {
                    DropdownMenuItem(
                        text = { Text("レイヤーパネル") },
                        onClick = { floatingLayerMenu = false; layerSession = document; sheet = PhotoSheet.Layer },
                    )
                    DropdownMenuItem(
                        text = { Text("複製") },
                        enabled = !document.isLayerLocked(topLayer.key),
                        onClick = { floatingLayerMenu = false; bridge.commit(document.duplicateLayer(topLayer)) },
                    )
                    DropdownMenuItem(
                        text = { Text(if (document.isEffectiveLayerVisible(topLayer)) "非表示" else "表示") },
                        onClick = {
                            floatingLayerMenu = false
                            val toggled = when (topLayer) {
                                is PhotoLayer.Adjustment -> PhotoLayer.Adjustment(topLayer.value.copy(visible = !topLayer.value.visible))
                                is PhotoLayer.Image -> PhotoLayer.Image(topLayer.value.copy(visible = !topLayer.value.visible))
                                is PhotoLayer.Text -> PhotoLayer.Text(topLayer.value.copy(visible = !topLayer.value.visible))
                                is PhotoLayer.Stroke -> PhotoLayer.Stroke(topLayer.value.copy(visible = !topLayer.value.visible))
                                is PhotoLayer.Group -> PhotoLayer.Group(topLayer.value.copy(visible = !topLayer.value.visible))
                            }
                            bridge.commit(document.updateLayer(toggled))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (document.isLayerLocked(topLayer.key)) "ロック解除" else "ロック") },
                        onClick = { floatingLayerMenu = false; bridge.commit(document.setLayerLocked(topLayer.key, !document.isLayerLocked(topLayer.key))) },
                    )
                    DropdownMenuItem(
                        text = { Text("削除", color = Color(0xFFFF6B73)) },
                        enabled = !document.isLayerLocked(topLayer.key) && !document.hasLockedDescendant(topLayer.key),
                        onClick = { floatingLayerMenu = false; bridge.commit(document.removeLayer(topLayer)) },
                    )
                }
            }
        }
        var addLayerMenu by remember { mutableStateOf(false) }
        Box {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF23252C))
                    .border(1.dp, Color(0xFF3A3D47), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                FilmTool(FilmIcon.Add, "レイヤーを追加", !busy, false, width = 38.dp) {
                    addLayerMenu = true
                }
            }
            DropdownMenu(
                expanded = addLayerMenu,
                onDismissRequest = { addLayerMenu = false },
                modifier = Modifier.editorGlass(18),
                containerColor = Color.Transparent,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                DropdownMenuItem(
                    text = { Text("画像レイヤー") },
                    enabled = layers.count { it is PhotoLayer.Image } < 8,
                    onClick = { addLayerMenu = false; layerSession = document; bridge.launchLayerPicker() },
                )
                DropdownMenuItem(
                    text = { Text("テキストレイヤー") },
                    onClick = { addLayerMenu = false; sheet = PhotoSheet.Text },
                )
                DropdownMenuItem(
                    text = { Text("シェイプレイヤー") },
                    enabled = layers.count { it is PhotoLayer.Image } < 8,
                    onClick = {
                        addLayerMenu = false
                        bridge.scope.launch {
                            val shapeFile = createDefaultShapeLayerFile(bridge.context)
                            bridge.commit(document.appendImage(PhotoImageLayer(shapeFile, scale = 0.45f)))
                        }
                    },
                )
                DropdownMenuItem(
                    text = { Text("調整レイヤー") },
                    enabled = document.adjustmentLayers.size < 16,
                    onClick = {
                        addLayerMenu = false
                        bridge.commit(document.appendAdjustment(PhotoAdjustmentLayer()))
                    },
                )
                DropdownMenuItem(
                    text = { Text("別の画像を開く") },
                    onClick = { addLayerMenu = false; bridge.onImport() },
                )
            }
        }
    }
}

/** 初期シェイプレイヤー用 PNG ファイルをキャッシュに生成する。 */
private suspend fun createDefaultShapeLayerFile(context: android.content.Context): ReferencedFile = withContext(Dispatchers.IO) {
    val w = 256
    val h = 256
    val pixels = renderPhotoShapeToPixels(
        width = w,
        height = h,
        preset = PhotoShapePreset.RoundedRectangle,
        fillColor = 0xFF31A8FF.toInt(),
    )
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, w, 0, 0, w, h)
    }
    val targetFile = File(context.cacheDir, "shape-${UUID.randomUUID()}.png")
    try {
        targetFile.outputStream().use { out ->
            check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
    } finally {
        if (!bmp.isRecycled) bmp.recycle()
    }
    ReferencedFile(
        uri = Uri.fromFile(targetFile),
        name = targetFile.name,
        mimeType = "image/png",
        type = ReferencedMediaType.Image,
        sizeBytes = targetFile.length(),
        widthPixels = w,
        heightPixels = h,
    )
}

/** Lightdesk マスクタブ右下のマスク追加フローティングボタン。 */
@Composable
private fun BoxScope.LightdeskMaskAddFab(bridge: PhotoWorkspaceUiBridge) {
    val document by bridge.documentState
    val busy by bridge.busyState
    var editingLinearMaskId by bridge.editingLinearMaskIdState
    var editingRadialMaskId by bridge.editingRadialMaskIdState
    var editingGradientKind by bridge.editingGradientKindState
    var sheet by bridge.sheetState
    var selectionPanel by bridge.selectionPanelState
    var maskAddMenu by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 12.dp, bottom = 58.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(LightdeskBlue)
                    .clickable(enabled = !busy) { maskAddMenu = true }
                    .testTag("lightdesk-mask-add")
                    .semantics { contentDescription = "マスクを追加" },
                contentAlignment = Alignment.Center,
            ) {
                Text("＋", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            DropdownMenu(
                expanded = maskAddMenu,
                onDismissRequest = { maskAddMenu = false },
                modifier = Modifier.editorGlass(18),
                containerColor = Color.Transparent,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                DropdownMenuItem(
                    text = { Text("被写体を選択") },
                    onClick = { maskAddMenu = false; bridge.ensureMask(PhotoMaskAction.Subject) },
                )
                DropdownMenuItem(
                    text = { Text("背景を選択") },
                    onClick = { maskAddMenu = false; bridge.ensureMask(PhotoMaskAction.Background) },
                )
                DropdownMenuItem(
                    text = { Text("線形グラデーション") },
                    onClick = {
                        maskAddMenu = false
                        val created = PhotoLinearGradientMask(name = "線形 ${document.linearMasks.size + 1}")
                        editingLinearMaskId = created.id
                        editingRadialMaskId = null
                        editingGradientKind = PhotoGradientMaskKind.Linear
                    },
                )
                DropdownMenuItem(
                    text = { Text("円形グラデーション") },
                    onClick = {
                        maskAddMenu = false
                        val created = PhotoRadialGradientMask(name = "円形 ${document.radialMasks.size + 1}")
                        editingRadialMaskId = created.id
                        editingLinearMaskId = null
                        editingGradientKind = PhotoGradientMaskKind.Radial
                    },
                )
                DropdownMenuItem(
                    text = { Text("部分補正マスク一覧") },
                    onClick = { maskAddMenu = false; sheet = PhotoSheet.GradientMask },
                )
                DropdownMenuItem(
                    text = { Text("選択範囲・ブラシ調整") },
                    onClick = { maskAddMenu = false; selectionPanel = true },
                )
            }
        }
    }
}

/** 選択・ブラシ・リキッド等のアクティブモード時ステータス＆操作バー。 */
@Composable
private fun PhotoModeContextBar(bridge: PhotoWorkspaceUiBridge) {
    val mode by bridge.modeState
    val document by bridge.documentState
    val target by bridge.targetState
    val source by bridge.sourceState
    val healing by bridge.healingState
    var spotDraft by bridge.spotDraftState
    var liquifyDraft by bridge.liquifyDraftState
    var previewDocument by bridge.previewDocumentState
    var cloneOffset by bridge.cloneOffsetState
    var selectionPanel by bridge.selectionPanelState
    val liquifyMode by bridge.liquifyModeState
    val mixerTargetDraft by bridge.mixerTargetDraftState
    val mixerTargetParameter by bridge.mixerTargetParameterState
    val mixerTargetMessage by bridge.mixerTargetMessageState

    val modeTitle = when (mode) {
        PhotoMode.Crop -> "切り抜く範囲をドラッグ"
        PhotoMode.Select -> "調整する領域をドラッグ"
        PhotoMode.Eyedropper -> "画像から色を採取"
        PhotoMode.Erase -> "消しゴム"
        PhotoMode.CloneSource -> "採取"
        PhotoMode.Clone -> if (healing) "修復ブラシ" else "スタンプ"
        PhotoMode.SpotHeal -> "タップ／短くドラッグ"
        PhotoMode.Lighten -> "明るく"
        PhotoMode.Darken -> "暗く"
        PhotoMode.ColorMix -> mixerTargetMessage ?: "${mixerTargetParameter.label}をドラッグ"
        PhotoMode.Liquify -> "自由リキッド：${liquifyMode.label}"
        else -> "ペイント"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .editorStudioPill(22, accented = mode == PhotoMode.ColorMix || mode == PhotoMode.Select)
            .padding(horizontal = 12.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mode == PhotoMode.SpotHeal || mode == PhotoMode.Liquify || mode == PhotoMode.ColorMix) {
            val cancelTag = when (mode) {
                PhotoMode.SpotHeal -> "photo-spot-heal-cancel"
                PhotoMode.Liquify -> "photo-liquify-cancel"
                else -> "photo-mixer-target-cancel"
            }
            TextButton(
                onClick = {
                    when (mode) {
                        PhotoMode.SpotHeal -> { spotDraft = null; previewDocument = null; bridge.selectMode(PhotoMode.View) }
                        PhotoMode.Liquify -> { liquifyDraft = null; bridge.liquifyUndoStack.clear(); previewDocument = null; bridge.selectMode(PhotoMode.View) }
                        else -> bridge.selectMode(PhotoMode.View)
                    }
                },
                modifier = Modifier.testTag(cancelTag),
            ) { Text("✕", color = Color(0xFFB3BAC8), fontSize = 15.sp, fontWeight = FontWeight.Medium) }
        }
        Text(
            modeTitle,
            Modifier.weight(1f).then(if (mode == PhotoMode.ColorMix) Modifier.testTag("photo-mixer-target-status") else Modifier),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        if (mode == PhotoMode.Clone) {
            TextButton(onClick = { cloneOffset = null; bridge.selectMode(PhotoMode.CloneSource) }, modifier = Modifier.testTag("photo-clone-sample")) { Text("採取") }
        }
        if (mode == PhotoMode.Liquify) {
            TextButton(onClick = {
                if (bridge.liquifyUndoStack.isNotEmpty()) {
                    val prev = bridge.liquifyUndoStack.removeAt(bridge.liquifyUndoStack.lastIndex)
                    liquifyDraft = prev
                    previewDocument = prev
                }
            }, enabled = bridge.liquifyUndoStack.isNotEmpty(), modifier = Modifier.testTag("photo-liquify-undo")) { Text("戻す") }
        }
        if (mode == PhotoMode.Select) {
            TextButton(onClick = { selectionPanel = true }, enabled = source != null, modifier = Modifier.testTag("photo-selection-shape")) { Text("形状") }
        }
        when (mode) {
            PhotoMode.SpotHeal -> TextButton(
                onClick = { spotDraft?.let { draft -> bridge.commit(draft); spotDraft = null; bridge.selectMode(PhotoMode.View) } },
                enabled = spotDraft != null,
                modifier = Modifier.testTag("photo-spot-heal-apply"),
            ) { Text("✓", color = if (spotDraft != null) EditorAccent else Color(0xFF5D6472), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            PhotoMode.Liquify -> TextButton(
                onClick = { liquifyDraft?.let { draft -> bridge.commit(draft); liquifyDraft = null; bridge.liquifyUndoStack.clear(); bridge.selectMode(PhotoMode.View) } },
                enabled = liquifyDraft != null,
                modifier = Modifier.testTag("photo-liquify-apply"),
            ) { Text("✓", color = if (liquifyDraft != null) EditorAccent else Color(0xFF5D6472), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            PhotoMode.ColorMix -> TextButton(
                onClick = {
                    mixerTargetDraft?.let { bridge.commit(document.withPhotoRegionalAdjustments(target, it)) }
                    bridge.selectMode(PhotoMode.View)
                },
                modifier = Modifier.testTag("photo-mixer-target-apply"),
            ) { Text("✓", color = EditorAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            else -> TextButton(onClick = { bridge.selectMode(if (mode == PhotoMode.Eyedropper) PhotoMode.Paint else PhotoMode.View) }) { Text("完了") }
        }
    }
    PhotoModeOptionsPanel(bridge)
}

/** モード別のパラメータ調整サブパネル（リキッド・選択・ブラシ・クローン・レタッチ）。 */
@Composable
private fun PhotoModeOptionsPanel(bridge: PhotoWorkspaceUiBridge) {
    val mode by bridge.modeState
    val document by bridge.documentState
    val busy by bridge.busyState
    val source by bridge.sourceState
    val rendered by bridge.renderedState
    val renderedRequest by bridge.renderedRequestState
    var colorRequest by bridge.colorRequestState
    var liquifyMode by bridge.liquifyModeState
    var liquifyRadiusRatio by bridge.liquifyRadiusRatioState
    var liquifyStrength by bridge.liquifyStrengthState
    var brushColor by bridge.brushColorState
    var brushSize by bridge.brushSizeState
    var brushOpacity by bridge.brushOpacityState
    var brushHardness by bridge.brushHardnessState
    var brushSmartScale by bridge.brushSmartScaleState
    var brushRoundness by bridge.brushRoundnessState
    var brushAngle by bridge.brushAngleState
    var cloneAligned by bridge.cloneAlignedState
    var cloneOffset by bridge.cloneOffsetState
    var cloneHardness by bridge.cloneHardnessState
    var cloneOpacity by bridge.cloneOpacityState
    var retouchRange by bridge.retouchRangeState
    var retouchExposure by bridge.retouchExposureState
    var retouchHardness by bridge.retouchHardnessState
    var retouchRoundness by bridge.retouchRoundnessState
    var retouchAngle by bridge.retouchAngleState
    var retouchProtectTones by bridge.retouchProtectTonesState

    if (mode == PhotoMode.Liquify) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).editorGlass(18).padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PhotoLiquifyMode.entries.forEach { candidate ->
                    FilterChip(selected = liquifyMode == candidate, onClick = { liquifyMode = candidate }, label = { Text(candidate.label) }, modifier = Modifier.testTag("photo-liquify-mode-${candidate.name.lowercase()}"))
                }
            }
            PhotoAdjustmentControl("半径", "${(liquifyRadiusRatio * 100).roundToInt()}%", liquifyRadiusRatio, 0.02f..0.35f, "photo-liquify-radius") { liquifyRadiusRatio = it }
            PhotoAdjustmentControl("強さ", "${(liquifyStrength * 100).roundToInt()}%", liquifyStrength, 0.05f..1f, "photo-liquify-strength") { liquifyStrength = it }
        }
    }
    if (mode == PhotoMode.Select) {
        PhotoSelectionCommands(
            document,
            !busy && source != null,
            onColorFill = {
                colorRequest = PhotoColorRequest(brushColor) { color -> bridge.commit(document.appendSelectedColorFill(color)) }
            },
        ) { command -> bridge.commit(document.applyPhotoSelection(command)) }
    }
    if (mode == PhotoMode.Paint || mode == PhotoMode.Erase || mode == PhotoMode.Clone || mode == PhotoMode.SpotHeal || mode == PhotoMode.Lighten || mode == PhotoMode.Darken) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).editorGlass(18).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (mode == PhotoMode.Paint) {
                listOf(android.graphics.Color.WHITE, android.graphics.Color.BLACK, 0xFFFF5D6C.toInt(), 0xFF5685FF.toInt()).forEach { color ->
                    Box(Modifier.padding(4.dp).size(25.dp).clip(RoundedCornerShape(12.dp)).background(Color(color)).border(if (color == brushColor) 2.dp else 1.dp, Color.LightGray, RoundedCornerShape(12.dp)).clickable { brushColor = color }.semantics { contentDescription = "ブラシ色 ${color.toUInt().toString(16)}" })
                }
                PhotoColorButton(brushColor, "photo-brush-color-picker") { colorRequest = PhotoColorRequest(brushColor) { brushColor = it } }
                FilmTool(FilmIcon.Eyedropper, "スポイト", !busy && source != null && renderedRequest == bridge.renderRequest, width = 64.dp, modifier = Modifier.testTag("photo-eyedropper-tool")) { bridge.selectMode(PhotoMode.Eyedropper) }
            }
            if (mode == PhotoMode.Clone) {
                FilterChip(selected = cloneAligned, onClick = { cloneAligned = !cloneAligned; cloneOffset = null }, label = { Text("整列") }, modifier = Modifier.testTag("photo-clone-aligned"))
            }
            Text("太さ ${(brushSize * 100).roundToInt()}%", fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
            Slider(
                brushSize,
                { brushSize = it },
                valueRange = .005f.. .15f,
                modifier = Modifier.weight(1f).then(
                    when (mode) {
                        PhotoMode.Clone -> Modifier.testTag("photo-clone-size")
                        PhotoMode.SpotHeal -> Modifier.testTag("photo-spot-heal-size")
                        PhotoMode.Lighten -> Modifier.testTag("photo-lighten-size")
                        PhotoMode.Darken -> Modifier.testTag("photo-darken-size")
                        else -> Modifier
                    },
                ),
            )
        }
    }
    if (mode == PhotoMode.Paint || mode == PhotoMode.Erase) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).editorGlass(18).padding(horizontal = 12.dp, vertical = 4.dp)) {
            if (mode == PhotoMode.Paint) {
                PhotoAdjustmentControl("不透明度", "${(brushOpacity * 100).roundToInt()}%", brushOpacity, 0.05f..1f, "photo-brush-opacity") { brushOpacity = it }
            }
            PhotoAdjustmentControl("硬さ", "${(brushHardness * 100).roundToInt()}%", brushHardness, 0f..1f, "photo-brush-hardness") { brushHardness = it }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = brushSmartScale, onClick = { brushSmartScale = !brushSmartScale }, label = { Text("ズーム連動") }, modifier = Modifier.testTag("photo-brush-smart-scale"))
                Text("真円 ${(brushRoundness * 100).roundToInt()}%", fontSize = 12.sp)
                Slider(brushRoundness, { brushRoundness = it }, valueRange = 0.1f..1f, modifier = Modifier.width(90.dp).testTag("photo-brush-roundness"))
                Text("角度 ${brushAngle.roundToInt()}°", fontSize = 12.sp)
                Slider(brushAngle, { brushAngle = it }, valueRange = -180f..180f, modifier = Modifier.width(90.dp).testTag("photo-brush-angle"))
            }
        }
    }
    if (mode == PhotoMode.Clone) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).editorGlass(18).padding(horizontal = 12.dp)) {
            PhotoAdjustmentControl("硬さ", "${(cloneHardness * 100).toInt()}%", cloneHardness, 0f..1f, "photo-clone-tool-hardness") { cloneHardness = it }
            PhotoAdjustmentControl("不透明度", "${(cloneOpacity * 100).toInt()}%", cloneOpacity, 0f..1f, "photo-clone-tool-opacity") { cloneOpacity = it }
        }
    }
    if (mode == PhotoMode.SpotHeal) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).editorGlass(18).padding(horizontal = 12.dp)) {
            PhotoAdjustmentControl("硬さ", "${(cloneHardness * 100).toInt()}%", cloneHardness, 0f..1f, "photo-spot-heal-hardness") { cloneHardness = it }
        }
    }
    if (mode == PhotoMode.Lighten || mode == PhotoMode.Darken) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).editorGlass(18).padding(horizontal = 12.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(PhotoRetouchRange.Midtones to "中間調", PhotoRetouchRange.Shadows to "シャドウ", PhotoRetouchRange.Highlights to "ハイライト").forEach { (range, label) ->
                    FilterChip(selected = retouchRange == range, onClick = { retouchRange = range }, label = { Text(label) }, modifier = Modifier.testTag("photo-retouch-range-${range.name.lowercase()}"))
                }
            }
            PhotoAdjustmentControl("露出", "${(retouchExposure * 10).roundToInt() / 10f} EV", retouchExposure, 0f..2f, "photo-retouch-exposure") { retouchExposure = it }
            PhotoAdjustmentControl("硬さ", "${(retouchHardness * 100).roundToInt()}%", retouchHardness, 0f..1f, "photo-retouch-hardness") { retouchHardness = it }
            PhotoAdjustmentControl("丸み", "${(retouchRoundness * 100).roundToInt()}%", retouchRoundness, .05f..1f, "photo-retouch-roundness") { retouchRoundness = it }
            PhotoAdjustmentControl("角度", "${retouchAngle.roundToInt()}°", retouchAngle, -180f..180f, "photo-retouch-angle") { retouchAngle = it }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("トーンを保護", Modifier.weight(1f), fontSize = 13.sp)
                Switch(checked = retouchProtectTones, onCheckedChange = { retouchProtectTones = it }, modifier = Modifier.testTag("photo-retouch-protect-tones"))
            }
        }
    }
}

/** Lightdesk 専用モード時のインライン調整ドロワーと下部ツールバー。 */
@Composable
private fun LightdeskInlineWorkspaceBar(bridge: PhotoWorkspaceUiBridge) {
    val document by bridge.documentState
    val target by bridge.targetState
    var lightdeskEditSub by bridge.lightdeskEditSubState
    var lightdeskInlineAdjust by bridge.lightdeskInlineAdjustState
    var lensBlurDraft by bridge.lensBlurDraftState
    var opticsDraft by bridge.opticsDraftState
    var profileDraftId by bridge.profileDraftIdState
    var profileDraftIntensity by bridge.profileDraftIntensityState
    var hdrDraft by bridge.hdrDraftState
    var previewDocument by bridge.previewDocumentState
    val inlineBgBlurDraftState = remember(bridge.file.uri, lightdeskEditSub, target) { mutableStateOf(document.backgroundBlur) }
    var inlineBgBlurDraft by inlineBgBlurDraftState

    fun commitInlineLightdeskState() {
        when (lightdeskEditSub) {
            LightdeskEditSubTab.Light,
            LightdeskEditSubTab.Color,
            LightdeskEditSubTab.Effects,
            LightdeskEditSubTab.Details -> {
                val base = document.withPhotoRegionalAdjustments(target, lightdeskInlineAdjust)
                val updated = if (lightdeskEditSub == LightdeskEditSubTab.Effects && target == PhotoTarget.Background) {
                    base.copy(backgroundBlur = inlineBgBlurDraft)
                } else {
                    base
                }
                if (updated != document) bridge.commit(updated)
            }
            LightdeskEditSubTab.Blur -> {
                val next = document.copy(lensBlur = lensBlurDraft)
                if (next != document) bridge.commit(next)
            }
            LightdeskEditSubTab.Lens -> {
                val next = document.copy(optics = opticsDraft)
                if (next != document) bridge.commit(next)
            }
            LightdeskEditSubTab.Profile -> {
                val next = document.copy(profileId = profileDraftId, profileIntensity = profileDraftIntensity)
                if (next != document) bridge.commit(next)
            }
            LightdeskEditSubTab.Hdr -> {
                val next = document.copy(hdr = hdrDraft)
                if (next != document) bridge.commit(next)
            }
            null -> Unit
        }
        previewDocument = null
    }

    fun openLightdeskSubTab(next: LightdeskEditSubTab?) {
        if (lightdeskEditSub != null && lightdeskEditSub != next) {
            commitInlineLightdeskState()
        }
        val targetTab = if (lightdeskEditSub == next) null else next
        lightdeskEditSub = targetTab
        if (targetTab != null) {
            lightdeskInlineAdjust = document.adjustments(target)
            inlineBgBlurDraft = document.backgroundBlur
            lensBlurDraft = document.lensBlur
            opticsDraft = document.optics
            profileDraftId = document.profileId
            profileDraftIntensity = document.profileIntensity
            hdrDraft = document.hdr
        } else {
            previewDocument = null
        }
    }

    LightdeskInlineDrawerCard(bridge, ::commitInlineLightdeskState, inlineBgBlurDraftState)
    val expanded by bridge.expandedState
    AnimatedVisibility(
        !expanded,
        enter = expandVertically(spring(dampingRatio = 1f, stiffness = 380f)) + fadeIn(),
        exit = shrinkVertically(spring(dampingRatio = 1f, stiffness = 380f)) + fadeOut(),
    ) {
        Column(Modifier.fillMaxWidth().background(Color(0xFF141518))) {
            HorizontalDivider(color = Color(0xFF23252C), thickness = 1.dp)
            LightdeskSubTabActionRow(bridge, ::openLightdeskSubTab)
            HorizontalDivider(color = Color(0xFF22242B), thickness = 1.dp)
            LightdeskPrimaryNavBar(bridge, ::commitInlineLightdeskState)
        }
    }
}

/** Lightdesk インラインドロワーの外枠とヘッダー。 */
@Composable
private fun LightdeskInlineDrawerCard(
    bridge: PhotoWorkspaceUiBridge,
    onCommitInlineState: () -> Unit,
    inlineBgBlurDraftState: MutableState<PhotoBackgroundBlur>,
) {
    val expanded by bridge.expandedState
    val mode by bridge.modeState
    val target by bridge.targetState
    var lightdeskEditSub by bridge.lightdeskEditSubState
    var lightdeskPrimary by bridge.lightdeskPrimaryState
    var lightdeskLightCurveMode by bridge.lightdeskLightCurveModeState
    var placingLensBlurFocus by bridge.placingLensBlurFocusState
    var previewDocument by bridge.previewDocumentState

    AnimatedVisibility(
        !expanded && mode == PhotoMode.View && (lightdeskEditSub != null || lightdeskPrimary == LightdeskPrimaryTab.Presets || lightdeskPrimary == LightdeskPrimaryTab.Mask),
        enter = expandVertically(spring(dampingRatio = 1f, stiffness = 380f)) + fadeIn(),
        exit = shrinkVertically(spring(dampingRatio = 1f, stiffness = 380f)) + fadeOut(),
    ) {
        val drawerTitle = lightdeskEditSub?.label ?: lightdeskPrimary.label
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp)
                .heightIn(min = 148.dp, max = 250.dp)
                .editorGlass(22)
                .testTag("lightdesk-inline-drawer"),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        placingLensBlurFocus = false
                        lightdeskEditSub = null
                        if (lightdeskPrimary == LightdeskPrimaryTab.Presets || lightdeskPrimary == LightdeskPrimaryTab.Mask) {
                            lightdeskPrimary = LightdeskPrimaryTab.Edit
                        }
                        previewDocument = null
                    },
                    modifier = Modifier.testTag("lightdesk-drawer-cancel"),
                ) { Text("✕", color = Color(0xFF9EA5B5), fontSize = 15.sp) }
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(drawerTitle, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (target != PhotoTarget.All) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when (target) {
                                PhotoTarget.Subject -> "被写体"
                                PhotoTarget.Background -> "背景"
                                PhotoTarget.All -> ""
                            },
                            color = LightdeskBlue,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                if (lightdeskEditSub == LightdeskEditSubTab.Light) {
                    FilterChip(
                        selected = lightdeskLightCurveMode,
                        onClick = { lightdeskLightCurveMode = !lightdeskLightCurveMode },
                        label = { Text("カーブ", fontSize = 12.sp) },
                        modifier = Modifier.testTag("lightdesk-light-curves-toggle"),
                    )
                }
                TextButton(
                    onClick = {
                        placingLensBlurFocus = false
                        onCommitInlineState()
                        lightdeskEditSub = null
                        if (lightdeskPrimary == LightdeskPrimaryTab.Presets || lightdeskPrimary == LightdeskPrimaryTab.Mask) {
                            lightdeskPrimary = LightdeskPrimaryTab.Edit
                        }
                    },
                    modifier = Modifier.testTag("lightdesk-drawer-apply"),
                ) { Text("✓", color = LightdeskBlue, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            }
            LightdeskInlineDrawerBody(bridge, inlineBgBlurDraftState)
        }
    }
}

/** Lightdesk インラインドロワー内部の各調整コントロール。 */
@Composable
private fun ColumnScope.LightdeskInlineDrawerBody(
    bridge: PhotoWorkspaceUiBridge,
    inlineBgBlurDraftState: MutableState<PhotoBackgroundBlur>,
) {
    val document by bridge.documentState
    var target by bridge.targetState
    val source by bridge.sourceState
    val mask by bridge.maskState
    val busy by bridge.busyState
    var message by bridge.messageState
    var previewDocument by bridge.previewDocumentState
    var lightdeskEditSub by bridge.lightdeskEditSubState
    val lightdeskPrimary by bridge.lightdeskPrimaryState
    var lightdeskInlineAdjust by bridge.lightdeskInlineAdjustState
    var lightdeskInlineColorTab by bridge.lightdeskInlineColorTabState
    var lightdeskInlineGradingBand by bridge.lightdeskInlineGradingBandState
    val lightdeskLightCurveMode by bridge.lightdeskLightCurveModeState
    var inlineBgBlurDraft by inlineBgBlurDraftState
    var lensBlurDraft by bridge.lensBlurDraftState
    var lensBlurDepthOverlay by bridge.lensBlurDepthOverlayState
    var placingLensBlurFocus by bridge.placingLensBlurFocusState
    var opticsDraft by bridge.opticsDraftState
    var profileDraftId by bridge.profileDraftIdState
    var profileDraftIntensity by bridge.profileDraftIntensityState
    var profileState by bridge.profileState
    var mixerTargetStart by bridge.mixerTargetStartState
    var mixerTargetDraft by bridge.mixerTargetDraftState
    var mixerTargetParameter by bridge.mixerTargetParameterState
    var mixerTargetMessage by bridge.mixerTargetMessageState
    var editingLinearMaskId by bridge.editingLinearMaskIdState
    var editingRadialMaskId by bridge.editingRadialMaskIdState
    var editingGradientKind by bridge.editingGradientKindState
    val preferencesState by bridge.preferencesState

    Column(
        Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (lightdeskEditSub) {
            LightdeskEditSubTab.Light -> {
                if (lightdeskLightCurveMode) {
                    PhotoCurveControls(lightdeskInlineAdjust.curves) { curves ->
                        val updated = lightdeskInlineAdjust.copy(curves = curves)
                        lightdeskInlineAdjust = updated
                        previewDocument = document.withPhotoRegionalAdjustments(target, updated)
                    }
                } else {
                    LightdeskInlineBasicAdjustments(bridge)
                }
            }
            LightdeskEditSubTab.Color -> {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val isMono = lightdeskInlineAdjust.saturation <= 0.05f
                    FilterChip(
                        selected = isMono,
                        onClick = {
                            val updated = lightdeskInlineAdjust.copy(saturation = if (isMono) 1f else 0f)
                            lightdeskInlineAdjust = updated
                            previewDocument = document.withPhotoRegionalAdjustments(target, updated)
                        },
                        label = { Text("白黒", fontSize = 12.sp) },
                        modifier = Modifier.testTag("lightdesk-color-bw"),
                    )
                    listOf(0 to "基本", 3 to "色調整", 2 to "ミキサー").forEach { (idx, label) ->
                        FilterChip(
                            selected = lightdeskInlineColorTab == idx,
                            onClick = { lightdeskInlineColorTab = idx },
                            label = { Text(label, fontSize = 12.sp) },
                            modifier = Modifier.testTag("lightdesk-color-tab-$idx"),
                        )
                    }
                }
                when (lightdeskInlineColorTab) {
                    2 -> PhotoMixerControls(
                        value = lightdeskInlineAdjust.mixer,
                        onChange = { nextMixer ->
                            val updated = lightdeskInlineAdjust.copy(mixer = nextMixer)
                            lightdeskInlineAdjust = updated
                            previewDocument = document.withPhotoRegionalAdjustments(target, updated)
                        },
                        onTargetAdjust = if (source != null) ({ parameter ->
                            mixerTargetStart = lightdeskInlineAdjust
                            mixerTargetDraft = lightdeskInlineAdjust
                            mixerTargetParameter = parameter
                            mixerTargetMessage = "色がある位置をドラッグ"
                            previewDocument = document.withPhotoRegionalAdjustments(target, lightdeskInlineAdjust)
                            lightdeskEditSub = null
                            bridge.selectMode(PhotoMode.ColorMix)
                        }) else null,
                    )
                    3 -> {
                        PhotoGradingBandTabs(lightdeskInlineGradingBand) { lightdeskInlineGradingBand = it }
                        PhotoGradingControls(lightdeskInlineAdjust.grading, lightdeskInlineGradingBand) { nextGrading ->
                            val updated = lightdeskInlineAdjust.copy(grading = nextGrading)
                            lightdeskInlineAdjust = updated
                            previewDocument = document.withPhotoRegionalAdjustments(target, updated)
                        }
                    }
                    else -> LightdeskInlineBasicAdjustments(bridge)
                }
            }
            LightdeskEditSubTab.Blur -> {
                PhotoLensBlurControls(
                    value = lensBlurDraft,
                    placingFocus = placingLensBlurFocus,
                    depthOverlay = lensBlurDepthOverlay,
                    onPlaceFocus = { placingLensBlurFocus = !placingLensBlurFocus },
                    onDepthOverlayChange = { lensBlurDepthOverlay = it },
                    onChange = { nextBlur ->
                        lensBlurDraft = nextBlur
                        previewDocument = document.copy(lensBlur = nextBlur)
                    },
                )
            }
            LightdeskEditSubTab.Effects -> {
                if (target == PhotoTarget.Background) {
                    PhotoBackgroundBlurControls(inlineBgBlurDraft) { nextBgBlur ->
                        inlineBgBlurDraft = nextBgBlur
                        previewDocument = document.withPhotoRegionalAdjustments(target, lightdeskInlineAdjust).copy(backgroundBlur = nextBgBlur)
                    }
                }
                PhotoEffectsControls(lightdeskInlineAdjust) { update ->
                    val updated = update(lightdeskInlineAdjust)
                    lightdeskInlineAdjust = updated
                    previewDocument = document.withPhotoRegionalAdjustments(target, updated)
                }
            }
            LightdeskEditSubTab.Details -> {
                PhotoDetailControls(lightdeskInlineAdjust) { update ->
                    val updated = update(lightdeskInlineAdjust)
                    lightdeskInlineAdjust = updated
                    previewDocument = document.withPhotoRegionalAdjustments(target, updated)
                }
            }
            LightdeskEditSubTab.Lens -> {
                PhotoOpticsControls(opticsDraft) { nextOptics ->
                    opticsDraft = nextOptics
                    previewDocument = document.copy(optics = nextOptics)
                }
            }
            LightdeskEditSubTab.Profile -> {
                val visibleProfiles = PhotoBuiltInProfiles.all.filter { it.id !in profileState.hiddenIds }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = profileDraftId == null,
                        onClick = {
                            profileDraftId = null
                            previewDocument = document.copy(profileId = null, profileIntensity = profileDraftIntensity)
                        },
                        label = { Text("なし") },
                    )
                    visibleProfiles.forEach { profile ->
                        FilterChip(
                            selected = profileDraftId == profile.id,
                            onClick = {
                                profileDraftId = profile.id
                                previewDocument = document.copy(profileId = profile.id, profileIntensity = profileDraftIntensity)
                            },
                            label = { Text(profile.name) },
                        )
                    }
                }
                profileDraftId?.let { pid ->
                    PhotoAdjustmentControl(
                        "強度",
                        "${(profileDraftIntensity * 100).roundToInt()}%",
                        profileDraftIntensity,
                        0f..1.5f,
                        "lightdesk-profile-intensity",
                    ) {
                        profileDraftIntensity = it
                        previewDocument = document.copy(profileId = pid, profileIntensity = it)
                    }
                    val isFav = pid in profileState.favoriteIds
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            val nextFav = if (isFav) profileState.favoriteIds - pid else profileState.favoriteIds + pid
                            profileState = profileState.copy(favoriteIds = nextFav)
                            bridge.scope.launch { bridge.profileStore.saveState(profileState) }
                        }) { Text(if (isFav) "お気に入り解除" else "お気に入り") }
                        TextButton(onClick = {
                            profileState = profileState.copy(hiddenIds = profileState.hiddenIds + pid)
                            profileDraftId = null
                            previewDocument = document.copy(profileId = null, profileIntensity = profileDraftIntensity)
                            bridge.scope.launch { bridge.profileStore.saveState(profileState) }
                        }) { Text("非表示") }
                    }
                }
            }
            LightdeskEditSubTab.Hdr -> LightdeskHdrInlineControls(bridge)
            null -> {
                if (lightdeskPrimary == LightdeskPrimaryTab.Presets) {
                    PhotoPresetSheetContent(
                        file = bridge.file,
                        canUseCurrentAdjustments = source != null,
                        canUseEmbeddedDng = bridge.file.name.endsWith(".dng", ignoreCase = true),
                        document = document,
                        preferencesState = preferencesState,
                        onApplyAdjustments = { nextAll -> bridge.commit(document.copy(all = nextAll)) },
                        onMessage = { message = it },
                    )
                } else if (lightdeskPrimary == LightdeskPrimaryTab.Mask) {
                    val regionAvailable = document.regionalCaptured || document.selection != null || document.selectionMask != null || mask != null
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(PhotoTarget.All to "全体", PhotoTarget.Subject to "被写体", PhotoTarget.Background to "背景").forEach { (photoTarget, label) ->
                            FilterChip(
                                selected = target == photoTarget,
                                onClick = { target = photoTarget },
                                enabled = photoTarget == PhotoTarget.All || regionAvailable,
                                label = { Text(label) },
                                modifier = Modifier.testTag("lightdesk-mask-target-${photoTarget.name}"),
                            )
                        }
                    }
                    PhotoGradientMaskListContent(
                        document = document,
                        hasSource = source != null,
                        onAddLinear = {
                            val created = PhotoLinearGradientMask(name = "線形 ${document.linearMasks.size + 1}")
                            editingLinearMaskId = created.id
                            editingRadialMaskId = null
                            editingGradientKind = PhotoGradientMaskKind.Linear
                        },
                        onAddRadial = {
                            val created = PhotoRadialGradientMask(name = "円形 ${document.radialMasks.size + 1}")
                            editingRadialMaskId = created.id
                            editingLinearMaskId = null
                            editingGradientKind = PhotoGradientMaskKind.Radial
                        },
                        onEditLinear = { id ->
                            editingLinearMaskId = id
                            editingRadialMaskId = null
                            editingGradientKind = PhotoGradientMaskKind.Linear
                        },
                        onEditRadial = { id ->
                            editingRadialMaskId = id
                            editingLinearMaskId = null
                            editingGradientKind = PhotoGradientMaskKind.Radial
                        },
                        onCommit = { bridge.commit(it) },
                    )
                }
            }
        }
    }
}

/** Lightdesk のライト/カラー両タブで共通利用する基本露出・ホワイトバランス操作。 */
@Composable
private fun LightdeskInlineBasicAdjustments(bridge: PhotoWorkspaceUiBridge) {
    val document by bridge.documentState
    val target by bridge.targetState
    val source by bridge.sourceState
    val rendered by bridge.renderedState
    val renderedRequest by bridge.renderedRequestState
    val mask by bridge.maskState
    val busy by bridge.busyState
    var message by bridge.messageState
    var previewDocument by bridge.previewDocumentState
    var whiteBalancePicker by bridge.whiteBalancePickerState
    var lightdeskInlineAdjust by bridge.lightdeskInlineAdjustState

    PhotoBasicAdjustments(
        value = lightdeskInlineAdjust,
        onAutoWhiteBalance = {
            bridge.scope.launch {
                try {
                    val orig = source ?: return@launch
                    val res = bridge.whiteBalanceProvider(orig, document, target, mask)
                    if (res != null) {
                        val updated = res.applyTo(lightdeskInlineAdjust)
                        lightdeskInlineAdjust = updated
                        previewDocument = document.withPhotoRegionalAdjustments(target, updated)
                    } else {
                        message = "推定に使える画素がありません"
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    message = error.message ?: "ホワイトバランスを推定できませんでした"
                }
            }
        },
        onWhiteBalanceAsShot = {
            val baselineWb = bridge.sessionBaseline.adjustments(target)
            val updated = lightdeskInlineAdjust.copy(
                temperature = baselineWb.temperature,
                tint = baselineWb.tint,
            )
            lightdeskInlineAdjust = updated
            previewDocument = document.withPhotoRegionalAdjustments(target, updated)
        },
        whiteBalanceEnabled = source != null && !busy,
        onWhiteBalanceSample = rendered?.takeIf { renderedRequest == bridge.renderRequest && !it.isRecycled }?.let { bmp ->
            {
                whiteBalancePicker = PhotoWhiteBalancePickerRequest(bmp) { delta ->
                    val updated = addPhotoWhiteBalance(lightdeskInlineAdjust, delta)
                    lightdeskInlineAdjust = updated
                    previewDocument = document.withPhotoRegionalAdjustments(target, updated)
                }
            }
        },
        whiteBalanceSampleEnabled = renderedRequest == bridge.renderRequest && rendered != null,
    ) { updated ->
        lightdeskInlineAdjust = updated
        previewDocument = document.withPhotoRegionalAdjustments(target, updated)
    }
}

/** Lightdesk インラインドロワー内の HDR 調整と 32-bit DNG 保存・共有操作。 */
@Composable
private fun LightdeskHdrInlineControls(bridge: PhotoWorkspaceUiBridge) {
    val document by bridge.documentState
    var hdrDraft by bridge.hdrDraftState
    var previewDocument by bridge.previewDocumentState
    var busy by bridge.busyState
    var job by bridge.jobState
    var message by bridge.messageState

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("HDR編集・書き出し")
        Switch(
            checked = hdrDraft.enabled,
            onCheckedChange = {
                hdrDraft = hdrDraft.copy(enabled = it)
                previewDocument = document.copy(hdr = hdrDraft)
            },
        )
    }
    if (hdrDraft.enabled) {
        PhotoAdjustmentControl(
            "ヘッドルーム",
            "${(hdrDraft.headroom * 100).roundToInt()}%",
            hdrDraft.headroom,
            0f..1f,
            "lightdesk-hdr-headroom",
        ) {
            hdrDraft = hdrDraft.copy(headroom = it)
            previewDocument = document.copy(hdr = hdrDraft)
        }
    }
    val inlineCompanionDng = remember(bridge.file.uri) {
        if (bridge.file.uri.scheme == "file") {
            bridge.file.uri.path?.let { path ->
                val src = File(path)
                File(src.parentFile, src.nameWithoutExtension + ".dng").takeIf { it.isFile }
            }
        } else null
    }
    if (inlineCompanionDng != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    if (busy) return@OutlinedButton
                    bridge.scope.launch {
                        busy = true
                        try {
                            val savedName = withContext(Dispatchers.IO) {
                                MediaFileEngine(bridge.context).publishFile(inlineCompanionDng, "image/x-adobe-dng")
                            }
                            message = "$savedName を保存しました"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            message = "32-bit DNGを保存できませんでした"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.weight(1f).testTag("photo-hdr-save-dng"),
            ) { Text("32-bit DNG保存") }
            OutlinedButton(
                onClick = {
                    if (busy) return@OutlinedButton
                    job = bridge.scope.launch {
                        busy = true
                        try {
                            val shared = withContext(Dispatchers.IO) {
                                val directory = File(bridge.context.cacheDir, "photo-edit-share").apply { mkdirs() }
                                directory.listFiles().orEmpty().filter { it.isFile && it.lastModified() < System.currentTimeMillis() - 86_400_000L }.forEach { it.delete() }
                                inlineCompanionDng.copyTo(File(directory, "PhotoHDR-${UUID.randomUUID()}.dng"))
                            }
                            val shareUri = FileProvider.getUriForFile(bridge.context, "${bridge.context.packageName}.qr-images", shared)
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "image/x-adobe-dng"
                                putExtra(Intent.EXTRA_STREAM, shareUri)
                                clipData = android.content.ClipData.newRawUri("32-bit Linear DNG", shareUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            bridge.context.startActivity(Intent.createChooser(intent, "32-bit DNGを共有"))
                            message = null
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            message = "32-bit DNGを共有できませんでした"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.weight(1f).testTag("photo-hdr-share-dng"),
            ) { Text("DNG共有") }
        }
    }
}

/** Lightdesk 各プライマリタブに対応する横スクロールツールストリップ。 */
@Composable
private fun LightdeskSubTabActionRow(
    bridge: PhotoWorkspaceUiBridge,
    onOpenSubTab: (LightdeskEditSubTab?) -> Unit,
) {
    val lightdeskPrimary by bridge.lightdeskPrimaryState
    val lightdeskEditSub by bridge.lightdeskEditSubState
    val document by bridge.documentState
    val busy by bridge.busyState
    val source by bridge.sourceState
    val spotDraft by bridge.spotDraftState
    val preferencesState by bridge.preferencesStateStateShim()
    var preferencesDraft by bridge.preferencesDraftState
    var sheet by bridge.sheetState
    var geometryDraft by bridge.geometryDraftState
    var selectionPanel by bridge.selectionPanelState
    var editingLinearMaskId by bridge.editingLinearMaskIdState
    var editingRadialMaskId by bridge.editingRadialMaskIdState
    var editingGradientKind by bridge.editingGradientKindState
    var healing by bridge.healingState
    var cloneSource by bridge.cloneSourceState
    var cloneOffset by bridge.cloneOffsetState
    var cloneCursor by bridge.cloneCursorState

    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF18191D))
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .horizontalScroll(rememberScrollState())
            .testTag(if (lightdeskPrimary == LightdeskPrimaryTab.Actions) "photo-quick-tools" else "photo-tools"),
        horizontalArrangement = Arrangement.Center,
    ) {
        when (lightdeskPrimary) {
            LightdeskPrimaryTab.Actions -> {
                Box(Modifier.testTag("photo-auto").semantics { selected = document.all.automatic }) {
                    FilmTool(FilmIcon.Auto, "自動", !busy && spotDraft == null && source != null, active = document.all.automatic) {
                        bridge.commit(document.copy(all = document.all.copy(automatic = !document.all.automatic)))
                    }
                }
                Box(Modifier.testTag("photo-enhance").semantics { selected = document.all.enhanced }) {
                    FilmTool(FilmIcon.Enhance, "強化", !busy && spotDraft == null && source != null, active = document.all.enhanced) {
                        bridge.commit(document.copy(all = document.all.copy(enhanced = !document.all.enhanced)))
                    }
                }
                FilmTool(FilmIcon.Auto, "シーン補正", !busy && source != null, modifier = Modifier.testTag("photo-quick-scene")) {
                    source?.let { bmp -> bridge.commit(document.copy(all = computeSceneEnhancement(bmp, document.all))) }
                }
                FilmTool(FilmIcon.Subject, "人物補正", !busy && source != null, modifier = Modifier.testTag("photo-quick-people")) {
                    bridge.applyPeopleQuickRetouchAction()
                }
                FilmTool(FilmIcon.Subject, "被写体", !busy && source != null) { bridge.ensureMask(PhotoMaskAction.Subject) }
                FilmTool(FilmIcon.Background, "背景", !busy && source != null) { bridge.ensureMask(PhotoMaskAction.Background) }
                FilmTool(FilmIcon.Animate, "アニメーション化", !busy && source != null, width = 120.dp) { sheet = PhotoSheet.Export }
                FilmTool(FilmIcon.Effect, "設定", !busy, modifier = Modifier.testTag("photo-prefs-open")) {
                    preferencesDraft = preferencesState; sheet = PhotoSheet.Preferences
                }
            }
            LightdeskPrimaryTab.Presets -> {
                FilmTool(FilmIcon.Filter, "詳細プリセット", !busy, modifier = Modifier.testTag("photo-preset-open")) { sheet = PhotoSheet.Preset }
                FilmTool(FilmIcon.Effect, "設定", !busy, modifier = Modifier.testTag("photo-prefs-open")) { preferencesDraft = preferencesState; sheet = PhotoSheet.Preferences }
            }
            LightdeskPrimaryTab.Crop -> {
                FilmTool(FilmIcon.Trim, "切り抜き", !busy) { bridge.selectMode(PhotoMode.View); geometryDraft = document }
                FilmTool(FilmIcon.Rotate, "90°回転", !busy && source != null) { bridge.commit(document.copy(rotation = (document.rotation + 1) % 4)) }
                FilmTool(FilmIcon.Mirror, "ミラー", !busy && source != null) { bridge.commit(document.copy(mirror = !document.mirror)) }
                FilmTool(FilmIcon.Flip, "上下反転", !busy && source != null) { bridge.commit(document.copy(flip = !document.flip)) }
            }
            LightdeskPrimaryTab.Mask -> {
                FilmTool(FilmIcon.Subject, "被写体", !busy && source != null) { bridge.ensureMask(PhotoMaskAction.Subject) }
                FilmTool(FilmIcon.Background, "背景", !busy && source != null) { bridge.ensureMask(PhotoMaskAction.Background) }
                FilmTool(FilmIcon.Brush, "選択調整", !busy && source != null, modifier = Modifier.testTag("lightdesk-mask-refine")) { selectionPanel = true }
                FilmTool(FilmIcon.Add, "線形", !busy && source != null) {
                    val created = PhotoLinearGradientMask(name = "線形 ${document.linearMasks.size + 1}")
                    editingLinearMaskId = created.id
                    editingRadialMaskId = null
                    editingGradientKind = PhotoGradientMaskKind.Linear
                }
                FilmTool(FilmIcon.Effect, "円形", !busy && source != null) {
                    val created = PhotoRadialGradientMask(name = "円形 ${document.radialMasks.size + 1}")
                    editingRadialMaskId = created.id
                    editingLinearMaskId = null
                    editingGradientKind = PhotoGradientMaskKind.Radial
                }
                FilmTool(FilmIcon.Subject, "部分一覧", !busy && source != null) { sheet = PhotoSheet.GradientMask }
            }
            LightdeskPrimaryTab.Edit -> {
                Box(Modifier.testTag("photo-auto").semantics { selected = document.all.automatic }) {
                    FilmTool(FilmIcon.Auto, "自動", !busy && spotDraft == null && source != null, active = document.all.automatic) {
                        bridge.commit(document.copy(all = document.all.copy(automatic = !document.all.automatic)))
                    }
                }
                FilmTool(FilmIcon.Adjust, "ライト", !busy && source != null, modifier = Modifier.testTag("lightdesk-sub-light"), active = lightdeskEditSub == LightdeskEditSubTab.Light) {
                    onOpenSubTab(LightdeskEditSubTab.Light)
                }
                FilmTool(FilmIcon.Filter, "カラー", !busy && source != null, modifier = Modifier.testTag("lightdesk-sub-color"), active = lightdeskEditSub == LightdeskEditSubTab.Color) {
                    onOpenSubTab(LightdeskEditSubTab.Color)
                }
                FilmTool(FilmIcon.Effect, "ぼかし", !busy && source != null, modifier = Modifier.testTag("photo-lens-blur-open"), active = lightdeskEditSub == LightdeskEditSubTab.Blur) {
                    onOpenSubTab(LightdeskEditSubTab.Blur)
                }
                FilmTool(FilmIcon.Effect, "効果", !busy && source != null, modifier = Modifier.testTag("lightdesk-sub-effects"), active = lightdeskEditSub == LightdeskEditSubTab.Effects) {
                    onOpenSubTab(LightdeskEditSubTab.Effects)
                }
                FilmTool(FilmIcon.Detail, "ディテール", !busy && source != null, modifier = Modifier.testTag("lightdesk-sub-details"), active = lightdeskEditSub == LightdeskEditSubTab.Details) {
                    onOpenSubTab(LightdeskEditSubTab.Details)
                }
                FilmTool(FilmIcon.Optics, "レンズ", !busy && source != null, modifier = Modifier.testTag("lightdesk-sub-lens"), active = lightdeskEditSub == LightdeskEditSubTab.Lens) {
                    onOpenSubTab(LightdeskEditSubTab.Lens)
                }
                FilmTool(FilmIcon.Effect, "プロファイル", !busy && source != null, modifier = Modifier.testTag("photo-profile-open"), active = lightdeskEditSub == LightdeskEditSubTab.Profile) {
                    onOpenSubTab(LightdeskEditSubTab.Profile)
                }
                FilmTool(FilmIcon.Adjust, "HDR", !busy && source != null, modifier = Modifier.testTag("photo-hdr-open"), active = lightdeskEditSub == LightdeskEditSubTab.Hdr) {
                    onOpenSubTab(LightdeskEditSubTab.Hdr)
                }
                FilmTool(FilmIcon.Effect, "設定", !busy, modifier = Modifier.testTag("photo-prefs-open")) {
                    preferencesDraft = preferencesState; sheet = PhotoSheet.Preferences
                }
            }
            LightdeskPrimaryTab.Retouch -> {
                FilmTool(FilmIcon.SpotHeal, "スポット修復", !busy && source != null, modifier = Modifier.testTag("photo-spot-heal-tool")) { bridge.selectMode(PhotoMode.SpotHeal) }
                FilmTool(FilmIcon.Heal, "修復ブラシ", !busy && source != null) { healing = true; cloneSource = null; cloneOffset = null; cloneCursor = null; bridge.selectMode(PhotoMode.CloneSource) }
                FilmTool(FilmIcon.Stamp, "スタンプ", !busy && source != null) { healing = false; cloneSource = null; cloneOffset = null; cloneCursor = null; bridge.selectMode(PhotoMode.CloneSource) }
                FilmTool(FilmIcon.Background, "背景を削除", !busy) { if (document.removeBackground) bridge.commit(document.copy(removeBackground = false)) else bridge.ensureMask(PhotoMaskAction.Remove) }
            }
        }
    }
}

/** Lightdesk 下端のプライマリナビゲーションタブバー。 */
@Composable
private fun LightdeskPrimaryNavBar(
    bridge: PhotoWorkspaceUiBridge,
    onCommitInlineState: () -> Unit,
) {
    var lightdeskPrimary by bridge.lightdeskPrimaryState
    var lightdeskEditSub by bridge.lightdeskEditSubState
    var geometryDraft by bridge.geometryDraftState
    val document by bridge.documentState
    val busy by bridge.busyState
    val source by bridge.sourceState

    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF121316))
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("lightdesk-bottom-nav"),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(
            LightdeskPrimaryTab.Actions to FilmIcon.Auto,
            LightdeskPrimaryTab.Presets to FilmIcon.Filter,
            LightdeskPrimaryTab.Crop to FilmIcon.Trim,
            LightdeskPrimaryTab.Edit to FilmIcon.Adjust,
            LightdeskPrimaryTab.Mask to FilmIcon.Subject,
            LightdeskPrimaryTab.Retouch to FilmIcon.Heal,
        ).forEach { (tab, icon) ->
            val selected = lightdeskPrimary == tab
            val interaction = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .weight(1f)
                    .height(42.dp)
                    .testTag("lightdesk-tab-${tab.name.lowercase()}")
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = !busy,
                    ) {
                        if (lightdeskEditSub != null) onCommitInlineState()
                        lightdeskEditSub = null
                        lightdeskPrimary = tab
                        if (tab == LightdeskPrimaryTab.Crop && source != null) {
                            bridge.selectMode(PhotoMode.View)
                            geometryDraft = document
                        }
                    }
                    .semantics { contentDescription = tab.label },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(width = 46.dp, height = 36.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) LightdeskBlue else Color.Transparent)
                        .then(
                            if (selected) Modifier.border(0.9.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                            else Modifier,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    FilmIconImage(
                        icon = icon,
                        tint = if (selected) Color.White else Color(0xFFA2A8B6),
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
        }
    }
}

private fun PhotoWorkspaceUiBridge.preferencesStateStateShim(): MutableState<PhotoPreferences> = preferencesState

/** Photodesk / 統合モード下部のツールバーとクイック操作ストリップ。 */
@Composable
private fun PhotodeskBottomToolBars(bridge: PhotoWorkspaceUiBridge) {
    val showPhotoshopTools = bridge.showPhotoshopTools
    val showLightroomTools = bridge.showLightroomTools
    val document by bridge.documentState
    val expanded by bridge.expandedState
    val busy by bridge.busyState
    val source by bridge.sourceState
    val spotDraft by bridge.spotDraftState
    val preferencesState by bridge.preferencesState
    var pendingMask by bridge.pendingMaskState
    var target by bridge.targetState
    var sheet by bridge.sheetState
    var opticsDraft by bridge.opticsDraftState
    var faceDraft by bridge.faceDraftState
    var faceEditing by bridge.faceEditingState
    var liquifyDraft by bridge.liquifyDraftState
    var profileDraftId by bridge.profileDraftIdState
    var profileDraftIntensity by bridge.profileDraftIntensityState
    var hdrDraft by bridge.hdrDraftState
    var preferencesDraft by bridge.preferencesDraftState
    var geometryDraft by bridge.geometryDraftState
    var layerSession by bridge.layerSessionState
    var healing by bridge.healingState
    var cloneSource by bridge.cloneSourceState
    var cloneOffset by bridge.cloneOffsetState
    var cloneCursor by bridge.cloneCursorState
    var lensBlurDraft by bridge.lensBlurDraftState
    var lensBlurDepthOverlay by bridge.lensBlurDepthOverlayState
    var placingLensBlurFocus by bridge.placingLensBlurFocusState

    AnimatedVisibility(!expanded, enter = expandVertically(spring(dampingRatio = 1f, stiffness = 380f)) + fadeIn(), exit = shrinkVertically(spring(dampingRatio = 1f, stiffness = 380f)) + fadeOut()) {
        Column(Modifier.fillMaxWidth().background(EditorBackground)) {
            if (!showPhotoshopTools) {
                HorizontalDivider(color = EditorDivider, thickness = 1.dp)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (showPhotoshopTools) {
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp).editorStudioPill(20)
                        } else {
                            Modifier.background(EditorBackground)
                        },
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .horizontalScroll(rememberScrollState())
                    .testTag("photo-tools"),
                horizontalArrangement = Arrangement.Center,
            ) {
                if (showPhotoshopTools) FilmTool(FilmIcon.Subject, "領域を選択", !busy) { pendingMask = null; bridge.selectMode(PhotoMode.Select) }
                FilmTool(FilmIcon.Adjust, "色調補正", !busy && source != null) { target = PhotoTarget.All; sheet = PhotoSheet.Adjust }
                FilmTool(FilmIcon.Effect, "効果", !busy && source != null) { sheet = PhotoSheet.Effects }
                FilmTool(FilmIcon.Detail, "ディテール", !busy && source != null) { target = PhotoTarget.All; sheet = PhotoSheet.Details }
                FilmTool(FilmIcon.Subject, "マスク", !busy && source != null, modifier = Modifier.testTag("photo-gradient-masks-open")) { sheet = PhotoSheet.GradientMask }
                FilmTool(FilmIcon.Optics, "レンズ補正", !busy && source != null) { opticsDraft = document.optics; sheet = PhotoSheet.Optics }
                if (showPhotoshopTools) {
                    FilmTool(FilmIcon.Subject, "顔", !busy && source != null, modifier = Modifier.testTag("photo-face-open")) { faceDraft = document.faceLiquify; faceEditing = true }
                    FilmTool(FilmIcon.Effect, "リキッド", !busy && source != null, modifier = Modifier.testTag("photo-liquify-tool")) { liquifyDraft = document; bridge.liquifyUndoStack.clear(); bridge.selectMode(PhotoMode.Liquify) }
                }
                if (showLightroomTools) {
                    FilmTool(FilmIcon.Effect, "プロファイル", !busy && source != null, modifier = Modifier.testTag("photo-profile-open")) { profileDraftId = document.profileId; profileDraftIntensity = document.profileIntensity; sheet = PhotoSheet.Profile }
                    FilmTool(FilmIcon.Adjust, "HDR", !busy && source != null, modifier = Modifier.testTag("photo-hdr-open")) { hdrDraft = document.hdr; sheet = PhotoSheet.Hdr }
                }
                FilmTool(FilmIcon.Effect, "設定", !busy, modifier = Modifier.testTag("photo-prefs-open")) { preferencesDraft = preferencesState; sheet = PhotoSheet.Preferences }
                if (showPhotoshopTools) {
                    FilmTool(FilmIcon.Brush, "ペイント", !busy) { bridge.selectMode(PhotoMode.Paint) }
                    FilmTool(FilmIcon.Eraser, "消しゴム", !busy) { bridge.selectMode(PhotoMode.Erase) }
                }
                FilmTool(FilmIcon.Background, "背景を削除", !busy) { if (document.removeBackground) bridge.commit(document.copy(removeBackground = false)) else bridge.ensureMask(PhotoMaskAction.Remove) }
                if (showPhotoshopTools) {
                    FilmTool(FilmIcon.Text, "テキスト追加", !busy) { sheet = PhotoSheet.Text }
                }
                FilmTool(FilmIcon.Trim, "切り抜き", !busy) { bridge.selectMode(PhotoMode.View); geometryDraft = document }
                if (showPhotoshopTools) {
                    FilmTool(FilmIcon.File, "レイヤー", !busy) { layerSession = document; sheet = PhotoSheet.Layer }
                }
                FilmTool(FilmIcon.Stamp, "スタンプ", !busy && source != null) { healing = false; cloneSource = null; cloneOffset = null; cloneCursor = null; bridge.selectMode(PhotoMode.CloneSource) }
                FilmTool(FilmIcon.Heal, "修復ブラシ", !busy && source != null) { healing = true; cloneSource = null; cloneOffset = null; cloneCursor = null; bridge.selectMode(PhotoMode.CloneSource) }
                FilmTool(FilmIcon.SpotHeal, "スポット修復", !busy && source != null, modifier = Modifier.testTag("photo-spot-heal-tool")) { bridge.selectMode(PhotoMode.SpotHeal) }
                if (showPhotoshopTools) {
                    FilmTool(FilmIcon.Lighten, "明るく", !busy && source != null, modifier = Modifier.testTag("photo-lighten-tool")) { bridge.selectMode(PhotoMode.Lighten) }
                    FilmTool(FilmIcon.Darken, "暗く", !busy && source != null, modifier = Modifier.testTag("photo-darken-tool")) { bridge.selectMode(PhotoMode.Darken) }
                }
            }
        }
    }
    key(expanded) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    if (showPhotoshopTools) {
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp).editorGlass(16)
                    } else {
                        Modifier.background(EditorPanelSurface)
                    },
                )
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .horizontalScroll(rememberScrollState())
                .testTag("photo-quick-tools"),
            horizontalArrangement = Arrangement.Center,
        ) {
            if (showLightroomTools) {
                Box(Modifier.testTag("photo-auto").semantics { selected = document.all.automatic }.background(if (document.all.automatic) Color(0x332866EC) else Color.Transparent, RoundedCornerShape(10.dp))) { FilmTool(FilmIcon.Auto, "自動", !busy && spotDraft == null && source != null) { bridge.commit(document.copy(all = document.all.copy(automatic = !document.all.automatic))) } }
                Box(Modifier.testTag("photo-enhance").semantics { selected = document.all.enhanced }.background(if (document.all.enhanced) Color(0x332866EC) else Color.Transparent, RoundedCornerShape(10.dp))) { FilmTool(FilmIcon.Enhance, "強化", !busy && spotDraft == null && source != null) { bridge.commit(document.copy(all = document.all.copy(enhanced = !document.all.enhanced))) } }
                FilmTool(FilmIcon.Auto, "シーン補正", !busy && source != null, modifier = Modifier.testTag("photo-quick-scene")) {
                    source?.let { bmp -> bridge.commit(document.copy(all = computeSceneEnhancement(bmp, document.all))) }
                }
                FilmTool(FilmIcon.Subject, "人物補正", !busy && source != null, modifier = Modifier.testTag("photo-quick-people")) { bridge.applyPeopleQuickRetouchAction() }
            }
            FilmTool(FilmIcon.Subject, "被写体", !busy && source != null) { bridge.ensureMask(PhotoMaskAction.Subject) }
            FilmTool(FilmIcon.Background, "背景", !busy && source != null) { bridge.ensureMask(PhotoMaskAction.Background) }
            FilmTool(FilmIcon.Background, "背景ぼかし", !busy && source != null, modifier = Modifier.testTag("photo-background-blur-open")) { bridge.ensureMask(PhotoMaskAction.BackgroundBlur) }
            if (showLightroomTools) {
                FilmTool(FilmIcon.Effect, "レンズぼかし", !busy && source != null, modifier = Modifier.testTag("photo-lens-blur-open")) {
                    lensBlurDraft = document.lensBlur; lensBlurDepthOverlay = false; placingLensBlurFocus = false; sheet = PhotoSheet.LensBlur
                }
            }
            FilmTool(FilmIcon.Animate, "アニメーション化", !busy && source != null, width = 120.dp) { sheet = PhotoSheet.Export }
        }
    }
}

/** 各ツールシート（調整・効果・レイヤー・書き出し等）のモーダルボトムシート表示。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoActiveToolSheet(active: PhotoSheet, bridge: PhotoWorkspaceUiBridge) {
    val document by bridge.documentState
    var target by bridge.targetState
    var sheet by bridge.sheetState
    val source by bridge.sourceState
    val rendered by bridge.renderedState
    val renderedRequest by bridge.renderedRequestState
    val mask by bridge.maskState
    var busy by bridge.busyState
    var job by bridge.jobState
    var message by bridge.messageState
    var previewDocument by bridge.previewDocumentState
    var layerSession by bridge.layerSessionState
    var comparing by bridge.comparingState
    var placingLensBlurFocus by bridge.placingLensBlurFocusState
    var lensBlurDraft by bridge.lensBlurDraftState
    var lensBlurDepthOverlay by bridge.lensBlurDepthOverlayState
    var opticsDraft by bridge.opticsDraftState
    var profileDraftId by bridge.profileDraftIdState
    var profileDraftIntensity by bridge.profileDraftIntensityState
    var profileState by bridge.profileState
    var hdrDraft by bridge.hdrDraftState
    var preferencesState by bridge.preferencesState
    var preferencesDraft by bridge.preferencesDraftState
    var snapGeometryToGuides by bridge.snapGeometryToGuidesState
    var adjustmentClipboard by bridge.adjustmentClipboardState
    var copyGroups by bridge.copyGroupsState
    var pasteGroups by bridge.pasteGroupsState
    var whiteBalancePicker by bridge.whiteBalancePickerState
    var colorRequest by bridge.colorRequestState
    var customFonts by bridge.customFontsState
    var editingLinearMaskId by bridge.editingLinearMaskIdState
    var editingRadialMaskId by bridge.editingRadialMaskIdState
    var editingGradientKind by bridge.editingGradientKindState
    var mixerTargetStart by bridge.mixerTargetStartState
    var mixerTargetDraft by bridge.mixerTargetDraftState
    var mixerTargetParameter by bridge.mixerTargetParameterState
    var mixerTargetMessage by bridge.mixerTargetMessageState
    val draftState = remember(bridge.file.uri, active, target) { mutableStateOf(document.adjustments(target)) }
    var draft by draftState
    var backgroundBlurDraft by remember(bridge.file.uri, active, target) { mutableStateOf(document.backgroundBlur) }
    var colorSection by remember(active, target) { mutableIntStateOf(0) }
    var gradingBand by remember(active, target) { mutableIntStateOf(0) }
    var whiteBalanceRequest by remember(bridge.file.uri, active, target) { mutableIntStateOf(0) }
    var whiteBalancePending by remember(bridge.file.uri, active, target) { mutableStateOf(false) }
    var whiteBalanceError by remember(bridge.file.uri, active, target) { mutableStateOf<String?>(null) }
    var whiteBalanceLayer by remember(bridge.file.uri, active, target) { mutableStateOf<String?>(null) }
    val layerDraft = layerSession ?: document

    fun openWhiteBalancePicker(apply: (PhotoWhiteBalance) -> Unit) {
        val image = rendered?.takeIf { renderedRequest == bridge.renderRequest && !it.isRecycled }
        if (image == null) whiteBalanceError = "表示画像を準備できません"
        else { whiteBalanceError = null; whiteBalancePicker = PhotoWhiteBalancePickerRequest(image, apply) }
    }

    LaunchedEffect(bridge.file.uri, active, target, whiteBalanceRequest) {
        if (!whiteBalancePending) return@LaunchedEffect
        val request = whiteBalanceRequest
        try {
            val original = source ?: return@LaunchedEffect
            val layer = whiteBalanceLayer?.let { id -> layerDraft.adjustmentLayers.firstOrNull { it.id == id } }
            if (whiteBalanceLayer != null && layer == null) return@LaunchedEffect
            val layerMask = layer?.let { layerDraft.layerMasks["adjustment:${it.id}"] }?.takeIf { it.enabled }
            val sampleDocument = if (layer != null) layerDraft.copy(selection = null, selectionMask = layerMask) else document
            val sampleTarget = if (layer != null) { if (layerMask != null) PhotoTarget.Subject else PhotoTarget.All } else target
            val result = bridge.whiteBalanceProvider(original, sampleDocument, sampleTarget, if (layer != null) null else mask)
            if (whiteBalanceRequest == request) {
                if (result == null) whiteBalanceError = "推定に使える画素がありません"
                else if (layer != null) {
                    val current = layerSession ?: document
                    current.adjustmentLayers.firstOrNull { it.id == layer.id }?.let { value ->
                        layerSession = current.updateLayer(PhotoLayer.Adjustment(value.copy(adjustments = result.applyTo(value.adjustments))))
                    }
                } else draft = result.applyTo(draft)
            }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { if (whiteBalanceRequest == request) whiteBalanceError = "ホワイトバランスを推定できませんでした" }
        finally { if (whiteBalanceRequest == request) whiteBalancePending = false }
    }

    var text by remember(active) { mutableStateOf("") }
    var textColor by remember(active) { mutableIntStateOf(android.graphics.Color.WHITE) }
    var textFont by remember(active) { mutableStateOf("sans-serif") }
    var textFontQuery by remember(active) { mutableStateOf("") }
    var tx by remember(active) { mutableFloatStateOf(.5f) }
    var ty by remember(active) { mutableFloatStateOf(.5f) }
    val layerSelection = remember(active) { PhotoLayerSelection(layerDraft.layers().lastOrNull()?.key) }

    LaunchedEffect(active, target, draft, backgroundBlurDraft, lensBlurDraft, profileDraftId, profileDraftIntensity, hdrDraft, layerDraft, document, pasteGroups, adjustmentClipboard) {
        if (active == PhotoSheet.Adjust || active == PhotoSheet.Effects || active == PhotoSheet.Details || active == PhotoSheet.LensBlur || active == PhotoSheet.Profile || active == PhotoSheet.Hdr) {
            comparing = false
            val regionalDraft = if (draft == document.adjustments(target)) document else document.withPhotoRegionalAdjustments(target, draft)
            previewDocument = when {
                active == PhotoSheet.Effects && target == PhotoTarget.Background -> regionalDraft.copy(backgroundBlur = backgroundBlurDraft)
                active == PhotoSheet.LensBlur -> document.copy(lensBlur = lensBlurDraft)
                active == PhotoSheet.Profile -> document.copy(profileId = profileDraftId, profileIntensity = profileDraftIntensity)
                active == PhotoSheet.Hdr -> document.copy(hdr = hdrDraft)
                else -> regionalDraft
            }
        }
        if (active == PhotoSheet.Layer) { comparing = false; previewDocument = layerDraft }
        if (active == PhotoSheet.PasteSettings) {
            comparing = false
            adjustmentClipboard?.let { previewDocument = PhotoAdjustmentCopy.apply(document, it, pasteGroups) }
        }
    }
    DisposableEffect(active, target) { onDispose { if (mixerTargetStart == null) previewDocument = null; if (active == PhotoSheet.Layer) layerSession = null } }

    EditorToolSheet(onDismissRequest = { placingLensBlurFocus = false; previewDocument = null; sheet = null }) {
        val tallSheet = active in setOf(
            PhotoSheet.Layer, PhotoSheet.Effects, PhotoSheet.Details, PhotoSheet.LensBlur,
            PhotoSheet.Profile, PhotoSheet.Hdr, PhotoSheet.Preferences, PhotoSheet.Preset,
            PhotoSheet.Search, PhotoSheet.Diagnostics, PhotoSheet.CopySettings,
            PhotoSheet.PasteSettings, PhotoSheet.GradientMask, PhotoSheet.Export,
        )
        Column(
            Modifier.fillMaxWidth().heightIn(max = if (tallSheet) 580.dp else 460.dp).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EditorPanelTitle(
                when (active) {
                    PhotoSheet.Adjust -> when (target) {
                        PhotoTarget.All -> "色調補正"
                        PhotoTarget.Subject -> "被写体を調整"
                        PhotoTarget.Background -> "背景を調整"
                    }
                    PhotoSheet.Effects -> "効果"
                    PhotoSheet.Details -> "ディテール"
                    PhotoSheet.LensBlur -> "レンズぼかし"
                    PhotoSheet.Optics -> "レンズ補正"
                    PhotoSheet.Profile -> "プロファイル"
                    PhotoSheet.Hdr -> "HDR"
                    PhotoSheet.Preferences -> "設定"
                    PhotoSheet.Text -> "テキスト追加"
                    PhotoSheet.Layer -> "レイヤー"
                    PhotoSheet.Preset -> "プリセット"
                    PhotoSheet.Search -> "ライブラリ検索"
                    PhotoSheet.Diagnostics -> "診断情報"
                    PhotoSheet.Export -> "書き出し"
                    PhotoSheet.CopySettings -> "調整をコピー"
                    PhotoSheet.PasteSettings -> "調整を貼り付け"
                    PhotoSheet.GradientMask -> "部分補正マスク"
                },
            )
            if (active == PhotoSheet.Adjust) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("基本", "カーブ", "ミキサー", "グレーディング").forEachIndexed { index, label ->
                        FilterChip(selected = colorSection == index, onClick = { colorSection = index }, label = { Text(label) }, modifier = Modifier.testTag("photo-color-section-$index"))
                    }
                }
            }
            if (active == PhotoSheet.Effects || active == PhotoSheet.Details) {
                val regionAvailable = document.regionalCaptured || document.selection != null || document.selectionMask != null || mask != null
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(PhotoTarget.All to "全体", PhotoTarget.Subject to "被写体", PhotoTarget.Background to "背景").forEach { (photoTarget, label) ->
                        FilterChip(
                            selected = target == photoTarget,
                            onClick = { target = photoTarget },
                            enabled = photoTarget == PhotoTarget.All || regionAvailable,
                            label = { Text(label) },
                            modifier = Modifier.testTag("${if (active == PhotoSheet.Details) "photo-details" else "photo-effects"}-target-${photoTarget.name}"),
                        )
                    }
                }
            }
            if (active == PhotoSheet.Adjust && colorSection == 3) PhotoGradingBandTabs(gradingBand) { gradingBand = it }
            if (active == PhotoSheet.Layer) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    PhotoLayerControls(
                        layerDraft,
                        layerSelection,
                        { if (whiteBalancePending) { whiteBalanceRequest++; whiteBalancePending = false }; whiteBalanceError = null; layerSession = it },
                        { bridge.launchLayerPicker() },
                        header = true,
                        canvasAspect = source?.let { it.width.toFloat() / it.height } ?: 1f,
                        layerOperationBusy = busy,
                        onPickCustomColor = { initialColor, callback -> colorRequest = PhotoColorRequest(initialColor, callback) },
                    )
                }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .then(when (active) {
                        PhotoSheet.Effects -> Modifier.testTag("photo-effects-scroll")
                        PhotoSheet.Details -> Modifier.testTag("photo-details-scroll")
                        else -> Modifier
                    }),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (active == PhotoSheet.CopySettings) {
                    PhotoAdjustmentCopyControls(
                        source = document,
                        available = PhotoAdjustmentCopy.allGroups,
                        selected = copyGroups,
                        onSelectedChange = { copyGroups = it },
                        prefix = "photo-copy",
                    )
                }
                if (active == PhotoSheet.PasteSettings) {
                    adjustmentClipboard?.let { clipboard ->
                        PhotoAdjustmentCopyControls(
                            source = clipboard.sourceDocument,
                            available = clipboard.groups,
                            selected = pasteGroups,
                            onSelectedChange = { pasteGroups = it },
                            prefix = "photo-paste",
                        )
                    }
                }
                when (active) {
                    PhotoSheet.Adjust -> when (colorSection) {
                        1 -> PhotoCurveControls(draft.curves) { curves -> draftState.value = draftState.value.copy(curves = curves) }
                        2 -> PhotoMixerControls(
                            value = draft.mixer,
                            onChange = { draft = draft.copy(mixer = it) },
                            onTargetAdjust = if (source != null) ({ parameter ->
                                mixerTargetStart = draft
                                mixerTargetDraft = draft
                                mixerTargetParameter = parameter
                                mixerTargetMessage = "色がある位置をドラッグ"
                                previewDocument = document.withPhotoRegionalAdjustments(target, draft)
                                sheet = null
                                bridge.selectMode(PhotoMode.ColorMix)
                            }) else null,
                        )
                        3 -> PhotoGradingControls(draft.grading, gradingBand) { draft = draft.copy(grading = it) }
                        else -> PhotoBasicAdjustments(
                            draft,
                            onAutoWhiteBalance = { whiteBalanceLayer = null; whiteBalanceError = null; whiteBalancePending = true; whiteBalanceRequest++ },
                            onWhiteBalanceAsShot = { if (whiteBalancePending) { whiteBalanceRequest++; whiteBalancePending = false }; whiteBalanceError = null },
                            whiteBalanceEnabled = !whiteBalancePending && source != null,
                            onWhiteBalanceSample = if (source != null) ({ openWhiteBalancePicker { delta -> draft = addPhotoWhiteBalance(draft, delta) } }) else null,
                            whiteBalanceSampleEnabled = renderedRequest == bridge.renderRequest && rendered != null,
                        ) {
                            if (whiteBalancePending) { whiteBalanceRequest++; whiteBalancePending = false }
                            whiteBalanceError = null; draft = it
                        }
                    }
                    PhotoSheet.Effects -> {
                        if (target == PhotoTarget.Background) PhotoBackgroundBlurControls(backgroundBlurDraft) { backgroundBlurDraft = it }
                        PhotoEffectsControls(draft) { update -> draft = update(draft) }
                    }
                    PhotoSheet.Details -> PhotoDetailControls(draft) { update -> draft = update(draft) }
                    PhotoSheet.LensBlur -> PhotoLensBlurControls(lensBlurDraft, placingLensBlurFocus, lensBlurDepthOverlay,
                        onPlaceFocus = { placingLensBlurFocus = !placingLensBlurFocus }, onDepthOverlayChange = { lensBlurDepthOverlay = it },
                        onChange = { lensBlurDraft = it })
                    PhotoSheet.Optics -> PhotoOpticsControls(opticsDraft) { value -> opticsDraft = value; previewDocument = document.copy(optics = value) }
                    PhotoSheet.Profile -> PhotoProfileSheetControls(
                        profileState = profileState,
                        profileDraftId = profileDraftId,
                        profileDraftIntensity = profileDraftIntensity,
                        onProfileDraftIdChange = { profileDraftId = it },
                        onProfileDraftIntensityChange = { profileDraftIntensity = it },
                        onProfileStateChange = { next ->
                            profileState = next
                            bridge.scope.launch { bridge.profileStore.saveState(next) }
                        },
                    )
                    PhotoSheet.Hdr -> PhotoHdrSheetControls(
                        file = bridge.file,
                        busy = busy,
                        hdrDraft = hdrDraft,
                        onHdrDraftChange = { hdrDraft = it },
                        onBusyChange = { busy = it },
                        onMessage = { message = it },
                        onLaunchJob = { block -> job = bridge.scope.launch { block() } },
                    )
                    PhotoSheet.Preferences -> PhotoPreferencesSheetContent(preferences = preferencesDraft, onPreferencesChange = { preferencesDraft = it })
                    PhotoSheet.GradientMask -> PhotoGradientMaskListContent(
                        document = document,
                        hasSource = source != null,
                        onAddLinear = {
                            val created = PhotoLinearGradientMask(name = "線形 ${document.linearMasks.size + 1}")
                            editingLinearMaskId = created.id; editingRadialMaskId = null; editingGradientKind = PhotoGradientMaskKind.Linear; sheet = null
                        },
                        onAddRadial = {
                            val created = PhotoRadialGradientMask(name = "円形 ${document.radialMasks.size + 1}")
                            editingRadialMaskId = created.id; editingLinearMaskId = null; editingGradientKind = PhotoGradientMaskKind.Radial; sheet = null
                        },
                        onEditLinear = { id -> editingLinearMaskId = id; editingRadialMaskId = null; editingGradientKind = PhotoGradientMaskKind.Linear; sheet = null },
                        onEditRadial = { id -> editingRadialMaskId = id; editingLinearMaskId = null; editingGradientKind = PhotoGradientMaskKind.Radial; sheet = null },
                        onCommit = { bridge.commit(it) },
                    )
                    PhotoSheet.Preset -> PhotoPresetSheetContent(
                        file = bridge.file,
                        canUseCurrentAdjustments = source != null,
                        canUseEmbeddedDng = bridge.showLightroomTools && bridge.file.name.endsWith(".dng", ignoreCase = true),
                        document = document,
                        preferencesState = preferencesState,
                        onApplyAdjustments = { nextAll -> bridge.commit(document.copy(all = nextAll)); sheet = null },
                        onMessage = { message = it },
                    )
                    PhotoSheet.Search -> PhotoSearchSheetContent(
                        busy = busy,
                        hasUnsavedProjectChanges = bridge.hasUnsavedProjectChanges,
                        onOpenProject = bridge.onOpenProject,
                        onBusyChange = { busy = it },
                        onLaunchJob = { block -> job = bridge.scope.launch { block() } },
                    )
                    PhotoSheet.Diagnostics -> PhotoDiagnosticsDialog(photoDiagnosticReport(bridge.context, bridge.file, document)) { sheet = null }
                    PhotoSheet.Text -> PhotoTextSheetControls(
                        text = text, onTextChange = { text = it },
                        textFont = textFont, onTextFontChange = { textFont = it },
                        textFontQuery = textFontQuery, onTextFontQueryChange = { textFontQuery = it },
                        textColor = textColor, onPickTextColor = { colorRequest = PhotoColorRequest(textColor) { textColor = it } },
                        tx = tx, onTxChange = { tx = it }, ty = ty, onTyChange = { ty = it },
                        fontLibrary = bridge.fontLibrary, customFonts = customFonts, onCustomFontsChange = { customFonts = it },
                        onMessage = { message = it },
                    )
                    PhotoSheet.Layer -> PhotoLayerSheetBody(
                        bridge = bridge,
                        layerDraft = layerDraft,
                        layerSelection = layerSelection,
                        whiteBalancePending = whiteBalancePending,
                        onCancelWhiteBalance = { if (whiteBalancePending) { whiteBalanceRequest++; whiteBalancePending = false }; whiteBalanceError = null },
                        onAutoWhiteBalanceLayer = { layer -> whiteBalanceLayer = layer.id; whiteBalanceError = null; whiteBalancePending = true; whiteBalanceRequest++ },
                        onWhiteBalanceSampleLayer = { layer ->
                            openWhiteBalancePicker { delta ->
                                val current = layerSession ?: document
                                current.adjustmentLayers.firstOrNull { it.id == layer.id }?.let { value ->
                                    layerSession = current.updateLayer(PhotoLayer.Adjustment(value.copy(adjustments = addPhotoWhiteBalance(value.adjustments, delta))))
                                }
                            }
                        },
                    )
                    PhotoSheet.Export -> PhotoExportSheetBody(bridge)
                    PhotoSheet.CopySettings, PhotoSheet.PasteSettings -> Unit
                }
            }
            whiteBalanceError?.let { Text(it, modifier = Modifier.testTag("photo-white-balance-error")) }
            if (active == PhotoSheet.Export) {
                PhotoExportSheetActionButtons(bridge)
            } else {
                EditorPanelActions(
                    onCancel = { placingLensBlurFocus = false; previewDocument = null; sheet = null },
                    onApply = {
                        when (active) {
                            PhotoSheet.Adjust, PhotoSheet.Effects, PhotoSheet.Details -> {
                                val regionalDraft = if (draft == document.adjustments(target)) document else document.withPhotoRegionalAdjustments(target, draft)
                                if (active == PhotoSheet.Effects && target == PhotoTarget.Background) {
                                    bridge.scope.launch {
                                        busy = true
                                        try {
                                            val savedMask = if (backgroundBlurDraft.amount > 0f) {
                                                val existing = regionalDraft.backgroundBlurSubjectMask
                                                val fallback = regionalDraft.backgroundBlurFallbackMask
                                                val aiRegion = suspend {
                                                    mask?.let { subjectMask -> PhotoLayerMask(rasterAlpha = withContext(Dispatchers.Default) { PhotoRasterAlpha.fromBitmap(subjectMask) }) }
                                                }
                                                existing ?: (if (fallback != null) aiRegion() ?: fallback else null)
                                                    ?: regionalDraft.selectionMask
                                                    ?: (if (regionalDraft.regionalCaptured) regionalDraft.regionalRectangle else regionalDraft.selection)?.let { PhotoLayerMask(region = it) }
                                                    ?: aiRegion()
                                                    ?: regionalDraft.regionalMask?.takeIf { regionalDraft.regionalCaptured }
                                            } else regionalDraft.backgroundBlurSubjectMask
                                            if (backgroundBlurDraft.amount > 0f && savedMask == null) {
                                                message = "背景ぼかしには被写体の選択が必要です"
                                                return@launch
                                            }
                                            bridge.commit(regionalDraft.copy(backgroundBlur = backgroundBlurDraft, backgroundBlurSubjectMask = savedMask,
                                                backgroundBlurFallbackMask = regionalDraft.backgroundBlurFallbackMask.takeIf { savedMask == null }))
                                            previewDocument = null; sheet = null
                                        } catch (error: CancellationException) { throw error }
                                        catch (_: Exception) { message = "背景ぼかしを保存できませんでした" }
                                        finally { busy = false }
                                    }
                                } else bridge.commit(regionalDraft)
                            }
                            PhotoSheet.Optics -> bridge.commit(document.copy(optics = opticsDraft))
                            PhotoSheet.LensBlur -> bridge.commit(document.copy(lensBlur = lensBlurDraft))
                            PhotoSheet.Profile -> bridge.commit(document.copy(profileId = profileDraftId, profileIntensity = profileDraftIntensity))
                            PhotoSheet.Hdr -> bridge.commit(document.copy(hdr = hdrDraft))
                            PhotoSheet.Preferences -> {
                                preferencesState = preferencesDraft
                                snapGeometryToGuides = preferencesDraft.snapToGuides
                                bridge.scope.launch { bridge.preferencesStore.save(preferencesDraft) }
                            }
                            PhotoSheet.Text -> if (text.isNotBlank()) {
                                val point = photoSourcePoint(PhotoPoint(tx, ty), document, source?.let { it.width.toFloat() / it.height } ?: 1f)
                                bridge.commit(document.appendText(PhotoText(text, point.x, point.y, color = textColor, font = textFont)))
                            }
                            PhotoSheet.Layer -> bridge.commit(layerDraft)
                            PhotoSheet.CopySettings -> {
                                val copied = PhotoAdjustmentClipboard(document.all, document.optics, copyGroups)
                                bridge.scope.launch {
                                    busy = true
                                    try {
                                        bridge.projectStore.savePhotoAdjustmentClipboard(copied)
                                        adjustmentClipboard = copied
                                        message = "調整をコピーしました"
                                        previewDocument = null
                                        sheet = null
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (_: Exception) {
                                        message = "調整をコピーできませんでした"
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                            PhotoSheet.PasteSettings -> adjustmentClipboard?.let { clipboard ->
                                bridge.commit(PhotoAdjustmentCopy.apply(document, clipboard, pasteGroups))
                            }
                            else -> Unit
                        }
                        if (active != PhotoSheet.CopySettings && !(active == PhotoSheet.Effects && target == PhotoTarget.Background)) {
                            placingLensBlurFocus = false; previewDocument = null; sheet = null
                        }
                    },
                    applyTag = "photo-apply",
                    enabled = !whiteBalancePending && !busy &&
                        (active != PhotoSheet.CopySettings || copyGroups.isNotEmpty()) &&
                        (active != PhotoSheet.PasteSettings || pasteGroups.isNotEmpty()) &&
                        (active != PhotoSheet.Text || text.isNotBlank()),
                )
            }
        }
    }
}

/** レイヤーシート本文（結合・ラスタライズ・全体不透明度・回転/反転）。 */
@Composable
private fun PhotoLayerSheetBody(
    bridge: PhotoWorkspaceUiBridge,
    layerDraft: PhotoDocument,
    layerSelection: PhotoLayerSelection,
    whiteBalancePending: Boolean,
    onCancelWhiteBalance: () -> Unit,
    onAutoWhiteBalanceLayer: (PhotoAdjustmentLayer) -> Unit,
    onWhiteBalanceSampleLayer: (PhotoAdjustmentLayer) -> Unit,
) {
    val document by bridge.documentState
    var layerSession by bridge.layerSessionState
    val source by bridge.sourceState
    val rendered by bridge.renderedState
    val renderedRequest by bridge.renderedRequestState
    var busy by bridge.busyState
    var job by bridge.jobState
    var message by bridge.messageState
    var colorRequest by bridge.colorRequestState
    var maskBrushKey by bridge.maskBrushKeyState
    var polygonMaskKey by bridge.polygonMaskKeyState
    var maskFrameKey by bridge.maskFrameKeyState
    var maskSetKey by bridge.maskSetKeyState
    var transformLayerId by bridge.transformLayerIdState
    var transformTextId by bridge.transformTextIdState
    var transformStrokeId by bridge.transformStrokeIdState
    var transformGroupId by bridge.transformGroupIdState

    PhotoLayerControls(
        layerDraft,
        layerSelection,
        { onCancelWhiteBalance(); layerSession = it },
        { bridge.launchLayerPicker() },
        canvasAspect = source?.let { it.width.toFloat() / it.height } ?: 1f,
        onBrushEdit = if (source != null) ({ value -> maskBrushKey = value.key }) else null,
        onPolygonEdit = if (source != null) ({ value -> polygonMaskKey = value.key }) else null,
        onMaskFrameEdit = if (source != null) ({ value -> maskFrameKey = value.key }) else null,
        onMaskSetEdit = if (source != null) ({ value -> maskSetKey = value.key }) else null,
        maskSource = source,
        onAutoWhiteBalance = onAutoWhiteBalanceLayer,
        onWhiteBalanceAsShot = onCancelWhiteBalance,
        whiteBalanceEnabled = !whiteBalancePending && source != null,
        onWhiteBalanceSample = if (source != null) onWhiteBalanceSampleLayer else null,
        whiteBalanceSampleEnabled = renderedRequest == bridge.renderRequest && rendered != null,
        onColorPick = { layer ->
            val initialColor = when (layer) {
                is PhotoLayer.Text -> layer.value.color
                is PhotoLayer.Stroke -> layer.value.color
                else -> -1
            }
            colorRequest = PhotoColorRequest(initialColor) { color ->
                val changed = when (layer) {
                    is PhotoLayer.Text -> PhotoLayer.Text(layer.value.copy(color = color))
                    is PhotoLayer.Stroke -> PhotoLayer.Stroke(layer.value.copy(color = color))
                    else -> layer
                }
                layerSession = (layerSession ?: document).updateLayer(changed)
            }
        },
        onTransform = if (source != null) ({ layer -> transformLayerId = layer.id }) else null,
        onTextTransform = if (source != null) ({ layer -> transformTextId = layer.id }) else null,
        onStrokeTransform = if (source != null) ({ layer -> transformStrokeId = layer.id }) else null,
        onGroupTransform = if (source != null) ({ layer -> transformGroupId = layer.id }) else null,
        onLoadImageAlpha = { layer, mergeMode ->
            val original = source
            if (original != null && !busy) {
                busy = true
                bridge.scope.launch {
                    try {
                        val base = layerSession ?: document
                        val loaded = bridge.engine.loadImageLayerAlphaAsSelection(original, base, layer.key, mergeMode)
                        if (loaded == null) message = "このレイヤーから選択範囲を作成できません"
                        else layerSession = loaded
                    } catch (error: CancellationException) { throw error }
                    catch (_: Exception) { message = "レイヤーのalphaを読み込めませんでした" }
                    finally { busy = false }
                }
            }
        },
        imageAlphaEnabled = !busy && source != null,
        imageAlphaLoading = busy,
        onMergeDown = { targetLayer ->
            val current = layerSession ?: document
            val siblings = current.childrenOf(current.parentGroups[targetLayer.key])
            val idx = siblings.indexOf(targetLayer)
            val below = siblings.getOrNull(idx - 1)
            val keys = below?.let { setOf(it.key, targetLayer.key) }.orEmpty()
            if (below != null && !busy &&
                !current.isLayerLocked(targetLayer.key) &&
                !current.hasLockedDescendant(targetLayer.key) &&
                !current.isLayerLocked(below.key) &&
                !current.hasLockedDescendant(below.key) &&
                current.imageCountAfterReplacing(keys) <= 8) {
                busy = true
                job = bridge.scope.launch {
                    try {
                        val flattenedFile = bridge.engine.rasterizeLayersToFile(bridge.file, current, listOf(below.key, targetLayer.key))
                        val flattenedLayer = PhotoImageLayer(flattenedFile, x = 0.5f, y = 0.5f, scale = 1f)
                        val next = current.replaceLayersWithFlattened(keys, flattenedLayer, parentGroupKey = current.parentGroups[targetLayer.key])
                        layerSelection.key = "image:${flattenedLayer.id}"
                        layerSession = next
                    } catch (error: CancellationException) { throw error }
                    catch (_: Exception) { message = "レイヤーを結合できませんでした" }
                    finally { busy = false }
                }
            }
        },
        onMergeVisible = {
            val current = layerSession ?: document
            val visibleKeys = current.childrenOf(null).filter {
                it !is PhotoLayer.Adjustment &&
                    current.isEffectiveLayerVisible(it) &&
                    !current.isLayerLocked(it.key) &&
                    !current.hasLockedDescendant(it.key)
            }.map { it.key }
            val hasGroup = visibleKeys.size == 1 && current.childrenOf(null).firstOrNull { it.key == visibleKeys.first() } is PhotoLayer.Group
            if ((visibleKeys.size >= 2 || hasGroup) && !busy && current.imageCountAfterReplacing(visibleKeys.toSet()) <= 8) {
                busy = true
                job = bridge.scope.launch {
                    try {
                        val flattenedFile = bridge.engine.rasterizeLayersToFile(bridge.file, current, visibleKeys)
                        val flattenedLayer = PhotoImageLayer(flattenedFile, x = 0.5f, y = 0.5f, scale = 1f)
                        val next = current.replaceLayersWithFlattened(visibleKeys.toSet(), flattenedLayer)
                        layerSelection.key = "image:${flattenedLayer.id}"
                        layerSession = next
                    } catch (error: CancellationException) { throw error }
                    catch (_: Exception) { message = "表示レイヤーを結合できませんでした" }
                    finally { busy = false }
                }
            }
        },
        onRasterizeLayer = { targetLayer ->
            val current = layerSession ?: document
            val targetKeys = setOf(targetLayer.key)
            val nonRasterizableStroke = targetLayer is PhotoLayer.Stroke && (targetLayer.value.erase || targetLayer.value.retouch != null)
            if (!busy &&
                !current.isLayerLocked(targetLayer.key) &&
                !current.hasLockedDescendant(targetLayer.key) &&
                targetLayer !is PhotoLayer.Adjustment &&
                targetLayer !is PhotoLayer.Image &&
                !nonRasterizableStroke &&
                current.imageCountAfterReplacing(targetKeys) <= 8) {
                busy = true
                job = bridge.scope.launch {
                    try {
                        val flattenedFile = bridge.engine.rasterizeLayersToFile(bridge.file, current, listOf(targetLayer.key))
                        val flattenedLayer = PhotoImageLayer(flattenedFile, x = 0.5f, y = 0.5f, scale = 1f)
                        val next = current.replaceLayersWithFlattened(targetKeys, flattenedLayer, parentGroupKey = current.parentGroups[targetLayer.key])
                        layerSelection.key = "image:${flattenedLayer.id}"
                        layerSession = next
                    } catch (error: CancellationException) { throw error }
                    catch (_: Exception) { message = "レイヤーをラスタライズできませんでした" }
                    finally { busy = false }
                }
            }
        },
        layerOperationBusy = busy,
        onPickCustomColor = { initialColor, callback -> colorRequest = PhotoColorRequest(initialColor, callback) },
    )
    Text("全体 ${(layerDraft.opacity * 100).toInt()}%")
    Slider(layerDraft.opacity, { layerSession = layerDraft.copy(opacity = it) }, modifier = Modifier.testTag("photo-opacity"))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        FilmTool(FilmIcon.Rotate, "回転") { layerSession = layerDraft.copy(rotation = (layerDraft.rotation + 1) % 4) }
        FilmTool(FilmIcon.Mirror, "ミラー") { layerSession = layerDraft.copy(mirror = !layerDraft.mirror) }
        FilmTool(FilmIcon.Flip, "反転") { layerSession = layerDraft.copy(flip = !layerDraft.flip) }
    }
}

/** 書き出しシート本文。 */
@Composable
private fun PhotoExportSheetBody(bridge: PhotoWorkspaceUiBridge) {
    var photoExportOptions by bridge.photoExportOptionsState
    var photoWatermarkEnabled by bridge.photoWatermarkEnabledState
    var photoWatermarkMode by bridge.photoWatermarkModeState
    var photoWatermarkText by bridge.photoWatermarkTextState
    var photoWatermarkPlacement by bridge.photoWatermarkPlacementState
    var photoWatermarkOpacity by bridge.photoWatermarkOpacityState
    var photoWatermarkColor by bridge.photoWatermarkColorState
    var photoWatermarkSize by bridge.photoWatermarkSizeState
    var photoWatermarkBold by bridge.photoWatermarkBoldState
    var photoWatermarkItalic by bridge.photoWatermarkItalicState
    var photoWatermarkRotation by bridge.photoWatermarkRotationState
    var photoWatermarkShadow by bridge.photoWatermarkShadowState
    var photoWatermarkOffsetX by bridge.photoWatermarkOffsetXState
    var photoWatermarkOffsetY by bridge.photoWatermarkOffsetYState
    var photoWatermarkFontFamily by bridge.photoWatermarkFontFamilyState
    var photoGraphicWatermark by bridge.photoGraphicWatermarkState
    var watermarkPresets by bridge.watermarkPresetsState
    var watermarkPresetName by bridge.watermarkPresetNameState
    val busy by bridge.busyState

    PhotoExportSheetContent(
        photoExportOptions = photoExportOptions,
        onExportOptionsChange = { photoExportOptions = it },
        photoWatermarkEnabled = photoWatermarkEnabled,
        onWatermarkEnabledChange = { photoWatermarkEnabled = it },
        photoWatermarkMode = photoWatermarkMode,
        onWatermarkModeChange = { photoWatermarkMode = it },
        photoWatermarkText = photoWatermarkText,
        onWatermarkTextChange = { photoWatermarkText = it },
        photoWatermarkPlacement = photoWatermarkPlacement,
        onWatermarkPlacementChange = { photoWatermarkPlacement = it },
        photoWatermarkOpacity = photoWatermarkOpacity,
        onWatermarkOpacityChange = { photoWatermarkOpacity = it },
        photoWatermarkColor = photoWatermarkColor,
        onWatermarkColorChange = { photoWatermarkColor = it },
        photoWatermarkSize = photoWatermarkSize,
        onWatermarkSizeChange = { photoWatermarkSize = it },
        photoWatermarkBold = photoWatermarkBold,
        onWatermarkBoldChange = { photoWatermarkBold = it },
        photoWatermarkItalic = photoWatermarkItalic,
        onWatermarkItalicChange = { photoWatermarkItalic = it },
        photoWatermarkRotation = photoWatermarkRotation,
        onWatermarkRotationChange = { photoWatermarkRotation = it },
        photoWatermarkShadow = photoWatermarkShadow,
        onWatermarkShadowChange = { photoWatermarkShadow = it },
        photoWatermarkOffsetX = photoWatermarkOffsetX,
        onWatermarkOffsetXChange = { photoWatermarkOffsetX = it },
        photoWatermarkOffsetY = photoWatermarkOffsetY,
        onWatermarkOffsetYChange = { photoWatermarkOffsetY = it },
        photoWatermarkFontFamily = photoWatermarkFontFamily,
        onWatermarkFontFamilyChange = { photoWatermarkFontFamily = it },
        photoGraphicWatermark = photoGraphicWatermark,
        onGraphicWatermarkChange = { photoGraphicWatermark = it },
        watermarkPresets = watermarkPresets,
        onWatermarkPresetsChange = { watermarkPresets = it },
        watermarkPresetName = watermarkPresetName,
        onWatermarkPresetNameChange = { watermarkPresetName = it },
        watermarkPresetStore = bridge.watermarkPresetStore,
        busy = busy,
        canReplay = bridge.replayCount > 1,
        onExport = { share, animate, original -> bridge.export(share, animate, original, null) },
        onShareReplay = bridge.shareEditReplay,
    )
}

/** 書き出しシート下部の保存・クイックPNG・共有・PSD出力ボタン群。 */
@Composable
private fun PhotoExportSheetActionButtons(bridge: PhotoWorkspaceUiBridge) {
    val photoExportOptions by bridge.photoExportOptionsState
    val busy by bridge.busyState

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { bridge.export(false, false, false, null) },
                enabled = photoExportOptions.longSide in PhotoExportOptions.LONG_SIDE_RANGE,
                modifier = Modifier.weight(1f).testTag("photo-save-${photoExportOptions.format.name.lowercase()}"),
            ) {
                Text("${photoExportOptions.format.label}で保存")
            }
            OutlinedButton(
                onClick = { bridge.export(false, false, false, PhotoExportOptions(format = PhotoExportFormat.Png)) },
                modifier = Modifier.testTag("photo-quick-save-png"),
            ) {
                Text("クイックPNG")
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { bridge.export(true, false, false, null) },
                enabled = photoExportOptions.longSide in PhotoExportOptions.LONG_SIDE_RANGE,
                modifier = Modifier.weight(1f),
            ) { Text("画像を共有") }
            if (bridge.showPhotoshopTools) {
                OutlinedButton(
                    onClick = { bridge.export(false, false, false, photoExportOptions.copy(format = PhotoExportFormat.Psd)) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f).testTag("photo-quick-save-psd"),
                ) { Text("PSD (多層) で書出") }
            }
        }
    }
}






