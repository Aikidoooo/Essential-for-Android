package jp.essential.app.feature.fastedit

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.roundToLong

internal class FilmSenseVoiceSpeechRecognizer(
    private val model: File,
    private val tokens: File,
) : FilmSpeechRecognizer {
    override suspend fun recognize(pcm: File): List<FilmSpeechSegment> {
        val recognizer = OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
            senseVoice = OfflineSenseVoiceModelConfig(
                model = model.absolutePath,
                language = "ja",
                useInverseTextNormalization = true,
            ),
            tokens = tokens.absolutePath,
            numThreads = 2,
        )))
        try {
            return pcm.inputStream().buffered().use { input ->
                val windows = FilmSpeechPcmWindows(input, FILM_CAPTION_SAMPLE_RATE)
                val captions = mutableListOf<FilmSpeechSegment>()
                var offset = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val window = windows.read() ?: break
                    val origin = offset
                    offset += window.size
                    val active = filmSpeechWindow(window, FILM_CAPTION_SAMPLE_RATE) ?: continue
                    val start = (origin + active.first) * 1000 / FILM_CAPTION_SAMPLE_RATE
                    val end = (origin + active.last + 1) * 1000 / FILM_CAPTION_SAMPLE_RATE
                    if (end <= start) continue
                    val stream = recognizer.createStream()
                    try {
                        stream.acceptWaveform(window.copyOfRange(active.first, active.last + 1), FILM_CAPTION_SAMPLE_RATE)
                        recognizer.decode(stream)
                        currentCoroutineContext().ensureActive()
                        val result = recognizer.getResult(stream)
                        captions += senseVoiceSegments(result.text, result.tokens, result.timestamps, start, end)
                    } finally {
                        stream.release()
                    }
                }
                captions
            }
        } finally {
            recognizer.release()
        }
    }
}

/** 句読点と空白は本文に残し、発話途中の短い間は同じ字幕にまとめる。 */
private fun senseVoiceSegments(
    text: String, tokens: Array<String>, timestamps: FloatArray, start: Long, end: Long,
): List<FilmSpeechSegment> {
    if (text.isBlank()) return emptyList()
    val duration = (end - start) / 1000f
    if (tokens.size != timestamps.size || timestamps.isEmpty() ||
        timestamps.any { !it.isFinite() || it < 0f || it >= duration } ||
        (1 until timestamps.size).any { timestamps[it] < timestamps[it - 1] } ||
        tokens.joinToString("").trim() != text.trim()
    ) return listOf(FilmSpeechSegment(text.trim(), start, end))

    val cues = mutableListOf<FilmSpeechSegment>()
    var first = 0
    fun emit(last: Int) {
        val body = tokens.slice(first..last).joinToString("").trim()
        val cueStart = (start + (timestamps[first] * 1000).roundToLong()).coerceIn(start, end)
        val padding = 200L
        val cueEnd = (start + (timestamps[last] * 1000).roundToLong() + padding).coerceAtMost(end)
        if (body.isNotEmpty() && cueEnd > cueStart) cues += FilmSpeechSegment(body, cueStart, cueEnd)
    }
    for (index in 0 until tokens.lastIndex) {
        if (timestamps[index + 1] - timestamps[index] >= .45f &&
            timestamps[index] - timestamps[first] >= 1f && tokens[index + 1].firstOrNull()?.isLetterOrDigit() == true
        ) {
            emit(index)
            first = index + 1
        }
    }
    emit(tokens.lastIndex)
    return cues.ifEmpty { listOf(FilmSpeechSegment(text.trim(), start, end)) }
}
