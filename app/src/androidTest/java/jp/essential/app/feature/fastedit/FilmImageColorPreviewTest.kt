package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

class FilmImageColorPreviewTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun video(temporary:MutableList<File>):ReferencedFile {
        val file=File.createTempFile("film-image-base-",".mp4",context.cacheDir).also { temporary+=it }
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=0x207090:s=160x90:r=24","-t","2","-c:v","mpeg4","-y",file.absolutePath))
        return ReferencedFile(Uri.fromFile(file),file.name,"video/mp4",ReferencedMediaType.Video,file.length(),2000,24f,160,90)
    }
    private fun image(bitmap:Bitmap,temporary:MutableList<File>):ReferencedFile {
        val file=File.createTempFile("film-image-color-",".png",context.cacheDir).also { temporary+=it }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        return ReferencedFile(Uri.fromFile(file),"色画像.png","image/png",ReferencedMediaType.Image,file.length(),0,0f,bitmap.width,bitmap.height)
    }
    private fun solid(temporary:MutableList<File>):ReferencedFile {
        val bitmap=Bitmap.createBitmap(160,90,Bitmap.Config.ARGB_8888)
        try { bitmap.eraseColor(0x80c08040.toInt());return image(bitmap,temporary) } finally { bitmap.recycle() }
    }
    private fun error(first:Int,second:Int,premultiplied:Boolean=false):Int {
        fun channel(color:Int,shift:Int):Int {
            val value=(color ushr shift) and 255
            return if(premultiplied)(value*(color ushr 24)/255f).roundToInt() else value
        }
        return maxOf(abs(channel(first,16)-channel(second,16)),abs(channel(first,8)-channel(second,8)),abs(channel(first,0)-channel(second,0)))
    }
    @Test fun gpuColorChangesReuseLoadedBitmapAndKeepOriginalGeneration() {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT>=33)
        val temporary=mutableListOf<File>();val file=solid(temporary)
        val value=mutableStateOf(0f);var latest:FilmImageColorPreview?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                val preview=rememberFilmImageColorPreview(file,value.value,1.5f) { error("画像読込失敗") }
                SideEffect { latest=preview }
                preview.bitmap?.let { Image(it.asImageBitmap(),null,Modifier.size(200.dp).graphicsLayer { renderEffect=preview.effect }) }
            } }
            compose.waitUntil(10000) { latest?.bitmap!=null }
            val bitmap=latest!!.bitmap!!;val generation=bitmap.generationId
            for(index in 0 until 20) {
                compose.runOnIdle { value.value=(index-10)/20f }
                compose.runOnIdle {
                    assertSame(bitmap,latest!!.bitmap);assertEquals(generation,bitmap.generationId)
                    assertNotNull(latest!!.effect)
                }
            }
        } finally { scenario.close();temporary.forEach { it.delete() } }
    }
    @Test fun boundedPreviewWorkCanBeCancelledWithoutPublishingOrChangingSource()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(1280,720,Bitmap.Config.ARGB_8888)
        source.eraseColor(0xffc08040.toInt());val generation=source.generationId
        val samples=mutableListOf<Long>()
        try {
            repeat(6) { index ->
                val started=System.nanoTime()
                val output=filmRenderImageColor(source,(index-3)/10f,1.5f)
                samples+=System.nanoTime()-started
                output.recycle()
            }
            val entered=CompletableDeferred<Unit>();var published=false
            val job=launch(Dispatchers.Default) {
                entered.complete(Unit)
                val result=filmRenderImageColor(source,.5f,2f)
                published=true;result.recycle()
            }
            entered.await();delay(1);job.cancelAndJoin()
            assertTrue(job.isCancelled);assertFalse(published)
            assertEquals(generation,source.generationId)
            assertEquals(0xffc08040.toInt(),source.getPixel(640,360))
            File(context.getExternalFilesDir(null),"film-image-color-processing.csv").writeText("sample,elapsed_ns\n"+samples.mapIndexed { index,time -> "$index,$time" }.joinToString("\n"))
        } finally { source.recycle() }
    }
    @Test fun rgbaGridMatchesRealPngAtBoundarySettingsWithoutMutatingSource()=runBlocking<Unit> {
        val temporary=mutableListOf<File>()
        val bitmap=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888)
        val colors=intArrayOf(0,0xffffff,0x808080,0x101010,0xff0000,0x00ff00,0x0000ff,0xffff00,0x00ffff,0xff00ff,0xa0643c,0x2090d0,0xf0c090,0x402010,0xe0e0e0,0x101080)
        val pixels=IntArray(256*256) { index ->
            val cell=index/256/32*8+index%256/32
            (intArrayOf(255,128,32,0)[cell/16] shl 24) or colors[cell%16]
        }
        bitmap.setPixels(pixels,0,256,0,0,256,256)
        val sourcePixels=IntArray(pixels.size);bitmap.getPixels(sourcePixels,0,256,0,0,256,256)
        val generation=bitmap.generationId
        val rows=mutableListOf("brightness,saturation,contrast,filterPreset,filterIntensity,max_visible_error,max_alpha_error")
        try {
            val file=image(bitmap,temporary);val original=File(file.uri.path!!).readBytes()
            val cases=listOf(0f to 1f,-.5f to 1f,.5f to 1f,0f to 0f,0f to 2f,-.5f to 0f,.5f to 0f,-.5f to 2f,.5f to 2f,.1f to .5f).map { FastEditSettings(brightness=it.first,saturation=it.second) }+
                listOf(FastEditSettings(contrast=0f),FastEditSettings(contrast=.5f),FastEditSettings(contrast=2f),FastEditSettings(contrast=2f,brightness=.5f,saturation=2f),FastEditSettings(contrast=.25f,brightness=-.2f,saturation=0f),
                    FastEditSettings(filterPreset=FilmFilterPreset.Colorful,filterIntensity=100f),FastEditSettings(filterPreset=FilmFilterPreset.Warm,filterIntensity=75f),FastEditSettings(filterPreset=FilmFilterPreset.Cool,filterIntensity=40f))
            for(settings in cases) {
                val brightness=settings.brightness;val saturation=settings.saturation
                val rendered=FastEditEngine(context).render(file,settings).also { temporary+=it }
                val expected=BitmapFactory.decodeFile(rendered.absolutePath)
                val actual=filmRenderImageColor(bitmap,brightness,saturation,settings.contrast,settings.filterPreset,settings.filterIntensity)
                var maximum=0;var alphaDifference=0
                try {
                    for(cell in 0..63) {
                        val x=cell%8*32+16;val y=cell/8*32+16
                        val target=expected.getPixel(x,y);val value=actual.getPixel(x,y)
                        maximum=maxOf(maximum,error(target,value,true))
                        alphaDifference=maxOf(alphaDifference,abs(Color.alpha(target)-Color.alpha(value)))
                    }
                    rows+="$brightness,$saturation,${settings.contrast},${settings.filterPreset},${settings.filterIntensity},$maximum,$alphaDifference"
                    assertEquals("alpha=$brightness/$saturation/${settings.filterPreset}",0,alphaDifference)
                    assertTrue("表示色=$brightness/$saturation/${settings.filterPreset} 最大差=$maximum",maximum<=8)
                } finally { expected.recycle();if(actual!==bitmap)actual.recycle() }
            }
            assertEquals(generation,bitmap.generationId)
            val after=IntArray(pixels.size);bitmap.getPixels(after,0,256,0,0,256,256)
            assertArrayEquals(sourcePixels,after);assertArrayEquals(original,File(file.uri.path!!).readBytes())
        } finally {
            File(context.getExternalFilesDir(null),"film-image-color-grid.csv").writeText(rows.joinToString("\n"))
            bitmap.recycle();temporary.forEach { it.delete() }
        }
    }
    @Test fun transformedTransparentImageAndLatestCorrectionMatchComposedVideo()=runBlocking<Unit> {
        val temporary=mutableListOf<File>();val base=video(temporary);val picture=solid(temporary)
        val original=File(picture.uri.path!!).readBytes()
        val layer=FilmVisualLayer(picture,settings=FastEditSettings(rotation=1,mirror=true,filterPreset=FilmFilterPreset.Warm,filterIntensity=80f),scale=.35f,opacity=.65f,rotation=25f)
        val initial=FilmProject(listOf(FilmClip(base,FastEditSettings(volume=0f))),visuals=listOf(layer))
        val current=mutableStateOf(initial);val assets=FilmTimelineAssets()
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmEditWorkspace(base,initial.selected.settings,false,null,{}, {}, {}, {}, {},timelineAssets=assets,requestedPosition=500,
                    previewOverlay={ modifier -> FilmOverlayPreview(current.value,500,false,modifier) })
            } } }
            suspend fun compare() {
                val output=FilmProjectEngine(context).render(current.value).also { temporary+=it }
                val reader=MediaMetadataRetriever()
                val expected=try { reader.setDataSource(output.absolutePath);reader.getFrameAtTime(500000,MediaMetadataRetriever.OPTION_CLOSEST)!! } finally { reader.release() }
                try {
                    compose.waitUntil(10000) {
                        val bounds=compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().boundsInWindow
                        val shot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                        try { listOf(.1f,.5f,.9f).all { x ->
                            error(expected.getPixel((expected.width*x).toInt(),expected.height/2),shot.getPixel((bounds.left+bounds.width*x).toInt(),bounds.center.y.toInt()))<=10
                        } } finally { shot.recycle() }
                    }
                } finally { expected.recycle() }
                FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            }
            compare()
            compose.runOnIdle { current.value=initial.copy(visuals=listOf(layer.copy(settings=layer.settings.copy(brightness=.5f,saturation=2f,contrast=.5f,filterPreset=FilmFilterPreset.Colorful,filterIntensity=60f)))) }
            compare()
            for(value in listOf(-.5f,.3f,-.2f,.5f,-.4f)) {
                compose.runOnIdle { current.value=initial.copy(visuals=listOf(layer.copy(settings=layer.settings.copy(brightness=value,saturation=.5f,contrast=1.5f)))) }
                compose.waitForIdle()
            }
            compare()
            compose.runOnIdle { current.value=initial }
            compare()
            assertArrayEquals(original,File(picture.uri.path!!).readBytes())
        } finally { scenario.close();temporary.forEach { it.delete() } }
    }
    @Test fun imageAndVideoUseCommonColorControlsCancelOneUndoAndSnapshot()=runBlocking<Unit> {
        val temporary=mutableListOf<File>();val base=video(temporary);val picture=solid(temporary)
        val imageLayer=FilmVisualLayer(picture);val videoLayer=FilmVisualLayer(base,settings=FastEditSettings(volume=0f))
        val initial=FilmProject(listOf(FilmClip(base)),visuals=listOf(imageLayer,videoLayer));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        var saved:EditorProjectEntry?=null
        fun open()=compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
        fun value(tag:String,number:Float)=compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(number) }
        fun selectCoolFilter() {
            compose.onNodeWithTag("film-visual-controls").performScrollToNode(hasTestTag("film-visual-filter-presets"))
            compose.onNodeWithTag("film-visual-filter-presets").performScrollToNode(hasTestTag("film-visual-filter-Cool"))
            compose.onNodeWithTag("film-visual-filter-Cool").performClick().assertIsSelected()
            compose.waitForIdle()
            compose.onNodeWithTag("film-visual-filter-intensity").assertExists()
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(base,{},initial) { latest=it } } } }
            open();value("film-visual-brightness",.2f)
            compose.onNode(hasText(picture.name) and hasAnyAncestor(hasTestTag("film-visual-controls"))).performScrollTo().assertIsDisplayed().performClick()
            value("film-visual-brightness",.5f);value("film-visual-saturation",0f)
            selectCoolFilter()
            value("film-visual-filter-intensity",63f)
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();value("film-visual-brightness",.2f)
            compose.onNode(hasText(picture.name) and hasAnyAncestor(hasTestTag("film-visual-controls"))).performScrollTo().assertIsDisplayed().performClick()
            value("film-visual-brightness",.5f);value("film-visual-saturation",0f)
            selectCoolFilter()
            value("film-visual-filter-intensity",63f)
            compose.onNodeWithTag("film-visual-saturation").assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,ProgressBarRangeInfo(0f,0f..2f)))
            compose.mainClock.advanceTimeByFrame();compose.waitForIdle()
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"film-image-color-ui.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            compose.onNodeWithTag("film-visual-apply").performClick()
            compose.runOnIdle {
                assertEquals(.5f,latest.visuals[0].settings.brightness,0f);assertEquals(0f,latest.visuals[0].settings.saturation,0f)
                assertEquals(FilmFilterPreset.Cool,latest.visuals[0].settings.filterPreset);assertEquals(63f,latest.visuals[0].settings.filterIntensity,0f)
                assertEquals(.2f,latest.visuals[1].settings.brightness,.0001f)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            val store=EditorProjectStore(context);saved=store.saveFilm(latest)
            assertEquals(latest.visuals.map { it.settings },store.load(saved!!.id).film!!.visuals.map { it.settings })
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json")
            val json=JSONObject(manifest.readText());val visuals=json.getJSONObject("payload").getJSONArray("visuals")
            // 以前から保存されている中立値を再現し、新しい任意フィールドが不要なことを確かめる。
            for(index in 0 until visuals.length()) { val settings=visuals.getJSONObject(index).getJSONObject("settings");settings.put("brightness",0f);settings.put("saturation",1f);settings.remove("filterPreset");settings.remove("filterIntensity") }
            manifest.writeText(json.toString())
            assertTrue(store.load(saved!!.id).film!!.visuals.all { it.settings.brightness==0f && it.settings.saturation==1f && it.settings.filterPreset==FilmFilterPreset.Original && it.settings.filterIntensity==0f })
        } finally {
            scenario.close();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };temporary.forEach { it.delete() }
        }
    }
}
