package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoExtendedToneIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun extendedControlsRenderExportAndRestoreWithoutChangingSource()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        val bytes=original.readBytes()
        val engine=PhotoEditEngine(context)
        val tone=PhotoAdjustments(whites=-.4f,blacks=.3f,tint=.25f,vibrance=.6f)
        val layer=PhotoAdjustmentLayer(adjustments=tone,opacity=.5f)
        val document=PhotoDocument(all=tone,adjustmentLayers=listOf(layer))
        var entry:EditorProjectEntry?=null
        try {
            val source=engine.load(file)
            val preview=engine.render(source,document)
            val global=engine.render(source,PhotoDocument(all=tone))
            try { assertFalse(global.sameAs(preview)) } finally { global.recycle() }
            val regional=engine.render(source,PhotoDocument(subject=tone,selection=PhotoRegion(.5f,0f,1f,1f)))
            try {
                assertEquals(source.getPixel(0,0),regional.getPixel(0,0))
                assertNotEquals(source.getPixel(source.width-2,source.height/2),regional.getPixel(source.width-2,source.height/2))
            } finally { regional.recycle() }
            val output=engine.export(file,document,null)
            val decoded=BitmapFactory.decodeFile(output.absolutePath)
            try {
                assertTrue(preview.sameAs(decoded));assertFalse(source.sameAs(preview))
                entry=EditorProjectStore(context).savePhoto(file,document)
                val restored=EditorProjectStore(context).load(entry!!.id)
                assertEquals(tone,restored.photo!!.all)
                assertEquals(layer.adjustments,restored.photo.adjustmentLayers.single().adjustments)
                val loaded=engine.load(restored.file)
                val actual=engine.render(loaded,restored.photo)
                try { assertTrue(preview.sameAs(actual)) } finally { loaded.recycle();actual.recycle() }
                val manifest=File(context.filesDir,"fast-edit-projects/${entry!!.id}/manifest.json")
                val json=JSONObject(manifest.readText())
                val all=json.getJSONObject("payload").getJSONObject("document").getJSONObject("all")
                listOf("whites","blacks","tint","vibrance").forEach { all.remove(it) }
                manifest.writeText(json.toString())
                assertEquals(PhotoAdjustments(),EditorProjectStore(context).load(entry!!.id).photo!!.all)
                assertArrayEquals(bytes,original.readBytes())
            } finally { source.recycle();preview.recycle();decoded.recycle();output.delete() }
        } finally { engine.releaseLayerCache();original.delete();entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
    @Test fun commonPanelCancelsDraftAndAppliesAsOneUndo() {
        val (original,file)=PhotoEditFixture.file(context)
        var latest=PhotoDocument()
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun change(tag:String,value:Float) {
            compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{},{},onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            change("photo-whites",-.4f);change("photo-blacks",.3f);change("photo-tint",.25f);change("photo-vibrance",.6f)
            compose.waitForIdle()
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"photo-extended-tone-20261026.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } }
            finally { screenshot.recycle() }
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(PhotoAdjustments(),latest.all) }
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            change("photo-whites",-.4f);change("photo-blacks",.3f);change("photo-tint",.25f);change("photo-vibrance",.6f)
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(.6f,latest.all.vibrance,.0001f);assertEquals(-.4f,latest.all.whites,.0001f) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(PhotoAdjustments(),latest.all) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(.3f,latest.all.blacks,.0001f) }
        } finally { scenario.close();original.delete() }
    }
}
