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
import androidx.compose.ui.geometry.Rect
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

private data class PhotoCropFrameDraft(val region:PhotoRegion,val ratio:Float?=null)

/** 切り抜く前の画面で枠を直接編集し、親の向き・角度補正の下書きへ返す。 */
@Composable
internal fun PhotoCropFrameEditor(source:Bitmap,document:PhotoDocument,subjectMask:Bitmap?,onCancel:()->Unit,onApply:(PhotoRegion)->Unit) {
    val context=LocalContext.current
    val engine=remember { PhotoEditEngine(context.applicationContext) }
    val base=remember(document) { document.copy(crop=PhotoRegion(),straighten=0f) }
    val aspect=source.width.toFloat()/source.height
    val geometry=remember(base,aspect) { PhotoDisplayGeometry(base,aspect) }
    val displayAspect=if(document.rotation.mod(2)==0)aspect else 1/aspect
    var draft by remember { mutableStateOf(PhotoCropFrameDraft(document.crop)) }
    val undo=remember { mutableStateListOf<PhotoCropFrameDraft>() };val redo=remember { mutableStateListOf<PhotoCropFrameDraft>() }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    fun change(value:PhotoCropFrameDraft,previous:PhotoCropFrameDraft=draft) {
        if(value!=previous) { undo.add(previous);if(undo.size>40)undo.removeAt(0);redo.clear() }
        draft=value
    }
    fun close() { active=false;onCancel() }
    LaunchedEffect(base) {
        try { preview=engine.render(source,base,subjectMask) }
        catch(error:CancellationException) { throw error }
        catch(_:Exception) { message="写真を表示できませんでした" }
    }
    DisposableEffect(engine) { onDispose { engine.releaseLayerCache() } }
    Dialog(onDismissRequest=::close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        EditorSurface {
            Column(Modifier.fillMaxSize().background(EditorBackground).safeDrawingPadding().padding(12.dp).testTag("photo-crop-frame-editor")) {
                Row(Modifier.fillMaxWidth().editorGlass(24),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick=::close,modifier=Modifier.testTag("photo-crop-frame-cancel")) { Text("キャンセル") }
                    FilmTool(FilmIcon.Undo,"元に戻す",undo.isNotEmpty() && !dragging,false,modifier=Modifier.testTag("photo-crop-frame-undo")) { redo.add(draft);draft=undo.removeAt(undo.lastIndex) }
                    FilmTool(FilmIcon.Redo,"やり直す",redo.isNotEmpty() && !dragging,false,modifier=Modifier.testTag("photo-crop-frame-redo")) { undo.add(draft);draft=redo.removeAt(redo.lastIndex) }
                    TextButton(onClick={active=false;onApply(draft.region)},enabled=preview!=null && !dragging,modifier=Modifier.testTag("photo-crop-frame-apply")) { Text("適用") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(16.dp),contentAlignment=Alignment.Center) {
                    val width=minOf(maxWidth,maxHeight*displayAspect)
                    Box(Modifier.width(width).aspectRatio(displayAspect).clipToBounds().background(Color(0xFF24262E)).testTag("photo-crop-frame-canvas")
                        .semantics { contentDescription="切り抜き枠を編集";stateDescription=if(preview==null)"準備中" else "表示中" }
                        .pointerInput(preview!=null) {
                            if(preview==null)return@pointerInput
                            awaitEachGesture {
                                val down=awaitFirstDown();val previous=draft
                                fun screen(point:PhotoPoint)=geometry.display(point).let { Offset(it.x*size.width,it.y*size.height) }
                                fun anchor(point:Offset)=geometry.source(PhotoPoint(point.x/size.width,point.y/size.height))
                                val handles=photoMaskFrameHandles(previous.region)
                                val center=PhotoPoint((previous.region.left+previous.region.right)/2,(previous.region.top+previous.region.bottom)/2)
                                val nearest=handles.indices.minBy { (screen(handles[it])-down.position).getDistance() }
                                val distance=(screen(handles[nearest])-down.position).getDistance()
                                val handle=if(distance<=24.dp.toPx() && distance<(screen(center)-down.position).getDistance())nearest else -1
                                val at=anchor(down.position)
                                if(handle<0 && !(at.x in previous.region.left..previous.region.right && at.y in previous.region.top..previous.region.bottom))return@awaitEachGesture
                                down.consume();dragging=true;var accepted=false
                                try {
                                    while(true) {
                                        val event=awaitPointerEvent()
                                        if(event.changes.any { it.id!=down.id && it.pressed })break
                                        val pointer=event.changes.firstOrNull { it.id==down.id } ?: break
                                        if(pointer.isConsumed)break
                                        draft=previous.copy(region=dragPhotoCropFrame(previous.region,handle,at,anchor(pointer.position),aspect,document.rotation,previous.ratio))
                                        pointer.consume()
                                        if(!pointer.pressed) { if(active) { change(draft,previous);accepted=true };break }
                                    }
                                } finally { if(!accepted)draft=previous;dragging=false }
                            }
                        }) {
                        preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                        if(preview==null && message==null)CircularProgressIndicator(Modifier.align(Alignment.Center))
                        Canvas(Modifier.fillMaxSize()) {
                            fun screen(point:PhotoPoint)=geometry.display(point).let { Offset(it.x*size.width,it.y*size.height) }
                            val region=draft.region;val corners=photoMaskFrameHandles(region).take(4).map(::screen)
                            val frame=Path().apply { corners.forEachIndexed { index,point -> if(index==0)moveTo(point.x,point.y) else lineTo(point.x,point.y) };this.close() }
                            val shade=Path().apply { fillType=PathFillType.EvenOdd;addRect(Rect(Offset.Zero,size));addPath(frame) }
                            drawPath(shade,Color.Black.copy(alpha=.55f));drawPath(frame,Color.White,style=Stroke(2.dp.toPx()))
                            for(index in 1..2) {
                                val x=region.left+(region.right-region.left)*index/3;val y=region.top+(region.bottom-region.top)*index/3
                                drawLine(Color.White.copy(alpha=.6f),screen(PhotoPoint(x,region.top)),screen(PhotoPoint(x,region.bottom)),1.dp.toPx())
                                drawLine(Color.White.copy(alpha=.6f),screen(PhotoPoint(region.left,y)),screen(PhotoPoint(region.right,y)),1.dp.toPx())
                            }
                            photoMaskFrameHandles(region).map(::screen).forEach { point -> drawCircle(Color.Black.copy(alpha=.65f),7.dp.toPx(),point);drawCircle(Color.White,4.dp.toPx(),point) }
                        }
                    }
                }
                message?.let { Text(it) }
                Row(Modifier.fillMaxWidth().editorGlass(24).horizontalScroll(rememberScrollState()).padding(8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected=draft.ratio==null,onClick={change(draft.copy(ratio=null))},enabled=!dragging,label={Text("自由")},modifier=Modifier.testTag("photo-crop-frame-free"))
                    listOf("1:1" to 1f,"4:3" to 4f/3,"3:2" to 1.5f,"16:9" to 16f/9,"9:16" to 9f/16).forEach { (label,ratio) ->
                        FilterChip(selected=draft.ratio==ratio,onClick={change(PhotoCropFrameDraft(photoAspectCrop(draft.region,aspect,ratio,document.rotation),ratio))},enabled=!dragging,label={Text(label)},modifier=Modifier.testTag("photo-crop-frame-ratio-$label"))
                    }
                    TextButton(onClick={change(PhotoCropFrameDraft(PhotoRegion()))},enabled=!dragging,modifier=Modifier.testTag("photo-crop-frame-reset")) { Text("リセット") }
                }
            }
        }
    }
}
