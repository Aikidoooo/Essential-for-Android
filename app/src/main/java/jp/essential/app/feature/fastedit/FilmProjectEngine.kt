package jp.essential.app.feature.fastedit

import android.content.Context
import android.media.MediaMetadataRetriever
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.feature.files.displayVideoDimensions
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.*

internal suspend fun filmSourceDimensions(context: Context, file: ReferencedFile): Pair<Int, Int> {
    val stored = file.widthPixels to file.heightPixels
    if (stored.first > 0 && stored.second > 0) return stored
    if (file.type == ReferencedMediaType.Image) {
        return withContext(Dispatchers.IO) {
            runCatching {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(file.uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, bounds)
                }
                val orientation = runCatching {
                    context.contentResolver.openInputStream(file.uri)?.use {
                        androidx.exifinterface.media.ExifInterface(it).getAttributeInt(
                            androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                            androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL,
                        )
                    }
                }.getOrNull() ?: androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
                val swapped = orientation in setOf(
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_TRANSPOSE,
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90,
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_TRANSVERSE,
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270,
                )
                val w = if (swapped) bounds.outHeight else bounds.outWidth
                val h = if (swapped) bounds.outWidth else bounds.outHeight
                if (w > 0 && h > 0) w to h else null
            }.getOrNull() ?: (1280 to 720)
        }
    }
    if (file.type != ReferencedMediaType.Video) return stored
    return withContext(Dispatchers.IO) {
        runCatching {
            withMetadataRetriever { retriever ->
                retriever.setDataSource(context, file.uri)
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                displayVideoDimensions(width, height, rotation).takeIf { it.first > 0 && it.second > 0 }
            }
        }.getOrNull() ?: stored
    }
}

/** 各クリップを共通仕様へ正規化してから連結し、音声トラックを一度だけ混合する。 */
internal class FilmProjectEngine(private val context:Context) {
    suspend fun render(project:FilmProject,onPhase:(String)->Unit={}):File=withContext(Dispatchers.IO){
        val directory=File(context.cacheDir,"film-project-${UUID.randomUUID()}").apply{check(mkdirs())}
        val output=File(context.cacheDir,"FilmEdit-${UUID.randomUUID()}.mp4")
        fun number(value:Double)=String.format(Locale.ROOT,"%.6f",value)
        try{
            val sourceDimensions = filmSourceDimensions(context, project.clips.first().file)
            val geometry = project.canvasGeometry(sourceDimensions = sourceDimensions)
            val width = geometry.width
            val height = geometry.height
            val engine=FastEditEngine(context)
            project.clips.forEachIndexed{index,clip->
                currentCoroutineContext().ensureActive();onPhase("クリップ ${index+1}/${project.clips.size} を処理中")
                val frozen=if(clip.freeze!=null)renderFilmFreeze(context,clip) else null
                val renderSource=clip.sourcePhoto ?: frozen ?: clip.file
                val edited=try { engine.render(renderSource,clip.settings,project.exportSettings.quality.quantizer,reverse=clip.reverse) }
                    finally { frozen?.uri?.path?.let { File(it).delete() } }
                try{
                    val isStill=renderSource.type==jp.essential.app.feature.files.ReferencedMediaType.Image
                    val hasAudio=!isStill && withMetadataRetriever{it.setDataSource(edited.absolutePath);it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)=="yes"}
                    val args=mutableListOf<String>()
                    if(isStill)args+=listOf("-loop","1","-framerate",project.exportSettings.frameRate.toString())
                    if(isStill)args+="-noautorotate"
                    args+=listOf("-i",edited.absolutePath)
                    if(!hasAudio)args+=listOf("-f","lavfi","-i","anullsrc=channel_layout=stereo:sample_rate=48000")
                    val hiddenVideo=clip.mainVisualLayerId!=null
                    val videoFilter="${filmScaleFilter(width,height,clip.settings.scaleMode)},setsar=1,fps=${project.exportSettings.frameRate}${filmClipVideoFadeFilter(clip,project.exportSettings.frameRate)}"+
                        if(hiddenVideo)",drawbox=x=0:y=0:w=iw:h=ih:color=black:t=fill" else ""
                    val audioAutomation=if(clip.speedCurve)
                        filmSpeedAudioAutomationFilter(filmSpeedSegments(clip.sourceStartMillis,clip.sourceEndMillis,clip.settings.speedKeyframes,clip.settings.speed),clip.audioKeyframes,clip.fades.audio)
                    else filmAudioAutomationFilter(clip.audioKeyframes,clip.sourceStartMillis,clip.settings.speed,clip.fades.audio,if(clip.reverse)clip.sourceEndMillis else null)
                    args+=listOf("-map","0:v:0","-map",if(hasAudio)"0:a:0" else "1:a:0",
                        "-vf",videoFilter,
                        "-af","aresample=48000,aformat=channel_layouts=stereo,${audioAutomation}apad","-t",number(clip.durationMillis/1000.0),"-c:v","mpeg4","-threads","2","-q:v",project.exportSettings.quality.quantizer.toString(),"-pix_fmt","yuv420p","-c:a","pcm_s16le","-ar","48000","-ac","2",
                        "-y",File(directory,"clip-$index.mkv").absolutePath)
                    FfmpegRunner.execute(context,args)
                }finally{edited.delete()}
            }
            currentCoroutineContext().ensureActive();onPhase("クリップを連結しています")
            val joined=joinFilmSequence(context,directory,project)
            renderFilmComposition(context,project,joined,directory,output,width,height,onPhase)
            currentCoroutineContext().ensureActive();check(output.length()>0){"プロジェクトを書き出せませんでした"}
            output
        }catch(error:Throwable){output.delete();throw error}
        finally{directory.deleteRecursively()}
    }
}
