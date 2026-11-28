package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Rect as AndroidRect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal enum class PhotoObjectSelectQuality { Fast, Precise }

/** 表示上の矩形を切り抜き・回転・反転を反映した元画像の矩形へ変換する。 */
internal fun photoObjectPromptBounds(width:Int,height:Int,geometry:PhotoDisplayGeometry,start:PhotoPoint,end:PhotoPoint):AndroidRect {
    require(width>0 && height>0)
    val left=min(start.x,end.x).coerceIn(0f,1f)
    val top=min(start.y,end.y).coerceIn(0f,1f)
    val right=max(start.x,end.x).coerceIn(0f,1f)
    val bottom=max(start.y,end.y).coerceIn(0f,1f)
    val corners=listOf(PhotoPoint(left,top),PhotoPoint(right,top),PhotoPoint(left,bottom),PhotoPoint(right,bottom)).map(geometry::source)
    val sourceLeft=corners.minOf { it.x }.coerceIn(0f,1f)
    val sourceTop=corners.minOf { it.y }.coerceIn(0f,1f)
    val sourceRight=corners.maxOf { it.x }.coerceIn(0f,1f)
    val sourceBottom=corners.maxOf { it.y }.coerceIn(0f,1f)
    val x0=floor(sourceLeft*width).toInt().coerceIn(0,width-1)
    val y0=floor(sourceTop*height).toInt().coerceIn(0,height-1)
    val x1=ceil(sourceRight*width).toInt().coerceIn(x0+1,width)
    val y1=ceil(sourceBottom*height).toInt().coerceIn(y0+1,height)
    return AndroidRect(x0,y0,x1,y1)
}

/** 指定範囲だけをモデルへ渡し、結果を元画像座標の非破壊selection maskへ戻す。 */
internal suspend fun createPhotoObjectSelection(source:Bitmap,geometry:PhotoDisplayGeometry,start:PhotoPoint,end:PhotoPoint,
    quality:PhotoObjectSelectQuality,cachedSubjectMask:Bitmap?,maskProvider:(suspend (Bitmap)->Bitmap)?):PhotoLayerMask {
    require(source.width in 1..4096 && source.height in 1..4096 && source.width.toLong()*source.height<=16_777_216L)
    val bounds=photoObjectPromptBounds(source.width,source.height,geometry,start,end)
    val crop=Bitmap.createBitmap(source,bounds.left,bounds.top,bounds.width(),bounds.height())
    var modelInput:Bitmap=crop
    var detected:Bitmap?=null
    var result:Bitmap?=null
    return try {
        if(cachedSubjectMask!=null && cachedSubjectMask.width==source.width && cachedSubjectMask.height==source.height) {
            detected=Bitmap.createBitmap(cachedSubjectMask,bounds.left,bounds.top,bounds.width(),bounds.height())
        } else {
            val scale=if(quality==PhotoObjectSelectQuality.Fast)min(1f,512f/max(crop.width,crop.height)) else 1f
            if(scale<1f)modelInput=Bitmap.createScaledBitmap(crop,max(1,(crop.width*scale).toInt()),max(1,(crop.height*scale).toInt()),true)
            val provider=maskProvider ?: error("被写体モデルを利用できません")
            detected=provider(modelInput)
        }
        val foreground=requireNotNull(detected)
        result=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
        AndroidCanvas(result!!).drawBitmap(foreground,null,bounds,AndroidPaint(AndroidPaint.FILTER_BITMAP_FLAG or AndroidPaint.ANTI_ALIAS_FLAG))
        PhotoLayerMask(rasterAlpha=withContext(Dispatchers.Default) { PhotoRasterAlpha.fromBitmap(result!!) })
    } finally {
        result?.takeUnless { it.isRecycled }?.recycle()
        detected?.takeUnless { it.isRecycled || it===modelInput || it===crop || it===source }?.recycle()
        if(modelInput!==crop && modelInput!==source && !modelInput.isRecycled)modelInput.recycle()
        if(crop!==source && !crop.isRecycled)crop.recycle()
    }
}

/** 指定矩形内の被写体を選択し、元画像座標へ保存する。 */
@Composable
internal fun PhotoObjectSelectEditor(source:Bitmap,document:PhotoDocument,initial:PhotoLayerMask,cachedSubjectMask:Bitmap?,
    maskProvider:(suspend (Bitmap)->Bitmap)?,onCancel:()->Unit,onApply:(PhotoLayerMask)->Unit) {
    val context=LocalContext.current
    val engine=remember { PhotoEditEngine(context.applicationContext) }
    val layer=remember { PhotoLayer.Adjustment(PhotoAdjustmentLayer(id="global-object-selection")) }
    val aspect=source.width.toFloat()/source.height
    val geometry=remember(document,aspect) { PhotoDisplayGeometry(document,aspect) }
    val crop=document.crop
    val croppedAspect=aspect*(crop.right-crop.left)/(crop.bottom-crop.top)
    val displayAspect=if(document.rotation.mod(2)==0)croppedAspect else 1f/croppedAspect
    var mask by remember(source,document) { mutableStateOf(initial) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var rendering by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var drawing by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<Rect?>(null) }
    var quality by remember { mutableStateOf(PhotoObjectSelectQuality.Fast) }
    var overlayMode by remember { mutableStateOf(PhotoMaskOverlayMode.EditedPhoto) }
    var overlayColor by remember { mutableIntStateOf(PhotoMaskOverlayColor.Blue.color) }
    var overlayOpacity by remember { mutableFloatStateOf(.45f) }
    var showOverlayAlways by remember { mutableStateOf(true) }
    val currentBusy by rememberUpdatedState(busy)
    val currentRendering by rememberUpdatedState(rendering)
    val currentActive by rememberUpdatedState(active)
    val currentProvider by rememberUpdatedState(maskProvider)
    val undo=remember { mutableStateListOf<PhotoLayerMask>() }
    val redo=remember { mutableStateListOf<PhotoLayerMask>() }
    val scope=rememberCoroutineScope()

    fun close() { active=false;onCancel() }
    LaunchedEffect(mask,overlayMode,overlayColor,overlayOpacity,showOverlayAlways) {
        rendering=true
        try {
            preview=renderPhotoMaskEditorPreview(engine,source,document,layer,mask,cachedSubjectMask,true,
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

    Dialog(onDismissRequest=::close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        EditorSurface {
            Column(Modifier.fillMaxSize().background(EditorBackground).safeDrawingPadding().padding(12.dp).testTag("photo-object-select-editor")) {
                Row(Modifier.fillMaxWidth().editorGlass(24),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(onClick=::close,modifier=Modifier.testTag("photo-object-select-cancel")) { Text("キャンセル") }
                    FilmTool(FilmIcon.Undo,"元に戻す",undo.isNotEmpty() && !drawing && !busy,false,modifier=Modifier.testTag("photo-object-select-undo")) {
                        redo.add(mask);mask=undo.removeAt(undo.lastIndex);prompt=null;error=null
                    }
                    FilmTool(FilmIcon.Redo,"やり直す",redo.isNotEmpty() && !drawing && !busy,false,modifier=Modifier.testTag("photo-object-select-redo")) {
                        undo.add(mask);mask=redo.removeAt(redo.lastIndex);prompt=null;error=null
                    }
                    TextButton(onClick={if(!busy && !drawing && !rendering && active){active=false;onApply(mask)}},
                        enabled=!busy && !drawing && !rendering,modifier=Modifier.testTag("photo-object-select-apply")) { Text("適用") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical=10.dp),contentAlignment=Alignment.Center) {
                    val width=minOf(maxWidth,maxHeight*displayAspect)
                    Box(Modifier.width(width).aspectRatio(displayAspect).clipToBounds().background(Color(0xFF24262E))
                        .testTag("photo-object-select-canvas")
                        .semantics { stateDescription=when { preview==null->"準備中";busy || rendering->"更新中";drawing->"範囲指定中";mask!=initial->"選択済み";else->"表示中" } }
                        .pointerInput(preview!=null,quality) {
                            if(preview==null)return@pointerInput
                            awaitEachGesture {
                                if(currentBusy || currentRendering || !currentActive)return@awaitEachGesture
                                val down=awaitFirstDown(requireUnconsumed=false)
                                down.consume()
                                val start=PhotoPoint((down.position.x/size.width).coerceIn(0f,1f),(down.position.y/size.height).coerceIn(0f,1f))
                                var end=start
                                var released=false
                                drawing=true;error=null
                                fun updatePrompt(point:Offset) {
                                    val x=(point.x/size.width).coerceIn(0f,1f)
                                    val y=(point.y/size.height).coerceIn(0f,1f)
                                    end=PhotoPoint(x,y)
                                    prompt=Rect(min(start.x,x)*size.width,min(start.y,y)*size.height,
                                        max(start.x,x)*size.width,max(start.y,y)*size.height)
                                }
                                updatePrompt(down.position)
                                try {
                                    while(true) {
                                        val event=awaitPointerEvent()
                                        if(event.changes.any { it.id!=down.id && it.pressed })break
                                        val pointer=event.changes.firstOrNull { it.id==down.id } ?: break
                                        updatePrompt(pointer.position)
                                        pointer.consume()
                                        if(!pointer.pressed) { released=true;break }
                                    }
                                    val minSize=12.dp.toPx()
                                    if(released && abs(end.x-start.x)*size.width>=minSize && abs(end.y-start.y)*size.height>=minSize) {
                                        busy=true
                                        val from=start;val to=end;val selectedQuality=quality
                                        scope.launch {
                                            try {
                                                val next=createPhotoObjectSelection(source,geometry,from,to,selectedQuality,
                                                    cachedSubjectMask,currentProvider)
                                                if(next!=mask) { undo.add(mask);if(undo.size>40)undo.removeAt(0);redo.clear() }
                                                mask=next;prompt=null
                                            } catch(problem:CancellationException) { throw problem }
                                            catch(_:Exception) { error="オブジェクトを選択できませんでした" }
                                            finally { busy=false }
                                        }
                                    } else {
                                        prompt=null
                                        if(released)error="範囲を大きく囲んでください"
                                    }
                                } catch(problem:CancellationException) { throw problem }
                                catch(_:Exception) { prompt=null;error="範囲を指定できませんでした" }
                                finally { drawing=false }
                            }
                        }) {
                        preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                        prompt?.let { area ->
                            Canvas(Modifier.fillMaxSize()) {
                                drawRect(Color(0x339DC5FF),Offset(area.left,area.top),androidx.compose.ui.geometry.Size(area.width,area.height))
                                drawRect(Color(0xFF9DC5FF),Offset(area.left,area.top),androidx.compose.ui.geometry.Size(area.width,area.height),style=Stroke(2.dp.toPx()))
                            }
                        }
                        if(preview==null || busy || rendering)CircularProgressIndicator(Modifier.align(Alignment.Center).testTag("photo-object-select-progress"))
                    }
                }
                error?.let { Text(it,Modifier.testTag("photo-object-select-error")) }
                Row(Modifier.fillMaxWidth().editorGlass(24).horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),
                    horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    FilterChip(selected=quality==PhotoObjectSelectQuality.Fast,onClick={quality=PhotoObjectSelectQuality.Fast},
                        enabled=!busy && !drawing,label={Text("高速")},modifier=Modifier.testTag("photo-object-select-fast"))
                    FilterChip(selected=quality==PhotoObjectSelectQuality.Precise,onClick={quality=PhotoObjectSelectQuality.Precise},
                        enabled=!busy && !drawing,label={Text("高精度")},modifier=Modifier.testTag("photo-object-select-precise"))
                    PhotoMaskOverlayPicker(overlayMode,{overlayMode=it},overlayColor,{overlayColor=it},overlayOpacity,{overlayOpacity=it},
                        showOverlayAlways,{showOverlayAlways=it},!busy && !drawing && !rendering,"photo-object-select-view",source)
                }
            }
        }
    }
}
