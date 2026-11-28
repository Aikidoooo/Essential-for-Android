package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoHealingIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun bitmap()=Bitmap.createBitmap(240,160,Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(80,100,120))
        val canvas=Canvas(this);val paint=Paint().apply { color=Color.rgb(160,60,40) }
        canvas.drawRect(0f,0f,100f,160f,paint)
        paint.color=Color.rgb(200,100,80);canvas.drawCircle(48f,80f,3f,paint)
    }
    private fun stroke()=PhotoStroke(listOf(PhotoPoint(.75f,.5f)),.35f,Color.WHITE,id="healing",cloneSource=PhotoPoint(.2f,.5f),healing=true)
    private fun near(expected:Int,actual:Int,tolerance:Int=3) {
        for(shift in listOf(24,16,8,0))assertTrue("$expected != $actual at $shift",kotlin.math.abs((expected ushr shift and 255)-(actual ushr shift and 255))<=tolerance)
    }
    @Test fun healingAdaptsBoundaryColorPreservesDetailOpacityMaskAndSourceBounds()=runBlocking<Unit> {
        val source=bitmap();val bytes=IntArray(240*160).also { source.getPixels(it,0,240,0,0,240,160) }
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>()
        suspend fun draw(stroke:PhotoStroke,mask:PhotoLayerMask?=null,base:Bitmap=source):Bitmap {
            val document=PhotoDocument(strokes=listOf(stroke),layerMasks=mask?.let { mapOf("stroke:${stroke.id}" to it) } ?: emptyMap())
            return engine.render(base,document).also { bitmaps+=it }
        }
        try {
            val stroke=stroke();val healed=draw(stroke);val cloned=draw(stroke.copy(healing=false))
            near(Color.rgb(120,140,160),healed.getPixel(180,80))
            near(Color.rgb(80,100,120),healed.getPixel(195,80))
            near(Color.rgb(200,100,80),cloned.getPixel(180,80))
            assertEquals(source.getPixel(215,80),healed.getPixel(215,80))
            near(Color.rgb(100,120,140),draw(stroke.copy(opacity=.5f)).getPixel(180,80))
            assertEquals(source.getPixel(180,80),draw(stroke,PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))).getPixel(180,80))
            assertEquals(source.getPixel(180,80),draw(stroke.copy(cloneSource=PhotoPoint(-.5f,.5f))).getPixel(180,80))
            val flat=source.copy(Bitmap.Config.ARGB_8888,true).also { bitmaps+=it }
            Canvas(flat).drawRect(40f,70f,58f,90f,Paint().apply { color=Color.rgb(160,60,40) })
            val uniform=draw(stroke,base=flat)
            near(Color.rgb(80,100,120),uniform.getPixel(180,80))
            val hole=source.copy(Bitmap.Config.ARGB_8888,true).also { bitmaps+=it }
            Canvas(hole).drawCircle(180f,80f,4f,Paint().apply { xfermode=PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
            assertEquals(0,Color.alpha(draw(stroke,base=hole).getPixel(180,80)))
            assertArrayEquals(bytes,IntArray(240*160).also { source.getPixels(it,0,240,0,0,240,160) })
        } finally { engine.releaseLayerCache();source.recycle();bitmaps.forEach { it.recycle() } }
    }

    @Test fun groupedHealingGeometryPngAndNewOldSaveStayNonDestructive()=runBlocking<Unit> {
        val source=bitmap();val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>();var folder:File?=null;var output:File?=null
        val file=File(context.cacheDir,"healing-${System.nanoTime()}.png")
        file.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) };val original=file.readBytes()
        val reference=ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=240,heightPixels=160)
        try {
            val stroke=stroke();val group=PhotoLayerGroup(id="repair",opacity=.5f,passThrough=false)
            val document=PhotoDocument(strokes=listOf(stroke),groups=listOf(group),parentGroups=mapOf("stroke:healing" to "group:repair"))
            val grouped=engine.render(source,document).also { bitmaps+=it }
            near(Color.rgb(100,120,140),grouped.getPixel(180,80))
            val transformed=document.copy(crop=PhotoRegion(.1f,.1f,.95f,.9f),rotation=1,mirror=true,straighten=12f,
                layerMasks=mapOf("group:repair" to PhotoLayerMask(PhotoRegion(.5f,.2f,.95f,.8f),shape=PhotoMaskShape.Ellipse)))
            val preview=engine.render(source,transformed).also { bitmaps+=it }
            output=engine.export(reference,transformed,null)
            val decoded=BitmapFactory.decodeFile(output.absolutePath).also { bitmaps+=it };assertTrue(preview.sameAs(decoded))
            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,transformed)
            folder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            val restored=store.load(entry.id).photo!!
            assertEquals(transformed.copy(layerOrder=transformed.layers().map { it.key }),restored)
            assertTrue(restored.strokes.single().healing)
            val restoredPreview=engine.render(source,restored).also { bitmaps+=it };assertTrue(preview.sameAs(restoredPreview))
            val duplicate=restored.duplicateLayer(PhotoLayer.Stroke(restored.strokes.single()))
            assertTrue(duplicate.strokes.last().healing);assertNotEquals(stroke.id,duplicate.strokes.last().id)
            val manifest=File(folder,"manifest.json");val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONObject("document").getJSONArray("strokes").getJSONObject(0).getJSONObject("clone").remove("healing")
            manifest.writeText(json.toString())
            val legacy=store.load(entry.id).photo!!.strokes.single()
            assertFalse(legacy.healing);assertEquals(stroke.cloneSource,legacy.cloneSource)
            assertArrayEquals(original,file.readBytes())
        } finally { engine.releaseLayerCache();source.recycle();bitmaps.forEach { it.recycle() };folder?.deleteRecursively();output?.delete();file.delete() }
    }

    @Test fun healingToolSharesSamplingCoordinatesCancelUndoAndLayerModeSwitch() {
        val (file,reference)=PhotoEditFixture.file(context);val original=file.readBytes()
        val initial=PhotoDocument(crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=12f)
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun ready()=compose.waitUntil(12000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } }
        fun tap(x:Float,y:Float)=compose.onNodeWithTag("photo-canvas").performTouchInput { click(Offset(width*x,height*y)) }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            ready();compose.onNodeWithContentDescription("修復ブラシ").performScrollTo().assertIsDisplayed().performClick()
            tap(.25f,.3f)
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-clone-size").performSemanticsAction(SemanticsActions.SetProgress) { it(.12f) }
            compose.onNodeWithTag("photo-clone-tool-opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(.7f) }
            compose.onNodeWithTag("photo-canvas").performTouchInput { down(center);moveBy(Offset(width*.05f,height*.05f),100);cancel() }
            compose.runOnIdle { assertEquals(initial,latest) }
            tap(.7f,.7f);ready()
            val sample=photoSourcePoint(PhotoPoint(.25f,.3f),initial,640f/420)
            compose.runOnIdle {
                val stroke=latest.strokes.single();assertTrue(stroke.healing)
                assertEquals(sample.x,stroke.cloneSource!!.x,.003f);assertEquals(sample.y,stroke.cloneSource!!.y,.003f)
                assertEquals(.7f,stroke.opacity,.001f)
            }
            val committed=latest
            val screenshot=compose.onRoot().captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-healing.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick();ready();compose.runOnIdle { assertEquals(committed,latest) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-stroke-clone").performScrollTo().performClick()
            compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(committed,latest) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-stroke-clone").performScrollTo().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertFalse(latest.strokes.single().healing) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(committed,latest) }
            assertArrayEquals(original,file.readBytes())
        } finally { scenario.close();file.delete() }
    }
}
