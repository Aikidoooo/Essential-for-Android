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
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

class FilmClipAudioAutomationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun actualClipSamplesSurviveTrimSpeedSplitAndExtraction()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);val original=source.readBytes();val temporary=mutableListOf<File>()
        suspend fun render(project:FilmProject):ByteArray {
            val output=FilmProjectEngine(context).render(project).also { temporary+=it }
            val pcm=File.createTempFile("clip-automation-",".pcm",context.cacheDir).also { temporary+=it }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le","-y",pcm.absolutePath))
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            return pcm.readBytes()
        }
        fun rms(data:ByteArray,center:Double):Double {
            val first=((center-.01)*48000).toInt();val last=((center+.01)*48000).toInt();var sum=0.0
            for(i in first until last) { val value=((data[2*i].toInt() and 255) or (data[2*i+1].toInt() shl 8)).toShort().toDouble();sum+=value*value }
            return sqrt(sum/(last-first))
        }
        try {
            val clip=FilmClip(file,FastEditSettings(start=1f/6,end=5f/6,speed=2f,volume=.5f))
            val keys=listOf(FilmAudioKeyframe(500,.2f,FilmAudioCurve.EaseIn),FilmAudioKeyframe(1000,.8f,FilmAudioCurve.Smooth),FilmAudioKeyframe(1500,1f,FilmAudioCurve.Hold),FilmAudioKeyframe(2000,.4f,FilmAudioCurve.EaseOut),FilmAudioKeyframe(2500,.1f))
            val project=FilmProject(listOf(clip.copy(audioKeyframes=keys)))
            val baseline=render(FilmProject(listOf(clip)));val animated=render(project)
            val split=project.split(1500);val extracted=project.extractSelectedAudio()
            assertTrue(split.clips.all { it.audioKeyframes==keys });assertEquals(keys,extracted.audio.single().keyframes)
            assertEquals(0f,extracted.selected.settings.volume,0f)
            val pieces=render(split);val separated=render(extracted)
            for(local in listOf(125L,300L,600L,875L)) {
                val at=local/1000.0;val expected=filmAudioKeyframeGain(keys,500+local*2.0).toDouble()
                assertEquals("内蔵音声 $local",expected,rms(animated,at)/rms(baseline,at),.12)
                assertEquals("分割 $local",expected,rms(pieces,at)/rms(baseline,at),.15)
                assertEquals("分離 $local",expected,rms(separated,at)/rms(baseline,at),.15)
            }
            assertArrayEquals(original,source.readBytes())
        } finally { temporary.forEach { it.delete() };source.delete() }
    }

    @Test fun sourceAnchorsDuplicateFreezeValidationAndNewLegacySave()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);var saved:EditorProjectEntry?=null
        try {
            val keys=listOf(FilmAudioKeyframe(100,.2f),FilmAudioKeyframe(1500,.8f,FilmAudioCurve.EaseOut),FilmAudioKeyframe(2900,.1f))
            val clip=FilmClip(file,FastEditSettings(start=.2f,end=.8f,speed=2f),audioKeyframes=keys)
            val project=FilmProject(listOf(clip));val track=project.clipAudioTrack(clip)
            assertEquals(600L,track.startMillis);assertEquals(2400L,track.endMillis)
            assertEquals(filmAudioKeyframeGain(keys,1600.0),track.keyframeGain(500),.00001f)
            assertTrue(project.duplicateSelected().clips.all { it.audioKeyframes==keys })
            val freeze=project.insertFreeze(1500,500)
            assertTrue(freeze.selected.audioKeyframes.isEmpty())
            assertTrue(freeze.clips.filter { it.freeze==null }.all { it.audioKeyframes==keys })
            assertThrows(IllegalArgumentException::class.java) { clip.copy(audioKeyframes=keys.reversed()) }
            assertThrows(IllegalArgumentException::class.java) { clip.copy(audioKeyframes=listOf(FilmAudioKeyframe(3001))) }
            assertThrows(IllegalArgumentException::class.java) { clip.copy(freeze=FilmFreeze(1000)) }
            saved=EditorProjectStore(context).saveFilm(project)
            assertEquals(keys,EditorProjectStore(context).load(saved!!.id).film!!.selected.audioKeyframes)
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json");val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONArray("clips").getJSONObject(0).remove("audioKeyframes");manifest.writeText(json.toString())
            assertTrue(EditorProjectStore(context).load(saved!!.id).film!!.selected.audioKeyframes.isEmpty())
        } finally { source.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }

    @Test fun sharedGraphDraftCancelApplyUndoAndOverlapSeekStayOnClip()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context)
        val clip=FilmClip(file,transition=FilmTransition.Dissolve,transitionMillis=500)
        val initial=FilmProject(listOf(clip,FilmClip(file)));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("クリップ音量キー").performScrollTo().performClick() }
        fun progress(tag:String,value:Float) { compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) } }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            open()
            compose.onNodeWithTag("film-audio-keyframe-graph").performTouchInput { down(center);moveBy(Offset(width*.1f,0f),100) }
            compose.onNodeWithTag("editor-cancel").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithTag("film-audio-keyframe-graph").assertDoesNotExist()
            compose.runOnIdle { assertEquals(initial.clips,latest.clips) }
            open();progress("film-audio-keyframe-time",2800f)
            compose.runOnIdle { assertEquals(clip.id,latest.selected.id) }
            compose.onNodeWithTag("film-audio-keyframe-graph").performTouchInput { down(center);moveBy(Offset(width*.1f,-height*.1f),100);cancel() }
            compose.onNodeWithTag("film-audio-keyframe-graph").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"0点"))
            compose.onNodeWithTag("film-audio-keyframe-add").performScrollTo().performClick()
            progress("film-audio-keyframe-gain",.25f)
            compose.onNodeWithTag("film-audio-keyframe-curve-Smooth").performScrollTo().performClick()
            compose.runOnIdle { assertTrue(latest.clips.first().audioKeyframes.isEmpty()) }
            compose.onNodeWithTag("film-audio-keyframe-graph").performScrollTo()
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-clip-audio.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            compose.onNodeWithTag("film-audio-keyframe-apply").performClick()
            compose.runOnIdle { assertEquals(listOf(FilmAudioKeyframe(2800,.25f,FilmAudioCurve.Smooth)),latest.clips.first().audioKeyframes);assertTrue(latest.clips.last().audioKeyframes.isEmpty()) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial.clips,latest.clips) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(1,latest.clips.first().audioKeyframes.size) }
        } finally { scenario.close();source.delete() }
    }
}
