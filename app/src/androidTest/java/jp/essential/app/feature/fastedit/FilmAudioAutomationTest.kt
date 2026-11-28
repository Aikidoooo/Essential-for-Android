package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.espresso.Espresso.pressBack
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

class FilmAudioAutomationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun actualSamplesFollowSourceAnchoredCurvesWithTrimSpeedAndFades()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);val original=source.readBytes();val temporary=mutableListOf<File>()
        suspend fun render(track:FilmAudioTrack):ByteArray {
            val result=FilmProjectEngine(context).render(FilmProject(listOf(FilmClip(file,FastEditSettings(volume=0f))),audio=listOf(track))).also { temporary+=it }
            val pcm=File.createTempFile("audio-keyframes-",".pcm",context.cacheDir).also { temporary+=it }
            FfmpegRunner.execute(context,listOf("-i",result.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le","-y",pcm.absolutePath))
            FfmpegRunner.execute(context,listOf("-i",result.absolutePath,"-f","null","-"))
            return pcm.readBytes()
        }
        fun rms(data:ByteArray,center:Double):Double {
            val first=((center-.01)*48000).toInt();val last=((center+.01)*48000).toInt();var sum=0.0
            for(index in first until last) { val sample=((data[index*2].toInt() and 255) or (data[index*2+1].toInt() shl 8)).toShort().toDouble();sum+=sample*sample }
            return sqrt(sum/(last-first))
        }
        try {
            val base=FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),offsetMillis=700,startMillis=500,endMillis=2500,volume=.5f,speed=2f,fadeInMillis=200,fadeOutMillis=200)
            val keys=listOf(FilmAudioKeyframe(500,0f,FilmAudioCurve.EaseIn),FilmAudioKeyframe(1000,.75f,FilmAudioCurve.Smooth),FilmAudioKeyframe(1500,1f,FilmAudioCurve.Hold),FilmAudioKeyframe(2000,.75f,FilmAudioCurve.EaseOut),FilmAudioKeyframe(2500,0f))
            val track=base.copy(keyframes=keys);val plain=render(base);val animated=render(track)
            for(local in listOf(125L,300L,600L,875L,900L)) {
                val at=(700+local)/1000.0
                assertEquals("音量位置=$local",track.keyframeGain(local).toDouble(),rms(animated,at)/rms(plain,at),.12)
            }
            assertTrue(rms(animated,.5)<5);assertTrue(rms(animated,1.9)<5)
            val trimmed=track.copy(startMillis=1000,offsetMillis=900)
            assertEquals(track.keyframeGain(250),trimmed.keyframeGain(0),.00001f)
            val slower=track.copy(speed=.5f)
            assertEquals(track.keyframeGain(250),slower.keyframeGain(1000),.00001f)
            assertArrayEquals(original,source.readBytes())
        } finally { temporary.forEach { it.delete() };source.delete() }
    }
    @Test fun graphCancelDraftCommitUndoAndNewLegacySaveKeepPointTimes()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context)
        val track=FilmAudioTrack(file.copy(type=ReferencedMediaType.Audio),offsetMillis=700,startMillis=500,endMillis=2500,speed=2f)
        val initial=FilmProject(listOf(FilmClip(file)),audio=listOf(track));var latest=initial;var saved:EditorProjectEntry?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("音声 1").performScrollTo().performClick();compose.onNodeWithTag("film-audio-keyframes-0").performScrollTo().performClick() }
        fun progress(tag:String,value:Float) { compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) } }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            open()
            compose.onNodeWithTag("film-audio-keyframe-graph").performTouchInput { down(center);moveBy(Offset(width*.1f,0f),100) }
            compose.onNodeWithTag("editor-cancel").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithTag("film-audio-keyframe-graph").assertDoesNotExist()
            compose.onNodeWithTag("film-audio-keyframes-0").assertExists()
            pressBack();compose.runOnIdle { assertEquals(initial.audio,latest.audio) }
            compose.onNodeWithTag("film-project-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(700f) }
            open()
            compose.onNodeWithTag("film-audio-keyframe-graph").performTouchInput { down(center);moveBy(Offset(width*.1f,-height*.1f),120);cancel() }
            compose.onNodeWithTag("film-audio-keyframe-graph").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"0点"))
            compose.onNodeWithTag("film-audio-keyframe-graph").performTouchInput { down(center);moveBy(Offset(width*.1f,-height*.1f),120);up() }
            compose.runOnIdle { assertTrue(latest.audio.single().keyframes.isEmpty()) }
            compose.onNodeWithTag("editor-cancel").performClick();pressBack()
            compose.runOnIdle { assertEquals(initial.audio,latest.audio) }
            compose.onNodeWithTag("film-project-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(700f) }
            open();compose.onNodeWithTag("film-audio-keyframe-add").performScrollTo().performClick()
            progress("film-audio-keyframe-time",1500f);progress("film-audio-keyframe-gain",.25f)
            compose.onNodeWithTag("film-audio-keyframe-curve-Smooth").performScrollTo().performClick()
            compose.runOnIdle { assertTrue(latest.audio.single().keyframes.isEmpty()) }
            compose.onNodeWithTag("film-audio-keyframe-graph").performScrollTo()
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-audio-automation.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            compose.onNodeWithTag("film-audio-keyframe-apply").performClick();pressBack()
            val expected=latest.audio.single().keyframes
            assertEquals(2,expected.size);assertEquals(500L,expected.first().timeMillis);assertEquals(FilmAudioCurve.Smooth,expected.last().curve)
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial.audio,latest.audio) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest.audio.single().keyframes) }
            saved=EditorProjectStore(context).saveFilm(latest)
            assertEquals(expected,EditorProjectStore(context).load(saved!!.id).film!!.audio.single().keyframes)
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json");val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONArray("audio").getJSONObject(0).remove("keyframes");manifest.writeText(json.toString())
            assertTrue(EditorProjectStore(context).load(saved!!.id).film!!.audio.single().keyframes.isEmpty())
        } finally { scenario.close();source.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
}
