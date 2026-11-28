package jp.essential.app.feature.fastedit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun FilmTitleSheet(titles:List<FilmTitle>,duration:Long,position:Long,onChange:(List<FilmTitle>)->Unit,onCancel:()->Unit,onApply:()->Unit,
    fonts:List<FilmFontEntry> = emptyList(),onImportFont:(String)->Unit = {},busy:Boolean=false,message:String?=null,
    initialSelectedId:String?=null) {
    var selectedId by remember(initialSelectedId) {
        mutableStateOf(initialSelectedId?.takeIf { id -> titles.any { it.id == id } } ?: titles.lastOrNull()?.id)
    }
    val selected=titles.firstOrNull { it.id==selectedId } ?: titles.lastOrNull()
    var colorHex by remember(selected?.id,selected?.color) { mutableStateOf(selected?.color?.let(::filmTitleColorHex).orEmpty()) }
    fun update(title:FilmTitle) { onChange(titles.map { if(it.id==title.id)title else it }) }
    EditorToolSheet(onDismissRequest=onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max=520.dp).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            EditorPanelTitle("テキスト")
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Button(onClick={
                    val start=position.coerceIn(0,(duration-100).coerceAtLeast(0))
                    val added=FilmTitle("",start,(start+3000).coerceAtMost(duration).coerceAtLeast(start+1))
                    onChange(titles+added);selectedId=added.id
                },enabled=titles.size<32,modifier=Modifier.fillMaxWidth().testTag("film-title-add")) { Text("テキストを追加") }
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    titles.forEachIndexed { index,title -> FilterChip(selected=title.id==selected?.id,onClick={selectedId=title.id},label={Text(title.text.ifBlank { "テキスト" },maxLines=1)},modifier=Modifier.testTag("film-title-$index")) }
                }
                selected?.let { title ->
                    OutlinedTextField(title.text,{update(title.copy(text=it.take(500)))},label={Text("テキスト")},modifier=Modifier.fillMaxWidth().testTag("film-title-text"))
                    Text("${filmTime(title.startMillis)} — ${filmTime(title.endMillis)}")
                    RangeSlider(title.startMillis.coerceAtMost(duration).toFloat()..title.endMillis.coerceAtMost(duration).toFloat(),{ range ->
                        if(range.endInclusive-range.start>=minOf(100L,duration))update(title.copy(startMillis=range.start.toLong(),endMillis=range.endInclusive.toLong()))
                    },valueRange=0f..duration.coerceAtLeast(1).toFloat(),modifier=Modifier.testTag("film-title-range"))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        listOf("sans-serif" to "標準","serif" to "セリフ","monospace" to "等幅").forEach { (font,label) ->
                            FilterChip(selected=title.font==font,onClick={update(title.copy(font=font))},label={Text(label)},modifier=Modifier.testTag("film-title-font-$font"))
                        }
                        fonts.forEach { entry ->
                            FilterChip(selected=title.font==entry.fontKey,onClick={update(title.copy(font=entry.fontKey))},
                                label={Text(entry.name,maxLines=1)},modifier=Modifier.testTag("film-title-font-${entry.id}"))
                        }
                        FilterChip(selected=title.bold,onClick={update(title.copy(bold=!title.bold))},label={Text("太字")},modifier=Modifier.testTag("film-title-bold"))
                        FilterChip(selected=title.background!=0,onClick={update(title.copy(background=if(title.background==0)0x99000000.toInt() else 0))},label={Text("背景")},modifier=Modifier.testTag("film-title-background"))
                    }
                    if(title.font.startsWith(FILM_CUSTOM_FONT_PREFIX) && fonts.none { it.fontKey==title.font }) {
                        Text("フォントが見つかりません",fontSize=11.sp,color=Color(0xFFFFB4A8))
                    }
                    TextButton(onClick={onImportFont(title.id)},enabled=!busy,modifier=Modifier.fillMaxWidth().testTag("film-title-import-font")) { Text("フォントを読み込む") }
                    message?.let { Text(it,fontSize=11.sp,color=Color(0xFFFFB4A8)) }
                    TextButton(onClick={onChange(titles.map { it.withAppearanceFrom(title) })},
                        modifier=Modifier.fillMaxWidth().testTag("film-title-apply-all")) { Text("すべてのテキストに適用") }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center) {
                        FilmTitleAlignment.entries.forEach { alignment ->
                            val label=when(alignment) { FilmTitleAlignment.Left -> "左";FilmTitleAlignment.Center -> "中央";FilmTitleAlignment.Right -> "右" }
                            FilterChip(selected=title.alignment==alignment,onClick={update(title.copy(alignment=alignment))},label={Text(label)},
                                modifier=Modifier.testTag("film-title-alignment-${alignment.name.lowercase()}"))
                        }
                    }
                    TextButton(onClick={
                        title.duplicateAfter(duration)?.let { duplicate ->
                            onChange(titles+duplicate)
                            selectedId=duplicate.id
                        }
                    },enabled=titles.size<32 && title.endMillis<duration,
                        modifier=Modifier.fillMaxWidth().testTag("film-title-duplicate")) { Text("複製") }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        listOf(-1,0xFF111111.toInt(),0xFFFFD76C.toInt(),0xFFFF6E82.toInt(),0xFF77BCFF.toInt()).forEach { color ->
                            Box(Modifier.size(30.dp).clip(CircleShape).background(Color(color)).border(if(title.color==color)3.dp else 1.dp,Color.White,CircleShape).clickable { update(title.copy(color=color)) }.semantics { contentDescription="文字色 ${color.toUInt().toString(16)}";this.selected=title.color==color })
                        }
                    }
                    OutlinedTextField(value=colorHex,onValueChange={value ->
                        if(value.length<=7) {
                            colorHex=value
                            parseFilmTitleHexColor(value)?.let { update(title.copy(color=it)) }
                        }
                    },label={Text("HEX")},singleLine=true,isError=parseFilmTitleHexColor(colorHex)==null,
                        supportingText=if(parseFilmTitleHexColor(colorHex)==null)({Text("6桁の16進数")}) else null,
                        modifier=Modifier.fillMaxWidth().testTag("film-title-custom-color"))
                    PhotoAdjustmentControl("大きさ","${(title.size*100).roundToInt()}",title.size,.02f.. .3f,"film-title-size") { update(title.copy(size=it)) }
                    PhotoAdjustmentControl("幅","${(title.textWidth*100).roundToInt()}%",title.textWidth,FILM_TITLE_TEXT_WIDTH_MINIMUM..1f,"film-title-text-width") { update(title.copy(textWidth=it)) }
                    PhotoAdjustmentControl("横位置","${(title.x*100).roundToInt()}",title.x,0f..1f,"film-title-x") { update(title.copy(x=it)) }
                    PhotoAdjustmentControl("縦位置","${(title.y*100).roundToInt()}",title.y,0f..1f,"film-title-y") { update(title.copy(y=it)) }
                    TextButton(onClick={onChange(titles.filterNot { it.id==title.id })}) { Text("削除") }
                }
            }
            EditorPanelActions(onCancel,onApply,"film-title-apply",enabled=titles.all { it.text.isNotBlank() } &&
                (selected==null || parseFilmTitleHexColor(colorHex)!=null),cancelTag="film-title-cancel")
        }
    }
}

@Composable
internal fun FilmVisualSheet(layers:List<FilmVisualLayer>,duration:Long,onChange:(List<FilmVisualLayer>)->Unit,onImport:()->Unit,onCancel:()->Unit,onApply:()->Unit,
    position:Long=0,onSeek:((Long)->Unit)?=null,onTransform:((FilmVisualLayer,Long)->Unit)?=null,
    cutoutProvider:(suspend (ReferencedFile)->ReferencedFile)?=null,
    frameRate:Int=30,
    videoCutoutProvider:(suspend (ReferencedFile,(Int,Int)->Unit)->ReferencedFile)?=null) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var cutting by remember { mutableStateOf(false) }
    var cutoutJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var cuttingProgress by remember { mutableStateOf<Pair<Int,Int>?>(null) }
    var cutoutError by remember { mutableStateOf<String?>(null) }
    var selectedId by remember { mutableStateOf(layers.lastOrNull()?.id) }
    val selected=layers.firstOrNull { it.id==selectedId } ?: layers.lastOrNull()
    fun update(layer:FilmVisualLayer) { onChange(layers.map { if(it.id==layer.id)layer else it }) }
    val latestLayers by rememberUpdatedState(layers)
    val latestOnChange by rememberUpdatedState(onChange)
    fun applyCutout(layer: FilmVisualLayer, cutout: ReferencedFile) {
        if (latestLayers.none { it.id == layer.id && it.file == layer.file }) return
        latestOnChange(latestLayers.map { current ->
            if (current.id != layer.id) current
            else if (layer.file.type == ReferencedMediaType.Image) current.copy(cutoutFile = cutout)
            else current.copy(videoCutoutFile = cutout)
        })
    }
    EditorToolSheet(onDismissRequest=onCancel) {
        Column(Modifier.fillMaxWidth().heightIn(max=520.dp).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            EditorPanelTitle("映像レイヤー")
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).testTag("film-visual-controls"),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Button(onClick=onImport,enabled=layers.size<8,modifier=Modifier.fillMaxWidth().testTag("film-visual-add")) { Text("動画・画像を追加") }
                layers.asReversed().forEach { layer -> Row(Modifier.fillMaxWidth()) {
                    FilterChip(selected=layer.id==selected?.id,onClick={selectedId=layer.id},label={Text(layer.file.name,maxLines=1)},modifier=Modifier.weight(1f))
                    TextButton(onClick={update(layer.copy(visible=!layer.visible))}) { Text(if(layer.visible)"非表示" else "表示") }
                } }
                selected?.let { layer ->
                    var time by remember(layer.id) { mutableLongStateOf((position-layer.offsetMillis).coerceIn(0,layer.durationMillis-1)) }
                    val cursor=time.coerceIn(0,layer.durationMillis-1)
                    val pose=layer.poseAt(time)
                    onTransform?.let { action -> TextButton(onClick={action(layer,time)},enabled=time<layer.durationMillis && layer.offsetMillis+time<duration,
                        modifier=Modifier.fillMaxWidth().testTag("film-visual-transform-open")) { Text("変形") } }
                    val index=layers.indexOf(layer)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        TextButton(onClick={onChange(layers.toMutableList().apply { removeAt(index);add(index+1,layer) })},enabled=index<layers.lastIndex) { Text("前面へ") }
                        TextButton(onClick={onChange(layers.toMutableList().apply { removeAt(index);add(index-1,layer) })},enabled=index>0) { Text("背面へ") }
                        TextButton(onClick={onChange(layers.filterNot { it.id==layer.id })}) { Text("削除") }
                    }
                    PhotoAdjustmentControl("開始",filmTime(layer.offsetMillis),layer.offsetMillis.coerceAtMost(duration).toFloat(),0f..duration.coerceAtLeast(1).toFloat(),"film-visual-offset") { update(layer.copy(offsetMillis=it.toLong())) }
                    if(layer.file.type==ReferencedMediaType.Image) {
                        PhotoAdjustmentControl("長さ",filmTime(layer.imageDurationMillis),layer.imageDurationMillis.coerceAtMost(duration).toFloat(),minOf(100f,duration.toFloat())..duration.coerceAtLeast(1).toFloat(),"film-visual-duration") { update(layer.copy(imageDurationMillis=it.toLong().coerceAtLeast(1))) }
                    } else {
                        Text("${filmTime((layer.settings.start*layer.file.durationMillis).toLong())} — ${filmTime((layer.settings.end*layer.file.durationMillis).toLong())}")
                        RangeSlider(layer.settings.start..layer.settings.end,{ if(it.endInclusive-it.start>=.01f)update(layer.copy(settings=layer.settings.copy(start=it.start,end=it.endInclusive))) },modifier=Modifier.testTag("film-visual-trim"))
                        PhotoAdjustmentControl("速度","${layer.settings.speed}×",layer.settings.speed,FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM,"film-visual-speed") { update(layer.copy(settings=layer.settings.copy(speed=it))) }
                        PhotoAdjustmentControl("音量","${(layer.settings.volume*100).roundToInt()}%",layer.settings.volume,0f..2f,"film-visual-volume") { update(layer.copy(settings=layer.settings.copy(volume=it))) }
                        FilmAudioEnhancementControls(layer.settings.audioEnhancement,"film-visual-audio-enhancement",
                            { value -> update(layer.copy(settings=layer.settings.copy(audioEnhancement=value))) })
                    }
                    val hasCutout=layer.cutoutFile!=null || layer.videoCutoutFile!=null
                    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled=!cutting,modifier=Modifier.testTag("film-visual-cutout"),onClick={
                            if(hasCutout) { cutoutError=null;cuttingProgress=null;update(layer.restoreFilmCutout()) }
                            else cutoutJob = scope.launch {
                                cutting=true;cuttingProgress=null;cutoutError=null
                                try {
                                    if(layer.file.type==ReferencedMediaType.Image) {
                                        val cutout=cutoutProvider?.invoke(layer.file) ?: createFilmCutout(context,layer.file)
                                        applyCutout(layer, cutout)
                                    } else {
                                        val maxFps=frameRate.coerceIn(1,30)
                                        val targetFps=layer.file.frameRate.takeIf { it>0f }?.roundToInt()?.coerceIn(1,maxFps) ?: maxFps
                                        val onProgress:(Int,Int)->Unit={ processed,total -> cuttingProgress=processed to total }
                                        val cutout=videoCutoutProvider?.invoke(layer.file,onProgress)
                                            ?: createFilmVideoCutoutReference(context,layer.file,targetFps,onProgress)
                                        applyCutout(layer, cutout)
                                    }
                                } catch(error:CancellationException) { throw error }
                                catch(_:Exception) { cutoutError="背景を除去できませんでした" }
                                finally { cutting=false;cuttingProgress=null }
                            }
                        }) { Text(if(!hasCutout)"背景を除去" else "背景を復元") }
                        if(cutting) {
                            CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
                            val label=cuttingProgress?.let { "被写体を認識しています (${it.first}/${it.second})" } ?: "被写体を認識しています"
                            Text(label, modifier = Modifier.weight(1f), fontSize=11.sp)
                            TextButton(onClick = { cutoutJob?.cancel() }, modifier = Modifier.testTag("film-visual-cutout-cancel")) {
                                Text("中止")
                            }
                        }
                    }
                    cutoutError?.let { Text(it,fontSize=11.sp,color=Color(0xFFFFB4A8)) }
                    PhotoAdjustmentControl("明るさ","${(layer.settings.brightness*100).roundToInt()}%",layer.settings.brightness,-.5f.. .5f,"film-visual-brightness") { update(layer.copy(settings=layer.settings.copy(brightness=it))) }
                    PhotoAdjustmentControl("コントラスト","${(layer.settings.contrast*100).roundToInt()}%",layer.settings.contrast,0f..2f,"film-visual-contrast") { update(layer.copy(settings=layer.settings.copy(contrast=it))) }
                    PhotoAdjustmentControl("シャドウ","${(layer.settings.shadows*100).roundToInt()}",layer.settings.shadows,-1f..1f,"film-visual-shadows") { update(layer.copy(settings=layer.settings.copy(shadows=it))) }
                    PhotoAdjustmentControl("中間調","${(layer.settings.midtones*100).roundToInt()}",layer.settings.midtones,-1f..1f,"film-visual-midtones") { update(layer.copy(settings=layer.settings.copy(midtones=it))) }
                    PhotoAdjustmentControl("ハイライト","${(layer.settings.highlights*100).roundToInt()}",layer.settings.highlights,-1f..1f,"film-visual-highlights") { update(layer.copy(settings=layer.settings.copy(highlights=it))) }
                    PhotoAdjustmentControl("彩度","${(layer.settings.saturation*100).roundToInt()}%",layer.settings.saturation,0f..2f,"film-visual-saturation") { update(layer.copy(settings=layer.settings.copy(saturation=it))) }
                    FilmFilterControls(layer.settings,"film-visual-filter") { update(layer.copy(settings=it)) }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        Text(filmTime(time)+if(time>=layer.durationMillis) "・範囲外" else "")
                        TextButton(onClick={update(layer.putKeyframe(cursor))},enabled=layer.keyframes.size<32 || layer.keyframes.any { it.time==cursor },modifier=Modifier.testTag("film-keyframe-add")) { Text("＋ キーフレーム") }
                        TextButton(onClick={update(layer.copy(keyframes=layer.keyframes.filterNot { it.time==time }))},enabled=layer.keyframes.any { it.time==time },modifier=Modifier.testTag("film-keyframe-remove")) { Text("削除") }
                    }
                    Slider(cursor.toFloat(),{time=it.toLong();onSeek?.invoke(layer.offsetMillis+time)},valueRange=0f..(layer.durationMillis-1).coerceAtLeast(1).toFloat(),modifier=Modifier.testTag("film-keyframe-time"))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        layer.keyframes.forEach { key -> FilterChip(selected=key.time==time,onClick={time=key.time;onSeek?.invoke(layer.offsetMillis+time.coerceAtMost(layer.durationMillis-1))},label={Text(filmTime(key.time))},modifier=Modifier.testTag("film-keyframe-${key.time}")) }
                    }
                    val selectedKey=layer.keyframes.firstOrNull { it.time==time }
                    FilmKeyframeCurveControls(selectedKey?.curve,"film-keyframe-curve",preview=true) { curve ->
                        update(layer.copy(keyframes=layer.keyframes.map { if(it.time==time)it.copy(curve=curve) else it }))
                    }
                    PhotoAdjustmentControl("不透明度","${(pose.opacity*100).roundToInt()}%",pose.opacity,0f..1f,"film-visual-opacity") { update(layer.withPose(time,pose.copy(opacity=it))) }
                    PhotoAdjustmentControl("横位置","${(pose.x*100).roundToInt()}",pose.x,0f..1f,"film-visual-x") { update(layer.withPose(time,pose.copy(x=it))) }
                    PhotoAdjustmentControl("縦位置","${(pose.y*100).roundToInt()}",pose.y,0f..1f,"film-visual-y") { update(layer.withPose(time,pose.copy(y=it))) }
                    PhotoAdjustmentControl("大きさ","${(pose.scale*100).roundToInt()}%",pose.scale,.1f..2f,"film-visual-scale") { update(layer.withPose(time,pose.copy(scale=it))) }
                    PhotoAdjustmentControl("回転","${pose.rotation.roundToInt()}°",pose.rotation,-360f..360f,"film-visual-rotation") { update(layer.withPose(time,pose.copy(rotation=it))) }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        FilmTool(FilmIcon.Rotate,"90°回転") { update(layer.copy(settings=layer.settings.copy(rotation=(layer.settings.rotation+1)%4))) }
                        FilmTool(FilmIcon.Mirror,"ミラー") { update(layer.copy(settings=layer.settings.copy(mirror=!layer.settings.mirror))) }
                    }
                }
            }
            EditorPanelActions(onCancel,onApply,"film-visual-apply")
        }
    }
}
