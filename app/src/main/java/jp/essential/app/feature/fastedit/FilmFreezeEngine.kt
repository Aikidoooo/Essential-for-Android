package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.*
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.Locale

/** 再生相手の切替やUndoで静止映像を作り直さず、画面終了時に所有する一時ファイルだけを消す。 */
internal class FilmFreezePreviewCache(private val context:Context) {
    private val gate=Mutex()
    private val files=mutableMapOf<Pair<Uri,FilmFreeze>,ReferencedFile>()
    private var closed=false
    suspend fun get(clip:FilmClip):ReferencedFile=gate.withLock {
        val key=clip.file.uri to requireNotNull(clip.freeze)
        synchronized(files) { check(!closed);files[key] }?.let { if(it.uri.path?.let { path -> File(path).isFile }==true)return@withLock it }
        val generated=renderFilmFreeze(context,clip,preview=true)
        synchronized(files) {
            if(closed) { generated.uri.path?.let { File(it).delete() };throw CancellationException("再生画面は閉じられています") }
            files[key]=generated
        }
        generated
    }
    fun close() {
        val owned=synchronized(files) { closed=true;files.values.toList().also { files.clear() } }
        owned.forEach { it.uri.path?.let { path -> File(path).delete() } }
    }
}

@Composable
internal fun rememberFilmPlaybackFile(clip:FilmClip,cache:FilmFreezePreviewCache?,onError:()->Unit):ReferencedFile? {
    val context=androidx.compose.ui.platform.LocalContext.current
    val notifyError by rememberUpdatedState(onError)
    return key(clip.file.uri,clip.freeze) {
        val file by produceState<ReferencedFile?>(if(clip.freeze==null)clip.file else null) {
            if(clip.freeze!=null)try {
                val generated=cache?.get(clip) ?: renderFilmFreeze(context,clip,preview=true)
                value=generated
                if(cache==null)awaitDispose { generated.uri.path?.let { File(it).delete() } }
            } catch(error:CancellationException) { throw error }
            catch(_:Exception) { notifyError() }
        }
        file
    }
}

/** 元動画から指定フレームだけを読み、一時的な無音映像を作る。保存は元動画と指示を持つ。 */
internal suspend fun renderFilmFreeze(context:Context,clip:FilmClip,preview:Boolean=false):ReferencedFile {
    var ownedOutput:File?=null
    var ownedImage:File?=null
    try { return withContext(Dispatchers.IO) {
    val freeze=requireNotNull(clip.freeze)
    val image=File.createTempFile("film-freeze-frame-",".png",context.cacheDir).also { ownedImage=it }
    val output=File.createTempFile("film-freeze-",".mp4",context.cacheDir).also { ownedOutput=it }
    try {
        var frame=withMetadataRetriever { retriever ->
            retriever.setDataSource(context,clip.file.uri)
            retriever.getFrameAtTime(freeze.frameMillis*1000,MediaMetadataRetriever.OPTION_CLOSEST)
        } ?: error("指定フレームを読み込めませんでした")
        try {
            val edge=if(preview)1280 else 4096
            val factor=minOf(1.0,edge.toDouble()/maxOf(frame.width,frame.height))
            if(factor<1) {
                val scaled=Bitmap.createScaledBitmap(frame,(frame.width*factor).toInt().coerceAtLeast(2),(frame.height*factor).toInt().coerceAtLeast(2),true)
                if(scaled!==frame)frame.recycle();frame=scaled
            }
            currentCoroutineContext().ensureActive()
            val width=(frame.width/2*2).coerceAtLeast(2);val height=(frame.height/2*2).coerceAtLeast(2)
            image.outputStream().use { check(frame.compress(Bitmap.CompressFormat.PNG,100,it)) }
            FfmpegRunner.execute(context,listOf("-loop","1","-framerate","30","-i",image.absolutePath,"-vf","scale=$width:$height,setsar=1",
                "-t",String.format(Locale.ROOT,"%.6f",freeze.durationMillis/1000.0),"-an","-c:v","mpeg4","-q:v","2","-threads","2","-pix_fmt","yuv420p","-movflags","+faststart","-y",output.absolutePath))
            currentCoroutineContext().ensureActive();check(output.length()>0)
            clip.file.copy(uri=Uri.fromFile(output),name="フリーズ",mimeType="video/mp4",sizeBytes=output.length(),durationMillis=freeze.durationMillis,frameRate=30f,widthPixels=width,heightPixels=height)
        } finally { frame.recycle() }
    } catch(error:Throwable) { output.delete();throw error }
    finally { image.delete() }
    } } catch(error:Throwable) { ownedOutput?.delete();throw error }
    finally { ownedImage?.delete() }
}
