package jp.essential.app.feature.minigame

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * どすこい用の軽量ネイティブ効果音プレイヤー。
 * AudioTrack で短い PCM サイン波を合成し、音声アセット不要で即応フィードバックを返す。
 */
internal class DosukoiAudio(context: Context) {

    private val prefs = context.getSharedPreferences("dosukoi_audio_prefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(Dispatchers.IO)

    @Volatile
    var isMuted: Boolean = prefs.getBoolean("muted", false)
        private set

    fun toggleMute(): Boolean {
        isMuted = !isMuted
        prefs.edit().putBoolean("muted", isMuted).apply()
        return isMuted
    }

    fun playTap() = playTone(freqStart = 520.0, freqEnd = 420.0, durationMs = 45, gain = 0.22f)
    fun playDosukoiImpact() = playTone(freqStart = 180.0, freqEnd = 62.0, durationMs = 210, gain = 0.42f)
    fun playNumberSelect() = playTone(freqStart = 440.0, freqEnd = 660.0, durationMs = 95, gain = 0.26f)
    fun playKeywordFixed() = playChord(listOf(392.0, 494.0, 587.0), durationMs = 260, gain = 0.22f)
    fun playWordSubmit() = playTone(freqStart = 580.0, freqEnd = 740.0, durationMs = 80, gain = 0.24f)
    fun playApproved() = playChord(listOf(523.25, 659.25, 783.99), durationMs = 240, gain = 0.25f)
    fun playRejected() = playTone(freqStart = 240.0, freqEnd = 150.0, durationMs = 190, gain = 0.28f)
    fun playRoundEnd() = playChord(listOf(330.0, 440.0, 659.25), durationMs = 340, gain = 0.24f)

    private fun playTone(freqStart: Double, freqEnd: Double, durationMs: Int, gain: Float) {
        if (isMuted) return
        scope.launch {
            runCatching {
                val sampleRate = 22_050
                val samples = (sampleRate * durationMs) / 1000
                val buffer = ShortArray(samples)
                var phase = 0.0
                for (i in 0 until samples) {
                    val t = i.toDouble() / samples
                    val freq = freqStart + (freqEnd - freqStart) * t
                    phase += 2.0 * PI * freq / sampleRate
                    val env = exp(-4.5 * t) * (1.0 - exp(-60.0 * t))
                    buffer[i] = (sin(phase) * env * gain * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
                emitPcm(buffer, sampleRate)
            }
        }
    }

    private fun playChord(freqs: List<Double>, durationMs: Int, gain: Float) {
        if (isMuted) return
        scope.launch {
            runCatching {
                val sampleRate = 22_050
                val samples = (sampleRate * durationMs) / 1000
                val buffer = ShortArray(samples)
                val perFreqGain = gain / freqs.size.coerceAtLeast(1)
                for (i in 0 until samples) {
                    val t = i.toDouble() / samples
                    val env = exp(-3.5 * t) * (1.0 - exp(-50.0 * t))
                    var value = 0.0
                    for (f in freqs) {
                        value += sin(2.0 * PI * f * i / sampleRate)
                    }
                    buffer[i] = (value * env * perFreqGain * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
                emitPcm(buffer, sampleRate)
            }
        }
    }

    private fun emitPcm(samples: ShortArray, sampleRate: Int) {
        val byteLen = samples.size * 2
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(byteLen)
            .build()
        try {
            track.write(samples, 0, samples.size)
            track.play()
            Thread.sleep(((samples.size * 1000L) / sampleRate) + 40L)
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}
