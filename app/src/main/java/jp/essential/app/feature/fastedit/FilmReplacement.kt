package jp.essential.app.feature.fastedit

import android.content.Context
import android.net.Uri
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToLong

/** 短い置換素材の残り時間を示す、無音の黒映像を一時生成する。 */
internal suspend fun createFilmReplacementRemainder(context:Context,durationMillis:Long,geometry:FilmCanvasGeometry,frameRate:Int):ReferencedFile {
    require(durationMillis>0 && frameRate in 24..60)
    val width=(geometry.width/2*2).coerceAtLeast(2)
    val height=(geometry.height/2*2).coerceAtLeast(2)
    val output=File.createTempFile("film-replacement-remainder-",".mp4",context.cacheDir)
    try {
        val duration=String.format(Locale.ROOT,"%.6f",durationMillis/1000.0)
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=black:s=${width}x${height}:r=$frameRate",
            "-t",duration,"-an","-c:v","mpeg4","-threads","2","-q:v","2","-pix_fmt","yuv420p","-movflags","+faststart","-y",output.absolutePath))
        currentCoroutineContext().ensureActive()
        check(output.isFile && output.length()>0)
        return ReferencedFile(Uri.fromFile(output),"空白","video/mp4",ReferencedMediaType.Video,output.length(),durationMillis,frameRate.toFloat(),width,height)
    } catch(error:Throwable) {
        output.delete()
        throw error
    }
}

/** 写真を編集可能な長さのプレビュー素材へ変換し、元画像は別途プロジェクトに保持する。 */
internal suspend fun createFilmStillReplacement(context:Context,photo:ReferencedFile,targetDurationMillis:Long,speed:Float,canvas:FilmCanvasGeometry,rotation:Int,frameRate:Int,scaleMode:FilmScaleMode=FilmScaleMode.Fit):ReferencedFile = withContext(Dispatchers.IO) {
    require(photo.type==ReferencedMediaType.Image && targetDurationMillis>0 && speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM && frameRate in 24..60)
    val source=File.createTempFile("film-photo-source-",".bin",context.cacheDir)
    val output=File.createTempFile("film-photo-preview-",".mp4",context.cacheDir)
    try {
        context.contentResolver.openInputStream(photo.uri)?.use { input -> source.outputStream().use(input::copyTo) }
            ?: error("写真を開けませんでした")
        val swapsDimensions=rotation.mod(2)!=0
        val width=(if(swapsDimensions)canvas.height else canvas.width).coerceAtLeast(2)
        val height=(if(swapsDimensions)canvas.width else canvas.height).coerceAtLeast(2)
        val sourceDuration=(targetDurationMillis*speed).roundToLong().coerceAtLeast(1L)
        val scale=if(scaleMode==FilmScaleMode.Fill)"scale=$width:$height:force_original_aspect_ratio=increase,crop=$width:$height"
            else "scale=$width:$height:force_original_aspect_ratio=decrease,pad=$width:$height:(ow-iw)/2:(oh-ih)/2"
        FfmpegRunner.execute(context,listOf("-loop","1","-framerate",frameRate.toString(),"-i",source.absolutePath,
            "-t",String.format(Locale.ROOT,"%.6f",sourceDuration/1000.0),"-vf","$scale,setsar=1",
            "-an","-r",frameRate.toString(),"-c:v","mpeg4","-threads","2","-q:v","5","-pix_fmt","yuv420p","-movflags","+faststart","-y",output.absolutePath))
        currentCoroutineContext().ensureActive()
        check(output.isFile && output.length()>0)
        ReferencedFile(Uri.fromFile(output),photo.name,"video/mp4",ReferencedMediaType.Video,output.length(),sourceDuration,frameRate.toFloat(),width,height)
    } catch(error:Throwable) {
        output.delete()
        throw error
    } finally { source.delete() }
}

internal const val FILM_DEFAULT_STILL_DURATION_MILLIS = 3000L

/** 画像から動画タイムライン用の静止画クリップを生成する。 */
internal suspend fun createFilmStillClip(
    context: Context,
    photo: ReferencedFile,
    targetDurationMillis: Long = FILM_DEFAULT_STILL_DURATION_MILLIS,
    canvas: FilmCanvasGeometry? = null,
    frameRate: Int = FilmExportSettings().frameRate,
): FilmClip {
    require(photo.type == ReferencedMediaType.Image && targetDurationMillis > 0)
    val resolvedCanvas = canvas ?: run {
        val (w, h) = filmSourceDimensions(context, photo)
        filmExportGeometry(
            w.takeIf { it > 0 } ?: 1280,
            h.takeIf { it > 0 } ?: 720,
            FilmExportSettings(frameRate = frameRate),
        )
    }
    val previewVideo = createFilmStillReplacement(
        context = context,
        photo = photo,
        targetDurationMillis = targetDurationMillis,
        speed = 1f,
        canvas = resolvedCanvas,
        rotation = 0,
        frameRate = frameRate,
    )
    return FilmClip(file = previewVideo, sourcePhoto = photo)
}
