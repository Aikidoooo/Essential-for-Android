package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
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
import kotlin.math.*

class FilmDetachAudioIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun rms(bytes:ByteArray,center:Double):Double {
        val start=((center-.01)*48000).toInt();val end=((center+.01)*48000).toInt();var sum=0.0
        for(index in start until end) { val sample=((bytes[2*index].toInt() and 255) or (bytes[2*index+1].toInt() shl 8)).toShort().toDouble();sum+=sample*sample }
        return sqrt(sum/(end-start))
    }
    @Test fun limiterKeepsLowLevelPcmGainLengthAndOnsetUnchanged() {
        val input=File(context.cacheDir,"limiter-input-${System.nanoTime()}.pcm");val output=File(context.cacheDir,"limiter-output-${System.nanoTime()}.pcm")
        val bytes=ByteArray(48000*2)
        for(index in 4800 until 9600) {
            val sample=(4000*sin(2*PI*997*index/48000)).roundToInt()
            bytes[2*index]=sample.toByte();bytes[2*index+1]=(sample shr 8).toByte()
        }
        try {
            input.writeBytes(bytes)
            FfmpegRunner.execute(context,listOf("-f","s16le","-ar","48000","-ac","1","-i",input.absolutePath,"-af","alimiter=limit=0.95:level=0:latency=1","-f","s16le","-y",output.absolutePath))
            val actual=output.readBytes();assertEquals(bytes.size,actual.size)
            var maximum=0
            for(index in 0 until bytes.size/2) {
                fun sample(value:ByteArray)=((value[2*index].toInt() and 255) or (value[2*index+1].toInt() shl 8)).toShort().toInt()
                maximum=maxOf(maximum,abs(sample(bytes)-sample(actual)))
            }
            assertTrue("PCMの最大差=$maximum",maximum<=2)
            assertArrayEquals(bytes,input.readBytes())
        } finally { input.delete();output.delete() }
    }
    @Test fun detachedTrimmedFastClipMatchesBothTransitionEnvelopesInRealMp4()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);val original=source.readBytes();val temporary=mutableListOf<File>()
        try {
            val left=FilmClip(file,FastEditSettings(end=.4f,volume=0f),transition=FilmTransition.Dissolve,transitionMillis=300)
            val middle=FilmClip(file,FastEditSettings(start=.2f,end=.8f,speed=1.5f,volume=.6f),transition=FilmTransition.SlideLeft,transitionMillis=400)
            val right=FilmClip(file,FastEditSettings(end=.4f,volume=0f))
            val initial=FilmProject(listOf(left,middle,right),selectedId=middle.id)
            val detached=initial.extractSelectedAudio()
            suspend fun render(project:FilmProject):ByteArray {
                val output=FilmProjectEngine(context).render(project).also { temporary+=it }
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
                val pcm=File(context.cacheDir,"detach-${System.nanoTime()}.pcm").also { temporary+=it }
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le","-y",pcm.absolutePath))
                return pcm.readBytes()
            }
            val before=render(initial);val after=render(detached)
            val offset=initial.offsetOf(middle.id)/1000.0
            for(local in listOf(.075,.15,.225,.45,.7,.9,1.05,1.15)) {
                val expected=rms(before,offset+local)
                assertTrue("分離前の有音 $local",expected>100)
                assertEquals("分離前後の音量 $local",1.0,rms(after,offset+local)/expected,.08)
            }
            assertTrue(rms(after,.5)<5);assertTrue(rms(after,2.4)<5)
            assertArrayEquals(original,source.readBytes())
        } finally { temporary.forEach { it.delete() };source.delete() }
    }
    @Test fun detachButtonOneUndoAndSnapshotKeepSourceWindowFadesAndAssetIdentity()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);val original=source.readBytes();var saved:EditorProjectEntry?=null
        val left=FilmClip(file,transition=FilmTransition.Dissolve,transitionMillis=300)
        val middle=FilmClip(file,FastEditSettings(start=.2f,end=.8f,speed=1.5f,volume=.6f),transition=FilmTransition.FadeBlack,transitionMillis=400)
        val initial=FilmProject(listOf(left,middle,FilmClip(file)),selectedId=middle.id);var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            compose.onNodeWithContentDescription("音声を分離").performScrollTo().performClick()
            compose.waitUntil(15000) { latest.audio.size==1 }
            compose.runOnIdle {
                assertEquals(0f,latest.selected.settings.volume,0f)
                val track=latest.audio.single();assertEquals(600L,track.startMillis);assertEquals(2400L,track.endMillis)
                assertEquals(1.5f,track.speed,0f);assertEquals(300L,track.fadeInMillis);assertEquals(400L,track.fadeOutMillis)
            }
            compose.onNodeWithContentDescription("音声を分離").assertIsNotEnabled()
            val expected=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest) }
            compose.onNodeWithContentDescription("音声 1").performScrollTo().performClick()
            compose.waitForIdle()
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-detached-audio.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            saved=EditorProjectStore(context).saveFilm(latest)
            val restored=EditorProjectStore(context).load(saved!!.id).film!!
            val a=latest.audio.single();val b=restored.audio.single()
            assertEquals(a.copy(file=b.file),b);assertEquals(restored.selected.file.uri,b.file.uri)
            assertEquals(ReferencedMediaType.Audio,b.file.type);assertEquals(ReferencedMediaType.Video,restored.selected.file.type)
            assertArrayEquals(original,source.readBytes())
        } finally { scenario.close();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };source.delete() }
    }
}
