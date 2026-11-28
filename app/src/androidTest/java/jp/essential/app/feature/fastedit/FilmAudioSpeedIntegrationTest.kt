package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.pressBack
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

class FilmAudioSpeedIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun speedGestureOneUndoSourceKeysSaveAndPitchedCorrectOutputStayConnected()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);val bytes=source.readBytes()
        val track=FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),offsetMillis=500,startMillis=500,endMillis=2500,speed=1.5f,volume=.6f,
            fadeInMillis=200,fadeOutMillis=200,keyframes=listOf(FilmAudioKeyframe(500,1f),FilmAudioKeyframe(2500,1f)))
        val initial=FilmProject(listOf(FilmClip(file,FastEditSettings(volume=0f))),audio=listOf(track));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        var saved:EditorProjectEntry?=null;var output:File?=null
        val pcm=File(context.cacheDir,"audio-speed-${System.nanoTime()}.pcm")
        fun open() { compose.onNodeWithContentDescription("音声 1").performScrollTo().performClick();compose.onNodeWithTag("film-audio-speed-0").performScrollTo() }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            open()
            compose.onNodeWithTag("film-audio-speed-0").performTouchInput { down(Offset(width*.35f,height/2f));moveTo(Offset(width*.5f,height/2f),150) }
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("film-audio-speed-0").performTouchInput { moveTo(Offset(width*.6f,height/2f),150);up() }
            compose.waitUntil(10000) { latest.audio.single().speed!=1.5f }
            val dragged=latest
            compose.runOnIdle { assertEquals(initial.clips,latest.clips);assertEquals(track.copy(speed=latest.audio.single().speed),latest.audio.single()) }
            pressBack()
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(dragged,latest) }
            open()
            compose.onNodeWithTag("film-audio-speed-0").performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
            compose.waitUntil(10000) { latest.audio.single().speed==2f }
            compose.onNodeWithText("速度 2.00×").assertExists();compose.waitForIdle()
            val shot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-audio-speed.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { shot.recycle() }
            pressBack()
            assertEquals(track.copy(speed=2f),latest.audio.single())
            assertEquals(1000L,filmAudioEnvelope(latest.audio.single(),latest.durationMillis).duration)
            saved=EditorProjectStore(context).saveFilm(latest)
            val restored=EditorProjectStore(context).load(saved!!.id).film!!
            assertEquals(latest.audio.single().copy(file=restored.audio.single().file),restored.audio.single())
            output=FilmProjectEngine(context).render(restored)
            FfmpegRunner.execute(context,listOf("-i",output!!.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le","-y",pcm.absolutePath))
            FfmpegRunner.execute(context,listOf("-i",output!!.absolutePath,"-f","null","-"))
            val data=pcm.readBytes()
            fun sample(index:Int)=((data[2*index].toInt() and 255) or (data[2*index+1].toInt() shl 8)).toShort().toDouble()
            fun rms(start:Double,end:Double):Double {
                val first=(start*48000).toInt();val last=(end*48000).toInt();var sum=0.0
                for(index in first until last)sum+=sample(index)*sample(index)
                return sqrt(sum/(last-first))
            }
            assertTrue(rms(.75,1.0)>500);assertTrue(rms(.1,.3)<5);assertTrue(rms(1.7,2.0)<5)
            var crossing=0
            for(index in 36001 until 48000)if(sample(index-1)<=0 && sample(index)>0)crossing++
            assertEquals("速度2倍でも音程440Hz",440.0,crossing/.25,12.0)
            assertArrayEquals(bytes,source.readBytes())
        } finally { scenario.close();output?.delete();pcm.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };source.delete() }
    }
}
