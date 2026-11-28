package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

class FilmFreezeTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun insertionSplitsWindowsAndSavedInstructionsReuseOriginalAsset()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);var saved:EditorProjectEntry?=null
        try {
            val initial=FilmProject(listOf(FilmClip(file,FastEditSettings(start=.2f,end=.8f,speed=2f,rotation=1,volume=.6f))))
            val project=initial.insertFreeze(1500,1200)
            assertEquals(3,project.clips.size);assertEquals(initial.durationMillis+1200,project.durationMillis)
            assertEquals(FilmFreeze(1500,1200),project.selected.freeze)
            assertEquals(1,project.selected.settings.rotation);assertEquals(1f,project.selected.settings.speed,0f);assertEquals(0f,project.selected.settings.volume,0f)
            assertEquals(.2f,project.clips[0].settings.start,0f);assertEquals(.5f,project.clips[0].settings.end,.0001f)
            assertEquals(.5f,project.clips[2].settings.start,.0001f);assertEquals(.8f,project.clips[2].settings.end,0f)
            val split=project.split(600)
            assertEquals(project.durationMillis,split.durationMillis);assertEquals(2,split.clips.count { it.freeze!=null })
            assertEquals(600,split.selected.durationMillis);assertEquals(project,project.extractSelectedAudio())
            assertEquals(initial.durationMillis+1200,initial.insertFreeze(600,1200).durationMillis)
            assertEquals(initial.durationMillis+1200,initial.insertFreeze(2399,1200).durationMillis)
            val crowded=FilmProject(List(63) { FilmClip(file) })
            assertFalse(crowded.canInsertFreeze(1500));assertEquals(crowded,crowded.insertFreeze(1500,1200))
            assertTrue(crowded.canInsertFreeze(0));assertEquals(64,crowded.insertFreeze(0,1200).clips.size)
            assertThrows(IllegalArgumentException::class.java) { FilmFreeze(0,99) }
            assertThrows(IllegalArgumentException::class.java) { FilmClip(file,freeze=FilmFreeze(3000)) }
            saved=EditorProjectStore(context).saveFilm(project)
            val directory=File(context.filesDir,"fast-edit-projects/${saved!!.id}")
            assertEquals(1,directory.listFiles()!!.count { it.extension=="bin" })
            val loaded=EditorProjectStore(context).load(saved!!.id).film!!
            assertEquals(project.selected.freeze,loaded.selected.freeze);assertEquals(project.durationMillis,loaded.durationMillis)
            val manifest=File(directory,"manifest.json");val json=JSONObject(manifest.readText())
            val clips=json.getJSONObject("payload").getJSONArray("clips");for(index in 0 until clips.length())clips.getJSONObject(index).remove("freeze")
            manifest.writeText(json.toString())
            assertTrue(EditorProjectStore(context).load(saved!!.id).film!!.clips.all { it.freeze==null })
        } finally { source.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
    @Test fun renderedFramesStayAtSelectedSourceTimeAndPreviewCacheOwnsItsFiles()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);val bytes=source.readBytes()
        val clip=FilmClip(file,FastEditSettings(rotation=1,mirror=true,volume=0f),freeze=FilmFreeze(1500,1200))
        val cache=FilmFreezePreviewCache(context);var output:File?=null
        try {
            val preview=cache.get(clip);assertEquals(preview.uri,cache.get(clip.copy(id="another-id")).uri)
            assertEquals(1200,preview.durationMillis)
            withMetadataRetriever { it.setDataSource(context,preview.uri);assertNotEquals("yes",it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)) }
            output=FilmProjectEngine(context).render(FilmProject(listOf(clip)))
            withMetadataRetriever { retriever ->
                retriever.setDataSource(context,file.uri)
                val frame=retriever.getFrameAtTime(1500000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val matrix=Matrix().apply { postScale(-1f,1f);postRotate(90f) }
                val expected=Bitmap.createBitmap(frame,0,0,frame.width,frame.height,matrix,true)
                try {
                    retriever.setDataSource(output.absolutePath)
                    assertEquals("180",retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
                    assertEquals("320",retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
                    assertEquals(1200.0,retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toDouble(),100.0)
                    for(time in listOf(200000L,600000L,1000000L)) {
                        val actual=retriever.getFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST)!!
                        try {
                            var error=0;var samples=0
                            for(y in 10 until 310 step 13)for(x in 10 until 170 step 13) {
                                val a=actual.getPixel(x,y);val b=expected.getPixel(x,y)
                                for(shift in listOf(0,8,16)) { error+=abs((a ushr shift and 255)-(b ushr shift and 255));samples++ }
                            }
                            assertTrue("静止フレーム誤差=${error.toFloat()/samples}",error.toFloat()/samples<18)
                        } finally { actual.recycle() }
                    }
                } finally { if(expected!==frame)expected.recycle();frame.recycle() }
            }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            val pcm=File.createTempFile("freeze-silence-",".pcm",context.cacheDir)
            try {
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-map","0:a:0","-ac","1","-ar","8000","-f","s16le","-y",pcm.absolutePath))
                val data=pcm.readBytes();assertTrue(data.isNotEmpty())
                var peak=0
                for(index in 0 until data.size-1 step 2)peak=maxOf(peak,abs(((data[index].toInt() and 255) or (data[index+1].toInt() shl 8)).toShort().toInt()))
                assertTrue("静止区間の音声ピーク=$peak",peak<=8)
            } finally { pcm.delete() }
            assertArrayEquals(bytes,source.readBytes())
            val owned=File(preview.uri.path!!);cache.close();assertFalse(owned.exists());assertTrue(source.exists())
            val existing=context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("film-freeze-") }.map { it.name }.toSet()
            coroutineScope {
                val pending=launch { val generated=renderFilmFreeze(context,clip.copy(freeze=FilmFreeze(1500,30000)));generated.uri.path?.let { File(it).delete() } }
                delay(20);pending.cancelAndJoin()
            }
            assertTrue(context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("film-freeze-") }.all { it.name in existing })
        } finally { cache.close();output?.delete();source.delete() }
    }
    @Test fun freezePanelCancelsThenInsertsAndEditsDurationWithUndo() {
        val (source,file)=FilmEditFixture.video(context);val initial=FilmProject(listOf(FilmClip(file)));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun ready() { compose.waitUntil(15000) { compose.onAllNodesWithTag("film-preview-content").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="映像を表示中" } } }
        fun open() { compose.onNodeWithContentDescription("フリーズ").performScrollTo().performClick() }
        fun duration(value:Float) { compose.onNodeWithTag("film-freeze-duration").performSemanticsAction(SemanticsActions.SetProgress) { it(value) } }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            ready();compose.onNodeWithTag("film-project-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(1500f) }
            open();duration(1200f);compose.onNodeWithTag("editor-cancel").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();duration(1200f);compose.onNodeWithTag("film-freeze-apply").performClick()
            ready();compose.runOnIdle { assertEquals(3,latest.clips.size);assertEquals(FilmFreeze(1500,1200),latest.selected.freeze);assertEquals(4200,latest.durationMillis) }
            compose.waitUntil(15000) { compose.onAllNodesWithTag("film-sequence-frames",useUnmergedTree=true).fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="フレームを表示中" } }
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-freeze.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            open();duration(800f);compose.onNodeWithTag("film-freeze-apply").performClick();ready()
            compose.runOnIdle { assertEquals(800,latest.selected.sourceDurationMillis) }
            compose.onNodeWithContentDescription("元に戻す").performClick();ready();compose.runOnIdle { assertEquals(1200,latest.selected.sourceDurationMillis) }
            compose.onNodeWithContentDescription("元に戻す").performClick();ready();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();ready();compose.runOnIdle { assertEquals(FilmFreeze(1500,1200),latest.selected.freeze) }
            val right=latest.clips.last().id
            compose.onNodeWithContentDescription("再生",useUnmergedTree=true).performClick()
            compose.waitUntil(6000) { latest.selectedId==right }
        } finally { scenario.close();source.delete() }
    }
}
