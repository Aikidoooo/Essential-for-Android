package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.tan

class PhotoStraightenIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun actualPixelsMatchInverseCoordinatesAndPngRestoresGeometry()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888)
        for(y in 0 until 100)for(x in 0 until 200)source.setPixel(x,y,Color.rgb(x,y*2,100))
        val engine=PhotoEditEngine(context)
        try {
            for(angle in listOf(-30f,20f))for(rotation in 0..3) {
                val document=PhotoDocument(straighten=angle,rotation=rotation,mirror=true)
                val output=engine.render(source,document)
                try {
                    assertEquals(if(rotation%2==0)200 else 100,output.width)
                    assertEquals(if(rotation%2==0)100 else 200,output.height)
                    for(u in listOf(.2f,.5f,.8f))for(v in listOf(.2f,.5f,.8f)) {
                        val x=(u*output.width).toInt();val y=(v*output.height).toInt()
                        val point=photoSourcePoint(PhotoPoint((x+.5f)/output.width,(y+.5f)/output.height),document,2f)
                        val pixel=output.getPixel(x,y)
                        assertEquals(point.x*200-.5,Color.red(pixel).toDouble(),2.0)
                        assertEquals((point.y*100-.5)*2,Color.green(pixel).toDouble(),2.0)
                        assertEquals(255,Color.alpha(pixel))
                    }
                } finally { output.recycle() }
            }
        } finally { source.recycle() }
        val (original,file)=PhotoEditFixture.file(context)
        val bytes=original.readBytes()
        var entry:EditorProjectEntry?=null
        try {
            val document=PhotoDocument(crop=PhotoRegion(.1f,.1f,.9f,.9f),straighten=12.5f,rotation=1,flip=true)
            val loaded=engine.load(file);val preview=engine.render(loaded,document)
            val output=engine.export(file,document,null);val decoded=BitmapFactory.decodeFile(output.absolutePath)
            try {
                assertTrue(preview.sameAs(decoded))
                entry=EditorProjectStore(context).savePhoto(file,document)
                val store=EditorProjectStore(context)
                assertEquals(document,store.load(entry!!.id).photo)
                val manifest=File(context.filesDir,"fast-edit-projects/${entry!!.id}/manifest.json")
                val json=JSONObject(manifest.readText());json.getJSONObject("payload").getJSONObject("document").remove("straighten")
                manifest.writeText(json.toString())
                assertEquals(0f,store.load(entry!!.id).photo!!.straighten,0f)
                assertArrayEquals(bytes,original.readBytes())
            } finally { loaded.recycle();preview.recycle();decoded.recycle();output.delete() }
        } finally { original.delete();entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };engine.releaseLayerCache() }
    }
    @Test fun cropPanelPreviewsCancelsAndAppliesOneUndo() {
        val (original,file)=PhotoEditFixture.file(context)
        var latest=PhotoDocument()
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun configure() {
            compose.onNodeWithContentDescription("切り抜き").performScrollTo().performClick()
            compose.onNodeWithTag("photo-crop-ratio-1:1").performClick()
            compose.onNodeWithTag("photo-straighten").performSemanticsAction(SemanticsActions.SetProgress) { it(12.5f) }
            compose.onNodeWithContentDescription("90°回転").performClick()
            compose.onNodeWithContentDescription("ミラー").performClick()
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{},{},onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            configure();compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(PhotoDocument(),latest) }
            configure()
            compose.waitUntil(8000) { compose.onNodeWithTag("photo-canvas").fetchSemanticsNode().config[SemanticsProperties.StateDescription]=="表示中" }
            compose.waitForIdle()
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"photo-straighten-20261026.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } }
            finally { screenshot.recycle() }
            compose.onNodeWithTag("photo-geometry-apply").performClick()
            compose.runOnIdle { assertEquals(12.5f,latest.straighten,0f);assertEquals(1,latest.rotation);assertTrue(latest.mirror) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(PhotoDocument(),latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(12.5f,latest.straighten,0f) }
        } finally { scenario.close();original.delete() }
    }
    @Test fun autoStraightenFlowsThroughWorkspaceUndoProjectAndPng()=runBlocking<Unit> {
        val bitmap=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.WHITE;strokeWidth=8f;style=Paint.Style.STROKE }
        val angle=6.0
        val slope=tan(Math.toRadians(angle)).toFloat()
        val centerY=120f
        Canvas(bitmap).apply {
            drawColor(Color.rgb(32,36,42))
            drawLine(12f,centerY+slope*(12f-160f),308f,centerY+slope*(308f-160f),paint)
        }
        val original=File(context.cacheDir,"photo-auto-straighten-${System.nanoTime()}.png")
        original.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
        val bytes=original.readBytes()
        val file=ReferencedFile(Uri.fromFile(original),original.name,"image/png",ReferencedMediaType.Image,original.length(),widthPixels=320,heightPixels=240)
        var latest=PhotoDocument()
        var latestPreview:PhotoDocument?=null
        var entry:EditorProjectEntry?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        val engine=PhotoEditEngine(context)
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{},{},onDocumentChanged={latest=it},onPreviewDocumentChanged={latestPreview=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("切り抜き").performScrollTo().performClick()
            compose.onNodeWithContentDescription("90°回転").performClick()
            compose.onNodeWithContentDescription("ミラー").performClick()
            compose.onNodeWithTag("photo-auto-straighten").performClick()
            compose.waitUntil(8000) { latestPreview?.straighten?.let { abs(it+angle.toFloat())<.7f }==true }
            compose.waitUntil(8000) { !compose.onNodeWithTag("photo-auto-straighten").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
            compose.onNodeWithTag("photo-geometry-apply").performClick()
            compose.waitUntil(8000) { abs(latest.straighten+angle.toFloat())<.7f && latest.rotation==1 && latest.mirror }
            val applied=latest
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(8000) { latest==PhotoDocument() }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(8000) { latest==applied }

            entry=EditorProjectStore(context).savePhoto(file,latest)
            assertEquals(latest,EditorProjectStore(context).load(entry!!.id).photo)
            val loaded=engine.load(file)
            val preview=engine.render(loaded,latest)
            val output=engine.export(file,latest,null)
            val decoded=BitmapFactory.decodeFile(output.absolutePath)
            try { assertTrue(preview.sameAs(decoded)) }
            finally { loaded.recycle();preview.recycle();decoded.recycle();output.delete() }
            assertArrayEquals(bytes,original.readBytes())
        } finally {
            scenario.close()
            engine.releaseLayerCache()
            original.delete()
            entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
