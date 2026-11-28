package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** エミュレーター内の限定計測。60/90/120Hz実機の滑らかさを保証する試験ではない。 */
class FilmPreviewColorPerformanceTest {
    @get:Rule val compose=createEmptyComposeRule()

    @Test fun compareUncorrectedCorrectedAndInteractiveWindowFrameTimes() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val input=File.createTempFile("film-color-performance-",".mp4",context.cacheDir)
        // 各計測区間へループ境界の再シーク停止を混ぜない長さを用意する。
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","testsrc2=s=1280x720:r=60","-t","12","-c:v","mpeg4","-q:v","2","-threads","2","-y",input.absolutePath))
        val file=ReferencedFile(Uri.fromFile(input),input.name,"video/mp4",ReferencedMediaType.Video,input.length(),12000,60f,1280,720)
        val settings=mutableStateOf(FastEditSettings())
        val round=mutableStateOf(0)
        val direct=mutableStateOf(true)
        val frames=AtomicInteger()
        val samples=mutableListOf<String>()
        val delivery=mutableListOf("phase,frames,elapsed_ns")
        val gate=Any()
        var phase=""
        var player:MediaPlayer?=null
        val thread=HandlerThread("FilmColorFrameMetrics").apply { start() }
        val listener=Window.OnFrameMetricsAvailableListener { _,metrics,dropped ->
            synchronized(gate) {
                if(phase.isNotEmpty())samples+="$phase,${metrics.getMetric(FrameMetrics.TOTAL_DURATION)},${if(android.os.Build.VERSION.SDK_INT>=31)metrics.getMetric(FrameMetrics.GPU_DURATION) else -1},$dropped"
            }
        }
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.window.addOnFrameMetricsAvailableListener(listener,Handler(thread.looper))
                activity.setContent {
                    key(round.value) { FilmVideoPreview(file,Modifier.size(360.dp,202.5.dp),
                        onPrepared={player=it;it.start()},onStopped={},onError={error("動画準備失敗")},
                        onFrameAvailable={frames.incrementAndGet()},brightness=settings.value.brightness,saturation=settings.value.saturation,directRendering=direct.value) }
                }
            }
            compose.waitUntil(10000) { frames.get()>20 }
            fun measure(name:String,value:FastEditSettings,interactive:Boolean=false) {
                compose.runOnIdle { settings.value=value }
                compose.waitForIdle()
                val before=frames.get()
                val started=System.nanoTime()
                synchronized(gate) { phase=name }
                if(interactive)for(index in 0 until 50) {
                    scenario.onActivity { settings.value=value.copy(brightness=(index%25-12)/25f) }
                    Thread.sleep(30)
                } else Thread.sleep(1500)
                synchronized(gate) { phase="" }
                assertTrue("動画フレームが継続すること: $name",frames.get()>before)
                delivery+="$name,${frames.get()-before},${System.nanoTime()-started}"
            }
            // 同じAPK・素材を使い、直接描画／後処理をABBAまたはBAAB順で比較する。
            val phases=mutableListOf<String>()
            val directFirst=androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("filmPreviewDirectFirst")!="false"
            for(index in 0..3) {
                val useDirect=if(directFirst)index==0 || index==3 else index==1 || index==2
                val before=frames.get()
                compose.runOnIdle { direct.value=useDirect;round.value=index+1;settings.value=FastEditSettings() }
                compose.waitUntil(10000) { frames.get()>before+20 }
                val prefix="${if(useDirect)"direct" else "post"}-${index+1}"
                phases+="$prefix-neutral";measure(phases.last(),FastEditSettings())
                phases+="$prefix-color";measure(phases.last(),FastEditSettings(brightness=.5f,saturation=2f))
            }
            phases+="${if(direct.value)"direct" else "post"}-interactive";measure(phases.last(),FastEditSettings(saturation=1.5f),true)
            val result=synchronized(gate) { samples.toList() }
            for(name in phases) {
                val times=result.filter { it.startsWith("$name,") }.map { it.split(',')[1].toLong() }.filter { it>0 }.sorted()
                assertTrue("Window計測データ: $name",times.isNotEmpty())
                android.util.Log.i("FilmColorPerformance","$name count=${times.size} median_ns=${times[times.size/2]} p95_ns=${times[((times.size-1)*.95).toInt()]}")
            }
            File(context.getExternalFilesDir(null),"film-color-frame-metrics.csv").writeText("phase,total_ns,gpu_ns,dropped_reports\n"+result.joinToString("\n"))
            File(context.getExternalFilesDir(null),"film-color-delivery.csv").writeText(delivery.joinToString("\n"))
        } finally {
            scenario.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
            scenario.close();thread.quitSafely();input.delete()
        }
    }
}
