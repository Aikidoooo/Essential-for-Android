package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsProperties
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
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoCommonEditorTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun change(tag:String, value:Float) = compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
    @Test fun commonColorAndLayerPanelsCancelCommitAndUndoAsSingleOperations() {
        val (source,file)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(imageLayers=listOf(PhotoImageLayer(file)))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("photo-color-section-1").performClick()
            change("photo-curve-output",.8f)
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("photo-color-section-1").performClick()
            change("photo-curve-output",.8f)
            compose.mainClock.advanceTimeBy(800);compose.waitForIdle()
            compose.onNodeWithTag("photo-apply").assertIsDisplayed()
            compose.onNodeWithTag("photo-color-section-0").assertIsDisplayed()
            val curveImage=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-common-curve-20261025.png").outputStream().use { curveImage.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-color-section-2").assertIsDisplayed().performClick()
            change("photo-mixer-hue",.4f)
            compose.mainClock.advanceTimeBy(800);compose.waitForIdle()
            compose.onNodeWithTag("photo-apply").assertIsDisplayed()
            compose.onNodeWithTag("photo-color-section-0").assertIsDisplayed()
            val screenshot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-common-mixer-20261025.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(.8f,latest.all.curves.rgb.values[2],.001f);assertEquals(.4f,latest.all.mixer.bands[0].hue,.001f) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(.8f,latest.all.curves.rgb.values[2],.001f) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            change("photo-layer-opacity",.4f)
            change("photo-layer-x",.3f)
            compose.mainClock.advanceTimeBy(800);compose.waitForIdle()
            compose.onNodeWithTag("photo-apply").assertIsDisplayed()
            val layerImage=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-common-layer-20261025.png").outputStream().use { layerImage.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(.4f,latest.imageLayers.single().opacity,.001f);assertEquals(.3f,latest.imageLayers.single().x,.001f) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(1f,latest.imageLayers.single().opacity,0f) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun toneCurveAddsMovesAndDeletesPointsThroughThePhotoEditor() {
        val (source,file)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(imageLayers=listOf(PhotoImageLayer(file)))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("photo-color-section-1").performClick()
            val graph=compose.onNodeWithTag("photo-curve-graph")
            graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"5点"))
            graph.performTouchInput { click(Offset(width*.375f,height*.625f)) }
            graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"6点"))
            graph.performTouchInput {
                down(Offset(width*.375f,height*.625f))
                moveBy(Offset(width*.05f,-height*.2f),180)
                up()
            }
            compose.waitForIdle()
            graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"6点"))
            compose.onNodeWithText("入力 108").assertExists()
            val image=graph.captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-tone-curve-points.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG,100,it)
            }
            image.recycle()

            graph.performTouchInput { click(Offset(width*.75f,height*.25f)) }
            compose.waitForIdle()
            compose.onNodeWithText("入力 191").assertExists()
            compose.onNodeWithTag("photo-curve-delete-point").performScrollTo().assertIsEnabled().performClick()
            compose.waitForIdle()
            graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"5点"))
            compose.onNodeWithText("入力 128").assertExists()
            val deletedImage=graph.captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-tone-curve-points-deleted.png").outputStream().use {
                deletedImage.compress(Bitmap.CompressFormat.PNG,100,it)
            }
            deletedImage.recycle()
            compose.mainClock.advanceTimeBy(800);compose.waitForIdle()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                val points=latest.all.curves.rgb.controlPoints
                assertEquals(5,points.size)
                assertTrue(points.any { kotlin.math.abs(it.x-.425f)<.02f && kotlin.math.abs(it.y-.575f)<.05f })
                assertFalse(points.any { kotlin.math.abs(it.x-.75f)<.001f })
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(5,latest.all.curves.rgb.controlPoints.size) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun parametricCurveTracksGraphDragAndCommitsSliderWithHistory() {
        val (source,file)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(imageLayers=listOf(PhotoImageLayer(file)))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("photo-color-section-1").performClick()
            compose.onNodeWithTag("photo-curve-mode-parametric").performClick()
            val graph=compose.onNodeWithTag("photo-curve-graph")
            graph.performTouchInput {
                down(Offset(width*.2f,height*.8f))
                moveBy(Offset(0f,-height*.08f),180)
                up()
            }
            compose.waitForIdle()
            val dragState=graph.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            assertTrue(dragState.startsWith("シャドウ "))
            assertTrue(dragState.substringAfter(' ').removeSuffix("%").toInt() in 40..60)
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }

            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("photo-color-section-1").performClick()
            compose.onNodeWithTag("photo-curve-mode-parametric").performClick()
            compose.onNodeWithTag("photo-parametric-region-2").performClick()
            change("photo-curve-parametric-amount",.6f)
            compose.mainClock.advanceTimeBy(800);compose.waitForIdle()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                assertEquals(.6f,latest.all.curves.parametric.lights,.001f)
                assertEquals(PhotoParametricCurve(),latest.all.curves.parametric.copy(lights=0f))
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(.6f,latest.all.curves.parametric.lights,.001f) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun toneCurveDeleteControlPropagatesCurveState() {
        var latest = PhotoCurves()
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                var curves by remember { mutableStateOf(PhotoCurves()) }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    PhotoCurveControls(curves) { curves = it; latest = it }
                }
            } } }
            val graph = compose.onNodeWithTag("photo-curve-graph")
            compose.waitUntil(5000) { graph.fetchSemanticsNode().boundsInRoot.height > 0f }
            graph.performTouchInput { click(Offset(width * .375f, height * .625f)) }
            compose.waitForIdle()
            graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "6点"))
            graph.performTouchInput { click(Offset(width * .5f, height * .5f)) }
            compose.waitForIdle()
            compose.onNodeWithText("入力 128").assertExists()
            compose.onNodeWithTag("photo-curve-delete-point").performScrollTo().performClick()
            compose.waitForIdle()
            graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "5点"))
            compose.runOnIdle { assertEquals(5, latest.rgb.controlPoints.size) }
        } finally { scenario.close() }
    }

    @Test fun toneCurveSecondTapRemovesPointImmediately() {
        var latest = PhotoCurves()
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                var curves by remember { mutableStateOf(PhotoCurves()) }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    PhotoCurveControls(curves) { curves = it; latest = it }
                }
            } } }
            val graph = compose.onNodeWithTag("photo-curve-graph")
            compose.waitUntil(5000) { graph.fetchSemanticsNode().boundsInRoot.height > 0f }
            graph.performTouchInput { click(Offset(width * .375f, height * .625f)) }
            compose.waitForIdle()
            graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "6点"))
            graph.performTouchInput { click(Offset(width * .375f, height * .625f)) }
            compose.waitForIdle()
            graph.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "5点"))
            compose.runOnIdle { assertEquals(5, latest.rgb.controlPoints.size) }
        } finally { scenario.close() }
    }

    @Test fun realLayerOrderBlendVisibilityAndExportPreserveOriginal()=runBlocking {
        val files=mutableListOf<File>()
        val bitmaps=mutableListOf<Bitmap>()
        val engine=PhotoEditEngine(context)
        try {
            fun solid(color:Int):ReferencedFile {
                val image=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                val file=File(context.cacheDir,"layer-${System.nanoTime()}.png").also { files+=it }
                file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) };image.recycle()
                return ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=100,heightPixels=100)
            }
            val base=solid(Color.rgb(100,120,140));val red=PhotoImageLayer(solid(Color.RED),scale=.4f)
            val blue=PhotoImageLayer(solid(Color.BLUE),scale=.4f)
            val original=engine.load(base).also { bitmaps+=it };val originalPixel=original.getPixel(50,50)
            suspend fun render(layers:List<PhotoImageLayer>)=engine.render(original,PhotoDocument(imageLayers=layers)).also { bitmaps+=it }
            assertEquals(Color.BLUE,render(listOf(red,blue)).getPixel(50,50))
            assertEquals(Color.RED,render(listOf(blue,red)).getPixel(50,50))
            val hidden=render(listOf(red.copy(visible=false)))
            assertTrue(original.sameAs(hidden))
            val multiply=render(listOf(red.copy(blend=PhotoBlendMode.Multiply)))
            assertEquals(Color.rgb(100,0,0),multiply.getPixel(50,50));assertEquals(originalPixel,multiply.getPixel(5,5))
            val transparent=render(listOf(red.copy(opacity=.5f)))
            assertTrue(Color.red(transparent.getPixel(50,50)) in 176..179)
            val document=PhotoDocument(all=PhotoAdjustments(curves=PhotoCurves(rgb=PhotoCurve(listOf(0f,.35f,.65f,.85f,1f)))),imageLayers=listOf(red,blue))
            val preview=engine.render(original,document).also { bitmaps+=it }
            val exported=engine.export(base,document,null).also { files+=it }
            val decoded=BitmapFactory.decodeFile(exported.absolutePath).also { bitmaps+=it }
            assertTrue(preview.sameAs(decoded));assertEquals(originalPixel,original.getPixel(50,50))
        } finally { engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() };files.forEach { it.delete() } }
    }
}
