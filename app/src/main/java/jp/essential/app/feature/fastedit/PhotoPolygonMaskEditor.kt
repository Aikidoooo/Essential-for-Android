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

/** 頂点は指に直接追従し、重い画像合成はジェスチャー確定後だけ更新する。 */
@Composable
internal fun PhotoPolygonMaskEditor(source:Bitmap,document:PhotoDocument,layer:PhotoLayer,subjectMask:Bitmap?,onCancel:()->Unit,onApply:(PhotoLayerMask)->Unit,selectionEditing:Boolean=false,previewMask:((PhotoLayerMask)->PhotoLayerMask)?=null) {
    val context=LocalContext.current
    val engine=remember { PhotoEditEngine(context.applicationContext) }
    val initial=remember(layer.key) { (if(selectionEditing)document.selectionMask else document.layerMasks[layer.key]) ?: PhotoLayerMask() }
    var points by remember(layer.key) { mutableStateOf(initial.polygon) }
    var committed by remember(layer.key) { mutableStateOf(initial.polygon) }
    var selected by remember { mutableIntStateOf(-1) }
    var dragging by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    var overlayMode by remember { mutableStateOf(PhotoMaskOverlayMode.EditedPhoto) }
    var overlayColor by remember { mutableIntStateOf(PhotoMaskOverlayColor.Red.color) }
    var overlayOpacity by remember { mutableFloatStateOf(.45f) }
    var showOverlayAlways by remember { mutableStateOf(true) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var rendering by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    val undo=remember { mutableStateListOf<List<PhotoPoint>>() };val redo=remember { mutableStateListOf<List<PhotoPoint>>() }
    val aspect=source.width.toFloat()/source.height
    val geometry=remember(document,aspect,layer.key,selectionEditing) { PhotoDisplayGeometry(document,aspect,if(selectionEditing)PhotoPlane.Identity else document.parentPlane(layer.key,aspect)) }
    val sampler=remember(initial,layer,aspect) { PhotoMaskSampler(initial,aspect,layer.maskTransform(aspect)) }
    fun change(next:List<PhotoPoint>,previous:List<PhotoPoint> = points) {
        if(next!=previous) { undo.add(previous);if(undo.size>40)undo.removeAt(0);redo.clear() }
        points=next;committed=next;message=null
    }
    fun display(point:PhotoPoint)=sampler.canvasPoint(point.x,point.y).let(geometry::display)
    fun close() { active=false;onCancel() }
    LaunchedEffect(committed,overlayMode,overlayColor,overlayOpacity,showOverlayAlways) {
        rendering=true
        try {
            val local=initial.copy(polygon=if(committed.size>=3)committed else emptyList())
            val value=previewMask?.invoke(local) ?: local
            preview=renderPhotoMaskEditorPreview(engine,source,document,layer,value,subjectMask,selectionEditing,photoMaskOverlayPreviewMode(overlayMode,showOverlayAlways),overlayColor,overlayOpacity)
            message=null;rendering=false
        } catch(error:CancellationException) { throw error }
        catch(_:Exception) { message="マスクを表示できませんでした";rendering=false }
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
            Column(Modifier.fillMaxSize().background(EditorBackground).safeDrawingPadding().padding(12.dp).testTag("photo-polygon-editor")) {
                Row(Modifier.fillMaxWidth().editorGlass(24),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(onClick=::close,modifier=Modifier.testTag("photo-polygon-cancel")) { Text("キャンセル") }
                    FilmTool(FilmIcon.Undo,"元に戻す",undo.isNotEmpty() && !dragging,false,modifier=Modifier.testTag("photo-polygon-undo")) {
                        redo.add(points);points=undo.removeAt(undo.lastIndex);committed=points;selected=-1
                    }
                    FilmTool(FilmIcon.Redo,"やり直す",redo.isNotEmpty() && !dragging,false,modifier=Modifier.testTag("photo-polygon-redo")) {
                        undo.add(points);points=redo.removeAt(redo.lastIndex);committed=points;selected=-1
                    }
                    TextButton(onClick={active=false;onApply(initial.copy(polygon=points))},enabled=points.size>=3 && !dragging,modifier=Modifier.testTag("photo-polygon-apply")) { Text("適用") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical=10.dp),contentAlignment=Alignment.Center) {
                    val width=minOf(maxWidth,maxHeight*displayAspect)
                    Box(Modifier.width(width).aspectRatio(displayAspect).clipToBounds().background(Color(0xFF24262E)).testTag("photo-polygon-canvas")
                        .semantics { contentDescription="多角形の頂点を編集";stateDescription=if(preview==null)"準備中" else if(rendering)"更新中" else "${points.size}" }
                        .pointerInput(layer.key,preview!=null) {
                            if(preview==null)return@pointerInput
                            awaitEachGesture {
                                val down=awaitFirstDown();down.consume()
                                val previous=points
                                fun screen(point:PhotoPoint)=display(point).let { Offset(it.x*size.width,it.y*size.height) }
                                val nearest=points.indices.minByOrNull { (screen(points[it])-down.position).getDistance() }
                                var index=nearest?.takeIf { (screen(points[it])-down.position).getDistance()<=24.dp.toPx() } ?: -1
                                if(index<0 && points.size>=128) { message="頂点は128個までです";return@awaitEachGesture }
                                val isNew=index<0
                                if(isNew) { index=points.size;points=points+PhotoPoint(0f,0f) }
                                selected=index;dragging=true
                                val grabbed=if(isNew)Offset.Zero else screen(previous[index])-down.position
                                fun update(position:Offset) {
                                    val at=position+grabbed
                                    val raw=geometry.source(PhotoPoint((at.x/size.width).coerceIn(0f,1f),(at.y/size.height).coerceIn(0f,1f)))
                                    val point=sampler.point(raw.x,raw.y)
                                    points=points.mapIndexed { i,value -> if(i==index)point else value }
                                }
                                var accepted=false
                                try {
                                    update(down.position)
                                    while(true) {
                                        val event=awaitPointerEvent()
                                        if(event.changes.any { it.id!=down.id && it.pressed })break
                                        val pointer=event.changes.firstOrNull { it.id==down.id } ?: break
                                        if(pointer.isConsumed)break
                                        update(pointer.position);pointer.consume()
                                        if(!pointer.pressed) { if(active) { change(points,previous);accepted=true };break }
                                    }
                                } finally { if(!accepted)points=previous;dragging=false }
                            }
                        }) {
                        preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                        if(preview==null)CircularProgressIndicator(Modifier.align(Alignment.Center))
                        Canvas(Modifier.fillMaxSize()) {
                            val display=points.map(::display).map { Offset(it.x*size.width,it.y*size.height) }
                            if(display.size>1) {
                                val path=Path().apply { moveTo(display[0].x,display[0].y);display.drop(1).forEach { lineTo(it.x,it.y) };if(display.size>=3)this.close() }
                                drawPath(path,Color(0xFF9DC5FF),style=Stroke(2.dp.toPx()))
                            }
                            display.forEachIndexed { index,point ->
                                drawCircle(Color.Black.copy(alpha=.65f),8.dp.toPx(),point)
                                drawCircle(if(index==selected)Color.White else Color(0xFF9DC5FF),5.dp.toPx(),point)
                            }
                        }
                    }
                }
                message?.let { Text(it) }
                Row(Modifier.fillMaxWidth().editorGlass(24).padding(8.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
                    Text("${points.size} / 128",modifier=Modifier.testTag("photo-polygon-count"))
                    PhotoMaskOverlayPicker(overlayMode,{overlayMode=it},overlayColor,{overlayColor=it},overlayOpacity,{overlayOpacity=it},showOverlayAlways,{showOverlayAlways=it},!dragging,"photo-polygon-view",source)
                    TextButton(onClick={change(points.filterIndexed { index,_ -> index!=selected });selected=-1},enabled=selected in points.indices && !dragging,modifier=Modifier.testTag("photo-polygon-delete")) { Text("頂点を削除") }
                    TextButton(onClick={change(emptyList());selected=-1},enabled=points.isNotEmpty() && !dragging,modifier=Modifier.testTag("photo-polygon-reset")) { Text("リセット") }
                }
            }
        }
    }
}


