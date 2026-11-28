package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.*
import androidx.compose.ui.test.ExperimentalTestApi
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

@OptIn(ExperimentalTestApi::class)
class PhotoTextRangeIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun rangeColorChangesOnlySelectedCharactersInRenderAndPng()=runBlocking<Unit> {
        val engine=PhotoEditEngine(context)
        val source=Bitmap.createBitmap(400,300,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        sourceFile.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) }
        val bitmaps=mutableListOf<Bitmap>()
        val files=mutableListOf<File>()
        try {
            val text=PhotoText("HH",x=.5f,y=.5f,size=.3f,color=Color.WHITE,bold=false,
                spans=listOf(PhotoTextSpan(0,1,color=Color.RED,bold=true)))
            val document=PhotoDocument(texts=listOf(text))
            val rendered=engine.render(source,document).also { bitmaps+=it }
            var red=0;var white=0
            for(y in 0 until 300)for(x in 0 until 400) {
                val pixel=rendered.getPixel(x,y)
                if(Color.red(pixel)>180 && Color.green(pixel)<100 && Color.blue(pixel)<100)red++ else
                    if(Color.red(pixel)>180 && Color.green(pixel)>180 && Color.blue(pixel)>180)white++
            }
            assertTrue(red>20);assertTrue(white>20)
            val png=engine.export(reference,document,null).also { files+=it }
            val decoded=BitmapFactory.decodeFile(png.absolutePath).also { bitmaps+=it }
            assertTrue(rendered.sameAs(decoded))
        } finally { engine.releaseLayerCache();source.recycle();bitmaps.forEach { it.recycle() };files.forEach { it.delete() };sourceFile.delete() }
    }

    @Test fun selectingCharactersAndApplyingStyleStoresTheRange() {
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        val original=sourceFile.readBytes()
        val initial=PhotoDocument(texts=listOf(PhotoText("範囲書式")))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-text").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-text").performTextInputSelection(TextRange(0,2))
            compose.waitForIdle()
            compose.onNodeWithTag("photo-text-underline").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.onNodeWithTag("photo-apply").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.runOnIdle {
                val spans=latest.texts.single().spans
                assertEquals(1,spans.size)
                assertEquals(0,spans[0].start);assertEquals(2,spans[0].end)
                assertEquals(true,spans[0].underline)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertTrue(latest.texts.single().spans.isEmpty()) }
            assertArrayEquals(original,sourceFile.readBytes())
        } finally {
            scenario.close()
            sourceFile.delete()
        }
    }
}
