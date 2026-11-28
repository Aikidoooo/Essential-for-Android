package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoBlendIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun solid(color:Int):Pair<File,ReferencedFile> {
        val file=File(context.cacheDir,"blend-${System.nanoTime()}.png")
        val bitmap=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { bitmap.recycle() }
        return file to ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=64,heightPixels=64)
    }
    @Test fun equalRgbTotalsKeepBaseThroughOpacityMaskAndPng()=runBlocking<Unit> {
        val (baseFile,base)=solid(Color.rgb(0,200,0));val (topFile,top)=solid(Color.rgb(100,0,100))
        val original=baseFile.readBytes();val upper=topFile.readBytes()
        val engine=PhotoEditEngine(context);val source=engine.load(base)
        try {
            for(mode in listOf(PhotoBlendMode.DarkerColor,PhotoBlendMode.LighterColor))for(opacity in listOf(1f,.5f)) {
                val layer=PhotoImageLayer(top,scale=1f,blend=mode,opacity=opacity)
                val document=PhotoDocument(imageLayers=listOf(layer),layerMasks=mapOf("image:${layer.id}" to PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f),feather=.1f)))
                val result=engine.render(source,document)
                try {
                    assertTrue("${mode.name}:$opacity",source.sameAs(result))
                    val output=engine.export(base,document,null,false)
                    try {
                        val decoded=BitmapFactory.decodeFile(output.absolutePath)
                        try { assertTrue(source.sameAs(decoded)) } finally { decoded.recycle() }
                    } finally { output.delete() }
                } finally { result.recycle() }
            }
            assertArrayEquals(original,baseFile.readBytes());assertArrayEquals(upper,topFile.readBytes())
        } finally { source.recycle();engine.releaseLayerCache();baseFile.delete();topFile.delete() }
    }
    @Test fun chromaticPixelsAlphaMasksAndPngMatchKnownColors()=runBlocking<Unit> {
        val (baseFile,base)=solid(Color.rgb(51,102,153));val (topFile,top)=solid(Color.rgb(204,51,102))
        val engine=PhotoEditEngine(context);val source=engine.load(base);val original=baseFile.readBytes();val upper=topFile.readBytes()
        val expected=mapOf(PhotoBlendMode.Hue to Color.rgb(160,58,92),PhotoBlendMode.Saturation to Color.rgb(30,107,183),
            PhotoBlendMode.Color to Color.rgb(194,41,92),PhotoBlendMode.Luminosity to Color.rgb(61,112,163),
            PhotoBlendMode.LinearBurn to Color.rgb(0,0,0),PhotoBlendMode.LinearDodge to Color.rgb(255,153,255),
            PhotoBlendMode.LinearLight to Color.rgb(204,0,102),PhotoBlendMode.VividLight to Color.rgb(128,0,128),
            PhotoBlendMode.PinLight to Color.rgb(153,102,153),PhotoBlendMode.HardMix to Color.rgb(255,0,255),
            PhotoBlendMode.Subtract to Color.rgb(0,51,51),PhotoBlendMode.Divide to Color.rgb(64,255,255),
            PhotoBlendMode.DarkerColor to Color.rgb(51,102,153),PhotoBlendMode.LighterColor to Color.rgb(204,51,102))
        fun near(expected:Int,actual:Int) { for(shift in listOf(24,16,8,0))assertEquals((expected ushr shift and 255).toDouble(),(actual ushr shift and 255).toDouble(),2.0) }
        try {
            for((mode,color) in expected) {
                val layer=PhotoImageLayer(top,scale=1f,blend=mode)
                val mask=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))
                val document=PhotoDocument(imageLayers=listOf(layer),layerMasks=mapOf("image:${layer.id}" to mask))
                val result=engine.render(source,document)
                try {
                    near(color,result.getPixel(16,32));near(Color.rgb(51,102,153),result.getPixel(48,32))
                    val output=engine.export(base,document,null,false)
                    try { val decoded=BitmapFactory.decodeFile(output.absolutePath);try { assertTrue(mode.name,decoded.sameAs(result)) } finally { decoded.recycle() } } finally { output.delete() }
                } finally { result.recycle() }
                val half=engine.render(source,document.copy(imageLayers=listOf(layer.copy(opacity=.5f))))
                val partial=Color.rgb((51+Color.red(color))/2,(102+Color.green(color))/2,(153+Color.blue(color))/2)
                try { near(partial,half.getPixel(16,32)) } finally { half.recycle() }
                // RGBごとに値が異なる補正を実描画し、調整レイヤー経路も検証する。
                val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(filter=PhotoFilter.Mono),blend=mode)
                val normal=engine.render(source,PhotoDocument(adjustmentLayers=listOf(adjustment.copy(blend=PhotoBlendMode.Normal))))
                try {
                    val next=normal.getPixel(32,32)
                    val adjusted=engine.render(source,PhotoDocument(adjustmentLayers=listOf(adjustment),layerMasks=mapOf("adjustment:${adjustment.id}" to mask)))
                    try { near(compositePhotoBlend(source.getPixel(32,32),next,mode),adjusted.getPixel(16,32));near(source.getPixel(48,32),adjusted.getPixel(48,32)) } finally { adjusted.recycle() }
                } finally { normal.recycle() }
            }
            assertArrayEquals(original,baseFile.readBytes());assertArrayEquals(upper,topFile.readBytes())
        } finally { source.recycle();engine.releaseLayerCache();baseFile.delete();topFile.delete() }
    }
    @Test fun realPixelsMaskOpacityAdjustmentAndPngUseAllModes()=runBlocking<Unit> {
        val (baseFile,base)=solid(Color.rgb(64,64,64));val (topFile,top)=solid(Color.rgb(192,192,192))
        val engine=PhotoEditEngine(context);val source=engine.load(base);val bytes=topFile.readBytes()
        try {
            // 固定した既知色の期待値を使い、モデル同士の一致だけで出力を正解扱いにしない。
            val expected=listOf(192,48,208,96,64,192,1,255,96,161,128,160,64,64,64,192,1,255,193,130,129,255,0,85,64,192,192)
            for((index,mode) in PhotoBlendMode.entries.withIndex()) {
                val layer=PhotoImageLayer(top,scale=1f,blend=mode)
                val document=PhotoDocument(imageLayers=listOf(layer),layerMasks=mapOf("image:${layer.id}" to PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))))
                val result=engine.render(source,document)
                try {
                    assertEquals(mode.name,expected[index].toDouble(),Color.red(result.getPixel(16,32)).toDouble(),3.0)
                    assertEquals(Color.rgb(64,64,64),result.getPixel(48,32))
                    val export=engine.export(base,document,null,false)
                    try {
                        val png=BitmapFactory.decodeFile(export.absolutePath)
                        try { assertTrue(mode.name,png.sameAs(result)) } finally { png.recycle() }
                    } finally { export.delete() }
                } finally { result.recycle() }
                val half=engine.render(source,document.copy(imageLayers=listOf(layer.copy(opacity=.5f))))
                try {
                    if(mode==PhotoBlendMode.Dissolve) {
                        var selected=0
                        for(y in 0 until 64)for(x in 0 until 32) {
                            val pixel=half.getPixel(x,y)
                            val red=Color.red(pixel)
                            assertTrue("x=$x y=$y pixel=${Integer.toHexString(pixel)}",kotlin.math.abs(red-64)<=1 || kotlin.math.abs(red-192)<=1)
                            if(red>=191)selected++
                        }
                        assertTrue("半透明ディゾルブの画素数が偏っています: $selected",selected in 820..1228)
                        for(y in 0 until 64)for(x in 32 until 64)assertEquals(Color.rgb(64,64,64),half.getPixel(x,y))
                        val repeated=engine.render(source,document.copy(imageLayers=listOf(layer.copy(opacity=.5f))))
                        try { assertTrue("同じレイヤーは再描画しても点滅しない",half.sameAs(repeated)) } finally { repeated.recycle() }
                    } else assertEquals(mode.name,(64+expected[index])/2.0,Color.red(half.getPixel(16,32)).toDouble(),3.0)
                } finally { half.recycle() }
                val adjusted=blendPhotoAdjustment(Color.argb(128,64,64,64),Color.rgb(192,192,192),1f,mode)
                assertEquals(128,Color.alpha(adjusted));assertEquals(expected[index].toDouble(),Color.red(adjusted).toDouble(),2.0)
                val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.5f),blend=mode,opacity=.5f)
                val adjustmentDocument=PhotoDocument(adjustmentLayers=listOf(adjustment),layerMasks=mapOf("adjustment:${adjustment.id}" to PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))))
                val adjustmentResult=engine.render(source,adjustmentDocument)
                try {
                    if(mode==PhotoBlendMode.Dissolve)assertTrue(Color.red(adjustmentResult.getPixel(16,32)) in setOf(64,192))
                    else assertEquals(mode.name,(64+expected[index])/2.0,Color.red(adjustmentResult.getPixel(16,32)).toDouble(),3.0)
                    assertEquals(Color.rgb(64,64,64),adjustmentResult.getPixel(48,32))
                } finally { adjustmentResult.recycle() }
            }
            // 下層が透明でも色が黒く潰れず、上層の不透明度だけが残る。
            val transparent=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
            try {
                for(mode in PhotoBlendMode.entries.filter { it.usesPixelBlend }) {
                    val result=engine.render(transparent,PhotoDocument(imageLayers=listOf(PhotoImageLayer(top,scale=1f,blend=mode,opacity=.5f))))
                    try {
                        if(mode==PhotoBlendMode.Dissolve) {
                            val pixel=result.getPixel(32,32)
                            assertTrue(Color.alpha(pixel)==0 || Color.alpha(pixel)==255)
                            assertEquals(if(Color.alpha(pixel)==0)0 else 192,Color.red(pixel))
                        } else { assertEquals(128.0,Color.alpha(result.getPixel(32,32)).toDouble(),1.0);assertEquals(192.0,Color.red(result.getPixel(32,32)).toDouble(),2.0) }
                    } finally { result.recycle() }
                }
            } finally { transparent.recycle() }
            assertArrayEquals(bytes,topFile.readBytes());assertEquals(Color.rgb(64,64,64),source.getPixel(16,32))
        } finally { source.recycle();engine.releaseLayerCache();baseFile.delete();topFile.delete() }
    }
    @Test fun dissolveIsStableAcrossTextStrokeAdjustmentAndGroupLayers()=runBlocking<Unit> {
        val (baseFile,base)=solid(Color.rgb(64,64,64));val (layerFile,layerFileRef)=solid(Color.rgb(200,20,10))
        val baseBytes=baseFile.readBytes();val layerBytes=layerFile.readBytes()
        val engine=PhotoEditEngine(context);val source=engine.load(base)
        val stroke=PhotoStroke(listOf(PhotoPoint(.1f,.5f),PhotoPoint(.9f,.5f)),.2f,Color.RED,id="dissolve-stroke",opacity=.5f,blend=PhotoBlendMode.Dissolve)
        val text=PhotoText("D",x=.5f,y=.75f,size=.8f,color=Color.RED,id="dissolve-text",opacity=.5f,blend=PhotoBlendMode.Dissolve)
        val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.5f),id="dissolve-adjustment",opacity=.5f,blend=PhotoBlendMode.Dissolve)
        val group=PhotoLayerGroup(id="dissolve-group",name="Dissolve",opacity=.5f,blend=PhotoBlendMode.Dissolve,passThrough=false)
        val child=PhotoImageLayer(layerFileRef,id="dissolve-child",scale=1f)
        val documents=listOf(
            "描画" to PhotoDocument(strokes=listOf(stroke)),
            "文字" to PhotoDocument(texts=listOf(text)),
            "調整" to PhotoDocument(adjustmentLayers=listOf(adjustment)),
            "グループ" to PhotoDocument(imageLayers=listOf(child),groups=listOf(group),parentGroups=mapOf("image:${child.id}" to "group:${group.id}"))
        )
        try {
            for((label,document) in documents) {
                val first=engine.render(source,document)
                try {
                    val repeated=engine.render(source,document)
                    try {
                        assertTrue("${label}の粒は再描画後も固定",first.sameAs(repeated))
                        var changed=0
                        for(y in 0 until first.height)for(x in 0 until first.width)if(first.getPixel(x,y)!=source.getPixel(x,y))changed++
                        assertTrue("${label}に描画結果がありません",changed>0)
                    } finally { repeated.recycle() }
                } finally { first.recycle() }
            }
            assertArrayEquals(baseBytes,baseFile.readBytes());assertArrayEquals(layerBytes,layerFile.readBytes())
        } finally { source.recycle();engine.releaseLayerCache();baseFile.delete();layerFile.delete() }
    }
    @Test fun compactMenuDraftUndoAndEveryLayerTypeRoundTrip()=runBlocking<Unit> {
        val (file,reference)=solid(Color.rgb(64,64,64));var saved:EditorProjectEntry?=null
        val initial=PhotoDocument(imageLayers=listOf(PhotoImageLayer(reference)),texts=listOf(PhotoText("文字")),
            strokes=listOf(PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.1f,Color.RED)),adjustmentLayers=listOf(PhotoAdjustmentLayer()))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-Dissolve").performScrollTo().assertTextContains("ディゾルブ").performClick()
            compose.onNodeWithTag("photo-blend-open").assertTextContains("ディゾルブ",substring=true)
            compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-DarkerColor").performScrollTo().performClick()
            compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-LighterColor").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-open").assertTextContains("カラー比較（明）",substring=true)
            val shot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-color-blend-menu.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(PhotoBlendMode.LighterColor,latest.adjustmentLayers.single().blend) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-Dissolve").performScrollTo().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(PhotoBlendMode.Dissolve,latest.adjustmentLayers.single().blend) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(PhotoBlendMode.LighterColor,latest.adjustmentLayers.single().blend) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(PhotoBlendMode.Dissolve,latest.adjustmentLayers.single().blend) }
            val store=EditorProjectStore(context)
            for(mode in PhotoBlendMode.entries) {
                var document=latest
                document.layers().forEach { document=document.styleLayer(it,blend=mode) }
                saved=store.savePhoto(reference,document,null)
                val restored=store.load(saved!!.id).photo!!
                assertEquals(document.layers().map { it.key to it.blend },restored.layers().map { it.key to it.blend })
                assertEquals(document.strokes,restored.strokes);assertEquals(document.texts,restored.texts)
                File(context.filesDir,"fast-edit-projects/${saved!!.id}").deleteRecursively();saved=null
            }
        } finally { scenario.close();file.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
}
