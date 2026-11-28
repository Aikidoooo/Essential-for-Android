package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.SystemClock
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.setContent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs

/** 試験用のCompose時計を入れず、実際のChoreographerとMediaPlayerで再生する。 */
class FilmTransitionPlaybackTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun awaitCondition(message:String,condition:()->Boolean) {
        val limit=SystemClock.uptimeMillis()+10000
        while(!condition()) {
            check(SystemClock.uptimeMillis()<limit) { message }
            SystemClock.sleep(16)
        }
    }
    private fun difference(first:Int,second:Int)=maxOf(abs(Color.red(first)-Color.red(second)),abs(Color.green(first)-Color.green(second)),abs(Color.blue(first)-Color.blue(second)))

    private class Samples {
        var count=0;var maximum=-1;val bands=mutableSetOf<Int>()
        var worst:android.graphics.Bitmap?=null;var reference=0
    }

    private fun captureViewport(window:Window,area:Rect,handler:Handler,method:String,screenOffset:IntArray):android.graphics.Bitmap {
        val rect=android.graphics.Rect(area.left.toInt(),area.top.toInt(),area.right.toInt(),area.bottom.toInt())
        if(method=="display") {
            val screen=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { return android.graphics.Bitmap.createBitmap(screen,rect.left+screenOffset[0],rect.top+screenOffset[1],rect.width(),rect.height()) }
            finally { screen.recycle() }
        }
        val result=android.graphics.Bitmap.createBitmap(rect.width(),rect.height(),android.graphics.Bitmap.Config.ARGB_8888)
        val completed=java.util.concurrent.CountDownLatch(1);val status=AtomicInteger(-1)
        android.view.PixelCopy.request(window,rect,result,{ value -> status.set(value);completed.countDown() },handler)
        check(completed.await(3,java.util.concurrent.TimeUnit.SECONDS)) { "Window領域の取得待ち" }
        check(status.get()==android.view.PixelCopy.SUCCESS) { "Window領域の取得失敗: ${status.get()}" }
        return result
    }

    private fun textureViews(view:android.view.View):List<android.view.TextureView> = when(view) {
        is android.view.TextureView -> listOf(view)
        is android.view.ViewGroup -> (0 until view.childCount).flatMap { textureViews(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun preparedSurfaceStaysInvisibleReusesAcrossBoundaryAndReleasesOnCancel() {
        val (source,file)=FilmEditFixture.video(context)
        val first=FilmClip(file,FastEditSettings(volume=0f),transition=FilmTransition.Dissolve,transitionMillis=500)
        val second=FilmClip(file,FastEditSettings(volume=0f))
        val original=FilmProject(listOf(first,second))
        val project=mutableStateOf(original);val cursor=mutableLongStateOf(0L)
        val events=ConcurrentLinkedQueue<FilmPreviewDiagnostic>()
        val renderThreads=java.util.concurrent.ConcurrentHashMap.newKeySet<Thread>()
        val sink:(FilmPreviewDiagnostic)->Unit={ event ->
            events.add(event)
            if(event.action.startsWith("gl-"))renderThreads.add(Thread.currentThread())
        }
        val area=AtomicReference<Rect?>(null)
        val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { CompositionLocalProvider(LocalFilmPreviewDiagnostics provides sink) {
                Box(Modifier.fillMaxSize().safeDrawingPadding(),contentAlignment=Alignment.Center) {
                    Box(Modifier.size(320.dp,180.dp).background(androidx.compose.ui.graphics.Color(0xFF112233)).onGloballyPositioned { area.set(it.boundsInWindow()) }) {
                        FilmOverlayPreview(project.value,cursor.longValue,false,Modifier.fillMaxSize())
                    }
                }
            } } }
            awaitCondition("先行準備の初回更新") { events.any { it.action=="view-first-update" } && area.get()!=null }
            var saved:android.view.TextureView?=null
            scenario.onActivity { saved=textureViews(it.window.decorView).single() }
            val surface=saved!!.surfaceTexture
            val shot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try {
                val bounds=area.get()!!
                assertTrue("先行準備の映像が見えています",difference(Color.rgb(17,34,51),shot.getPixel(bounds.center.x.toInt(),bounds.center.y.toInt()))<=1)
            } finally { shot.recycle() }
            scenario.onActivity { cursor.longValue=original.offsetOf(second.id)+100 }
            awaitCondition("接続内の停止シーク") { events.any { it.action=="seek-complete" && it.detail=="100" } }
            scenario.onActivity { activity ->
                assertSame(saved,textureViews(activity.window.decorView).single())
                assertSame(surface,saved!!.surfaceTexture)
                cursor.longValue=0
            }
            awaitCondition("先行準備へ戻るシーク") { events.count { it.action=="seek-complete" && it.detail=="0" }>=2 }
            scenario.onActivity { project.value=original.copy(clips=listOf(first.copy(transition=FilmTransition.Cut))) }
            awaitCondition("取消後のView解放") {
                var released=false
                scenario.onActivity { released=textureViews(it.window.decorView).isEmpty() && !saved!!.isAttachedToWindow }
                released
            }
            awaitCondition("取消後のGLスレッド解放") { renderThreads.isNotEmpty() && renderThreads.none { it.isAlive } }
            assertTrue(events.any { it.action=="dispose" })
        } finally { scenario.close();source.delete() }
    }

    @Test fun preparationKeepsOnlyTheSelectedNextClipAndReversesWithoutChangingProject() {
        val file=ReferencedFile(Uri.parse("file:///unused.mp4"),"検証","video/mp4",ReferencedMediaType.Video,0,3000,30f,160,90)
        val left=FilmClip(file,transition=FilmTransition.Dissolve,transitionMillis=1000)
        val project=FilmProject(listOf(left,FilmClip(file)))
        assertNull(filmPreviewTransitionFrame(project,-1))
        assertEquals(0f,filmPreviewTransitionFrame(project,0)!!.progress,0f)
        assertEquals(0f,filmPreviewTransitionFrame(project,1499)!!.progress,0f)
        assertEquals(0f,filmPreviewTransitionFrame(project,1500)!!.progress,0f)
        assertEquals(0f,filmPreviewTransitionFrame(project,1999)!!.progress,0f)
        assertEquals(.5f,filmPreviewTransitionFrame(project,2500)!!.progress,0f)
        assertNull(filmPreviewTransitionFrame(project,3000))
        assertNull(filmPreviewTransitionFrame(project,-1))
        val cut=project.copy(clips=listOf(left.copy(transition=FilmTransition.Cut),project.clips[1]))
        assertEquals(FilmTransition.Cut,filmPreviewTransitionFrame(cut,1999)!!.type)
        assertEquals(0f,filmPreviewTransitionFrame(cut,2999)!!.progress,0f)
        assertNull(filmTransitionFrame(cut,2999))
        assertNull(filmPreviewTransitionFrame(project.copy(selectedId=project.clips[1].id),1500))
        assertEquals(2,project.clips.size)
    }

    @Test fun playingDissolveMatchesExport()=comparePlayback(FilmTransition.Dissolve)
    @Test fun playingFadeBlackMatchesExport()=comparePlayback(FilmTransition.FadeBlack)
    @Test fun playingSlideLeftMatchesExport()=comparePlayback(FilmTransition.SlideLeft)

    private fun comparePlayback(selectedType:FilmTransition)=runBlocking<Unit> {
        val temporary=mutableListOf<File>()
        fun source(color:String):ReferencedFile {
            val file=File.createTempFile("film-live-boundary-",".mp4",context.cacheDir).also { temporary+=it }
            FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=$color:s=160x90:r=30","-t","3","-c:v","mpeg4","-q:v","1","-y",file.absolutePath))
            return ReferencedFile(Uri.fromFile(file),file.name,"video/mp4",ReferencedMediaType.Video,file.length(),3000,30f,160,90)
        }
        val a=source("0x202020");val b=source("0xd08040")
        val originals=listOf(a,b).map { File(it.uri.path!!).readBytes() }
        val rows=mutableListOf("transition,method,submitted_before_ms,submitted_after_ms,capture_ms,valid,max_error,reference,preview")
        try {
            for(type in listOf(selectedType)) {
                val left=FilmClip(a,FastEditSettings(brightness=.1f,saturation=1.2f,volume=0f),transition=type,transitionMillis=1000)
                val right=FilmClip(b,FastEditSettings(start=.1f,end=.9f,brightness=.05f,saturation=.8f,volume=0f))
                val project=FilmProject(listOf(left,right))
                val output=FilmProjectEngine(context).render(project).also { temporary+=it }
                val reader=MediaMetadataRetriever();reader.setDataSource(output.absolutePath)
                // 採取中の参照デコード負荷を避け、接続内の30フレームを先に読む。
                val references=try { (0 until 30).map { index ->
                    val frame=reader.getFrameAtTime(2000000L+index*1000000L/30,MediaMetadataRetriever.OPTION_CLOSEST)!!
                    try { listOf(.1f,.5f,.9f).map { frame.getPixel((frame.width*it).toInt(),(frame.height*.3f).toInt()) } }
                    finally { frame.recycle() }
                } } finally { reader.release() }
                val cursor=mutableLongStateOf(1000L);val playing=mutableStateOf(false)
                var player:MediaPlayer?=null
                val ready=AtomicBoolean(false);val ended=AtomicBoolean(false)
                val submitted=AtomicLong(1000L);val bounds=AtomicReference<Rect?>(null)
                val traceEvents=ConcurrentLinkedQueue<FilmPreviewDiagnostic>()
                val traceSink:(FilmPreviewDiagnostic)->Unit={ traceEvents.add(it);Unit }
                val samples=linkedMapOf("window" to Samples(),"display" to Samples())
                var window:Window?=null;val screenOffset=IntArray(2)
                val scenario=ActivityScenario.launch<ComponentActivity>(Intent(context,ComponentActivity::class.java))
                val frameDurations=ConcurrentLinkedQueue<Long>();val droppedReports=AtomicInteger()
                val metricsThread=HandlerThread("FilmTransitionMetrics").apply { start() }
                val metricsListener=Window.OnFrameMetricsAvailableListener { _,metrics,dropped ->
                    val duration=metrics.getMetric(FrameMetrics.TOTAL_DURATION)
                    if(duration>=0)frameDurations.add(duration)
                    droppedReports.addAndGet(dropped)
                }
                try {
                    scenario.onActivity { activity -> activity.setContent { CompositionLocalProvider(LocalFilmPreviewDiagnostics provides traceSink) { EssentialTheme(darkTheme=true) {
                        val boundary=filmTransitionFrame(project,cursor.longValue)
                        val visibility=remember { FilmPreviewVisibility() }
                        val carrierAlpha=visibility.carrierAlpha(boundary?.baseAlpha(false) ?: 1f)
                        SideEffect { submitted.set(cursor.longValue);filmPreviewDiagnostic(traceSink,"clock","submitted",cursor.longValue.toString()) }
                        LaunchedEffect(playing.value) {
                            while(playing.value) {
                                cursor.longValue=player?.currentPosition?.toLong() ?: cursor.longValue
                                withFrameNanos { }
                            }
                        }
                        Box(Modifier.fillMaxSize().safeDrawingPadding(),contentAlignment=Alignment.Center) {
                            Box(Modifier.size(320.dp,180.dp).clipToBounds().background(androidx.compose.ui.graphics.Color.Black)
                                .onGloballyPositioned { bounds.set(it.boundsInWindow()) }) {
                                FilmVideoPreview(a,Modifier.fillMaxSize().graphicsLayer {
                                    alpha=carrierAlpha
                                    translationX=if(boundary?.type==FilmTransition.SlideLeft)-boundary.progress*size.width else 0f
                                },onPrepared={ media ->
                                    player=media;media.setVolume(0f,0f);media.setOnSeekCompleteListener { ready.set(true) }
                                    // エミュレーターの描画負荷で採取が遷移区間を飛ばさないよう、再生だけ半速にする。
                                    // 比較する動画時刻と参照フレームは変えない。
                                    runCatching { media.playbackParams=media.playbackParams.setSpeed(.5f) }
                                    media.seekTo(1000,MediaPlayer.SEEK_CLOSEST)
                                },onStopped={},onEnded={ended.set(true)},onError={error("基底動画の準備失敗")},brightness=left.settings.brightness,saturation=left.settings.saturation,outputVisible=(boundary?.baseAlpha(false) ?: 1f)>0f)
                                FilmOverlayPreview(project,cursor.longValue,playing.value,Modifier.fillMaxSize())
                            }
                        }
                    } } } }
                    awaitCondition("基底動画の準備待ち") { ready.get() && bounds.get()!=null }
                    scenario.onActivity { activity ->
                        window=activity.window
                        val inWindow=IntArray(2);val onScreen=IntArray(2)
                        activity.window.decorView.getLocationInWindow(inWindow);activity.window.decorView.getLocationOnScreen(onScreen)
                        screenOffset[0]=onScreen[0]-inWindow[0];screenOffset[1]=onScreen[1]-inWindow[1]
                        filmPreviewDiagnostic(traceSink,"host","coordinates","area=${bounds.get()} window=${activity.window.decorView.width}x${activity.window.decorView.height} offset=${screenOffset.toList()}")
                        activity.window.addOnFrameMetricsAvailableListener(metricsListener,Handler(metricsThread.looper))
                        player!!.start();playing.value=true
                    }
                    val displayRequested=mutableSetOf<Int>();var lastSample=-1L;var warmed=false
                    val limit=SystemClock.uptimeMillis()+10000
                    while(!ended.get() && submitted.get()<2920) {
                        check(SystemClock.uptimeMillis()<limit) { "再生完了待ち: ${submitted.get()}" }
                        val before=submitted.get()
                        // 最初のPixelCopyは初期化費が大きく、区間0の採取が間に合わないことがある。
                        // 遷移開始前のフレームで一度捨て撮りしてから計測する。
                        if(!warmed && before in 1800L..1999L) {
                            val warm=captureViewport(window!!,bounds.get()!!,Handler(metricsThread.looper),"display",screenOffset)
                            warm.recycle();warmed=true
                        }
                        if(before in 2000L..2900L && before!=lastSample) {
                            lastSample=before
                            val band=((before-2000)/300).toInt()
                            val method=if(displayRequested.add(band))"display" else "window"
                            val started=SystemClock.uptimeMillis()
                            val shot=captureViewport(window!!,bounds.get()!!,Handler(metricsThread.looper),method,screenOffset)
                            val after=submitted.get();val elapsed=SystemClock.uptimeMillis()-started
                            try {
                                val actual=listOf(.1f,.5f,.9f).map { shot.getPixel((shot.width*it).toInt(),(shot.height*.3f).toInt()) }
                                // 取得時刻の幅と描画1フレームを明示し、その範囲内の同一フレーム3点で比較する。
                                val first=(((before-2000)*30/1000).toInt()-1).coerceIn(0,29)
                                val last=(((after-2000)*30/1000).toInt()+1).coerceIn(first,29)
                                val referenceIndex=(first..last).minBy { index -> actual.indices.maxOf { difference(references[index][it],actual[it]) } }
                                val expected=references[referenceIndex]
                                val error=expected.indices.maxOf { difference(expected[it],actual[it]) }
                                val valid=elapsed<=250
                                filmPreviewDiagnostic(traceSink,type.name,"capture","method=$method before=$before after=$after elapsed=$elapsed valid=$valid error=$error reference=$referenceIndex")
                                val collected=samples.getValue(method)
                                if(valid && error>collected.maximum) {
                                    collected.reference=referenceIndex;collected.worst?.recycle()
                                    collected.worst=shot.copy(android.graphics.Bitmap.Config.ARGB_8888,false)
                                }
                                rows+="${type.name},$method,$before,$after,$elapsed,$valid,$error,${expected.joinToString("|") { Integer.toHexString(it) }},${actual.joinToString("|") { Integer.toHexString(it) }}"
                                // 取得幅が大きい画像は一致判定に使わず、無効として記録を残す。
                                if(valid) { collected.maximum=maxOf(collected.maximum,error);collected.count++;collected.bands+=band }
                            } finally { shot.recycle() }
                        }
                        SystemClock.sleep(16)
                    }
                    // 高負荷時は1区間の間に2方式を採取できないことがあるため、方式ごとの件数と
                    // 全方式の合計区間で判定する。各方式の画素一致は個別に維持する。
                    val coveredBands=samples.values.flatMap { it.bands }.toSet()
                    assertTrue("$type 区間=$coveredBands",coveredBands.containsAll(listOf(0,1,2)))
                    samples.forEach { (method,collected) ->
                        assertTrue("$type/$method 採取数=${collected.count}",collected.count>=3)
                        assertTrue("$type/$method 再生中の最大RGB差=${collected.maximum}",collected.maximum<=16)
                    }
                } finally {
                    scenario.onActivity { activity -> playing.value=false;activity.window.removeOnFrameMetricsAvailableListener(metricsListener) }
                    metricsThread.quitSafely();scenario.close()
                    val directory=context.getExternalFilesDir(null)
                    // 圧縮と参照画像の読出しは再生の測定が終わってから行う。
                    samples.forEach { (method,collected) -> collected.worst?.let { bitmap ->
                        try { File(directory,"film-transition-worst-${type.name}-$method.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } }
                        finally { bitmap.recycle() }
                        val referenceReader=MediaMetadataRetriever()
                        try {
                            referenceReader.setDataSource(output.absolutePath)
                            val frame=referenceReader.getFrameAtTime(2000000L+collected.reference*1000000L/30,MediaMetadataRetriever.OPTION_CLOSEST)!!
                            try { File(directory,"film-transition-reference-${type.name}-$method.png").outputStream().use { frame.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } }
                            finally { frame.recycle() }
                        } finally { referenceReader.release() }
                    } }
                    val trace=org.json.JSONArray()
                    traceEvents.forEach { event -> trace.put(org.json.JSONObject().put("nanos",event.nanos).put("file",event.fileName).put("action",event.action).put("detail",event.detail)) }
                    File(directory,"film-transition-trace-${type.name}.json").writeText(trace.toString(2))
                    File(context.getExternalFilesDir(null),"film-transition-frames-${type.name}.csv").writeText(
                        "index,total_ns,dropped_reports\n"+frameDurations.toList().mapIndexed { index,duration -> "$index,$duration,${droppedReports.get()}" }.joinToString("\n"))
                }
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            }
            listOf(a,b).forEachIndexed { index,file -> assertArrayEquals(originals[index],File(file.uri.path!!).readBytes()) }
        } finally {
            File(context.getExternalFilesDir(null),"film-transition-playback-${selectedType.name}.csv").writeText(rows.joinToString("\n"))
            temporary.forEach { it.delete() }
        }
    }
}
