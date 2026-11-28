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

class PhotoSpotHealingIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    private fun syntheticBitmap():Bitmap=Bitmap.createBitmap(240,160,Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(80,100,120))
        Canvas(this).drawCircle(120f,80f,4f,Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.rgb(220,40,30) })
    }

    @Test fun spotHealingUsesLocalPixelsPreservesInputAndMatchesProjectAndPng()=runBlocking<Unit> {
        val source=syntheticBitmap();val original=IntArray(source.width*source.height).also { source.getPixels(it,0,source.width,0,0,source.width,source.height) }
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>();var output:File?=null;var folder:File?=null
        val sourceFile=File(context.cacheDir,"photo-spot-heal-${System.nanoTime()}.png")
        sourceFile.outputStream().use { check(source.compress(Bitmap.CompressFormat.PNG,100,it)) }
        val reference=ReferencedFile(Uri.fromFile(sourceFile),sourceFile.name,"image/png",ReferencedMediaType.Image,sourceFile.length(),widthPixels=source.width,heightPixels=source.height)
        val beforeBytes=sourceFile.readBytes()
        val target=PhotoPoint(.49f,.5f)
        val stroke=PhotoStroke(listOf(target,PhotoPoint(.51f,.5f)),22f/minOf(source.width,source.height),Color.WHITE,id="spot-target",spotHealing=true,cloneHardness=.85f)
        val document=PhotoDocument(strokes=listOf(stroke))
        try {
            val rendered=engine.render(source,document).also { bitmaps+=it }
            assertNotEquals(source.getPixel(120,80),rendered.getPixel(120,80))
            assertTrue(kotlin.math.abs(Color.red(rendered.getPixel(120,80))-80)<=5)
            assertTrue(kotlin.math.abs(Color.green(rendered.getPixel(120,80))-100)<=5)
            assertEquals(source.getPixel(160,80),rendered.getPixel(160,80))
            assertEquals(source.getPixel(75,80),rendered.getPixel(75,80))
            output=engine.export(reference,document,null)
            val exported=BitmapFactory.decodeFile(output.absolutePath).also { bitmaps+=it }
            assertTrue(rendered.sameAs(exported))
            val store=EditorProjectStore(context)
            val entry=store.savePhoto(reference,document)
            folder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            val restored=store.load(entry.id).photo!!
            assertTrue(restored.strokes.single().spotHealing)
            assertNull(restored.strokes.single().cloneSource)
            assertEquals(stroke.cloneHardness,restored.strokes.single().cloneHardness,0f)
            val restoredRender=engine.render(source,restored).also { bitmaps+=it }
            assertTrue(rendered.sameAs(restoredRender))
            val tiny=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).also { bitmaps+=it;it.eraseColor(Color.RED) }
            assertNull(photoSpotHealingSource(tiny,listOf(PhotoPoint(.5f,.5f)),12f,1f))
            val transparent=source.copy(Bitmap.Config.ARGB_8888,true).also { bitmaps+=it }
            Canvas(transparent).drawCircle(120f,80f,5f,Paint().apply { xfermode=PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
            val transparentRender=engine.render(transparent,document).also { bitmaps+=it }
            assertEquals(0,Color.alpha(transparentRender.getPixel(120,80)))
            assertArrayEquals(original,IntArray(source.width*source.height).also { source.getPixels(it,0,source.width,0,0,source.width,source.height) })
            assertArrayEquals(beforeBytes,sourceFile.readBytes())
        } finally {
            engine.releaseLayerCache();source.recycle();bitmaps.forEach { if(!it.isRecycled)it.recycle() }
            folder?.deleteRecursively();output?.delete();sourceFile.delete()
        }
    }

    @Test fun schema23PreservesSpotHealingAndSchema22StillLoadsManualHealing()=runBlocking<Unit> {
        val source=syntheticBitmap();val sourceFile=File(context.cacheDir,"photo-spot-schema-${System.nanoTime()}.png")
        sourceFile.outputStream().use { check(source.compress(Bitmap.CompressFormat.PNG,100,it)) };source.recycle()
        val reference=ReferencedFile(Uri.fromFile(sourceFile),sourceFile.name,"image/png",ReferencedMediaType.Image,sourceFile.length(),widthPixels=240,heightPixels=160)
        val store=EditorProjectStore(context);val folders=mutableListOf<File>()
        try {
            val spot=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.1f,Color.WHITE,id="spot-schema",spotHealing=true)
            val spotEntry=store.savePhoto(reference,PhotoDocument(strokes=listOf(spot)))
            val spotFolder=File(context.filesDir,"fast-edit-projects/${spotEntry.id}").also { folders+=it }
            val manifest=File(spotFolder,"manifest.json")
            val json=JSONObject(manifest.readText())
            assertEquals(23,json.getInt("version"))
            assertTrue(json.getJSONObject("payload").getJSONObject("document").getJSONArray("strokes").getJSONObject(0).getBoolean("spotHealing"))
            val roundTrip=store.load(spotEntry.id).photo!!.strokes.single()
            assertEquals(spot,roundTrip)
            json.put("version",22);manifest.writeText(json.toString())
            var rejected=false
            try { store.load(spotEntry.id) } catch (_:IllegalArgumentException) { rejected=true }
            assertTrue("schema22 must reject spot-healing data",rejected)

            val nestedSpot=PhotoStroke(listOf(PhotoPoint(.4f,.6f)),.08f,Color.WHITE,id="spot-snapshot",spotHealing=true,cloneHardness=.63f)
            val snapshot=PhotoDocument(strokes=listOf(nestedSpot))
            val versioned=PhotoDocument(versions=listOf(PhotoEditVersion("spot-version","Spot snapshot",1L,snapshot)))
            val versionEntry=store.savePhoto(reference,versioned)
            val versionFolder=File(context.filesDir,"fast-edit-projects/${versionEntry.id}").also { folders+=it }
            assertEquals(23,JSONObject(File(versionFolder,"manifest.json").readText()).getInt("version"))
            val loadedSnapshot=store.load(versionEntry.id).photo!!.versions.single().snapshot.strokes.single()
            assertEquals(nestedSpot,loadedSnapshot)

            val manual=PhotoStroke(listOf(PhotoPoint(.7f,.5f)),.15f,Color.WHITE,id="manual-heal",cloneSource=PhotoPoint(.25f,.5f),healing=true)
            val legacyDocument=PhotoDocument(strokes=listOf(manual),lensBlur=PhotoLensBlur(amount=.3f,bokeh=PhotoLensBlurBokeh.Ring))
            val manualEntry=store.savePhoto(reference,legacyDocument)
            val manualFolder=File(context.filesDir,"fast-edit-projects/${manualEntry.id}").also { folders+=it }
            val manualManifest=File(manualFolder,"manifest.json")
            assertEquals(22,JSONObject(manualManifest.readText()).getInt("version"))
            val legacyJson=JSONObject(manualManifest.readText())
            legacyJson.getJSONObject("payload").getJSONObject("document").getJSONArray("strokes").getJSONObject(0).remove("spotHealing")
            manualManifest.writeText(legacyJson.toString())
            val loadedManual=store.load(manualEntry.id).photo!!.strokes.single()
            assertTrue(loadedManual.healing)
            assertFalse(loadedManual.spotHealing)
            assertEquals(manual.cloneSource,loadedManual.cloneSource)
        } finally { folders.forEach { it.deleteRecursively() };sourceFile.delete() }
    }

    @Test fun spotHealingDraftCancelApplyUndoRedoDoesNotChangeSourceFile() {
        val (file,reference)=PhotoEditFixture.file(context);val original=file.readBytes()
        val initial=PhotoDocument(crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=12f)
        var latest=initial;var preview:PhotoDocument?=null
        var scenario:ActivityScenario<MainActivity>?=null
        var projectFolder:File?=null
        fun ready()=compose.waitUntil(12000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } }
        fun tap(x:Float,y:Float)=compose.onNodeWithTag("photo-canvas").performTouchInput { click(Offset(width*x,height*y)) }
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario!!.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it},onPreviewDocumentChanged={preview=it})
            } } }
            ready()
            compose.onNodeWithTag("photo-spot-heal-tool").performScrollTo().performClick()
            compose.onNodeWithTag("photo-spot-heal-size").performSemanticsAction(SemanticsActions.SetProgress) { it(.09f) }
            compose.onNodeWithTag("photo-spot-heal-hardness").performSemanticsAction(SemanticsActions.SetProgress) { it(.72f) }
            tap(.55f,.48f)
            compose.waitUntil(12000) { preview?.strokes?.any { it.spotHealing }==true }
            compose.runOnIdle {
                assertEquals(initial,latest)
                val draft=preview!!.strokes.filter { it.spotHealing }
                assertEquals(1,draft.size);assertTrue(draft.all { it.cloneSource==null && !it.healing })
                assertEquals(.72f,draft.last().cloneHardness,.015f)
            }
            compose.onNodeWithTag("photo-undo").assertIsNotEnabled()
            compose.onNodeWithTag("photo-redo").assertIsNotEnabled()
            compose.onNodeWithContentDescription("自動補正").assertIsNotEnabled()
            compose.onNodeWithContentDescription("自動").assertIsNotEnabled()
            compose.onNodeWithContentDescription("強化").assertIsNotEnabled()
            compose.onNodeWithTag("photo-spot-heal-cancel").performClick()
            compose.runOnIdle { assertEquals(initial,latest);assertNull(preview) }
            compose.onNodeWithTag("photo-spot-heal-tool").performScrollTo().performClick()
            compose.onNodeWithTag("photo-canvas").performTouchInput {
                swipe(Offset(width*.52f,height*.48f),Offset(width*.56f,height*.5f),350)
            }
            compose.waitUntil(12000) { preview?.strokes?.any { it.spotHealing }==true }
            compose.runOnIdle {
                val stroke=preview!!.strokes.single { it.spotHealing }
                assertTrue(stroke.points.size>1)
                assertTrue(stroke.points.size<=64)
                assertTrue(stroke.points.all { it.x in 0f..1f && it.y in 0f..1f })
            }
            compose.onNodeWithTag("photo-spot-heal-apply").performClick()
            ready()
            val applied=latest
            compose.runOnIdle { assertEquals(1,applied.strokes.count { it.spotHealing });assertNull(preview) }
            compose.onNodeWithTag("photo-undo").assertIsEnabled()
            val appliedSpotStrokes=applied.strokes.filter { it.spotHealing }
            val store=EditorProjectStore(context)
            val entry=runBlocking { store.savePhoto(reference,applied) }
            projectFolder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            val restored=runBlocking { store.load(entry.id).photo!! }
            assertEquals(appliedSpotStrokes,restored.strokes.filter { it.spotHealing })
            assertEquals(appliedSpotStrokes.single().cloneHardness,restored.strokes.single { it.spotHealing }.cloneHardness,0f)
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(applied,latest);assertTrue(latest.strokes.any { it.spotHealing }) }
            assertArrayEquals(original,file.readBytes())
        } finally { scenario?.close();projectFolder?.deleteRecursively();file.delete() }
    }
}
