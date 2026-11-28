package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoGuidedPerspectiveIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun drawnGuidesApplyUndoSaveAndExportAsRenderedPixels()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        val originalBytes=original.readBytes()
        var document=PhotoDocument()
        var preview:PhotoDocument?=null
        var entry:EditorProjectEntry?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        val engine=PhotoEditEngine(context)
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{},{},onDocumentChanged={document=it},onPreviewDocumentChanged={preview=it})
            } } }
            compose.waitUntil(8000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().singleOrNull()?.let { it.config[SemanticsProperties.StateDescription]=="表示中" }==true
            }
            compose.onNodeWithContentDescription("切り抜き").performScrollTo().performClick()
            compose.onNodeWithTag("photo-guided-perspective-toggle").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-guided-perspective-finish").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            drawLine(.1f,.26f,.9f,.36f)
            compose.waitUntil(8000) { preview?.guidedLines?.size==1 }
            drawLine(.1f,.7f,.9f,.77f)
            compose.waitUntil(8000) { preview?.guidedLines?.size==2 && preview?.guidedWarp!=null }
            val guided=requireNotNull(preview)
            assertEquals(2,guided.guidedLines.size)
            assertNotNull(guided.guidedWarp)
            compose.onNodeWithTag("photo-guided-perspective-finish").performClick()
            compose.onNodeWithTag("photo-constrain-crop-toggle").performClick()
            compose.waitUntil(8000) { preview?.constrainCrop==true }
            compose.onNodeWithTag("photo-geometry-apply").performClick()
            compose.waitUntil(8000) { document.guidedLines.size==2 && document.guidedWarp!=null && document.constrainCrop }
            val applied=document
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(8000) { document==PhotoDocument() }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(8000) { document==applied }

            entry=EditorProjectStore(context).savePhoto(file,document)
            val store=EditorProjectStore(context)
            assertEquals(document,store.load(entry!!.id).photo)
            val manifest=File(context.filesDir,"fast-edit-projects/${entry!!.id}/manifest.json")
            val savedManifest=org.json.JSONObject(manifest.readText())
            assertEquals(7,savedManifest.getInt("version"))
            savedManifest.put("version",6).getJSONObject("payload").getJSONObject("document").remove("constrainCrop")
            manifest.writeText(savedManifest.toString())
            assertEquals(applied.copy(constrainCrop=false),store.load(entry!!.id).photo)
            val source=engine.load(file)
            val uncorrected=engine.render(source,PhotoDocument())
            val rendered=engine.render(source,document)
            val output=engine.export(file,document,null)
            val decoded=BitmapFactory.decodeFile(output.absolutePath)
            try {
                assertTrue(rendered.sameAs(decoded))
                assertFalse(uncorrected.sameAs(rendered))
                for(y in 0 until decoded.height)for(x in 0 until decoded.width)assertEquals("空白画素 $x,$y",255,decoded.getPixel(x,y) ushr 24)
                assertArrayEquals(originalBytes,original.readBytes())
            } finally { source.recycle();uncorrected.recycle();rendered.recycle();decoded.recycle();output.delete() }
        } finally {
            scenario.close()
            original.delete()
            entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            engine.releaseLayerCache()
        }
    }

    private fun drawLine(x1:Float,y1:Float,x2:Float,y2:Float) {
        compose.onNodeWithTag("photo-canvas").performTouchInput {
            down(Offset(width*x1,height*y1))
            moveBy(Offset(width*(x2-x1),height*(y2-y1)),180)
            up()
        }
    }
}
