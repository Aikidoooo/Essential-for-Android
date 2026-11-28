package jp.essential.app.feature.files

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.max
import kotlin.math.min

/** PCM16 WAV の読込／書出ユーティリティを保持するコンテナ。 */
class AudioStemSeparationEngine {
    private companion object {
        const val CHANNELS = 2
    }
    internal class PcmWavReader(private val file: File) : Closeable {
        private val randomAccessFile = RandomAccessFile(file, "r")
        var sampleRate: Int = 0
            private set
        var channels: Int = 0
            private set
        var frameCount: Long = 0L
            private set
        private var dataOffset: Long = 0L
        private var bytesPerFrame: Int = 0

        init {
            parseHeader()
        }

        private var inputBuffer = ByteArray(0)

        fun readStereo(startFrame: Long, frameLength: Int): Array<FloatArray> {
            val stereo = Array(CHANNELS) { FloatArray(frameLength) }
            readStereoInto(startFrame, frameLength, stereo)
            return stereo
        }

        /** 再生中は同じバッファを使い、ブロックごとの配列生成を避ける。 */
        fun readStereoInto(startFrame: Long, frameLength: Int, stereo: Array<FloatArray>) {
            require(stereo.size == CHANNELS && stereo.all { it.size >= frameLength })
            stereo.forEach { it.fill(0f, 0, frameLength) }
            val validStart = max(0L, startFrame)
            val validEnd = min(frameCount, startFrame + frameLength)
            if (validStart >= validEnd) return
            val validFrames = (validEnd - validStart).toInt()
            val byteCount = validFrames * bytesPerFrame
            if (inputBuffer.size < byteCount) inputBuffer = ByteArray(byteCount)
            val bytes = inputBuffer
            randomAccessFile.seek(dataOffset + validStart * bytesPerFrame)
            randomAccessFile.readFully(bytes, 0, byteCount)
            val destinationOffset = (validStart - startFrame).toInt()
            var cursor = 0
            for (frame in 0 until validFrames) {
                for (channel in 0 until channels) {
                    val sample = readShort(bytes, cursor) / 32768f
                    cursor += 2
                    val outputChannel = channel.coerceAtMost(CHANNELS - 1)
                    stereo[outputChannel][destinationOffset + frame] = sample
                }
            }
        }

        private fun parseHeader() {
            val riff = ByteArray(12)
            randomAccessFile.readFully(riff)
            check(String(riff, 0, 4, Charsets.US_ASCII) == "RIFF") { "WAVヘッダーが不正です" }
            check(String(riff, 8, 4, Charsets.US_ASCII) == "WAVE") { "WAV形式ではありません" }
            var bitsPerSample = 0
            while (randomAccessFile.filePointer + 8 <= randomAccessFile.length()) {
                val chunkId = ByteArray(4)
                randomAccessFile.readFully(chunkId)
                val size = readIntLE(randomAccessFile)
                val chunkStart = randomAccessFile.filePointer
                when (String(chunkId, Charsets.US_ASCII)) {
                    "fmt " -> {
                        val format = readUnsignedShortLE(randomAccessFile)
                        channels = readUnsignedShortLE(randomAccessFile)
                        sampleRate = readIntLE(randomAccessFile)
                        randomAccessFile.skipBytes(6)
                        bitsPerSample = if (format == 1) readUnsignedShortLE(randomAccessFile) else 0
                    }
                    "data" -> {
                        dataOffset = chunkStart
                        frameCount = size.toLong() / (channels.coerceAtLeast(1) * 2L)
                    }
                }
                randomAccessFile.seek(chunkStart + size + (size and 1))
            }
            check(channels > 0 && sampleRate > 0 && bitsPerSample == 16 && dataOffset > 0L) {
                "16bit PCM WAVへ変換できませんでした"
            }
            bytesPerFrame = channels * 2
        }

        override fun close() {
            randomAccessFile.close()
        }
    }

    internal class PcmWavWriter(
        private val file: File,
        private val channels: Int,
        private val sampleRate: Int,
    ) : Closeable {
        private val randomAccessFile = RandomAccessFile(file, "rw")
        private var dataBytes = 0L

        init {
            randomAccessFile.setLength(0L)
            randomAccessFile.write(ByteArray(44))
            randomAccessFile.seek(0L)
            randomAccessFile.writeBytes("RIFF")
            writeIntLE(36)
            randomAccessFile.writeBytes("WAVEfmt ")
            writeIntLE(16)
            writeShortLE(1)
            writeShortLE(channels)
            writeIntLE(sampleRate)
            writeIntLE(sampleRate * channels * 2)
            writeShortLE(channels * 2)
            writeShortLE(16)
            randomAccessFile.writeBytes("data")
            writeIntLE(0)
        }

        private var outputBuffer = ByteArray(0)

        fun write(stereo: Array<FloatArray>, start: Int, length: Int) {
            val size = length * channels * 2
            if (outputBuffer.size < size) outputBuffer = ByteArray(size)
            var offset = 0
            for (frame in start until start + length) {
                for (channel in 0 until channels) {
                    val sample = stereo[channel][frame].coerceIn(-1f, 1f)
                    val value = (sample * 32767f).toInt()
                    outputBuffer[offset++] = value.toByte()
                    outputBuffer[offset++] = (value shr 8).toByte()
                }
            }
            randomAccessFile.write(outputBuffer, 0, size)
            dataBytes += size
        }

        override fun close() {
            randomAccessFile.seek(4L)
            writeIntLE((36L + dataBytes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            randomAccessFile.seek(40L)
            writeIntLE(dataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            randomAccessFile.close()
        }

        private fun writeIntLE(value: Int) {
            randomAccessFile.write(value and 0xff)
            randomAccessFile.write((value ushr 8) and 0xff)
            randomAccessFile.write((value ushr 16) and 0xff)
            randomAccessFile.write((value ushr 24) and 0xff)
        }

        private fun writeShortLE(value: Int) {
            randomAccessFile.write(value and 0xff)
            randomAccessFile.write((value ushr 8) and 0xff)
        }
    }
}

private fun RandomAccessFile.writeShortLE(value: Int) {
    write(value and 0xff)
    write((value ushr 8) and 0xff)
}

private fun readIntLE(file: RandomAccessFile): Int =
    file.read() or (file.read() shl 8) or (file.read() shl 16) or (file.read() shl 24)

private fun readUnsignedShortLE(file: RandomAccessFile): Int =
    file.read() or (file.read() shl 8)

private fun readShort(bytes: ByteArray, offset: Int): Short =
    ((bytes[offset].toInt() and 0xff) or (bytes[offset + 1].toInt() shl 8)).toShort()
