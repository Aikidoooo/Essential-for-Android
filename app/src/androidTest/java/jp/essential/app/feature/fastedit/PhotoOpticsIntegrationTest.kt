package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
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
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoOpticsIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun manualCorrectionsRenderExportAndPersistWithoutChangingSource()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(120,80,Bitmap.Config.ARGB_8888)
        for(y in 0 until source.height)for(x in 0 until source.width) {
            source.setPixel(x,y,Color.rgb(x*2,y*3,(119-x)*2))
        }
        val opticsFile=File(context.cacheDir,"photo-optics-${System.nanoTime()}.png")
        opticsFile.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG,100,it)) }
        val original=opticsFile.readBytes()
        val file=ReferencedFile(Uri.fromFile(opticsFile),opticsFile.name,"image/png",ReferencedMediaType.Image,opticsFile.length(),widthPixels=120,heightPixels=80)
        val engine=PhotoEditEngine(context)
        var entry:EditorProjectEntry?=null
        try {
            val base=engine.render(source,PhotoDocument())
            val distorted=engine.render(source,PhotoDocument(optics=PhotoOptics(distortion=.8f)))
            val fringed=engine.render(source,PhotoDocument(optics=PhotoOptics(chromaticAberration=.8f)))
            val vignetted=engine.render(source,PhotoDocument(optics=PhotoOptics(vignette=-1f)))
            try {
                assertFalse(base.sameAs(distorted))
                assertFalse(base.sameAs(fringed))
                assertFalse(base.sameAs(vignetted))
                assertEquals(base.getPixel(60,40),vignetted.getPixel(60,40))
                assertTrue(Color.red(vignetted.getPixel(110,4))<Color.red(base.getPixel(110,4)))
                assertEquals(255,Color.alpha(distorted.getPixel(60,40)))
            } finally { base.recycle();distorted.recycle();fringed.recycle();vignetted.recycle() }

            for((width,height) in listOf(480 to 60,60 to 480)) {
                val extreme=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.rgb(120,160,200))
                }
                val mapped=engine.render(extreme,PhotoDocument(optics=PhotoOptics(distortion=-1f)))
                try {
                    assertEquals(width,mapped.width)
                    assertEquals(height,mapped.height)
                    val center=mapped.getPixel(width/2,height/2)
                    assertEquals(120,Color.red(center))
                    assertEquals(160,Color.green(center))
                    assertEquals(200,Color.blue(center))
                    assertTrue((0 until mapped.height).any { y ->
                        (0 until mapped.width).any { x -> Color.alpha(mapped.getPixel(x,y))<255 }
                    })
                } finally { extreme.recycle();mapped.recycle() }
            }

            val cutout=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888)
            for(y in 8 until 40)for(x in 8 until 40)cutout.setPixel(x,y,Color.WHITE)
            val correctedCutout=engine.render(cutout,PhotoDocument(optics=PhotoOptics(distortion=.8f)))
            try {
                var partialPixels=0
                for(y in 0 until correctedCutout.height)for(x in 0 until correctedCutout.width) {
                    val pixel=correctedCutout.getPixel(x,y)
                    if(Color.alpha(pixel) in 1..254) {
                        partialPixels++
                        assertTrue(Color.red(pixel)>=250 && Color.green(pixel)>=250 && Color.blue(pixel)>=250)
                    }
                }
                assertTrue(partialPixels>0)
            } finally { cutout.recycle();correctedCutout.recycle() }

            val document=PhotoDocument(optics=PhotoOptics(.6f,-.4f,.35f))
            val preview=engine.render(source,document)
            val exported=engine.export(file,document,null)
            try {
                val decoded=android.graphics.BitmapFactory.decodeFile(exported.absolutePath)
                try { assertTrue(preview.sameAs(decoded)) } finally { decoded.recycle() }
                entry=EditorProjectStore(context).savePhoto(file,document)
                val store=EditorProjectStore(context)
                assertEquals(document,store.load(entry!!.id).photo)
                val manifest=File(context.filesDir,"fast-edit-projects/${entry!!.id}/manifest.json")
                val json=JSONObject(manifest.readText())
                assertEquals(8,json.getInt("version"))
                json.put("version",7)
                manifest.writeText(json.toString())
                assertThrows(IllegalArgumentException::class.java) { runBlocking { store.load(entry!!.id) } }
                assertArrayEquals(original,opticsFile.readBytes())
            } finally { preview.recycle();exported.delete() }
        } finally {
            source.recycle();engine.releaseLayerCache();opticsFile.delete()
            entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun opticsSlidersPreviewCancelApplyUndoAndRedoAsOneChange() {
        val (original,file)=PhotoEditFixture.file(context)
        val initial=PhotoDocument()
        var latest=initial
        var preview:PhotoDocument?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun adjust(tag:String,value:Float) {
            compose.onNodeWithTag(tag).performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        }
        fun open() { compose.onNodeWithContentDescription("レンズ補正").performScrollTo().performClick() }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it},onPreviewDocumentChanged={preview=it})
            } } }
            compose.waitUntil(8000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any {
                    it.config[SemanticsProperties.StateDescription]=="表示中"
                }
            }
            open()
            adjust("photo-optics-distortion",.55f)
            adjust("photo-optics-chromatic-aberration",-.35f)
            adjust("photo-optics-vignette",.25f)
            compose.waitUntil(8000) {
                preview?.optics==PhotoOptics(.55f,-.35f,.25f)
            }
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.waitUntil(8000) { latest==initial && preview==null }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()

            open()
            adjust("photo-optics-distortion",.55f)
            adjust("photo-optics-chromatic-aberration",-.35f)
            adjust("photo-optics-vignette",.25f)
            compose.onNodeWithTag("photo-apply").performClick()
            compose.waitUntil(8000) { latest.optics==PhotoOptics(.55f,-.35f,.25f) }
            val applied=latest
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(8000) { latest==initial }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(8000) { latest==applied }
        } finally { scenario.close();original.delete() }
    }

    @Test fun automaticCorrectionReducesSyntheticFringingExportsAndKeepsSchemaCompatibility()=runBlocking<Unit> {
        val width=192
        val height=192
        val centerX=(width-1)*.5f
        val centerY=(height-1)*.5f
        val maximumRadius=kotlin.math.hypot(width*.5f,height*.5f)
        val source=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        fun tone(radius:Float)=(130f+90f*kotlin.math.sin(radius*.7f)).toInt().coerceIn(24,236)
        for(y in 0 until height)for(x in 0 until width) {
            val radius=kotlin.math.hypot(x-centerX,y-centerY).toFloat()
            val weight=(radius/maximumRadius).coerceIn(0f,1f)
            source.setPixel(x,y,Color.rgb(tone(radius-2f*weight),tone(radius),tone(radius+1.5f*weight)))
        }
        val opticsFile=File(context.cacheDir,"photo-auto-ca-"+System.nanoTime()+".png")
        opticsFile.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG,100,it)) }
        val original=opticsFile.readBytes()
        val file=ReferencedFile(Uri.fromFile(opticsFile),opticsFile.name,"image/png",ReferencedMediaType.Image,opticsFile.length(),widthPixels=width,heightPixels=height)
        val document=PhotoDocument(optics=PhotoOptics(removeChromaticAberration=true))
        val engine=PhotoEditEngine(context)
        var entry:EditorProjectEntry?=null
        fun chromaError(bitmap:Bitmap):Long {
            var error=0L
            for(y in 0 until bitmap.height)for(x in 0 until bitmap.width) {
                val pixel=bitmap.getPixel(x,y)
                error+=kotlin.math.abs(Color.red(pixel)-Color.green(pixel))+kotlin.math.abs(Color.blue(pixel)-Color.green(pixel))
            }
            return error
        }
        try {
            val untreated=engine.render(source,PhotoDocument())
            val corrected=engine.render(source,document)
            try { assertTrue("automatic correction should align synthetic radial edges",chromaError(corrected)<chromaError(untreated)*.92f) }
            finally { untreated.recycle();corrected.recycle() }
            val preview=engine.render(source,document)
            val exported=engine.export(file,document,null)
            try {
                val decoded=BitmapFactory.decodeFile(exported.absolutePath)
                try { assertTrue(preview.sameAs(decoded)) } finally { decoded.recycle() }
            } finally { preview.recycle();exported.delete() }
            entry=EditorProjectStore(context).savePhoto(file,document)
            val store=EditorProjectStore(context)
            assertEquals(document,store.load(entry!!.id).photo)
            val manifest=File(context.filesDir,"fast-edit-projects/"+entry!!.id+"/manifest.json")
            val json=JSONObject(manifest.readText())
            assertEquals(12,json.getInt("version"))
            json.put("version",11)
            manifest.writeText(json.toString())
            assertThrows(IllegalArgumentException::class.java) { runBlocking { store.load(entry!!.id) } }
            val payload=json.getJSONObject("payload").getJSONObject("document")
            payload.getJSONObject("optics").remove("removeChromaticAberration")
            manifest.writeText(json.toString())
            assertFalse(store.load(entry!!.id).photo!!.optics.removeChromaticAberration)
            assertArrayEquals(original,opticsFile.readBytes())
        } finally {
            source.recycle();engine.releaseLayerCache();opticsFile.delete()
            entry?.let { File(context.filesDir,"fast-edit-projects/"+it.id).deleteRecursively() }
        }
    }

    @Test fun automaticCorrectionSwitchPreviewsCancelsAppliesAndUsesUndoRedo() {
        val (original,file)=PhotoEditFixture.file(context)
        val initial=PhotoDocument()
        var latest=initial
        var preview:PhotoDocument?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("レンズ補正").performScrollTo().performClick() }
        fun toggle() { compose.onNodeWithTag("photo-optics-auto-chromatic-aberration").performClick() }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it},onPreviewDocumentChanged={preview=it})
            } } }
            compose.waitUntil(8000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any {
                    it.config[SemanticsProperties.StateDescription]=="表示中"
                }
            }
            open()
            toggle()
            compose.waitUntil(8000) { preview?.optics?.removeChromaticAberration==true }
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.waitUntil(8000) { latest==initial && preview==null }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()

            open()
            toggle()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.waitUntil(8000) { latest.optics.removeChromaticAberration }
            val applied=latest
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(8000) { latest==initial }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(8000) { latest==applied }
        } finally { scenario.close();original.delete() }
    }
}
