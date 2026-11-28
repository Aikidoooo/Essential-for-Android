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
import kotlin.math.min

private data class MaskBrushTrace(val points:List<PhotoPoint>,val width:Float,val hide:Boolean,val opacity:Float,val revision:Int)

/** 筆跡は指へ直接追従させ、確定したマスクの合成だけをバックグラウンドで更新する。 */
@Composable
internal fun PhotoMaskBrushEditor(source:Bitmap,document:PhotoDocument,layer:PhotoLayer,subjectMask:Bitmap?,
    onCancel:()->Unit,onApply:(PhotoLayerMask)->Unit,selectionEditing:Boolean=false,previewMask:((PhotoLayerMask)->PhotoLayerMask)?=null,
    brushSelect:Boolean=false) {
    val context=LocalContext.current
    val engine=remember { PhotoEditEngine(context.applicationContext) }
    val initial = (if(selectionEditing)document.selectionMask else document.layerMasks[layer.key]) ?: PhotoLayerMask()
    var draft by remember(layer.key) { mutableStateOf(initial) }
    val undo=remember { mutableStateListOf<PhotoLayerMask>() };val redo=remember { mutableStateListOf<PhotoLayerMask>() }
    var size by remember { mutableFloatStateOf(.08f) }
    var opacity by remember { mutableFloatStateOf(1f) }
    var hardness by remember { mutableFloatStateOf(1f) }
    var hide by remember { mutableStateOf(!brushSelect) }
    var overlayMode by remember { mutableStateOf(PhotoMaskOverlayMode.EditedPhoto) }
    var overlayColor by remember { mutableIntStateOf(PhotoMaskOverlayColor.Red.color) }
    var overlayOpacity by remember { mutableFloatStateOf(.45f) }
    var showOverlayAlways by remember { mutableStateOf(true) }
    var revision by remember { mutableIntStateOf(0) }
    var rendering by remember { mutableStateOf(true) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val live=remember { mutableStateListOf<PhotoPoint>() }
    val pending=remember { mutableStateListOf<MaskBrushTrace>() }
    val aspect=source.width.toFloat()/source.height
    val geometry=remember(document,aspect,layer.key,selectionEditing) {
        PhotoDisplayGeometry(document,aspect,if(selectionEditing)PhotoPlane.Identity else document.parentPlane(layer.key,aspect))
    }
    val sampler=remember(draft.origin,draft.pose,draft.linked,layer) { PhotoMaskSampler(draft,aspect,layer.maskTransform(aspect)) }
    fun change(next:PhotoLayerMask) {
        if(next==draft)return
        undo.add(draft);if(undo.size>40)undo.removeAt(0)
        redo.clear();draft=next;revision++;message=null
    }
    fun anchorPoint(display:PhotoPoint):PhotoPoint {
        val point=geometry.source(display)
        return sampler.point(point.x,point.y)
    }
    fun widthForScreen(display:PhotoPoint,diameterPixels:Float,canvasWidth:Float,canvasHeight:Float):Float {
        val anchor=anchorPoint(display)
        val radius=diameterPixels*.5f
        if(radius<=0f)return .000001f
        fun shifted(dx:Float,dy:Float):PhotoPoint {
            val point=PhotoPoint(display.x+dx/canvasWidth,display.y+dy/canvasHeight)
            return anchorPoint(point)
        }
        val horizontal=shifted(radius,0f);val vertical=shifted(0f,radius)
        val hx=(horizontal.x-anchor.x)*source.width;val hy=(horizontal.y-anchor.y)*source.height
        val vx=(vertical.x-anchor.x)*source.width;val vy=(vertical.y-anchor.y)*source.height
        val horizontalScale=kotlin.math.hypot(hx,hy)/radius
        val verticalScale=kotlin.math.hypot(vx,vy)/radius
        val sourceDiameter=diameterPixels*kotlin.math.sqrt(horizontalScale*verticalScale)
        return (sourceDiameter/min(source.width,source.height)).coerceIn(.000001f,1000f)
    }
    fun stroke(points:List<PhotoPoint>,width:Float) {
        if(draft.brushes.size>=512) { message="ブラシは512本までです";return }
        val erase = if (brushSelect) hide xor draft.inverted xor draft.outputInverted else hide != draft.inverted
        val item=PhotoMaskBrushStroke(points,width,opacity,hardness,erase)
        change(draft.copy(brushes=draft.brushes+item))
        pending.add(MaskBrushTrace(points,width,hide,opacity,revision))
    }
    LaunchedEffect(draft,overlayMode,overlayColor,overlayOpacity,showOverlayAlways) {
        val current=revision
        rendering=true
        try {
            val value=previewMask?.invoke(draft) ?: draft
            val next=renderPhotoMaskEditorPreview(engine,source,document,layer,value,subjectMask,selectionEditing,photoMaskOverlayPreviewMode(overlayMode,showOverlayAlways),overlayColor,overlayOpacity)
            preview=next;rendering=false;pending.removeAll { it.revision<=current };message=null
        } catch(error:CancellationException) { throw error }
        catch(_:Exception) { message="マスクを表示できませんでした";rendering=false }
    }
    DisposableEffect(engine) { onDispose { engine.releaseLayerCache() } }
    DisposableEffect(preview) {
        val bitmap=preview
        onDispose { bitmap?.let { if(!it.isRecycled)it.recycle() } }
    }
    val crop=document.crop
    val originalAspect=(source.width*(crop.right-crop.left))/(source.height*(crop.bottom-crop.top))
    val displayAspect=if(document.rotation.mod(2)==0)originalAspect else 1f/originalAspect
    Dialog(onDismissRequest=onCancel,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        EditorSurface {
            Column(Modifier.fillMaxSize().background(EditorBackground).safeDrawingPadding().padding(12.dp).testTag("photo-mask-brush-editor")) {
                Row(Modifier.fillMaxWidth().editorGlass(24),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(onClick=onCancel,modifier=Modifier.testTag("photo-mask-brush-cancel")) { Text("キャンセル") }
                    FilmTool(FilmIcon.Undo,"元に戻す",undo.isNotEmpty(),false,modifier=Modifier.testTag("photo-mask-brush-undo")) {
                        redo.add(draft);draft=undo.removeAt(undo.lastIndex);revision++;pending.clear();live.clear()
                    }
                    FilmTool(FilmIcon.Redo,"やり直す",redo.isNotEmpty(),false,modifier=Modifier.testTag("photo-mask-brush-redo")) {
                        undo.add(draft);draft=redo.removeAt(redo.lastIndex);revision++;pending.clear();live.clear()
                    }
                    TextButton(onClick={onApply(draft)},enabled=!brushSelect || draft!=initial,
                        modifier=Modifier.testTag("photo-mask-brush-apply")) { Text("適用") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical=10.dp),contentAlignment=Alignment.Center) {
                    val width=minOf(maxWidth,maxHeight*displayAspect)
                    Box(Modifier.width(width).aspectRatio(displayAspect).clipToBounds().testTag("photo-mask-brush-canvas")
                        .semantics { contentDescription=if(brushSelect)"選択範囲を描く" else "マスクを描く";stateDescription=if(preview==null)"準備中" else if(rendering)"更新中" else "表示中" }
                        .pointerInput(layer.key,size,opacity,hardness,hide,preview!=null) {
                            if(preview==null)return@pointerInput
                            awaitEachGesture {
                                val down=awaitFirstDown();down.consume();live.clear()
                                fun add(offset:Offset) {
                                    val point=PhotoPoint((offset.x/this.size.width).coerceIn(0f,1f),(offset.y/this.size.height).coerceIn(0f,1f))
                                    val anchor=anchorPoint(point)
                                    if(live.lastOrNull()!=anchor) {
                                        if(live.size>=2048) { val retained=live.filterIndexed { index,_ -> index%2==0 };live.clear();live.addAll(retained) }
                                        live.add(anchor)
                                    }
                                }
                                add(down.position)
                                try {
                                    while(true) {
                                        val event=awaitPointerEvent()
                                        val pointer=event.changes.firstOrNull { it.id==down.id } ?: break
                                        // Composeのキャンセル通知は消費済みの離指として届くため、確定前に除外する。
                                        if(pointer.isConsumed)break
                                        add(pointer.position);pointer.consume()
                                        if(!pointer.pressed) {
                                            val points=live.toList()
                                            val display=PhotoPoint(down.position.x/this.size.width,down.position.y/this.size.height)
                                            val width=widthForScreen(display,size*min(this.size.width,this.size.height),this.size.width.toFloat(),this.size.height.toFloat())
                                            stroke(points,width);break
                                        }
                                    }
                                } finally { live.clear() }
                            }
                        }) {
                        Canvas(Modifier.fillMaxSize()) {
                            val tile=10.dp.toPx()
                            for(y in 0..(this.size.height/tile).toInt())for(x in 0..(this.size.width/tile).toInt())
                                drawRect(if((x+y)%2==0)Color(0xFF24262E) else Color(0xFF373943),Offset(x*tile,y*tile),androidx.compose.ui.geometry.Size(tile,tile))
                        }
                        preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                        if(preview==null)CircularProgressIndicator(Modifier.align(Alignment.Center))
                        Canvas(Modifier.fillMaxSize()) {
                            fun screen(point:PhotoPoint)=geometry.display(sampler.canvasPoint(point.x,point.y)).let { Offset(it.x*this@Canvas.size.width,it.y*this@Canvas.size.height) }
                            fun transformedWidth(points:List<PhotoPoint>,index:Int,width:Float):Float {
                                val anchor=points[index]
                                val horizontal=screen(PhotoPoint(anchor.x+1f/source.width,anchor.y))-screen(anchor)
                                val vertical=screen(PhotoPoint(anchor.x,anchor.y+1f/source.height))-screen(anchor)
                                val area=kotlin.math.abs(horizontal.x*vertical.y-horizontal.y*vertical.x)
                                return (width*min(source.width,source.height)*kotlin.math.sqrt(area)).coerceIn(.1f,this@Canvas.size.minDimension)
                            }
                            fun trace(points:List<PhotoPoint>,width:Float,hide:Boolean,opacity:Float) {
                                if(points.isEmpty())return
                                val color=(if(hide)Color(0xFFFF6A86) else Color(0xFF72E5A3)).copy(alpha=.25f+opacity*.4f)
                                if(points.size==1)drawCircle(color,transformedWidth(points,0,width)/2,screen(points[0]))
                                else for(index in 1 until points.size) {
                                    val start=screen(points[index-1]);val end=screen(points[index])
                                    val strokeWidth=(transformedWidth(points,index-1,width)+transformedWidth(points,index,width))*.5f
                                    drawLine(color,start,end,strokeWidth,cap=StrokeCap.Round)
                                }
                            }
                            pending.forEach { trace(it.points,it.width,it.hide,it.opacity) }
                            trace(live,size,hide,opacity)
                        }
                    }
                }
                message?.let { Text(it,modifier=Modifier.padding(8.dp)) }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                    if(brushSelect) {
                        FilterChip(selected=!hide,onClick={hide=false},label={Text("追加")},modifier=Modifier.testTag("photo-mask-brush-restore"))
                        FilterChip(selected=hide,onClick={hide=true},label={Text("除外")},modifier=Modifier.testTag("photo-mask-brush-hide"))
                    } else {
                        FilterChip(selected=hide,onClick={hide=true},label={Text("隠す")},modifier=Modifier.testTag("photo-mask-brush-hide"))
                        FilterChip(selected=!hide,onClick={hide=false},label={Text("戻す")},modifier=Modifier.testTag("photo-mask-brush-restore"))
                    }
                    PhotoMaskOverlayPicker(overlayMode,{overlayMode=it},overlayColor,{overlayColor=it},overlayOpacity,{overlayOpacity=it},showOverlayAlways,{showOverlayAlways=it},true,"photo-mask-brush-view",source)
                    TextButton(onClick={pending.clear();change(draft.copy(brushes=emptyList()))},enabled=draft.brushes.isNotEmpty(),modifier=Modifier.testTag("photo-mask-brush-reset")) { Text("リセット") }
                }
                Column(Modifier.fillMaxWidth().editorGlass(24).padding(horizontal=12.dp,vertical=4.dp)) {
                    PhotoAdjustmentControl("太さ","${(size*100).toInt()}%",size,.005f.. .25f,"photo-mask-brush-size") { size=it }
                    PhotoAdjustmentControl("不透明度","${(opacity*100).toInt()}%",opacity,0f..1f,"photo-mask-brush-opacity") { opacity=it }
                    PhotoAdjustmentControl("硬さ","${(hardness*100).toInt()}%",hardness,0f..1f,"photo-mask-brush-hardness") { hardness=it }
                }
            }
        }
    }
}



