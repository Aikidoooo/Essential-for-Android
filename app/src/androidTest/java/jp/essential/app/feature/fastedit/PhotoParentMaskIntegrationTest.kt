package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.*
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

class PhotoParentMaskIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.2f),id="child")
    private val layer=PhotoLayer.Adjustment(adjustment)
    private val group=PhotoLayerGroup(id="parent",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.5f,.5f,.65f,13f,
        PhotoWarp(listOf(PhotoPoint(.1f,0f),PhotoPoint(.9f,.1f),PhotoPoint(1f,1f),PhotoPoint(0f,.9f)),4f/3))))
    private fun document(mask:PhotoLayerMask)=PhotoDocument(adjustmentLayers=listOf(adjustment),groups=listOf(group),
        parentGroups=mapOf(layer.key to "group:parent"),layerMasks=mapOf(layer.key to mask))
    private fun ready(tag:String)=compose.waitUntil(15000) {
        val state=compose.onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)
        state!=null && state!="準備中" && state!="更新中"
    }
    private fun point(x:Float,y:Float)=group.transform!!.plane(4f/3).point(PhotoPoint(x,y))
    @Test fun frameDragAndUndoUseParentPlaneWhileGlobalSelectionStaysInDocumentPlane() {
        val source=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        val initial=PhotoLayerMask(PhotoRegion(.25f,.25f,.75f,.75f))
        try { for(selection in listOf(false,true)) {
            var result:PhotoLayerMask?=null
            val doc=document(initial).copy(selectionMask=initial)
            val start=if(selection)PhotoPoint(.5f,.5f)else point(.5f,.5f)
            val end=if(selection)PhotoPoint(.55f,.53f)else point(.55f,.53f)
            val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            try {
                scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoMaskFrameEditor(source,doc,layer,null,{}, {result=it},selectionEditing=selection) } } }
                ready("photo-mask-frame-canvas")
                compose.onNodeWithTag("photo-mask-frame-canvas").performTouchInput {
                    down(Offset(width*start.x,height*start.y));moveTo(Offset(width*end.x,height*end.y),200);up()
                }
                ready("photo-mask-frame-canvas");compose.onNodeWithTag("photo-mask-frame-apply").performClick()
                assertEquals(.3f,result!!.region.left,.003f);assertEquals(.28f,result!!.region.top,.003f)
                compose.onNodeWithTag("photo-mask-frame-undo").performClick();ready("photo-mask-frame-canvas")
                compose.onNodeWithTag("photo-mask-frame-apply").performClick();assertEquals(initial,result)
                compose.onNodeWithTag("photo-mask-frame-redo").performClick();ready("photo-mask-frame-canvas")
                compose.onNodeWithTag("photo-mask-frame-apply").performClick();assertEquals(.3f,result!!.region.left,.003f)
            } finally { scenario.close() }
        } } finally { source.recycle() }
    }
    @Test fun polygonVerticesRetainLocalCoordinatesBeyondOriginalCanvas() {
        val source=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        val vertices=listOf(PhotoPoint(.3f,.3f),PhotoPoint(.7f,.3f),PhotoPoint(.5f,.7f))
        val initial=PhotoLayerMask(polygon=vertices)
        var result:PhotoLayerMask?=null
        val start=point(.7f,.3f);val end=point(1.1f,.3f)
        assertTrue(end.x in 0f..1f && end.y in 0f..1f)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoPolygonMaskEditor(source,document(initial),layer,null,{}, {result=it}) } } }
            ready("photo-polygon-canvas")
            compose.onNodeWithTag("photo-polygon-canvas").performTouchInput {
                down(Offset(width*start.x,height*start.y));moveTo(Offset(width*end.x,height*end.y),200);up()
            }
            ready("photo-polygon-canvas");compose.onNodeWithTag("photo-polygon-apply").performClick()
            assertEquals(1.1f,result!!.polygon[1].x,.003f);assertEquals(.3f,result!!.polygon[1].y,.003f)
            assertEquals(vertices[0],result!!.polygon[0]);assertEquals(vertices[2],result!!.polygon[2])
            compose.onNodeWithTag("photo-polygon-undo").performClick();ready("photo-polygon-canvas")
            compose.onNodeWithTag("photo-polygon-apply").performClick();assertEquals(initial,result)
        } finally { scenario.close();source.recycle() }
    }
    @Test fun brushStoresParentLocalPointsAndScalesItsWidthToTheScreen() {
        val source=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        var result:PhotoLayerMask?=null
        val brushGroup=PhotoLayerGroup(id="brush-parent",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.6f,.45f,.5f,0f)))
        val doc=PhotoDocument(adjustmentLayers=listOf(adjustment),groups=listOf(brushGroup),
            parentGroups=mapOf(layer.key to "group:brush-parent"),layerMasks=mapOf(layer.key to PhotoLayerMask()))
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        var canvasWidth=0f;var canvasHeight=0f
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoMaskBrushEditor(source,doc,layer,null,{}, {result=it}) } } }
            ready("photo-mask-brush-canvas")
            compose.onNodeWithTag("photo-mask-brush-canvas").performTouchInput {
                canvasWidth=width.toFloat();canvasHeight=height.toFloat()
                swipe(Offset(width*.4f,height*.5f),Offset(width*.6f,height*.5f),250)
            }
            ready("photo-mask-brush-canvas")
            compose.onNodeWithTag("photo-mask-brush-apply").performClick()
            val stroke=result!!.brushes.single()
            assertEquals(.1f,stroke.points.first().x,.003f);assertEquals(.6f,stroke.points.first().y,.003f)
            assertEquals(.5f,stroke.points.last().x,.003f);assertEquals(.6f,stroke.points.last().y,.003f)
            val radius=.08f*minOf(canvasWidth,canvasHeight)*.5f
            val sourcePerScreenX=320f*radius*2/canvasWidth/radius
            val sourcePerScreenY=240f*radius*2/canvasHeight/radius
            val expected=.08f*minOf(canvasWidth,canvasHeight)*kotlin.math.sqrt(sourcePerScreenX*sourcePerScreenY)/240f
            assertEquals(expected,stroke.width,.0001f)
        } finally { scenario.close();source.recycle() }
    }
    @Test fun maskPreviewMatchesIndependentNativeProjectionAndSelectionIgnoresParent()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        val mask=PhotoLayerMask(PhotoRegion(.25f,.25f,.75f,.75f))
        val engine=PhotoEditEngine(context)
        val local=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        Canvas(local).drawRect(80f,60f,240f,180f,Paint().apply { color=android.graphics.Color.WHITE })
        val expected=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        val from=floatArrayOf(0f,0f,320f,0f,320f,240f,0f,240f)
        val to=group.transform!!.pose.corners(4f/3,4f/3).flatMap { listOf(it.x*320,it.y*240) }.toFloatArray()
        val matrix=Matrix().apply { assertTrue(setPolyToPoly(from,0,to,0,4)) }
        Canvas(expected).drawBitmap(local,matrix,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        try {
            val projected=engine.maskPreview(source,document(mask),layer,mask)
            val selection=engine.maskPreview(source,document(mask),layer,mask,true)
            try {
                var changed=0
                for(y in 0 until 240)for(x in 0 until 320) {
                    val actual=projected.getPixel(x,y) and 255;val target=expected.getPixel(x,y) ushr 24
                    assertTrue("親マスク $x,$y: $actual/$target",kotlin.math.abs(actual-target)<=2)
                    assertEquals(local.getPixel(x,y) ushr 24,selection.getPixel(x,y) and 255)
                    if(actual!=(selection.getPixel(x,y) and 255))changed++
                }
                assertTrue(changed>1000)
            } finally { projected.recycle();selection.recycle() }
        } finally { engine.releaseLayerCache();local.recycle();expected.recycle();source.recycle() }
    }
}
