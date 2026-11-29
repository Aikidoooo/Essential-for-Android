package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** サブコンポジション間の移動は保持し、除去した項目はホストからも解放する。 */
class FilmVideoPreviewHostTest {
    @Test fun movingPreservesRememberedStateWhileReplacedAndRemovedEntriesArePruned() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val pane=mutableIntStateOf(0);val identity=mutableIntStateOf(0);val shown=mutableStateOf(true)
        val hostRef=AtomicReference<FilmVideoPreviewHost>()
        val tokenRef=AtomicReference<Any>();val displayed=AtomicInteger(-1);val displayedPane=AtomicInteger(-1)
        val created=AtomicInteger();val disposed=AtomicInteger()
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        fun awaitCondition(message:String,condition:()->Boolean) {
            val limit=SystemClock.uptimeMillis()+10000
            while(!condition()) { check(SystemClock.uptimeMillis()<limit) { message };SystemClock.sleep(16) }
        }
        fun cachedCount():Int { var count=-1;scenario.onActivity { count=hostRef.get().cachedCount };return count }
        try {
            scenario.onActivity { activity -> activity.setContent {
                val scope=rememberCoroutineScope();val host=remember(scope) { FilmVideoPreviewHost(scope) }
                SideEffect { hostRef.set(host) }
                val id=identity.intValue;val currentPane=pane.intValue;val visible=shown.value
                val content:@Composable ()->Unit={
                    val token=remember { Any() }
                    SideEffect { tokenRef.set(token);displayed.set(id);displayedPane.set(currentPane) }
                    DisposableEffect(Unit) { created.incrementAndGet();onDispose { disposed.incrementAndGet() } }
                    Text("検証")
                }
                Row {
                    Box(Modifier.size(100.dp)) { if(visible && currentPane==0)host.Render(id,content) }
                    Box(Modifier.size(100.dp)) { if(visible && currentPane==1)host.Render(id,content) }
                }
            } }
            awaitCondition("初回の移動項目") { displayed.get()==0 }
            val original=tokenRef.get()
            repeat(4) { index ->
                val next=(index+1)%2
                scenario.onActivity { pane.intValue=next }
                awaitCondition("移動先の参加") { displayedPane.get()==next }
                assertSame(original,tokenRef.get())
                assertEquals(1,created.get());assertEquals(0,disposed.get());assertEquals(1,cachedCount())
            }
            for(id in 1..20) {
                scenario.onActivity { identity.intValue=id }
                awaitCondition("置換した項目の解放: $id") { displayed.get()==id && cachedCount()==1 }
                assertEquals(id+1,created.get());assertEquals(id,disposed.get())
            }
            scenario.onActivity { shown.value=false }
            awaitCondition("全項目の解放") { cachedCount()==0 }
            assertEquals(created.get(),disposed.get())
        } finally { scenario.close() }
    }

    @Test fun holdTransitionFrameUsesFallbackAndStaysScopedToTargetClip() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hostRef = AtomicReference<FilmVideoPreviewHost>()
        val scenario = ActivityScenario.launch<ComponentActivity>(Intent(context, ComponentActivity::class.java))
        val fallback = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
        val recycled = android.graphics.Bitmap.createBitmap(20, 20, android.graphics.Bitmap.Config.ARGB_8888).apply { recycle() }
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    val scope = rememberCoroutineScope()
                    val host = remember(scope) { FilmVideoPreviewHost(scope) }
                    SideEffect { hostRef.set(host) }
                }
            }
            scenario.onActivity {
                val host = hostRef.get()
                host.holdTransitionFrameFor("clip-b", outgoingClipId = "clip-a", fallbackThumbnail = fallback)
                assertEquals(16, host.heldFrameFor("clip-b")?.width)
                assertNull(host.heldFrameFor("clip-other"))

                // 別クリップのクリア要求や recycle 済みフォールバックでは保持中フレームが失われない
                host.clearHeldFrame("clip-other")
                assertEquals(16, host.heldFrameFor("clip-b")?.width)
                host.holdTransitionFrameFor("clip-b", outgoingClipId = "clip-a", fallbackThumbnail = recycled)
                assertEquals(16, host.heldFrameFor("clip-b")?.width)

                host.clearHeldFrame("clip-b")
                assertNull(host.heldFrameFor("clip-b"))
            }
        } finally {
            fallback.recycle()
            scenario.close()
        }
    }
}
