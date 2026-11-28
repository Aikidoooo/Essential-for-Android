package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jp.essential.app.feature.files.SubjectAlphaMask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor

/** タップ位置に重なる被写体の中から、最も確かなmaskを選ぶ。 */
internal fun photoSubjectIndexAt(masks:List<SubjectAlphaMask>,x:Int,y:Int):Int? {
    var selected:Int?=null
    var strongest=31
    masks.forEachIndexed { index,mask ->
        if(x !in mask.left until mask.left+mask.width || y !in mask.top until mask.top+mask.height)return@forEachIndexed
        val confidence=mask.alpha[(y-mask.top)*mask.width+(x-mask.left)].toInt() and 255
        if(confidence>strongest) { strongest=confidence;selected=index }
    }
    return selected
}

/** 個別被写体のconfidence maskを元画像座標のPhoto selectionへ変換する。 */
internal suspend fun photoSubjectSelectionMask(sourceWidth:Int,sourceHeight:Int,subject:SubjectAlphaMask):PhotoLayerMask {
    require(sourceWidth in 1..4096 && sourceHeight in 1..4096 && sourceWidth.toLong()*sourceHeight<=16_777_216L)
    require(subject.left+subject.width<=sourceWidth && subject.top+subject.height<=sourceHeight)
    val bitmap=Bitmap.createBitmap(sourceWidth,sourceHeight,Bitmap.Config.ARGB_8888)
    try {
        val row=IntArray(subject.width)
        for(y in 0 until subject.height) {
            currentCoroutineContext().ensureActive()
            for(x in 0 until subject.width) {
                val alpha=subject.alpha[y*subject.width+x].toInt() and 255
                row[x]=(alpha shl 24) or 0x00FFFFFF
            }
            bitmap.setPixels(row,0,subject.width,subject.left,subject.top+y,subject.width,1)
        }
        return PhotoLayerMask(rasterAlpha=PhotoRasterAlpha.fromBitmap(bitmap))
    } finally { bitmap.recycle() }
}

/** 画像内をタップした被写体だけを置換・加算・減算で選択する。 */
@Composable
internal fun PhotoTapSelectEditor(source:Bitmap,document:PhotoDocument,initialSelection:PhotoLayerMask?,sampleAllLayers:Boolean,
    provider:suspend (Bitmap)->List<SubjectAlphaMask>,onCancel:()->Unit,onApply:(PhotoLayerMask)->Unit) {
    val context=LocalContext.current
    val engine=remember { PhotoEditEngine(context.applicationContext) }
    val layer=remember { PhotoLayer.Adjustment(PhotoAdjustmentLayer(id="tap-select-preview")) }
    val aspect=source.width.toFloat()/source.height
    val previewDocument=if(sampleAllLayers)PhotoDocument() else document
    val crop=previewDocument.crop
    val cropAspect=aspect*(crop.right-crop.left)/(crop.bottom-crop.top)
    val displayAspect=if(previewDocument.rotation.mod(2)==0)cropAspect else 1f/cropAspect
    val geometry=remember(previewDocument,aspect) { PhotoDisplayGeometry(previewDocument,aspect) }
    var subjects by remember(source) { mutableStateOf<List<SubjectAlphaMask>>(emptyList()) }
    var selection by remember(source,initialSelection) { mutableStateOf(initialSelection) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(true) }
    var rendering by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var mergeMode by remember { mutableStateOf(PhotoSelectionMergeMode.Replace) }
    val undo=remember { mutableStateListOf<PhotoLayerMask?>() }
    val redo=remember { mutableStateListOf<PhotoLayerMask?>() }
    val scope=rememberCoroutineScope()
    val currentProvider by rememberUpdatedState(provider)

    LaunchedEffect(source) {
        loading=true;error=null
        try {
            subjects=currentProvider(source)
            if(subjects.isEmpty())error="被写体を認識できませんでした"
        } catch(problem:CancellationException) { throw problem }
        catch(_:Exception) { error="被写体を認識できませんでした" }
        finally { loading=false }
    }
    LaunchedEffect(selection,subjects,loading) {
        if(loading)return@LaunchedEffect
        rendering=true
        try {
            val visibleMask=selection ?: PhotoLayerMask(density=0f)
            preview=renderPhotoMaskEditorPreview(engine,source,previewDocument,layer,visibleMask,null,true,
                PhotoMaskOverlayMode.ColorOverlay,PhotoMaskOverlayColor.Blue.color,.48f)
            error=error?.takeIf { subjects.isEmpty() }
        } catch(problem:CancellationException) { throw problem }
        catch(_:Exception) { error="選択を表示できませんでした" }
        finally { rendering=false }
    }
    DisposableEffect(engine) { onDispose { engine.releaseLayerCache() } }
    DisposableEffect(preview) {
        val bitmap=preview
        onDispose { bitmap?.takeUnless { it.isRecycled }?.recycle() }
    }

    Dialog(onDismissRequest=onCancel,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        EditorSurface {
            Column(Modifier.fillMaxSize().background(EditorBackground).safeDrawingPadding().padding(12.dp).testTag("photo-tap-select-editor")) {
                Row(Modifier.fillMaxWidth().editorGlass(24),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(onClick=onCancel,modifier=Modifier.testTag("photo-tap-select-cancel")) { Text("キャンセル") }
                    FilmTool(FilmIcon.Undo,"元に戻す",undo.isNotEmpty() && !loading && !rendering && !selecting,false,
                        modifier=Modifier.testTag("photo-tap-select-undo")) {
                        redo.add(selection);selection=undo.removeAt(undo.lastIndex);error=null
                    }
                    FilmTool(FilmIcon.Redo,"やり直す",redo.isNotEmpty() && !loading && !rendering && !selecting,false,
                        modifier=Modifier.testTag("photo-tap-select-redo")) {
                        undo.add(selection);selection=redo.removeAt(redo.lastIndex);error=null
                    }
                    TextButton(onClick={selection?.let(onApply)},enabled=selection!=null && !loading && !rendering && !selecting,
                        modifier=Modifier.testTag("photo-tap-select-apply")) { Text("適用") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical=10.dp),contentAlignment=Alignment.Center) {
                    val width=minOf(maxWidth,maxHeight*displayAspect)
                    Box(Modifier.width(width).aspectRatio(displayAspect).clipToBounds().testTag("photo-tap-select-canvas")
                        .semantics { stateDescription=when { loading->"被写体を認識中";rendering->"表示を更新中";selecting->"選択を更新中";preview!=null->"表示中";else->"準備中" } }
                        .pointerInput(preview,subjects,loading,rendering,selecting,mergeMode) {
                            if(preview==null || loading || rendering || selecting)return@pointerInput
                            detectTapGestures { offset ->
                                val point=geometry.source(PhotoPoint((offset.x/size.width).coerceIn(0f,1f),(offset.y/size.height).coerceIn(0f,1f)))
                                val x=floor(point.x*source.width).toInt().coerceIn(0,source.width-1)
                                val y=floor(point.y*source.height).toInt().coerceIn(0,source.height-1)
                                val subjectIndex=photoSubjectIndexAt(subjects,x,y)
                                if(subjectIndex==null)error="被写体を認識できませんでした"
                                else scope.launch {
                                    selecting=true;error=null
                                    try {
                                        val area=photoSubjectSelectionMask(source.width,source.height,subjects[subjectIndex])
                                        val next=when(mergeMode) {
                                            PhotoSelectionMergeMode.Replace -> area
                                            PhotoSelectionMergeMode.Add -> selection?.let { mergePhotoMagicWandSelection(it,area,PhotoMaskOperation.Add) } ?: area
                                            PhotoSelectionMergeMode.Subtract -> selection?.let { mergePhotoMagicWandSelection(it,area,PhotoMaskOperation.Subtract) } ?: return@launch
                                            PhotoSelectionMergeMode.Intersect -> area
                                        }
                                        undo.add(selection);redo.clear();selection=next
                                    } catch(problem:CancellationException) { throw problem }
                                    catch(problem:Exception) { error=problem.message ?: "被写体を選択できませんでした" }
                                    finally { selecting=false }
                                }
                            }
                        }) {
                        preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.FillBounds) }
                        if(loading || rendering || selecting)CircularProgressIndicator(Modifier.align(Alignment.Center).testTag("photo-tap-select-progress"))
                    }
                }
                error?.let { Text(it,Modifier.testTag("photo-tap-select-error")) }
                Row(Modifier.fillMaxWidth().editorGlass(24).horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),
                    horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                    listOf(PhotoSelectionMergeMode.Replace,PhotoSelectionMergeMode.Add,PhotoSelectionMergeMode.Subtract).forEach { mode ->
                        FilterChip(selected=mergeMode==mode,onClick={mergeMode=mode},enabled=!loading && !rendering && !selecting &&
                            (mode==PhotoSelectionMergeMode.Replace || selection!=null),label={Text(mode.label)},
                            modifier=Modifier.testTag("photo-tap-select-mode-${mode.name.lowercase()}"))
                    }
                }
            }
        }
    }
}
