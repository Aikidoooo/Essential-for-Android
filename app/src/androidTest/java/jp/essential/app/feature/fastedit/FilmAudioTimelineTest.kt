package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

class FilmAudioTimelineTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun waveformTrimAndMoveUseOneUndoAndKeepVideoUnchanged() {
        val (source,file)=FilmEditFixture.video(context)
        val bytes=source.readBytes()
        val audio=FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),offsetMillis=200,startMillis=300,endMillis=1800,speed=2f)
        val initial=FilmProject(listOf(FilmClip(file)),audio=listOf(audio))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(file,{},initial) { latest=it }
            } } }
            compose.onNodeWithTag("film-audio-track-0").performClick()
            compose.waitUntil(15000) { compose.onNodeWithTag("film-audio-waveform-0",useUnmergedTree=true).fetchSemanticsNode().config[SemanticsProperties.StateDescription]=="波形を表示中" }
            compose.onNodeWithTag("film-audio-end-0").performTouchInput { down(center);moveBy(Offset(45f,0f),180);up() }
            compose.runOnIdle {
                assertTrue(latest.audio.single().endMillis>audio.endMillis)
                assertEquals(audio.startMillis,latest.audio.single().startMillis)
                assertEquals(audio.offsetMillis,latest.audio.single().offsetMillis)
                assertEquals(initial.clips,latest.clips)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("film-audio-start-0").performTouchInput { down(center);moveBy(Offset(45f,0f),180);up() }
            compose.runOnIdle {
                val changed=latest.audio.single()
                assertTrue(changed.startMillis>audio.startMillis);assertTrue(changed.offsetMillis>audio.offsetMillis)
                assertEquals((audio.offsetMillis+(audio.endMillis-audio.startMillis)/audio.speed).toDouble(),
                    (changed.offsetMillis+(changed.endMillis-changed.startMillis)/changed.speed).toDouble(),1.0)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.onNodeWithTag("film-audio-track-0").performTouchInput { down(center);advanceEventTime(700);moveBy(Offset(45f,0f),150);up() }
            compose.runOnIdle {
                assertTrue(latest.audio.single().offsetMillis>audio.offsetMillis)
                assertEquals(audio.startMillis,latest.audio.single().startMillis)
                assertEquals(audio.endMillis,latest.audio.single().endMillis)
            }
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-audio-timeline-20261026.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } }
            finally { screenshot.recycle() }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertTrue(latest.audio.single().offsetMillis>200) }
            assertArrayEquals(bytes,source.readBytes())
        } finally { scenario.close();source.delete() }
    }
    @Test fun pointerCancellationRestoresLiveTrimAndMoveWithoutHistory() {
        val (source,file)=FilmEditFixture.video(context)
        val audio=FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),offsetMillis=200,startMillis=300,endMillis=1800,speed=2f)
        val initial=FilmProject(listOf(FilmClip(file)),audio=listOf(audio))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            compose.onNodeWithTag("film-audio-track-0").performClick()
            compose.onNodeWithTag("film-audio-start-0").performTouchInput { down(center);moveBy(Offset(50f,0f),150);cancel() }
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("film-audio-track-0").performTouchInput { down(center);advanceEventTime(700);moveBy(Offset(60f,0f),150);cancel() }
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
        } finally { scenario.close();source.delete() }
    }
    @Test fun speedAdjustedGestureReachesActualExportedAudioWindow()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context)
        var output:File?=null
        val pcm=File(context.cacheDir,"audio-gesture-${System.nanoTime()}.pcm")
        val direct=File(context.cacheDir,"audio-direct-${System.nanoTime()}.pcm")
        try {
            val original=FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),offsetMillis=200,startMillis=300,endMillis=1800,speed=2f)
            val trimmed=FilmAudioGesture(original,FilmAudioEdge.Start,.36f,3000).value(36f)
            assertEquals(500L,trimmed.startMillis);assertEquals(300L,trimmed.offsetMillis)
            val moved=FilmAudioGesture(trimmed,FilmAudioEdge.Move,.36f,3000).value(72f)
            assertEquals(500L,moved.offsetMillis)
            val boundary=FilmAudioGesture(original,FilmAudioEdge.Start,.36f,3000).value(-10000f)
            assertEquals(0L,boundary.startMillis);assertTrue(boundary.offsetMillis>=0)
            val tiny=FilmAudioGesture(original,FilmAudioEdge.End,.36f,3000).value(-10000f)
            assertEquals(100L,tiny.endMillis-tiny.startMillis)
            val project=FilmProject(listOf(FilmClip(file,FastEditSettings(volume=0f))),audio=listOf(moved))
            output=FilmProjectEngine(context).render(project)
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le",pcm.absolutePath))
            FfmpegRunner.execute(context,listOf("-i",source.absolutePath,"-vn","-af",
                "atrim=start=0.5:end=1.8,asetpts=PTS-STARTPTS,atempo=2,aresample=48000,aformat=channel_layouts=stereo,adelay=500|500,asetpts=N/SR/TB,apad,atrim=duration=3",
                "-t","3","-ac","1","-ar","48000","-f","s16le",direct.absolutePath))
            val bytes=pcm.readBytes();val directBytes=direct.readBytes()
            fun rms(start:Double,end:Double,data:ByteArray=bytes):Double {
                var power=0.0;val from=(start*48000).toInt();val to=(end*48000).toInt()
                for(index in from until to) {
                    val sample=((data[index*2].toInt() and 255) or (data[index*2+1].toInt() shl 8)).toShort().toDouble()
                    power+=sample*sample
                }
                return sqrt(power/(to-from))
            }
            val before=rms(.05,.35);val during=rms(.65,.95);val after=rms(1.4,1.8)
            val directBefore=rms(.05,.35,directBytes);val directDuring=rms(.65,.95,directBytes)
            assertTrue("単独処理の開始前=$directBefore, 区間内=$directDuring",directBefore<5 && directDuring>300)
            assertTrue("開始前のRMS=$before, 区間内=$during, 終了後=$after, 単独前=$directBefore, 単独中=$directDuring",before<5)
            assertTrue("区間内のRMS=$during",during>300)
            assertTrue("終了後のRMS=$after",after<5)
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            assertTrue(source.isFile)
        } finally { output?.delete();pcm.delete();direct.delete();source.delete() }
    }
}

