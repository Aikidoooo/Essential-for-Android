package jp.essential.app.feature.fastedit

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FilmSpeedExportIntegrationTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun minimumAndMaximumSpeedRenderPlayableVideoAndAudioWithoutChangingSource()=runBlocking<Unit> {
        val source=File(context.cacheDir,"film-speed-${System.nanoTime()}.mp4")
        val outputs=mutableListOf<File>()
        try {
            FfmpegRunner.execute(context,listOf("-f","lavfi","-i","testsrc2=s=160x90:r=24","-f","lavfi","-i","sine=frequency=440:sample_rate=48000","-t","1","-c:v","mpeg4","-q:v","4","-c:a","aac","-y",source.absolutePath))
            val media=ReferencedFile(Uri.fromFile(source),source.name,"video/mp4",ReferencedMediaType.Video,source.length(),1000,24f,160,90)
            val original=source.readBytes()
            for((speed,expectedRange) in listOf(.1f to (9_700L..10_500L),10f to (80L..500L))) {
                val output=FastEditEngine(context).render(media,FastEditSettings(speed=speed)).also(outputs::add)
                withMetadataRetriever { retriever ->
                    retriever.setDataSource(output.absolutePath)
                    val duration=retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                    assertTrue("$speed 倍速の出力長 ${duration}ms が $expectedRange 外です",duration in expectedRange)
                    assertTrue("$speed 倍速の音声が出力されていません",retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)=="yes")
                }
                FfmpegRunner.execute(context,listOf("-v","error","-i",output.absolutePath,"-f","null","-"))
                assertArrayEquals(original,source.readBytes())
            }
        } finally { outputs.forEach(File::delete);source.delete() }
    }

    @Test fun detachedAudioAtBothSpeedLimitsReachesMixedProjectOutput()=runBlocking<Unit> {
        val video=File(context.cacheDir,"film-speed-project-${System.nanoTime()}.mp4")
        val audio=File(context.cacheDir,"film-speed-project-${System.nanoTime()}.m4a")
        val outputs=mutableListOf<File>()
        try {
            FfmpegRunner.execute(context,listOf("-f","lavfi","-i","testsrc2=s=160x90:r=24","-t","1","-c:v","mpeg4","-q:v","4","-y",video.absolutePath))
            FfmpegRunner.execute(context,listOf("-f","lavfi","-i","sine=frequency=440:sample_rate=48000","-t","1","-c:a","aac","-b:a","128k","-y",audio.absolutePath))
            val videoBytes=video.readBytes();val audioBytes=audio.readBytes()
            val videoReference=ReferencedFile(Uri.fromFile(video),video.name,"video/mp4",ReferencedMediaType.Video,video.length(),1000,24f,160,90)
            val audioReference=ReferencedFile(Uri.fromFile(audio),audio.name,"audio/mp4",ReferencedMediaType.Audio,audio.length(),1000)
            for(speed in listOf(.1f,10f)) {
                val project=FilmProject(listOf(FilmClip(videoReference)),audio=listOf(FilmAudioTrack(audioReference,endMillis=1000,speed=speed)))
                val output=FilmProjectEngine(context).render(project).also(outputs::add)
                withMetadataRetriever { retriever ->
                    retriever.setDataSource(output.absolutePath)
                    assertEquals("$speed 倍速で混合音声が失われました","yes",retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                    assertTrue("$speed 倍速のプロジェクト長が不正です",retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() in 900L..1400L)
                }
                val pcm=File(context.cacheDir,"film-speed-project-${System.nanoTime()}.pcm").also(outputs::add)
                FfmpegRunner.execute(context,listOf("-v","error","-i",output.absolutePath,"-map","0:a:0","-f","s16le","-ac","1","-ar","48000","-y",pcm.absolutePath))
                val samples=pcm.readBytes()
                fun rms(fromMillis:Int,toMillis:Int):Double {
                    val first=(fromMillis*48).coerceAtMost(samples.size/2)
                    val last=(toMillis*48).coerceAtMost(samples.size/2)
                    if(last<=first)return 0.0
                    var sum=0.0
                    for(index in first until last) {
                        val value=((samples[index*2+1].toInt() shl 8) or (samples[index*2].toInt() and 0xff)).toShort().toInt()
                        sum+=value.toDouble()*value
                    }
                    return kotlin.math.sqrt(sum/(last-first))
                }
                val head=rms(0,100)
                assertTrue("$speed 倍速の出力先頭に音声がありません: $head",head>100.0)
                if(speed==10f)assertTrue("10倍速の音声が素材長に合わせて短くなっていません",rms(500,900)<head*.35)
                else assertTrue("0.1倍速の音声がプロジェクト末尾まで届きません",rms(500,900)>head*.15)
            }
            assertArrayEquals(videoBytes,video.readBytes())
            assertArrayEquals(audioBytes,audio.readBytes())
        } finally { outputs.forEach(File::delete);video.delete();audio.delete() }
    }
}
