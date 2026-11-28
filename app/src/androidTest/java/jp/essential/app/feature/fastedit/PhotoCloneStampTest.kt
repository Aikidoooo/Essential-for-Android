package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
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
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoCloneStampTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun bitmap()=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888).apply {
        for(y in 0 until height)for(x in 0 until width)setPixel(x,y,Color.rgb(x,y*2,(x+y)%256))
    }
    @Test fun cloneSamplesFrozenCompositeAndHonorsOpacityMasksAndSourceBounds()=runBlocking<Unit> {
        val source=bitmap();val original=IntArray(200*100).also { source.getPixels(it,0,200,0,0,200,100) }
        val engine=PhotoEditEngine(context)
        val stroke=PhotoStroke(listOf(PhotoPoint(.4f,.5f),PhotoPoint(.8f,.5f)),.2f,Color.WHITE,cloneSource=PhotoPoint(.2f,.5f))
        suspend fun pixel(value:PhotoStroke,x:Int,y:Int,mask:PhotoLayerMask?=null):Int {
            val document=PhotoDocument().appendStroke(value).let { if(mask==null)it else it.copy(layerMasks=mapOf("stroke:${value.id}" to mask)) }
            val output=engine.render(source,document)
            try { return output.getPixel(x,y) } finally { output.recycle() }
        }
        try {
            assertEquals(source.getPixel(120,50),pixel(stroke,160,50))
            assertEquals(source.getPixel(20,10),pixel(stroke,20,10))
            assertEquals(140.0,Color.red(pixel(stroke.copy(opacity=.5f),160,50)).toDouble(),1.0)
            assertEquals(source.getPixel(160,50),pixel(stroke,160,50,PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))))
            assertEquals(source.getPixel(80,50),pixel(stroke.copy(cloneSource=PhotoPoint(-.5f,.5f)),80,50))
            val hard=pixel(stroke,174,50);val soft=pixel(stroke.copy(cloneHardness=0f),174,50)
            assertEquals(source.getPixel(174,50),hard);assertTrue(Color.red(soft)<Color.red(hard))
            val after=IntArray(200*100).also { source.getPixels(it,0,200,0,0,200,100) }
            assertArrayEquals(original,after)
            source.setPixel(120,50,Color.TRANSPARENT)
            assertEquals(source.getPixel(160,50),pixel(stroke,160,50))
            assertEquals(Color.TRANSPARENT,source.getPixel(120,50))
            assertThrows(IllegalArgumentException::class.java) { stroke.copy(erase=true) }
            assertThrows(IllegalArgumentException::class.java) { stroke.copy(points=List(2049) { PhotoPoint(0f,0f) }) }
        } finally { source.recycle();engine.releaseLayerCache() }
    }
    @Test fun cloneLayerStylesGeometryPngAndNewLegacySaveArePreserved()=runBlocking<Unit> {
        val source=bitmap();val file=File(context.cacheDir,"clone-source-${System.nanoTime()}.png")
        file.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) };val bytes=file.readBytes()
        val reference=ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=200,heightPixels=100)
        val stroke=PhotoStroke(listOf(PhotoPoint(.6f,.4f),PhotoPoint(.8f,.5f)),.2f,Color.WHITE,opacity=.7f,cloneSource=PhotoPoint(.2f,.3f),cloneHardness=.5f)
        val document=PhotoDocument(crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=12f).appendStroke(stroke)
        val engine=PhotoEditEngine(context);var entry:EditorProjectEntry?=null
        try {
            val layer=document.layers().single()
            val duplicated=document.duplicateLayer(layer)
            assertEquals(stroke.cloneSource,duplicated.strokes.last().cloneSource)
            assertEquals(stroke.cloneHardness,duplicated.strokes.last().cloneHardness,0f)
            assertEquals(1,duplicated.removeLayer(duplicated.layers().last()).strokes.size)
            val preview=engine.render(source,document);val output=engine.export(reference,document,null)
            try {
                val png=BitmapFactory.decodeFile(output.absolutePath)
                try { assertTrue(preview.sameAs(png)) } finally { png.recycle() }
                entry=EditorProjectStore(context).savePhoto(reference,document)
                assertEquals(document,EditorProjectStore(context).load(entry!!.id).photo)
                val manifest=File(context.filesDir,"fast-edit-projects/${entry!!.id}/manifest.json");val json=JSONObject(manifest.readText())
                json.getJSONObject("payload").getJSONObject("document").getJSONArray("strokes").getJSONObject(0).remove("clone")
                manifest.writeText(json.toString())
                val old=EditorProjectStore(context).load(entry!!.id).photo!!.strokes.single()
                assertNull(old.cloneSource);assertEquals(1f,old.cloneHardness,0f)
                assertArrayEquals(bytes,file.readBytes())
            } finally { preview.recycle();output.delete() }
        } finally { source.recycle();file.delete();engine.releaseLayerCache();entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
    @Test fun samplingAlignedStrokesCancelAndUndoUseTransformedSourceCoordinates() {
        val (file,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=12f);var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun ready() { compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } } }
        fun tap(x:Float,y:Float) { compose.onNodeWithTag("photo-canvas").performTouchInput { click(Offset(width*x,height*y)) } }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            ready();compose.onNodeWithContentDescription("スタンプ").performScrollTo().performClick()
            tap(.25f,.3f);compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-clone-size").performSemanticsAction(SemanticsActions.SetProgress) { it(.15f) }
            tap(.7f,.7f);ready()
            val sample=photoSourcePoint(PhotoPoint(.25f,.3f),initial,640f/420)
            compose.runOnIdle { assertEquals(1,latest.strokes.size);assertEquals(sample.x,latest.strokes.single().cloneSource!!.x,.003f);assertEquals(sample.y,latest.strokes.single().cloneSource!!.y,.003f) }
            val first=latest.strokes.single();val delta=PhotoPoint(first.points.first().x-first.cloneSource!!.x,first.points.first().y-first.cloneSource!!.y)
            tap(.8f,.7f);ready()
            compose.runOnIdle { val second=latest.strokes.last();assertEquals(second.points.first().x-delta.x,second.cloneSource!!.x,.003f);assertEquals(second.points.first().y-delta.y,second.cloneSource!!.y,.003f) }
            compose.onNodeWithTag("photo-canvas").performTouchInput { down(center);moveBy(Offset(width*.1f,0f),120);cancel() }
            compose.runOnIdle { assertEquals(2,latest.strokes.size) }
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"photo-clone-stamp.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            compose.onNodeWithTag("photo-canvas").performTouchInput { down(center);moveBy(Offset(width*.1f,0f),100) }
            compose.onNodeWithText("完了").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithTag("photo-canvas").performTouchInput { cancel() }
            compose.runOnIdle { assertEquals(2,latest.strokes.size) }
            repeat(2) { compose.onNodeWithContentDescription("元に戻す").performClick() };compose.runOnIdle { assertEquals(initial,latest) }
            repeat(2) { compose.onNodeWithContentDescription("やり直す").performClick() };compose.runOnIdle { assertEquals(2,latest.strokes.size) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-clone-hardness").performScrollTo().assertExists()
            compose.onNodeWithTag("photo-layer-color-picker").assertDoesNotExist()
            compose.onNodeWithTag("editor-cancel").performClick();compose.runOnIdle { assertEquals(2,latest.strokes.size) }
        } finally { scenario.close();file.delete() }
    }
}
