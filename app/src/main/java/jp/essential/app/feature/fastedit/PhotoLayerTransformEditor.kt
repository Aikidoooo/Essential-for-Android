package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

/** 選択枠は遅延なく指へ追従し、既存の合成・マスク処理は別スレッドで更新する。 */
@Composable
internal fun PhotoLayerTransformEditor(source:Bitmap,document:PhotoDocument,layer:PhotoImageLayer,subjectMask:Bitmap?,onCancel:()->Unit,onApply:(PhotoImageLayer)->Unit) {
    val aspect=if(layer.file.widthPixels>0 && layer.file.heightPixels>0)layer.file.widthPixels.toFloat()/layer.file.heightPixels else 1f
    PhotoLayerTransformEditorCore(source,document,"image:${layer.id}",layer.transformPose(),aspect,layer.file,subjectMask,.05f..2f,1f,
        { document.updateLayer(PhotoLayer.Image(layer.withTransform(it))) },onCancel,{onApply(layer.withTransform(it))})
}

@Composable
internal fun PhotoTextTransformEditor(source:Bitmap,document:PhotoDocument,layer:PhotoText,subjectMask:Bitmap?,onCancel:()->Unit,onApply:(PhotoText)->Unit) {
    val geometry=remember(layer) { PhotoTextGeometry(layer) }
    val aspect=source.width.toFloat()/source.height
    val initial=geometry.pose(layer,aspect)
    val range=(minOf(layer.size,.001f)*geometry.widthUnits)..geometry.widthUnits
    PhotoLayerTransformEditorCore(source,document,"text:${layer.id}",initial,geometry.aspect,null,subjectMask,range,1f/geometry.widthUnits,
        { document.updateLayer(PhotoLayer.Text(geometry.withPose(layer,it,aspect))) },onCancel,{onApply(geometry.withPose(layer,it,aspect))})
}

@Composable
internal fun PhotoStrokeTransformEditor(source:Bitmap,document:PhotoDocument,layer:PhotoStroke,subjectMask:Bitmap?,onCancel:()->Unit,onApply:(PhotoStroke)->Unit) {
    val geometry=remember(layer,source.width,source.height) { PhotoStrokeGeometry(layer,source.width.toFloat()/source.height) }
    val initial=geometry.initial
    PhotoLayerTransformEditorCore(source,document,"stroke:${layer.id}",initial,geometry.aspect,null,subjectMask,
        minOf(.005f,initial.scale)..maxOf(4f,initial.scale),1f/initial.scale,
        { document.updateLayer(PhotoLayer.Stroke(geometry.withPose(it))) },onCancel,{onApply(geometry.withPose(it))})
}

/** 子の内容範囲を初期枠に使い、グループの全階層を共通直接変形へ接続する。 */
@Composable
internal fun PhotoGroupTransformEditor(source:Bitmap,document:PhotoDocument,layer:PhotoLayerGroup,subjectMask:Bitmap?,
	    onCancel:()->Unit,onApply:(PhotoGroupTransform?)->Unit) {
    val aspect=source.width.toFloat()/source.height
    val key="group:${layer.id}"
    val bounds=remember(document,key,aspect,layer.transform) { layer.transform?.bounds ?: PhotoGroupGeometry.bounds(document,key,aspect) }
    val initial=remember(layer,bounds) { (layer.transform ?: PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(0f,0f,1f,0f)).initial(bounds)).pose }
    val width=(bounds.right-bounds.left).coerceAtLeast(.00001f)
    val height=(bounds.bottom-bounds.top).coerceAtLeast(.00001f)
    val minimumScale=(initial.scale*.01f).coerceAtLeast(1e-8f).coerceAtMost(initial.scale)
    val maximumScale=maxOf(initial.scale*8f,initial.scale+.1f).coerceAtMost(1_000_000f).coerceAtLeast(initial.scale)
    val scaleRange=minimumScale..maximumScale
    PhotoLayerTransformEditorCore(source,document,key,initial,width/height,null,subjectMask,scaleRange,1f/initial.scale,
        { pose -> document.withGroupTransform(key,PhotoGroupTransform(bounds,pose),aspect) },onCancel,
        { pose -> onApply(if(layer.transform==null && pose==initial) null else PhotoGroupTransform(bounds,pose)) })
}

@Composable
private fun PhotoLayerTransformEditorCore(source:Bitmap,document:PhotoDocument,layerId:String,initialPose:PhotoLayerPose,initialAspect:Float,
    geometryFile:jp.essential.app.feature.files.ReferencedFile?,subjectMask:Bitmap?,scaleRange:ClosedFloatingPointRange<Float>,sizeMultiplier:Float,
    renderDocument:(PhotoLayerPose)->PhotoDocument,onCancel:()->Unit,onApply:(PhotoLayerPose)->Unit) {
    val context=LocalContext.current
    val engine=remember { PhotoEditEngine(context.applicationContext) }
    var pose by remember(layerId) { mutableStateOf(initialPose) }
    val undo=remember { mutableStateListOf<PhotoLayerPose>() };val redo=remember { mutableStateListOf<PhotoLayerPose>() }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var renderedPose by remember { mutableStateOf<PhotoLayerPose?>(null) }
    var touching by remember { mutableStateOf(false) }
    var transformMode by remember(layerId) { mutableStateOf(PhotoTransformMode.ScaleRotate) }
    var message by remember { mutableStateOf<String?>(null) }
    val aspect=source.width.toFloat()/source.height
    val geometry=remember(document,aspect) { PhotoDisplayGeometry(document,aspect,document.parentPlane(layerId,aspect)) }
    val cropAspect=aspect*(document.crop.right-document.crop.left)/(document.crop.bottom-document.crop.top)
    val displayAspect=if(document.rotation.mod(2)==0)cropAspect else 1f/cropAspect
    var layerAspect by remember(layerId) { mutableFloatStateOf(initialAspect) }
    var layerGeometryReady by remember(geometryFile) { mutableStateOf(geometryFile==null) }
    LaunchedEffect(geometryFile) {
        if(geometryFile==null)return@LaunchedEffect
        try { val bitmap=engine.load(geometryFile);layerAspect=bitmap.width.toFloat()/bitmap.height;bitmap.recycle();layerGeometryReady=true }
        catch(error:CancellationException) { throw error }
        catch(_:Exception) { message="画像を読み込めませんでした" }
    }
    LaunchedEffect(pose) {
        val requested=pose
        try {
            val next=engine.render(source,renderDocument(requested),subjectMask)
            preview=next;renderedPose=requested;message=null
        } catch(error:CancellationException) { throw error }
        catch(_:Exception) { message="変形を表示できませんでした" }
    }
    DisposableEffect(engine) { onDispose { engine.releaseLayerCache() } }
    fun record(previous:PhotoLayerPose) {
        if(previous==pose)return
        undo.add(previous);if(undo.size>40)undo.removeAt(0);redo.clear()
    }
    // ダイアログ内の再利用スコープへ確定値を渡し、読み込み後の操作可否を同じ再構成で更新する。
    val modeEnabled=!touching && preview!=null && layerGeometryReady
    val applyEnabled=layerGeometryReady && renderedPose==pose && !touching && message==null
    val selectedMode=transformMode
    Dialog(onDismissRequest=onCancel,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        val view=LocalView.current
        DisposableEffect(view) {
            val window=(view.parent as? DialogWindowProvider)?.window
            val controller=window?.let { WindowCompat.getInsetsController(it,view) }
            val status=controller?.isAppearanceLightStatusBars
            val navigation=controller?.isAppearanceLightNavigationBars
            controller?.isAppearanceLightStatusBars=false
            controller?.isAppearanceLightNavigationBars=false
            onDispose {
                if(status!=null)controller?.isAppearanceLightStatusBars=status
                if(navigation!=null)controller?.isAppearanceLightNavigationBars=navigation
            }
        }
        EditorSurface {
            Column(Modifier.fillMaxSize().background(EditorBackground).safeDrawingPadding().padding(12.dp).testTag("photo-transform-editor")) {
                Row(Modifier.fillMaxWidth().editorGlass(24),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick=onCancel,modifier=Modifier.testTag("photo-transform-cancel")) { Text("キャンセル") }
                    FilmTool(FilmIcon.Undo,"元に戻す",undo.isNotEmpty() && !touching,false,modifier=Modifier.testTag("photo-transform-undo")) { redo.add(pose);pose=undo.removeAt(undo.lastIndex) }
                    FilmTool(FilmIcon.Redo,"やり直す",redo.isNotEmpty() && !touching,false,modifier=Modifier.testTag("photo-transform-redo")) { undo.add(pose);pose=redo.removeAt(redo.lastIndex) }
                    TextButton(onClick={onApply(pose)},enabled=applyEnabled,modifier=Modifier.testTag("photo-transform-apply")) { Text("適用") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical=12.dp),contentAlignment=Alignment.Center) {
                    val width=minOf(maxWidth,maxHeight*displayAspect)
                    Box(Modifier.width(width).aspectRatio(displayAspect).clipToBounds().testTag("photo-transform-canvas")
                        .semantics { contentDescription=if(transformMode==PhotoTransformMode.ScaleRotate)"レイヤーを移動・拡大・回転" else "レイヤーの四隅を変形";stateDescription=if(preview==null || !layerGeometryReady)"準備中" else if(renderedPose!=pose)"更新中" else "表示中" }
                        .pointerInput(layerId,preview!=null,transformMode,layerGeometryReady) {
                            if(preview==null || !layerGeometryReady)return@pointerInput
                            awaitEachGesture {
                                val down=awaitFirstDown();down.consume()
                                val previousPose=pose;var completed=false;touching=true
                                fun point(offset:Offset)=geometry.source(PhotoPoint(offset.x/size.width,offset.y/size.height))
                                val startCorners=pose.corners(aspect,layerAspect)
                                val hitRadius=24.dp.toPx()
                                val handle=startCorners.indices.filter { index ->
                                    val display=geometry.display(startCorners[index])
                                    display.x in 0f..1f && display.y in 0f..1f && (Offset(display.x*size.width,display.y*size.height)-down.position).getDistance()<=hitRadius
                                }.minByOrNull { index ->
                                    val display=geometry.display(startCorners[index]);(Offset(display.x*size.width,display.y*size.height)-down.position).getDistance()
                                }
                                var cornerMode=handle!=null
                                var warpAxis:PhotoWarpAxis?=null
                                val startPoint=point(down.position)
                                try {
                                    while(true) {
                                        val event=awaitPointerEvent()
                                        if(event.changes.any { it.isConsumed })break
                                        if(event.changes.none { it.pressed }) { completed=true;event.changes.forEach { it.consume() };break }
                                        if(event.changes.count { it.pressed }>1)cornerMode=false
                                        val previous=event.calculateCentroid(useCurrent=false)
                                        val current=event.calculateCentroid(useCurrent=true)
                                        if(cornerMode && handle!=null) {
                                            val pointer=event.changes.firstOrNull { it.id==down.id }
                                            if(pointer!=null && pointer.pressed) {
                                                val position=point(pointer.position);val corner=startCorners[handle]
                                                val target=PhotoPoint(corner.x+position.x-startPoint.x,corner.y+position.y-startPoint.y)
                                                pose=if(transformMode==PhotoTransformMode.ScaleRotate)photoCornerPose(previousPose,startCorners[(handle+2)%4],corner,target,aspect,scaleRange)
                                                else {
                                                    if(warpAxis==null && (pointer.position-down.position).getDistance()>.1.dp.toPx())
                                                        warpAxis=photoWarpDragAxis(previousPose,corner,target,aspect,layerAspect)
                                                    photoWarpCornerPose(previousPose,handle,target,aspect,layerAspect,transformMode,warpAxis)
                                                }
                                            }
                                        } else if(previous!=Offset.Unspecified && current!=Offset.Unspecified) {
                                            val pointers=event.changes.filter { it.pressed && it.previousPressed }
                                            if(pointers.isNotEmpty())pose=transformPhotoLayerPointers(pose,pointers.map { point(it.previousPosition) },pointers.map { point(it.position) },aspect,scaleRange)
                                        }
                                        event.changes.forEach { it.consume() }
                                    }
                                } finally {
                                    if(completed)record(previousPose) else pose=previousPose
                                    touching=false
                                }
                            }
                        }) {
                        Canvas(Modifier.fillMaxSize()) {
                            val tile=12.dp.toPx()
                            for(y in 0..(size.height/tile).toInt())for(x in 0..(size.width/tile).toInt())
                                drawRect(if((x+y)%2==0)Color(0xFF24262E) else Color(0xFF373943),Offset(x*tile,y*tile),androidx.compose.ui.geometry.Size(tile,tile))
                        }
                        preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                        Canvas(Modifier.fillMaxSize()) {
                            val corners=pose.corners(aspect,layerAspect).map { geometry.display(it) }.map { Offset(it.x*size.width,it.y*size.height) }
                            val path=Path().apply { moveTo(corners[0].x,corners[0].y);corners.drop(1).forEach { lineTo(it.x,it.y) };close() }
                            drawPath(path,Color.White,style=Stroke(1.5.dp.toPx()))
                            corners.forEach { drawCircle(Color(0xFF9DC5FF),5.dp.toPx(),it);drawCircle(Color.White,5.dp.toPx(),it,style=Stroke(1.dp.toPx())) }
                        }
                        if(preview==null)CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                }
                message?.let { Text(it,Modifier.padding(8.dp)) }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).editorGlass(24).padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    PhotoTransformMode.entries.forEach { mode ->
                        val interaction=remember(mode) { MutableInteractionSource() }
                        FilterChip(selected=selectedMode==mode,onClick={transformMode=mode},enabled=modeEnabled,
                            interactionSource=interaction,modifier=Modifier.testTag("photo-transform-mode-${mode.name}").semantics { stateDescription=if(touching)"操作中" else if(preview==null || !layerGeometryReady)"準備中" else "選択可能" }.editorPressMotion(interaction,modeEnabled,label="変形モードの押下"),
                            label={Text(when(mode) { PhotoTransformMode.ScaleRotate->"倍率と回転";PhotoTransformMode.Distort->"歪み";PhotoTransformMode.Perspective->"遠近";PhotoTransformMode.Skew->"傾斜" })})
                    }
                }
                Row(Modifier.fillMaxWidth().editorGlass(24).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("${(pose.scale*sizeMultiplier*100).roundToInt()}%")
                    Text("${pose.rotation.roundToInt()}°")
                    TextButton(onClick={ val previous=pose;pose=initialPose;record(previous) },enabled=!touching && pose!=initialPose,modifier=Modifier.testTag("photo-transform-reset")) { Text("リセット") }
                }
            }
        }
    }
}
