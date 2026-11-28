package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.media.*
import android.os.Build
import android.os.SystemClock
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.core.EssentialCore
import jp.essential.app.core.withMetadataRetriever
import kotlinx.coroutines.*
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

internal data class FilmTimelineAssets(val frames: List<Bitmap> = emptyList(), val waveform: FloatArray? = null)

/** 小さな実フレームと実際に復号したPCMだけをタイムラインへ渡す。 */
internal object FilmTimelineMedia {
    suspend fun thumbnails(context: Context, file: ReferencedFile): List<Bitmap> = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        runCatching {
            withMetadataRetriever { retriever ->
                retriever.setDataSource(context, file.uri)
                List(10) { index ->
                    job.ensureActive()
                    val time = file.durationMillis * 1000L * index / 10
                    if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 100)
                    else retriever.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { source ->
                        Bitmap.createScaledBitmap(source, 160, 100, true).also { if (it !== source) source.recycle() }
                    }
                }.filterNotNull()
            }
        }.getOrElse { if (it is CancellationException) throw it else emptyList() }
    }

    suspend fun waveform(context: Context, file: ReferencedFile): FloatArray? = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(context, file.uri, null)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: return@withContext null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start()
            val peaks = FloatArray(180)
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floating = false
            var inputEnded = false
            var ended = false
            val info = MediaCodec.BufferInfo()
            var scratch = ByteArray(16_384)
            val durationUs = max(1L, file.durationMillis * 1000L)
            val deadline = SystemClock.elapsedRealtime() + 12_000L
            while (!ended) {
                currentCoroutineContext().ensureActive()
                // 長い素材ではCPUを占有し続けず、波形の代わりに音声トラックを表示する。
                if (SystemClock.elapsedRealtime() > deadline) return@withContext null
                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val buffer = codec.getInputBuffer(inputIndex)!!
                        val count = extractor.readSampleData(buffer, 0)
                        if (count < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, count, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val output = codec.outputFormat
                    sampleRate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floating = output.containsKey(MediaFormat.KEY_PCM_ENCODING) && output.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (outputIndex >= 0) {
                    try {
                        val buffer = codec.getOutputBuffer(outputIndex)?.order(ByteOrder.LITTLE_ENDIAN)
                        if (buffer != null && info.size > 0) {
                            val rateChannels = max(1, sampleRate * channels).toLong()
                            val usedRust = if (EssentialCore.isAvailable) {
                                if (scratch.size < info.size) scratch = ByteArray(info.size)
                                val dup = buffer.duplicate()
                                dup.position(info.offset)
                                dup.get(scratch, 0, info.size)
                                EssentialCore.updateTimedPcmPeaks(
                                    bytes = scratch,
                                    offset = 0,
                                    byteCount = info.size,
                                    isFloat = floating,
                                    ptsUs = info.presentationTimeUs,
                                    durationUs = durationUs,
                                    rateChannels = rateChannels,
                                    outPeaks = peaks,
                                )
                            } else {
                                false
                            }
                            if (!usedRust) {
                                val stride = if (floating) 4 else 2
                                val samples = info.size / stride
                                for (sample in 0 until samples step 16) {
                                    val time = info.presentationTimeUs + sample.toLong() * 1_000_000L / rateChannels
                                    val bin = (time * peaks.size / durationUs).toInt().coerceIn(peaks.indices)
                                    val offset = info.offset + sample * stride
                                    val amplitude = if (floating) abs(buffer.getFloat(offset)) else abs(buffer.getShort(offset).toInt()) / 32768f
                                    peaks[bin] = max(peaks[bin], amplitude.coerceIn(0f, 1f))
                                }
                            }
                        }
                        ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    } finally { codec.releaseOutputBuffer(outputIndex, false) }
                }
            }
            val peak = peaks.maxOrNull() ?: 0f
            if (peak > 0f) for (index in peaks.indices) peaks[index] /= peak
            peaks
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            null
        } finally {
            runCatching { decoder?.stop() }
            decoder?.release()
            extractor.release()
        }
    }
}
