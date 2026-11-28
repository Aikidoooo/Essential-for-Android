package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** 通常の時計と実際のアクセシビリティ操作で、短い素材の再生要求を検証する。 */
class FilmPlaybackCompletionIntegrationTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun awaitCondition(message:String,condition:()->Boolean) {
        val limit=SystemClock.uptimeMillis()+15000
        while(!condition()) { check(SystemClock.uptimeMillis()<limit) { message };SystemClock.sleep(16) }
    }
    private fun source(color:String="0x60a0d0"):Pair<File,ReferencedFile> {
        val file=File.createTempFile("film-completion-",".mp4",context.cacheDir)
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=$color:s=160x90:r=30","-t","0.6","-c:v","mpeg4","-q:v","1","-y",file.absolutePath))
        return file to ReferencedFile(Uri.fromFile(file),file.name,"video/mp4",ReferencedMediaType.Video,file.length(),600,30f,160,90)
    }
    private fun node(node:AccessibilityNodeInfo?,description:String):AccessibilityNodeInfo? {
        if(node==null)return null
        if(node.contentDescription?.toString()==description && node.isEnabled)return node
        for(index in 0 until node.childCount)node(node.getChild(index),description)?.let { return it }
        return null
    }
    private fun click(description:String) {
        awaitCondition("操作待ち: $description") {
            val target=node(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow,description)
            target?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true
        }
    }
    private fun saveTrace(name:String,events:Collection<FilmPreviewDiagnostic>) {
        val result=org.json.JSONArray()
        events.forEach { event -> result.put(org.json.JSONObject().put("nanos",event.nanos).put("file",event.fileName).put("action",event.action).put("detail",event.detail)) }
        File(context.getExternalFilesDir(null),name).writeText(result.toString(2))
    }

    @Test fun pausedEndSeekDoesNotFinishAndReplayCompletesOnceAtExactEnd() {
        val (input,file)=source();val original=input.readBytes()
        val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>()
        val finishes=AtomicInteger();val position=AtomicLong()
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                CompositionLocalProvider(LocalFilmPreviewDiagnostics provides { events.add(it);Unit }) {
                    FilmEditWorkspace(file,FastEditSettings(volume=0f),false,null,{}, {}, {}, {}, {},timelineAssets=FilmTimelineAssets(),
                        onPositionChange={position.set(it)},onPlaybackEnd={finishes.incrementAndGet()})
                }
            } } }
            awaitCondition("最初のフレーム") { events.any { it.action=="view-first-update" } }
            click("範囲の末尾へ")
            awaitCondition("停止中の末尾シーク") { events.any { it.action=="main-seek-complete" && it.detail=="600" } }
            SystemClock.sleep(200)
            assertEquals(0,finishes.get());assertEquals(600L,position.get())
            click("再生")
            awaitCondition("短い素材の終了") { finishes.get()==1 && position.get()==600L }
            SystemClock.sleep(200)
            assertEquals(1,finishes.get())
            assertEquals(1,events.count { it.action=="playback-finished" })
            assertArrayEquals(original,input.readBytes())
        } finally { saveTrace("film-completion-single.json",events);scenario.close();input.delete() }
    }

    @Test fun shortProjectAdvancesEachClipOnceAndEndsAtSequenceEnd() {
        val (input,file)=source();val original=input.readBytes()
        val clips=List(3) { index -> FilmClip(file,FastEditSettings(volume=0f),transition=if(index<2)FilmTransition.Dissolve else FilmTransition.Cut,transitionMillis=250) }
        val project=FilmProject(clips)
        val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>();val selections=ConcurrentLinkedQueue<String>()
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                CompositionLocalProvider(LocalFilmPreviewDiagnostics provides { events.add(it);Unit }) {
                    FilmProjectWorkspace(file,{},project) { value -> if(selections.lastOrNull()!=value.selectedId)selections.add(value.selectedId) }
                }
            } } }
            click("再生")
            awaitCondition("短い3素材の引継ぎ") { events.count { it.action=="clip-completed" }>=3 }
            awaitCondition("シーケンス末尾の時計") { events.any { it.action=="project-position" && it.detail==project.durationMillis.toString() } }
            SystemClock.sleep(200)
            assertEquals(clips.map { it.id },selections.toList())
            assertEquals(clips.map { it.id },events.filter { it.action=="clip-completed" }.map { it.detail })
            val firstPlaying=events.first { it.action=="project-playing" && it.detail=="true" }.nanos
            val finalCompletion=events.last { it.action=="clip-completed" }.nanos
            assertFalse("自動引継ぎがプロジェクトを一時停止しました",events.any {
                it.action=="project-playing" && it.detail=="false" && it.nanos in firstPlaying until finalCompletion
            })
            val positions=events.filter { it.action=="project-position" }.map { it.detail.toLong() }
            assertTrue("再生時計が後退しました: $positions",positions.zipWithNext().all { (first,second)->second>=first })
            assertEquals(project.durationMillis,positions.last())
            assertEquals("同じ素材の再生機を再利用できませんでした",2,events.count { it.action=="prepared" })
            assertEquals("移動の際にデコーダーSurfaceを再接続しました",2,events.count { it.action=="surface-bound" })
            assertTrue("接続相手の出力Textureを引き継げませんでした",events.count { it.action=="surface-reused" }>=2)
            assertArrayEquals(original,input.readBytes())
        } finally { saveTrace("film-completion-project.json",events);scenario.close();input.delete() }
    }

    @Test fun retainedPlayRequestCannotResumeLayerWhileActivityIsStopped() {
        val (input,file)=source()
        val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>();val position=mutableLongStateOf(0L)
        val project=FilmProject(listOf(FilmClip(file)),visuals=listOf(FilmVisualLayer(file,settings=FastEditSettings(volume=0f))))
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                CompositionLocalProvider(LocalFilmPreviewDiagnostics provides { events.add(it);Unit }) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) { FilmOverlayPreview(project,position.longValue,true,Modifier.size(320.dp,180.dp)) }
                }
            } }
            awaitCondition("レイヤーの再生開始") { events.any { it.action=="layer-playback-started" } }
            scenario.moveToState(Lifecycle.State.CREATED)
            val stoppedAt=android.os.SystemClock.elapsedRealtimeNanos()
            scenario.onActivity { position.longValue=250 }
            SystemClock.sleep(300)
            assertFalse(events.any { it.action=="layer-playback-started" && it.nanos>stoppedAt })
            scenario.moveToState(Lifecycle.State.RESUMED)
            awaitCondition("復帰後の明示的な再生要求") { events.any { it.action=="layer-playback-started" && it.nanos>stoppedAt } }
        } finally { saveTrace("film-completion-lifecycle.json",events);scenario.close();input.delete() }
    }

    @Test fun stoppingProjectDuringAutomaticHandoffCancelsResumeRequest() {
        val (input,file)=source()
        val project=FilmProject(listOf(FilmClip(file,FastEditSettings(volume=0f)),FilmClip(file,FastEditSettings(volume=0f))))
        val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>()
        val stoppedAt=AtomicLong()
        val stopScheduled=java.util.concurrent.atomic.AtomicBoolean()
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                CompositionLocalProvider(LocalFilmPreviewDiagnostics provides { event ->
                    events.add(event)
                    if(event.action=="clip-completed" && stopScheduled.compareAndSet(false,true)) {
                        // UIのアイドル待ちで短い次素材まで終了しないよう、切替直後に停止イベントを届ける。
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            (activity.lifecycle as androidx.lifecycle.LifecycleRegistry).currentState=Lifecycle.State.CREATED
                            stoppedAt.set(SystemClock.elapsedRealtimeNanos())
                        }
                    }
                    Unit
                }) { FilmProjectWorkspace(file,{},project) }
            } } }
            click("再生")
            awaitCondition("自動引継ぎ直後の停止") { stoppedAt.get()>0 }
            SystemClock.sleep(200)
            assertFalse(events.any { it.nanos>stoppedAt.get() && it.action=="playback-started" })
            scenario.onActivity { (it.lifecycle as androidx.lifecycle.LifecycleRegistry).currentState=Lifecycle.State.RESUMED }
            awaitCondition("親の停止要求を反映") { events.any { it.nanos>stoppedAt.get() && it.action=="project-playing" && it.detail=="false" } }
            SystemClock.sleep(700)
            assertFalse("画面復帰だけで自動再生を再開しました",events.any { it.nanos>stoppedAt.get() && it.action=="playback-started" })
            assertEquals(1,events.count { it.action=="clip-completed" })
        } finally { scenario.close();saveTrace("film-completion-handoff-stop.json",events);input.delete() }
    }

    @Test fun eightShortClipsFinishInOrderWithBoundedPlayersAndReleaseAllRenderers() {
        val (input,file)=source();val original=input.readBytes()
        val clips=List(8) { index -> FilmClip(file,FastEditSettings(end=.5f,speed=2f,volume=0f),
            transition=if(index%2==0)FilmTransition.Cut else FilmTransition.Dissolve,transitionMillis=100) }
        val project=FilmProject(clips)
        val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>()
        val renderThreads=java.util.concurrent.ConcurrentHashMap.newKeySet<Thread>()
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                CompositionLocalProvider(LocalFilmPreviewDiagnostics provides {
                    events.add(it);if(it.action.startsWith("gl-"))renderThreads.add(Thread.currentThread());Unit
                }) { FilmProjectWorkspace(file,{},project) }
            } } }
            click("再生")
            awaitCondition("150ms素材8本の再生完了") { events.count { it.action=="clip-completed" }==clips.size }
            awaitCondition("短素材列の最終時計") { events.any { it.action=="project-position" && it.detail==project.durationMillis.toString() } }
            assertEquals(clips.map { it.id },events.filter { it.action=="clip-completed" }.map { it.detail })
            val positions=events.filter { it.action=="project-position" }.map { it.detail.toLong() }
            assertTrue("短素材列の時計が後退しました: $positions",positions.zipWithNext().all { (first,second)->second>=first })
            assertEquals(2,events.count { it.action=="prepared" })
            assertEquals(2,events.count { it.action=="surface-bound" })
            var live=0;var maximum=0
            assertEquals("同じ2倍速を繰り返し再設定しました",2,events.count { it.action=="playback-speed-applied" })
            assertEquals("自動切替で停止信号を追加しました",1,events.count { it.action=="pause-command" })
            assertEquals("準備通知は主映像8回と先行準備7回です",15,events.count { it.action=="prepared-owner" })
            events.forEach { event ->
                if(event.action=="surface-bound") { live++;maximum=maxOf(maximum,live) }
                if(event.action=="dispose")live--
            }
            // 移動と破棄が重なる一時的な旧表示も含め、素材数に比例して再生機を増やさない。
            assertTrue("同時接続プレイヤー数=$maximum",maximum<=3)
            assertArrayEquals(original,input.readBytes())
        } finally {
            scenario.close();saveTrace("film-completion-short-eight.json",events);input.delete()
        }
        awaitCondition("短素材列のGLスレッド解放") { renderThreads.isNotEmpty() && renderThreads.none { it.isAlive } }
        assertEquals(2,events.count { it.action=="dispose" })
    }

    @Test fun promotedTextureKeepsIncomingPixelsAndReleasesItsRenderer()=verifyPromotion(FilmTransition.Dissolve)
    @Test fun cutPromotesPreparedTextureAndReleasesItsRenderer()=verifyPromotion(FilmTransition.Cut)

    @Test fun repeatedSourceReusesTwoDecodersButSeeksTheThirdClipToItsOwnColor() {
        val input=File.createTempFile("film-slot-colors-",".mp4",context.cacheDir)
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=red:s=160x90:r=30:d=0.2",
            "-f","lavfi","-i","color=c=green:s=160x90:r=30:d=0.2","-f","lavfi","-i","color=c=blue:s=160x90:r=30:d=0.2",
            "-filter_complex","[0:v][1:v][2:v]concat=n=3:v=1:a=0[v]","-map","[v]","-c:v","mpeg4","-y",input.absolutePath))
        val original=input.readBytes()
        val file=ReferencedFile(Uri.fromFile(input),input.name,"video/mp4",ReferencedMediaType.Video,input.length(),600,30f,160,90)
        val clips=List(3) { index -> FilmClip(file,FastEditSettings(start=index/3f,end=(index+1)/3f,volume=0f,speed=listOf(.5f,1.5f,.75f)[index]),
            transition=if(index==1)FilmTransition.Dissolve else FilmTransition.Cut,transitionMillis=100) }
        val project=FilmProject(clips);val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>()
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        fun textures(view:android.view.View):List<FilmColorTextureView> = when(view) {
            is FilmColorTextureView -> listOf(view)
            is android.view.ViewGroup -> (0 until view.childCount).flatMap { textures(view.getChildAt(it)) }
            else -> emptyList()
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                CompositionLocalProvider(LocalFilmPreviewDiagnostics provides { events.add(it);Unit }) { FilmProjectWorkspace(file,{},project) }
            } } }
            click("再生")
            awaitCondition("異なる素材時刻の3本の終了") { events.count { it.action=="clip-completed" }==3 }
            val displayedPixel=AtomicInteger(-1)
            awaitCondition("3本目の青フレームが表示されません") {
                scenario.onActivity { activity ->
                    // 遷移の後片付けが遅れると複数のテクスチャが一時的に残る。
                    // 1枚に固定せず、青に到達した面があればその画素を採用する。
                    val bitmaps=textures(activity.window.decorView).mapNotNull { it.bitmap }
                    val pixels=bitmaps.map { it.getPixel(it.width/2,it.height/2) }
                    bitmaps.forEach { it.recycle() }
                    displayedPixel.set(pixels.firstOrNull { pixel ->
                        android.graphics.Color.red(pixel)<=8 && android.graphics.Color.green(pixel)<=8 &&
                            android.graphics.Color.blue(pixel)>=247
                    } ?: pixels.firstOrNull() ?: -1)
                }
                val pixel=displayedPixel.get()
                pixel!=-1 && android.graphics.Color.red(pixel)<=8 &&
                    android.graphics.Color.green(pixel)<=8 && android.graphics.Color.blue(pixel)>=247
            }
            val pixel=displayedPixel.get()
            assertTrue("3本目に1本目の赤画像が残っています",android.graphics.Color.red(pixel)<=8)
            assertTrue("3本目の素材時刻が青ではありません",android.graphics.Color.blue(pixel)>=247)
            assertTrue(android.graphics.Color.green(pixel)<=8)
            assertEquals(clips.map { it.id },events.filter { it.action=="clip-completed" }.map { it.detail })
            assertEquals(2,events.count { it.action=="prepared" })
            assertEquals(2,events.count { it.action=="surface-bound" })
            assertArrayEquals(original,input.readBytes())
        } finally { scenario.close();saveTrace("film-completion-slot-colors.json",events);input.delete() }
        assertEquals(2,events.count { it.action=="dispose" })
        assertEquals(listOf("0.5","1.5","0.75"),events.filter { it.action=="playback-speed-applied" }.map { it.detail })
    }

    private fun verifyPromotion(type:FilmTransition) {
        val (firstInput,first)=source();val (secondInput,second)=source("0xd06080")
        val originals=listOf(firstInput.readBytes(),secondInput.readBytes())
        val clips=listOf(FilmClip(first,FastEditSettings(volume=0f),transition=type,transitionMillis=250),FilmClip(second,FastEditSettings(volume=0f)))
        val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>()
        val renderThreads=java.util.concurrent.ConcurrentHashMap.newKeySet<Thread>()
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        fun views(view:android.view.View):List<FilmColorTextureView> = when(view) {
            is FilmColorTextureView -> listOf(view)
            is android.view.ViewGroup -> (0 until view.childCount).flatMap { views(view.getChildAt(it)) }
            else -> emptyList()
        }
        var promoted:FilmColorTextureView?=null
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                CompositionLocalProvider(LocalFilmPreviewDiagnostics provides {
                    events.add(it);if(it.action.startsWith("gl-"))renderThreads.add(Thread.currentThread());Unit
                }) { FilmProjectWorkspace(first,{},FilmProject(clips)) }
            } } }
            awaitCondition("次素材の初回画像") { events.count { it.action=="view-first-update" }==2 }
            click("再生")
            awaitCondition("次素材への昇格") { events.any { it.action=="surface-reused" } && events.any { it.action=="clip-completed" && it.detail==clips[0].id } }
            scenario.onActivity { activity ->
                promoted=views(activity.window.decorView).single()
                val bitmap=checkNotNull(promoted!!.bitmap)
                val pixel=bitmap.getPixel(bitmap.width/2,bitmap.height/2)
                bitmap.recycle()
                assertTrue("引継ぎ後の赤成分",kotlin.math.abs(android.graphics.Color.red(pixel)-208)<=8)
                assertTrue("引継ぎ後の緑成分",kotlin.math.abs(android.graphics.Color.green(pixel)-96)<=8)
                assertTrue("引継ぎ後の青成分",kotlin.math.abs(android.graphics.Color.blue(pixel)-128)<=8)
            }
            assertEquals(2,events.count { it.action=="prepared" })
            assertEquals(2,events.count { it.action=="gl-first-input" })
            assertArrayEquals(originals[0],firstInput.readBytes());assertArrayEquals(originals[1],secondInput.readBytes())
        } finally {
            scenario.close()
            saveTrace("film-completion-promotion-${type.name}.json",events)
            firstInput.delete();secondInput.delete()
        }
        awaitCondition("移動したViewの解放") { promoted?.isAttachedToWindow==false }
        awaitCondition("移動したGLスレッドの解放") { renderThreads.isNotEmpty() && renderThreads.none { it.isAlive } }
        assertEquals(2,events.count { it.action=="dispose" })
    }
}
