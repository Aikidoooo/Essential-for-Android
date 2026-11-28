package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlin.math.cos
import kotlin.math.sin

private data class MaskFrameDraft(val region:PhotoRegion,val shape:PhotoMaskShape)

/** 枠とハンドルは指へ追従させ、画像合成は離指後に背景で更新する。 */
@Composable
internal fun PhotoMaskFrameEditor(source:Bitmap,document:PhotoDocument,layer:PhotoLayer,subjectMask:Bitmap?,onCancel:()->Unit,onApply:(PhotoLayerMask)->Unit,selectionEditing:Boolean=false,previewMask:((PhotoLayerMask)->PhotoLayerMask)?=null) {
    val context=LocalContext.current
    val engine=remember { PhotoEditEngine(context.applicationContext) }
    val initial=remember(layer.key) { (if(selectionEditing)document.selectionMask else document.layerMasks[layer.key]) ?: PhotoLayerMask() }
    var draft by remember { mutableStateOf(MaskFrameDraft(initial.region,initial.shape)) }
    var committed by remember { mutableStateOf(draft) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var rendering by remember { mutableStateOf(true) }
    var dragging by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    var overlayMode by remember { mutableStateOf(PhotoMaskOverlayMode.EditedPhoto) }
    var overlayColor by remember { mutableIntStateOf(PhotoMaskOverlayColor.Red.color) }
    var overlayOpacity by remember { mutableFloatStateOf(.45f) }
    var showOverlayAlways by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    val undo=remember { mutableStateListOf<MaskFrameDraft>() };val redo=remember { mutableStateListOf<MaskFrameDraft>() }
    val aspect=source.width.toFloat()/source.height
    val geometry=remember(document,aspect,layer.key,selectionEditing) { PhotoDisplayGeometry(document,aspect,if(selectionEditing)PhotoPlane.Identity else document.parentPlane(layer.key,aspect)) }
    val sampler=remember(initial,layer,aspect) { PhotoMaskSampler(initial,aspect,layer.maskTransform(aspect)) }
    fun change(value:MaskFrameDraft,previous:MaskFrameDraft=draft) {
        if(value!=previous) { undo.add(previous);if(undo.size>40)undo.removeAt(0);redo.clear() }
        draft=value;committed=value;message=null
    }
    fun display(point:PhotoPoint)=sampler.canvasPoint(point.x,point.y).let(geometry::display)
    fun close() { active=false;onCancel() }
    LaunchedEffect(committed,overlayMode,overlayColor,overlayOpacity,showOverlayAlways) {
        rendering=true
        try {
            val local=initial.copy(region=committed.region,shape=committed.shape,polygon=emptyList())
            val mask=previewMask?.invoke(local) ?: local
            preview=renderPhotoMaskEditorPreview(engine,source,document,layer,mask,subjectMask,selectionEditing,photoMaskOverlayPreviewMode(overlayMode,showOverlayAlways),overlayColor,overlayOpacity)
            rendering=false;message=null
        } catch(error:CancellationException) { throw error }
        catch(_:Exception) { rendering=false;message="マスクを表示できませんでした" }
    }
    DisposableEffect(engine) { onDispose { engine.releaseLayerCache() } }
    DisposableEffect(preview) {
        val bitmap=preview
        onDispose { bitmap?.let { if(!it.isRecycled)it.recycle() } }
    }
    val crop=document.crop
    val croppedAspect=aspect*(crop.right-crop.left)/(crop.bottom-crop.top)
    val displayAspect=if(document.rotation.mod(2)==0)croppedAspect else 1f/croppedAspect
    Dialog(onDismissRequest=::close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        EditorSurface {
            Column(Modifier.fillMaxSize().background(EditorBackground).safeDrawingPadding().padding(12.dp).testTag("photo-mask-frame-editor")) {
                Row(Modifier.fillMaxWidth().editorGlass(24),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick=::close,modifier=Modifier.testTag("photo-mask-frame-cancel")) { Text("キャンセル") }
                    FilmTool(FilmIcon.Undo,"元に戻す",undo.isNotEmpty() && !dragging,false,modifier=Modifier.testTag("photo-mask-frame-undo")) { redo.add(draft);draft=undo.removeAt(undo.lastIndex);committed=draft }
                    FilmTool(FilmIcon.Redo,"やり直す",redo.isNotEmpty() && !dragging,false,modifier=Modifier.testTag("photo-mask-frame-redo")) { undo.add(draft);draft=redo.removeAt(redo.lastIndex);committed=draft }
                    TextButton(onClick={active=false;onApply(initial.copy(region=draft.region,shape=draft.shape,polygon=emptyList()))},enabled=!dragging,modifier=Modifier.testTag("photo-mask-frame-apply")) { Text("適用") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical=10.dp),contentAlignment=Alignment.Center) {
                    val width=minOf(maxWidth,maxHeight*displayAspect)
                    Box(Modifier.width(width).aspectRatio(displayAspect).clipToBounds().background(Color(0xFF24262E)).testTag("photo-mask-frame-canvas")
                        .semantics { contentDescription="マスクの範囲を編集";stateDescription=if(preview==null)"準備中" else if(rendering)"更新中" else "表示中" }
                        .pointerInput(layer.key,preview!=null) {
                            if(preview==null)return@pointerInput
                            awaitEachGesture {
                                val down=awaitFirstDown();val previous=draft
                                fun screen(point:PhotoPoint)=display(point).let { Offset(it.x*size.width,it.y*size.height) }
                                fun anchor(point:Offset)=geometry.source(PhotoPoint(point.x/size.width,point.y/size.height)).let { sampler.point(it.x,it.y) }
                                val center=PhotoPoint((previous.region.left+previous.region.right)/2,(previous.region.top+previous.region.bottom)/2)
                                val handles=photoMaskFrameHandles(previous.region)
                                val nearest=handles.indices.minBy { (screen(handles[it])-down.position).getDistance() }
                                val handleDistance=(screen(handles[nearest])-down.position).getDistance()
                                val at=anchor(down.position)
                                val handle=if(handleDistance<=24.dp.toPx() && handleDistance<(screen(center)-down.position).getDistance())nearest else -1
                                if(handle<0 && !(at.x in previous.region.left..previous.region.right && at.y in previous.region.top..previous.region.bottom))return@awaitEachGesture
                                down.consume();dragging=true
                                var accepted=false
                                try {
                                    while(true) {
                                        val event=awaitPointerEvent()
                                        if(event.changes.any { it.id!=down.id && it.pressed })break
                                        val pointer=event.changes.firstOrNull { it.id==down.id } ?: break
                                        if(pointer.isConsumed)break
                                        draft=previous.copy(region=dragPhotoMaskFrame(previous.region,handle,at,anchor(pointer.position)))
                                        pointer.consume()
                                        if(!pointer.pressed) { if(active) { change(draft,previous);accepted=true };break }
                                    }
                                } finally { if(!accepted)draft=previous;dragging=false }
                            }
                        }) {
                        preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                        if(preview==null)CircularProgressIndicator(Modifier.align(Alignment.Center))
                        Canvas(Modifier.fillMaxSize()) {
                            fun screen(point:PhotoPoint)=display(point).let { Offset(it.x*size.width,it.y*size.height) }
                            val region=draft.region
                            val boundary=if(draft.shape==PhotoMaskShape.Rectangle)photoMaskFrameHandles(region).take(4) else List(64) { index ->
                                val angle=index*Math.PI*2/64
                                PhotoPoint((region.left+region.right)/2+cos(angle).toFloat()*(region.right-region.left)/2,(region.top+region.bottom)/2+sin(angle).toFloat()*(region.bottom-region.top)/2)
                            }
                            val path=Path().apply { boundary.map(::screen).forEachIndexed { index,point -> if(index==0)moveTo(point.x,point.y) else lineTo(point.x,point.y) };this.close() }
                            drawPath(path,Color(0xFF9DC5FF).copy(alpha=.08f));drawPath(path,Color(0xFF9DC5FF),style=Stroke(2.dp.toPx()))
                            val handles=photoMaskFrameHandles(region).map(::screen)
                            val box=Path().apply { handles.take(4).forEachIndexed { index,point -> if(index==0)moveTo(point.x,point.y) else lineTo(point.x,point.y) };this.close() }
                            if(draft.shape==PhotoMaskShape.Ellipse)drawPath(box,Color.White.copy(alpha=.4f),style=Stroke(1.dp.toPx()))
                            handles.forEach { point -> drawCircle(Color.Black.copy(alpha=.65f),7.dp.toPx(),point);drawCircle(Color.White,4.dp.toPx(),point) }
                            val center=screen(PhotoPoint((region.left+region.right)/2,(region.top+region.bottom)/2));val reach=6.dp.toPx()
                            drawLine(Color.White,center-Offset(reach,0f),center+Offset(reach,0f),2.dp.toPx());drawLine(Color.White,center-Offset(0f,reach),center+Offset(0f,reach),2.dp.toPx())
                        }
                    }
                }
                message?.let { Text(it) }
                Row(Modifier.fillMaxWidth().editorGlass(24).padding(8.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
                    PhotoMaskShape.entries.forEach { shape -> FilterChip(selected=draft.shape==shape,onClick={change(draft.copy(shape=shape))},enabled=!dragging,label={Text(if(shape==PhotoMaskShape.Rectangle)"矩形" else "楕円")},modifier=Modifier.testTag("photo-mask-frame-${shape.name}")) }
                    PhotoMaskOverlayPicker(overlayMode,{overlayMode=it},overlayColor,{overlayColor=it},overlayOpacity,{overlayOpacity=it},showOverlayAlways,{showOverlayAlways=it},!dragging,"photo-mask-frame-view",source)
                }
            }
        }
    }
}


