package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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

class PhotoUnifiedLayersTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun change(tag:String,value:Float)=compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }

    @Test fun multiSelectionMovesTogetherAndStopsAtStackEdge() {
        val (source, file) = PhotoEditFixture.file(context)
        val texts = listOf("base", "middle", "top").map { PhotoText(it, id = it) }
        val initial = PhotoDocument(texts = texts)
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        PhotoEditWorkspace(file, {}, {}, initialDocument = initial, onDocumentChanged = { latest = it })
                    }
                }
            }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-multiple").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-layer-2").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-layer-1").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-multi-forward").assertIsNotEnabled()
            compose.onNodeWithTag("photo-layer-multi-backward").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-multi-backward").assertIsNotEnabled()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                assertEquals(listOf("text:middle", "text:top", "text:base"), latest.layers().map { it.key })
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial, latest) }
        } finally {
            scenario.close()
            source.delete()
        }
    }

    @Test fun movingLayerForwardAndDeletingItCanBeUndoneIndependently() {
        val (source, file) = PhotoEditFixture.file(context)
        val back = PhotoText("背景の文字", id = "back-text")
        val front = PhotoText("前景の文字", id = "front-text")
        val initial = PhotoDocument(texts = listOf(back, front))
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        PhotoEditWorkspace(file, {}, {}, initialDocument = initial, onDocumentChanged = { latest = it })
                    }
                }
            }
            fun selectBackText() {
                compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
                compose.onNodeWithTag("photo-text-layer-0").performScrollTo().performClick()
            }
            fun assertOrder(vararg keys: String) {
                compose.runOnIdle { assertEquals(keys.toList(), latest.layers().map { it.key }) }
            }

            selectBackText()
            compose.onNodeWithTag("photo-layer-forward").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            assertOrder("text:front-text", "text:back-text")

            selectBackText()
            compose.onNodeWithTag("photo-layer-delete").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            assertOrder("text:front-text")

            compose.onNodeWithContentDescription("元に戻す").performClick()
            assertOrder("text:front-text", "text:back-text")
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial, latest) }
        } finally {
            scenario.close()
            source.delete()
        }
    }

    @Test fun mixedRowsTextEditsAndOrderCancelApplyAndUndoTogether() {
        val (source,file)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(imageLayers=listOf(PhotoImageLayer(file)),
            strokes=listOf(PhotoStroke(listOf(PhotoPoint(.2f,.2f)),.1f,Color.RED)),texts=listOf(PhotoText("見出し")))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-image-layer-0").assertExists()
            compose.onNodeWithTag("photo-stroke-layer-0").assertExists()
            compose.onNodeWithTag("photo-text-layer-0").assertExists()
            change("photo-layer-opacity",.4f)
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-text").performScrollTo().performTextReplacement("編集した文字")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            change("photo-layer-rotation",25f)
            compose.onNodeWithTag("photo-add-image-layer").assertIsDisplayed()
            compose.onNodeWithTag("photo-text-layer-0").assertIsDisplayed()
            compose.onNodeWithTag("photo-layer-backward").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-backward").performClick()
            compose.onNodeWithTag("photo-layer-duplicate").performClick()
            compose.onNodeWithTag("photo-apply").assertIsDisplayed()
            val screenshot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-unified-layers-20261025.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                assertEquals(2,latest.texts.size)
                assertEquals("編集した文字",latest.texts.first().text)
                assertEquals(25f,latest.texts.first().rotation,.01f)
                assertNotEquals(latest.texts[0].id,latest.texts[1].id)
                assertTrue(latest.layers().first() is PhotoLayer.Text)
                assertEquals(initial.strokes,latest.strokes)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(2,latest.texts.size) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun mixedRenderOrderOpacityEraserAndPngUseSamePixels()=runBlocking<Unit> {
        val files=mutableListOf<File>();val bitmaps=mutableListOf<Bitmap>();val engine=PhotoEditEngine(context)
        try {
            fun solid(color:Int):ReferencedFile {
                val bitmap=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                val file=File(context.cacheDir,"unified-layer-${System.nanoTime()}.png").also { files+=it }
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
                return ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=100,heightPixels=100)
            }
            val base=solid(Color.BLUE);val red=PhotoImageLayer(solid(Color.RED),scale=1f)
            val stroke=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.4f,Color.GREEN)
            val text=PhotoText("A",y=.9f,size=.3f)
            val original=engine.load(base).also { bitmaps+=it }
            suspend fun draw(document:PhotoDocument)=engine.render(original,document).also { bitmaps+=it }
            val legacy=PhotoDocument(imageLayers=listOf(red),strokes=listOf(stroke),texts=listOf(text))
            assertEquals(Color.GREEN,draw(legacy).getPixel(50,50))
            val imageTop=legacy.moveLayer("image:${red.id}",2)
            assertEquals(Color.RED,draw(imageTop).getPixel(50,50))
            val covering=draw(imageTop)
            assertEquals(Color.RED,covering.getPixel(50,82))
            val hidden=imageTop.styleLayer(PhotoLayer.Image(red),visible=false)
            assertEquals(Color.GREEN,draw(hidden).getPixel(50,50))
            val half=hidden.styleLayer(PhotoLayer.Stroke(stroke),opacity=.5f)
            val blended=draw(half).getPixel(50,50)
            assertTrue(Color.green(blended) in 126..129);assertTrue(Color.blue(blended) in 126..129)
            val eraser=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.2f,Color.WHITE,erase=true,opacity=.5f)
            val erased=imageTop.appendStroke(eraser)
            assertTrue(Color.alpha(draw(erased).getPixel(50,50)) in 126..129)
            assertEquals(Color.RED,draw(erased.moveLayer("stroke:${eraser.id}",-1)).getPixel(50,50))
            val exported=engine.export(base,erased,null).also { files+=it }
            val decoded=BitmapFactory.decodeFile(exported.absolutePath).also { bitmaps+=it }
            assertTrue(draw(erased).sameAs(decoded))
            assertEquals(Color.BLUE,original.getPixel(50,50))
        } finally { engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() };files.forEach { it.delete() } }
    }

    @Test fun newLayerMetadataRestoresAndOldManifestRetainsLegacyOrder()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context)
        var directory:File?=null
        val engine=PhotoEditEngine(context)
        val bitmaps=mutableListOf<Bitmap>()
        try {
            val image=PhotoImageLayer(file)
            val stroke=PhotoStroke(listOf(PhotoPoint(.4f,.3f)),.08f,Color.RED,visible=false,opacity=.4f,blend=PhotoBlendMode.Screen)
            val text=PhotoText("保存",rotation=32f,font="serif",bold=false,opacity=.7f)
            val document=PhotoDocument(imageLayers=listOf(image),strokes=listOf(stroke),texts=listOf(text)).moveLayer("text:${text.id}",-2)
            val store=EditorProjectStore(context);val entry=store.savePhoto(file,document)
            val folder=File(context.filesDir,"fast-edit-projects/${entry.id}").also { directory=it }
            val restored=store.load(entry.id).photo!!
            assertEquals(document.texts,restored.texts);assertEquals(document.strokes,restored.strokes)
            assertEquals(document.layerOrder,restored.layerOrder)
            val original=engine.load(file).also { bitmaps+=it }
            val restoredSource=engine.load(store.load(entry.id).file).also { bitmaps+=it }
            val a=engine.render(original,document).also { bitmaps+=it }
            val b=engine.render(restoredSource,restored).also { bitmaps+=it }
            assertTrue(a.sameAs(b))
            val manifest=File(folder,"manifest.json")
            val json=JSONObject(manifest.readText());val payload=json.getJSONObject("payload").getJSONObject("document")
            payload.remove("order")
            for(name in listOf("strokes","texts")) {
                val values=payload.getJSONArray(name)
                for(i in 0 until values.length())for(key in listOf("id","visible","opacity","blend","rotation","font","bold"))values.getJSONObject(i).remove(key)
            }
            manifest.writeText(json.toString())
            val old=store.load(entry.id).photo!!
            assertTrue(old.layers()[0] is PhotoLayer.Image);assertTrue(old.layers()[1] is PhotoLayer.Stroke);assertTrue(old.layers()[2] is PhotoLayer.Text)
            assertTrue(old.strokes.single().visible);assertEquals(1f,old.texts.single().opacity,0f)
            assertEquals("sans-serif",old.texts.single().font)
        } finally { engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() };directory?.deleteRecursively();source.delete() }
    }

    @Test fun lockedLayerCanOnlyChangeVisibilityUntilUnlocked() {
        val (source,file)=PhotoEditFixture.file(context)
        val text=PhotoText("固定する文字",id="locked-text")
        val initial=PhotoDocument(texts=listOf(text))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-lock-row-text:locked-text").performClick()
            compose.onNodeWithTag("photo-layer-lock-toggle").assertTextContains("ロック解除")
            compose.onNodeWithTag("photo-layer-text").assertDoesNotExist()
            compose.onNodeWithTag("photo-layer-forward").assertIsNotEnabled()
            compose.onNodeWithTag("photo-layer-duplicate").assertIsNotEnabled()
            compose.onNodeWithTag("photo-layer-delete").assertIsNotEnabled()
            compose.onNodeWithTag("photo-layer-visible-text:locked-text").performClick()
            compose.onNodeWithText("表示",substring=false).assertExists()
            compose.onNodeWithTag("photo-layer-lock-toggle").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-text").assertExists()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                assertTrue(latest.lockedLayers.isEmpty())
                assertFalse(latest.texts.single().visible)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
        } finally { scenario.close();source.delete() }
    }
}
