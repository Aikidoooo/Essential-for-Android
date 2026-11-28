package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FilmVideoPreviewLifecycleTest {
    @get:Rule val compose=createEmptyComposeRule()
    @Test fun changingSourceRecreatesNativeViewWithoutCallerKeys() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val (firstFile,first)=FilmEditFixture.video(context)
        val secondFile=java.io.File(context.cacheDir,"preview-change-${System.nanoTime()}.mp4")
        jp.essential.app.feature.files.FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=green:s=160x90:r=30","-t","1","-c:v","mpeg4","-y",secondFile.absolutePath))
        val second=first.copy(uri=android.net.Uri.fromFile(secondFile),name=secondFile.name,durationMillis=1000,widthPixels=160,heightPixels=90)
        var current by mutableStateOf(first)
        var preparedCount=0;var width=0;var failed=false;var frame=false
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmVideoPreview(current,Modifier.fillMaxSize(),onPrepared={ player ->
                    preparedCount++;width=player.videoWidth;player.setVolume(0f,0f);player.seekTo(100L,MediaPlayer.SEEK_CLOSEST)
                },onStopped={},onError={failed=true},onFrameAvailable={frame=true})
            } } }
            compose.waitUntil(8000) { preparedCount==1 && frame }
            compose.runOnIdle { frame=false;current=second }
            compose.waitUntil(8000) { preparedCount==2 && frame }
            compose.runOnIdle { assertFalse(failed);assertEquals(160,width) }
        } finally { scenario.close();firstFile.delete();secondFile.delete() }
    }
    @Test fun surfaceReattachmentKeepsPreparedPlayerAndPausedFrame() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val (source,file)=FilmEditFixture.video(context)
        var preparedCount=0;var failed=false;var seekCompleted=false
        var media:MediaPlayer?=null;var texture:TextureView?=null;var parent:ViewGroup?=null
        var oldSurface:SurfaceTexture?=null;var params:ViewGroup.LayoutParams?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun find(view:View):TextureView? {
            if(view is TextureView)return view
            if(view is ViewGroup)for(index in 0 until view.childCount)find(view.getChildAt(index))?.let { return it }
            return null
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmVideoPreview(file,Modifier.fillMaxSize(),onPrepared={ player ->
                    preparedCount++;media=player;player.setVolume(0f,0f)
                    player.setOnSeekCompleteListener { seekCompleted=true }
                    player.seekTo(1000L,MediaPlayer.SEEK_CLOSEST)
                },onStopped={},onError={failed=true})
            } } }
            compose.waitUntil(8000) { preparedCount==1 && seekCompleted }
            scenario.onActivity { activity ->
                texture=find(activity.window.decorView)!!;parent=texture!!.parent as ViewGroup
                oldSurface=texture!!.surfaceTexture;params=texture!!.layoutParams
                parent!!.removeView(texture)
                seekCompleted=false
            }
            compose.waitForIdle()
            scenario.onActivity { parent!!.addView(texture,params) }
            compose.waitUntil(8000) {
                var reattached=false
                scenario.onActivity { reattached=texture!!.isAvailable && texture!!.surfaceTexture!==oldSurface && seekCompleted }
                reattached
            }
            compose.runOnIdle {
                assertFalse(failed);assertEquals(1,preparedCount)
                assertFalse(media!!.isPlaying);assertTrue(kotlin.math.abs(media!!.currentPosition-1000)<150)
            }
        } finally { scenario.close();source.delete() }
    }
}
