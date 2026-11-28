package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.*

class FilmVisualTransformIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun pose():FilmVisualPose {
        val values=compose.onNodeWithTag("film-transform-canvas").fetchSemanticsNode().config[SemanticsProperties.StateDescription].split(',').map { it.toFloat() }
        return FilmVisualPose(values[0],values[1],values[2],rotation=values[3])
    }
    @Test fun imagePinchRotateHandoffCornerAndCancelPreserveSourceKeys() {
        val (source,file)=FilmEditFixture.video(context)
        val image=File(context.cacheDir,"film-transform-${System.nanoTime()}.png")
        val bitmap=Bitmap.createBitmap(80,40,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try { image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { bitmap.recycle() }
        val reference=ReferencedFile(Uri.fromFile(image),image.name,"image/png",ReferencedMediaType.Image,image.length(),widthPixels=80,heightPixels=40)
        val initial=FilmVisualPose(scale=.4f)
        val layer=FilmVisualLayer(reference,imageDurationMillis=2000,keyframes=listOf(FilmVisualKeyframe(0,initial,FilmKeyframeCurve.Smooth),FilmVisualKeyframe(1000,initial)))
        val project=FilmProject(listOf(FilmClip(file,FastEditSettings(volume=0f))),visuals=listOf(layer))
        var result:FilmVisualLayer?=null;var visible by mutableStateOf(true)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { if(visible)FilmVisualTransformEditor(file,project.selected.settings,500,project,layer,500,500,null,{visible=false},{result=it;visible=false}) } } }
            compose.waitUntil(15000) { compose.onAllNodesWithTag("film-transform-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("film-transform-canvas").performTouchInput { down(center);moveBy(Offset(width*.05f,0f));cancel() }
            compose.onNodeWithTag("film-transform-undo").assertIsNotEnabled()
            compose.onNodeWithTag("film-visual-transform-editor").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"2キーフレーム"))
            compose.onNodeWithTag("film-transform-canvas").performTouchInput {
                down(0,Offset(width*.4f,height*.5f));down(1,Offset(width*.6f,height*.5f))
                val dx=cos(Math.PI/6).toFloat()*.125f;val dy=sin(Math.PI/6).toFloat()*.125f*(16f/9)
                moveTo(0,Offset(width*(.55f-dx),height*(.53f-dy)),150)
                moveTo(1,Offset(width*(.55f+dx),height*(.53f+dy)),150)
                up(0);moveTo(1,Offset(width*(.58f+dx),height*(.53f+dy)),150);up(1)
            }
            val moved=pose()
            assertEquals(.58f,moved.x,.006f);assertEquals(.53f,moved.y,.006f);assertEquals(.5f,moved.scale,.006f);assertEquals(30f,moved.rotation,1f)
            val corners=filmVisualCorners(moved,16f/9,2f);val anchor=corners[0];val target=PhotoPoint(anchor.x+(corners[2].x-anchor.x)*1.1f,anchor.y+(corners[2].y-anchor.y)*1.1f)
            compose.onNodeWithTag("film-transform-canvas").performTouchInput { swipe(Offset(width*corners[2].x,height*corners[2].y),Offset(width*target.x,height*target.y),250) }
            val enlarged=pose();val actualAnchor=filmVisualCorners(enlarged,16f/9,2f)[0]
            assertEquals(anchor.x,actualAnchor.x,.006f);assertEquals(anchor.y,actualAnchor.y,.006f)
            assertEquals(moved.scale*1.1f,enlarged.scale,.006f)
            compose.onNodeWithTag("film-transform-undo").performClick();assertEquals(moved.scale,pose().scale,.001f)
            compose.onNodeWithTag("film-transform-redo").performClick()
            val shot=compose.onNodeWithTag("film-visual-transform-editor").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"film-visual-transform.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("film-transform-apply").performClick()
            compose.runOnIdle {
                val value=result!!;assertEquals(3,value.keyframes.size)
                assertEquals(layer.keyframes.first(),value.keyframes.first());assertEquals(layer.keyframes.last(),value.keyframes.last())
                assertEquals(enlarged.x,value.poseAt(500).x,.001f);assertEquals(enlarged.rotation,value.poseAt(500).rotation,.001f)
            }
        } finally { scenario.close();source.delete();image.delete() }
    }
    @Test fun videoCanvasParentCancelOneUndoSaveAndActualOutputStayConnected()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);val bytes=source.readBytes()
        val layer=FilmVisualLayer(file,settings=FastEditSettings(volume=0f),scale=.35f)
        val initial=FilmProject(listOf(FilmClip(file,FastEditSettings(volume=0f))),visuals=listOf(layer));var latest=initial
        var saved:EditorProjectEntry?=null;var output:File?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();compose.onNodeWithTag("film-visual-transform-open").performScrollTo().performClick() }
        fun move() { compose.onNodeWithTag("film-transform-canvas").performTouchInput { swipe(center,center+Offset(width*.1f,0f),250) } }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            open();move();compose.onNodeWithTag("film-transform-cancel").performClick();compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(initial.visuals,latest.visuals) }
            open()
            val content=hasTestTag("film-visual-content-${layer.id}") and hasAnyAncestor(hasTestTag("film-visual-transform-editor"))
            compose.waitUntil(20000) { compose.onAllNodes(content).fetchSemanticsNodes().any { it.config.getOrNull(SemanticsProperties.StateDescription)=="映像を表示中" } }
            move();compose.onNodeWithTag("film-transform-apply").performClick();compose.runOnIdle { assertEquals(initial.visuals,latest.visuals) }
            compose.onNodeWithTag("film-visual-apply").performClick()
            compose.runOnIdle { assertEquals(.6f,latest.visuals.single().x,.006f);assertTrue(latest.visuals.single().keyframes.isEmpty()) }
            val expected=latest.visuals
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial.visuals,latest.visuals) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest.visuals) }
            val store=EditorProjectStore(context);saved=store.saveFilm(latest)
            val restored=store.load(saved!!.id).film!!;assertEquals(latest.visuals.single().copy(file=restored.visuals.single().file),restored.visuals.single())
            output=FilmProjectEngine(context).render(restored)
            FfmpegRunner.execute(context,listOf("-i",output!!.absolutePath,"-f","null","-"))
            assertArrayEquals(bytes,source.readBytes())
        } finally { scenario.close();output?.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };source.delete() }
    }
}
