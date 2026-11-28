package jp.essential.app.feature.files

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow

class AudioKeyInstrumentedTest {
    @Test fun pitchAndDurationAtBothLimits() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "key-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val source = File(directory, "source.wav")
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100", "-t", "3", "-y", source.path))
            for (key in listOf(-10, 0, 10)) {
                val output = File(directory, "key$key.pcm")
                FfmpegRunner.execute(context, listOf("-i", source.path, "-af", AudioKeyFilter.create(key), "-ac", "1", "-f", "s16le", "-y", output.path))
                val samples = ByteBuffer.wrap(output.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val count = samples.remaining()
                assertTrue(abs(count / 48000.0 - 3.0) < 0.15)
                // 端部のフィルタ過渡応答を避け、中央の1秒で周波数を確認する。
                var crossings = 0
                for (index in 48001 until 96000) {
                    if (samples[index - 1] <= 0 && samples[index] > 0) crossings++
                }
                val expected = 440 * 2.0.pow(key / 12.0)
                assertEquals(expected, crossings.toDouble(), expected * 0.03)
            }
        } finally { directory.deleteRecursively() }
    }
}
