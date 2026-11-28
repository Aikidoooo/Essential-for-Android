package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class FilmPreviewGlLifecycleTest {
    @get:Rule val compose=createEmptyComposeRule()

    @Test fun twoVideoSurfacesCanRecreateSeekAndReleaseWithoutFallbackOrThreadGrowth() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val (source,file)=FilmEditFixture.video(context)
        fun workers()=Thread.getAllStackTraces().keys.count { it.isAlive && it.name=="FilmPreviewGL" }
        val initialWorkers=workers()
        val visible=mutableStateOf(false)
        val second=mutableStateOf(false)
        val frames=AtomicInteger()
        var player:MediaPlayer?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun views(view:View):List<FilmColorTextureView> = when(view) {
            is FilmColorTextureView -> listOf(view)
            is ViewGroup -> (0 until view.childCount).flatMap { views(view.getChildAt(it)) }
            else -> emptyList()
        }
        try {
            scenario.onActivity { activity -> activity.setContent {
                if(visible.value)FilmVideoPreview(file,Modifier.size(200.dp,112.5.dp),
                    onPrepared={player=it;it.seekTo(500L,MediaPlayer.SEEK_CLOSEST)},onStopped={},onError={error("基底映像の準備失敗")},
                    onFrameAvailable={frames.incrementAndGet()},brightness=.3f,saturation=1.5f)
                if(second.value)FilmVideoPreview(file,Modifier.size(100.dp,56.25.dp),
                    onPrepared={it.seekTo(500L,MediaPlayer.SEEK_CLOSEST)},onStopped={},onError={error("追加映像の準備失敗")},brightness=-.3f,saturation=.5f)
            } }
            repeat(4) {
                val before=frames.get()
                compose.runOnIdle { visible.value=true;second.value=true }
                compose.waitUntil(10000) { frames.get()>before }
                scenario.onActivity { activity ->
                    val textures=views(activity.window.decorView)
                    assertEquals(2,textures.size)
                    assertTrue(textures.all { it.usesDirectRendering })
                }
                // 一方だけを解放しても、残るDisplayとデコーダーを壊さない。
                compose.runOnIdle { second.value=false }
                compose.waitForIdle()
                val old=frames.get()
                scenario.onActivity { player!!.seekTo(1500L,MediaPlayer.SEEK_CLOSEST) }
                compose.waitUntil(10000) { frames.get()>old }
                compose.runOnIdle { visible.value=false }
                compose.waitUntil(10000) { workers()==initialWorkers }
            }
            // 非同期Surface準備中の取消も、遅れたcallbackで再生機を復活させない。
            repeat(3) {
                compose.runOnIdle { visible.value=true }
                compose.runOnIdle { visible.value=false }
            }
            compose.waitUntil(10000) { workers()==initialWorkers }
        } finally { scenario.close();source.delete() }
    }
}
