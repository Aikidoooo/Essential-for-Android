package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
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
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

class FilmAudioFadeTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun actualAmplitudeFollowsFadesAndProjectEndClipping()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context)
        val original=source.readBytes()
        val temporary=mutableListOf<File>()
        suspend fun render(track:FilmAudioTrack):ByteArray {
            val project=FilmProject(listOf(FilmClip(file,FastEditSettings(volume=0f))),audio=listOf(track))
            val result=FilmProjectEngine(context).render(project).also { temporary+=it }
            val pcm=File(context.cacheDir,"fade-${System.nanoTime()}.pcm").also { temporary+=it }
            FfmpegRunner.execute(context,listOf("-i",result.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le",pcm.absolutePath))
            FfmpegRunner.execute(context,listOf("-i",result.absolutePath,"-f","null","-"))
            return pcm.readBytes()
        }
        fun rms(bytes:ByteArray,start:Double,end:Double):Double {
            var sum=0.0;val first=(start*48000).toInt();val last=(end*48000).toInt()
            for(index in first until last) { val value=((bytes[index*2].toInt() and 255) or (bytes[index*2+1].toInt() shl 8)).toShort().toDouble();sum+=value*value }
            return sqrt(sum/(last-first))
        }
        try {
            val track=FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),offsetMillis=400,startMillis=500,endMillis=2500)
            val plain=render(track)
            val faded=render(track.copy(fadeInMillis=400,fadeOutMillis=600))
            assertTrue(rms(faded,.43,.53)<rms(plain,.43,.53)*.4)
            assertEquals(1.0,rms(faded,1.1,1.4)/rms(plain,1.1,1.4),.12)
            assertTrue(rms(faded,2.25,2.35)<rms(plain,2.25,2.35)*.35)
            assertTrue(rms(faded,.05,.25)<5);assertTrue(rms(faded,2.6,2.8)<5)
            val clippedTrack=track.copy(offsetMillis=2000,startMillis=0,endMillis=3000,speed=2f,fadeOutMillis=400)
            val clipped=render(clippedTrack)
            assertTrue(rms(clipped,2.9,2.97)<rms(clipped,2.2,2.4)*.3)
            assertArrayEquals(original,source.readBytes())
        } finally { temporary.forEach { it.delete() };source.delete() }
    }
    @Test fun panelGesturesUndoOnceAndFadeStateSurvivesNewAndLegacySave()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context)
        val track=FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),offsetMillis=400,startMillis=500,endMillis=2500)
        val initial=FilmProject(listOf(FilmClip(file)),audio=listOf(track))
        var latest=initial
        var saved:EditorProjectEntry?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            compose.onNodeWithContentDescription("音声 1").performScrollTo().performClick()
            compose.onNodeWithTag("film-audio-fade-in-0").performScrollTo().performTouchInput { click(Offset(width*.25f,center.y)) }
            compose.runOnIdle { assertTrue(latest.audio.single().fadeInMillis in 200..800) }
            val incoming=latest.audio.single().fadeInMillis
            compose.onNodeWithTag("film-audio-fade-out-0").performScrollTo().performTouchInput { click(Offset(width*.4f,center.y)) }
            compose.runOnIdle { assertTrue(latest.audio.single().fadeOutMillis>100);assertEquals(incoming,latest.audio.single().fadeInMillis) }
            val expected=latest
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-audio-fade-20261026.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } }
            finally { screenshot.recycle() }
            pressBack()
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(0L,latest.audio.single().fadeOutMillis);assertEquals(incoming,latest.audio.single().fadeInMillis) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            repeat(2) { compose.onNodeWithContentDescription("やり直す").performClick() }
            compose.runOnIdle { assertEquals(expected,latest) }
            saved=EditorProjectStore(context).saveFilm(latest)
            val restored=EditorProjectStore(context).load(saved!!.id).film!!
            assertEquals(expected.audio.map { it.copy(file=restored.audio.single().file) },restored.audio)
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json")
            val json=JSONObject(manifest.readText());val audio=json.getJSONObject("payload").getJSONArray("audio").getJSONObject(0)
            audio.remove("fadeIn");audio.remove("fadeOut");manifest.writeText(json.toString())
            val legacy=EditorProjectStore(context).load(saved!!.id).film!!.audio.single()
            assertEquals(0L,legacy.fadeInMillis);assertEquals(0L,legacy.fadeOutMillis)
        } finally { scenario.close();source.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
}
