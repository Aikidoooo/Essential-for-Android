package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FastEditRenderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    @Test fun realFramesAndDecodedWaveformAreAvailable() = runBlocking {
        val (source, file) = FilmEditFixture.video(context)
        try {
            val frames = FilmTimelineMedia.thumbnails(context, file)
            assertEquals(10, frames.size)
            assertTrue(frames.all { it.width <= 160 && it.height <= 100 })
            frames.forEach { it.recycle() }
            val waveform = FilmTimelineMedia.waveform(context, file)!!
            assertTrue(waveform.any { it > .1f })
            assertTrue(waveform.all { it in 0f..1f })
        } finally { source.delete() }
    }
    @Test fun trimmedRotatedMirroredVideoKeepsAudioAndOriginal() = runBlocking {
        val (source, file) = FilmEditFixture.video(context)
        val length = source.length()
        var output: File? = null
        try {
            output = FastEditEngine(context).render(file, FastEditSettings(start = .2f, end = .8f, rotation = 1, brightness = .1f, saturation = .8f, mirror = true, flip = true))
            withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                assertEquals("180", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
                assertEquals("320", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() in 1600..2100)
                val frame = retriever.getFrameAtTime(300000)!!
                assertTrue(frame.width > 0); frame.recycle()
            }
            assertEquals(length, source.length())
        } finally { output?.delete(); source.delete() }
    }
    @Test fun stabilizationReducesSyntheticCameraShakeAndPreservesSourceAndAudio() = runBlocking {
        val source = File(context.cacheDir, "film-stabilization-${System.nanoTime()}.mp4")
        var clean: File? = null
        var stabilized: File? = null
        try {
            FfmpegRunner.execute(context, listOf(
                "-f", "lavfi", "-i", "color=c=black:s=200x120:r=24",
                "-f", "lavfi", "-i", "sine=frequency=440",
                "-vf", "geq=lum='128+60*sin(X*0.67)*cos(Y*0.51)+40*sin(X*0.13+Y*0.19)':cb=128:cr=128,crop=160:80:x='16+6*sin(4*t)':y='20+3*cos(4*t)'",
                "-t", "2", "-c:v", "mpeg4", "-q:v", "1", "-c:a", "aac", "-y", source.absolutePath,
            ))
            val file = ReferencedFile(Uri.fromFile(source), source.name, "video/mp4", ReferencedMediaType.Video, source.length(), 2000, 24f, 160, 80)
            val originalBytes = source.readBytes()
            val engine = FastEditEngine(context)
            val cleanFile = engine.render(file, FastEditSettings()).also { clean=it }
            val stabilizedFile = engine.render(file, FastEditSettings(videoStabilization = true)).also { stabilized=it }
            val sourceMotion = meanAdjacentFrameDifference(cleanFile)
            val stabilizedMotion = meanAdjacentFrameDifference(stabilizedFile)
            assertTrue("補正前の動きが検出できません: $sourceMotion", sourceMotion > 1.5)
            assertTrue("手ぶれが十分に減っていません: $sourceMotion -> $stabilizedMotion", stabilizedMotion < sourceMotion * .80)
            assertArrayEquals(originalBytes, source.readBytes())
            withMetadataRetriever { retriever ->
                retriever.setDataSource(stabilizedFile.absolutePath)
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                assertEquals("160", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
                assertEquals("80", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
                assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() in 1800..2200)
            }
        } finally { source.delete(); clean?.delete(); stabilized?.delete() }
    }

    private fun meanAdjacentFrameDifference(file: File): Double = withMetadataRetriever { retriever ->
        retriever.setDataSource(file.absolutePath)
        val differences = (400L..900L step 125L).mapNotNull { time ->
            val first = retriever.getFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return@mapNotNull null
            val second = retriever.getFrameAtTime((time + 42) * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: run { first.recycle(); return@mapNotNull null }
            try {
                var sum = 0L
                var count = 0
                for (y in 8 until first.height - 8 step 2) for (x in 8 until first.width - 8 step 2) {
                    val a = first.getPixel(x, y)
                    val b = second.getPixel(x, y)
                    sum += kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b))
                    sum += kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b))
                    sum += kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
                    count += 3
                }
                sum.toDouble() / count
            } finally { first.recycle(); second.recycle() }
        }
        assertTrue("比較用フレームを取得できません", differences.isNotEmpty())
        differences.average()
    }
    @Test fun muteRemovesAudioAndPhotoAudioRenderingStillWorks() = runBlocking {
        val (source, file) = FilmEditFixture.video(context)
        val engine = FastEditEngine(context)
        val outputs = mutableListOf<File>()
        val image = File(context.cacheDir, "film-photo-${System.nanoTime()}.png")
        try {
            val muted = engine.render(file, FastEditSettings(volume = 0f)).also { outputs += it }
            withMetadataRetriever { retriever ->
                retriever.setDataSource(muted.absolutePath)
                assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes")
            }
            val audio = engine.render(file.copy(type = ReferencedMediaType.Audio), FastEditSettings(start = .25f, end = .75f)).also { outputs += it }
            assertEquals("m4a", audio.extension)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(audio.absolutePath)
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            }
            val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.RED)
            image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
            val photo = engine.render(ReferencedFile(Uri.fromFile(image), image.name, "image/png", ReferencedMediaType.Image, image.length()), FastEditSettings(brightness = .1f)).also { outputs += it }
            val decoded = android.graphics.BitmapFactory.decodeFile(photo.absolutePath)
            assertNotNull(decoded); decoded.recycle()
        } finally { outputs.forEach { it.delete() }; source.delete(); image.delete() }
    }

    @Test fun speechEnhancementRunsThroughTheRealVideoExportPath() = runBlocking {
        val (source,file)=FilmEditFixture.video(context)
        val outputs=mutableListOf<File>()
        try {
            val engine=FastEditEngine(context)
            val plain=engine.render(file,FastEditSettings(volume=.7f)).also(outputs::add)
            val enhanced=engine.render(file,FastEditSettings(volume=.7f,
                audioEnhancement=FilmAudioEnhancement(enabled=true,clarity=.4f,noiseReduction=.7f))).also(outputs::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(enhanced.absolutePath)
                assertEquals("yes",retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            }
            val plainPcm=File(context.cacheDir,"film-audio-plain-${System.nanoTime()}.raw").also(outputs::add)
            val enhancedPcm=File(context.cacheDir,"film-audio-enhanced-${System.nanoTime()}.raw").also(outputs::add)
            FfmpegRunner.execute(context,listOf("-i",plain.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le","-y",plainPcm.absolutePath))
            FfmpegRunner.execute(context,listOf("-i",enhanced.absolutePath,"-vn","-ac","1","-ar","48000","-f","s16le","-y",enhancedPcm.absolutePath))
            assertFalse(plainPcm.readBytes().contentEquals(enhancedPcm.readBytes()))
            assertTrue(source.isFile && source.length()>0)
        } finally { outputs.forEach { it.delete() };source.delete() }
    }
}
