package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.*

class PhotoProjectiveIntegrationTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun file(bitmap:Bitmap):Pair<File,ReferencedFile> {
        val path=File(context.cacheDir,"projective-${System.nanoTime()}.png")
        path.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        return path to ReferencedFile(Uri.fromFile(path),path.name,"image/png",ReferencedMediaType.Image,path.length(),widthPixels=bitmap.width,heightPixels=bitmap.height)
    }
    private fun nativeMatrix(layer:PhotoImageLayer,width:Int,height:Int,image:Bitmap):Matrix {
        val corners=layer.warp!!.corners
        val angle=Math.toRadians(layer.rotation.toDouble());val a=cos(angle);val b=sin(angle)
        val w=width*layer.scale;val h=w/layer.warp.imageAspect
        val destination=FloatArray(8)
        for(index in 0..3) {
            val x=(corners[index].x-.5f)*w;val y=(corners[index].y-.5f)*h
            destination[index*2]=(layer.x*width+a*x-b*y).toFloat()
            destination[index*2+1]=(layer.y*height+b*x+a*y).toFloat()
        }
        return Matrix().apply { assertTrue(setPolyToPoly(floatArrayOf(0f,0f,image.width.toFloat(),0f,image.width.toFloat(),image.height.toFloat(),0f,image.height.toFloat()),0,destination,0,4)) }
    }
    private fun nearPremultiplied(expected:Int,actual:Int,location:String) {
        val first=Color.alpha(expected);val second=Color.alpha(actual)
        assertTrue("射影alpha $location 期待=$first 実際=$second",abs(first-second)<=2)
        for(shift in listOf(16,8,0)) {
            val a=((expected ushr shift and 255)*first/255f).roundToInt()
            val b=((actual ushr shift and 255)*second/255f).roundToInt()
            assertTrue("射影の乗算済み色 $location 成分=$shift 期待=$a 実際=$b",abs(a-b)<=2)
        }
    }

    @Test fun pixelsMatchIndependentNativeQuadAndLinkedBrushSavePngKeepGeometry()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(200,160,Bitmap.Config.ARGB_8888)
        val image=Bitmap.createBitmap(128,64,Bitmap.Config.ARGB_8888)
        val colors=listOf(Color.argb(128,255,0,0),Color.argb(128,0,255,0),Color.argb(128,0,0,255),Color.argb(128,255,255,255))
        for(y in 0 until 64)for(x in 0 until 128)image.setPixel(x,y,colors[(if(y>=32)2 else 0)+(if(x>=64)1 else 0)])
        val (input,reference)=file(source);val (overlay,overlayReference)=file(image)
        val inputBytes=input.readBytes();val overlayBytes=overlay.readBytes()
        val engine=PhotoEditEngine(context)
        val warp=PhotoWarp(listOf(PhotoPoint(.1f,.1f),PhotoPoint(.95f,-.1f),PhotoPoint(1.05f,.95f),PhotoPoint(-.1f,1.1f)),2f)
        try {
            for(rotation in listOf(0f,25f)) {
                val base=PhotoImageLayer(overlayReference,x=.5f,y=.5f,scale=.8f,rotation=rotation)
                val warped=base.copy(warp=warp)
                val native=nativeMatrix(warped,200,160,image)
                val expected=Bitmap.createBitmap(200,160,Bitmap.Config.ARGB_8888)
                Canvas(expected).drawBitmap(image,native,Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                val actual=engine.render(source,PhotoDocument(imageLayers=listOf(warped)))
                for((name,bitmap) in listOf("expected" to expected,"actual" to actual))
                    File(context.getExternalFilesDir(null),"photo-projective-$rotation-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                try { for(y in 0 until 160)for(x in 0 until 200)nearPremultiplied(expected.getPixel(x,y),actual.getPixel(x,y),"角度=$rotation x=$x y=$y") }
                finally { expected.recycle();actual.recycle() }
                val originalFrame=PhotoLayer.Image(base).maskTransform(1.25f)!!
                val points=floatArrayOf(32f,16f,96f,16f,32f,48f,96f,48f)
                native.mapPoints(points)
                for(brush in listOf(false,true))for(hardness in if(brush)listOf(1f,.2f) else listOf(1f)) {
                    // 初期回転を含む左半分の範囲と筆の位置を、同じレイヤー座標から作る。
                    val local=PhotoPlane.affine(base.x,base.y,base.scale,base.rotation,1.25f)
                    val brushPoint=local.point(PhotoPoint(-.25f,-.25f*1.25f/2))
                    val area=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f),brushes=if(brush)listOf(PhotoMaskBrushStroke(listOf(brushPoint),.12f,hardness=hardness)) else emptyList())
                    val linked=area.withLink(true,originalFrame,1.25f)
                    val document=PhotoDocument(imageLayers=listOf(warped),layerMasks=mapOf("image:${base.id}" to linked))
                    val rendered=engine.render(source,document)
                    try {
                        if(rotation==0f && hardness==1f) {
                            val leftTop=rendered.getPixel(points[0].roundToInt(),points[1].roundToInt())
                            assertEquals(if(brush)0 else 128,Color.alpha(leftTop))
                            assertEquals(0,Color.alpha(rendered.getPixel(points[2].roundToInt(),points[3].roundToInt())))
                            assertEquals(128,Color.alpha(rendered.getPixel(points[4].roundToInt(),points[5].roundToInt())))
                        }
                        val frame=PhotoLayer.Image(warped).maskTransform(1.25f)!!
                        val unlinked=linked.withLink(false,frame,1.25f)
                        val relinked=unlinked.withLink(true,frame,1.25f)
                        val savedDocument=document.copy(layerMasks=mapOf("image:${base.id}" to relinked))
                        val store=EditorProjectStore(context);val entry=store.savePhoto(reference,savedDocument,null)
                        try {
                            val manifest=File(context.filesDir,"fast-edit-projects/${entry.id}/manifest.json")
                            val versioned=JSONObject(manifest.readText());assertEquals(2,versioned.getInt("version"))
                            val restored=store.load(entry.id).photo!!
                            assertEquals(warp,restored.imageLayers.single().warp)
                            assertEquals(relinked.origin,restored.layerMasks.values.single().origin)
                            val restoredPixels=engine.render(source,restored)
                            try { assertTrue(rendered.sameAs(restoredPixels)) } finally { restoredPixels.recycle() }
                            val png=engine.export(reference,restored,null,false)
                            try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(rendered.sameAs(decoded)) } finally { decoded.recycle() } }
                            finally { png.delete() }
                            versioned.put("version",1);manifest.writeText(versioned.toString())
                            assertTrue("射影を旧形式と偽った保存は拒否",runCatching { store.load(entry.id) }.isFailure)
                        } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
                    } finally { rendered.recycle() }
                }
            }
            assertArrayEquals(inputBytes,input.readBytes());assertArrayEquals(overlayBytes,overlay.readBytes())
        } finally { source.recycle();image.recycle();engine.releaseLayerCache();input.delete();overlay.delete() }
    }

    @Test fun legacyMissingWarpAndPlaneRemainReadableAndMalformedNewFieldsAreRejected()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(80,80,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val (input,reference)=file(source);val layer=PhotoImageLayer(reference)
        val frame=PhotoLayer.Image(layer).maskTransform()!!
        val document=PhotoDocument(imageLayers=listOf(layer),layerMasks=mapOf("image:${layer.id}" to PhotoLayerMask().withLink(true,frame,1f)))
        val store=EditorProjectStore(context);val entry=store.savePhoto(reference,document,null)
        try {
            val manifest=File(context.filesDir,"fast-edit-projects/${entry.id}/manifest.json")
            val json=JSONObject(manifest.readText());val photo=json.getJSONObject("payload").getJSONObject("document")
            assertEquals(1,json.getInt("version"))
            val image=photo.getJSONArray("layers").getJSONObject(0);image.remove("warp")
            val mask=photo.getJSONArray("layerMasks").getJSONObject(0)
            mask.getJSONObject("origin").remove("plane");mask.getJSONObject("pose").remove("plane")
            manifest.writeText(json.toString())
            val restored=store.load(entry.id).photo!!
            assertNull(restored.imageLayers.single().warp);assertNull(restored.layerMasks.values.single().origin!!.plane)
            image.put("warp","invalid");manifest.writeText(json.toString())
            assertTrue(runCatching { store.load(entry.id) }.isFailure)
            image.remove("warp");mask.getJSONObject("origin").put("plane","invalid");manifest.writeText(json.toString())
            assertTrue(runCatching { store.load(entry.id) }.isFailure)
        } finally { source.recycle();input.delete();File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
    }
}
