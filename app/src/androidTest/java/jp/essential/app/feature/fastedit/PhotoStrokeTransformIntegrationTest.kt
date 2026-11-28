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

class PhotoStrokeTransformIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun stroke(kind:Int,single:Boolean=false)=PhotoStroke(if(single)listOf(PhotoPoint(.5f,.45f))else listOf(PhotoPoint(.35f,.35f),PhotoPoint(.5f,.5f),PhotoPoint(.65f,.55f)),
        .09f,Color.argb(190,240,40,70),erase=kind==1,opacity=.65f,cloneSource=if(kind>=2)PhotoPoint(.15f,.15f)else null,cloneHardness=if(kind>=2).4f else 1f,healing=kind==3)
    private fun changed(stroke:PhotoStroke,aspect:Float):PhotoStroke {
        val geometry=PhotoStrokeGeometry(stroke,aspect)
        val warp=PhotoWarp(listOf(PhotoPoint(.06f,.08f),PhotoPoint(1.02f,-.05f),PhotoPoint(.93f,1.03f),PhotoPoint(-.04f,.92f)),geometry.aspect)
        return geometry.withPose(geometry.initial.copy(x=geometry.initial.x+.04f,y=geometry.initial.y-.02f,scale=geometry.initial.scale*1.1f,rotation=17f,warp=warp))
    }
    private fun native(stroke:PhotoStroke,width:Int,height:Int):Matrix {
        val frame=stroke.transform!!;val b=frame.bounds;val pose=frame.pose
        val original=floatArrayOf(b.left*width,b.top*height,b.right*width,b.top*height,b.right*width,b.bottom*height,b.left*width,b.bottom*height)
        val destination=FloatArray(8);val a=cos(Math.toRadians(pose.rotation.toDouble()));val s=sin(Math.toRadians(pose.rotation.toDouble()))
        val aspect=(b.right-b.left)*width/((b.bottom-b.top)*height)
        (pose.warp?.corners ?: PhotoWarp.UnitCorners).forEachIndexed { index,point ->
            val x=(point.x-.5f)*pose.scale*width;val y=(point.y-.5f)*pose.scale*width/aspect
            destination[index*2]=(pose.x*width+a*x-s*y).toFloat();destination[index*2+1]=(pose.y*height+s*x+a*y).toFloat()
        }
        return Matrix().apply { assertTrue(setPolyToPoly(original,0,destination,0,4)) }
    }
    private fun compare(expected:Bitmap,actual:Bitmap,label:String) {
        for(y in 0 until expected.height)for(x in 0 until expected.width) {
            val first=expected.getPixel(x,y);val second=actual.getPixel(x,y)
            assertTrue("$label alpha ($x,$y) 期待=${Color.alpha(first)} 実際=${Color.alpha(second)}",abs(Color.alpha(first)-Color.alpha(second))<=2)
            for(shift in listOf(16,8,0)) {
                val a=((first ushr shift and 255)*Color.alpha(first)/255f).roundToInt();val b=((second ushr shift and 255)*Color.alpha(second)/255f).roundToInt()
                assertTrue("$label 色 ($x,$y) 成分=$shift 期待=$a 実際=$b",abs(a-b)<=2)
            }
        }
    }
    @Test fun fourStrokeKindsAndBlendKeepNativeProjectionAndSampling()=runBlocking<Unit> {
        val source=PhotoEditFixture.bitmap();val width=source.width;val height=source.height;val aspect=width.toFloat()/height
        val engine=PhotoEditEngine(context)
        try { for(kind in 0..3)for(single in listOf(false,true))for(blend in listOf(PhotoBlendMode.Normal,PhotoBlendMode.Multiply)) {
            val original=stroke(kind,single).copy(blend=blend);val transformed=changed(original,aspect)
            val matrix=native(transformed,width,height);val expected=source.copy(Bitmap.Config.ARGB_8888,true);val canvas=Canvas(expected)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                if(blend==PhotoBlendMode.Multiply)blendMode=BlendMode.MULTIPLY
            }
            if(kind>=2) {
                val pixels=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                try {
                    val base=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    if(kind==3)drawPhotoHealing(Canvas(pixels),source,original,base)else drawPhotoClone(Canvas(pixels),source,original,base)
                    canvas.drawBitmap(pixels,matrix,paint)
                } finally { pixels.recycle() }
            } else {
                canvas.concat(matrix);paint.color=if(kind==1)Color.WHITE else original.color;paint.alpha=(paint.alpha*original.opacity).roundToInt()
                paint.strokeWidth=original.width*minOf(width,height);paint.style=Paint.Style.STROKE;paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
                if(kind==1)paint.xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                val points=original.points
                if(single)canvas.drawCircle(points[0].x*width,points[0].y*height,paint.strokeWidth/2,Paint(paint).apply { style=Paint.Style.FILL })
                else { val path=Path().apply { moveTo(points[0].x*width,points[0].y*height);points.drop(1).forEach { lineTo(it.x*width,it.y*height) } };canvas.drawPath(path,paint) }
            }
            val actual=engine.render(source,PhotoDocument(strokes=listOf(transformed)))
            try { compare(expected,actual,"種=$kind 点=$single 合成=$blend") } finally { expected.recycle();actual.recycle() }
        } } finally { source.recycle();engine.releaseLayerCache() }
    }

    @Test fun masksSaveEditAndPngRetainPointsSourceAndReferenceFrame()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context);val bytes=input.readBytes();val engine=PhotoEditEngine(context);val source=engine.load(reference)
        val aspect=source.width.toFloat()/source.height;val store=EditorProjectStore(context);val cache=PhotoLayerMaskCache();val entries=mutableListOf<String>()
        try {
            val old=store.savePhoto(reference,PhotoDocument(strokes=listOf(stroke(0))),null);entries+=old.id
            val oldManifest=File(context.filesDir,"fast-edit-projects/${old.id}/manifest.json");val oldJson=JSONObject(oldManifest.readText());assertEquals(1,oldJson.getInt("version"))
            oldJson.getJSONObject("payload").getJSONObject("document").getJSONArray("strokes").getJSONObject(0).remove("transform")
            oldManifest.writeText(oldJson.toString());assertNull(store.load(old.id).photo!!.strokes.single().transform)
            for(kind in 0..3) {
                val original=stroke(kind);val transformed=changed(original,aspect)
                val area=PhotoLayerMask(PhotoRegion(.2f,.2f,.7f,.7f),feather=.05f,shape=PhotoMaskShape.Ellipse)
                val linked=area.withLink(true,PhotoLayer.Stroke(original).maskTransform(aspect)!!,aspect)
                val frame=PhotoLayer.Stroke(transformed).maskTransform(aspect)!!
                val pixels=cache.bitmap(linked,source.width,source.height,frame)
                val inverse=Matrix();assertTrue(native(transformed,source.width,source.height).invert(inverse));val point=FloatArray(2)
                for(y in 0 until source.height)for(x in 0 until source.width) {
                    point[0]=x+.5f;point[1]=y+.5f;inverse.mapPoints(point)
                    val expected=(area.coverage(point[0]/source.width,point[1]/source.height,aspect)*255).roundToInt()
                    assertTrue("連動マスク 種=$kind ($x,$y)",abs(expected-Color.alpha(pixels.getPixel(x,y)))<=2)
                }
                val frozen=linked.withLink(false,frame,aspect);val relinked=frozen.withLink(true,frame,aspect)
                assertTrue(pixels.sameAs(cache.bitmap(frozen,source.width,source.height)));assertTrue(pixels.sameAs(cache.bitmap(relinked,source.width,source.height,frame)))
                val document=PhotoDocument(strokes=listOf(transformed),layerMasks=mapOf("stroke:${original.id}" to relinked))
                val entry=store.savePhoto(reference,document,null);entries+=entry.id
                val manifest=File(context.filesDir,"fast-edit-projects/${entry.id}/manifest.json");val json=JSONObject(manifest.readText());assertEquals(4,json.getInt("version"))
                val restored=store.load(entry.id).photo!!;assertEquals(document.copy(layerOrder=document.layers().map { it.key }),restored)
                val edited=restored.copy(strokes=listOf(restored.strokes.single().copy(width=.12f,color=Color.BLUE,cloneHardness=if(kind>=2).8f else 1f)))
                assertEquals(transformed.transform,edited.strokes.single().transform);assertEquals(original.points,edited.strokes.single().points);assertEquals(original.cloneSource,edited.strokes.single().cloneSource)
                val editedEntry=store.savePhoto(reference,edited,null);entries+=editedEntry.id
                val loaded=store.load(editedEntry.id).photo!!;assertEquals(edited,loaded)
                val expected=engine.render(source,edited);val actual=engine.render(source,loaded)
                try {
                    assertTrue(expected.sameAs(actual))
                    val png=engine.export(reference,loaded,null,false)
                    try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(expected.sameAs(decoded)) }finally { decoded.recycle() } }finally { png.delete() }
                }finally { expected.recycle();actual.recycle() }
                for(version in 1..3) { json.put("version",version);manifest.writeText(json.toString());assertTrue(runCatching { store.load(entry.id) }.isFailure) }
                json.put("version",4).getJSONObject("payload").getJSONObject("document").getJSONArray("strokes").getJSONObject(0).put("transform","invalid")
                manifest.writeText(json.toString());assertTrue(runCatching { store.load(entry.id) }.isFailure)
            }
            assertArrayEquals(bytes,input.readBytes())
        } finally { source.recycle();engine.releaseLayerCache();cache.clear();input.delete();entries.forEach { File(context.filesDir,"fast-edit-projects/$it").deleteRecursively() } }
    }

    private fun ready()=compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-transform-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } }
    private fun mode(value:PhotoTransformMode) {
        compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-transform-mode-${value.name}").fetchSemanticsNodes().any { !it.config.contains(SemanticsProperties.Disabled) } }
        compose.onNodeWithTag("photo-transform-mode-${value.name}").performScrollTo().performClick().assertIsSelected()
    }
    @Test fun sharedModesUseCroppedRotatedMirroredCoordinatesAndKeepUndoAndReset() {
        val source=PhotoEditFixture.bitmap();val aspect=source.width.toFloat()/source.height;val original=stroke(0)
        val geometry=PhotoStrokeGeometry(original,aspect);val initial=geometry.initial;val corner=initial.corners(aspect,geometry.aspect)[0]
        val document=PhotoDocument(strokes=listOf(original),crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=8f)
        val display=PhotoDisplayGeometry(document,aspect)
        try { for(selected in listOf(PhotoTransformMode.Distort,PhotoTransformMode.Perspective,PhotoTransformMode.Skew)) {
            var result:PhotoStroke?=null;val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            val delta=when(selected) { PhotoTransformMode.Distort->PhotoPoint(initial.scale*.1f,initial.scale/geometry.aspect*aspect*.075f);PhotoTransformMode.Perspective->PhotoPoint(initial.scale*.12f,0f);else->PhotoPoint(0f,initial.scale/geometry.aspect*aspect*.09f) }
            val start=display.display(corner);val target=display.display(PhotoPoint(corner.x+delta.x,corner.y+delta.y))
            try {
                scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoStrokeTransformEditor(source,document,original,null,{}, {result=it}) } } }
                ready();mode(selected)
                compose.onNodeWithTag("photo-transform-canvas").performTouchInput { down(Offset(width*start.x,height*start.y));moveTo(Offset(width*target.x,height*target.y),150);cancel() }
                ready();compose.onNodeWithTag("photo-transform-undo").assertIsNotEnabled()
                compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                    val first=Offset(width*start.x,height*start.y);val change=Offset(width*(target.x-start.x),height*(target.y-start.y))
                    down(first);moveTo(first+change*1.2f,100);moveTo(first+change*.5f,100);moveTo(first+change,100);up()
                };ready();compose.onNodeWithTag("photo-transform-apply").performClick()
                val applied=result!!;val points=applied.transform!!.pose.warp!!.corners
                when(selected) { PhotoTransformMode.Distort->{assertEquals(.1f,points[0].x,.006f);assertEquals(.075f,points[0].y,.006f)};PhotoTransformMode.Perspective->{assertEquals(.12f,points[0].x,.006f);assertEquals(.88f,points[1].x,.006f)};else->{assertEquals(.09f,points[0].y,.006f);assertEquals(1.09f,points[3].y,.006f)} }
                assertEquals(original.points,applied.points);assertEquals(original.width,applied.width,0f)
                compose.onNodeWithTag("photo-transform-undo").performClick();ready();compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(original,result)
                compose.onNodeWithTag("photo-transform-redo").performClick();ready();compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(applied,result)
                val image=compose.onNodeWithTag("photo-transform-editor").captureToImage().asAndroidBitmap()
                try { File(context.getExternalFilesDir(null),"photo-stroke-transform-${selected.name}-ui.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { image.recycle() }
                val from=display.display(PhotoPoint(.5f,.5f));val to=display.display(PhotoPoint(.525f,.52f))
                compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                    val radius=minOf(width,height)*.15f;val shift=Offset(width*(to.x-from.x),height*(to.y-from.y))
                    down(0,center-Offset(radius,0f));down(1,center+Offset(radius,0f));updatePointerTo(0,center-Offset(radius,0f)+shift);updatePointerTo(1,center+Offset(radius,0f)+shift);move(32);up(0);up(1)
                };ready();compose.onNodeWithTag("photo-transform-apply").performClick()
                assertEquals(applied.transform.pose.x+.025f,result!!.transform!!.pose.x,.003f);assertEquals(applied.transform.pose.y+.02f,result!!.transform!!.pose.y,.003f)
                val moved=result;compose.onNodeWithTag("photo-transform-reset").performClick();ready();compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(original,result)
                compose.onNodeWithTag("photo-transform-undo").performClick();ready();compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(moved,result)
            } finally { scenario.close() }
        } } finally { source.recycle() }
    }

    @Test fun fourKindsKeepParentCancellationAndDocumentHistory() {
        val (input,reference)=PhotoEditFixture.file(context);val aspect=640f/420
        try { for(kind in 0..3) {
            val original=stroke(kind);val geometry=PhotoStrokeGeometry(original,aspect);val corner=geometry.initial.corners(aspect,geometry.aspect)[0]
            val linked=PhotoLayerMask(PhotoRegion(.15f,.15f,.85f,.85f),feather=.03f).withLink(true,PhotoLayer.Stroke(original).maskTransform(aspect)!!,aspect)
            val initial=PhotoDocument(strokes=listOf(original),layerMasks=mapOf("stroke:${original.id}" to linked));var latest=initial
            val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            fun open() {
                compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();compose.onNodeWithTag("photo-stroke-layer-0").performClick()
                compose.onNodeWithTag("photo-layer-transform").performScrollTo().performClick();ready();mode(PhotoTransformMode.Distort)
                compose.onNodeWithTag("photo-transform-canvas").performTouchInput { swipe(Offset(width*corner.x,height*corner.y),Offset(width*(corner.x+.03f),height*(corner.y+.03f)),250) };ready()
            }
            try {
                scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
                open();compose.onNodeWithTag("photo-transform-cancel").performClick();compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
                open();compose.onNodeWithTag("photo-transform-apply").performClick();compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
                open();compose.onNodeWithTag("photo-transform-apply").performClick();compose.onNodeWithTag("photo-apply").performClick()
                compose.runOnIdle { assertNotNull("種=$kind",latest.strokes.single().transform);assertEquals(original.points,latest.strokes.single().points);assertEquals(initial.layerMasks,latest.layerMasks) }
                val applied=latest;compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
                compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(applied,latest) }
            } finally { scenario.close() }
        } } finally { input.delete() }
    }
}
