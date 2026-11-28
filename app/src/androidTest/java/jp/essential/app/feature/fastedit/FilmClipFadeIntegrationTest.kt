package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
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

class FilmClipFadeIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun source():Pair<File,ReferencedFile> {
        val output=File(context.cacheDir,"clip-fade-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=0xc08040:s=160x90:r=24","-f","lavfi","-i","sine=frequency=440:sample_rate=48000","-t","3","-c:v","mpeg4","-c:a","aac","-y",output.absolutePath))
        return output to ReferencedFile(Uri.fromFile(output),output.name,"video/mp4",ReferencedMediaType.Video,output.length(),3000,24f,160,90)
    }
    private suspend fun render(project:FilmProject,temporary:MutableList<File>):Pair<File,ByteArray> {
        val output=FilmProjectEngine(context).render(project).also { temporary+=it }
        val pcm=File.createTempFile("clip-fade-",".pcm",context.cacheDir).also { temporary+=it }
        FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le","-y",pcm.absolutePath))
        FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
        return output to pcm.readBytes()
    }
    private fun rms(data:ByteArray,time:Double):Double {
        val first=((time-.01)*48000).toInt();val end=((time+.01)*48000).toInt();var sum=0.0
        for(i in first until end) { val value=((data[2*i].toInt() and 255) or (data[2*i+1].toInt() shl 8)).toShort().toDouble();sum+=value*value }
        return sqrt(sum/(end-first))
    }
    private fun red(file:File,time:Double):Int {
        val reader=MediaMetadataRetriever()
        try {
            reader.setDataSource(file.absolutePath)
            val frame=reader.getFrameAtTime((time*1000000).toLong(),MediaMetadataRetriever.OPTION_CLOSEST)!!
            try { return Color.red(frame.getPixel(frame.width/2,frame.height/2)) } finally { frame.recycle() }
        } finally { reader.release() }
    }
    @Test fun realFramesAndPcmContinueAcrossTrimSpeedSplitAndExtraction()=runBlocking<Unit> {
        val (input,file)=source();val original=input.readBytes();val temporary=mutableListOf<File>()
        try {
            val clip=FilmClip(file,FastEditSettings(start=1f/6,end=5f/6,speed=2f,volume=.5f),audioKeyframes=listOf(FilmAudioKeyframe(500,.5f),FilmAudioKeyframe(1500,1f),FilmAudioKeyframe(2500,.5f)))
            val fade=FilmSourceFade(500,2500,1000,1000);val project=FilmProject(listOf(clip.copy(fades=FilmClipFades(fade,fade))))
            val base=render(FilmProject(listOf(clip)),temporary);val animated=render(project,temporary)
            val split=render(project.split(1500),temporary);val extracted=render(project.extractSelectedAudio(),temporary)
            for(time in listOf(.125,.375,.625,.875)) {
                val gain=fade.gain(500+time*2000)
                assertEquals("映像=$time",red(base.first,time)*gain,red(animated.first,time).toFloat(),6f)
                assertEquals("分割映像=$time",red(animated.first,time).toFloat(),red(split.first,time).toFloat(),6f)
                assertEquals("音声=$time",gain.toDouble(),rms(animated.second,time)/rms(base.second,time),.12)
                assertEquals("分割音声=$time",gain.toDouble(),rms(split.second,time)/rms(base.second,time),.12)
                assertEquals("分離音声=$time",gain.toDouble(),rms(extracted.second,time)/rms(base.second,time),.12)
            }
            val trimmed=project.copy(clips=listOf(project.selected.copy(settings=clip.settings.copy(start=1f/3,end=2f/3))))
            val cut=render(trimmed,temporary)
            assertEquals(red(base.first,.125)*.75f,red(cut.first,.125).toFloat(),6f)
            val slow=project.copy(clips=listOf(project.selected.copy(settings=clip.settings.copy(speed=.5f))))
            val slower=render(slow,temporary)
            assertEquals(red(base.first,.125)*.25f,red(slower.first,.5).toFloat(),6f)
            assertArrayEquals(original,input.readBytes())
        } finally { temporary.forEach { it.delete() };input.delete() }
    }
    @Test fun sourceFadeAndTransitionMultiplyAndFreezeHoldsFadedFrameAfterColorAdjustments()=runBlocking<Unit> {
        val (input,file)=source();val temporary=mutableListOf<File>()
        try {
            val settings=FastEditSettings(start=1f/6,end=5f/6,speed=2f,volume=.5f,brightness=.1f)
            val fade=FilmSourceFade(500,2500,1000,1000)
            val clip=FilmClip(file,settings,transition=FilmTransition.Dissolve,transitionMillis=400,fades=FilmClipFades(fade,fade))
            val project=FilmProject(listOf(clip,FilmClip(file,FastEditSettings(volume=.5f))))
            val linked=render(project,temporary);val separated=render(project.extractSelectedAudio(),temporary)
            for(time in listOf(.5,.75,.875,1.125))assertEquals("接続と分離=$time",1.0,rms(separated.second,time)/rms(linked.second,time),.15)
            val base=render(FilmProject(listOf(clip.copy(transition=FilmTransition.Cut,fades=FilmClipFades()))),temporary)
            val frozenProject=FilmProject(listOf(clip.copy(transition=FilmTransition.Cut))).insertFreeze(1000,500)
            assertEquals(.5f,frozenProject.selected.freeze!!.gain,0f);assertEquals(FilmClipFades(),frozenProject.selected.fades)
            val frozen=render(frozenProject,temporary)
            assertEquals(red(base.first,.125)*.5f,red(frozen.first,.5).toFloat(),7f)
            assertTrue(rms(frozen.second,.5)<5)
        } finally { temporary.forEach { it.delete() };input.delete() }
    }
    @Test fun newLegacySnapshotsKeepFadesSplitAndFrozenGainWithoutChangingSource()=runBlocking<Unit> {
        val (input,file)=source();val original=input.readBytes();var saved:EditorProjectEntry?=null
        try {
            val video=FilmSourceFade(0,3000,1000,1000);val audio=FilmSourceFade(0,3000,500,1500)
            val frozen=FilmProject(listOf(FilmClip(file,fades=FilmClipFades(video,audio,false)))).insertFreeze(500,500)
            val project=frozen.copy(selectedId=frozen.clips.first { it.freeze==null }.id).extractSelectedAudio().copy(selectedId=frozen.selected.id)
            val store=EditorProjectStore(context);saved=store.saveFilm(project)
            assertEquals(project.clips.map { it.fades },store.load(saved!!.id).film!!.clips.map { it.fades })
            assertEquals(.5f,store.load(saved!!.id).film!!.selected.freeze!!.gain,0f)
            assertEquals(audio,store.load(saved!!.id).film!!.audio.single().sourceFade)
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json");val json=JSONObject(manifest.readText());val clips=json.getJSONObject("payload").getJSONArray("clips")
            for(index in 0 until clips.length()) { val clip=clips.getJSONObject(index);clip.remove("fades");clip.optJSONObject("freeze")?.remove("gain") }
            json.getJSONObject("payload").getJSONArray("audio").getJSONObject(0).remove("sourceFade")
            manifest.writeText(json.toString());val legacy=store.load(saved!!.id).film!!
            assertTrue(legacy.clips.all { it.fades==FilmClipFades() });assertEquals(1f,legacy.selected.freeze!!.gain,0f)
            assertEquals(null,legacy.audio.single().sourceFade)
            assertArrayEquals(original,input.readBytes())
        } finally { saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };input.delete() }
    }
    @Test fun linkedIndependentDraftCancelPreviewOneUndoAndExtractedFadeEditing() {
        val (input,file)=source();val initial=FilmProject(listOf(FilmClip(file)));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open()=compose.onNodeWithContentDescription("フェード").performScrollTo().performClick()
        fun value(tag:String,number:Float)=compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(number) }
        fun configure() {
            value("film-clip-fade-video-in",500f);value("film-clip-fade-video-out",500f)
            compose.onNodeWithTag("film-clip-fade-linked").performScrollTo().performClick()
            value("film-clip-fade-audio-in",250f);value("film-clip-fade-audio-out",750f)
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            open();configure();compose.onNodeWithTag("editor-cancel").performClick();compose.runOnIdle { assertEquals(initial.clips,latest.clips) }
            open();configure();value("film-clip-fade-time",100f)
            compose.waitUntil(8000) { compose.onAllNodesWithTag("film-clip-fade-preview").fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.StateDescription)=="20%" }
            compose.runOnIdle { assertEquals(initial.clips,latest.clips) }
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-clip-fade.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            compose.onNodeWithTag("film-clip-fade-apply").performClick()
            val expected=FilmClipFades(FilmSourceFade(0,3000,500,500),FilmSourceFade(0,3000,250,750),false)
            compose.runOnIdle { assertEquals(expected,latest.selected.fades) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial.clips,latest.clips) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.onNodeWithContentDescription("音声を分離").performScrollTo().performClick()
            compose.waitUntil(8000) { latest.audio.size==1 }
            compose.onNodeWithContentDescription("音声 1").performScrollTo().performClick();compose.onNodeWithTag("film-audio-source-fade-0").performScrollTo().performClick()
            value("film-clip-fade-video-in",1000f);compose.onNodeWithTag("editor-cancel").performClick();pressBack()
            compose.runOnIdle { assertEquals(expected.audio,latest.audio.single().sourceFade) }
            compose.onNodeWithContentDescription("音声 1").performScrollTo().performClick();compose.onNodeWithTag("film-audio-source-fade-0").performScrollTo().performClick()
            value("film-clip-fade-video-in",1000f);compose.onNodeWithTag("film-clip-fade-apply").performClick();pressBack()
            compose.runOnIdle { assertEquals(1000L,latest.audio.single().sourceFade!!.incoming) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(expected.audio,latest.audio.single().sourceFade) }
        } finally { scenario.close();input.delete() }
    }
}
