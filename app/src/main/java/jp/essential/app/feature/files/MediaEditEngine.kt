package jp.essential.app.feature.files

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import jp.essential.app.core.EssentialCore

internal class MediaEditEngine(private val context: Context) {
    suspend fun waveform(file: ReferencedFile): FloatArray = withContext(Dispatchers.IO) {
        val buckets = 180
        val peaks = FloatArray(buckets)
        // 1. ローカル WAV の場合はコピーも FFmpeg も経由せず Rust で即座にピーク抽出する。
        val directFile = if (file.uri.scheme == "file") file.uri.path?.let(::File) else null
        if (directFile != null && directFile.isFile && directFile.extension.equals("wav", ignoreCase = true)) {
            if (EssentialCore.waveformFromFile(directFile.absolutePath, 2, peaks)) {
                return@withContext peaks
            }
        }

        // 2. Android MediaExtractor + MediaCodec でインメモリ PCM デコードし、ディスク一時書き出しなしでピーク算出する。
        if (extractWaveformViaMediaCodec(file, peaks)) {
            return@withContext peaks
        }

        // 3. 非標準コンテナ・非対応コーデック向け FFmpeg + Rust ストリーミングフォールバック。
        val pcm = File.createTempFile("wave", ".pcm", context.cacheDir)
        try {
            MediaFileEngine(context).executeWithReadableInput(file) { inputPath ->
                FfmpegRunner.execute(
                    context,
                    listOf("-i", inputPath, "-vn", "-ac", "1", "-ar", "8000", "-f", "s16le", "-y", pcm.absolutePath),
                )
            }
            if (!EssentialCore.waveformFromFile(pcm.absolutePath, 1, peaks)) {
                readPcm16PeaksInChunks(pcm, peaks)
            }
            peaks
        } finally {
            pcm.delete()
        }
    }

    private suspend fun extractWaveformViaMediaCodec(file: ReferencedFile, peaks: FloatArray): Boolean {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(context, file.uri, null)
            var audioTrackIndex = -1
            var trackFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(index)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = index
                    trackFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || trackFormat == null) return false
            val durationUs = if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
                trackFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                file.durationMillis * 1_000L
            }
            if (durationUs <= 0L) return false

            extractor.selectTrack(audioTrackIndex)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(trackFormat, null, null, 0)
                start()
            }

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var channels = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }
            var sampleRate = if (trackFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            } else {
                44_100
            }

            var shortScratch = ShortArray(4096)
            var decodedAny = false
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(5_000L)
                    if (inIndex >= 0) {
                        val inBuf = codec.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 5_000L)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
                        }
                    }
                    outIndex >= 0 -> {
                        if (info.size > 0) {
                            val outBuf = codec.getOutputBuffer(outIndex)
                            if (outBuf != null) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val sb = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                val count = sb.remaining()
                                if (count > 0) {
                                    decodedAny = true
                                    if (shortScratch.size < count) shortScratch = ShortArray(count)
                                    sb.get(shortScratch, 0, count)
                                    val frames = count / channels
                                    val frameBaseUs = info.presentationTimeUs.coerceAtLeast(0L)
                                    for (f in 0 until frames) {
                                        var peak = 0
                                        val base = f * channels
                                        for (c in 0 until channels) {
                                            val v = abs(shortScratch[base + c].toInt())
                                            if (v > peak) peak = v
                                        }
                                        val tUs = frameBaseUs + (f.toLong() * 1_000_000L) / sampleRate
                                        val bucket = ((tUs * peaks.size) / durationUs).toInt().coerceIn(0, peaks.lastIndex)
                                        val norm = (peak / 32768f).coerceAtMost(1f)
                                        if (norm > peaks[bucket]) peaks[bucket] = norm
                                    }
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            decodedAny
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private suspend fun readPcm16PeaksInChunks(pcm: File, peaks: FloatArray) {
        val totalFrames = (pcm.length() / 2L).coerceAtLeast(1L)
        val buf = ByteArray(65_536)
        var frameIndex = 0L
        pcm.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n <= 1) break
                val usable = n - (n and 1)
                var i = 0
                while (i < usable) {
                    val sample = ((buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)).toShort().toInt()
                    val bucket = ((frameIndex * peaks.size) / totalFrames).toInt().coerceAtMost(peaks.lastIndex)
                    peaks[bucket] = maxOf(peaks[bucket], abs(sample / 32768f))
                    frameIndex++
                    i += 2
                }
            }
        }
    }

    suspend fun upscale(file: ReferencedFile, mode: UpscaleMode, progress: (String, Float?) -> Unit): String {
        val bitmap = ImageUpscaleEngine(context).upscale(file, mode, progress)
        return withContext(Dispatchers.IO) {
            val output = File.createTempFile("Essential-upscale", ".png", context.cacheDir)
            try {
                output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                MediaFileEngine(context).publishFile(output, "image/png")
            } finally { bitmap.recycle(); output.delete() }
        }
    }

    suspend fun mix(stems: InstrumentStems, gains: Map<InstrumentStem, Float>, instrumentGain: Float, sourceFile: ReferencedFile? = null): String = withContext(Dispatchers.IO) {
        val output = File.createTempFile("Essential-mixed", ".wav", context.cacheDir)
        var videoOutput: File? = null
        try {
            val entries = InstrumentStem.entries
            val paths = entries.map { stems.files.getValue(it).absolutePath }.toTypedArray()
            val gainValues = FloatArray(entries.size) { index ->
                val stem = entries[index]
                (gains[stem] ?: 1f) * if (stem == InstrumentStem.Vocals) 1f else instrumentGain
            }
            val mixedByRust = EssentialCore.mixMultiWavStems(paths, gainValues, 0.95f, output.absolutePath)
            if (!mixedByRust) {
                val args = mutableListOf<String>()
                entries.forEach { args += listOf("-i", stems.files.getValue(it).absolutePath) }
                val filters = entries.mapIndexed { index, stem ->
                    val gain = gainValues[index]
                    "[$index:a]volume=${String.format(Locale.US, "%.4f", gain)}[s$index]"
                }.joinToString(";") + ";" + entries.indices.joinToString("") { "[s$it]" } +
                    "amix=inputs=6:normalize=0,alimiter=limit=0.95:level=false[mix]"
                args += listOf("-filter_complex", filters, "-map", "[mix]", "-c:a", "pcm_s16le", "-y", output.absolutePath)
                FfmpegRunner.execute(context, args)
            }
            if (sourceFile?.type == ReferencedMediaType.Video) {
                val result = File.createTempFile("Essential-mixed-video", ".mp4", context.cacheDir).also { videoOutput = it }
                MediaFileEngine(context).executeWithReadableInput(sourceFile) { videoPath ->
                    val inputs = listOf("-i", videoPath, "-i", output.absolutePath, "-map", "0:v:0", "-map", "1:a:0")
                    val tail = listOf("-c:a", "aac", "-b:a", "192k", "-shortest", "-movflags", "+faststart", "-y", result.absolutePath)
                    try {
                        FfmpegRunner.execute(context, inputs + listOf("-c:v", "copy") + tail)
                    } catch (_: IllegalStateException) {
                        // MP4へ直接格納できない映像だけを互換形式へ変換する。
                        FfmpegRunner.execute(context, inputs + listOf("-c:v", "mpeg4", "-q:v", "2", "-threads", "0") + tail)
                    }
                }
                return@withContext MediaFileEngine(context).publishFile(result, "video/mp4")
            }
            MediaFileEngine(context).publishFile(output, "audio/wav")
        } finally { output.delete(); videoOutput?.delete() }
    }
}
