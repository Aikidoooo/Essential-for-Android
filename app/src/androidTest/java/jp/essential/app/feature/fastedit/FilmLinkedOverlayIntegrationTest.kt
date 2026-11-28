package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

class FilmLinkedOverlayIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun linkedOverlayFollowsLaterMainClipWhenEarlierClipDurationChanges()=runBlocking<Unit> {
        val (original,video)=FilmEditFixture.video(context)
        try {
            val first=FilmClip(video)
            val second=FilmClip(video)
            val firstLayer=FilmVisualLayer(video,offsetMillis=250,linkedMainClipId=first.id)
            val secondLayer=FilmVisualLayer(video,offsetMillis=first.durationMillis+250,linkedMainClipId=second.id)
            val initial=FilmProject(listOf(first,second),visuals=listOf(firstLayer,secondLayer))
            val shortened=initial.copy(clips=initial.clips.map { if(it.id==first.id)it.copy(settings=it.settings.copy(end=.75f)) else it })
            val updated=shortened.followLinkedVisualsFrom(initial)
            assertEquals(firstLayer.offsetMillis,updated.visuals.first { it.id==firstLayer.id }.offsetMillis)
            assertEquals("前段尺の変更量を後段の親へリンクした映像レイヤーへ反映する",
                secondLayer.offsetMillis+shortened.offsetOf(second.id)-initial.offsetOf(second.id),
                updated.visuals.first { it.id==secondLayer.id }.offsetMillis)
        } finally { original.delete() }
    }

    @Test fun linkedOverlayFollowsMainClipMoveDeleteUndoAndProjectExport()=runBlocking<Unit> {
        val (original,video)=FilmEditFixture.video(context)
        val image=File(context.cacheDir,"film-linked-overlay-${System.nanoTime()}.png")
        val bitmap=Bitmap.createBitmap(40,40,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try { image.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) } } finally { bitmap.recycle() }
        val imageFile=ReferencedFile(Uri.fromFile(image),image.name,"image/png",ReferencedMediaType.Image,image.length(),0,0f,40,40)
        val parent=FilmClip(video)
        val other=FilmClip(video)
        val layer=FilmVisualLayer(imageFile,offsetMillis=500,imageDurationMillis=1000,scale=.8f,linkedMainClipId=parent.id)
        val initial=FilmProject(listOf(parent,other),selectedId=parent.id,visuals=listOf(layer))
        var latest=initial
        var saved:EditorProjectEntry?=null
        var output:File?=null
        var withoutOverlay:File?=null
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(video,{},initial) { latest=it }
            } } }
            compose.onNodeWithContentDescription("後へ移動").performClick()
            compose.waitForIdle()
            val expectedOffset=layer.offsetMillis+initial.move(parent.id,1).offsetOf(parent.id)-initial.offsetOf(parent.id)
            compose.runOnIdle {
                assertEquals("親クリップの移動量だけ映像レイヤーも追従する",expectedOffset,latest.visuals.single().offsetMillis)
                assertEquals(parent.id,latest.visuals.single().linkedMainClipId)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(layer.offsetMillis,latest.visuals.single().offsetMillis) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(expectedOffset,latest.visuals.single().offsetMillis) }

            val entry=EditorProjectStore(context).saveFilm(latest)
            saved=entry
            val reopened=EditorProjectStore(context).load(entry.id).film!!
            assertEquals(parent.id,reopened.visuals.single().linkedMainClipId)
            assertEquals(expectedOffset,reopened.visuals.single().offsetMillis)
            output=FilmProjectEngine(context).render(reopened)
            withoutOverlay=FilmProjectEngine(context).render(reopened.copy(visuals=emptyList()))
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output!!.absolutePath)
                val earlier=retriever.getFrameAtTime((layer.offsetMillis+250)*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val later=retriever.getFrameAtTime((expectedOffset+250)*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val plainRetriever=MediaMetadataRetriever()
                plainRetriever.setDataSource(withoutOverlay!!.absolutePath)
                val plainEarlier=plainRetriever.getFrameAtTime((layer.offsetMillis+250)*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val plainLater=plainRetriever.getFrameAtTime((expectedOffset+250)*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try {
                    val x=later.width/2;val y=later.height/2
                    val previousColor=earlier.getPixel(x,y);val previousPlain=plainEarlier.getPixel(x,y)
                    val movedColor=later.getPixel(x,y);val movedPlain=plainLater.getPixel(x,y)
                    assertTrue("移動前の時刻では元映像と一致する",abs(Color.red(previousColor)-Color.red(previousPlain))<8 && abs(Color.green(previousColor)-Color.green(previousPlain))<8)
                    assertTrue("移動後の時刻では赤い映像レイヤーが合成される",Color.red(movedColor)>Color.green(movedColor)+80)
                    assertTrue("移動後はレイヤーなし出力と画素が変わる",abs(Color.red(movedColor)-Color.red(movedPlain))>60 || abs(Color.green(movedColor)-Color.green(movedPlain))>60)
                } finally { earlier.recycle();later.recycle();plainEarlier.recycle();plainLater.recycle();plainRetriever.release() }
            }

            compose.onNodeWithContentDescription("削除").performClick()
            compose.runOnIdle { assertTrue("親の削除で連動レイヤーも削除する",latest.visuals.none { it.linkedMainClipId==parent.id }) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(parent.id,latest.visuals.single().linkedMainClipId) }
        } finally {
            scenario?.close();output?.delete();withoutOverlay?.delete();original.delete();image.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun convertedMainClipPreservesLinksThroughSplitDuplicateAndMainReturn()=runBlocking<Unit> {
        val (original,video)=FilmEditFixture.video(context)
        var saved:EditorProjectEntry?=null
        try {
            val initial=FilmProject(listOf(FilmClip(video)))
            val moved=initial.moveSelectedToOverlay()
            assertTrue(moved.canSplitSelected(video.durationMillis/2))
            val split=moved.split(video.durationMillis/2)
            assertEquals("分割後もメイン列の尺を保つ",moved.durationMillis,split.durationMillis)
            assertEquals(2,split.visuals.size)
            split.clips.forEach { clip ->
                val layer=split.visuals.single { it.linkedMainClipId==clip.id }
                assertEquals(layer.id,clip.mainVisualLayerId)
                assertFalse(layer.mainTrackContent)
                assertEquals(split.offsetOf(clip.id),layer.offsetMillis)
            }

            val duplicated=split.duplicateSelected()
            assertEquals(3,duplicated.clips.size)
            assertEquals(3,duplicated.visuals.size)
            duplicated.clips.forEach { clip ->
                val layer=duplicated.visuals.single { it.linkedMainClipId==clip.id }
                assertEquals(layer.id,clip.mainVisualLayerId)
                assertFalse(layer.mainTrackContent)
            }

            saved=EditorProjectStore(context).saveFilm(duplicated)
            val reopened=EditorProjectStore(context).load(saved!!.id).film!!
            assertEquals(3,reopened.visuals.size)
            assertTrue(reopened.canMoveSelectedToMain())
            val withTransform=reopened.copy(visuals=reopened.visuals.map { layer ->
                if(layer.id==reopened.selected.mainVisualLayerId)layer.copy(x=.63f,y=.42f,scale=1.2f,rotation=18f) else layer
            })
            val returned=withTransform.moveSelectedToMain()
            val restored=returned.visuals.single { it.id==returned.selected.mainVisualLayerId }
            assertTrue(returned.isMainTrackVisual(restored.id))
            assertTrue(restored.mainTrackContent)
            assertEquals(.63f,restored.x,.0001f)
            assertEquals(.42f,restored.y,.0001f)
            assertEquals(1.2f,restored.scale,.0001f)
            assertEquals(18f,restored.rotation,.0001f)
            val changed = returned.update(returned.selected.settings.copy(
                clipEffect = FilmClipEffect.Glitch, clipEffectIntensity = 72f,
            ))
            val linked = changed.visuals.single { it.id == changed.selected.mainVisualLayerId }
            assertEquals(FilmClipEffect.Glitch, linked.settings.clipEffect)
            assertEquals(72f, linked.settings.clipEffectIntensity, 0f)
            val editedLayer = linked.copy(settings = linked.settings.copy(
                clipEffect = FilmClipEffect.EasyShake, clipEffectIntensity = 38f,
            ))
            val synchronized = changed.copy(visuals = changed.visuals.map {
                if (it.id == linked.id) editedLayer else it
            }).followLinkedVisualsFrom(changed)
            assertEquals(FilmClipEffect.EasyShake, synchronized.selected.settings.clipEffect)
            assertEquals(38f, synchronized.selected.settings.clipEffectIntensity, 0f)
            val overlay = synchronized.moveSelectedToOverlay()
            val blurred = overlay.update(overlay.selected.settings.copy(
                clipEffect = FilmClipEffect.Blur, clipEffectIntensity = 60f,
            ))
            val blurredLayer = blurred.visuals.single { it.id == linked.id }
            assertEquals(FilmClipEffect.Blur, blurredLayer.settings.clipEffect)
            assertEquals(60f, blurredLayer.settings.clipEffectIntensity, 0f)
            assertEquals(18f, blurredLayer.rotation, .0001f)
        } finally {
            original.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun mainClipMovesToOverlayAndBackWithAudioUndoSaveAndRenderedPixels()=runBlocking<Unit> {
        val source=File(context.cacheDir,"film-main-to-overlay-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=red:s=320x180:r=24","-f","lavfi","-i","sine=frequency=440:sample_rate=48000",
            "-t","1","-c:v","mpeg4","-q:v","2","-c:a","aac","-b:a","128k","-y",source.absolutePath))
        val video=ReferencedFile(Uri.fromFile(source),source.name,"video/mp4",ReferencedMediaType.Video,source.length(),1000,24f,320,180)
        val original=FilmProject(listOf(FilmClip(video)))
        var latest=original
        var saved:EditorProjectEntry?=null
        var movedOutput:File?=null
        var blackOutput:File?=null
        var mainOutput:File?=null
        var pcm:File?=null
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(video,{},original) { latest=it }
            } } }

            assertTrue("カット接続のクリップをオーバーレイへ移せる",original.canMoveSelectedToOverlay())
            compose.onNodeWithContentDescription("オーバーレイへ").performScrollTo().performClick()
            compose.waitForIdle()
            compose.runOnIdle {
                val clip=latest.selected
                val layer=latest.visuals.single()
                assertEquals(layer.id,clip.mainVisualLayerId)
                assertEquals(clip.id,layer.linkedMainClipId)
                assertFalse(layer.mainTrackContent)
                assertEquals(1f,layer.scale)
                assertEquals(.5f,layer.x,.0001f)
                assertEquals(0f,layer.settings.volume)
                assertEquals("メイン列の尺を保つ",original.durationMillis,latest.durationMillis)
                assertTrue(latest.canMoveSelectedToMain())
            }

            saved=EditorProjectStore(context).saveFilm(latest)
            val reopened=EditorProjectStore(context).load(saved!!.id).film!!
            assertEquals(latest.selected.mainVisualLayerId,reopened.selected.mainVisualLayerId)
            assertFalse(reopened.visuals.single().mainTrackContent)
            val engine=FilmProjectEngine(context)
            movedOutput=engine.render(reopened)
            blackOutput=engine.render(reopened.copy(visuals=emptyList()))
            withMetadataRetriever { retriever ->
                retriever.setDataSource(movedOutput!!.absolutePath)
                val visible=retriever.getFrameAtTime(250_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val plainRetriever=MediaMetadataRetriever()
                plainRetriever.setDataSource(blackOutput!!.absolutePath)
                val black=plainRetriever.getFrameAtTime(250_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try {
                    val shown=visible.getPixel(visible.width/2,visible.height/2)
                    val empty=black.getPixel(black.width/2,black.height/2)
                    assertTrue("移したメイン動画がMP4に表示される",Color.red(shown)>150 && Color.red(shown)>Color.green(shown)+80)
                    assertTrue("メイン列の空白スロットは黒を出力する",Color.red(empty)<30 && Color.green(empty)<30 && Color.blue(empty)<30)
                } finally { visible.recycle();black.recycle();plainRetriever.release() }
            }
            pcm=File(context.cacheDir,"film-main-to-overlay-${System.nanoTime()}.raw")
            FfmpegRunner.execute(context,listOf("-i",movedOutput!!.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le","-y",pcm!!.absolutePath))
            val samples=pcm!!.readBytes().asList().chunked(2).drop(2400).take(9600).map { pair ->
                ((pair[0].toInt() and 255) or (pair[1].toInt() shl 8)).toShort().toInt()
            }
            val rms=kotlin.math.sqrt(samples.sumOf { it.toDouble()*it }/samples.size)
            assertTrue("映像移動後も元クリップの音声を保つ",rms>100.0)

            compose.onNodeWithContentDescription("メインへ").performScrollTo().performClick()
            compose.waitForIdle()
            compose.runOnIdle {
                assertTrue(latest.visuals.single().mainTrackContent)
                assertTrue(latest.isMainTrackVisual(latest.visuals.single().id))
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertFalse(latest.visuals.single().mainTrackContent) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertTrue(latest.visuals.single().mainTrackContent) }
            mainOutput=engine.render(latest)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(mainOutput!!.absolutePath)
                val frame=retriever.getFrameAtTime(250_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try { assertTrue("メインへ戻した映像の位置と変形を保つ",Color.red(frame.getPixel(frame.width/2,frame.height/2))>150) }
                finally { frame.recycle() }
            }
        } finally {
            scenario?.close();source.delete();movedOutput?.delete();blackOutput?.delete();mainOutput?.delete();pcm?.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
