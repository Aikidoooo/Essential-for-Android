package jp.essential.app.feature.fastedit

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** 素材に固定した点を編集し、適用までは親文書の履歴へ入れない。 */
@Composable
internal fun FilmAudioAutomationSheet(track:FilmAudioTrack,position:Long,onChange:(FilmAudioTrack)->Unit,onSeek:(Long)->Unit,onCancel:()->Unit,onApply:()->Unit) {
    val safeEnd = maxOf(track.startMillis + 1L, track.endMillis)
    var time by remember(track.id) { mutableLongStateOf((track.startMillis+(position-track.offsetMillis)*track.speed).toLong().coerceIn(track.startMillis,safeEnd-1)) }
    val current by rememberUpdatedState(track);val update by rememberUpdatedState(onChange)
    val seek by rememberUpdatedState(onSeek)
    fun seekTime(value:Long) { time=value;onSeek(track.offsetMillis+((value-track.startMillis)/track.speed).toLong().coerceIn(0,((safeEnd-track.startMillis)/track.speed).toLong())) }
    val point=track.keyframes.firstOrNull { it.timeMillis==time }
    val gain=filmAudioKeyframeGain(track.keyframes,time.toDouble())
    val outside=time<track.startMillis || time>=safeEnd
    fun formatted(value:Long):String {
        val local=((value-track.startMillis)/track.speed).toLong()
        return (if(local<0)"−" else "")+filmTime(abs(local))
    }
    EditorToolSheet(onDismissRequest=onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max=560.dp).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            EditorPanelTitle("音量キーフレーム")
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).testTag("film-audio-keyframe-controls"),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Canvas(Modifier.fillMaxWidth().height(150.dp).editorGlass(16).testTag("film-audio-keyframe-graph")
                    .semantics { contentDescription="音量カーブ";stateDescription="${track.keyframes.size}点" }
                    .pointerInput(track.id) {
                        awaitEachGesture {
                            val down=awaitFirstDown();down.consume()
                            val before=current;var working=before;val previousTime=time
                            val beforeSafeEnd = maxOf(before.startMillis + 1L, before.endMillis)
                            var moving:Long?=null;var completed=false
                            val margin=12.dp.toPx();val w=(size.width-2*margin).coerceAtLeast(1f);val h=(size.height-2*margin).coerceAtLeast(1f)
                            fun x(source:Long)=margin+(source-before.startMillis).toFloat()/(beforeSafeEnd-before.startMillis)*w
                            fun y(level:Float)=margin+(1-level/2)*h
                            val nearest=before.keyframes.filter { it.timeMillis in before.startMillis until beforeSafeEnd }.minByOrNull { (Offset(x(it.timeMillis),y(it.gain))-down.position).getDistance() }
                            if(nearest!=null && (Offset(x(nearest.timeMillis),y(nearest.gain))-down.position).getDistance()<=24.dp.toPx())moving=nearest.timeMillis
                            val grabbed=moving!=null
                            val grab=if(moving!=null && nearest!=null)down.position-Offset(x(nearest.timeMillis),y(nearest.gain)) else Offset.Zero
                            val anchor=moving ?: (before.startMillis+((down.position.x-margin)/w).coerceIn(0f,1f)*(beforeSafeEnd-before.startMillis).toDouble()).roundToLong().coerceIn(before.startMillis,beforeSafeEnd-1)
                            val lower=before.keyframes.lastOrNull { it.timeMillis<anchor }?.timeMillis?.plus(1) ?: before.startMillis
                            val upper=before.keyframes.firstOrNull { it.timeMillis>anchor }?.timeMillis?.minus(1) ?: (beforeSafeEnd-1)
                            fun drag(offset:Offset,initial:Boolean=false) {
                                val adjusted=offset-grab
                                val source=(before.startMillis+((adjusted.x-margin)/w).coerceIn(0f,1f)*(beforeSafeEnd-before.startMillis).toDouble()).roundToLong()
                                    .coerceIn(maxOf(before.startMillis,lower),minOf(beforeSafeEnd-1,upper))
                                if(moving==null && before.keyframes.size>=32 && before.keyframes.none { it.timeMillis==anchor })return
                                val level=((1-(adjusted.y-margin)/h)*2).coerceIn(0f,2f)
                                val active=working.keyframes.firstOrNull { it.timeMillis==(moving ?: anchor) }
                                val stationary=grabbed && (initial || offset==down.position)
                                val next=FilmAudioKeyframe(if(stationary)anchor else source,if(stationary)nearest!!.gain else level,active?.curve ?: FilmAudioCurve.Linear)
                                working=working.copy(keyframes=working.keyframes.filterNot { it.timeMillis==moving }).putKeyframe(next)
                                update(working)
                                moving=next.timeMillis;time=next.timeMillis
                                seek(working.offsetMillis+((time-working.startMillis)/working.speed).toLong().coerceAtLeast(0))
                            }
                            drag(down.position,true)
                            try {
                                while(true) {
                                    val pointer=awaitPointerEvent().changes.firstOrNull { it.id==down.id } ?: break
                                    if(pointer.isConsumed)break
                                    drag(pointer.position);pointer.consume()
                                    if(!pointer.pressed) { completed=true;break }
                                }
                            } finally { if(!completed) { update(before);time=previousTime;seek(before.offsetMillis+((time-before.startMillis)/before.speed).toLong().coerceAtLeast(0)) } }
                        }
                    }) {
                    val margin=12.dp.toPx();val w=size.width-2*margin;val h=size.height-2*margin
                    fun x(source:Long)=margin+(source-track.startMillis).toFloat()/(safeEnd-track.startMillis)*w
                    fun y(level:Float)=margin+(1-level/2)*h
                    for(level in listOf(0f,1f,2f))drawLine(Color.White.copy(alpha=.15f),Offset(margin,y(level)),Offset(margin+w,y(level)),1.dp.toPx())
                    val path=Path()
                    for(step in 0..120) {
                        val source=track.startMillis+(safeEnd-track.startMillis)*step/120.0
                        val point=Offset(margin+w*step/120,y(filmAudioKeyframeGain(track.keyframes,source)))
                        if(step==0)path.moveTo(point.x,point.y) else path.lineTo(point.x,point.y)
                    }
                    drawPath(path,Color(0xFF9EE7D7),style=Stroke(2.dp.toPx()))
                    track.keyframes.filter { it.timeMillis in track.startMillis until safeEnd }.forEach { key ->
                        drawCircle(if(key.timeMillis==time)Color.White else Color(0xFF9EE7D7),if(key.timeMillis==time)5.dp.toPx() else 3.dp.toPx(),Offset(x(key.timeMillis),y(key.gain)))
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Text(formatted(time)+if(outside)"・範囲外" else "")
                    TextButton(onClick={onChange(track.putKeyframe(FilmAudioKeyframe(time,gain,point?.curve ?: FilmAudioCurve.Linear)))},enabled=!outside && (track.keyframes.size<32 || point!=null),modifier=Modifier.testTag("film-audio-keyframe-add")) { Text("＋") }
                    TextButton(onClick={onChange(track.copy(keyframes=track.keyframes.filterNot { it.timeMillis==time }))},enabled=point!=null,modifier=Modifier.testTag("film-audio-keyframe-remove")) { Text("削除") }
                }
                Slider(time.coerceIn(track.startMillis,track.endMillis-1).toFloat(),{seekTime(it.toLong())},valueRange=track.startMillis.toFloat()..(track.endMillis-1).toFloat(),modifier=Modifier.testTag("film-audio-keyframe-time"))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    track.keyframes.forEach { key -> FilterChip(selected=time==key.timeMillis,onClick={seekTime(key.timeMillis)},label={Text(formatted(key.timeMillis))},modifier=Modifier.testTag("film-audio-keyframe-${key.timeMillis}")) }
                }
                PhotoAdjustmentControl("点の音量","${(gain*100).roundToInt()}%",gain,0f..2f,"film-audio-keyframe-gain") {
                    onChange(track.putKeyframe(FilmAudioKeyframe(time,it,point?.curve ?: FilmAudioCurve.Linear)))
                }
                FilmKeyframeCurveControls(point?.curve,"film-audio-keyframe-curve") { curve -> point?.let { onChange(track.putKeyframe(it.copy(curve=curve))) } }
            }
            EditorPanelActions(onCancel,onApply,"film-audio-keyframe-apply")
        }
    }
}
