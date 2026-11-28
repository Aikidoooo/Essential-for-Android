package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FilmReplacementIntegrationTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()

    private fun video(color:String,durationMillis:Long,files:MutableList<File>):ReferencedFile {
        val output=File(context.cacheDir,"replacement-${System.nanoTime()}.mp4").also(files::add)
        FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=$color:s=160x90:r=30","-t",
            String.format(java.util.Locale.ROOT,"%.3f",durationMillis/1000.0),"-an","-c:v","mpeg4","-q:v","2","-y",output.absolutePath))
        return ReferencedFile(Uri.fromFile(output),output.name,"video/mp4",ReferencedMediaType.Video,output.length(),durationMillis,30f,160,90)
    }

    private fun photo(color:Int,files:MutableList<File>):ReferencedFile {
        val output=File(context.cacheDir,"replacement-photo-${System.nanoTime()}.png").also(files::add)
        val bitmap=Bitmap.createBitmap(160,90,Bitmap.Config.ARGB_8888)
        try { bitmap.eraseColor(color);output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) } }
        finally { bitmap.recycle() }
        return ReferencedFile(Uri.fromFile(output),"replacement-photo.png","image/png",ReferencedMediaType.Image,output.length(),widthPixels=160,heightPixels=90)
    }

    private fun rotatedJpeg(files:MutableList<File>,orientation:Int=ExifInterface.ORIENTATION_ROTATE_90):ReferencedFile {
        val output=File(context.cacheDir,"replacement-photo-exif-$orientation-${System.nanoTime()}.jpg").also(files::add)
        val bitmap=Bitmap.createBitmap(640,360,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(bitmap);val paint=Paint().apply { isAntiAlias=false }
            paint.color=Color.RED;canvas.drawRect(RectF(0f,0f,320f,180f),paint)
            paint.color=Color.GREEN;canvas.drawRect(RectF(320f,0f,640f,180f),paint)
            paint.color=Color.BLUE;canvas.drawRect(RectF(0f,180f,320f,360f),paint)
            paint.color=Color.YELLOW;canvas.drawRect(RectF(320f,180f,640f,360f),paint)
            output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,100,it)) }
        } finally { bitmap.recycle() }
        ExifInterface(output).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION,orientation.toString())
            saveAttributes()
        }
        return ReferencedFile(Uri.fromFile(output),"orientation-$orientation.jpg","image/jpeg",ReferencedMediaType.Image,output.length(),widthPixels=640,heightPixels=360)
    }

    @Test fun shortReplacementKeepsSlotDurationTransitionAndSavedBlackRemainder()=runBlocking<Unit> {
        val files=mutableListOf<File>();var saved:EditorProjectEntry?=null
        try {
            val originalVideo=video("blue",3000,files).copy(widthPixels=0,heightPixels=0)
            val replacementVideo=video("red",1000,files)
            val followingVideo=video("green",1000,files)
            val original=FilmProject(listOf(FilmClip(originalVideo,transition=FilmTransition.Dissolve,transitionMillis=500),FilmClip(followingVideo)))
            val remainderDuration=original.replacementRemainderDuration(replacementVideo)!!
            assertEquals(2000L,remainderDuration)
            val dimensions = filmSourceDimensions(context, originalVideo)
            val geometry = original.canvasGeometry(sourceDimensions = dimensions)
            val remainder=createFilmReplacementRemainder(context,remainderDuration,geometry,original.exportSettings.frameRate)
            remainder.uri.path?.let { files+=File(it) }
            assertEquals(160, remainder.widthPixels)
            assertEquals(90, remainder.heightPixels)
            val replaced=original.replaceSelected(replacementVideo,remainder)
            assertEquals(original.durationMillis,replaced.durationMillis)
            assertEquals(original.selected.id,replaced.clips.first().id)
            assertEquals(FilmTransition.Cut,replaced.clips[0].transition)
            assertTrue(replaced.clips[1].replacementRemainder)
            assertEquals(FilmTransition.Dissolve,replaced.clips[1].transition)
            assertEquals(500L,replaced.clips[1].transitionMillis)
            assertEquals(2000L,replaced.clips[1].durationMillis)

            saved=EditorProjectStore(context).saveFilm(replaced)
            val restored=EditorProjectStore(context).load(saved.id).film!!
            assertEquals(replaced.durationMillis,restored.durationMillis)
            assertTrue(restored.clips[1].replacementRemainder)
            assertTrue(restored.clips[1].file.uri!=remainder.uri)
            val output=FilmProjectEngine(context).render(restored).also(files::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                assertTrue(kotlin.math.abs(replaced.durationMillis-retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong())<=80L)
                fun center(timeMillis:Long):Int {
                    val frame=retriever.getFrameAtTime(timeMillis*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                    return try { frame.getPixel(frame.width/2,frame.height/2) } finally { frame.recycle() }
                }
                val red=center(500);val black=center(1500);val green=center(3250)
                assertTrue("置換映像を保持",Color.red(red)>Color.blue(red)+80)
                assertTrue("短い素材の残り尺を黒で埋める",Color.red(black)+Color.green(black)+Color.blue(black)<45)
                assertTrue("元の接続先を維持",Color.green(green)>Color.red(green)+80)
            }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
        } finally {
            files.forEach { it.delete() }
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun sameOrLongerReplacementKeepsOneTimelineClipAndItsOutgoingTransition()=runBlocking<Unit> {
        val files=mutableListOf<File>()
        try {
            val originalVideo=video("blue",3000,files)
            val replacementVideo=video("red",5000,files)
            val shortVideo=video("yellow",1000,files)
            val followingVideo=video("green",1000,files)
            val original=FilmProject(listOf(FilmClip(originalVideo,transition=FilmTransition.FadeBlack,transitionMillis=400),FilmClip(followingVideo)))
            assertEquals(0L,original.replacementRemainderDuration(replacementVideo))
            val replaced=original.replaceSelected(replacementVideo)
            assertEquals(2,replaced.clips.size)
            assertEquals(original.durationMillis,replaced.durationMillis)
            assertEquals(FilmTransition.FadeBlack,replaced.clips.first().transition)
            assertFalse(replaced.clips.any { it.replacementRemainder })

            val shortTailDuration=original.replacementRemainderDuration(shortVideo)!!
            val shortTail=createFilmReplacementRemainder(context,shortTailDuration,original.canvasGeometry(),original.exportSettings.frameRate)
            shortTail.uri.path?.let { files+=File(it) }
            val withRemainder=original.replaceSelected(shortVideo,shortTail)
            assertTrue(withRemainder.clips[1].replacementRemainder)
            val replacedAgain=withRemainder.replaceSelected(replacementVideo)
            assertEquals(original.durationMillis,replacedAgain.durationMillis)
            assertEquals(2,replacedAgain.clips.size)
            assertFalse(replacedAgain.clips.any { it.replacementRemainder })
            assertEquals(FilmTransition.FadeBlack,replacedAgain.clips.first().transition)
        } finally { files.forEach { it.delete() } }
    }

    @Test fun veryShortRemainderKeepsOriginalOutgoingTransitionAndRenderedProjectLength()=runBlocking<Unit> {
        val files=mutableListOf<File>()
        try {
            val originalVideo=video("blue",3000,files)
            val replacementVideo=video("red",2900,files)
            val followingVideo=video("green",1000,files)
            val original=FilmProject(listOf(FilmClip(originalVideo,transition=FilmTransition.Dissolve,transitionMillis=500),FilmClip(followingVideo)))
            val remainderDuration=original.replacementRemainderDuration(replacementVideo)!!
            assertEquals(100L,remainderDuration)
            val remainder=createFilmReplacementRemainder(context,remainderDuration,original.canvasGeometry(),original.exportSettings.frameRate)
            remainder.uri.path?.let { files+=File(it) }
            val replaced=original.replaceSelected(replacementVideo,remainder)
            assertEquals(500L,replaced.overlapAfter(1))
            assertEquals(original.durationMillis,replaced.durationMillis)
            val output=FilmProjectEngine(context).render(replaced).also(files::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                val duration=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("置換後も元の尺を保つ: $duration ms",kotlin.math.abs(duration-original.durationMillis)<=100L)
            }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
        } finally { files.forEach { it.delete() } }
    }

    @Test fun photoReplacementKeepsTimingTransitionAndOriginalImageThroughProjectSave()=runBlocking<Unit> {
        val files=mutableListOf<File>();var saved:EditorProjectEntry?=null
        try {
            val originalVideo=video("blue",3000,files)
            val followingVideo=video("green",1000,files)
            val longerVideo=video("yellow",5000,files)
            val photo=photo(Color.RED,files)
            val originalClip=FilmClip(originalVideo,FastEditSettings(speed=1.5f,brightness=.08f),transition=FilmTransition.Dissolve,transitionMillis=400)
            val original=FilmProject(listOf(originalClip,FilmClip(followingVideo)))
            val preview=createFilmStillReplacement(context,photo,original.replacementTargetDuration(),originalClip.settings.speed,
                original.canvasGeometry(),originalClip.settings.rotation,original.exportSettings.frameRate)
            preview.uri.path?.let { files+=File(it) }
            withMetadataRetriever { retriever ->
                retriever.setDataSource(preview.uri.path)
                val duration=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("写真プレビューの尺",kotlin.math.abs(duration-originalClip.sourceDurationMillis)<=80L)
                assertNotEquals("写真プレビューに音声を付けない","yes",retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            }
            assertEquals(0L,original.replacementRemainderDuration(preview))
            val replaced=original.replaceSelected(preview,sourcePhoto=photo)
            assertEquals(original.durationMillis,replaced.durationMillis)
            assertEquals(originalClip.id,replaced.selected.id)
            assertEquals(originalClip.settings.speed,replaced.selected.settings.speed)
            assertEquals(originalClip.settings.brightness,replaced.selected.settings.brightness)
            assertEquals(FilmTransition.Dissolve,replaced.selected.transition)
            assertEquals(400L,replaced.selected.transitionMillis)
            assertEquals(photo,replaced.selected.sourcePhoto)
            assertFalse(replaced.clips.any { it.replacementRemainder })

            saved=EditorProjectStore(context).saveFilm(replaced)
            val restored=EditorProjectStore(context).load(saved.id).film!!
            val restoredPhoto=requireNotNull(restored.selected.sourcePhoto)
            assertEquals(ReferencedMediaType.Image,restoredPhoto.type)
            assertArrayEquals(File(photo.uri.path!!).readBytes(),File(restoredPhoto.uri.path!!).readBytes())
            val output=FilmProjectEngine(context).render(restored).also(files::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                val duration=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("写真置換後も全体尺を保つ: $duration ms",kotlin.math.abs(duration-original.durationMillis)<=100L)
                fun center(timeMillis:Long):Int {
                    val frame=retriever.getFrameAtTime(timeMillis*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                    return try { frame.getPixel(frame.width/2,frame.height/2) } finally { frame.recycle() }
                }
                val still=center(700);val next=center(2300)
                assertTrue("置換写真をシーケンスへ出力",Color.red(still)>Color.blue(still)+80)
                assertTrue("写真の後に元の接続先を出力",Color.green(next)>Color.red(next)+80)
            }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            assertNull("動画へ再置換したら元写真を解放",replaced.replaceSelected(longerVideo).selected.sourcePhoto)
        } finally {
            files.forEach { it.delete() }
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun photoReplacementUsesOriginalImageForLinkedMainVisual()=runBlocking<Unit> {
        val files=mutableListOf<File>();var saved:EditorProjectEntry?=null
        try {
            val originalVideo=video("blue",1200,files)
            val photo=rotatedJpeg(files)
            val original=FilmProject(listOf(FilmClip(originalVideo))).moveSelectedToOverlay().moveSelectedToMain()
            assertTrue(original.isMainTrackVisual(requireNotNull(original.selected.mainVisualLayerId)))
            val preview=createFilmStillReplacement(context,photo,original.replacementTargetDuration(),1f,
                original.canvasGeometry(),original.selected.settings.rotation,original.exportSettings.frameRate)
            preview.uri.path?.let { files+=File(it) }
            val replaced=original.replaceSelected(preview,sourcePhoto=photo)
            val layer=replaced.visuals.single()
            assertEquals(ReferencedMediaType.Image,layer.file.type)
            assertEquals(photo,layer.file)
            assertEquals(replaced.selected.durationMillis,layer.durationMillis)
            assertTrue(replaced.isMainTrackVisual(layer.id))

            saved=EditorProjectStore(context).saveFilm(replaced)
            val restored=EditorProjectStore(context).load(saved.id).film!!
            assertTrue(restored.isMainTrackVisual(restored.visuals.single().id))
            val output=FilmProjectEngine(context).render(restored).also(files::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                val frame=retriever.getFrameAtTime(500_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try {
                    assertEquals(160,frame.width)
                    assertEquals(90,frame.height)
                    val leftEdge=frame.getPixel(frame.width/10,frame.height/2)
                    assertTrue("EXIF付きリンクレイヤーも余白比率を保つ",Color.red(leftEdge)+Color.green(leftEdge)+Color.blue(leftEdge)<45)
                    assertDominantColor(Color.BLUE,frame.getPixel(frame.width*42/100,frame.height/4))
                    assertDominantColor(Color.RED,frame.getPixel(frame.width*58/100,frame.height/4))
                    assertDominantColor(Color.YELLOW,frame.getPixel(frame.width*42/100,frame.height*3/4))
                    assertDominantColor(Color.GREEN,frame.getPixel(frame.width*58/100,frame.height*3/4))
                } finally { frame.recycle() }
            }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
        } finally {
            files.forEach { it.delete() }
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun exifRotatedPhotoPreviewAndExportKeepOrientationAndAspect()=runBlocking<Unit> {
        val files=mutableListOf<File>()
        try {
            val original=FilmProject(listOf(FilmClip(video("blue",3000,files))))
            val photo=rotatedJpeg(files)
            val preview=createFilmStillReplacement(context,photo,original.durationMillis,1f,
                original.canvasGeometry(),original.selected.settings.rotation,original.exportSettings.frameRate)
            preview.uri.path?.let { files+=File(it) }
            withMetadataRetriever { retriever ->
                retriever.setDataSource(preview.uri.path)
                assertEquals(160,retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt())
                assertEquals(90,retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt())
                val frame=retriever.getFrameAtTime(1_000_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try {
                    assertTrue("プレビューも左右を黒く余白にする",Color.red(frame.getPixel(frame.width/10,frame.height/2))+
                        Color.green(frame.getPixel(frame.width/10,frame.height/2))+Color.blue(frame.getPixel(frame.width/10,frame.height/2))<45)
                    assertDominantColor(Color.BLUE,frame.getPixel(frame.width*42/100,frame.height/4))
                    assertDominantColor(Color.RED,frame.getPixel(frame.width*58/100,frame.height/4))
                    assertDominantColor(Color.YELLOW,frame.getPixel(frame.width*42/100,frame.height*3/4))
                    assertDominantColor(Color.GREEN,frame.getPixel(frame.width*58/100,frame.height*3/4))
                } finally { frame.recycle() }
            }
            val normalized=FastEditEngine(context).render(photo,FastEditSettings()).also(files::add)
            val normalizedBounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeFile(normalized.absolutePath,normalizedBounds)
            assertEquals("EXIFを画素へ適用した中間PNGの幅",360,normalizedBounds.outWidth)
            assertEquals("EXIFを画素へ適用した中間PNGの高さ",640,normalizedBounds.outHeight)
            val replaced=original.replaceSelected(preview,sourcePhoto=photo)
            val output=FilmProjectEngine(context).render(replaced).also(files::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                val width=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
                val height=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
                val frame=retriever.getFrameAtTime(1_000_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try {
                    val leftEdge=frame.getPixel(width/10,height/2)
                    assertTrue("左右に余白を残して縦写真の比率を保つ: ${Integer.toHexString(leftEdge)} (${width}x${height})",
                        Color.red(leftEdge)+Color.green(leftEdge)+Color.blue(leftEdge)<45)
                    assertDominantColor(Color.BLUE,frame.getPixel(width*42/100,height/4))
                    assertDominantColor(Color.RED,frame.getPixel(width*58/100,height/4))
                    assertDominantColor(Color.YELLOW,frame.getPixel(width*42/100,height*3/4))
                    assertDominantColor(Color.GREEN,frame.getPixel(width*58/100,height*3/4))
                } finally { frame.recycle() }
            }
        } finally { files.forEach { it.delete() } }
    }

    @Test fun allExifOrientationsAreNormalizedIntoPixelsOnce()=runBlocking<Unit> {
        val files=mutableListOf<File>()
        val expectedColors=mapOf(
            ExifInterface.ORIENTATION_NORMAL to listOf(Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW),
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL to listOf(Color.GREEN,Color.RED,Color.YELLOW,Color.BLUE),
            ExifInterface.ORIENTATION_ROTATE_180 to listOf(Color.YELLOW,Color.BLUE,Color.GREEN,Color.RED),
            ExifInterface.ORIENTATION_FLIP_VERTICAL to listOf(Color.BLUE,Color.YELLOW,Color.RED,Color.GREEN),
            ExifInterface.ORIENTATION_TRANSPOSE to listOf(Color.RED,Color.BLUE,Color.GREEN,Color.YELLOW),
            ExifInterface.ORIENTATION_ROTATE_90 to listOf(Color.BLUE,Color.RED,Color.YELLOW,Color.GREEN),
            ExifInterface.ORIENTATION_TRANSVERSE to listOf(Color.YELLOW,Color.GREEN,Color.BLUE,Color.RED),
            ExifInterface.ORIENTATION_ROTATE_270 to listOf(Color.GREEN,Color.YELLOW,Color.RED,Color.BLUE)
        )
        try {
            expectedColors.forEach { (orientation,expected) ->
                val photo=rotatedJpeg(files,orientation)
                val normalized=FastEditEngine(context).render(photo,FastEditSettings()).also(files::add)
                val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                BitmapFactory.decodeFile(normalized.absolutePath,bounds)
                val swapsDimensions=orientation in setOf(ExifInterface.ORIENTATION_TRANSPOSE,ExifInterface.ORIENTATION_ROTATE_90,
                    ExifInterface.ORIENTATION_TRANSVERSE,ExifInterface.ORIENTATION_ROTATE_270)
                assertEquals("EXIF ${orientation}の幅",if(swapsDimensions)360 else 640,bounds.outWidth)
                assertEquals("EXIF ${orientation}の高さ",if(swapsDimensions)640 else 360,bounds.outHeight)
                val bitmap=BitmapFactory.decodeFile(normalized.absolutePath) ?: error("EXIF ${orientation}の出力PNGを開けません")
                try {
                    val actual=listOf(bitmap.getPixel(bitmap.width/4,bitmap.height/4),bitmap.getPixel(bitmap.width*3/4,bitmap.height/4),
                        bitmap.getPixel(bitmap.width/4,bitmap.height*3/4),bitmap.getPixel(bitmap.width*3/4,bitmap.height*3/4))
                    expected.forEachIndexed { index,color -> assertDominantColor(color,actual[index]) }
                } finally { bitmap.recycle() }
            }
        } finally { files.forEach { it.delete() } }
    }

    @Test fun exifRotationComposesWithUserRotationAndMirroring()=runBlocking<Unit> {
        val files=mutableListOf<File>()
        try {
            val photo=rotatedJpeg(files,ExifInterface.ORIENTATION_ROTATE_90)
            val exifColors=listOf(Color.BLUE,Color.RED,Color.YELLOW,Color.GREEN)
            for(rotation in 0..3) for(mirror in listOf(false,true)) for(flip in listOf(false,true)) {
                var expected=exifColors
                if(mirror) expected=listOf(expected[1],expected[0],expected[3],expected[2])
                if(flip) expected=listOf(expected[2],expected[3],expected[0],expected[1])
                repeat(rotation) { expected=listOf(expected[2],expected[0],expected[3],expected[1]) }

                val normalized=FastEditEngine(context).render(photo,FastEditSettings(rotation=rotation,mirror=mirror,flip=flip)).also(files::add)
                val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                BitmapFactory.decodeFile(normalized.absolutePath,bounds)
                val swapsDimensions=rotation%2!=0
                assertEquals("回転${rotation}・左右反転${mirror}・上下反転${flip}の幅",
                    if(swapsDimensions)640 else 360,bounds.outWidth)
                assertEquals("回転${rotation}・左右反転${mirror}・上下反転${flip}の高さ",
                    if(swapsDimensions)360 else 640,bounds.outHeight)
                val bitmap=BitmapFactory.decodeFile(normalized.absolutePath) ?: error("合成変換後のPNGを開けません")
                try {
                    val actual=listOf(bitmap.getPixel(bitmap.width/4,bitmap.height/4),bitmap.getPixel(bitmap.width*3/4,bitmap.height/4),
                        bitmap.getPixel(bitmap.width/4,bitmap.height*3/4),bitmap.getPixel(bitmap.width*3/4,bitmap.height*3/4))
                    expected.forEachIndexed { index,color -> assertDominantColor(color,actual[index]) }
                } finally { bitmap.recycle() }
            }
        } finally { files.forEach { it.delete() } }
    }

    @Test fun exifPhotoReplacementKeepsUserRotationAndMirrorInFinalProjectOutput()=runBlocking<Unit> {
        val files=mutableListOf<File>()
        try {
            val photo=rotatedJpeg(files,ExifInterface.ORIENTATION_ROTATE_90)
            val canvasSource=video("blue",1000,files)
            val source=video("blue",3000,files)
            val transformedClip=FilmClip(source,settings=FastEditSettings(rotation=1,mirror=true))
            val original=FilmProject(listOf(FilmClip(canvasSource),transformedClip),selectedId=transformedClip.id)
            val preview=createFilmStillReplacement(context,photo,transformedClip.durationMillis,original.selected.settings.speed,
                original.canvasGeometry(),original.selected.settings.rotation,original.exportSettings.frameRate)
            preview.uri.path?.let { files+=File(it) }
            val replaced=original.replaceSelected(preview,sourcePhoto=photo)
            val output=FilmProjectEngine(context).render(replaced).also(files::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                val frame=retriever.getFrameAtTime(1_500_000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try {
                    assertEquals(160,frame.width)
                    assertEquals(90,frame.height)
                    assertDominantColor(Color.GREEN,frame.getPixel(frame.width/4,frame.height/4))
                    assertDominantColor(Color.RED,frame.getPixel(frame.width*3/4,frame.height/4))
                    assertDominantColor(Color.YELLOW,frame.getPixel(frame.width/4,frame.height*3/4))
                    assertDominantColor(Color.BLUE,frame.getPixel(frame.width*3/4,frame.height*3/4))
                } finally { frame.recycle() }
            }
        } finally { files.forEach { it.delete() } }
    }

    private fun assertDominantColor(expected:Int,actual:Int) {
        when(expected) {
            Color.RED -> assertTrue("赤: ${Integer.toHexString(actual)}",Color.red(actual)>150 && Color.green(actual)<100 && Color.blue(actual)<100)
            Color.GREEN -> assertTrue("緑: ${Integer.toHexString(actual)}",Color.green(actual)>150 && Color.red(actual)<100 && Color.blue(actual)<100)
            Color.BLUE -> assertTrue("青: ${Integer.toHexString(actual)}",Color.blue(actual)>150 && Color.red(actual)<100 && Color.green(actual)<100)
            Color.YELLOW -> assertTrue("黄: ${Integer.toHexString(actual)}",Color.red(actual)>150 && Color.green(actual)>150 && Color.blue(actual)<100)
            else -> fail("未対応の試験色")
        }
    }

}
