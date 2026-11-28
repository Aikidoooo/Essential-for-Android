package jp.essential.app.feature.fastedit

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** 字幕を同じ一覧と固定フッターで編集し、親の下書きへ返す。 */
@Composable
internal fun FilmCaptionSheet(track:FilmCaptions,duration:Long,position:Long,onChange:(FilmCaptions)->Unit,
    onImport:()->Unit,onExport:(FilmCaptions)->Unit,onSeek:(Long)->Unit,onCancel:()->Unit,onApply:()->Unit,
    busy:Boolean=false,message:String?=null,onGenerate:(()->Unit)?=null,onStopGeneration:(()->Unit)?=null,
    speechLanguage:FilmSpeechLanguage=FilmSpeechLanguage.Japanese,onSpeechLanguageChange:(FilmSpeechLanguage)->Unit={}) {
    var selectedId by remember { mutableStateOf(track.cues.firstOrNull { position>=it.startMillis && position<it.endMillis }?.id
        ?: track.cues.filter { it.startMillis>=position }.minByOrNull { it.startMillis }?.id ?: track.cues.lastOrNull()?.id) }
    val selected=track.cues.firstOrNull { it.id==selectedId } ?: track.cues.firstOrNull()
    var start by remember(selected?.id) { mutableStateOf(selected?.let { filmCaptionTime(it.startMillis) } ?: "") }
    var end by remember(selected?.id) { mutableStateOf(selected?.let { filmCaptionTime(it.endMillis) } ?: "") }
    LaunchedEffect(selected?.id, selected?.startMillis) {
        val target = selected?.startMillis
        if (target == null) start = ""
        else if (parseFilmCaptionTime(start) != target) start = filmCaptionTime(target)
    }
    LaunchedEffect(selected?.id, selected?.endMillis) {
        val target = selected?.endMillis
        if (target == null) end = ""
        else if (parseFilmCaptionTime(end) != target) end = filmCaptionTime(target)
    }
    val startTime=parseFilmCaptionTime(start);val endTime=parseFilmCaptionTime(end)
    val validTimes=selected==null || (startTime!=null && endTime!=null && endTime>startTime)
    val valid=validTimes && track.cues.all { it.text.isNotBlank() }
    fun update(cue:FilmCaption)=onChange(track.copy(cues=track.cues.map { if(it.id==cue.id)cue else it }))
    fun updateTimes(a:String,b:String) {
        start=a;end=b
        val from=parseFilmCaptionTime(a);val until=parseFilmCaptionTime(b)
        if(selected!=null && from!=null && until!=null && until>from)update(selected.copy(startMillis=from,endMillis=until))
    }
    EditorToolSheet(onDismissRequest=onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max=560.dp).padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            EditorPanelTitle("字幕")
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                TextButton(onClick=onImport,enabled=!busy,modifier=Modifier.testTag("film-caption-import")) { Text("SRTを開く") }
                TextButton(onClick={onExport(track)},enabled=!busy && valid && track.cues.isNotEmpty(),modifier=Modifier.testTag("film-caption-export")) { Text("SRTで保存") }
                TextButton(onClick={
                    val from=position.coerceIn(0,(duration-1).coerceAtLeast(0))
                    val cue=FilmCaption("",from,(from+2000).coerceAtMost(duration).coerceAtLeast(from+1))
                    onChange(track.copy(cues=track.cues+cue));selectedId=cue.id
                },enabled=!busy && validTimes && track.cues.size<1000,modifier=Modifier.testTag("film-caption-add")) { Text("追加") }
            }
            if (onStopGeneration != null) {
                TextButton(onClick=onStopGeneration,modifier=Modifier.testTag("film-caption-stop")) { Text("認識を中止") }
            } else onGenerate?.let { generate ->
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    FilmSpeechLanguage.entries.forEach { language ->
                        FilterChip(
                            selected = speechLanguage == language,
                            onClick = { onSpeechLanguageChange(language) },
                            enabled = !busy,
                            label = { Text(language.label) },
                            modifier = Modifier.testTag("film-caption-language-${language.code}"),
                        )
                    }
                }
                TextButton(onClick=generate,enabled=!busy && valid && track.cues.size<1000,
                    modifier=Modifier.testTag("film-caption-generate")) { Text("音声から字幕を作成") }
            }
            message?.let { Text(it,fontSize=12.sp,modifier=Modifier.testTag("film-caption-message")) }
            if(track.cues.isNotEmpty())LazyColumn(Modifier.fillMaxWidth().heightIn(max=132.dp).testTag("film-caption-list")) {
                items(track.cues.sortedBy { it.startMillis },key={it.id}) { cue ->
                    FilterChip(selected=cue.id==selected?.id,enabled=!busy && validTimes,onClick={selectedId=cue.id;onSeek(cue.startMillis)},
                        label={Column {
                            Text("${filmCaptionTime(cue.startMillis)} — ${filmCaptionTime(cue.endMillis)}",fontSize=10.sp)
                            Text(cue.text.ifBlank { "字幕" },maxLines=1)
                        }},modifier=Modifier.fillMaxWidth().animateItem(fadeInSpec=null,fadeOutSpec=null,
                            placementSpec=androidx.compose.animation.core.spring(dampingRatio=.9f,stiffness=500f)).testTag("film-caption-${cue.id}"))
                }
            }
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).testTag("film-caption-controls"),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                selected?.let { cue ->
                    OutlinedTextField(cue.text,{ value ->
                        val text=value.take(500).let { if(it.lastOrNull()?.isHighSurrogate()==true)it.dropLast(1) else it }
                        update(cue.copy(text=text))
                    },label={Text("字幕")},enabled=!busy,modifier=Modifier.fillMaxWidth().testTag("film-caption-text"))
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(start,{updateTimes(it,end)},label={Text("開始")},singleLine=true,isError=!validTimes,enabled=!busy,
                            modifier=Modifier.weight(1f).testTag("film-caption-start"))
                        OutlinedTextField(end,{updateTimes(start,it)},label={Text("終了")},singleLine=true,isError=!validTimes,enabled=!busy,
                            modifier=Modifier.weight(1f).testTag("film-caption-end"))
                    }
                    TextButton(onClick={onChange(track.copy(cues=track.cues.filterNot { it.id==cue.id }));selectedId=null},enabled=!busy,
                        modifier=Modifier.testTag("film-caption-delete")) { Text("削除") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected=track.enabled,onClick={onChange(track.copy(enabled=!track.enabled))},label={Text("表示")},modifier=Modifier.testTag("film-caption-enabled"))
                    FilterChip(selected=track.style.bold,onClick={onChange(track.copy(style=track.style.copy(bold=!track.style.bold)))},label={Text("太字")})
                    FilterChip(selected=track.style.background!=0,onClick={onChange(track.copy(style=track.style.copy(background=if(track.style.background==0)0x99000000.toInt() else 0)))},label={Text("背景")})
                    listOf("sans-serif" to "標準","serif" to "セリフ","monospace" to "等幅").forEach { (font,label) ->
                        FilterChip(selected=track.style.font==font,onClick={onChange(track.copy(style=track.style.copy(font=font)))},label={Text(label)})
                    }
                }
                PhotoAdjustmentControl("大きさ","${(track.style.size*100).roundToInt()}%",track.style.size,.02f.. .12f,"film-caption-size") { onChange(track.copy(style=track.style.copy(size=it))) }
                PhotoAdjustmentControl("縦位置","${(track.style.y*100).roundToInt()}%",track.style.y,0f..1f,"film-caption-y") { onChange(track.copy(style=track.style.copy(y=it))) }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    listOf(-1 to "白",0xFFFFD76C.toInt() to "黄",0xFF77BCFF.toInt() to "青").forEach { (color,label) ->
                        FilterChip(selected=track.style.color==color,onClick={onChange(track.copy(style=track.style.copy(color=color)))},label={Text(label)})
                    }
                }
            }
            EditorPanelActions(onCancel,onApply,"film-caption-apply",enabled=!busy && valid)
        }
    }
}
