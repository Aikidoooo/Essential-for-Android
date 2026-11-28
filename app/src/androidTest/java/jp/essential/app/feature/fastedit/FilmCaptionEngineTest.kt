package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FilmCaptionEngineTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun thousandRepeatedCuesReuseTwoImagesWithMillisecondTimeline()=runBlocking<Unit> {
        val directory=File(context.cacheDir,"caption-sequence-${System.nanoTime()}").apply { check(mkdirs()) }
        try {
            val cues=List(1000) { index -> FilmCaption("同じ字幕",index*20L,index*20L+10) }
            val listing=prepareFilmCaptionSequence(directory,FilmCaptions(cues),20000,160,90)!!
            assertEquals(2,directory.listFiles()!!.count { it.extension=="png" })
            val entries=listing.readLines()
            assertEquals(2001,entries.count { it.startsWith("file ") })
            assertEquals(2000,entries.count { it=="duration 0.010000" })
            assertTrue(entries.contains("option framerate 1000"))
        } finally { directory.deleteRecursively() }
    }
    @Test fun sparseCaptionInputPreservesGapsMillisecondBoundariesAndFullDecode()=runBlocking<Unit> {
        val source=File(context.cacheDir,"captions-${System.nanoTime()}.mp4")
        val outputs=mutableListOf<File>()
        try {
            FfmpegRunner.execute(context,listOf("-f","lavfi","-i","color=c=blue:s=320x180:r=30","-t","3","-c:v","mpeg4","-q:v","2","-y",source.absolutePath))
            val original=source.readBytes()
            val file=ReferencedFile(Uri.fromFile(source),source.name,"video/mp4",ReferencedMediaType.Video,source.length(),3000,30f,320,180)
            val track=FilmCaptions(listOf(FilmCaption("A",137,239),FilmCaption("日本語 B",1125,1875),FilmCaption("重なり",1500,1750)),FilmCaptionStyle(size=.1f,y=.5f,background=0))
            val project=FilmProject(listOf(FilmClip(file)),captions=track)
            val output=FilmProjectEngine(context).render(project).also { outputs+=it }
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                for((time,visible) in listOf(0L to false,133333L to false,166667L to true,233333L to true,266667L to false,1000000L to false,1200000L to true,1600000L to true,1800000L to true,1900000L to false,2500000L to false)) {
                    val frame=retriever.getFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST)!!
                    try {
                        var white=0
                        for(y in 0 until frame.height)for(x in 0 until frame.width) {
                            val pixel=frame.getPixel(x,y)
                            if(Color.red(pixel)>170 && Color.green(pixel)>170 && Color.blue(pixel)>170)white++
                        }
                        assertEquals("字幕時刻 $time / 白画素 $white",visible,white>20)
                    } finally { frame.recycle() }
                }
                assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() in 2950..3070)
            }
            FfmpegRunner.execute(context,listOf("-i",output.absolutePath,"-f","null","-"))
            val disabled=FilmProjectEngine(context).render(project.copy(captions=track.copy(enabled=false))).also { outputs+=it }
            withMetadataRetriever { retriever ->
                retriever.setDataSource(disabled.absolutePath)
                val frame=retriever.getFrameAtTime(1200000,MediaMetadataRetriever.OPTION_CLOSEST)!!
                try { val pixel=frame.getPixel(160,90);assertTrue(Color.blue(pixel)>200 && Color.red(pixel)<30 && Color.green(pixel)<30) }
                finally { frame.recycle() }
            }
            assertArrayEquals(original,source.readBytes())
        } finally { source.delete();outputs.forEach { it.delete() } }
    }
}
