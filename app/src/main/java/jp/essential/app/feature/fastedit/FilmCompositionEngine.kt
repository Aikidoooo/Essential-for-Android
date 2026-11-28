package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.Locale

private fun decimal(value:Double)=String.format(Locale.ROOT,"%.6f",value)

/** 接続の重なり時間をモデルと共有し、一度に多数の映像デコーダーを起動しない。 */
internal suspend fun joinFilmSequence(context:Context,directory:File,project:FilmProject):File {
    val joined=File(directory,"joined.mkv")
    if(project.clips.indices.none { project.overlapAfter(it)>0 }) {
        val listing=File(directory,"sequence.txt").apply { writeText(project.clips.indices.joinToString("\n") { "file 'clip-$it.mkv'" }) }
        FfmpegRunner.execute(context,listOf("-f","concat","-safe","1","-i",listing.absolutePath,"-c","copy","-y",joined.absolutePath))
        return joined
    }
    var current=File(directory,"clip-0.mkv")
    var duration=project.clips.first().durationMillis
    for(index in 1 until project.clips.size) {
        currentCoroutineContext().ensureActive()
        val overlap=project.overlapAfter(index-1)
        val next=File(directory,"clip-$index.mkv")
        val target=File(directory,"join-$index.mkv")
        val targetDuration=duration+project.clips[index].durationMillis-overlap
        if(overlap==0L) {
            val listing=File(directory,"pair-$index.txt").apply { writeText("file '${current.name}'\nfile '${next.name}'") }
            FfmpegRunner.execute(context,listOf("-f","concat","-safe","1","-i",listing.absolutePath,"-c","copy","-t",decimal(targetDuration/1000.0),"-y",target.absolutePath))
        } else {
            val transition=filmXfadeTransition(project.clips[index-1].transition)
            // 表示色へ収めてから接続し、色域外YUVを混ぜたときだけ色が変わる差を避ける。
            val filters="[0:v]settb=AVTB,setpts=PTS-STARTPTS,format=gbrp[v0];[1:v]settb=AVTB,setpts=PTS-STARTPTS,format=gbrp[v1];"+
                "[v0][v1]xfade=transition=$transition:duration=${decimal(overlap/1000.0)}:offset=${decimal((duration-overlap)/1000.0)}[video];"+
                "[0:a][1:a]acrossfade=d=${decimal(overlap/1000.0)}:c1=tri:c2=tri[audio]"
            FfmpegRunner.execute(context,listOf("-i",current.absolutePath,"-i",next.absolutePath,"-filter_complex_threads","1","-filter_complex",filters,
                "-map","[video]","-map","[audio]","-c:v","mpeg4","-threads","2","-q:v",project.exportSettings.quality.quantizer.toString(),"-pix_fmt","yuv420p","-r",project.exportSettings.frameRate.toString(),"-c:a","pcm_s16le","-ar","48000","-ac","2",
                "-t",decimal(targetDuration/1000.0),"-y",target.absolutePath))
        }
        current=target;duration=targetDuration
    }
    return current
}

private data class CompositionAudio(val input:Int,val offset:Long,val start:Long,val end:Long,val volume:Float,val speed:Float,
    val fadeIn:Long=0,val fadeOut:Long=0,val keyframes:List<FilmAudioKeyframe> = emptyList(),val sourceFade:FilmSourceFade?=null,
    val enhancement:FilmAudioEnhancement=FilmAudioEnhancement())

/** 正規化したシーケンスに独立映像・文字を重ね、音声を同じ時間軸で混合する。 */
internal suspend fun renderFilmComposition(context:Context,project:FilmProject,joined:File,directory:File,output:File,width:Int,height:Int,onPhase:(String)->Unit) {
    val args=mutableListOf("-i",joined.absolutePath)
    val filters=mutableListOf<String>()
    val audio=mutableListOf<CompositionAudio>()
    val edited=mutableListOf<File>()
    var nextInput=1
    suspend fun copy(file:ReferencedFile,target:File) {
        val job=currentCoroutineContext()
        context.contentResolver.openInputStream(file.uri)?.use { input -> target.outputStream().use { destination ->
            val buffer=ByteArray(128*1024);var count=input.read(buffer)
            while(count>=0) { job.ensureActive();if(count>0)destination.write(buffer,0,count);count=input.read(buffer) }
        } } ?: error("素材を開けませんでした")
    }
    var video="0:v:0"
    var visualCount=0
    fun enable(start:Long,end:Long)="gte(t,${decimal(start/1000.0)})*lt(t,${decimal(end/1000.0)})"
    fun overlay(input:Int,prepare:String,x:String,y:String,start:Long,end:Long,hold:Boolean=false) {
        // 表示済みSDR色を先にRGBへ収め、プレビューと同じ空間で半透明を合成する。
        // YUVの色域外成分を直接混ぜると、強い補正の上へ置いたレイヤーだけ色が変わる。
        if(visualCount==0)filters+="[0:v]setpts=PTS-STARTPTS,format=rgba[v0]"
        val previous="v$visualCount";visualCount++
        filters+="[$input:v]$prepare[layer$visualCount]"
        filters+="[$previous][layer$visualCount]overlay=x=$x:y=$y:format=rgb:eof_action=${if(hold)"repeat" else "pass"}:repeatlast=${if(hold)1 else 0}:enable='${enable(start,end)}'[v$visualCount]"
        video="[v$visualCount]"
    }
    try {
        project.audio.filter { it.offsetMillis<project.durationMillis && it.endMillis>it.startMillis }.forEachIndexed { index,track ->
            val directPath = if (track.file.uri.scheme == "file") track.file.uri.path?.takeIf { File(it).isFile } else null
            val inputPath = directPath ?: File(directory, "audio-$index.bin").also { copy(track.file, it) }.absolutePath
            args+=listOf("-i", inputPath)
            audio+=CompositionAudio(nextInput++,track.offsetMillis,track.startMillis,track.endMillis,track.volume,track.speed,
                track.fadeInMillis,track.fadeOutMillis,track.keyframes,track.sourceFade,track.audioEnhancement)
        }
        project.visuals.filter { it.visible && it.hasVisiblePose && it.offsetMillis<project.durationMillis }.forEach { layer ->
            currentCoroutineContext().ensureActive();onPhase("映像レイヤーを合成しています")
            val layerFile=layer.renderFile
            val mainClip=project.clips.firstOrNull { it.mainVisualLayerId==layer.id && it.id==layer.linkedMainClipId }
            val fullFrame=mainClip!=null
            val localFade=mainClip?.let { filmClipVideoFadeFilter(it,project.exportSettings.frameRate).removePrefix(",") }.orEmpty()
            val offset=decimal(layer.offsetMillis/1000.0)
            val timedStart=if(fullFrame)"setpts=PTS-STARTPTS${if(localFade.isEmpty())"" else ",$localFade"},setpts=PTS-STARTPTS+$offset/TB"
                else "setpts=PTS-STARTPTS+$offset/TB"
            val file = if (layerFile.type == ReferencedMediaType.Video && layerFile.mimeType == "video/webm" &&
                canBypassTransparentVideoRender(layer.settings, mainClip?.reverse == true)) {
                File.createTempFile("film-cutout-input-", ".webm", directory).also { copy(layerFile, it); edited += it }
            } else {
                FastEditEngine(context).render(layerFile,layer.settings,project.exportSettings.quality.quantizer,reverse=mainClip?.reverse==true).also { edited+=it }
            }
            val input=nextInput++
            if(layerFile.type==ReferencedMediaType.Image)args+=listOf("-loop","1","-framerate",project.exportSettings.frameRate.toString())
            if(layerFile.type==ReferencedMediaType.Image)args+="-noautorotate"
            if(layerFile.type==ReferencedMediaType.Video && layerFile.mimeType=="video/webm")args+=listOf("-c:v","libvpx-vp9")
            args+=listOf("-i",file.absolutePath)
            val w=((width*layer.scale).toInt()/2*2).coerceAtLeast(2)
            if(layer.keyframes.isEmpty() && layer.rotation==0f && !fullFrame)overlay(input,"$timedStart,scale=$w:-2,format=rgba,colorchannelmixer=aa=${decimal(layer.opacity.toDouble())}",
                "${decimal(width*layer.x.toDouble())}-overlay_w/2","${decimal(height*layer.y.toDouble())}-overlay_h/2",layer.offsetMillis,layer.offsetMillis+layer.durationMillis)
            else if(layer.keyframes.isEmpty() && layer.rotation==0f)overlay(input,
                "$timedStart,${filmScaleFilter(width,height,layer.settings.scaleMode)},format=rgba,colorchannelmixer=aa=${decimal(layer.opacity.toDouble())}",
                "0","0",layer.offsetMillis,layer.offsetMillis+layer.durationMillis)
            else {
                fun expression(property:Int,time:String)=filmVisualExpression(layer.keyframes,property,layer.poseAt(0).value(property),"($time-$offset)")
                val originalAspect=if(layerFile.widthPixels>0 && layerFile.heightPixels>0)layerFile.widthPixels.toDouble()/layerFile.heightPixels else 16.0/9
                val rotatedAspect=if(layer.settings.rotation.mod(2)==0)originalAspect else 1/originalAspect
                val crop=layer.settings.manualCrop
                val croppedAspect=if(layerFile.type==ReferencedMediaType.Video) {
                    val (left, top, right, bottom) = if (layer.settings.rotation.mod(2) == 0)
                        crop.previewEdges(layerFile.widthPixels, layerFile.heightPixels)
                    else crop.previewEdges(layerFile.heightPixels, layerFile.widthPixels)
                    rotatedAspect * (right-left) / (bottom-top)
                } else rotatedAspect
                val aspect = when {
                    fullFrame -> width.toDouble() / height
                    layerFile.type == ReferencedMediaType.Video -> {
                        // クロップ済みの中間映像から実際の縦横比を得る。
                        runCatching {
                            withMetadataRetriever {
                                it.setDataSource(file.absolutePath)
                                val actualWidth = it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                                val actualHeight = it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                                if (actualWidth != null && actualWidth > 0 && actualHeight != null && actualHeight > 0)
                                    actualWidth.toDouble() / actualHeight else croppedAspect
                            }
                        }.getOrDefault(croppedAspect)
                    }
                    else -> croppedAspect
                }
                val scale=expression(2,"T");val x=expression(0,"T");val y=expression(1,"T")
                val turned=layer.rotation!=0f || layer.keyframes.any { it.pose.rotation!=0f }
                val angle="(${expression(4,"T")}*0.0174532925199433)"
                val dx="(X-$width*($x))";val dy="(Y-$height*($y))"
                val localX=if(turned)"(cos($angle)*$dx+sin($angle)*$dy)" else dx
                val localY=if(turned)"(-sin($angle)*$dx+cos($angle)*$dy)" else dy
                val sourceX="($localX/($scale)+$width/2)"
                val sourceY="($localY*$height*${decimal(aspect)}/($width*($scale))+$height/2)"
                val bounds="between($sourceX,0,${width-1})*between($sourceY,0,${height-1})"
                // 一定寸法の面へ逆写像し、下流フィルターの再初期化で拡大率が失われるのを避ける。
                val transformed="geq=r='r($sourceX,$sourceY)':g='g($sourceX,$sourceY)':b='b($sourceX,$sourceY)':a='if($bounds,alpha($sourceX,$sourceY)*(${expression(3,"T")}),0)'"
                val fitted=if(fullFrame)filmScaleFilter(width,height,layer.settings.scaleMode) else "scale=$width:$height"
                overlay(input,"$timedStart,$fitted,format=rgba,$transformed",
                    "0","0",layer.offsetMillis,layer.offsetMillis+layer.durationMillis)
            }
            if(layer.videoCutoutFile!=null && layer.settings.volume>0f) {
                FastEditEngine(context).renderAudioOnly(layer.file,layer.settings,reverse=mainClip?.reverse==true)?.let { audioFile ->
                    edited+=audioFile
                    val audioInput=nextInput++
                    args+=listOf("-i",audioFile.absolutePath)
                    audio+=CompositionAudio(audioInput,layer.offsetMillis,0,layer.durationMillis,1f,1f)
                }
            } else if(layerFile.type==ReferencedMediaType.Video && layer.settings.volume>0f && withMetadataRetriever { it.setDataSource(file.absolutePath);it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)=="yes" }) {
                audio+=CompositionAudio(input,layer.offsetMillis,0,layer.durationMillis,1f,1f)
            }
        }
        val painter=FilmTitlePainter(FilmFontLibraryStore(context).resolver())
        project.titles.filter { it.text.isNotBlank() && it.startMillis<project.durationMillis }.forEachIndexed { index,title ->
            currentCoroutineContext().ensureActive();onPhase("テキストを合成しています")
            val file=File(directory,"title-$index.png")
            val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            try { painter.draw(Canvas(bitmap),width,height,listOf(title));file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) } }
            finally { bitmap.recycle() }
            args+=listOf("-loop","1","-framerate",project.exportSettings.frameRate.toString(),"-i",file.absolutePath)
            overlay(nextInput++,"format=rgba,setpts=PTS-STARTPTS","0","0",title.startMillis,title.endMillis)
        }
        if(project.captions.enabled && project.captions.cues.any { it.text.isNotBlank() })onPhase("字幕を合成しています")
        prepareFilmCaptionSequence(directory,project.captions,project.durationMillis,width,height)?.let { listing ->
            args+=listOf("-f","concat","-safe","0","-i",listing.absolutePath)
            overlay(nextInput++,"format=rgba,setpts=PTS-STARTPTS","0","0",0,project.durationMillis,hold=true)
        }
        val boundaryFilter = buildFilmBoundaryTransitionFilter(
            totalMillis = project.durationMillis,
            intro = project.introTransition,
            introSec = project.introTransitionSec,
            outro = project.outroTransition,
            outroSec = project.outroTransitionSec,
        )
        if (boundaryFilter != null) {
            val sourceLabel = if (visualCount == 0) "0:v" else video.removePrefix("[").removeSuffix("]")
            val targetLabel = "vBoundary"
            filters += "[$sourceLabel]$boundaryFilter[$targetLabel]"
            video = "[$targetLabel]"
            visualCount++
        }
        var audioOutput="0:a:0"
        if(audio.isNotEmpty()) {
            onPhase("音声トラックを混合しています")
            filters+="[0:a]aresample=48000,aformat=channel_layouts=stereo,asetpts=PTS-STARTPTS[base]"
            audio.forEachIndexed { index,track ->
                require(track.offset>=0 && track.start>=0 && track.end>track.start && track.volume in 0f..2f && track.speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM)
                val audible=minOf(((track.end-track.start)/track.speed.toDouble()).toLong(),project.durationMillis-track.offset).coerceAtLeast(0)
                val envelope=FilmAudioEnvelope(audible,track.fadeIn,track.fadeOut)
                // 遅延で加えた無音も含めてサンプル時計を作り直し、範囲トリム後の早出しを防ぐ。
                val chain=mutableListOf(
                    "atrim=start=${decimal(track.start/1000.0)}:end=${decimal(track.end/1000.0)}",
                    "asetpts=PTS-STARTPTS",
                    filmAudioSpeedFilter(track.speed),
                )
                filmAudioEnhancementFilter(track.enhancement).takeIf(String::isNotBlank)?.let(chain::add)
                chain+=listOf(
                    "aresample=48000",
                    "aformat=channel_layouts=stereo",
                    "volume=${decimal(track.volume.toDouble())}",
                )
                val automation=filmAudioAutomationFilter(track.keyframes,track.start,track.speed,track.sourceFade)+envelope.filters()
                if(automation.isNotBlank())chain+=automation.removeSuffix(",")
                chain+=listOf(
                    "adelay=${track.offset}|${track.offset}",
                    "asetpts=N/SR/TB",
                    "apad",
                    "atrim=duration=${decimal(project.durationMillis/1000.0)}",
                )
                filters+="[${track.input}:a]${chain.joinToString(",")}[a$index]"
            }
            filters+="[base]"+audio.indices.joinToString("") { "[a$it]" }+"amix=inputs=${audio.size+1}:duration=first:normalize=0,alimiter=limit=0.95:level=0:latency=1[audio]"
            audioOutput="[audio]"
        }
        if(filters.isNotEmpty())args+=listOf("-filter_complex_threads","1","-filter_complex",filters.joinToString(";"))
        args+=listOf("-map",video,"-map",audioOutput)
        if(visualCount==0)args+=listOf("-c:v","copy") else args+=listOf("-c:v","mpeg4","-threads","2","-q:v",project.exportSettings.quality.quantizer.toString(),"-pix_fmt","yuv420p","-r",project.exportSettings.frameRate.toString())
        args+=listOf("-c:a","aac","-b:a","192k","-ar","48000","-ac","2","-t",decimal(project.durationMillis/1000.0),"-movflags","+faststart","-y",output.absolutePath)
        FfmpegRunner.execute(context,args)
    } finally { edited.forEach { it.delete() } }
}

private fun canBypassTransparentVideoRender(settings: FastEditSettings, reverse: Boolean): Boolean =
    !reverse &&
        settings.start == 0f &&
        settings.end == 1f &&
        settings.rotation.mod(4) == 0 &&
        !settings.mirror &&
        !settings.flip &&
        settings.speed == 1f &&
        settings.speedKeyframes.isEmpty() &&
        settings.brightness == 0f &&
        settings.contrast == 1f &&
        settings.saturation == 1f &&
        settings.shadows == 0f &&
        settings.midtones == 0f &&
        settings.highlights == 0f &&
        settings.filterPreset == FilmFilterPreset.Original &&
        settings.clipEffect == FilmClipEffect.None &&
        settings.grading.isIdentity &&
        settings.mixer.isIdentity &&
        settings.vignette == 0f &&
        settings.grain == 0f &&
        !settings.videoStabilization &&
        settings.manualCrop == FilmManualCrop()

/**
 * タイムライン冒頭（イントロ）および末尾（アウトロ）の境界トランジションを FFmpeg フィルタ式へ変換する。
 */
internal fun buildFilmBoundaryTransitionFilter(
    totalMillis: Long,
    intro: FilmTransition,
    introSec: Float,
    outro: FilmTransition,
    outroSec: Float,
): String? {
    val total = totalMillis / 1000.0
    if (total <= 0.05) return null
    val parts = mutableListOf<String>()
    fun dec(v: Double) = String.format(Locale.ROOT, "%.4f", v.coerceAtLeast(0.01))
    val inD = if (intro != FilmTransition.Cut && introSec > 0f) minOf(introSec.toDouble(), total * 0.45) else 0.0
    val outD = if (outro != FilmTransition.Cut && outroSec > 0f) minOf(outroSec.toDouble(), total * 0.45) else 0.0
    if (inD >= 0.02) {
        when (intro) {
            FilmTransition.FlashWhite -> parts += "fade=t=in:st=0:d=${dec(inD)}:c=white"
            FilmTransition.BlurDissolve -> parts += "boxblur=luma_radius='if(lt(t,${dec(inD)}),8*(1-t/${dec(inD)}),0)':luma_power=1:enable='lt(t,${dec(inD)})',fade=t=in:st=0:d=${dec(inD)}"
            FilmTransition.LightLeak -> parts += "eq=brightness='0.35*(1-t/${dec(inD)})':saturation='1+0.4*(1-t/${dec(inD)})':enable='lt(t,${dec(inD)})',fade=t=in:st=0:d=${dec(inD)}"
            else -> parts += "fade=t=in:st=0:d=${dec(inD)}"
        }
    }
    if (outD >= 0.02) {
        val st = (total - outD).coerceAtLeast(0.0)
        when (outro) {
            FilmTransition.FlashWhite -> parts += "fade=t=out:st=${dec(st)}:d=${dec(outD)}:c=white"
            FilmTransition.BlurDissolve -> parts += "boxblur=luma_radius='if(gte(t,${dec(st)}),8*((t-${dec(st)})/${dec(outD)}),0)':luma_power=1:enable='gte(t,${dec(st)})',fade=t=out:st=${dec(st)}:d=${dec(outD)}"
            FilmTransition.LightLeak -> parts += "eq=brightness='0.35*((t-${dec(st)})/${dec(outD)})':saturation='1+0.4*((t-${dec(st)})/${dec(outD)})':enable='gte(t,${dec(st)})',fade=t=out:st=${dec(st)}:d=${dec(outD)}"
            else -> parts += "fade=t=out:st=${dec(st)}:d=${dec(outD)}"
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(",")
}
