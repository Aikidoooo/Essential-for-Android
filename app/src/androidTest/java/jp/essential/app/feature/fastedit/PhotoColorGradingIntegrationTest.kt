package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoColorGradingIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun regionalAndAdjustmentPixelsExportAndRestoreWithLegacyDefaults()=runBlocking<Unit> {
        val (file,reference)=PhotoEditFixture.file(context);val original=file.readBytes()
        val engine=PhotoEditEngine(context);var entry:EditorProjectEntry?=null
        val source=engine.load(reference)
        val grading=PhotoColorGrading(PhotoGrade(0f,.6f),PhotoGrade(120f,.4f,.1f),PhotoGrade(240f,.7f),PhotoGrade(30f,.1f),.8f,-.2f)
        try {
            val region=PhotoRegion(0f,0f,.5f,1f)
            val document=PhotoDocument(subject=PhotoAdjustments(grading=grading),selection=region)
            val output=engine.render(source,document)
            try {
                val x=source.width/4;val y=source.height/2
                val expected=PhotoToneMapping(PhotoAdjustments(grading=grading)).apply(source.getPixel(x,y))
                assertEquals(expected,output.getPixel(x,y))
                assertEquals(source.getPixel(source.width*3/4,y),output.getPixel(source.width*3/4,y))
            } finally { output.recycle() }
            val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(grading=grading))
            val layered=PhotoDocument(all=PhotoAdjustments(grading=grading)).appendAdjustment(adjustment)
            val preview=engine.render(source,layered);val exported=engine.export(reference,layered,null)
            try {
                val decoded=BitmapFactory.decodeFile(exported.absolutePath)
                try { assertTrue(preview.sameAs(decoded)) } finally { decoded.recycle() }
                entry=EditorProjectStore(context).savePhoto(reference,layered)
                assertEquals(layered,EditorProjectStore(context).load(entry!!.id).photo)
                val manifest=File(context.filesDir,"fast-edit-projects/${entry!!.id}/manifest.json");val json=JSONObject(manifest.readText())
                val saved=json.getJSONObject("payload").getJSONObject("document")
                listOf("all","subject","background").forEach { saved.getJSONObject(it).remove("grading") }
                saved.getJSONArray("adjustmentLayers").getJSONObject(0).getJSONObject("adjustments").remove("grading")
                manifest.writeText(json.toString())
                val old=EditorProjectStore(context).load(entry!!.id).photo!!
                assertEquals(PhotoColorGrading(),old.all.grading);assertEquals(PhotoColorGrading(),old.adjustmentLayers.single().adjustments.grading)
                assertArrayEquals(original,file.readBytes())
            } finally { preview.recycle();exported.delete() }
        } finally { source.recycle();engine.releaseLayerCache();file.delete();entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
    @Test fun wheelCancelDraftUndoAndSharedAdjustmentPanelWork() {
        val (file,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(adjustmentLayers=listOf(PhotoAdjustmentLayer()));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun progress(tag:String,value:Float) { compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) } }
        fun open() { compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick();compose.onNodeWithTag("photo-color-section-3").performScrollTo().performClick() }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } }
            open();compose.onNodeWithTag("photo-grading-wheel").performScrollTo().performTouchInput { down(center);moveBy(Offset(width*.3f,0f),100);cancel() }
            compose.onNodeWithTag("photo-grading-wheel").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"0度、0%"))
            compose.onNodeWithTag("photo-grading-wheel").performTouchInput { down(center+Offset(width*.35f,0f));moveBy(Offset(0f,height*.1f),100);up() }
            compose.runOnIdle { assertEquals(initial,latest) }
            progress("photo-grading-hue",240f);progress("photo-grading-saturation",.5f)
            progress("photo-grading-blending",.7f);progress("photo-grading-balance",-.2f)
            compose.onNodeWithTag("photo-grading-wheel").performScrollTo()
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"photo-color-grading.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(240f,latest.all.grading.shadows.hue,0f);assertEquals(.5f,latest.all.grading.shadows.saturation,0f) }
            val applied=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(applied,latest) }
            open();progress("photo-grading-hue",20f);compose.onNodeWithTag("editor-cancel").performClick();compose.runOnIdle { assertEquals(applied,latest) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            // 外側の縦スクロールを先に合わせ、内側の横タブを実タップする。
            compose.onNodeWithTag("photo-adjustment-section-3").onParent().performScrollTo()
            compose.onNodeWithTag("photo-adjustment-section-3").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            progress("photo-grading-hue",120f);progress("photo-grading-saturation",.4f)
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(applied.all,latest.all);assertEquals(120f,latest.adjustmentLayers.single().adjustments.grading.shadows.hue,0f) }
        } finally { scenario.close();file.delete() }
    }
}
