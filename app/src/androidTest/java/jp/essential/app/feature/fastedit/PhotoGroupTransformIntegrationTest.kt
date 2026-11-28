package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.*
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.*

class PhotoGroupTransformIntegrationTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val width=128;private val height=96
    private fun source():Bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply {
        for(y in 0 until height)for(x in 0 until width)setPixel(x,y,Color.argb(if(x<8)128 else 255,40+x,60+y,100+(x+y)%90))
    }
    private fun translation(dx:Int,dy:Int)=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.5f+dx.toFloat()/width,.5f+dy.toFloat()/height,1f,0f))
    private fun compare(expected:Bitmap,actual:Bitmap,label:String) {
        for(y in 0 until height)for(x in 0 until width) {
            val a=expected.getPixel(x,y);val b=actual.getPixel(x,y)
            assertTrue("$label alpha ($x,$y) 期待=${Color.alpha(a)} 実際=${Color.alpha(b)}",abs(Color.alpha(a)-Color.alpha(b))<=2)
            for(shift in listOf(16,8,0)) {
                val first=((a ushr shift and 255)*Color.alpha(a)/255f).roundToInt();val second=((b ushr shift and 255)*Color.alpha(b)/255f).roundToInt()
                assertTrue("$label 色 ($x,$y) 成分=$shift 期待=$first 実際=$second",abs(first-second)<=2)
            }
        }
    }
    private fun scene(outer:PhotoLayerGroup):PhotoDocument {
        val inner=PhotoLayerGroup(name="内側",opacity=.7f,passThrough=!outer.passThrough)
        val base=PhotoStroke(listOf(PhotoPoint(.25f,.3f),PhotoPoint(.7f,.65f)),.24f,Color.argb(190,220,50,40))
        val overlay=PhotoStroke(listOf(PhotoPoint(.3f,.6f),PhotoPoint(.65f,.35f)),.2f,Color.argb(170,30,80,230),blend=PhotoBlendMode.Multiply)
        val erase=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.15f,-1,erase=true,opacity=.35f)
        val clone=PhotoStroke(listOf(PhotoPoint(.6f,.55f)),.12f,-1,cloneSource=PhotoPoint(.35f,.4f),cloneHardness=.5f)
        val healing=clone.copy(id="healing",points=listOf(PhotoPoint(.45f,.6f)),healing=true)
        val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.04f,saturation=.8f))
        val outerKey="group:${outer.id}";val innerKey="group:${inner.id}"
        val parent=mapOf("stroke:${base.id}" to outerKey,"stroke:${overlay.id}" to outerKey,"stroke:${erase.id}" to outerKey,
            "adjustment:${adjustment.id}" to outerKey,innerKey to outerKey,"stroke:${clone.id}" to innerKey,"stroke:${healing.id}" to innerKey)
        return PhotoDocument(strokes=listOf(base,overlay,erase,clone,healing),adjustmentLayers=listOf(adjustment),groups=listOf(outer,inner),parentGroups=parent,
            layerOrder=listOf("stroke:${base.id}","stroke:${overlay.id}","stroke:${erase.id}","adjustment:${adjustment.id}","stroke:${clone.id}","stroke:${healing.id}",innerKey,outerKey),
            clippedLayers=setOf("stroke:${overlay.id}","stroke:${erase.id}"))
    }

    @Test fun emptyProjectedGroupsLeaveBackgroundExactlyUnchanged()=runBlocking<Unit> {
        val source=source();val engine=PhotoEditEngine(context)
        val transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.52f,.47f,.8f,18f,PhotoWarp(listOf(PhotoPoint(.1f,.1f),PhotoPoint(1f,-.1f),PhotoPoint(.9f,1f),PhotoPoint(-.1f,.9f)),width.toFloat()/height)))
        val baseline=engine.render(source,PhotoDocument())
        try { for(pass in listOf(true,false)) {
            val group=PhotoLayerGroup(opacity=.6f,passThrough=pass,transform=transform)
            val mask=PhotoLayerMask(PhotoRegion(.15f,.15f,.85f,.85f),feather=.05f)
            val actual=engine.render(source,PhotoDocument(groups=listOf(group),layerMasks=mapOf("group:${group.id}" to mask)))
            try { assertTrue("空グループの背景保持 通過=$pass",baseline.sameAs(actual)) }finally { actual.recycle() }
        } } finally { baseline.recycle();source.recycle();engine.releaseLayerCache() }
    }

    @Test fun legacyLinkedMaskAppearanceSurvivesIdentityTransformAndClearing()=runBlocking<Unit> {
        val source=source();val engine=PhotoEditEngine(context);val aspect=width.toFloat()/height
        try { for(sameFrame in listOf(false,true)) {
            val group=PhotoLayerGroup(opacity=.7f,passThrough=true);val key="group:${group.id}"
            val pose=PhotoMaskTransform(.5f,.5f,1f,-5f)
            val mask=PhotoLayerMask(PhotoRegion(.2f,.2f,.8f,.8f),feather=.05f,linked=true,
                origin=if(sameFrame)pose else PhotoMaskTransform(.4f,.45f,.8f,10f),pose=pose)
            val document=scene(group).copy(layerMasks=mapOf(key to mask))
            val transformed=document.withGroupTransform(key,translation(0,0),aspect)
            val expected=engine.render(source,document);val actual=engine.render(source,transformed)
            val cleared=engine.render(source,transformed.withGroupTransform(key,null,aspect))
            try { compare(expected,actual,"旧連動枠 同一=$sameFrame");compare(expected,cleared,"解除後 同一=$sameFrame") }
            finally { expected.recycle();actual.recycle();cleared.recycle() }
        } }finally { source.recycle();engine.releaseLayerCache() }
    }

    @Test fun integerConjugationMatchesLegacyCompositionWithMasksClippingAndSampling()=runBlocking<Unit> {
        val source=source();val engine=PhotoEditEngine(context);val dx=8;val dy=6
        try { for(pass in listOf(true,false))for(linked in listOf(true,false)) {
            val group=PhotoLayerGroup(opacity=.65f,passThrough=pass,blend=PhotoBlendMode.Multiply,transform=translation(dx,dy))
            val base=scene(group);val area=PhotoLayerMask(PhotoRegion(.2f,.2f,.8f,.8f),feather=.05f)
            val mask=if(linked)area.withLink(true,PhotoMaskTransform(0f,0f,1f,0f),width.toFloat()/height)else area
            val document=base.copy(layerMasks=mapOf("group:${group.id}" to mask))
            val localBefore=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            Canvas(localBefore).drawBitmap(source,-dx.toFloat(),-dy.toFloat(),Paint())
            val localMask=if(linked)area else area.copy(region=PhotoRegion(area.region.left-dx.toFloat()/width,area.region.top-dy.toFloat()/height,area.region.right-dx.toFloat()/width,area.region.bottom-dy.toFloat()/height))
            val referenceDoc=document.copy(groups=document.groups.map { it.copy(transform=null) },layerMasks=mapOf("group:${group.id}" to localMask))
            val localAfter=engine.render(localBefore,referenceDoc)
            val expected=source.copy(Bitmap.Config.ARGB_8888,true)
            for(y in 0 until height)for(x in 0 until width)if(x-dx in 0 until width && y-dy in 0 until height)expected.setPixel(x,y,localAfter.getPixel(x-dx,y-dy))
            val actual=engine.render(source,document)
            try { compare(expected,actual,"通過=$pass 連動=$linked") }
            finally { localBefore.recycle();localAfter.recycle();expected.recycle();actual.recycle() }
        } } finally { source.recycle();engine.releaseLayerCache() }
    }

    @Test fun nestedIntegerGroupsKeepChildrenAndRootSamplingCoordinates()=runBlocking<Unit> {
        val source=source();val engine=PhotoEditEngine(context)
        try { for(pass in listOf(true,false)) {
            val outer=PhotoLayerGroup(opacity=.8f,passThrough=pass,transform=translation(8,6))
            val inner=PhotoLayerGroup(opacity=.7f,passThrough=!pass,transform=translation(-4,3))
            val paint=PhotoStroke(listOf(PhotoPoint(.25f,.3f),PhotoPoint(.6f,.55f)),.2f,Color.argb(180,230,50,20))
            val clone=PhotoStroke(listOf(PhotoPoint(.55f,.5f)),.14f,-1,cloneSource=PhotoPoint(.3f,.35f),cloneHardness=.4f)
            val groupKey="group:${outer.id}";val innerKey="group:${inner.id}"
            val document=PhotoDocument(strokes=listOf(paint,clone),groups=listOf(outer,inner),parentGroups=mapOf("stroke:${paint.id}" to innerKey,"stroke:${clone.id}" to innerKey,innerKey to groupKey),
                layerOrder=listOf("stroke:${paint.id}","stroke:${clone.id}",innerKey,groupKey))
            val expectedDoc=document.copy(groups=document.groups.map { it.copy(transform=null) },strokes=document.strokes.map { value ->
                value.copy(points=value.points.map { PhotoPoint(it.x+4f/width,it.y+9f/height) },cloneSource=value.cloneSource?.let { PhotoPoint(it.x+4f/width,it.y+9f/height) })
            })
            val expected=engine.render(source,expectedDoc);val actual=engine.render(source,document)
            try { compare(expected,actual,"入れ子 通過=$pass") }finally { expected.recycle();actual.recycle() }
        } } finally { source.recycle();engine.releaseLayerCache() }
    }

    @Test fun isolatedPerspectiveMatchesIndependentNativeProjection()=runBlocking<Unit> {
        val source=source();val blank=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);val engine=PhotoEditEngine(context)
        val warp=PhotoWarp(listOf(PhotoPoint(.1f,.1f),PhotoPoint(.95f,0f),PhotoPoint(1.05f,1f),PhotoPoint(-.05f,.9f)),width.toFloat()/height)
        val transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.5f,.5f,.8f,13f,warp))
        val group=PhotoLayerGroup(passThrough=false,opacity=.7f,transform=transform)
        val stroke=PhotoStroke(listOf(PhotoPoint(.25f,.3f),PhotoPoint(.7f,.65f)),.2f,Color.argb(180,230,50,20))
        val doc=PhotoDocument(strokes=listOf(stroke),groups=listOf(group),parentGroups=mapOf("stroke:${stroke.id}" to "group:${group.id}"))
        val texture=engine.render(blank,doc.copy(groups=listOf(group.copy(opacity=1f,transform=null))))
        val expected=source.copy(Bitmap.Config.ARGB_8888,true);val actual=engine.render(source,doc)
        try {
            val points=FloatArray(8);val angle=Math.toRadians(13.0);val c=cos(angle);val s=sin(angle)
            warp.corners.forEachIndexed { index,p -> val x=(p.x-.5f)*.8f*width;val y=(p.y-.5f)*.8f*height
                points[index*2]=(width*.5+c*x-s*y).toFloat();points[index*2+1]=(height*.5+s*x+c*y).toFloat() }
            val matrix=Matrix().apply { assertTrue(setPolyToPoly(floatArrayOf(0f,0f,width.toFloat(),0f,width.toFloat(),height.toFloat(),0f,height.toFloat()),0,points,0,4)) }
            Canvas(expected).drawBitmap(texture,matrix,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha=(.7f*255).roundToInt() })
            compare(expected,actual,"分離グループの遠近")
        }finally { texture.recycle();expected.recycle();actual.recycle();blank.recycle();source.recycle();engine.releaseLayerCache() }
    }

    @Test fun passThroughPerspectiveMatchesNativeMultiplyOverUniformBackdrop()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(100,140,180)) }
        val blank=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);val engine=PhotoEditEngine(context)
        val warp=PhotoWarp(listOf(PhotoPoint(.1f,.1f),PhotoPoint(.95f,0f),PhotoPoint(1.05f,1f),PhotoPoint(-.05f,.9f)),width.toFloat()/height)
        val transform=PhotoGroupTransform(PhotoRegion(),PhotoLayerPose(.5f,.5f,.8f,13f,warp))
        val group=PhotoLayerGroup(passThrough=true,opacity=.7f,transform=transform)
        val stroke=PhotoStroke(listOf(PhotoPoint(.25f,.3f),PhotoPoint(.7f,.65f)),.2f,Color.argb(180,230,50,20),opacity=.8f,blend=PhotoBlendMode.Multiply)
        val doc=PhotoDocument(strokes=listOf(stroke),groups=listOf(group),parentGroups=mapOf("stroke:${stroke.id}" to "group:${group.id}"))
        val texture=engine.render(blank,PhotoDocument(strokes=listOf(stroke.copy(blend=PhotoBlendMode.Normal))))
        val expected=source.copy(Bitmap.Config.ARGB_8888,true);val actual=engine.render(source,doc)
        try {
            val points=FloatArray(8);val angle=Math.toRadians(13.0);val c=cos(angle);val s=sin(angle)
            warp.corners.forEachIndexed { index,p -> val x=(p.x-.5f)*.8f*width;val y=(p.y-.5f)*.8f*height
                points[index*2]=(width*.5+c*x-s*y).toFloat();points[index*2+1]=(height*.5+s*x+c*y).toFloat() }
            val matrix=Matrix().apply { assertTrue(setPolyToPoly(floatArrayOf(0f,0f,width.toFloat(),0f,width.toFloat(),height.toFloat(),0f,height.toFloat()),0,points,0,4)) }
            Canvas(expected).drawBitmap(texture,matrix,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha=(.7f*255).roundToInt();blendMode=BlendMode.MULTIPLY })
            for((name,bitmap) in listOf("expected" to expected,"actual" to actual))
                File(context.getExternalFilesDir(null),"photo-group-projection-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            compare(expected,actual,"通過グループの遠近乗算")
        } finally { texture.recycle();expected.recycle();actual.recycle();blank.recycle();source.recycle();engine.releaseLayerCache() }
    }

    @Test fun versionFiveRetainsHierarchyChildrenAndRejectsOlderDeclarations()=runBlocking<Unit> {
        val bitmap=source();val input=File(context.cacheDir,"group-transform-${System.nanoTime()}.png")
        input.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };val bytes=input.readBytes()
        val reference=ReferencedFile(Uri.fromFile(input),input.name,"image/png",ReferencedMediaType.Image,input.length(),widthPixels=width,heightPixels=height)
        val engine=PhotoEditEngine(context);val store=EditorProjectStore(context);val entries=mutableListOf<String>()
        try {
            val group=PhotoLayerGroup(transform=translation(8,6));val doc=scene(group)
            val entry=store.savePhoto(reference,doc,null);entries+=entry.id
            val manifest=File(context.filesDir,"fast-edit-projects/${entry.id}/manifest.json");val json=JSONObject(manifest.readText());assertEquals(5,json.getInt("version"))
            assertTrue(store.entries().any { it.id==entry.id })
            val restored=store.load(entry.id).photo!!;assertEquals(doc,restored)
            val expected=engine.render(bitmap,doc);val actual=engine.render(bitmap,restored)
            try {
                assertTrue(expected.sameAs(actual))
                val png=engine.export(reference,restored,null,false)
                try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(expected.sameAs(decoded)) }finally { decoded.recycle() } }finally { png.delete() }
            }finally { expected.recycle();actual.recycle() }
            for(version in 1..4) { json.put("version",version);manifest.writeText(json.toString());assertTrue(runCatching { store.load(entry.id) }.isFailure) }
            json.put("version",5).getJSONObject("payload").getJSONObject("document").getJSONArray("groups").getJSONObject(0).put("transform","invalid")
            manifest.writeText(json.toString());assertTrue(runCatching { store.load(entry.id) }.isFailure)
            val old=store.savePhoto(reference,doc.copy(groups=doc.groups.map { it.copy(transform=null) }),null);entries+=old.id
            val oldManifest=File(context.filesDir,"fast-edit-projects/${old.id}/manifest.json");val oldJson=JSONObject(oldManifest.readText());assertEquals(1,oldJson.getInt("version"))
            val array=oldJson.getJSONObject("payload").getJSONObject("document").getJSONArray("groups")
            for(index in 0 until array.length())array.getJSONObject(index).remove("transform")
            oldManifest.writeText(oldJson.toString());assertTrue(store.load(old.id).photo!!.groups.all { it.transform==null })
            assertArrayEquals(bytes,input.readBytes())
        } finally { bitmap.recycle();engine.releaseLayerCache();input.delete();entries.forEach { File(context.filesDir,"fast-edit-projects/$it").deleteRecursively() } }
    }
}
