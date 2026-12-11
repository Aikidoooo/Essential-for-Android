package jp.essential.app.feature.downloader

import android.content.Context
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import jp.essential.app.feature.files.FfmpegRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YtDlpMergeInstrumentedTest {
    /** テスト用のH.264動画を生成する（64bitではh264_mediacodec→libopenh264、32bitではlibx264）。 */
    private fun createH264Sample(
        context: Context,
        output: File,
        durationSeconds: Int,
        withAudio: Boolean,
        size: String = "160x120",
    ) {
        val inputs = buildList {
            addAll(listOf("-f", "lavfi", "-i", "testsrc2=s=$size:r=15"))
            if (withAudio) addAll(listOf("-f", "lavfi", "-i", "sine=frequency=440"))
            addAll(listOf("-t", durationSeconds.toString()))
            if (!withAudio) add("-an")
        }
        val codecs = if (FfmpegRunner.usesMaintainedFfmpegKit()) {
            listOf(
                listOf("-c:v", "h264_mediacodec", "-b:v", "800000", "-pix_fmt", "yuv420p"),
                listOf("-c:v", "libopenh264", "-b:v", "800000", "-pix_fmt", "yuv420p"),
            )
        } else {
            listOf(listOf("-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p"))
        }
        val audio = if (withAudio) listOf("-c:a", "aac", "-b:a", "128k") else emptyList()
        val engine = YtDlpDownloadEngine(context)
        var primaryError: Throwable? = null
        for (codecArgs in codecs) {
            output.delete()
            val result = runCatching {
                FfmpegRunner.execute(context, inputs + codecArgs + audio + listOf("-y", output.absolutePath))
            }
            if (result.isSuccess && output.exists() && output.length() > 0L && engine.isH264Video(output)) return
            val err = result.exceptionOrNull()
                ?: IllegalStateException("codec=${codecArgs.joinToString(" ")} mime=${engine.videoCodecMime(output)} size=${output.length()}")
            if (primaryError == null) primaryError = err else primaryError.addSuppressed(err)
        }
        throw IllegalStateException("テスト用H.264動画の生成に失敗しました: ${primaryError?.message}", primaryError)
    }

    @Test
    fun M4a音声とMkv動画を変換して日時を付与できる() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "formats-${System.nanoTime()}").apply { mkdirs() }
        try {
            val engine = YtDlpDownloadEngine(context)
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "sine=frequency=440", "-t", "1", "-c:a", "pcm_s16le", "-y", File(directory, "source.wav").absolutePath))
            val audio = engine.transcodeDownloadedAudio(directory, DownloaderSelection("https://example.com/audio", DownloadMediaType.Audio, audioFormat = AudioFormat.M4a))
            assertEquals("m4a", audio.extension)
            val datedAudio = DownloadTimestamp.stamp(context, audio, System.currentTimeMillis())
            try {
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(datedAudio.absolutePath)
                    assertEquals("audio/mp4", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE))
                    assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                }
            } finally { datedAudio.delete() }
            audio.delete()
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "testsrc2=s=160x120:r=15", "-f", "lavfi", "-i", "sine=frequency=440", "-t", "1", "-c:v", "mpeg4", "-c:a", "aac", "-y", File(directory, "source.mp4").absolutePath))
            val video = engine.mergeDownloadedStreams(directory, DownloaderSelection("https://example.com/video", DownloadMediaType.Video, videoFormat = VideoFormat.Mkv))
            assertEquals("mkv", video.extension)
            assertTrue("MKV出力もH.264であること", engine.isH264Video(video))
            val datedVideo = DownloadTimestamp.stamp(context, video, System.currentTimeMillis())
            try {
                assertTrue("日時付与後もH.264を維持すること", engine.isH264Video(datedVideo))
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(datedVideo.absolutePath)
                    assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
                    assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                }
            } finally { datedVideo.delete() }
        } finally { directory.deleteRecursively() }
    }

    @Test
    fun 旧FFmpeg同梱を除いてもPythonでバージョンを取得できる() {
        assumeTrue(Build.SUPPORTED_ABIS.firstOrNull() in setOf("arm64-v8a", "x86_64"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(!File(context.applicationInfo.nativeLibraryDir, "libffmpeg.zip.so").exists())
        val engine = com.yausername.youtubedl_android.YoutubeDL.getInstance()
        engine.init(context)
        // 通信を行わず、実際のPython・yt-dlp実行経路を検証する。
        val response = engine.execute(com.yausername.youtubedl_android.YoutubeDLRequest(emptyList()).addOption("--version"))
        assertTrue(response.out.trim().matches(Regex("\\d{4}\\.\\d{2}\\.\\d{2}.*")))
    }

    @Test
    fun 短い音声でも映像終盤のフレームを保持する() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "merge-motion-${System.nanoTime()}").apply { mkdirs() }
        try {
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "testsrc2=s=160x120:r=15", "-t", "6", "-an", "-c:v", "mpeg4", "-y", File(directory, "video.mp4").absolutePath))
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "sine=frequency=440", "-t", "1", "-c:a", "aac", "-y", File(directory, "audio.m4a").absolutePath))
            val engine = YtDlpDownloadEngine(context)
            val output = engine.mergeDownloadedStreams(directory, DownloaderSelection("https://x.com/a/status/1", DownloadMediaType.Video))
            assertTrue("結合出力がH.264であること", engine.isH264Video(output))
            jp.essential.app.core.withMetadataRetriever { retriever ->
                retriever.setDataSource(output.absolutePath)
                assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() >= 5900)
                val early = retriever.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST)!!
                val late = retriever.getFrameAtTime(5_000_000, MediaMetadataRetriever.OPTION_CLOSEST)!!
                assertTrue("終盤のフレームが更新されていること", !early.sameAs(late))
                early.recycle()
                late.recycle()
            }
        } finally { directory.deleteRecursively() }
    }

    @Test
    fun H264音声付き動画は再結合せず音声なしH264動画も保存できる() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "merge-muxed-${System.nanoTime()}").apply { mkdirs() }
        try {
            val source = File(directory, "combined.mp4")
            createH264Sample(context, source, durationSeconds = 3, withAudio = true)
            val engine = YtDlpDownloadEngine(context)
            val selection = DownloaderSelection("https://x.com/a/status/1", DownloadMediaType.Video)
            assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC, engine.videoCodecMime(source))
            assertEquals(source, engine.mergeDownloadedStreams(directory, selection))
            source.delete()
            val silent = File(directory, "silent.mp4")
            createH264Sample(context, silent, durationSeconds = 3, withAudio = false)
            val silentOutput = engine.mergeDownloadedStreams(directory, selection)
            assertTrue(silentOutput.length() > 0)
            assertTrue(engine.isH264Video(silentOutput))
        } finally { directory.deleteRecursively() }
    }

    @Test
    fun 非H264動画は単一ファイルでも分離ストリームでも全形式H264へ変換される() {
        assumeTrue(Build.SUPPORTED_ABIS.firstOrNull() in setOf("arm64-v8a", "x86_64"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = YtDlpDownloadEngine(context)
        val directory = File(context.cacheDir, "transcode-h264-${System.nanoTime()}").apply { mkdirs() }
        try {
            // 1. 単一MP4内の非H.264(mpeg4)映像がMP4/MOVでH.264へ変換されることを確認する。
            for (targetFormat in listOf(VideoFormat.Mp4, VideoFormat.Mov)) {
                directory.listFiles()?.forEach(File::deleteRecursively)
                val nonH264 = File(directory, "non-h264.mp4")
                FfmpegRunner.execute(
                    context,
                    listOf(
                        "-f", "lavfi", "-i", "testsrc2=s=320x180:r=24",
                        "-f", "lavfi", "-i", "sine=frequency=440",
                        "-t", "2", "-c:v", "mpeg4", "-c:a", "aac", "-y", nonH264.absolutePath,
                    ),
                )
                assertFalse("入力はH.264ではないはず", engine.isH264Video(nonH264))
                val statuses = mutableListOf<String>()
                val output = engine.mergeDownloadedStreams(
                    directory,
                    DownloaderSelection("https://www.tiktok.com/@user/video/1", DownloadMediaType.Video, videoFormat = targetFormat),
                ) { statuses += it }
                assertEquals(targetFormat.extension, output.extension)
                assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC, engine.videoCodecMime(output))
                assertTrue(statuses.any { it.contains("H.264") })
                jp.essential.app.core.withMetadataRetriever { retriever ->
                    retriever.setDataSource(output.absolutePath)
                    assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
                    assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                }
            }

            // 2. VP9映像(WebM) + Opus音声(WebM)の分離ストリームもH.264 + AACのMP4へ結合変換されることを確認する。
            directory.listFiles()?.forEach(File::deleteRecursively)
            val vp9Video = File(directory, "vp9-video.webm")
            val opusAudio = File(directory, "opus-audio.webm")
            FfmpegRunner.execute(
                context,
                listOf(
                    "-f", "lavfi", "-i", "testsrc2=s=320x180:r=24",
                    "-t", "1", "-an",
                    "-vf", "format=yuv420p,setparams=colorspace=bt709",
                    "-c:v", "libvpx-vp9", "-pix_fmt", "yuv420p", "-b:v", "500k",
                    "-y", vp9Video.absolutePath,
                ),
            )
            FfmpegRunner.execute(
                context,
                listOf(
                    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                    "-t", "1", "-vn", "-c:a", "libopus", "-y", opusAudio.absolutePath,
                ),
            )
            assertTrue("VP9入力は非H.264のはず (mime=${engine.videoCodecMime(vp9Video)})", !engine.isH264Video(vp9Video))
            val mergedVp9 = engine.mergeDownloadedStreams(
                directory,
                DownloaderSelection("https://youtube.com/watch?v=test", DownloadMediaType.Video, videoFormat = VideoFormat.Mp4),
            )
            assertEquals("mp4", mergedVp9.extension)
            assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC, engine.videoCodecMime(mergedVp9))
            jp.essential.app.core.withMetadataRetriever { retriever ->
                retriever.setDataSource(mergedVp9.absolutePath)
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun 分離した映像と音声を一つの動画へ結合できる() {
        assumeTrue(Build.SUPPORTED_ABIS.firstOrNull() in setOf("arm64-v8a", "x86_64"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "merge-test").apply {
            deleteRecursively()
            mkdirs()
        }
        val video = File(directory, "video-only.mp4")
        val audio = File(directory, "audio-only.m4a")
        FfmpegRunner.execute(
            context,
            listOf(
                "-f", "lavfi", "-i", "color=c=orange:s=320x180:r=30",
                "-t", "1", "-an", "-c:v", "mpeg4", "-y", video.absolutePath,
            ),
        )
        FfmpegRunner.execute(
            context,
            listOf(
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
                "-t", "1", "-vn", "-c:a", "aac", "-y", audio.absolutePath,
            ),
        )
        val engine = YtDlpDownloadEngine(context)
        val output = engine.mergeDownloadedStreams(
            directory,
            DownloaderSelection(
                url = "https://example.com/video",
                mediaType = DownloadMediaType.Video,
                videoFormat = VideoFormat.Mp4,
            ),
        )

        assertTrue(output.exists() && output.length() > 0L)
        assertEquals(MediaFormat.MIMETYPE_VIDEO_AVC, engine.videoCodecMime(output))
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(output.absolutePath)
            assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
            assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
        }
        directory.deleteRecursively()
    }
}
