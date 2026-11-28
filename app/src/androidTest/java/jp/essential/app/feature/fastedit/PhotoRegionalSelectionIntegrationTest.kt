package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.BitmapFactory
import android.net.Uri
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import org.json.JSONObject
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PhotoRegionalSelectionIntegrationTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun legacyBackgroundBlurKeepsItsFallbackAndAiPriorityAcrossSelectionChanges()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val source=PhotoEditFixture.bitmap()
        val ai=PhotoEditFixture.mask(source.width,source.height)
        val engine=PhotoEditEngine(context)
        val store=EditorProjectStore(context)
        val region=PhotoRegion(0f,0f,.25f,1f)
        val original=PhotoDocument(selection=region,backgroundBlur=PhotoBackgroundBlur(amount=.8f))
        var saved:EditorProjectEntry?=null
        var versioned:EditorProjectEntry?=null
        try {
            val cleared=original.copy(selection=null).preservePhotoEditRegionsFrom(original)
            assertEquals(PhotoLayerMask(region),cleared.backgroundBlurFallbackMask)
            val replaced=cleared.copy(selectionMask=PhotoLayerMask()).preservePhotoEditRegionsFrom(cleared)
            saved=store.savePhoto(reference,replaced)
            val loaded=requireNotNull(store.load(saved.id).photo)
            assertEquals(replaced,loaded)
            for (mask in listOf(null,ai)) {
                val before=engine.render(source,original,mask)
                val after=engine.render(source,loaded,mask)
                try { assertTrue("旧ぼかしの全画素一致、AIあり: ${mask!=null}",before.sameAs(after)) }
                finally { before.recycle();after.recycle() }
            }
            val disabled=loaded.copy(backgroundBlur=PhotoBackgroundBlur())
            val withVersion=disabled.createNamedVersion("ぼかし無効",createdAt=100L)
                .copy(backgroundBlurFallbackMask=null)
            versioned=store.savePhoto(reference,withVersion)
            val restored=requireNotNull(store.load(versioned.id).photo)
            assertEquals(disabled,restored.versions.single().snapshot)
            assertEquals(disabled.backgroundBlurFallbackMask,restored.restoreVersion(restored.versions.single().id).backgroundBlurFallbackMask)
            val manifest=File(context.filesDir,"fast-edit-projects/${versioned.id}/manifest.json")
            assertEquals(20,JSONObject(manifest.readText()).getInt("version"))
        } finally {
            source.recycle();ai.recycle();engine.releaseLayerCache();input.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            versioned?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun oldRectangleCompositeColorAndAiKeepRegionalPixelsAcrossSelectionChangesAndSave()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(37,29,Bitmap.Config.ARGB_8888)
        for(y in 0 until 29)for(x in 0 until 37)source.setPixel(x,y,Color.argb(80+(x+y)%176,x*6,y*8,100))
        val ai=Bitmap.createBitmap(37,29,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(128,255,255,255)) }
        val engine=PhotoEditEngine(context)
        val shape=PhotoLayerMask(feather=.08f,density=.63f,colorRange=PhotoMaskColorRange(listOf(Color.rgb(90,120,100)),.18f,.2f),
            components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.2f,.1f,.8f,.9f),shape=PhotoMaskShape.Ellipse),PhotoMaskOperation.Intersect)))
        val documents=listOf(PhotoDocument(selection=PhotoRegion(.137f,.193f,.823f,.871f)),PhotoDocument(selectionMask=shape),PhotoDocument())
        val input=File(context.cacheDir,"regional-source-${System.nanoTime()}.png")
        input.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) }
        val originalBytes=input.readBytes()
        val reference=ReferencedFile(Uri.fromFile(input),input.name,"image/png",ReferencedMediaType.Image,input.length(),widthPixels=37,heightPixels=29)
        try {
            for((index,base) in documents.withIndex()) {
                val old=base.copy(subject=PhotoAdjustments(brightness=.2f,effects=PhotoEffects(dehaze=.5f)),
                    background=PhotoAdjustments(exposure=-.5f,effects=PhotoEffects(clarity=.6f)),removeBackground=true)
                val before=engine.render(source,old,ai)
                val cleared=old.copy(selection=null,selectionMask=null).let {
                    // AI版も確定状態で別の一般選択を設定し、AI参照の独立を検証する。
                    if(index==2)it.capturePhotoRegionalSelection().capturePhotoCutout().copy(selectionMask=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f)))
                    else it.preservePhotoEditRegionsFrom(old)
                }
                val after=engine.render(source,cleared,ai)
                try {
                    assertTrue("補正・背景除去の全画素一致 $index",before.sameAs(after))
                    val layer = PhotoLayer.Adjustment(PhotoAdjustmentLayer(id = "regional-preview"))
                    val draft = PhotoLayerMask(PhotoRegion(0f, 0f, .3f, 1f))
                    val preview = renderPhotoMaskEditorPreview(engine, source, old, layer, draft, ai,
                        true, PhotoMaskOverlayMode.EditedPhoto, Color.RED, .5f)
                    try { assertTrue("子画面の選択案が確定済みの画素を変えない $index", before.sameAs(preview)) }
                    finally { preview.recycle() }
                }
                finally { before.recycle();after.recycle() }
                val store=EditorProjectStore(context)
                val entry=store.savePhoto(reference,cleared,ai)
                try {
                    val loaded=store.load(entry.id);assertEquals(cleared,loaded.photo)
                    val savedSource=engine.load(loaded.file);val savedAi=engine.load(loaded.mask!!)
                    val expected=engine.render(source,cleared,ai);val restored=engine.render(savedSource,loaded.photo!!,savedAi)
                    try {
                        assertTrue("保存後の全画素一致 $index",expected.sameAs(restored))
                        val png=engine.export(loaded.file,loaded.photo!!,savedAi,false)
                        try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(expected.sameAs(decoded)) } finally { decoded.recycle() } }
                        finally { png.delete() }
                    } finally { savedSource.recycle();savedAi.recycle();expected.recycle();restored.recycle() }
                    val manifest=File(context.filesDir,"fast-edit-projects/${entry.id}/manifest.json")
                    val json=JSONObject(manifest.readText());val payload=json.getJSONObject("payload").getJSONObject("document")
                    for(key in listOf("regionalCaptured","regionalMask","regionalRectangle"))payload.remove(key)
                    manifest.writeText(json.toString())
                    val legacy=store.load(entry.id).photo!!
                    assertFalse(legacy.regionalCaptured);assertNull(legacy.regionalMask);assertNull(legacy.regionalRectangle)
                }
                finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            }
            assertArrayEquals(originalBytes,input.readBytes())
        } finally { source.recycle();ai.recycle();engine.releaseLayerCache();input.delete() }
    }
}
