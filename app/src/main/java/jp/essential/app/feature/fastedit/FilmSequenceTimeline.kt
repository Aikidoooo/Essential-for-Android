package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt
import android.net.Uri
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** プロジェクト全体の中央再生ヘッドと、選択素材の精密トリムを同じ時間軸に置く。 */
@Composable
internal fun FilmSequenceTimeline(project: FilmProject, position: Long, enabled: Boolean,
    onSelect: (String) -> Unit, onSeek: (Long) -> Unit,
    thumbnails: List<Bitmap> = emptyList(), waveform: FloatArray? = null, zoom: Float = 1f,
    onTrimStart: () -> Unit = {}, onTrimChange: (FastEditSettings) -> Unit = {}, onTrimEnd: () -> Unit = {},
    onReorderStart: () -> Unit = {}, onReorder: ((String,Int)->Unit)? = null,
    onAudioStart:()->Unit={},onAudioChange:((FilmAudioTrack)->Unit)?=null,onAudioEnd:(Boolean)->Unit={},onCaptions:((Long)->Unit)?=null,
    frameRate:Int=30,onVisualStart:()->Unit={},onVisualChange:((FilmVisualLayer)->Unit)?=null,onVisualEnd:(Boolean)->Unit={},
    clipAssets: Map<Uri, FilmTimelineAssets> = emptyMap(),
    onTextClick: ((String) -> Unit)? = null,
    onAddClick: (() -> Unit)? = null) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val currentProject by rememberUpdatedState(project)
    val currentSeek by rememberUpdatedState(onSeek)
    val currentTrimStart by rememberUpdatedState(onTrimStart)
    val currentTrimChange by rememberUpdatedState(onTrimChange)
    val currentTrimEnd by rememberUpdatedState(onTrimEnd)
    val currentReorder by rememberUpdatedState(onReorder)
    val currentReorderStart by rememberUpdatedState(onReorderStart)
    val currentVisualStart by rememberUpdatedState(onVisualStart)
    val currentVisualChange by rememberUpdatedState(onVisualChange)
    val currentVisualEnd by rememberUpdatedState(onVisualEnd)
    var drag by remember { mutableStateOf<FilmClipDrag?>(null) }
    var visualDrag by remember { mutableStateOf<FilmVisualDrag?>(null) }
    var selectedVisualId by remember { mutableStateOf<String?>(null) }
    var trimming by remember { mutableStateOf(false) }
    var audioEditing by remember { mutableStateOf(false) }
    var selectedAudioId by remember { mutableStateOf<String?>(null) }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val audioWaveforms=remember { mutableMapOf<Uri,Deferred<FloatArray?>>() }
    val audioUris=project.audio.map { it.file.uri }.toSet()
    LaunchedEffect(audioUris,project.audio.map { it.id }) {
        audioWaveforms.keys.toList().filter { it !in audioUris }.forEach { audioWaveforms.remove(it)?.cancel() }
        if(project.audio.none { it.id==selectedAudioId })selectedAudioId=null
    }
    val total = project.durationMillis.coerceAtLeast(1)
    BoxWithConstraints(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("film-sequence-timeline")) {
        val trackWidth = maxOf(maxWidth, (total / 1000f * 36f * zoom).coerceAtMost(16000f).dp)
        val pixelsPerMillis = with(density) { trackWidth.toPx() } / total
        val half = maxWidth / 2
        val viewportWidth = maxWidth
        val halfPixels = with(density) { half.toPx() }
        val currentScale by rememberUpdatedState(pixelsPerMillis)
        LaunchedEffect(scroll.value, scroll.isScrollInProgress) {
            if (scroll.isScrollInProgress && enabled && !trimming && drag==null && !audioEditing)
                currentSeek((scroll.value / currentScale).toLong().coerceIn(0, currentProject.durationMillis))
        }
        LaunchedEffect(position, pixelsPerMillis, trimming, drag!=null,audioEditing) {
            if (!scroll.isScrollInProgress && !trimming && drag==null && !audioEditing)
                scroll.scrollTo((position * pixelsPerMillis).roundToInt().coerceAtLeast(0))
        }
        val viewportPixels=with(density) { viewportWidth.toPx() }
        val edgePixels=with(density) { 40.dp.toPx() }
        val maxScrollSpeed=with(density) { 600.dp.toPx() }
        LaunchedEffect(drag!=null,visualDrag!=null,enabled) {
            if(!enabled) {
                drag=null
                if(visualDrag!=null) { visualDrag=null;currentVisualEnd(true) }
                return@LaunchedEffect
            }
            var previous=withFrameNanos { it }
            while(drag!=null || visualDrag!=null) {
                val now=withFrameNanos { it }
                val seconds=((now-previous)/1_000_000_000f).coerceAtMost(.05f);previous=now
                val pointer=drag?.pointerInViewport() ?: visualDrag?.pointerInViewport() ?: break
                val speed=when {
                    pointer<edgePixels -> -((edgePixels-pointer)/edgePixels).coerceIn(0f,1f)
                    pointer>viewportPixels-edgePixels -> ((pointer-viewportPixels+edgePixels)/edgePixels).coerceIn(0f,1f)
                    else -> 0f
                }
                if(speed!=0f)scroll.scrollBy(speed*maxScrollSpeed*seconds)
            }
        }
        val destination=drag?.destination(scroll.value)
        val previewOrder=remember(drag?.project,drag?.id,destination) {
            drag?.let { it.project.move(it.id,destination ?: 0) }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 128.dp, max = 248.dp)
                .background(Color.Black)
                .testTag("film-timeline"),
        ) {
            val endExtraWidth = if (onAddClick != null) 44.dp else 0.dp
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .horizontalScroll(scroll, enabled = enabled && !trimming && drag==null && visualDrag==null && !audioEditing).width(trackWidth + viewportWidth + endExtraWidth)) {
                val rulerPaint = remember(density) { Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.rgb(166, 174, 188)
                    textSize = with(density) { 10.sp.toPx() }
                    fontFeatureSettings = "tnum"
                } }
                Canvas(Modifier.fillMaxWidth().height(26.dp)) {
                    drawRect(Color.Black)
                    val step = maxOf(100L, (72.dp.toPx() / pixelsPerMillis / 100).toLong() * 100)
                    var time = 0L
                    while (time <= total) {
                        val x = halfPixels + time * pixelsPerMillis
                        drawContext.canvas.nativeCanvas.drawText(filmTime(time), x + 4.dp.toPx(), 15.dp.toPx(), rulerPaint)
                        drawLine(Color(0xFF4A5364), Offset(x, 18.dp.toPx()), Offset(x, 24.dp.toPx()), 1.2.dp.toPx())
                        val mid = time + step / 2
                        if (mid < total) {
                            val mx = halfPixels + mid * pixelsPerMillis
                            drawCircle(Color(0xFF4A5364), 1.2.dp.toPx(), Offset(mx, 21.dp.toPx()))
                        }
                        time += step
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(76.dp)) {
                    drag?.let { held -> previewOrder?.let { candidate ->
                        val moving=candidate.clips.first { it.id==held.id }
                        Box(Modifier.offset(x=half+trackWidth*(candidate.offsetOf(held.id).toFloat()/total))
                            .width(trackWidth*(moving.durationMillis.toFloat()/total)).fillMaxHeight().padding(1.dp)
                            .clip(RoundedCornerShape(5.dp)).background(Color.White.copy(alpha=.08f))
                            .border(1.dp,Color.White.copy(alpha=.7f),RoundedCornerShape(5.dp))
                            .testTag("film-clip-drop-slot"))
                    } }
                    project.clips.forEachIndexed { index, clip -> key(clip.id) {
                        val selected = clip.id == project.selectedId
                        val blankMainSlot=clip.replacementRemainder || clip.mainVisualLayerId!=null && !project.isMainTrackVisual(clip.mainVisualLayerId)
                        val left = half + trackWidth * (project.offsetOf(clip.id).toFloat() / total)
                        val width = trackWidth * (clip.durationMillis.toFloat() / total)
                        val held=drag?.id==clip.id
                        val basePixels=with(density) { left.toPx() }
                        val targetPixels=if(held)basePixels+(drag?.displacement(scroll.value) ?: 0f) else
                            halfPixels+(previewOrder ?: project).offsetOf(clip.id)*pixelsPerMillis
                        val animatedPixels by animateFloatAsState(targetPixels,if(held)snap() else spring(dampingRatio=.9f,stiffness=500f),label="クリップ移動")
                        Box(Modifier.offset(x = left).width(width).fillMaxHeight().padding(1.dp)
                            .zIndex(if(held)2f else 0f)
                            .pointerInput(clip.id,enabled,onReorder!=null) {
                                if(enabled && currentReorder!=null)detectDragGesturesAfterLongPress(
                                    onDragStart={ point ->
                                if(!trimming && visualDrag==null && currentProject.clips.size>1) {
                                            val original=currentProject
                                            drag=FilmClipDrag(original,clip.id,currentScale,scroll.value,
                                                halfPixels+original.offsetOf(clip.id)*currentScale+point.x-scroll.value)
                                            currentReorderStart()
                                        }
                                    },onDragEnd={
                                        val completed=drag;drag=null
                                        completed?.let { currentReorder?.invoke(it.id,it.destination(scroll.value)) }
                                    },onDragCancel={drag=null}) { change,amount ->
                                        if(drag?.id==clip.id) { change.consume();drag=drag?.let { it.copy(delta=it.delta+amount.x) } }
                                    }
                            }
                            .graphicsLayer {
                                translationX=(if(held)targetPixels else animatedPixels)-basePixels
                                scaleY=if(held)1.04f else 1f
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (blankMainSlot) Color(0xFF141821) else if (selected) Color(0xFF21324B) else Color(0xFF182231))
                            .clickable(enabled = enabled && !trimming && drag==null && visualDrag==null) { onSelect(clip.id) }
                            .semantics {
                                contentDescription = "クリップ ${index + 1}、${if(blankMainSlot)"空白" else if(clip.freeze!=null)"フリーズ" else clip.file.name}、${filmTime(clip.durationMillis)}"; this.selected = selected
                                if(enabled && onReorder!=null)customActions=buildList {
                                    if(index>0)add(CustomAccessibilityAction("前へ移動") { currentReorder?.invoke(clip.id,index-1);true })
                                    if(index<project.clips.lastIndex)add(CustomAccessibilityAction("後へ移動") { currentReorder?.invoke(clip.id,index+1);true })
                                }
                            }
                            .testTag("film-project-clip-$index")) {
                            val resolvedAssets = if (selected && thumbnails.isNotEmpty()) {
                                FilmTimelineAssets(thumbnails, waveform)
                            } else {
                                clipAssets[clip.file.uri] ?: FilmTimelineAssets(
                                    frames = if (clip.file.uri == project.selected.file.uri) thumbnails else emptyList(),
                                    waveform = if (clip.file.uri == project.selected.file.uri) waveform else null,
                                )
                            }
                            // 分割後や非選択のクリップも元映像フレームと波形を描画し、真っ黒な表示を防ぐ。
                            if (!blankMainSlot) FilmSequenceFrames(clip, resolvedAssets.frames, resolvedAssets.waveform)
                            if (!selected && !blankMainSlot) {
                                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)))
                            }
                            Row(
                                modifier = Modifier
                                    .padding(start = if (selected) 18.dp else 6.dp, top = 5.dp, end = 6.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Color(0xFF0A0D12).copy(alpha = 0.72f))
                                    .border(0.6.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(7.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = if (blankMainSlot) "空白" else if (clip.freeze != null) "フリーズ" else clip.file.name,
                                    maxLines = 1,
                                    fontSize = 10.sp,
                                    color = Color.White.copy(alpha = if (selected) 0.98f else 0.84f),
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (clip.settings.clipEffect != FilmClipEffect.None || clip.reverse || clip.settings.speed != 1f) {
                                    Box(
                                        Modifier
                                            .size(5.dp)
                                            .clip(androidx.compose.foundation.shape.CircleShape)
                                            .background(EditorAccent),
                                    )
                                }
                            }
                            Canvas(Modifier.fillMaxSize()) {
                                drawRoundRect(
                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.16f),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                                    style = Stroke(if (selected) 2.2.dp.toPx() else 0.9.dp.toPx()),
                                )
                            }
                        }
                    } }
                    // ハンドルはクリップ群の後に描き、重なり接続でも隣のクリップに覆われない。
                    val clip = project.selected
                    val start = half + trackWidth * (project.offsetOf(clip.id).toFloat() / total)
                    val width = trackWidth * (clip.durationMillis.toFloat() / total)
                    if(drag==null)for (leading in listOf(true, false)) {
                        val x = if (leading) start else start + width - 12.dp
                        Box(Modifier.offset(x = x).width(12.dp).fillMaxHeight()
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color.White)
                            .testTag(if (leading) "film-trim-start" else "film-trim-end")
                            .semantics { contentDescription = if (leading) "トリミング開始位置" else "トリミング終了位置" }
                            .pointerInput(clip.id, leading, enabled) {
                                var edge = 0f
                                var fractionPerPixel = 0f
                                if (enabled) detectHorizontalDragGestures(onDragStart = {
                                    val snapshot = currentProject.selected
                                    edge = if (leading) snapshot.settings.start else snapshot.settings.end
                                    // 操作開始時の縮尺を維持し、長さが変わっても指との対応を飛ばさない。
                                    fractionPerPixel = snapshot.settings.speed / (currentScale * snapshot.sourceDurationMillis.coerceAtLeast(1))
                                    trimming = true; currentTrimStart()
                                }, onDragEnd = { currentTrimEnd(); trimming = false },
                                    onDragCancel = { currentTrimEnd(); trimming = false }) { change, amount ->
                                    change.consume()
                                    val value = currentProject.selected.settings
                                    val minimum=filmMinimumFraction(currentProject.selected.sourceDurationMillis,value.speed,currentProject.exportSettings.frameRate)
                                        .coerceAtMost(value.end-value.start)
                                    edge = (edge + amount * fractionPerPixel).coerceIn(
                                        if (leading) 0f else value.start + minimum,
                                        if (leading) value.end - minimum else 1f)
                                    currentTrimChange(if (leading) value.copy(start = edge) else value.copy(end = edge))
                                }
                            }, contentAlignment = Alignment.Center) {
                            Box(Modifier.width(2.dp).height(20.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xFF0A0D12)))
                        }
                    }
                    if (drag == null && onAddClick != null) {
                        Box(
                            modifier = Modifier
                                .offset(x = half + trackWidth + 8.dp)
                                .align(Alignment.CenterStart)
                                .size(34.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(EditorAccent)
                                .clickable(enabled = enabled, onClick = onAddClick)
                                .semantics { contentDescription = "タイムライン末尾へクリップを追加" }
                                .testTag("film-timeline-inline-add"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("+", color = Color.White, fontSize = 20.sp)
                        }
                    }
                }
                project.visuals.filter { it.visible && !project.isMainTrackVisual(it.id) }.forEachIndexed { index, layer ->
                    val left=half+trackWidth*(layer.offsetMillis.toFloat()/total)
                    val visibleDuration=minOf(layer.durationMillis,(total-layer.offsetMillis).coerceAtLeast(0L))
                    val layerWidth=trackWidth*(visibleDuration.toFloat()/total)
                    val held=visualDrag?.layer?.id==layer.id
                    val selected=selectedVisualId==layer.id || held
                    val maxOffset=(total-layer.durationMillis).coerceAtLeast(0L)
                    Box(Modifier.offset(x=left).width(layerWidth.coerceAtLeast(24.dp)).height(34.dp).padding(vertical=2.dp)
                        .zIndex(if(held)2f else 0f)
                        .pointerInput(layer.id,enabled,onVisualChange!=null) {
                            if(enabled && currentVisualChange!=null)detectDragGesturesAfterLongPress(
                                onDragStart={ point ->
                                    if(!trimming && drag==null && !audioEditing) {
                                        val original=currentProject.visuals.firstOrNull { it.id==layer.id } ?: layer
                                        visualDrag=FilmVisualDrag(original,currentScale,currentProject.durationMillis,frameRate,scroll.value,
                                            halfPixels+original.offsetMillis*currentScale+point.x-scroll.value)
                                        selectedVisualId=layer.id
                                        currentVisualStart()
                                    }
                                },onDragEnd={
                                    val completed=visualDrag;visualDrag=null
                                    if(completed!=null)currentVisualEnd(false)
                                },onDragCancel={
                                    val cancelled=visualDrag;visualDrag=null
                                    if(cancelled!=null)currentVisualEnd(true)
                                }) { change,amount ->
                                val active=visualDrag?.takeIf { it.layer.id==layer.id } ?: return@detectDragGesturesAfterLongPress
                                change.consume()
                                val next=active.copy(delta=active.delta+amount.x)
                                visualDrag=next
                                currentVisualChange?.invoke(next.value(scroll.value))
                            }
                        }
                        .graphicsLayer { scaleY=if(held)1.06f else 1f }
                        .clip(RoundedCornerShape(5.dp)).background(Color(0xFF3655A1))
                        .border(if(selected)2.dp else 1.dp,if(selected)Color.White else Color(0xFF5279C4),RoundedCornerShape(5.dp))
                        .clickable(enabled=enabled && visualDrag==null) { selectedVisualId=layer.id }
                        .semantics(mergeDescendants=true) {
                            contentDescription="映像レイヤー ${index+1}、${layer.file.name}、${filmTime(layer.offsetMillis)}"
                            this.selected=selected
                            progressBarRangeInfo=ProgressBarRangeInfo(layer.offsetMillis.toFloat(),0f..maxOffset.toFloat().coerceAtLeast(1f))
                            if(enabled && currentVisualChange!=null)customActions=buildList {
                                add(CustomAccessibilityAction("1秒戻す") {
                                    val current=currentProject.visuals.firstOrNull { it.id==layer.id } ?: layer
                                    val step=(1000f/frameRate).roundToInt().coerceAtLeast(1)
                                    currentVisualChange?.invoke(current.copy(offsetMillis=(current.offsetMillis-1000L).coerceAtLeast(0L)/step*step))
                                    true
                                })
                                add(CustomAccessibilityAction("1秒進める") {
                                    val current=currentProject.visuals.firstOrNull { it.id==layer.id } ?: layer
                                    val step=(1000f/frameRate).roundToInt().coerceAtLeast(1)
                                    currentVisualChange?.invoke(current.copy(offsetMillis=((current.offsetMillis+1000L).coerceAtMost(maxOffset)/step*step)))
                                    true
                                })
                            }
                        }
                        .testTag("film-visual-track-$index")) {
                        Text(layer.file.name,maxLines=1,fontSize=10.sp,modifier=Modifier.padding(horizontal=10.dp,vertical=2.dp))
                    }
                }
                project.titles.forEachIndexed { index, title ->
                    FilmSequenceBar(
                        half,
                        trackWidth,
                        total,
                        title.startMillis,
                        title.endMillis - title.startMillis,
                        title.text.ifBlank { "テキスト ${index + 1}" },
                        Color(0xFF6B21A8),
                        "テキスト ${index + 1}、${title.text}",
                        onClick = if (enabled && onTextClick != null) ({ onTextClick(title.id) }) else null,
                    )
                }
                if(project.captions.cues.isNotEmpty())FilmCaptionTimeline(project.captions,total,position,half,trackWidth,enabled,onCaptions)
                project.audio.forEachIndexed { index, track -> key(track.id) {
                    if(onAudioChange==null) FilmSequenceBar(half, trackWidth, total, track.offsetMillis, ((track.endMillis-track.startMillis)/track.speed.toDouble()).toLong(),track.file.name,
                        Color(0xFF246D64),"音声 ${index+1}、${track.file.name}")
                    else {
                        val peaks by produceState<Pair<FloatArray?,Boolean>>(null to false,track.file.uri) {
                            value=audioWaveforms.getOrPut(track.file.uri) { scope.async { FilmTimelineMedia.waveform(context,track.file) } }.await() to true
                        }
                        FilmAudioTimelineTrack(track,index,total,half,trackWidth,pixelsPerMillis,enabled && !trimming && drag==null,
                            selectedAudioId==track.id,peaks.first,peaks.second,{if(!audioEditing)selectedAudioId=track.id},
                            {audioEditing=true;selectedAudioId=track.id;onAudioStart()},onAudioChange,
                            {cancelled -> onAudioEnd(cancelled);audioEditing=false})
                    }
                } }
                Spacer(Modifier.height(10.dp))
            }
            Canvas(Modifier.matchParentSize().testTag("film-project-seek").semantics {
                contentDescription = "プロジェクトの再生位置"
                progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), 0f..total.toFloat())
                if (enabled) setProgress { value ->
                    if (value.isFinite()) { currentSeek(value.toLong().coerceIn(0, currentProject.durationMillis)); true } else false
                } else disabled()
            }) {
                val headX = size.width / 2
                val lineTop = 22.dp.toPx()
                // Premiere の参照画面に沿い、純白の垂直ラインでルーラー下から全トラックを貫く。
                drawLine(Color.Black.copy(alpha = 0.72f), Offset(headX, lineTop), Offset(headX, size.height), 3.6.dp.toPx())
                drawLine(Color.White, Offset(headX, lineTop), Offset(headX, size.height), 1.8.dp.toPx())
            }
        }
    }
}

@Composable
private fun FilmSequenceBar(half: Dp, width: Dp, total: Long, offset: Long, duration: Long,
    text: String, color: Color, description: String, onClick: (() -> Unit)? = null) {
    val start = offset.coerceIn(0, total)
    val length = duration.coerceAtLeast(0).coerceAtMost(total - start)
    if (length > 0) Box(Modifier.fillMaxWidth().height(26.dp).padding(vertical = 2.dp)) {
        Box(Modifier.offset(x = half + width * (start.toFloat() / total)).width(width * (length.toFloat() / total))
            .fillMaxHeight()
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.85f))
            .border(0.8.dp, Color.White.copy(alpha = if (onClick != null) 0.42f else 0.22f), RoundedCornerShape(8.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics { contentDescription = description },
            contentAlignment = Alignment.CenterStart) {
            Text(text, maxLines = 1, fontSize = 10.sp, color = Color.White, modifier = Modifier.padding(horizontal = 8.dp))
        }
    }
}

/** 使用範囲に対応する実フレームと波形を、速度に応じた幅の中へ描く。 */
@Composable
private fun FilmSequenceFrames(clip: FilmClip, thumbnails: List<Bitmap>, waveform: FloatArray?) {
    val settings=clip.settings
    val images = remember(thumbnails) { thumbnails.map { it.asImageBitmap() } }
    Canvas(Modifier.fillMaxSize().testTag("film-sequence-frames").semantics {
        stateDescription = if (images.isEmpty()) "フレームを準備中" else "フレームを表示中"
    }) {
        val range = (settings.end - settings.start).coerceAtLeast(.000001f)
        val imageHeight = (size.height - 22.dp.toPx()).coerceAtLeast(1f)
        if (images.isNotEmpty()) {
            val tileWidth = imageHeight * images.first().width / images.first().height
            val count = kotlin.math.ceil(size.width / tileWidth).toInt()
            for (index in 0 until count) {
                val left = index * tileWidth
                val source = settings.start + ((left + tileWidth / 2) / size.width).coerceIn(0f, 1f) * range
                val bitmap = images[(source * images.size).toInt().coerceIn(images.indices)]
                drawImage(bitmap, dstOffset = IntOffset(left.roundToInt(), 0),
                    dstSize = IntSize(tileWidth.roundToInt().coerceAtLeast(1), imageHeight.roundToInt()))
            }
        }
        val baseline = size.height - 11.dp.toPx()
        drawLine(Color(0xFF63C5EF), Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
        waveform?.let { peaks ->
            if (peaks.isNotEmpty()) for (x in 0 until size.width.roundToInt() step 3) {
                val source = settings.start + x / size.width * range
                val value = peaks[(source * (peaks.size - 1)).roundToInt().coerceIn(peaks.indices)]
                val time=source*clip.file.durationMillis.toDouble()
                val gain=filmAudioKeyframeGain(clip.audioKeyframes,time)*(clip.fades.audio?.gain(time) ?: 1f)
                val height = value * (settings.volume*gain).coerceIn(0f,1f) * 9.dp.toPx()
                drawLine(Color(0xFF8BDCFF), Offset(x.toFloat(), baseline - height), Offset(x.toFloat(), baseline + height), 1.dp.toPx())
            }
        }
    }
}
