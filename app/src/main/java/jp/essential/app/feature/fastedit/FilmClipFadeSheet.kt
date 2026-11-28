package jp.essential.app.feature.fastedit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.math.roundToLong

/** 音量と映像の素材時計を共有し、適用までは親の履歴へ入れない。 */
@Composable
internal fun FilmClipFadeSheet(value:FilmClipFades,start:Long,end:Long,speed:Float,position:Long,onChange:(FilmClipFades)->Unit,onSeek:(Long)->Unit,onCancel:()->Unit,onApply:()->Unit,audioOnly:Boolean=false) {
    var time by remember { mutableLongStateOf(position.coerceIn(start,end-1)) }
    EditorToolSheet(onDismissRequest=onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max=620.dp).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            EditorPanelTitle(if(audioOnly)"素材フェード" else "フェード")
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.fillMaxWidth().height(100.dp).editorGlass(16).testTag("film-clip-fade-graph")) {
                    fun plot(fade:FilmSourceFade?,color:Color) {
                        val path=Path()
                        for(index in 0..100) {
                            val gain=fade?.gain(start+(end-start)*index/100.0) ?: 1f
                            val x=size.width*index/100;val y=size.height*(1-gain)*.8f+size.height*.1f
                            if(index==0)path.moveTo(x,y) else path.lineTo(x,y)
                        }
                        drawPath(path,color,style=Stroke(2.dp.toPx()))
                    }
                    if(!audioOnly)plot(value.video,Color.White)
                    plot(value.audio,Color(0xFF8BDCFF))
                    val x=size.width*(time-start)/(end-start).toFloat()
                    drawLine(Color(0xFF9EE7D7),Offset(x,0f),Offset(x,size.height),1.dp.toPx())
                }
                Slider(time.toFloat(),{time=it.toLong();onSeek(time)},valueRange=start.toFloat()..(end-1).toFloat(),modifier=Modifier.testTag("film-clip-fade-time"))
                if(!audioOnly)FilterChip(selected=value.linked,onClick={onChange(if(value.linked)value.copy(linked=false) else FilmClipFades(value.video,value.video,true))},label={Text("音声と連動")},modifier=Modifier.testTag("film-clip-fade-linked"))
                FilmSourceFadeControls(if(audioOnly)"音声" else "映像",if(audioOnly)value.audio else value.video,start,end,speed,"film-clip-fade-video") { fade ->
                    onChange(if(value.linked || audioOnly)FilmClipFades(fade,fade,true) else value.copy(video=fade))
                }
                if(!value.linked && !audioOnly)FilmSourceFadeControls("音声",value.audio,start,end,speed,"film-clip-fade-audio") { onChange(value.copy(audio=it)) }
                TextButton(onClick={onChange(FilmClipFades())},modifier=Modifier.testTag("film-clip-fade-reset")) { Text("リセット") }
            }
            EditorPanelActions(onCancel,onApply,"film-clip-fade-apply")
        }
    }
}

@Composable
private fun FilmSourceFadeControls(title:String,value:FilmSourceFade?,start:Long,end:Long,speed:Float,prefix:String,onChange:(FilmSourceFade)->Unit) {
    val fade=value ?: FilmSourceFade(start,end)
    val incoming=fade.incoming/speed;val outgoing=fade.outgoing/speed
    val maximum=maxOf((end-start)/speed,incoming,outgoing,1f)
    Text(title)
    PhotoAdjustmentControl("イン",filmTime(incoming.toLong()),incoming,0f..maximum,"$prefix-in") { onChange(FilmSourceFade(start,end,(it*speed).roundToLong(),fade.outgoing)) }
    PhotoAdjustmentControl("アウト",filmTime(outgoing.toLong()),outgoing,0f..maximum,"$prefix-out") { onChange(FilmSourceFade(start,end,fade.incoming,(it*speed).roundToLong())) }
    if(fade.startMillis!=start || fade.endMillis!=end)TextButton(onClick={onChange(fade.copy(startMillis=start,endMillis=end))},modifier=Modifier.testTag("$prefix-align")) { Text("現在の範囲") }
}
