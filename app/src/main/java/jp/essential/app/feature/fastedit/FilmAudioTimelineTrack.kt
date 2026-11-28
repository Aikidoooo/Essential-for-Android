package jp.essential.app.feature.fastedit

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

/** 音声の実波形・本体移動・使用範囲を、映像と同じ時間軸で編集する。 */
@Composable
internal fun FilmAudioTimelineTrack(track:FilmAudioTrack,index:Int,total:Long,half:Dp,width:Dp,scale:Float,
    enabled:Boolean,selected:Boolean,waveform:FloatArray?,waveformLoaded:Boolean,onSelect:()->Unit,onStart:()->Unit,
    onChange:(FilmAudioTrack)->Unit,onEnd:(Boolean)->Unit) {
    val currentTrack by rememberUpdatedState(track)
    val currentStart by rememberUpdatedState(onStart)
    val currentChange by rememberUpdatedState(onChange)
    val currentEnd by rememberUpdatedState(onEnd)
    val currentScale by rememberUpdatedState(scale)
    val currentTotal by rememberUpdatedState(total)
    val height by animateDpAsState(if(selected)40.dp else 25.dp,spring(dampingRatio=1f,stiffness=500f),label="音声の選択")
    val duration=((track.endMillis-track.startMillis)/track.speed.toDouble()).toLong().coerceAtLeast(1)
    val visible=minOf(duration,(total-track.offsetMillis).coerceAtLeast(0))
    val envelope=filmAudioEnvelope(track,total)
    if(visible<=0)return
    val trackWidth=width*(visible.toFloat()/total)
    Box(Modifier.fillMaxWidth().height(height).padding(vertical=1.dp)) {
        Box(Modifier.offset(x=half+width*(track.offsetMillis.toFloat()/total)).width(trackWidth).fillMaxHeight()
            .pointerInput(track.id,enabled) {
                var gesture:FilmAudioGesture?=null;var distance=0f
                if(enabled)detectDragGesturesAfterLongPress(onDragStart={
                    gesture=FilmAudioGesture(currentTrack,FilmAudioEdge.Move,currentScale,currentTotal);distance=0f;currentStart()
                },onDragEnd={if(gesture!=null)currentEnd(false);gesture=null},onDragCancel={if(gesture!=null)currentEnd(true);gesture=null}) { change,amount ->
                    change.consume();distance+=amount.x;gesture?.let { currentChange(it.value(distance)) }
                }
            }
            .clip(RoundedCornerShape(6.dp)).background(Color(0xFF137D47))
            .border(if(selected)2.dp else 1.dp,if(selected)Color.White else Color(0xFF22A060),RoundedCornerShape(6.dp))
            .semantics {
                contentDescription="音声 ${index+1}、${track.file.name}";this.selected=selected
                if(enabled)onClick("選択") { onSelect();true } else disabled()
            }
            .testTag("film-audio-track-$index")) {
            Box(Modifier.matchParentSize().clickable(enabled=enabled,onClick=onSelect).clearAndSetSemantics {})
            Canvas(Modifier.fillMaxSize().clipToBounds().testTag("film-audio-waveform-$index").semantics {
                stateDescription=if(waveform!=null)"波形を表示中" else if(waveformLoaded)"波形なし" else "波形を準備中"
            }) {
                val baseline=size.height*.72f
                drawLine(Color.White.copy(alpha=.35f),Offset(0f,baseline),Offset(size.width,baseline),1.dp.toPx())
                waveform?.takeIf { it.isNotEmpty() }?.let { peaks ->
                    val count=(size.width/3.dp.toPx()).roundToInt().coerceIn(1,1200)
                    for(column in 0 until count) {
                        val fraction=column.toFloat()/count
                        val source=track.startMillis+fraction*visible*track.speed
                        val peak=peaks[(source/track.file.durationMillis*peaks.size).toInt().coerceIn(peaks.indices)].coerceIn(0f,1f)
                        val time=(fraction*visible).toLong()
                        val amplitude=peak*(track.volume*track.automationGain(time)*envelope.gain(time)).coerceIn(0f,1f)*size.height*.22f
                        val x=fraction*size.width
                        drawLine(Color(0xFFB7F7D8),Offset(x,baseline-amplitude),Offset(x,baseline+amplitude),1.dp.toPx())
                    }
                }
                if(track.keyframes.isNotEmpty()) {
                    fun y(gain:Float)=size.height*(.9f-gain.coerceIn(0f,2f)*.3f)
                    val path=Path()
                    for(step in 0..80) {
                        val fraction=step/80f;val x=fraction*size.width
                        val level=y(track.automationGain((fraction*visible).toLong()))
                        if(step==0)path.moveTo(x,level) else path.lineTo(x,level)
                    }
                    drawPath(path,Color.White.copy(alpha=.8f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                    track.keyframes.forEach { point ->
                        val local=(point.timeMillis-track.startMillis)/track.speed.toDouble()
                        if(local>=0 && local<visible)drawCircle(Color.White,2.dp.toPx(),Offset((local/visible*size.width).toFloat(),y(point.gain)))
                    }
                }
            }
            Text(track.file.name,maxLines=1,fontSize=10.sp,modifier=Modifier.padding(horizontal=12.dp))
            if(selected)for(edge in listOf(FilmAudioEdge.Start,FilmAudioEdge.End)) {
                if(edge==FilmAudioEdge.End && visible<duration)continue
                Box(Modifier.align(if(edge==FilmAudioEdge.Start)Alignment.CenterStart else Alignment.CenterEnd)
                    .width(12.dp).fillMaxHeight().background(Color.White)
                    .testTag("film-audio-${if(edge==FilmAudioEdge.Start)"start" else "end"}-$index")
                    .semantics { contentDescription=if(edge==FilmAudioEdge.Start)"音声の開始位置" else "音声の終了位置" }
                    .pointerInput(track.id,edge,enabled) {
                        var gesture:FilmAudioGesture?=null;var distance=0f
                        if(enabled)detectHorizontalDragGestures(onDragStart={
                            gesture=FilmAudioGesture(currentTrack,edge,currentScale,currentTotal);distance=0f;currentStart()
                        },onDragEnd={if(gesture!=null)currentEnd(false);gesture=null},onDragCancel={if(gesture!=null)currentEnd(true);gesture=null}) { change,amount ->
                            change.consume();distance+=amount;gesture?.let { currentChange(it.value(distance)) }
                        }
                    },contentAlignment=Alignment.Center) {
                    Box(Modifier.width(2.dp).height(14.dp).background(Color(0xFF137D47)))
                }
            }
        }
    }
}

