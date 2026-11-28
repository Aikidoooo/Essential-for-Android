package jp.essential.app.feature.fastedit

import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import jp.essential.app.feature.files.ReferencedFile

/** Surfaceの解放と画面停止を再生機の寿命に結び付ける。 */
@Composable
internal fun FilmVideoPreview(file: ReferencedFile, modifier: Modifier, onPrepared: (MediaPlayer) -> Unit, onStopped: () -> Unit, onError: () -> Unit, onEnded: () -> Unit = {}, onFrameAvailable: () -> Unit = {}, brightness: Float = 0f, saturation: Float = 1f, directRendering: Boolean = true,outputVisible:Boolean=true,onFrameUnavailable:()->Unit={},identity:String?=null,contrast:Float=1f,
    filterPreset:FilmFilterPreset=FilmFilterPreset.Original,filterIntensity:Float=0f,vignette:Float=0f,grain:Float=0f,
    shadows:Float=0f,midtones:Float=0f,highlights:Float=0f,clipEffect:FilmClipEffectFrame=FilmClipEffectFrame(), primaryPreview:Boolean=false, grading:PhotoColorGrading=PhotoColorGrading(), mixer:PhotoColorMixer=PhotoColorMixer()) {
    val host=LocalFilmVideoPreviewHost.current
    val owner=remember(identity) { Any() }
    val content:@Composable ()->Unit={ key(file.uri,directRendering) { FilmVideoPreviewContent(file,modifier,onPrepared,onStopped,onError,onEnded,onFrameAvailable,brightness,saturation,directRendering,outputVisible,onFrameUnavailable,owner,host!=null && identity!=null,contrast,filterPreset,filterIntensity,vignette,grain,shadows,midtones,highlights,clipEffect,grading,mixer,
        identity, host, primaryPreview) } }
    if(host!=null && identity!=null)host.Render(FilmVideoPreviewIdentity(identity,file.uri,directRendering),content,outputVisible) else content()
}

@Composable
private fun FilmVideoPreviewContent(file: ReferencedFile, modifier: Modifier, onPrepared: (MediaPlayer) -> Unit,
    onStopped: () -> Unit, onError: () -> Unit, onEnded: () -> Unit, onFrameAvailable: () -> Unit, brightness: Float, saturation: Float, directRendering: Boolean,outputVisible:Boolean,onFrameUnavailable:()->Unit,owner:Any,retainSurface:Boolean,contrast:Float,
    filterPreset:FilmFilterPreset,filterIntensity:Float,vignette:Float,grain:Float,
    shadows:Float,midtones:Float,highlights:Float,clipEffect:FilmClipEffectFrame, grading:PhotoColorGrading, mixer:PhotoColorMixer, clipIdentity: String?, host: FilmVideoPreviewHost?, primaryPreview: Boolean) {
    val player = remember(file.uri) { MediaPlayer() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val prepared by rememberUpdatedState(onPrepared)
    val currentOwner by rememberUpdatedState(owner)
    val stopped by rememberUpdatedState(onStopped)
    val failed by rememberUpdatedState(onError)
    val ended by rememberUpdatedState(onEnded)
    val frameAvailable by rememberUpdatedState(onFrameAvailable)
    val frameUnavailable by rememberUpdatedState(onFrameUnavailable)
    val diagnostics by rememberUpdatedState(LocalFilmPreviewDiagnostics.current)
    fun trace(action:String,detail:String="") { filmPreviewDiagnostic(diagnostics,file.name,action,detail) }
    val lastOutputRequest=remember(file.uri) { arrayOfNulls<Boolean>(1) }
    fun applyOutputVisibility(view:FilmColorTextureView) {
        if(lastOutputRequest[0]!=outputVisible) { trace("output-request",outputVisible.toString());lastOutputRequest[0]=outputVisible }
        view.setOutputVisible(outputVisible)
    }
    var surface by remember(file.uri) { mutableStateOf<Surface?>(null) }
    var sourceInitialized by remember(file.uri) { mutableStateOf(false) }
    var sourcePrepared by remember(file.uri) { mutableStateOf(false) }
    var hasFrame by remember(file.uri) { mutableStateOf(false) }
    val videoView=remember(file.uri) { arrayOfNulls<FilmColorTextureView>(1) }
    val retainedTexture=remember(file.uri) { arrayOfNulls<android.graphics.SurfaceTexture>(1) }
    val released=remember(file.uri) { booleanArrayOf(false) }
    val lastPreparedOwner=remember(file.uri) { arrayOfNulls<Any>(1) }
    fun deliverPrepared() {
        if(released[0] || !sourcePrepared || lastPreparedOwner[0]===currentOwner)return
        // 初回はNative通知から届け、再配置時は所有者のEffect順序を保って一度だけ渡す。
        lastPreparedOwner[0]=currentOwner
        trace("prepared-owner",System.identityHashCode(currentOwner).toString())
        if(hasFrame)frameAvailable()
        prepared(player)
    }
    LaunchedEffect(sourcePrepared,owner) { deliverPrepared() }
    AndroidView(modifier = modifier, factory = { context ->
        FilmColorTextureView(context).apply {
            onPreviewDiagnostic={ action -> trace(action,"view=${System.identityHashCode(this)}") }
            applyOutputVisibility(this)
            videoView[0]=this
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                private var firstUpdate=true
                override fun onSurfaceTextureAvailable(texture: android.graphics.SurfaceTexture, width: Int, height: Int) {
                    retainedTexture[0]?.let { retained ->
                        // 再配置中もデコーダーとGLのSurfaceを保ち、同じ出力Textureを再接続する。
                        if(texture!==retained)setSurfaceTexture(retained)
                        retainedTexture[0]=null
                        resizeVideoSurface(width,height)
                        trace("surface-reused","view=${System.identityHashCode(this@apply)}")
                        return
                    }
                    firstUpdate=true;trace("surface-available","${width}x$height")
                    openVideoSurface(texture,width,height,file.widthPixels,file.heightPixels,directRendering) { videoSurface ->
                    try {
                        surface?.release()
                        surface = videoSurface
                        player.setSurface(surface)
                        trace("surface-bound")
                        if (!sourceInitialized) {
                            sourceInitialized = true
                            player.setDataSource(context, file.uri)
                            player.setOnPreparedListener { sourcePrepared = true;trace("prepared");deliverPrepared() }
                            // 再生完了と画面停止を分け、停止中の末尾シークを再生要求として扱わない。
                            player.setOnCompletionListener { ended() }
                            player.setOnErrorListener { _, _, _ -> sourcePrepared = false; failed(); stopped(); true }
                            player.prepareAsync()
                        } else if (sourcePrepared) {
                            // Surfaceの再接続では素材を再設定せず、停止中の現在フレームだけを復元する。
                            player.seekTo(player.currentPosition.toLong(), MediaPlayer.SEEK_CLOSEST)
                        }
                    } catch (_: Exception) { failed() }
                    }
                }
                override fun onSurfaceTextureSizeChanged(texture: android.graphics.SurfaceTexture, width: Int, height: Int) { resizeVideoSurface(width,height) }
                override fun onSurfaceTextureUpdated(texture: android.graphics.SurfaceTexture) {
                    if(firstUpdate) { firstUpdate=false;trace("view-first-update") }
                    hasFrame=true;host?.registerClipTexture(clipIdentity, this@apply, hasFrame = true, primary = primaryPreview);frameAvailable()
                }
                override fun onSurfaceTextureDestroyed(texture: android.graphics.SurfaceTexture): Boolean {
                    host?.snapshotBeforeSurfaceDetach(clipIdentity, this@apply, hasFrame)
                    if(retainSurface && !released[0]) {
                        trace("surface-detached")
                        retainedTexture[0]=texture
                        return false
                    }
                    trace("surface-destroyed")
                    host?.onClipTextureDestroyed(clipIdentity, this@apply, primary = primaryPreview)
                    hasFrame=false;frameUnavailable()
                    runCatching { player.setSurface(null) }
                    closeVideoSurface()
                    surface?.release(); surface = null
                    return true
                }
            }
        }
    }, update = { view -> host?.registerClipTexture(clipIdentity, view, hasFrame = hasFrame, primary = primaryPreview);applyOutputVisibility(view);view.applyClipEffect(clipEffect);applyFilmPreviewColor(view,brightness,saturation,contrast,filterPreset,filterIntensity,vignette,grain,shadows,midtones,highlights,grading = grading, mixer = mixer) })
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { runCatching { if (player.isPlaying) player.pause() }; stopped() }
        }
        lifecycle.addObserver(observer)
        onDispose {
            trace("dispose")
            released[0]=true
            lifecycle.removeObserver(observer)
            runCatching { player.setSurface(null) }
            videoView[0]?.closeVideoSurface();videoView[0]=null
            player.setOnPreparedListener(null)
            player.setOnCompletionListener(null)
            player.setOnErrorListener(null)
            filmForgetPlaybackSpeed(player)
            player.release()
            surface?.release(); surface = null
            retainedTexture[0]?.release();retainedTexture[0]=null
        }
    }
}
