package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.core.withMetadataRetriever
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PhotoEditEngineTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun foregroundBackgroundAndAlphaStayWithinTheMask()= runBlocking {
        val source=PhotoEditFixture.bitmap();val mask=PhotoEditFixture.mask(source.width,source.height)
        val engine=PhotoEditEngine(context);val outputs=mutableListOf<Bitmap>()
        try {
            val foreground=engine.render(source,PhotoDocument(subject=PhotoAdjustments(brightness=.2f)),mask).also{outputs+=it}
            assertEquals(source.getPixel(10,10),foreground.getPixel(10,10))
            assertTrue(Color.red(foreground.getPixel(320,210))>Color.red(source.getPixel(320,210)))
            val background=engine.render(source,PhotoDocument(background=PhotoAdjustments(saturation=0f)),mask).also{outputs+=it}
            assertEquals(source.getPixel(320,210),background.getPixel(320,210))
            assertTrue(kotlin.math.abs(Color.red(background.getPixel(10,10))-Color.blue(background.getPixel(10,10)))<=2)
            val cutout=engine.render(source,PhotoDocument(removeBackground=true),mask).also{outputs+=it}
            assertEquals(0,Color.alpha(cutout.getPixel(10,10)));assertEquals(255,Color.alpha(cutout.getPixel(320,210)))
            val manual=engine.render(source,PhotoDocument(selection=PhotoRegion(.25f,.25f,.75f,.75f),subject=PhotoAdjustments(brightness=.15f),removeBackground=true)).also{outputs+=it}
            assertEquals(0,Color.alpha(manual.getPixel(10,10)));assertTrue(Color.red(manual.getPixel(320,210))>Color.red(source.getPixel(320,210)))
        }finally{outputs.forEach{it.recycle()};source.recycle();mask.recycle()}
    }
    @Test fun automaticEnhancementChangesPixelsWithoutChangingOriginal()=runBlocking{
        val source=PhotoEditFixture.bitmap();val before=source.copy(Bitmap.Config.ARGB_8888,false)
        var output:Bitmap?=null
        try{
            output=PhotoEditEngine(context).render(source,PhotoDocument(all=PhotoAdjustments(automatic=true,enhanced=true)))
            assertFalse(source.sameAs(output));assertTrue(before.sameAs(source))
        }finally{output?.recycle();source.recycle();before.recycle()}
    }
    @Test fun paintTextEraserCropRotationAndOpacityAreRendered()=runBlocking{
        val source=PhotoEditFixture.bitmap();var output:Bitmap?=null
        try{
            output=PhotoEditEngine(context).render(source,PhotoDocument(crop=PhotoRegion(.25f,.25f,.75f,.75f),rotation=1,opacity=.5f,
                strokes=listOf(PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.15f,Color.WHITE,true),PhotoStroke(listOf(PhotoPoint(.3f,.3f),PhotoPoint(.7f,.3f)),.04f,Color.RED)),
                texts=listOf(PhotoText("写真",.5f,.68f))))
            assertEquals(210,output.width);assertEquals(320,output.height)
            assertEquals(0,Color.alpha(output.getPixel(output.width/2,output.height/2)))
            assertTrue(Color.alpha(output.getPixel(5,5)) in 126..129)
        }finally{output?.recycle();source.recycle()}
    }
    @Test fun pngZoomMovieAndContentUriCanBeRead()=runBlocking{
        val(source,file)=PhotoEditFixture.file(context);val engine=PhotoEditEngine(context);val outputs=mutableListOf<File>()
        var shared:File?=null
        try{
            val png=engine.export(file,PhotoDocument(all=PhotoAdjustments(automatic=true)),null).also{outputs+=it}
            val bitmap=BitmapFactory.decodeFile(png.absolutePath);assertNotNull(bitmap);assertEquals(640,bitmap.width);bitmap.recycle()
            val directory=File(context.cacheDir,"photo-edit-share").apply{mkdirs()}
            shared=File(directory,"photo-test-${System.nanoTime()}.png");png.copyTo(shared)
            val uri=FileProvider.getUriForFile(context,"${context.packageName}.qr-images",shared)
            assertEquals("content",uri.scheme);context.contentResolver.openInputStream(uri)!!.use{assertTrue(it.read()>=0)}
            val movie=engine.export(file,PhotoDocument(),null,true).also{outputs+=it}
            withMetadataRetriever{retriever->
                retriever.setDataSource(movie.absolutePath)
                assertEquals("yes",retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
                assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() in 2900..3300)
                val first=retriever.getFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST)!!
                val last=retriever.getFrameAtTime(2500000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                assertFalse(first.sameAs(last));first.recycle();last.recycle()
            }
            assertTrue(source.length()>0)
        }finally{outputs.forEach{it.delete()};shared?.delete();source.delete()}
    }
}
