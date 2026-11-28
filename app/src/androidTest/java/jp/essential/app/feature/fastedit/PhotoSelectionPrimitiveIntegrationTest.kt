package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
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

class PhotoSelectionPrimitiveIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    private fun applyShape(source:Bitmap,document:PhotoDocument,shape:PhotoMaskShape):PhotoLayerMask {
        var applied:PhotoLayerMask?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoSelectionSheet(source,document,null,{}, {},{applied=it})
                }
            } }
            val tag=if(shape==PhotoMaskShape.Rectangle)"photo-mask-rectangle" else "photo-mask-ellipse"
            compose.waitUntil(15000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(tag).performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.runOnIdle { assertEquals("選択形状を適用",shape,applied?.shape) }
            return requireNotNull(applied)
        } finally { scenario.close() }
    }

    @Test fun rectangleAndEllipseSelectionModesApplyPersistAndRenderTheirCoverage()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val originalBytes=input.readBytes()
        val engine=PhotoEditEngine(context)
        var source:Bitmap?=null
        var baseline:Bitmap?=null
        val cache=PhotoLayerMaskCache()
        val store=EditorProjectStore(context)
        val savedEntries=mutableListOf<EditorProjectEntry>()
        try {
            source=engine.load(reference)
            baseline=engine.render(source!!,PhotoDocument())
            val region=PhotoRegion(.1f,.1f,.9f,.9f)
            val initialEllipse=PhotoDocument(selection=region)
            val ellipse=applyShape(source!!,initialEllipse,PhotoMaskShape.Ellipse)
            assertEquals(PhotoMaskShape.Ellipse,ellipse.shape)
            val ellipseDocument=initialEllipse.copy(selection=null,selectionMask=ellipse)
            val ellipseCoverage=cache.bitmap(ellipse,source!!.width,source!!.height,source=source)
            try {
                fun alphaAt(x:Float,y:Float)=Color.alpha(ellipseCoverage.getPixel((x*source!!.width).toInt(),(y*source!!.height).toInt()))
                assertTrue("楕円の中心を選択",alphaAt(.5f,.5f)>240)
                assertEquals("楕円外だが矩形内の角は非選択",0,alphaAt(.15f,.15f))
                assertEquals("楕円の範囲外は非選択",0,alphaAt(.05f,.05f))
            } finally { cache.clear() }

            val ellipseEntry=store.savePhoto(reference,ellipseDocument,null)
            savedEntries.add(ellipseEntry)
            val ellipseRestored=store.load(ellipseEntry.id).photo!!
            assertEquals(PhotoMaskShape.Ellipse,ellipseRestored.selectionMask?.shape)
            assertEquals(region,ellipseRestored.selectionMask?.region)
            val ellipseRender=engine.render(source!!,ellipseRestored)
            try { assertTrue("選択形状は編集画素を変更しない",baseline!!.sameAs(ellipseRender)) }
            finally { ellipseRender.recycle() }
            val ellipsePng=engine.export(reference,ellipseRestored,null,false)
            try {
                val decoded=BitmapFactory.decodeFile(ellipsePng.absolutePath)!!
                try { assertTrue("楕円選択後のPNG",baseline!!.sameAs(decoded)) } finally { decoded.recycle() }
            } finally { ellipsePng.delete() }

            val initialRectangle=ellipseRestored
            val rectangle=applyShape(source!!,initialRectangle,PhotoMaskShape.Rectangle)
            assertEquals(PhotoMaskShape.Rectangle,rectangle.shape)
            val rectangleDocument=initialRectangle.copy(selectionMask=rectangle)
            val rectangleCoverage=cache.bitmap(rectangle,source!!.width,source!!.height,source=source)
            try {
                fun alphaAt(x:Float,y:Float)=Color.alpha(rectangleCoverage.getPixel((x*source!!.width).toInt(),(y*source!!.height).toInt()))
                assertTrue("矩形内の楕円外角も選択",alphaAt(.15f,.15f)>240)
                assertTrue("矩形の中心を選択",alphaAt(.5f,.5f)>240)
                assertEquals("矩形の範囲外は非選択",0,alphaAt(.05f,.05f))
            } finally { cache.clear() }

            val rectangleEntry=store.savePhoto(reference,rectangleDocument,null)
            savedEntries.add(rectangleEntry)
            val rectangleRestored=store.load(rectangleEntry.id).photo!!
            assertEquals(PhotoMaskShape.Rectangle,rectangleRestored.selectionMask?.shape)
            assertEquals(region,rectangleRestored.selectionMask?.region)
            val rectangleRender=engine.render(source!!,rectangleRestored)
            try { assertTrue("選択形状は編集画素を変更しない",baseline!!.sameAs(rectangleRender)) }
            finally { rectangleRender.recycle() }
            val rectanglePng=engine.export(reference,rectangleRestored,null,false)
            try {
                val decoded=BitmapFactory.decodeFile(rectanglePng.absolutePath)!!
                try { assertTrue("矩形選択後のPNG",baseline!!.sameAs(decoded)) } finally { decoded.recycle() }
            } finally { rectanglePng.delete() }
            assertArrayEquals("入力画像bytesを保持",originalBytes,input.readBytes())
        } finally {
            cache.clear()
            savedEntries.forEach { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            baseline?.recycle();source?.recycle();engine.releaseLayerCache();input.delete()
        }
    }
}
