package jp.essential.app.feature.fastedit

import android.media.MediaPlayer
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import jp.essential.app.feature.files.FfmpegRunner
import java.io.File
import kotlin.math.abs

/** 音声の加工プレビューを再生位置へ合わせ、画面停止時に止める。 */
@Composable
internal fun FilmAudioPreview(track:FilmAudioTrack,position:Long,playing:Boolean,projectDuration:Long=Long.MAX_VALUE,
    mixWeight:Float=1f,onPrepared:(()->Unit)?=null,onFailure:(()->Unit)?=null){
    val context=LocalContext.current
    val owner=LocalLifecycleOwner.current
    val active by rememberFilmPreviewActive()
    val diagnostics=LocalFilmPreviewDiagnostics.current
    var player by remember(track.id,track.file.uri,track.audioEnhancement,track.startMillis,track.endMillis){mutableStateOf<MediaPlayer?>(null)}
    var ready by remember(track.id,track.file.uri,track.audioEnhancement,track.startMillis,track.endMillis){mutableStateOf(false)}
    var processingTrimmed by remember(track.id,track.file.uri,track.audioEnhancement,track.startMillis,track.endMillis){mutableStateOf(false)}
    val envelope=remember(track,projectDuration) { filmAudioEnvelope(track,projectDuration) }
    LaunchedEffect(track.id,track.file.uri,track.audioEnhancement,track.startMillis,track.endMillis){
        var created:MediaPlayer?=null
        var input:File?=null
        var processed:File?=null
        try{
            val filter=filmAudioEnhancementFilter(track.audioEnhancement)
            if(filter.isNotBlank())withContext(Dispatchers.IO){
                val sourcePath=if(track.file.uri.scheme=="file")track.file.uri.path ?: error("音声素材を開けませんでした") else {
                    input=File.createTempFile("film-audio-preview-source-",".bin",context.cacheDir)
                    context.contentResolver.openInputStream(track.file.uri)?.use { source -> input!!.outputStream().use { source.copyTo(it) } }
                        ?: error("音声素材を開けませんでした")
                    input!!.absolutePath
                }
                processed=File.createTempFile("film-audio-preview-",".m4a",context.cacheDir)
                val duration=(track.endMillis-track.startMillis).coerceAtLeast(1L)
                FfmpegRunner.execute(context,listOf("-ss",String.format(java.util.Locale.ROOT,"%.3f",track.startMillis/1000.0),"-i",sourcePath,
                    "-t",String.format(java.util.Locale.ROOT,"%.3f",duration/1000.0),"-vn","-map","0:a:0","-af",filter,"-c:a","aac","-b:a","192k","-y",processed!!.absolutePath))
                check(processed!!.length()>0){"音声プレビューを作成できませんでした"}
                input?.delete();input=null
                processingTrimmed=true
            }
            withContext(Dispatchers.IO){
                created=MediaPlayer()
                if(processed!=null)created!!.setDataSource(processed!!.absolutePath)
                else created!!.setDataSource(context,track.file.uri)
            }
            val loaded=created!!
            loaded.setOnPreparedListener{ready=true;onPrepared?.invoke();filmPreviewDiagnostic(diagnostics,track.file.name,"audio-prepared")}
            loaded.setOnErrorListener{_,_,_->ready=false;true}
            player=loaded
            loaded.prepareAsync()
            awaitCancellation()
        }catch(error:CancellationException){throw error}
        catch(_:Exception){ready=false;onFailure?.invoke()}
        finally{
            ready=false;player=null
            created?.setOnPreparedListener(null)
            withContext(NonCancellable+Dispatchers.IO){created?.release()}
            withContext(NonCancellable+Dispatchers.IO){input?.delete();processed?.delete()}
        }
    }
    DisposableEffect(owner){
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP)runCatching{player?.let{
            if(it.isPlaying)it.pause()
            filmPreviewDiagnostic(diagnostics,track.file.name,"audio-stopped",it.isPlaying.toString())
        }}}
        owner.lifecycle.addObserver(observer)
        onDispose{owner.lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(player,ready,position,playing,track,projectDuration,mixWeight,active,processingTrimmed){
        if(!ready)return@LaunchedEffect
        val current=player?:return@LaunchedEffect
        runCatching{
            if(!active) { if(current.isPlaying)current.pause();return@runCatching }
            val sourceDesired=((position-track.offsetMillis)*track.speed).toLong()+track.startMillis
            val desired=if(processingTrimmed)sourceDesired-track.startMillis else sourceDesired
            val active=position>=track.offsetMillis && sourceDesired<track.endMillis
            val volume=(track.volume*mixWeight*track.automationGain(position-track.offsetMillis)*envelope.gain(position-track.offsetMillis)).coerceIn(0f,1f)
            current.setVolume(volume,volume)
            if(active){
                val wasPlaying=current.isPlaying
                // 速度設定は再生を自動開始し得るため、停止中の編集では適用しない。
                if(playing && current.playbackParams.speed != track.speed) {
                    if(filmApplyPlaybackSpeed(current, track.speed)) {
                        filmPreviewDiagnostic(diagnostics,track.file.name,"audio-speed-applied",track.speed.toString())
                    }
                }
                if(abs(current.currentPosition.toLong()-desired)>180)current.seekTo(desired,MediaPlayer.SEEK_CLOSEST)
                if(playing && !current.isPlaying)current.start() else if(!playing && current.isPlaying)current.pause()
                if(playing && !wasPlaying)filmPreviewDiagnostic(diagnostics,track.file.name,"audio-playback-started",desired.toString())
            }else if(current.isPlaying)current.pause()
            filmPreviewDiagnostic(diagnostics,track.file.name,"audio-state",current.isPlaying.toString())
        }
    }
}

