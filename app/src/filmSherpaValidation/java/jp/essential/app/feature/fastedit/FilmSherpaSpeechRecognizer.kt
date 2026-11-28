package jp.essential.app.feature.fastedit

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.roundToLong

/** 発話時刻を提供するJNIが同梱されていれば、窓内の区間ごとに字幕を返す。 */
internal class FilmSherpaSpeechRecognizer(
    private val encoder: File,
    private val decoder: File,
    private val tokens: File,
    private val language: String = "ja",
) : FilmSpeechRecognizer {
    override suspend fun recognize(pcm: File): List<FilmSpeechSegment> {
        require(listOf(encoder, decoder, tokens).all { it.isFile && it.length() > 0 })
        val handle = if (FilmSherpaSegments.available) {
            FilmSherpaSegments.open(encoder.absolutePath, decoder.absolutePath, tokens.absolutePath, language)
                .also { check(it != 0L) { "認識モデルを開けませんでした" } }
        } else 0L
        val recognizer = if (handle == 0L) OfflineRecognizer(null, OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = encoder.absolutePath,
                    decoder = decoder.absolutePath,
                    language = language,
                    task = "transcribe",
                ),
                tokens = tokens.absolutePath,
                numThreads = 2,
            ),
        )) else null
        try {
            return pcm.inputStream().buffered().use { input ->
                val result = mutableListOf<FilmSpeechSegment>()
                val windows = FilmSpeechPcmWindows(input, FILM_CAPTION_SAMPLE_RATE)
                var sampleOffset = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val window = windows.read() ?: break
                    val windowOffset = sampleOffset
                    sampleOffset += window.size
                    val active = filmSpeechWindow(window, FILM_CAPTION_SAMPLE_RATE) ?: continue
                    val start = (windowOffset + active.first) * 1000 / FILM_CAPTION_SAMPLE_RATE
                    val end = (windowOffset + active.last + 1) * 1000 / FILM_CAPTION_SAMPLE_RATE
                    if (end <= start) continue
                    val waveform = if (active.first == 0 && active.last == window.lastIndex) window
                        else window.copyOfRange(active.first, active.last + 1)
                    if (recognizer != null) {
                        val stream = recognizer.createStream()
                        try {
                            stream.acceptWaveform(waveform, FILM_CAPTION_SAMPLE_RATE)
                            recognizer.decode(stream)
                            val text = recognizer.getResult(stream).text.trim()
                            if (text.isNotEmpty() && end > start) result += FilmSpeechSegment(text, start, end)
                        } finally {
                            stream.release()
                        }
                    } else {
                        val segments = checkNotNull(FilmSherpaSegments.decode(handle, waveform))
                        for (segment in segments.filterNotNull()) {
                            val from = segment.startSeconds.toDouble()
                            val until = from + segment.durationSeconds
                            if (!from.isFinite() || !until.isFinite() || until <= from) continue
                            val cueStart = start + (from * 1000).roundToLong().coerceIn(0L, end - start)
                            val cueEnd = start + (until * 1000).roundToLong().coerceIn(0L, end - start)
                            val text = segment.utf8.toString(Charsets.UTF_8).trim()
                            if (text.isNotEmpty() && cueEnd > cueStart) result += FilmSpeechSegment(text, cueStart, cueEnd)
                        }
                    }
                }
                result
            }
        } finally {
            if (recognizer != null) recognizer.release() else FilmSherpaSegments.close(handle)
        }
    }
}
