package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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

class PhotoSelectionLassoIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun isEnabled(tag:String):Boolean {
        val node=compose.onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull() ?: return false
        return node.config.getOrNull(SemanticsProperties.Disabled)==null
    }
    private fun progressForTag(tag:String):Float? = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()
        ?.config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current
    private fun textForTag(tag:String):String=compose.onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()
        ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

    @Test fun freehandCanvasSwipeReturnsSelectionToTheParentSheet() {
        val source=PhotoEditFixture.bitmap()
        val initial=PhotoDocument(selection=PhotoRegion(.05f,.05f,.95f,.95f))
        var applied:PhotoLayerMask?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoSelectionSheet(source,initial,null,{}, {},{applied=it})
                }
            } }
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-selection-lasso-open").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-selection-lasso-open").performScrollTo().performClick()
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("photo-selection-lasso-canvas").fetchSemanticsNodes().singleOrNull()
                    ?.config?.getOrNull(SemanticsProperties.StateDescription)=="表示中"
            }
            val canvas=compose.onNodeWithTag("photo-selection-lasso-canvas")
            canvas.performTouchInput {
                val start=Offset(width*.25f,height*.25f)
                down(start)
                moveTo(Offset(width*.75f,height*.25f),100)
                moveTo(Offset(width*.75f,height*.75f),100)
                moveTo(Offset(width*.25f,height*.75f),100)
                moveTo(start,100)
                up()
            }
            val selectionCreated=runCatching {
                compose.waitUntil(12000) {
                    isEnabled("photo-selection-lasso-undo") || textForTag("photo-selection-lasso-error").isNotEmpty()
                }
            }.isSuccess
            val canvasNodes=compose.onAllNodesWithTag("photo-selection-lasso-canvas").fetchSemanticsNodes()
            val canvasState=canvasNodes.singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)
            val parentVisible=compose.onAllNodesWithTag("photo-selection-apply").fetchSemanticsNodes().isNotEmpty()
            assertTrue("連続ドラッグから選択マスクを作成: state=$canvasState canvasCount=${canvasNodes.size} parent=$parentVisible error=${textForTag("photo-selection-lasso-error")}",
                selectionCreated && isEnabled("photo-selection-lasso-undo"))
            compose.onNodeWithTag("photo-selection-lasso-undo").assertIsEnabled().performClick()
            compose.waitUntil(12000) { !isEnabled("photo-selection-lasso-undo") && isEnabled("photo-selection-lasso-redo") }
            compose.onNodeWithTag("photo-selection-lasso-redo").assertIsEnabled().performClick()
            compose.waitUntil(12000) { isEnabled("photo-selection-lasso-undo") && !isEnabled("photo-selection-lasso-redo") }
            compose.onNodeWithTag("photo-selection-lasso-feather").performTouchInput {
                click(Offset(width*.75f,center.y))
            }
            compose.waitUntil(12000) { (progressForTag("photo-selection-lasso-feather") ?: 0f)>0f }
            assertTrue("境界ぼかしのUI操作が0pxを超える",(progressForTag("photo-selection-lasso-feather") ?: 0f) in 1f..64f)
            compose.waitUntil(20000) {
                isEnabled("photo-selection-lasso-apply")
            }
            compose.onNodeWithTag("photo-selection-lasso-apply").performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-selection-apply").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.runOnIdle { assertNotNull("画面ドラッグした選択を親シートへ確定",applied) }
            val raster=requireNotNull(applied?.rasterAlpha)
            val selected=raster.decode()
            try {
                val centerAlpha=Color.alpha(selected.getPixel(selected.width/2,selected.height/2))
                val outsideAlpha=Color.alpha(selected.getPixel(selected.width/40,selected.height/40))
                var featheredPixels=0
                for(y in 0 until selected.height)for(x in 0 until selected.width) {
                    val alpha=Color.alpha(selected.getPixel(x,y))
                    if(alpha in 1..254)featheredPixels++
                }
                assertTrue("輪郭内側は選択状態",centerAlpha>240)
                assertEquals("輪郭外側は非選択",0,outsideAlpha)
                assertTrue("UIぼかし後に境界の部分alphaが広がる: $featheredPixels",featheredPixels>5000)
            } finally { selected.recycle() }
        } finally { scenario.close();source.recycle() }
    }

    @Test fun transformedFreehandMaskSurvivesRegionsProjectAndPngExport()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val originalBytes=input.readBytes()
        val initial=PhotoDocument(selectionMask=PhotoLayerMask(PhotoRegion(.05f,.05f,.95f,.95f)),
            crop=PhotoRegion(.1f,.12f,.9f,.88f),rotation=1,mirror=true,removeBackground=true,
            subject=PhotoAdjustments(exposure=.25f),background=PhotoAdjustments(contrast=-.2f))
            .capturePhotoCutout().capturePhotoRegionalSelection()
        val engine=PhotoEditEngine(context)
        val source=engine.load(reference)
        val before=engine.render(source,initial)
        var saved:EditorProjectEntry?=null
        try {
            val geometry=PhotoDisplayGeometry(initial,source.width.toFloat()/source.height)
            val displayed=listOf(PhotoPoint(.4f,.4f),PhotoPoint(.6f,.4f),PhotoPoint(.5f,.6f))
            val mask=createPhotoLassoSelection(source.width,source.height,displayed.map(geometry::source))
            val accepted=initial.copy(selection=null,selectionMask=mask).preservePhotoEditRegionsFrom(initial)

            assertTrue("確定済み背景除去の状態を保つ",accepted.cutoutCaptured)
            assertTrue("確定済み領域補正の状態を保つ",accepted.regionalCaptured)
            assertEquals(initial.cutoutMask,accepted.cutoutMask)
            assertEquals(initial.regionalMask,accepted.regionalMask)
            assertEquals(initial.subject,accepted.subject)
            assertEquals(initial.background,accepted.background)
            val raster=requireNotNull(accepted.selectionMask?.rasterAlpha)
            assertEquals(source.width,raster.width)
            assertEquals(source.height,raster.height)
            val selected=raster.decode()
            try {
                fun alphaAt(point:PhotoPoint):Int {
                    val sourcePoint=geometry.source(point)
                    val x=(sourcePoint.x*selected.width).toInt().coerceIn(0,selected.width-1)
                    val y=(sourcePoint.y*selected.height).toInt().coerceIn(0,selected.height-1)
                    return Color.alpha(selected.getPixel(x,y))
                }
                assertTrue("囲んだ領域のalpha",alphaAt(PhotoPoint(.5f,.45f))>240)
                assertEquals("輪郭外のalpha",0,alphaAt(PhotoPoint(.8f,.8f)))
                var partialPixels=0
                for(y in 0 until selected.height)for(x in 0 until selected.width) {
                    val alpha=Color.alpha(selected.getPixel(x,y))
                    if(alpha in 1..254)partialPixels++
                }
                assertTrue("自由輪郭をアンチエイリアス",partialPixels>0)
            } finally { selected.recycle() }

            val after=engine.render(source,accepted)
            try { assertTrue("選択作成で既存の編集出力を変えない",before.sameAs(after)) } finally { after.recycle() }
            val store=EditorProjectStore(context)
            saved=store.savePhoto(reference,accepted,null)
            val reopened=store.load(saved!!.id).photo!!
            assertEquals(accepted,reopened)
            val png=engine.export(reference,reopened,null,false)
            try {
                val decoded=BitmapFactory.decodeFile(png.absolutePath)!!
                try { assertTrue("Project再読込後のPNG出力",before.sameAs(decoded)) } finally { decoded.recycle() }
            } finally { png.delete() }
            assertArrayEquals("元画像bytesを保持",originalBytes,input.readBytes())
        } finally {
            before.recycle();source.recycle();engine.releaseLayerCache();input.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
