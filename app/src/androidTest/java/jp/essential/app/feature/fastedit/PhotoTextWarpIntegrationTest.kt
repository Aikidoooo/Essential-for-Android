package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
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
import kotlin.math.*

class PhotoTextWarpIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val warp=PhotoWarp(listOf(PhotoPoint(.1f,.12f),PhotoPoint(.9f,-.08f),PhotoPoint(1.08f,.92f),PhotoPoint(-.08f,1.1f)),1f)
    private fun ready()=compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-transform-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } }
    private fun mode(value:PhotoTransformMode) {
        compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-transform-mode-${value.name}").fetchSemanticsNodes().any { !it.config.contains(SemanticsProperties.Disabled) } }
        compose.onNodeWithTag("photo-transform-mode-${value.name}").performScrollTo().performClick().assertIsSelected()
    }

    @Test fun vectorGlyphsAndLinkedMaskMatchIndependentlyConstructedNativeQuad()=runBlocking<Unit> {
        val width=400;val height=280;val aspect=width.toFloat()/height
        val source=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        val engine=PhotoEditEngine(context);val cache=PhotoLayerMaskCache()
        try {
            for(alignment in PhotoTextAlignment.entries)for(font in listOf("sans-serif","serif","monospace")) {
                val text=PhotoText("Ab日本\nLine",.45f,.4f,.09f,Color.argb(200,255,80,20),rotation=23f,font=font,bold=false,alignment=alignment,lineSpacing=1.4f,opacity=.8f)
                val geometry=PhotoTextGeometry(text);val warped=text.copy(warp=warp.copy(imageAspect=geometry.aspect))
                assertSame(text,geometry.withPose(text,geometry.pose(text,aspect),aspect))
                val start=geometry.pose(text,aspect)
                val moved=transformPhotoLayer(start,PhotoPoint(.4f,.4f),PhotoPoint(.44f,.43f),1.3f,17f,aspect,.001f..10f)
                val restoredPose=geometry.pose(geometry.withPose(text,moved,aspect),aspect)
                assertEquals(moved.x,restoredPose.x,.00001f);assertEquals(moved.y,restoredPose.y,.00001f)
                assertEquals(moved.scale,restoredPose.scale,.00001f);assertEquals(moved.rotation,restoredPose.rotation,.00001f)
                val left=(text.x+geometry.leftUnits*text.size)*width;val top=(text.y+geometry.topUnits*text.size*aspect)*height
                val w=geometry.widthUnits*text.size*width;val h=geometry.heightUnits*text.size*width
                val rectangle=floatArrayOf(left,top,left+w,top,left+w,top+h,left,top+h)
                val destination=FloatArray(8);val angle=Math.toRadians(text.rotation.toDouble());val a=cos(angle);val b=sin(angle)
                warp.corners.forEachIndexed { index,point ->
                    val x=left+point.x*w-text.x*width;val y=top+point.y*h-text.y*height
                    destination[index*2]=(text.x*width+a*x-b*y).toFloat();destination[index*2+1]=(text.y*height+b*x+a*y).toFloat()
                }
                val native=Matrix().apply { assertTrue(setPolyToPoly(rectangle,0,destination,0,4)) }
                val expected=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    typeface=Typeface.create(text.font,Typeface.NORMAL);textSize=text.size*width;color=text.color
                    alpha=(Color.alpha(text.color)*text.opacity).roundToInt()
                    textAlign=when(alignment) { PhotoTextAlignment.Left->Paint.Align.LEFT;PhotoTextAlignment.Center->Paint.Align.CENTER;PhotoTextAlignment.Right->Paint.Align.RIGHT }
                    setShadowLayer(2f,0f,1f,Color.BLACK)
                }
                val canvas=Canvas(expected);canvas.concat(native)
                text.text.lines().forEachIndexed { index,line -> canvas.drawText(line,text.x*width,text.y*height+index*paint.textSize*text.lineSpacing,paint) }
                val actual=engine.render(source,PhotoDocument(texts=listOf(warped)))
                try {
                    for(y in 0 until height)for(x in 0 until width) {
                        val first=expected.getPixel(x,y);val second=actual.getPixel(x,y)
                        assertTrue("文字alpha $font $alignment ($x,$y) 期待=${Color.alpha(first)} 実際=${Color.alpha(second)}",abs(Color.alpha(first)-Color.alpha(second))<=2)
                        for(shift in listOf(16,8,0))assertTrue(abs(((first ushr shift and 255)*Color.alpha(first)/255f).roundToInt()-((second ushr shift and 255)*Color.alpha(second)/255f).roundToInt())<=2)
                    }
                } finally { expected.recycle();actual.recycle() }
                val mask=PhotoLayerMask(PhotoRegion(.25f,.25f,.65f,.7f),shape=PhotoMaskShape.Ellipse,feather=.06f)
                val linked=mask.withLink(true,PhotoLayer.Text(text).maskTransform(aspect)!!,aspect)
                val transformed=cache.bitmap(linked,width,height,PhotoLayer.Text(warped).maskTransform(aspect))
                val rotate=Matrix().apply { setRotate(-text.rotation,text.x*width,text.y*height) }
                val world=Matrix().apply { setConcat(native,rotate) };val inverse=Matrix();assertTrue(world.invert(inverse))
                val point=FloatArray(2)
                for(y in 0 until height)for(x in 0 until width) {
                    point[0]=x+.5f;point[1]=y+.5f;inverse.mapPoints(point)
                    val value=(mask.coverage(point[0]/width,point[1]/height,aspect)*255).roundToInt()
                    assertTrue("文字の連動マスク $font $alignment ($x,$y)",abs(value-Color.alpha(transformed.getPixel(x,y)))<=2)
                }
            }
        } finally { cache.clear();engine.releaseLayerCache();source.recycle() }
    }

    @Test fun textRemainsEditableAfterVersionThreeSaveAndLegacyOrMalformedDeclarationsAreRejected()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context);val bytes=input.readBytes()
        val store=EditorProjectStore(context);val engine=PhotoEditEngine(context);val source=engine.load(reference)
        val text=PhotoText("編集できる文字\nABC",size=.09f)
        val old=store.savePhoto(reference,PhotoDocument(texts=listOf(text)),null)
        val entries=mutableListOf(old.id)
        try {
            val oldManifest=File(context.filesDir,"fast-edit-projects/${old.id}/manifest.json")
            val oldJson=JSONObject(oldManifest.readText());assertEquals(1,oldJson.getInt("version"))
            oldJson.getJSONObject("payload").getJSONObject("document").getJSONArray("texts").getJSONObject(0).remove("warp")
            oldManifest.writeText(oldJson.toString());assertEquals(text,store.load(old.id).photo!!.texts.single())
            val warped=text.copy(warp=warp)
            val document=PhotoDocument(texts=listOf(warped))
            val entry=store.savePhoto(reference,document,null);entries+=entry.id
            val manifest=File(context.filesDir,"fast-edit-projects/${entry.id}/manifest.json")
            val json=JSONObject(manifest.readText());assertEquals(3,json.getInt("version"))
            val restored=store.load(entry.id).photo!!;assertEquals(warped,restored.texts.single())
            val edited=restored.copy(texts=listOf(restored.texts.single().copy(text="再編集\nLonger second line",font="serif",bold=false,lineSpacing=1.6f,alignment=PhotoTextAlignment.Right)))
            val previous=engine.render(source,restored);val next=engine.render(source,edited)
            try {
                assertFalse(previous.sameAs(next));assertEquals(warp,edited.texts.single().warp)
                val saved=store.savePhoto(reference,edited,null);entries+=saved.id
                val reloaded=store.load(saved.id).photo!!;assertEquals(edited.texts,reloaded.texts)
                val pixels=engine.render(source,reloaded)
                try { assertTrue(next.sameAs(pixels)) } finally { pixels.recycle() }
                val png=engine.export(reference,reloaded,null,false)
                try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(next.sameAs(decoded)) } finally { decoded.recycle() } }
                finally { png.delete() }
            } finally { previous.recycle();next.recycle() }
            for(version in listOf(1,2)) {
                json.put("version",version);manifest.writeText(json.toString());assertTrue(runCatching { store.load(entry.id) }.isFailure)
            }
            json.put("version",3).getJSONObject("payload").getJSONObject("document").getJSONArray("texts").getJSONObject(0).put("warp","invalid")
            manifest.writeText(json.toString());assertTrue(runCatching { store.load(entry.id) }.isFailure)
            assertArrayEquals(bytes,input.readBytes())
        } finally { source.recycle();engine.releaseLayerCache();input.delete();entries.forEach { File(context.filesDir,"fast-edit-projects/$it").deleteRecursively() } }
    }

    @Test fun sharedModesCancelReverseAndUndoRedoPreserveEditableText() {
        val source=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        val text=PhotoText("ABCD\n日本",.5f,.45f,.08f)
        val geometry=PhotoTextGeometry(text);val aspect=4f/3;val initial=geometry.pose(text,aspect)
        val corner=initial.corners(aspect,geometry.aspect)[0]
        try { for(selected in listOf(PhotoTransformMode.Distort,PhotoTransformMode.Perspective,PhotoTransformMode.Skew)) {
            var result:PhotoText?=null
            val delta=when(selected) {
                PhotoTransformMode.Distort->PhotoPoint(initial.scale*.1f,initial.scale/geometry.aspect*aspect*.075f)
                PhotoTransformMode.Perspective->PhotoPoint(initial.scale*.12f,0f)
                else->PhotoPoint(0f,initial.scale/geometry.aspect*aspect*.09f)
            }
            val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            try {
                scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoTextTransformEditor(source,PhotoDocument(texts=listOf(text)),text,null,{}, {result=it}) } } }
                ready();mode(selected)
                compose.onNodeWithTag("photo-transform-canvas").performTouchInput { down(Offset(width*corner.x,height*corner.y));moveBy(Offset(width*delta.x,height*delta.y),150);cancel() }
                ready();compose.onNodeWithTag("photo-transform-undo").assertIsNotEnabled()
                compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                    val start=Offset(width*corner.x,height*corner.y);val change=Offset(width*delta.x,height*delta.y)
                    down(start);moveTo(start+change*1.2f,100);moveTo(start+change*.5f,100);moveTo(start+change,100);up()
                }
                ready();compose.onNodeWithTag("photo-transform-apply").performClick()
                assertEquals(text.text,result!!.text);assertEquals(text.font,result!!.font)
                val points=result!!.warp!!.corners
                when(selected) {
                    PhotoTransformMode.Distort->{ assertEquals(.1f,points[0].x,.006f);assertEquals(.075f,points[0].y,.006f) }
                    PhotoTransformMode.Perspective->{ assertEquals(.12f,points[0].x,.006f);assertEquals(.88f,points[1].x,.006f) }
                    else->{ assertEquals(.09f,points[0].y,.006f);assertEquals(1.09f,points[3].y,.006f) }
                }
                val applied=result
                compose.onNodeWithTag("photo-transform-undo").performClick();ready();compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(text,result)
                compose.onNodeWithTag("photo-transform-redo").performClick();ready();compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(applied,result)
                val image=compose.onNodeWithTag("photo-transform-editor").captureToImage().asAndroidBitmap()
                try { File(context.getExternalFilesDir(null),"photo-text-warp-${selected.name}-ui.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) } }
                finally { image.recycle() }
                compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                    val radius=minOf(width,height)*.15f
                    down(0,center-Offset(radius,0f));down(1,center+Offset(radius,0f))
                    val delta=Offset(width*.03f,height*.02f)
                    updatePointerTo(0,center-Offset(radius,0f)+delta);updatePointerTo(1,center+Offset(radius,0f)+delta);move(32)
                    up(0);up(1)
                }
                ready();compose.onNodeWithTag("photo-transform-apply").performClick()
                assertEquals(applied!!.x+.03f,result!!.x,.003f);assertEquals(applied.y+.02f,result!!.y,.003f)
                assertEquals(applied.size,result!!.size,.00001f);assertEquals(applied.warp,result!!.warp)
                val moved=result
                compose.onNodeWithTag("photo-transform-undo").performClick();ready();compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(applied,result)
                compose.onNodeWithTag("photo-transform-redo").performClick();ready()
                compose.onNodeWithTag("photo-transform-reset").performClick();ready();compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(text,result)
                compose.onNodeWithTag("photo-transform-undo").performClick();ready();compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(moved,result)
            } finally { scenario.close() }
        } } finally { source.recycle() }
    }

    @Test fun projectedParentMapsCornerDragBackIntoEditableTextCoordinates() {
        val source=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888)
        val text=PhotoText("ABCD",.5f,.5f,.08f)
        val aspect=4f/3;val shape=PhotoTextGeometry(text);val pose=shape.pose(text,aspect)
        val group=PhotoLayerGroup(id="parent",transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.5f,.5f,.8f,18f,
            PhotoWarp(listOf(PhotoPoint(.1f,0f),PhotoPoint(.9f,.1f),PhotoPoint(1f,1f),PhotoPoint(0f,.9f)),aspect))))
        val document=PhotoDocument(texts=listOf(text),groups=listOf(group),parentGroups=mapOf("text:${text.id}" to "group:parent"))
        val corner=pose.corners(aspect,shape.aspect)[0]
        val delta=PhotoPoint(pose.scale*.1f,pose.scale/shape.aspect*aspect*.08f)
        val plane=group.transform!!.plane(aspect)
        val start=plane.point(corner);val end=plane.point(PhotoPoint(corner.x+delta.x,corner.y+delta.y))
        var result:PhotoText?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoTextTransformEditor(source,document,text,null,{}, {result=it}) } } }
            ready();mode(PhotoTransformMode.Distort)
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                down(Offset(width*start.x,height*start.y));moveTo(Offset(width*end.x,height*end.y),200);up()
            }
            ready();compose.onNodeWithTag("photo-transform-apply").performClick()
            assertEquals(.1f,result!!.warp!!.corners[0].x,.006f)
            assertEquals(.08f,result!!.warp!!.corners[0].y,.006f)
            assertEquals(text.text,result!!.text)
            compose.onNodeWithTag("photo-transform-undo").performClick();ready()
            compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(text,result)
        } finally { scenario.close();source.recycle() }
    }

    @Test fun parentCancelApplyAndDocumentHistoryKeepTextAndLinkedMaskTogether() {
        val (input,reference)=PhotoEditFixture.file(context)
        val text=PhotoText("変形テスト",.5f,.5f,.08f)
        val frame=PhotoLayer.Text(text).maskTransform(640f/420)!!
        val area=PhotoLayerMask(PhotoRegion(.2f,.2f,.8f,.8f),feather=.04f).withLink(true,frame,640f/420)
        val initial=PhotoDocument(texts=listOf(text),layerMasks=mapOf("text:${text.id}" to area));var latest=initial
        val geometry=PhotoTextGeometry(text);val pose=geometry.pose(text,640f/420);val corner=pose.corners(640f/420,geometry.aspect)[0]
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() {
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-layer-0").performClick()
            compose.onNodeWithTag("photo-layer-transform").performScrollTo().performClick();ready();mode(PhotoTransformMode.Distort)
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput { swipe(Offset(width*corner.x,height*corner.y),Offset(width*(corner.x+.03f),height*(corner.y+.03f)),250) };ready()
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();compose.onNodeWithTag("photo-transform-cancel").performClick();compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();compose.onNodeWithTag("photo-transform-apply").performClick();compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();compose.onNodeWithTag("photo-transform-apply").performClick();compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertNotNull(latest.texts.single().warp);assertEquals(text.text,latest.texts.single().text);assertEquals(initial.layerMasks,latest.layerMasks) }
            val applied=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(applied,latest) }
        } finally { scenario.close();input.delete() }
    }
}
