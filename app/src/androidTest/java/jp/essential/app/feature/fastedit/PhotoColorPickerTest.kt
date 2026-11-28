package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoColorPickerTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun hex(value:String) {
        compose.onNodeWithTag("photo-color-hex").performScrollTo().performTextClearance()
        compose.onNodeWithTag("photo-color-hex").performTextInput(value)
    }
    @Test fun cmykRetainsIndependentChannelsWhenBlackIsClipped() {
        var selected: Int? = null
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        PhotoColorPicker(null, -1, {}, { selected = it })
                    }
                }
            }
            fun openTab(name: String) {
                compose.onNodeWithTag("photo-color-tab-$name").performScrollTo().performClick()
            }
            fun change(tag: String, value: Float) {
                compose.onNodeWithTag("photo-color-$tag").performScrollTo()
                    .performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
            }
            openTab("cmyk")
            change("cmyk-c", .25f)
            change("cmyk-m", .5f)
            change("cmyk-y", .75f)
            change("cmyk-k", 1f)
            compose.onNodeWithTag("photo-color-hex").assertTextContains("#FF000000")

            openTab("rgb")
            change("alpha", .5f)
            openTab("cmyk")
            change("cmyk-k", .5f)
            compose.onNodeWithTag("photo-color-hex").assertTextContains("#80604020")
            compose.runOnIdle { assertNull(selected) }
            compose.onNodeWithTag("photo-color-apply").performClick()
            compose.runOnIdle { assertEquals(0x80604020.toInt(), selected) }
        } finally {
            scenario.close()
        }
    }

    @Test fun labEditsAllThreeChannelsAndAppliesSrgbWithOriginalAlpha() {
        var selected: Int? = null
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        PhotoColorPicker(null, 0x80000000.toInt(), {}, { selected = it })
                    }
                }
            }
            compose.onNodeWithTag("photo-color-tab-lab").performScrollTo().performClick()
            fun change(channel: String, value: Float) {
                compose.onNodeWithTag("photo-color-lab-$channel").performScrollTo()
                    .performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
            }
            change("l", 50f)
            compose.onNodeWithTag("photo-color-hex").assertTextContains("#80777777")
            change("a", 127f)
            change("b", -128f)
            change("a", 0f)
            change("b", 0f)
            compose.onNodeWithTag("photo-color-hex").assertTextContains("#80777777")
            compose.runOnIdle { assertNull(selected) }
            compose.onNodeWithTag("photo-color-apply").performClick()
            compose.runOnIdle { assertEquals(0x80777777.toInt(), selected) }
        } finally {
            scenario.close()
        }
    }

    @Test fun sampleCancelAndHexAlphaStayInLocalDraft() {
        val image=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888).apply { eraseColor(0x80224466.toInt()) }
        var selected:Int?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { PhotoColorPicker(image,-1,{}, {selected=it}) } } }
            compose.onNodeWithTag("photo-color-canvas").performTouchInput { click(center) }
            compose.onNodeWithTag("photo-color-hex").assertTextContains(photoColorHex(image.getPixel(0,0)))
            compose.runOnIdle { assertNull(selected) }
            hex("#FF010203")
            compose.onNodeWithTag("photo-color-canvas").performTouchInput { down(center);moveBy(Offset(20f,0f),150);cancel() }
            compose.onNodeWithTag("photo-color-hex").assertTextContains("#FF010203")
            hex("BAD!");compose.onNodeWithTag("photo-color-apply").assertIsNotEnabled()
            hex("#FF0000FF")
            compose.onNodeWithTag("photo-color-alpha").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
            compose.onNodeWithTag("photo-color-hex").assertTextContains("#800000FF")
            hex("#8044CCAA");compose.onNodeWithTag("photo-color-apply").performClick()
            compose.runOnIdle { assertEquals(0x8044CCAA.toInt(),selected) }
        } finally { scenario.close();image.recycle() }
    }
    @Test fun brushSamplesTransformedCompositeAndOnlyPaintAddsHistory()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        val originalBytes=original.readBytes()
        val document=PhotoDocument(all=PhotoAdjustments(temperature=.3f),straighten=15f,rotation=1,mirror=true)
        var latest=document
        val engine=PhotoEditEngine(context)
        val source=engine.load(file);val expected=engine.render(source,document)
        val picked=expected.getPixel(photoPixelIndex(.27f,expected.width),photoPixelIndex(.64f,expected.height))
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{},{},initialDocument=document,onDocumentChanged={latest=it}) } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } }
            compose.onNodeWithContentDescription("ペイント").performScrollTo().performClick()
            compose.onNodeWithTag("photo-brush-color-picker").performClick()
            compose.onNodeWithTag("photo-color-canvas").performTouchInput { click(Offset(width*.27f,height*.64f)) }
            compose.onNodeWithTag("photo-color-hex").assertTextContains(photoColorHex(picked))
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"photo-color-picker-20261026.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } }
            finally { screenshot.recycle() }
            compose.onNodeWithTag("photo-color-apply").performClick()
            compose.runOnIdle { assertEquals(document,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithTag("photo-canvas").performTouchInput { click(center) }
            compose.runOnIdle { assertEquals(picked,latest.strokes.single().color) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(document,latest) }
            assertArrayEquals(originalBytes,original.readBytes())
        } finally { scenario.close();source.recycle();expected.recycle();engine.releaseLayerCache();original.delete() }
    }
    @Test fun paintEyedropperSamplesRenderedCompositeAndReturnsToPaintWithoutHistory()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        val originalBytes=original.readBytes()
        val document=PhotoDocument(all=PhotoAdjustments(temperature=.3f),straighten=15f,rotation=1,mirror=true)
        var latest=document
        val engine=PhotoEditEngine(context)
        val source=engine.load(file);val expected=engine.render(source,document)
        val sampleX=.27f;val sampleY=.64f
        val picked=expected.getPixel(photoPixelIndex(sampleX,expected.width),photoPixelIndex(sampleY,expected.height))
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{},{},initialDocument=document,onDocumentChanged={latest=it}) } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } }
            compose.onNodeWithContentDescription("ペイント").performScrollTo().performClick()
            compose.onNodeWithTag("photo-eyedropper-tool").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-canvas").performTouchInput { click(Offset(width*sampleX,height*sampleY)) }
            compose.onNodeWithTag("photo-brush-color-picker").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,photoColorHex(picked)))
            compose.runOnIdle { assertEquals("採色だけでは文書履歴を作らない",document,latest) }
            compose.onNodeWithTag("photo-canvas").performTouchInput { click(center) }
            compose.runOnIdle { assertEquals(picked,latest.strokes.single().color) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(document,latest) }
            assertArrayEquals(originalBytes,original.readBytes())
        } finally { scenario.close();source.recycle();expected.recycle();engine.releaseLayerCache();original.delete() }
    }
    @Test fun textAndLayerUseSamePickerAndParentCancellationPreservesDocument()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        val document=PhotoDocument(texts=listOf(PhotoText("色")))
        var latest=document
        var saved:EditorProjectEntry?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{},{},initialDocument=document,onDocumentChanged={latest=it}) } } }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-color-picker").performScrollTo().performClick()
            hex("#FF13579B");compose.onNodeWithTag("photo-color-apply").performClick()
            compose.runOnIdle { assertEquals(document,latest) }
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(document,latest) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-color-picker").performScrollTo().performClick()
            hex("#80335577");compose.onNodeWithTag("photo-color-apply").performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(0x80335577.toInt(),latest.texts.single().color) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(document,latest) }
            compose.onNodeWithContentDescription("テキスト追加").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-input").performTextInput("新しい色")
            compose.onNodeWithTag("photo-text-color-picker").performScrollTo().performClick()
            hex("#8044CCAA");compose.onNodeWithTag("photo-color-apply").performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(0x8044CCAA.toInt(),latest.texts.last().color) }
            saved=EditorProjectStore(context).savePhoto(file,latest)
            assertEquals(latest.texts,EditorProjectStore(context).load(saved!!.id).photo!!.texts)
        } finally { scenario.close();original.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
}
