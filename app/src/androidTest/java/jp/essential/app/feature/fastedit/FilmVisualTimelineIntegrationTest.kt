package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

class FilmVisualTimelineIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun overlayFollowsTimelineDragCancelsUndoesReopensAndRendersAtMovedTime()=runBlocking<Unit> {
        val (video,base)=FilmEditFixture.video(context)
        val image=File(context.cacheDir,"film-visual-drag-${System.nanoTime()}.png")
        val bitmap=Bitmap.createBitmap(40,40,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try { image.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) } } finally { bitmap.recycle() }
        val layerFile=ReferencedFile(Uri.fromFile(image),image.name,"image/png",ReferencedMediaType.Image,image.length(),0,0f,40,40)
        val layer=FilmVisualLayer(layerFile,offsetMillis=500,imageDurationMillis=1000,scale=.8f)
        val initial=FilmProject(listOf(FilmClip(base)),visuals=listOf(layer))
        var latest=initial
        var saved:EditorProjectEntry?=null
        var output:File?=null
        var referenceOutput:File?=null
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(base,{},initial) { latest=it }
            } } }
            compose.onNodeWithTag("film-visual-track-0").assertExists().performTouchInput {
                down(center);advanceEventTime(700);moveBy(Offset(120f,0f),120);moveBy(Offset(-30f,0f),90);up()
            }
            compose.runOnIdle {
                val moved=latest.visuals.single()
                assertTrue("レイヤー位置がドラッグ量へ追従する",moved.offsetMillis>layer.offsetMillis)
                val framePosition=moved.offsetMillis/(1000f/initial.exportSettings.frameRate)
                assertEquals(framePosition.toInt().toFloat(),framePosition,.02f)
                assertEquals(layerFile,moved.file)
            }
            val movedOffset=latest.visuals.single().offsetMillis
            compose.onNodeWithTag("film-visual-track-0").performTouchInput {
                down(center);advanceEventTime(700);moveBy(Offset(45f,0f),100);cancel()
            }
            compose.runOnIdle { assertEquals(movedOffset,latest.visuals.single().offsetMillis) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(layer.offsetMillis,latest.visuals.single().offsetMillis) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(movedOffset,latest.visuals.single().offsetMillis) }

            saved=EditorProjectStore(context).saveFilm(latest)
            val reopened=EditorProjectStore(context).load(saved.id).film!!
            assertEquals(movedOffset,reopened.visuals.single().offsetMillis)
            referenceOutput=FilmProjectEngine(context).render(initial)
            output=FilmProjectEngine(context).render(reopened)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output!!.absolutePath)
                val beforeMoved=retriever.getFrameAtTime(550_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val after=retriever.getFrameAtTime((movedOffset+250)*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val originalRetriever=MediaMetadataRetriever()
                originalRetriever.setDataSource(referenceOutput!!.absolutePath)
                val beforeOriginal=originalRetriever.getFrameAtTime(550_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try {
                    val beforeCenter=beforeMoved.getPixel(beforeMoved.width/2,beforeMoved.height/2)
                    val originalCenter=beforeOriginal.getPixel(beforeOriginal.width/2,beforeOriginal.height/2)
                    val afterCenter=after.getPixel(after.width/2,after.height/2)
                    assertTrue("移動前は画像が中央へ合成される",Color.red(originalCenter)>Color.green(originalCenter)+80)
                    assertTrue("移動後の開始前は元映像へ戻る",abs(Color.red(beforeCenter)-Color.red(originalCenter))>30)
                    assertTrue("移動後の区間は赤い画像が合成される",Color.red(afterCenter)>Color.green(afterCenter)+80)
                } finally { beforeMoved.recycle();after.recycle();beforeOriginal.recycle();originalRetriever.release() }
            }
            assertTrue(output!!.length()>0)
        } finally {
            scenario?.close();output?.delete();referenceOutput?.delete();video.delete();image.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
