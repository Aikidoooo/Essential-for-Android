package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import java.io.File

class FilmAutoReframeIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun foregroundMaskProducesBoundsAndTransparentFrameHasNoSubject() {
        val bitmap=Bitmap.createBitmap(100,80,Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.TRANSPARENT)
            Canvas(bitmap).drawRect(20f,15f,60f,65f,Paint().apply { color=Color.WHITE })
            val bounds=filmSubjectBoundsFromForeground(bitmap,sampleStep=1)
            assertNotNull(bounds)
            assertEquals(.2f,bounds!!.left,.001f);assertEquals(.1875f,bounds.top,.001f)
            assertEquals(.6f,bounds.right,.001f);assertEquals(.8125f,bounds.bottom,.001f)
            bitmap.eraseColor(Color.TRANSPARENT)
            assertNull(filmSubjectBoundsFromForeground(bitmap))
        } finally { bitmap.recycle() }
    }

    @Test fun reframeActionIsAvailableForAnExplicitCanvasRatio() {
        val video=File(context.cacheDir,"auto-reframe-ui-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=blue:s=320x180:r=30","-t","1","-c:v","mpeg4","-y",video.absolutePath))
        val file=ReferencedFile(Uri.fromFile(video),video.name,"video/mp4",ReferencedMediaType.Video,video.length(),1000,30f,320,180)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(file,{},FilmProject(listOf(FilmClip(file)),exportSettings=FilmExportSettings(canvasRatio=FilmCanvasRatio.Portrait)))
            } } }
            compose.onNodeWithTag("film-auto-reframe").performScrollTo().assertExists().assertIsDisplayed().assertIsEnabled()
        } finally { scenario.close();video.delete() }
    }

    @Test fun projectReframePersistsAndCentersSubjectInPortraitExport()=runBlocking<Unit> {
        val video=File(context.cacheDir,"auto-reframe-${System.nanoTime()}.mp4")
        var output:File?=null
        var saved:EditorProjectEntry?=null
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=blue:s=320x180:r=30","-vf","drawbox=x=32:y=60:w=64:h=60:color=red:t=fill","-t","1","-c:v","mpeg4","-y",video.absolutePath))
        val file=ReferencedFile(Uri.fromFile(video),video.name,"video/mp4",ReferencedMediaType.Video,video.length(),1000,30f,320,180)
        try {
            val initial=FilmProject(listOf(FilmClip(file)),exportSettings=FilmExportSettings(canvasRatio=FilmCanvasRatio.Portrait))
            val bounds=FilmSubjectBounds(.1f,.33f,.3f,.67f)
            val keyframes=filmAutoReframeKeyframes(List(3) { bounds },1000,320,180,9f/16f)
            assertTrue(keyframes.first().pose.scale>2f)
            val reframed=initial.applyAutoReframeSelected(keyframes)
            val crop = FilmManualCrop(.125f, 0f, .875f, 1f)
            val afterCrop = reframed.update(reframed.selected.settings.copy(manualCrop = crop))
                .followLinkedVisualsFrom(reframed)
            val croppedLayer = afterCrop.visuals.single { it.id == afterCrop.selected.mainVisualLayerId }
            assertEquals(crop, croppedLayer.settings.manualCrop)
            assertEquals(keyframes, croppedLayer.keyframes)
            assertTrue(reframed.selected.mainVisualLayerId!=null)
            assertEquals(keyframes,reframed.visuals.single().keyframes)
            saved=EditorProjectStore(context).saveFilm(reframed)
            val reopened=EditorProjectStore(context).load(saved!!.id).film!!
            assertEquals(keyframes,reopened.visuals.single().keyframes)
            output=FilmProjectEngine(context).render(reopened)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output!!.absolutePath)
                val frame=retriever.getFrameAtTime(500_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try {
                    assertTrue(frame.height>frame.width)
                    val center=frame.getPixel(frame.width/2,frame.height/2)
                    assertTrue("被写体が出力中央へ移動する",Color.red(center)>150 && Color.blue(center)<100)
                } finally { frame.recycle() }
            }
            FfmpegRunner.execute(context,listOf("-i",output!!.absolutePath,"-f","null","-"))
        } finally {
            output?.delete();video.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
