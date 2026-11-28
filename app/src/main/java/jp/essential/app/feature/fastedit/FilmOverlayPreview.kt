package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.media.MediaPlayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import jp.essential.app.feature.files.ReferencedMediaType
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal data class FilmTransitionFrame(val outgoing:Int,val incoming:Int,val progress:Float,val type:FilmTransition)
internal fun filmTransitionFrame(project:FilmProject,position:Long):FilmTransitionFrame? {
    for(index in 0 until project.clips.lastIndex) {
        val overlap=project.overlapAfter(index);if(overlap==0L)continue
        val start=project.offsetOf(project.clips[index+1].id)
        if(position>=start && position<start+overlap)return FilmTransitionFrame(index,index+1,(position-start).toFloat()/overlap,project.clips[index].transition)
    }
    return null
}

/** 選択区間に入った時点で次の一面だけを準備し、進行度0・無音で待つ。 */
internal fun filmPreviewTransitionFrame(project:FilmProject,position:Long):FilmTransitionFrame? {
    filmTransitionFrame(project,position)?.let { return it }
    val index=project.clips.indexOf(project.selected)
    if(index !in 0 until project.clips.lastIndex)return null
    val start=project.offsetOf(project.clips[index+1].id)
    // Surfaceの実測準備時間は一定でないため、固定の直前時間まで準備を遅らせない。
    return if(position in project.offsetOf(project.selected.id) until start)
        FilmTransitionFrame(index,index+1,0f,project.clips[index].transition) else null
}
internal fun FilmTransitionFrame.weight(incoming:Boolean):Float = when(type) {
    FilmTransition.FadeBlack -> if(incoming)(progress*2f-1f).coerceAtLeast(0f) else (1f-progress*2f).coerceAtLeast(0f)
    else -> if(incoming)progress else 1f-progress
}
internal fun FilmTransitionFrame.audioWeight(incoming:Boolean):Float = if(incoming)progress else 1f-progress
/** 基底を透明にするのは暗転だけ。ディゾルブは上層の重ね合わせで重み付けする。 */
internal fun FilmTransitionFrame.baseAlpha(incoming:Boolean):Float = if(type==FilmTransition.FadeBlack)weight(incoming) else 1f

/** 表示時刻を素材の使用範囲へ戻す。逆再生では窓の末尾から先頭へ戻る。 */
internal fun filmPreviewSourceMillis(settings:FastEditSettings,duration:Long,offset:Long,position:Long,reverse:Boolean=false):Long {
    val start=(settings.start*duration).toLong();val end=(settings.end*duration).toLong()
    val elapsed=(position-offset).coerceAtLeast(0)*settings.speed.toDouble()
    return (if(reverse) end-elapsed.toLong() else start+elapsed.toLong()).coerceIn(start,end)
}

/** プロジェクト座標で接続相手・映像レイヤー・文字を重ね、編集画面と時刻を共有する。 */
@Composable
internal fun FilmOverlayPreview(project:FilmProject,position:Long,playing:Boolean,modifier:Modifier,freezeCache:FilmFreezePreviewCache?=null) {
    val transition=filmPreviewTransitionFrame(project,position)
    val fontResolver=rememberFilmFontResolver()
    val painter=remember(fontResolver) { FilmTitlePainter(fontResolver) }
    val captionPainter=remember { FilmCaptionPainter() }
    Box(modifier.clipToBounds().testTag("film-overlay-preview")) {
        var boundaryFlashWhite = 0f
        var boundaryLightLeak = 0f
        transition?.let { frame ->
            val selectedIncoming=project.selected.id==project.clips[frame.incoming].id
            val otherIndex=if(selectedIncoming)frame.outgoing else frame.incoming
            val clip=project.clips[otherIndex]
            val otherIncoming=!selectedIncoming
            val offset=project.offsetOf(clip.id)
            val preparing=position<offset
            val overlayTransform = if (preparing) {
                FilmTransitionTransform(alpha = 0f)
            } else when (frame.type) {
                FilmTransition.Dissolve, FilmTransition.FadeBlack ->
                    filmTransitionTransform(frame.type, otherIncoming, frame.progress).copy(alpha = frame.weight(otherIncoming))
                FilmTransition.SlideLeft, FilmTransition.SlideRight, FilmTransition.SlideUp, FilmTransition.SlideDown -> {
                    val (sx, sy) = filmTransitionShift(frame.type, otherIncoming, frame.progress)
                    FilmTransitionTransform(shiftX = sx, shiftY = sy, alpha = 1f)
                }
                // 領域分割トランジションは incoming 基準のジオメトリを共有し、outgoing 上層時は invertCutout で補集合を抜く。
                FilmTransition.WipeLeft, FilmTransition.WipeRight, FilmTransition.WipeUp, FilmTransition.WipeDown,
                FilmTransition.ZoomIn, FilmTransition.ZoomOut,
                FilmTransition.Spin, FilmTransition.ClockWipe, FilmTransition.Blinds, FilmTransition.Glitch ->
                    filmTransitionTransform(frame.type, incoming = true, progress = frame.progress)
                else -> filmTransitionTransform(frame.type, otherIncoming, frame.progress)
            }
            if (!preparing) {
                boundaryFlashWhite = overlayTransform.flashWhite
                boundaryLightLeak = overlayTransform.lightLeakAmount
            }
            val sourceMillis=filmPreviewSourceMillis(clip.settings,clip.sourceDurationMillis,offset,position,clip.reverse)
            val videoGain=(clip.freeze?.gain ?: 1f)*(clip.fades.video?.gain(sourceMillis.toDouble()) ?: 1f)
            val audioGain=filmAudioKeyframeGain(clip.audioKeyframes,sourceMillis.toDouble())*(clip.fades.audio?.gain(sourceMillis.toDouble()) ?: 1f)
            var freezeFailed by remember(clip.id) { mutableStateOf(false) }
            val playback=rememberFilmPlaybackFile(clip,freezeCache) { freezeFailed=true }
            val otherLayer=remember(clip,offset,playback) { playback?.let { FilmVisualLayer(it,offset,settings=clip.settings,x=.5f,y=.5f,scale=1f,id=clip.id) } }
            if(otherLayer!=null)key(clip.id) { FilmVisualPreview(otherLayer,position,playing && !preparing,
                Modifier.fillMaxSize(),fitCanvas=true,alpha=overlayTransform.alpha,shift=overlayTransform.shiftX,shiftY=overlayTransform.shiftY,
                audioWeight=frame.audioWeight(otherIncoming)*audioGain,videoGain=videoGain,
                transitionTransform=overlayTransform, invertCutout = !otherIncoming) }
            if(freezeFailed)Text("フリーズを表示できません")
        }
        if (boundaryLightLeak > 0.001f) {
            // xfade LightLeak: clip(mix + sin(P*PI)*140*(1 - 0.5*X/W), 0, 255) と一致する水平加算光。
            val leftPeak = (boundaryLightLeak * (140f / 255f)).coerceIn(0f, 1f)
            val rightPeak = (boundaryLightLeak * (70f / 255f)).coerceIn(0f, 1f)
            Canvas(Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color.White.copy(alpha = leftPeak),
                            Color.White.copy(alpha = rightPeak),
                        ),
                    ),
                    blendMode = BlendMode.Plus,
                )
            }
        }
        if (boundaryFlashWhite > 0.001f) {
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = boundaryFlashWhite.coerceIn(0f, 1f))))
        }
        project.clips.filter { clip ->
            clip.mainVisualLayerId!=null && position>=project.offsetOf(clip.id) && position<project.offsetOf(clip.id)+clip.durationMillis
        }.forEach { clip ->
            Box(Modifier.fillMaxSize().background(Color.Black).testTag("film-main-visual-gap-${clip.id}"))
        }
        project.visuals.filter { it.visible && position>=it.offsetMillis && position<it.offsetMillis+it.durationMillis && it.hasVisiblePose }.forEach { layer ->
            val fillsFrame=project.clips.any { it.mainVisualLayerId==layer.id && it.id==layer.linkedMainClipId }
            key(layer.id) { FilmVisualPreview(layer.atPosition(position),position,playing,Modifier.fillMaxSize(),fitCanvas=fillsFrame) }
        }
        Canvas(Modifier.fillMaxSize().semantics { contentDescription=project.titles.filter { position>=it.startMillis && position<it.endMillis }.joinToString("\n") { it.text } }) { painter.draw(drawContext.canvas.nativeCanvas,size.width.toInt(),size.height.toInt(),project.titles,position) }
        Canvas(Modifier.fillMaxSize().testTag("film-caption-preview").semantics { contentDescription=project.captions.activeText(position) }) {
            captionPainter.draw(drawContext.canvas.nativeCanvas,size.width.toInt(),size.height.toInt(),project.captions,position)
        }
    }
}

@Composable
private fun FilmVisualPreview(layer:FilmVisualLayer,position:Long,playing:Boolean,modifier:Modifier,
    fitCanvas:Boolean=false,alpha:Float=layer.opacity,shift:Float=0f,shiftY:Float=0f,audioWeight:Float=1f,videoGain:Float=1f,
    transitionTransform:FilmTransitionTransform=FilmTransitionTransform(), invertCutout:Boolean=false) {
    val diagnostics=LocalFilmPreviewDiagnostics.current
    val active by rememberFilmPreviewActive()
    val layerFile=layer.renderFile
    var failed by remember(layerFile.uri) { mutableStateOf(false) }
    val image=if(layerFile.type==ReferencedMediaType.Image)rememberFilmImageColorPreview(layerFile,
        layer.settings.brightness,layer.settings.saturation,layer.settings.contrast,layer.settings.filterPreset,layer.settings.filterIntensity,
        layer.settings.shadows,layer.settings.midtones,layer.settings.highlights) { failed=true } else null
    var media by remember(layerFile.uri) { mutableStateOf<MediaPlayer?>(null) }
    var decodedSize by remember(layerFile.uri) { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var ready by remember(layerFile.uri) { mutableStateOf(false) }
    var seeking by remember(layerFile.uri) { mutableStateOf(false) }
    var frameReady by remember(layerFile.uri) { mutableStateOf(false) }
    var filteredAudioReady by remember(layerFile.uri,layer.settings.audioEnhancement) { mutableStateOf(false) }
    var lastSeekTarget by remember(layerFile.uri) { mutableLongStateOf(-1L) }
    val appliedPlaybackSpeed=remember(layerFile.uri) { floatArrayOf(Float.NaN) }
    LaunchedEffect(ready,layer.settings.volume,audioWeight,layer.settings.audioEnhancement,filteredAudioReady) {
        if(ready)runCatching { val gain=if(layer.settings.audioEnhancement.enabled && filteredAudioReady)0f else layer.settings.volume*audioWeight;val volume=gain.coerceIn(0f,1f);media?.setVolume(volume,volume) }
    }
    // 素材時計をキーにし、タイムラインを止めたままのトリム・速度・配置変更も反映する。
    val desired=filmPreviewSourceMillis(layer.settings,layerFile.durationMillis,layer.offsetMillis,position)
    LaunchedEffect(ready,desired,playing,seeking,frameReady,active,layer.settings.speed) {
        val player=media?:return@LaunchedEffect
        if(!ready)return@LaunchedEffect
        runCatching {
            if(!active) { if(player.isPlaying)player.pause();return@runCatching }
            // 先頭0msでも最初のシークを要求し、初回フレーム待ちと再生開始の相互待機を防ぐ。
            if(!seeking && (lastSeekTarget<0 || if(playing)abs(player.currentPosition-desired)>140 else lastSeekTarget!=desired)) {
                if(player.isPlaying)player.pause()
                lastSeekTarget=desired;seeking=true
                filmPreviewDiagnostic(diagnostics,layerFile.name,"seek-request",desired.toString())
                player.seekTo(desired,MediaPlayer.SEEK_CLOSEST)
            }
            if((!playing || seeking || !frameReady) && player.isPlaying)player.pause()
            else if(playing && !seeking && frameReady) {
                val wasPlaying=player.isPlaying
                // 停止中の速度設定はMediaPlayerを自動開始するため、実再生時にだけ適用する。
                if(appliedPlaybackSpeed[0]!=layer.settings.speed) {
                    if(filmApplyPlaybackSpeed(player,layer.settings.speed))filmPreviewDiagnostic(diagnostics,layerFile.name,"playback-speed-applied",layer.settings.speed.toString())
                    appliedPlaybackSpeed[0]=layer.settings.speed
                }
                if(!wasPlaying) { if(!player.isPlaying)player.start();filmPreviewDiagnostic(diagnostics,layerFile.name,"layer-playback-started",desired.toString()) }
            }
        }.onFailure { failed=true;ready=false }
    }
    val transparentVideo=layerFile.type==ReferencedMediaType.Video && alpha==0f
    val localVisibility=remember(layerFile.uri,layer.id) { FilmPreviewVisibility() }
    val visibility=LocalFilmVideoPreviewHost.current?.visibilityFor(FilmVideoPreviewIdentity(layer.id,layerFile.uri,true)) ?: localVisibility
    val baseAlpha = (alpha * layer.settings.opacity).coerceIn(0f, 1f)
    val carrierAlpha=if(layerFile.type==ReferencedMediaType.Video && !isFilmBlankClip(layerFile))visibility.carrierAlpha(baseAlpha) else baseAlpha
    BoxWithConstraints(modifier.drawWithContent {
        val fullW = size.width
        val fullH = size.height
        val cl = fullW * transitionTransform.clipLeft.coerceIn(0f, 1f)
        val ct = fullH * transitionTransform.clipTop.coerceIn(0f, 1f)
        val cr = fullW * transitionTransform.clipRight.coerceIn(0f, 1f)
        val cb = fullH * transitionTransform.clipBottom.coerceIn(0f, 1f)
        val hasRectMask = transitionTransform.clipLeft > 0f || transitionTransform.clipTop > 0f ||
            transitionTransform.clipRight < 1f || transitionTransform.clipBottom < 1f
        if (transitionTransform.circleOpenRadius >= 0f || transitionTransform.circleCloseRadius >= 0f) {
            val isOpen = transitionTransform.circleOpenRadius >= 0f
            val frac = (if (isOpen) transitionTransform.circleOpenRadius else transitionTransform.circleCloseRadius).coerceIn(0f, 1f)
            val maxR = hypot(fullW / 2f, fullH / 2f)
            val r = maxR * frac
            val insideCircle = if (isOpen) !invertCutout else invertCutout
            val circlePath = Path().apply {
                addOval(Rect(fullW / 2f - r, fullH / 2f - r, fullW / 2f + r, fullH / 2f + r))
            }
            val maskPath = if (insideCircle) {
                circlePath
            } else {
                Path.combine(
                    PathOperation.Difference,
                    Path().apply { addRect(Rect(0f, 0f, fullW, fullH)) },
                    circlePath,
                )
            }
            clipPath(maskPath) { this@drawWithContent.drawContent() }
        } else if (transitionTransform.clockSweepFraction >= 0f) {
            val frac = transitionTransform.clockSweepFraction.coerceIn(0f, 1f)
            val start = if (invertCutout) -90.5f + 360f * frac else -90.5f
            val sweep = if (invertCutout) 360f * (1f - frac) else 360f * frac
            if (sweep > 0.01f) {
                val radius = maxOf(fullW, fullH) * 1.5f
                val clockPath = Path().apply {
                    moveTo(fullW / 2f, fullH / 2f)
                    arcTo(
                        rect = Rect(fullW / 2f - radius, fullH / 2f - radius, fullW / 2f + radius, fullH / 2f + radius),
                        startAngleDegrees = start,
                        sweepAngleDegrees = sweep,
                        forceMoveTo = false,
                    )
                    close()
                }
                clipPath(clockPath) { this@drawWithContent.drawContent() }
            }
        } else if (transitionTransform.blindsCount > 0 && (transitionTransform.blindsReveal < 1f || invertCutout)) {
            val count = transitionTransform.blindsCount
            val sliceW = (fullW / count).coerceAtLeast(1f)
            val reveal = transitionTransform.blindsReveal.coerceIn(0f, 1f)
            val blindsPath = Path().apply {
                val w = sliceW * reveal
                var left = -sliceW * 0.5f
                while (left < fullW) {
                    val right = (left + sliceW).coerceAtMost(fullW)
                    if (!invertCutout) {
                        val r = (left + w).coerceAtMost(right)
                        val l = left.coerceAtLeast(0f)
                        if (r > l) addRect(Rect(l, 0f, r, fullH))
                    } else {
                        val l = (left + w).coerceAtLeast(0f)
                        if (right > l) addRect(Rect(l, 0f, right, fullH))
                    }
                    left += sliceW
                }
            }
            clipPath(blindsPath) { this@drawWithContent.drawContent() }
        } else if (transitionTransform.glitchProgress >= 0f) {
            val gp = transitionTransform.glitchProgress.coerceIn(0f, 1f)
            val bands = 12
            val sliceH = (fullH.toInt() / bands).coerceAtLeast(1).toFloat()
            val glitchPath = Path().apply {
                var bandIndex = 0
                var top = 0f
                while (top < fullH) {
                    val bottom = (top + sliceH).coerceAtMost(fullH)
                    val visible = (((bandIndex * 0.37f + gp * 3.1f) % 1.0f) < gp) xor invertCutout
                    if (visible) addRect(Rect(0f, top, fullW, bottom))
                    top += sliceH
                    bandIndex++
                }
            }
            clipPath(glitchPath) { this@drawWithContent.drawContent() }
        } else if (hasRectMask) {
            if (!invertCutout) {
                if (cr > cl && cb > ct) {
                    clipRect(cl, ct, cr, cb) { this@drawWithContent.drawContent() }
                }
            } else {
                val complement = Path.combine(
                    PathOperation.Difference,
                    Path().apply { addRect(Rect(0f, 0f, fullW, fullH)) },
                    Path().apply { if (cr > cl && cb > ct) addRect(Rect(cl, ct, cr, cb)) },
                )
                clipPath(complement) { this@drawWithContent.drawContent() }
            }
        } else {
            this@drawWithContent.drawContent()
        }
    }.graphicsLayer {
        // xfadeは進行度を画素へ丸めて面を動かすため、プレビューも同じ整数画素へ揃える。
        this.alpha=carrierAlpha;translationX=(size.width*shift).roundToInt().toFloat();translationY=(size.height*shiftY).roundToInt().toFloat()
        scaleX=transitionTransform.scale;scaleY=transitionTransform.scale;rotationZ=transitionTransform.rotationDeg
        renderEffect = if (transitionTransform.blurAmount > 0.01f && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val radiusPx = (transitionTransform.blurAmount * 14f).coerceAtLeast(0.5f)
            android.graphics.RenderEffect.createBlurEffect(
                radiusPx,
                radiusPx,
                android.graphics.Shader.TileMode.CLAMP,
            ).asComposeRenderEffect()
        } else null
    }.then(if(fitCanvas && !transparentVideo)Modifier.background(Color.Black) else Modifier)
        .testTag("film-visual-content-${layer.id}").semantics { contentDescription=layerFile.name;stateDescription=if(frameReady || image?.bitmap!=null)"映像を表示中" else "映像を準備中" }) {
        val turned=layer.settings.rotation.mod(2)!=0
        val hasStoredSize = layerFile.widthPixels > 0 && layerFile.heightPixels > 0
        val sourceWidth = if (hasStoredSize) layerFile.widthPixels else decodedSize.width
        val sourceHeight = if (hasStoredSize) layerFile.heightPixels else decodedSize.height
        val sourceAspect = if (sourceWidth > 0 && sourceHeight > 0) sourceWidth.toFloat() / sourceHeight else 16f / 9f
        val crop=if(layerFile.type==ReferencedMediaType.Video)layer.settings.manualCrop else FilmManualCrop()
        val (left, top, right, bottom) = remember(crop, turned, sourceWidth, sourceHeight) {
            if (turned) crop.previewEdges(sourceHeight, sourceWidth) else crop.previewEdges(sourceWidth, sourceHeight)
        }
        val cropWidth=right-left
        val cropHeight=bottom-top
        val aspect=(if(turned)1f/sourceAspect else sourceAspect)*cropWidth/cropHeight
        val width = if (fitCanvas) {
            filmScalePreviewFrame(maxWidth.value, maxHeight.value, aspect, layer.settings.scaleMode).width.dp * layer.scale
        } else {
            maxWidth * layer.scale
        }
        val height=width/aspect
        val x=maxWidth*layer.x-width/2
        val y=maxHeight*layer.y-height/2
        Box(Modifier.offset(x,y).requiredSize(width,height).testTag("film-visual-rotation-${layer.id}")
            .semantics { stateDescription=layer.rotation.toString() }.graphicsLayer { rotationZ=layer.rotation },contentAlignment=Alignment.Center) {
            val fullWidth=width/cropWidth
            val fullHeight=height/cropHeight
            val visual=Modifier.requiredSize(if(turned)fullHeight else fullWidth,if(turned)fullWidth else fullHeight).graphicsLayer {
                rotationZ=layer.settings.rotation*90f + crop.straightenDeg
                // 表示枠の大きさと中心には previewEdges のズームとパンが反映されている。
                scaleX=if(layer.settings.mirror)-1f else 1f
                scaleY=if(layer.settings.flip)-1f else 1f
                translationX=fullWidth.toPx()*(.5f-(left+right)/2f)
                translationY=fullHeight.toPx()*(.5f-(top+bottom)/2f)
            }
            if (isFilmBlankClip(layerFile)) {
                val colorArgb = parseFilmTitleHexColor(filmBlankClipColor(layerFile).orEmpty()) ?: 0xFF000000.toInt()
                Box(Modifier.fillMaxSize().background(Color(colorArgb)))
            } else if(layerFile.type==ReferencedMediaType.Image)image?.bitmap?.let { Image(it.asImageBitmap(),layerFile.name,visual.graphicsLayer { renderEffect=image.effect }) }
            else Box(Modifier.fillMaxSize().graphicsLayer { clip=true },contentAlignment=Alignment.Center) {
                FilmVideoPreview(layerFile,visual,onPrepared={ player ->
                if (!hasStoredSize) decodedSize = androidx.compose.ui.unit.IntSize(player.videoWidth, player.videoHeight)
                // 速度設定が再生を開始する端末でも、先行準備中に音が漏れないよう最初に消音する。
                player.setVolume(0f,0f)
                media=player;ready=true;failed=false
                player.setOnSeekCompleteListener {
                    filmPreviewDiagnostic(diagnostics,layerFile.name,"seek-complete",lastSeekTarget.toString())
                    seeking=false
                }
            },onStopped={},onError={ failed=true;ready=false;frameReady=false },onFrameAvailable={frameReady=true},
                brightness=layer.settings.brightness,saturation=layer.settings.saturation,outputVisible=alpha>0f,onFrameUnavailable={frameReady=false},identity=layer.id,contrast=layer.settings.contrast,
                filterPreset=layer.settings.filterPreset,filterIntensity=layer.settings.filterIntensity,
                vignette=layer.settings.vignette,grain=layer.settings.grain,
                shadows=layer.settings.shadows,midtones=layer.settings.midtones,highlights=layer.settings.highlights, grading=layer.settings.grading, mixer=layer.settings.mixer,
                clipEffect=filmClipEffectAtTimelineMillis(layer.settings, position-layer.offsetMillis)
                    .forCrop(
                                fullWidth.value, fullHeight.value,
                                FilmClipSampleBounds(left, top, right, bottom),
                                layer.settings.rotation, layer.settings.mirror, layer.settings.flip,
                            ))
            }
            if(failed && !transparentVideo)Text("レイヤーを表示できません")
        }
        if(videoGain<1f && !transparentVideo)Canvas(Modifier.fillMaxSize().testTag("film-other-clip-fade-${layer.id}")) { drawRect(Color.Black.copy(alpha=1f-videoGain.coerceIn(0f,1f))) }
    }
    if(layer.file.type==ReferencedMediaType.Video && (layer.settings.audioEnhancement.enabled || layer.videoCutoutFile!=null)) {
        val audioSource=layer.file
        val start=(layer.settings.start*audioSource.durationMillis).toLong()
        val end=(layer.settings.end*audioSource.durationMillis).toLong()
        val audioTrack=remember(layer.id,audioSource.uri,layer.offsetMillis,start,end,layer.settings.volume,layer.settings.speed,layer.settings.audioEnhancement) {
            FilmAudioTrack(audioSource.copy(type=ReferencedMediaType.Audio),offsetMillis=layer.offsetMillis,startMillis=start,endMillis=end,id=layer.id,
                volume=layer.settings.volume,speed=layer.settings.speed,audioEnhancement=layer.settings.audioEnhancement)
        }
        FilmAudioPreview(audioTrack,position,playing && active, mixWeight=audioWeight,
            onPrepared={filteredAudioReady=true},onFailure={filteredAudioReady=false})
    } else {
        LaunchedEffect(layer.settings.audioEnhancement.enabled, layer.videoCutoutFile) { filteredAudioReady=false }
    }
}
