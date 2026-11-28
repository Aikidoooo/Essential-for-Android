package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** 指で囲った輪郭を元画像座標の選択alphaとして作り、既存のProject保存形式へ渡す。 */
internal suspend fun createPhotoLassoSelection(width:Int,height:Int,points:List<PhotoPoint>):PhotoLayerMask=withContext(Dispatchers.Default) {
    require(width in 1..4096 && height in 1..4096 && width.toLong()*height<=16_777_216L)
    require(points.size in 3..32_768 && points.all { it.x.isFinite() && it.y.isFinite() && abs(it.x)<=1_000_000f && abs(it.y)<=1_000_000f })
    val path=AndroidPath().apply {
        fillType=AndroidPath.FillType.EVEN_ODD
        moveTo(points.first().x*width,points.first().y*height)
        points.drop(1).forEach { lineTo(it.x*width,it.y*height) }
        close()
    }
    val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    try {
        AndroidCanvas(bitmap).drawPath(path,AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color=AndroidColor.WHITE
            style=AndroidPaint.Style.FILL
        })
        PhotoLayerMask(rasterAlpha=PhotoRasterAlpha.fromBitmap(bitmap))
    } finally { bitmap.recycle() }
}

/** 指の軌跡を追って自由形状を囲み、境界のぼかしと選択履歴を編集する。 */
@Composable
internal fun PhotoSelectionLassoEditor(source:Bitmap,document:PhotoDocument,subjectMask:Bitmap?,initial:PhotoLayerMask,
    onCancel:()->Unit,onApply:(PhotoLayerMask)->Unit) {
    val context=LocalContext.current
    val engine=remember { PhotoEditEngine(context.applicationContext) }
    val layer=remember { PhotoLayer.Adjustment(PhotoAdjustmentLayer(id="global-lasso-selection")) }
    val aspect=source.width.toFloat()/source.height
    val geometry=remember(document,aspect) { PhotoDisplayGeometry(document,aspect) }
    val crop=document.crop
    val croppedAspect=aspect*(crop.right-crop.left)/(crop.bottom-crop.top)
    val displayAspect=if(document.rotation.mod(2)==0)croppedAspect else 1f/croppedAspect
    var mask by remember(source,document) { mutableStateOf(initial) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var rendering by remember { mutableStateOf(true) }
    var pathPoints by remember { mutableStateOf<List<PhotoPoint>>(emptyList()) }
    var drawing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var featherRadius by remember { mutableIntStateOf(0) }
    var overlayMode by remember { mutableStateOf(PhotoMaskOverlayMode.EditedPhoto) }
    var overlayColor by remember { mutableIntStateOf(PhotoMaskOverlayColor.Blue.color) }
    var overlayOpacity by remember { mutableFloatStateOf(.45f) }
    var showOverlayAlways by remember { mutableStateOf(true) }
    val currentBusy by rememberUpdatedState(busy)
    val currentRendering by rememberUpdatedState(rendering)
    val currentActive by rememberUpdatedState(active)
    val undo=remember { mutableStateListOf<PhotoLayerMask>() }
    val redo=remember { mutableStateListOf<PhotoLayerMask>() }
    val scope=rememberCoroutineScope()

    fun cancelEditor() { active=false;onCancel() }
    fun change(next:PhotoLayerMask) {
        if(next!=mask) { undo.add(mask);if(undo.size>40)undo.removeAt(0);redo.clear() }
        mask=next;error=null
    }

    LaunchedEffect(mask,featherRadius,overlayMode,overlayColor,overlayOpacity,showOverlayAlways) {
        rendering=true
        try {
            val previewMask=if(featherRadius>0)refinePhotoSelection(source,mask,PhotoSelectionRefinementOperation.Feather,featherRadius) else mask
            preview=renderPhotoMaskEditorPreview(engine,source,document,layer,previewMask,subjectMask,true,
                photoMaskOverlayPreviewMode(overlayMode,showOverlayAlways),overlayColor,overlayOpacity)
            error=null
        } catch(problem:CancellationException) { throw problem }
        catch(_:Exception) { error="選択を表示できませんでした" }
        finally { rendering=false }
    }
    DisposableEffect(engine) { onDispose { engine.releaseLayerCache() } }
    DisposableEffect(preview) {
        val bitmap=preview
        onDispose { bitmap?.takeUnless { it.isRecycled }?.recycle() }
    }

    fun applySelection() {
        if(busy || drawing || rendering || !active)return
        busy=true;error=null
        scope.launch {
            try {
                val value=if(featherRadius>0)refinePhotoSelection(source,mask,PhotoSelectionRefinementOperation.Feather,featherRadius) else mask
                active=false;onApply(value)
            } catch(problem:CancellationException) { throw problem }
            catch(_:Exception) { error="選択を適用できませんでした" }
            finally { busy=false }
        }
    }

    Dialog(onDismissRequest=::cancelEditor,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        EditorSurface {
            Column(Modifier.fillMaxSize().background(EditorBackground).safeDrawingPadding().padding(12.dp).testTag("photo-selection-lasso-editor")) {
                Row(Modifier.fillMaxWidth().editorGlass(24),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(onClick=::cancelEditor,modifier=Modifier.testTag("photo-selection-lasso-cancel")) { Text("キャンセル") }
                    FilmTool(FilmIcon.Undo,"元に戻す",undo.isNotEmpty() && !drawing && !busy,false,modifier=Modifier.testTag("photo-selection-lasso-undo")) {
                        redo.add(mask);mask=undo.removeAt(undo.lastIndex);pathPoints=emptyList();error=null
                    }
                    FilmTool(FilmIcon.Redo,"やり直す",redo.isNotEmpty() && !drawing && !busy,false,modifier=Modifier.testTag("photo-selection-lasso-redo")) {
                        undo.add(mask);mask=redo.removeAt(redo.lastIndex);pathPoints=emptyList();error=null
                    }
                    TextButton(onClick=::applySelection,enabled=!busy && !drawing && !rendering,modifier=Modifier.testTag("photo-selection-lasso-apply")) { Text("適用") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical=10.dp),contentAlignment=Alignment.Center) {
                    val width=minOf(maxWidth,maxHeight*displayAspect)
                    Box(Modifier.width(width).aspectRatio(displayAspect).clipToBounds().background(Color(0xFF24262E))
                        .testTag("photo-selection-lasso-canvas")
                        .semantics { stateDescription=when { preview==null->"準備中";busy || rendering->"更新中";drawing->"描画中";else->"表示中" } }
                        .pointerInput(preview!=null) {
                            if(preview==null)return@pointerInput
                            awaitEachGesture {
                                 if(currentBusy || currentRendering || !currentActive)return@awaitEachGesture
                                val down=awaitFirstDown(requireUnconsumed=false)
                                down.consume()
                                val sampled=mutableListOf<PhotoPoint>()
                                var released=false
                                var accepted=false
                                val previousPath=pathPoints
                                fun add(position:Offset,force:Boolean=false) {
                                    val lastScreen=sampled.lastOrNull()?.let { point ->
                                        val shown=geometry.display(point)
                                        Offset(shown.x*size.width,shown.y*size.height)
                                    }
                                     if(force || lastScreen==null || (Offset(position.x.coerceIn(0f,size.width.toFloat()),position.y.coerceIn(0f,size.height.toFloat()))-lastScreen).getDistance()>=1.5.dp.toPx()) {
                                        val shown=PhotoPoint((position.x/size.width).coerceIn(0f,1f),(position.y/size.height).coerceIn(0f,1f))
                                        sampled.add(geometry.source(shown))
                                        pathPoints=sampled.toList()
                                    }
                                }
                                drawing=true;error=null
                                try {
                                    add(down.position,true)
                                    while(true) {
                                        val event=awaitPointerEvent()
                                        if(event.changes.any { it.id!=down.id && it.pressed })break
                                        val pointer=event.changes.firstOrNull { it.id==down.id } ?: break
                                        add(pointer.position)
                                        pointer.consume()
                                        if(!pointer.pressed) { released=true;break }
                                    }
                                    if(released && sampled.size>=3) {
                                        busy=true
                                        accepted=true
                                        scope.launch {
                                            try { change(createPhotoLassoSelection(source.width,source.height,sampled)) }
                                            catch(problem:CancellationException) { throw problem }
                                            catch(_:Exception) { pathPoints=previousPath;error="選択範囲を作成できませんでした" }
                                            finally { busy=false }
                                        }
                                    } else {
                                        pathPoints=previousPath
                                        if(released)error="輪郭をもう少し長く描いてください"
                                    }
                                } catch(problem:CancellationException) { throw problem }
                                catch(_:Exception) { pathPoints=previousPath;error="選択範囲を作成できませんでした" }
                                finally { drawing=false;if(!accepted)busy=false;if(!accepted && !released)pathPoints=previousPath }
                            }
                        }) {
                        preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                        if(preview==null || busy || rendering)CircularProgressIndicator(Modifier.align(Alignment.Center).testTag("photo-selection-lasso-progress"))
                        Canvas(Modifier.fillMaxSize()) {
                            if(pathPoints.size>=2) {
                                val shown=pathPoints.map(geometry::display).map { Offset(it.x*size.width,it.y*size.height) }
                                val path=Path().apply { moveTo(shown.first().x,shown.first().y);shown.drop(1).forEach { lineTo(it.x,it.y) };if(pathPoints.size>=3)close() }
                                if(pathPoints.size>=3)drawPath(path,Color(0x229DC5FF))
                                drawPath(path,Color(0xFF9DC5FF),style=Stroke(2.dp.toPx()))
                            }
                        }
                    }
                }
                error?.let { Text(it,Modifier.testTag("photo-selection-lasso-error")) }
                Row(Modifier.fillMaxWidth().editorGlass(24).padding(horizontal=8.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
                    PhotoAdjustmentControl("ぼかし","${featherRadius}px",featherRadius.toFloat(),0f..64f,"photo-selection-lasso-feather") {
                        featherRadius=it.toInt().coerceIn(0,64)
                    }
                    PhotoMaskOverlayPicker(overlayMode,{overlayMode=it},overlayColor,{overlayColor=it},overlayOpacity,{overlayOpacity=it},
                        showOverlayAlways,{showOverlayAlways=it},!busy && !drawing && !rendering,"photo-selection-lasso-view",source)
                    TextButton(onClick={change(initial);pathPoints=emptyList()},enabled=!busy && !drawing && mask!=initial,
                        modifier=Modifier.testTag("photo-selection-lasso-reset")) { Text("リセット") }
                }
            }
        }
    }
}
