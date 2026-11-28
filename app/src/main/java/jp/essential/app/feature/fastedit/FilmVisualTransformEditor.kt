package jp.essential.app.feature.fastedit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlin.math.*

/** 既存の動画プレビューを再利用し、変形だけを局所履歴の下書きとして扱う。 */
@Composable
internal fun FilmVisualTransformEditor(base:ReferencedFile,settings:FastEditSettings,sourcePosition:Long,project:FilmProject,layer:FilmVisualLayer,time:Long,
    position:Long,freezeCache:FilmFreezePreviewCache?,onCancel:()->Unit,onApply:(FilmVisualLayer)->Unit) {
    var draft by remember(layer.id,time) { mutableStateOf(layer) }
    var baseline by remember { mutableStateOf<FilmVisualLayer?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    val undo=remember { mutableStateListOf<FilmVisualLayer>() };val redo=remember { mutableStateListOf<FilmVisualLayer>() }
    val emptyAssets=remember { FilmTimelineAssets() }
    val dimensions = rememberFilmSourceDimensions(project.clips.first().file)
    val aspect = project.canvasGeometry(sourceDimensions = dimensions).aspect
    val renderFile = layer.renderFile
    val (sourceWidth, sourceHeight) = rememberFilmSourceDimensions(renderFile)
    val sourceAspect = if (sourceWidth > 0 && sourceHeight > 0) sourceWidth.toFloat() / sourceHeight else 16f / 9f
    val turned = layer.settings.rotation.mod(2) != 0
    val crop = if (renderFile.type == ReferencedMediaType.Video) layer.settings.manualCrop else FilmManualCrop()
    val (left, top, right, bottom) = remember(crop, turned, sourceWidth, sourceHeight) {
        if (turned) crop.previewEdges(sourceHeight, sourceWidth) else crop.previewEdges(sourceWidth, sourceHeight)
    }
    val layerAspect = (if (turned) 1f / sourceAspect else sourceAspect) * (right - left) / (bottom - top)
    val boundary=filmTransitionFrame(project,position)
    val incoming=boundary?.incoming==project.clips.indexOf(project.selected)
    val alpha=boundary?.baseAlpha(incoming) ?: 1f
    val (shift, shiftY)=boundary?.let { filmTransitionShift(it.type,incoming,it.progress) } ?: (0f to 0f)
    fun close() { active=false;onCancel() }
    Dialog(onDismissRequest=::close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        Box(Modifier.fillMaxSize().testTag("film-visual-transform-editor").semantics { contentDescription="映像レイヤーの変形";stateDescription="${draft.keyframes.size}キーフレーム" }) {
            FilmEditWorkspace(base,settings.copy(volume=0f),false,null,{},::close,{},{},{},projectControls={ _,_,_ -> },
                requestedPosition=sourcePosition,canvasAspect=aspect,previewAlpha=alpha,previewShift=shift,previewShiftY=shiftY,previewAudioWeight=0f,timelineAssets=emptyAssets,
                videoSourceFade=project.selected.fades.video,baseFadeGain=project.selected.freeze?.gain ?: 1f,
                previewOverlay={ modifier ->
                    Box(modifier) {
                        FilmOverlayPreview(project.copy(visuals=project.visuals.map { if(it.id==draft.id)draft else it }),position,false,Modifier.fillMaxSize(),freezeCache)
                        FilmVisualTransformGizmo(draft.poseAt(time),aspect,layerAspect,layer.mainTrackContent,
                            onStart={baseline=draft;dragging=true},onChange={ if(active)draft=draft.withPose(time,it) },
                            onEnd={cancelled ->
                                if(active)baseline?.let { previous ->
                                    if(cancelled)draft=previous else if(draft!=previous) { undo.add(previous);if(undo.size>40)undo.removeAt(0);redo.clear() }
                                }
                                baseline=null;dragging=false
                            })
                    }
                },canvasEditing=true,canvasHeader={
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(Modifier.fillMaxWidth().editorGlass(24),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                            TextButton(onClick=::close,modifier=Modifier.testTag("film-transform-cancel")) { Text("キャンセル") }
                            FilmTool(FilmIcon.Undo,"元に戻す",undo.isNotEmpty() && !dragging,false,modifier=Modifier.testTag("film-transform-undo")) { redo.add(draft);draft=undo.removeAt(undo.lastIndex) }
                            FilmTool(FilmIcon.Redo,"やり直す",redo.isNotEmpty() && !dragging,false,modifier=Modifier.testTag("film-transform-redo")) { undo.add(draft);draft=redo.removeAt(redo.lastIndex) }
                            TextButton(onClick={active=false;onApply(draft)},enabled=!dragging,modifier=Modifier.testTag("film-transform-apply")) { Text("適用") }
                        }
                        Text(filmTime(time),fontSize=12.sp,modifier=Modifier.align(Alignment.CenterHorizontally).padding(top=6.dp))
                    }
                })
        }
    }
}

@Composable
private fun FilmVisualTransformGizmo(pose:FilmVisualPose,aspect:Float,layerAspect:Float,expandedBounds:Boolean,onStart:()->Unit,onChange:(FilmVisualPose)->Unit,onEnd:(Boolean)->Unit) {
    val currentPose by rememberUpdatedState(pose)
    val start by rememberUpdatedState(onStart);val change by rememberUpdatedState(onChange);val end by rememberUpdatedState(onEnd)
    Canvas(Modifier.fillMaxSize().testTag("film-transform-canvas")
        .semantics { contentDescription="映像レイヤーを変形";stateDescription="${pose.x},${pose.y},${pose.scale},${pose.rotation}" }
        .pointerInput(aspect,layerAspect) {
            awaitEachGesture {
                val down=awaitFirstDown();var live=currentPose;val initial=live
                fun normalized(offset:Offset)=PhotoPoint(offset.x/size.width,offset.y/size.height)
                fun screen(point:PhotoPoint)=Offset(point.x*size.width,point.y*size.height)
                val corners=filmVisualCorners(live,aspect,layerAspect)
                val nearest=corners.indices.minBy { (screen(corners[it])-down.position).getDistance() }
                val distance=(screen(corners[nearest])-down.position).getDistance()
                var corner=if(distance<=24.dp.toPx() && distance<(screen(PhotoPoint(live.x,live.y))-down.position).getDistance())nearest else -1
                val origin=normalized(down.position)
                if(corner<0 && photoPolygonDistance(corners,origin.x,origin.y,aspect)<0)return@awaitEachGesture
                down.consume();start()
                var accepted=false;var previousIds=setOf(down.id)
                try {
                    while(true) {
                        val event=awaitPointerEvent()
                        if(event.changes.any { it.isConsumed })break
                        val pressed=event.changes.filter { it.pressed }
                        if(pressed.isEmpty()) { accepted=true;break }
                        val ids=pressed.map { it.id }.toSet()
                        if(ids!=previousIds) { previousIds=ids;corner=-1;event.changes.forEach { it.consume() };continue }
                        if(pressed.size>=2) {
                            corner=-1
                            val first=pressed[0];val second=pressed[1]
                            val old=(first.previousPosition+second.previousPosition)/2f;val now=(first.position+second.position)/2f
                            val oldVector=second.previousPosition-first.previousPosition;val vector=second.position-first.position
                            if(oldVector.getDistance()>1f && vector.getDistance()>1f) {
                                var angle=Math.toDegrees((atan2(vector.y.toDouble(),vector.x.toDouble())-atan2(oldVector.y.toDouble(),oldVector.x.toDouble()))).toFloat()
                                if(angle>180)angle-=360;if(angle< -180)angle+=360
                                live=transformFilmVisual(live,normalized(old),normalized(now),vector.getDistance()/oldVector.getDistance(),angle,aspect,expandedBounds)
                            }
                        } else {
                            val pointer=pressed[0]
                            live=if(corner>=0) {
                                val target=PhotoPoint(corners[corner].x+(pointer.position.x-down.position.x)/size.width,corners[corner].y+(pointer.position.y-down.position.y)/size.height)
                                filmVisualCornerPose(initial,corners[(corner+2)%4],corners[corner],target,aspect,expandedBounds)
                            } else transformFilmVisual(live,normalized(pointer.previousPosition),normalized(pointer.position),1f,0f,aspect,expandedBounds)
                        }
                        change(live);event.changes.forEach { it.consume() }
                    }
                } finally { end(!accepted) }
            }
        }) {
        val corners=filmVisualCorners(pose,aspect,layerAspect).map { Offset(it.x*size.width,it.y*size.height) }
        val path=Path().apply { corners.forEachIndexed { index,point -> if(index==0)moveTo(point.x,point.y) else lineTo(point.x,point.y) };close() }
        drawPath(path,Color(0xFF9DC5FF),style=Stroke(2.dp.toPx()))
        corners.forEach { drawCircle(Color.Black.copy(alpha=.65f),7.dp.toPx(),it);drawCircle(Color.White,4.dp.toPx(),it) }
        val center=Offset(pose.x*size.width,pose.y*size.height);val radius=5.dp.toPx()
        drawLine(Color.White,center-Offset(radius,0f),center+Offset(radius,0f),2.dp.toPx());drawLine(Color.White,center-Offset(0f,radius),center+Offset(0f,radius),2.dp.toPx())
    }
}
