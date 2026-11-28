package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoTextParagraphIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun alignmentAndSpacingChangeActualPixelsAndPngWithoutChangingSource()=runBlocking<Unit> {
        val engine=PhotoEditEngine(context)
        val source=Bitmap.createBitmap(400,300,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        sourceFile.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) }
        val sourceBytes=sourceFile.readBytes()
        val bitmaps=mutableListOf<Bitmap>()
        val files=mutableListOf<File>()
        fun bounds(bitmap:Bitmap,from:Int,to:Int):android.graphics.Rect {
            var left=400;var right=-1;var top=300;var bottom=-1
            for(y in from until to)for(x in 0 until 400)if(Color.red(bitmap.getPixel(x,y))>200) {
                left=minOf(left,x);right=maxOf(right,x);top=minOf(top,y);bottom=maxOf(bottom,y)
            }
            assertTrue(right>=left)
            return android.graphics.Rect(left,top,right+1,bottom+1)
        }
        try {
            val text=PhotoText("HHHH\nHH",y=.3f,size=.1f,bold=false)
            for(alignment in PhotoTextAlignment.entries) {
                val document=PhotoDocument(texts=listOf(text.copy(alignment=alignment)))
                val rendered=engine.render(source,document).also { bitmaps+=it }
                val first=bounds(rendered,30,93);val second=bounds(rendered,95,150)
                when(alignment) {
                    PhotoTextAlignment.Left -> { assertTrue(first.left>=200);assertEquals(first.left,second.left) }
                    PhotoTextAlignment.Center -> { assertTrue(first.left<200 && first.right>200);assertTrue(second.left>first.left);assertTrue(second.right<first.right) }
                    PhotoTextAlignment.Right -> { assertTrue(first.right<=200);assertEquals(first.right,second.right) }
                }
                val spaced=engine.render(source,document.copy(texts=listOf(text.copy(alignment=alignment,lineSpacing=2f)))).also { bitmaps+=it }
                assertEquals(first,bounds(spaced,30,93))
                val secondSpaced=bounds(spaced,130,190)
                assertEquals(32,secondSpaced.top-second.top)
                assertEquals(second.left,secondSpaced.left)
                val png=engine.export(reference,document.copy(texts=listOf(text.copy(alignment=alignment,lineSpacing=2f))),null).also { files+=it }
                val decoded=BitmapFactory.decodeFile(png.absolutePath).also { bitmaps+=it }
                assertTrue(spaced.sameAs(decoded))
            }
            val baseText=PhotoText("mix",y=.5f,size=.1f,bold=false)
            val baseRender=engine.render(source,PhotoDocument(texts=listOf(baseText))).also { bitmaps+=it }
            val styledDocument=PhotoDocument(texts=listOf(baseText.copy(italic=true,allCaps=true,tracking=.3f,
                verticalPosition=PhotoTextVerticalPosition.Superscript,underline=true,strikethrough=true)))
            val styledRender=engine.render(source,styledDocument).also { bitmaps+=it }
            assertFalse(baseRender.sameAs(styledRender))
            val styledPng=engine.export(reference,styledDocument,null).also { files+=it }
            val styledExport=BitmapFactory.decodeFile(styledPng.absolutePath).also { bitmaps+=it }
            assertTrue(styledRender.sameAs(styledExport))
            assertEquals(Color.BLACK,source.getPixel(200,80))
            assertArrayEquals(sourceBytes,sourceFile.readBytes())
        } finally { engine.releaseLayerCache();source.recycle();bitmaps.forEach { it.recycle() };files.forEach { it.delete() };sourceFile.delete() }
    }

    @Test fun paragraphUiCancelOneUndoAndNewOldSnapshotsStayConnected()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context)
        val original=source.readBytes()
        val initial=PhotoDocument(texts=listOf(PhotoText("段落\n文字",rotation=15f)))
        var latest=initial
        var folder:File?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open()=compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
        fun edit() {
            compose.onNodeWithTag("photo-text-align-Right").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-line-spacing").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(1.8f) }
            compose.onNodeWithTag("photo-text-italic").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-all-caps").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-underline").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-strikethrough").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-position-Subscript").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-tracking").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.35f) }
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            open();edit();compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();edit()
            val screenshot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-text-paragraph.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                assertEquals(PhotoTextAlignment.Right,latest.texts.single().alignment)
                assertEquals(1.8f,latest.texts.single().lineSpacing,.001f)
                assertTrue(latest.texts.single().italic)
                assertTrue(latest.texts.single().allCaps)
                assertTrue(latest.texts.single().underline)
                assertTrue(latest.texts.single().strikethrough)
                assertEquals(PhotoTextVerticalPosition.Subscript,latest.texts.single().verticalPosition)
                assertEquals(.35f,latest.texts.single().tracking,.01f)
            }
            val committed=latest
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(committed,latest) }
            val store=EditorProjectStore(context);val entry=store.savePhoto(file,committed)
            folder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            assertEquals(committed.texts,store.load(entry.id).photo!!.texts)
            val manifest=File(folder,"manifest.json");val json=JSONObject(manifest.readText())
            assertEquals(15,json.getInt("version"))
            val text=json.getJSONObject("payload").getJSONObject("document").getJSONArray("texts").getJSONObject(0)
            text.remove("alignment");text.remove("lineSpacing");text.remove("italic");text.remove("allCaps");text.remove("tracking")
            text.remove("verticalPosition");text.remove("underline");text.remove("strikethrough")
            json.put("version",14);manifest.writeText(json.toString())
            val legacy=store.load(entry.id).photo!!.texts.single()
            assertEquals(initial.texts.single(),legacy)
            assertArrayEquals(original,source.readBytes())
        } finally { scenario.close();folder?.deleteRecursively();source.delete() }
    }
}
