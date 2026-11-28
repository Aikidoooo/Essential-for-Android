package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PhotoSelectionEdit { Frame,Polygon,Brush,BrushSelect,Set,Transform,Reshape,MagicWand,QuickSelect,Lasso,ObjectSelect,TapSelect }

/** 選択範囲のキャンバス表示モード。 */
internal enum class PhotoSelectionPreviewMode(val label: String) {
    MarchingAnts("アンツ枠"),
    RedOverlay("赤オーバーレイ"),
    BlackWhiteAlpha("白黒アルファ"),
}

/** 補正領域とレイヤーマスクで同じ形状・反転・ぼかし・筆の編集を使う。 */
@Composable
internal fun PhotoSelectionSheet(source:Bitmap,document:PhotoDocument,subjectMask:Bitmap?,onDraft:(PhotoLayerMask)->Unit,
    onCancel:()->Unit,onApply:(PhotoLayerMask)->Unit,subjectMaskProvider:(suspend (Bitmap)->Bitmap)?=null,
    onSubjectMaskReady:(Bitmap)->Unit={},subjectAlphaMaskProvider:(suspend (Bitmap)->List<jp.essential.app.feature.files.SubjectAlphaMask>)?=null,
    initialPreviewMode: PhotoSelectionPreviewMode = PhotoSelectionPreviewMode.MarchingAnts,
    onPreviewModeChange: (PhotoSelectionPreviewMode) -> Unit = {}) {
    var draft by remember { mutableStateOf(document.selectionMask ?: PhotoLayerMask(document.selection ?: PhotoRegion())) }
    var previewMode by remember { mutableStateOf(initialPreviewMode) }
    var edit by remember { mutableStateOf<PhotoSelectionEdit?>(null) }
    var refineRadius by remember { mutableIntStateOf(4) }
    var refining by remember { mutableStateOf(false) }
    var refineError by remember { mutableStateOf(false) }
    var selectingSubject by remember { mutableStateOf(false) }
    var subjectSelectionError by remember { mutableStateOf(false) }
    var sampleAllLayers by remember { mutableStateOf(false) }
    var preparingSample by remember { mutableStateOf(false) }
    var sampleError by remember { mutableStateOf(false) }
    var brushInitial by remember { mutableStateOf<PhotoLayerMask?>(null) }
    var sampledSource by remember { mutableStateOf<Bitmap?>(null) }
    val context=LocalContext.current
    val sampleEngine=remember { PhotoEditEngine(context.applicationContext) }
    val scope=rememberCoroutineScope()
    val currentSubjectMaskProvider by rememberUpdatedState(subjectMaskProvider)
    val currentSubjectAlphaMaskProvider by rememberUpdatedState(subjectAlphaMaskProvider)
    val selectionSource=sampledSource ?: source
    val layer=remember { PhotoLayer.Adjustment(PhotoAdjustmentLayer(id="global-selection")) }
    // 子画面は独自に選択を変えるため、入口で未変更でも元の背景除去範囲を先に固定する。
    val cutoutDocument=if(document.removeBackground && !document.cutoutCaptured)document.capturePhotoCutout() else document
    val regionalDocument=if(!cutoutDocument.regionalCaptured && (document.subject!=PhotoAdjustments() || document.background!=PhotoAdjustments()))cutoutDocument.capturePhotoRegionalSelection() else cutoutDocument
    val display=regionalDocument.copy(selection=null,selectionMask=draft).preservePhotoEditRegionsFrom(regionalDocument)
    LaunchedEffect(draft) { onDraft(draft) }
    LaunchedEffect(sampleAllLayers,source,subjectMask) {
        if(!sampleAllLayers) {
            sampledSource=null
            preparingSample=false
            return@LaunchedEffect
        }
        preparingSample=true
        sampleError=false
        try {
            val samplingDocument=regionalDocument.copy(selection=null,selectionMask=null,crop=PhotoRegion(),rotation=0,mirror=false,flip=false,
                straighten=0f,guidedLines=emptyList(),guidedWarp=null,constrainCrop=false,optics=PhotoOptics())
                .preservePhotoEditRegionsFrom(regionalDocument)
            sampledSource=sampleEngine.render(source,samplingDocument,subjectMask)
        } catch(error:CancellationException) { throw error }
        catch(_:Exception) { sampleError=true;sampleAllLayers=false }
        finally { preparingSample=false }
    }
    DisposableEffect(sampleEngine) { onDispose { sampleEngine.releaseLayerCache() } }
    DisposableEffect(sampledSource) {
        val bitmap=sampledSource
        onDispose { bitmap?.takeUnless { it.isRecycled }?.recycle() }
    }
    fun finish(value:PhotoLayerMask) { draft=value.copy(linked=false,origin=null,pose=null);edit=null }
    fun selectSubject() {
        if(refining || selectingSubject || preparingSample || (subjectMask==null && subjectMaskProvider==null))return
        selectingSubject=true;subjectSelectionError=false
        scope.launch {
            try {
                val mask=if(sampleAllLayers)currentSubjectMaskProvider?.invoke(selectionSource)
                    ?: throw IllegalStateException("合成画像から被写体を選択できません")
                    else subjectMask ?: currentSubjectMaskProvider?.invoke(source) ?: return@launch
                if(subjectMask==null && !sampleAllLayers)onSubjectMaskReady(mask)
                val raster=withContext(Dispatchers.Default) { PhotoRasterAlpha.fromBitmap(mask) }
                draft=PhotoLayerMask(rasterAlpha=raster)
            } catch(error:CancellationException) { throw error }
            catch(_:Exception) { subjectSelectionError=true }
            finally { selectingSubject=false }
        }
    }
    if(edit==null || edit==PhotoSelectionEdit.Lasso || edit==PhotoSelectionEdit.ObjectSelect) {
        EditorToolSheet(onDismissRequest={if(edit==null)onCancel()}) {
            Column(Modifier.fillMaxWidth().heightIn(max=540.dp).navigationBarsPadding().padding(20.dp).testTag("photo-selection-sheet"),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                EditorPanelTitle("領域")
                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp),
                        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        Text("表示")
                        PhotoSelectionPreviewMode.entries.forEach { candidate ->
                            FilterChip(
                                selected = previewMode == candidate,
                                onClick = {
                                    previewMode = candidate
                                    onPreviewModeChange(candidate)
                                },
                                label = { Text(candidate.label) },
                                modifier = Modifier.testTag("photo-selection-preview-${candidate.name.lowercase()}"),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp),
                        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        Text("境界")
                        FilterChip(selected=sampleAllLayers,onClick={sampleAllLayers=!sampleAllLayers},enabled=!refining && !selectingSubject && !preparingSample,
                            label={Text("全レイヤー")},modifier=Modifier.testTag("photo-selection-sample-all-layers"))
                        if(preparingSample)CircularProgressIndicator(Modifier.size(18.dp).testTag("photo-selection-sample-all-layers-progress"))
                        TextButton(onClick={edit=PhotoSelectionEdit.QuickSelect},enabled=!refining && !selectingSubject && !preparingSample,
                            modifier=Modifier.testTag("photo-selection-quick-select-open")) { Text("クイック") }
                        TextButton(onClick={
                            brushInitial=null
                            edit=PhotoSelectionEdit.BrushSelect
                        },enabled=!refining && !selectingSubject && !preparingSample,
                            modifier=Modifier.testTag("photo-selection-brush-select-open")) { Text("ブラシ選択") }
                        TextButton(onClick=::selectSubject,enabled=!refining && !selectingSubject && !preparingSample && (subjectMask!=null || subjectMaskProvider!=null),
                            modifier=Modifier.testTag("photo-selection-subject-open")) { Text("被写体") }
                        TextButton(onClick={edit=PhotoSelectionEdit.TapSelect},enabled=!refining && !selectingSubject && !preparingSample,
                            modifier=Modifier.testTag("photo-selection-tap-select-open")) { Text("タップ") }
                        TextButton(onClick={edit=PhotoSelectionEdit.MagicWand},enabled=!refining && !selectingSubject && !preparingSample,
                            modifier=Modifier.testTag("photo-selection-magic-wand-open")) { Text("自動選択") }
                        TextButton(onClick={edit=PhotoSelectionEdit.Lasso},enabled=!refining && !selectingSubject && !preparingSample,
                            modifier=Modifier.testTag("photo-selection-lasso-open")) { Text("なげなわ") }
                        TextButton(onClick={edit=PhotoSelectionEdit.ObjectSelect},enabled=!refining && !selectingSubject && !preparingSample &&
                            (subjectMask!=null || currentSubjectMaskProvider!=null),
                            modifier=Modifier.testTag("photo-selection-object-select-open")) { Text("オブジェクト") }
                        TextButton(onClick={edit=PhotoSelectionEdit.Transform},enabled=!refining && !selectingSubject &&
                            (document.selection!=null || document.selectionMask!=null || draft!=PhotoLayerMask()),
                            modifier=Modifier.testTag("photo-selection-transform-open")) { Text("変形") }
                        TextButton(onClick={edit=PhotoSelectionEdit.Reshape},enabled=!refining && !selectingSubject &&
                            (document.selection!=null || document.selectionMask!=null || draft!=PhotoLayerMask()),
                            modifier=Modifier.testTag("photo-selection-reshape-open")) { Text("四隅") }
                    }
                    PhotoAdjustmentControl("半径","${refineRadius}px",refineRadius.toFloat(),1f..64f,"photo-selection-refine-radius") { refineRadius=it.toInt().coerceIn(1,64) }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        PhotoSelectionRefinementOperation.entries.forEach { operation ->
                            val label=when(operation) {
                                PhotoSelectionRefinementOperation.Expand->"拡張"
                                PhotoSelectionRefinementOperation.Contract->"縮小"
                                PhotoSelectionRefinementOperation.Feather->"ぼかし"
                                PhotoSelectionRefinementOperation.Smooth->"滑らかに"
                                PhotoSelectionRefinementOperation.Border->"境界線"
                            }
                            FilterChip(selected=false,onClick={
                                if(!refining) {
                                    refining=true;refineError=false
                                    scope.launch {
                                        try { draft=refinePhotoSelection(source,draft,operation,refineRadius) }
                                        catch(error:CancellationException) { throw error }
                                        catch(_:Exception) { refineError=true }
                                        finally { refining=false }
                                    }
                                }
                            },enabled=!refining && !selectingSubject,label={Text(label)},modifier=Modifier.testTag("photo-selection-refine-${operation.name.lowercase()}"))
                        }
                        if(refining || selectingSubject)CircularProgressIndicator(Modifier.size(20.dp).align(androidx.compose.ui.Alignment.CenterVertically)
                            .testTag(if(selectingSubject)"photo-selection-subject-progress" else "photo-selection-refine-progress"))
                    }
                    if(refineError)Text("選択を更新できませんでした",Modifier.testTag("photo-selection-refine-error"))
                    if(subjectSelectionError)Text("被写体を選択できませんでした",Modifier.testTag("photo-selection-subject-error"))
                    if(sampleError)Text("合成画像から選択できませんでした",Modifier.testTag("photo-selection-sample-all-layers-error"))
                    if(!selectingSubject && !preparingSample) {
                        PhotoLayerMaskControls(draft,document.selection,null,source.width.toFloat()/source.height,
                            onBrush={edit=PhotoSelectionEdit.Brush},onPolygon={edit=PhotoSelectionEdit.Polygon},onFrame={edit=PhotoSelectionEdit.Frame},allowDelete=false,allowSelectionCopy=false,onSet={edit=PhotoSelectionEdit.Set},sampleSource=source) { value ->
                                if(value!=null && !selectingSubject)draft=value.copy(linked=false,origin=null,pose=null)
                            }
                    }
                }
                EditorPanelActions(onCancel,{onApply(draft)},"photo-selection-apply",enabled=!refining && !selectingSubject && !preparingSample)
            }
        }
    }
    when(edit) {
        PhotoSelectionEdit.Frame -> PhotoMaskFrameEditor(source,display,layer,subjectMask,{edit=null},::finish,selectionEditing=true)
        PhotoSelectionEdit.Polygon -> PhotoPolygonMaskEditor(source,display,layer,subjectMask,{edit=null},::finish,selectionEditing=true)
        PhotoSelectionEdit.Brush -> PhotoMaskBrushEditor(source,display,layer,subjectMask,{edit=null},::finish,selectionEditing=true)
        PhotoSelectionEdit.BrushSelect -> {
            LaunchedEffect(draft) {
                try {
                    brushInitial = when {
                        draft == PhotoLayerMask() && document.selectionMask == null && document.selection == null ->
                            PhotoLayerMask(inverted = true)
                        draft.components.isNotEmpty() || draft.needsImageSamples || draft.density != 1f || !draft.enabled ->
                            withContext(Dispatchers.Default) {
                                // 先に複合選択を合成し、その最終アルファにブラシを適用する。
                                val alpha = PhotoLayerMaskCache().bitmap(draft, source.width, source.height, source = source)
                                try { PhotoLayerMask(rasterAlpha = PhotoRasterAlpha.fromBitmap(alpha)) }
                                finally { alpha.recycle() }
                            }
                        else -> draft
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    refineError = true
                    edit = null
                }
            }
            val initialSelection = brushInitial
            if (initialSelection == null) {
                EditorToolSheet(onDismissRequest = { edit = null }) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp),
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        TextButton(onClick = { edit = null }) { Text("キャンセル") }
                    }
                }
            } else {
                PhotoMaskBrushEditor(
                    source, display.copy(selectionMask = initialSelection), layer, subjectMask, { edit = null }, ::finish,
                    selectionEditing = true, brushSelect = true,
                )
            }
        }
        PhotoSelectionEdit.Set -> PhotoMaskSetEditor(source,display,layer,subjectMask,{edit=null},::finish,selectionEditing=true)
        PhotoSelectionEdit.Transform -> PhotoSelectionTransformEditor(source,draft,{edit=null}) { draft=it;edit=null }
        PhotoSelectionEdit.Reshape -> PhotoSelectionReshapeEditor(source,draft,{edit=null}) { draft=it;edit=null }
        PhotoSelectionEdit.MagicWand -> PhotoMagicWandEditor(selectionSource,draft,{edit=null}) { draft=it;edit=null }
        PhotoSelectionEdit.QuickSelect -> PhotoQuickSelectEditor(selectionSource,draft,{edit=null}) { draft=it;edit=null }
        PhotoSelectionEdit.Lasso -> PhotoSelectionLassoEditor(selectionSource,display,subjectMask,draft,
            onCancel={edit=null},onApply={ value -> draft=value;edit=null })
        PhotoSelectionEdit.ObjectSelect -> PhotoObjectSelectEditor(selectionSource,display,draft,
            cachedSubjectMask=if(sampleAllLayers)null else subjectMask,maskProvider=currentSubjectMaskProvider,
            onCancel={edit=null},onApply={ value -> draft=value;edit=null })
        PhotoSelectionEdit.TapSelect -> PhotoTapSelectEditor(selectionSource,display,
            document.selectionMask ?: document.selection?.let { PhotoLayerMask(it) },sampleAllLayers,
            provider={ image -> currentSubjectAlphaMaskProvider?.invoke(image) ?: sampleEngine.subjectAlphaMasks(image) },
            onCancel={edit=null},onApply={ value -> draft=value;edit=null })
        null -> Unit
    }
}

