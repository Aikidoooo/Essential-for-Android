package jp.essential.app.feature.fastedit

import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FilmCaptionsTest {
    @Test fun captionInputCopyStopsBeforeReadingTheNextBlockAfterCancellation() = runBlocking<Unit> {
        val output = ByteArrayOutputStream()
        var reads = 0
        val copy = launch {
            val input = object : InputStream() {
                override fun read(): Int = error("バッファを使って読み込む必要があります")

                override fun read(target: ByteArray, offset: Int, length: Int): Int {
                    check(++reads == 1)
                    target[offset] = 42
                    cancel()
                    return 1
                }
            }
            input.copyFilmCaptionInput(output)
        }
        copy.join()
        assertTrue(copy.isCancelled)
        assertEquals(1, reads)
        assertArrayEquals(byteArrayOf(42), output.toByteArray())
    }

    @Test fun speechWindowSkipsDigitalSilenceAndKeepsQuietSamplesAndMargins() {
        val samples = FloatArray(16_000)
        assertNull(filmSpeechWindow(samples, 16_000))
        samples[4_000] = 1f / 32_768
        samples[8_000] = -1f / 32_768
        assertEquals(2_720..9_280, filmSpeechWindow(samples, 16_000))
        samples[0] = 0.5f
        samples[samples.lastIndex] = 0.5f
        assertEquals(samples.indices, filmSpeechWindow(samples, 16_000))
    }

    @Test fun speechWindowMovesTheBoundaryToSilenceWithoutTreatingQuietSpeechAsSilence() {
        val samples = FloatArray(192_000) { 1f / 32_768 }
        assertEquals(160_000, filmSpeechWindowBoundary(samples, 16_000))
        samples.fill(0f, fromIndex = 169_600, toIndex = 174_400)
        assertEquals(170_880, filmSpeechWindowBoundary(samples, 16_000))
        samples.fill(0f, fromIndex = 150_000, toIndex = 161_600)
        assertEquals(160_000, filmSpeechWindowBoundary(samples, 16_000))
    }

    @Test fun speechWindowFindsLowEnergyGapWithResidualCompressionNoise() {
        val samples = FloatArray(192_000) { .25f }
        samples.fill(.001f, fromIndex = 169_600, toIndex = 174_400)
        assertEquals(170_880, filmSpeechWindowBoundary(samples, 16_000))
        samples.fill(.05f, fromIndex = 169_600, toIndex = 174_400)
        assertEquals(160_000, filmSpeechWindowBoundary(samples, 16_000))
    }

    @Test fun speechPcmWindowsPreserveEverySampleThroughShiftedBoundaryAndPartialTail() {
        val rate = 1000
        val original = ShortArray(23_497) { (it % 300 + 1).toShort() }
        original.fill(0, 10_800, 11_200)
        val encoded = ByteBuffer.allocate(original.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        original.forEach { encoded.putShort(it) }
        val input = encoded.array().inputStream()
        val windows = FilmSpeechPcmWindows(input, rate)
        val first = requireNotNull(windows.read())
        assertEquals(10_880, first.size)
        val second = requireNotNull(windows.read())
        val tail = requireNotNull(windows.read())
        assertEquals(2_617, tail.size)
        assertNull(windows.read())
        assertArrayEquals(FloatArray(original.size) { original[it] / 32768f }, first + second + tail, 0f)
    }

    @Test fun automaticCaptionsSkipPunctuationOnlyButKeepPunctuationWithText() {
        val cues = filmSpeechCaptions(
            listOf(FilmSpeechSegment("？", 0, 61), FilmSpeechSegment("確認？", 70, 200)),
            300, 0, 1,
        ) { it }
        assertEquals(listOf("確認？"), cues.map { it.text })
    }

    @Test fun speechSegmentsUseTrimmedTimeAcrossSpeedChanges() {
        val intervals = filmSpeedSegments(1_000, 3_000,
            listOf(FilmSpeedKeyframe(1_000, .5f), FilmSpeedKeyframe(2_000, 2f)), 1f)
        val captions = filmSpeechCaptions(listOf(
            FilmSpeechSegment("  日本語の字幕  ", 500, 1_500),
            FilmSpeechSegment(" ", 0, 100),
            FilmSpeechSegment("範囲外", 2_100, 2_200),
        ), 2_000, 4_000, 3) { filmSpeedLocalAtSource(intervals, 1_000 + it) }
        val caption = captions.single()
        assertEquals("日本語の字幕", caption.text)
        assertEquals(5_000L, caption.startMillis)
        assertEquals(6_250L, caption.endMillis)
    }
    @Test fun srtReadsBomCrLfMultilineFormattingAndOutOfOrderCues() {
        val parsed=parseFilmSrt("\uFEFF2\r\n00:00:02,125 --> 00:00:03,900\r\n二行目\r\n続き\r\n\r\n1\r\n00:00:00.137 --> 00:00:00.239\r\n<b>一行目</b> &amp; &lt;文字&gt;\r\n")
        assertEquals(2,parsed.size);assertEquals(137L,parsed.first().startMillis)
        assertEquals("一行目 & <文字>",parsed.first().text)
        assertEquals("二行目\n続き",parsed.last().text)
        val restored=parseFilmSrt(writeFilmSrt(parsed))
        assertEquals(parsed.map { Triple(it.text,it.startMillis,it.endMillis) },restored.map { Triple(it.text,it.startMillis,it.endMillis) })
    }
    @Test fun srtKeepsBlankLinesInsideACue() {
        val cues = listOf(FilmCaption("\n一行目\n\n \n二行目 &#10;\n",0,1000), FilmCaption("次の字幕",1000,2000))
        val exported = writeFilmSrt(cues)
        assertEquals(cues.map { it.text }, parseFilmSrt(exported).map { it.text })
        assertTrue(exported.contains("一行目\n\u00A0\n \u00A0\n二行目"))
    }

    @Test fun invalidTimesRangesCountsAndTextAreRejected() {
        assertNull(parseFilmCaptionTime("00:60:00,000"));assertNull(parseFilmCaptionTime("-1:00:00,000"))
        assertThrows(IllegalArgumentException::class.java) { parseFilmSrt("1\n00:00:01,000 --> 00:00:00,999\n文字") }
        assertThrows(IllegalArgumentException::class.java) { parseFilmSrt("1\n00:00:00,000 --> 00:00:01,000\n"+"a".repeat(501)) }
        assertThrows(IllegalArgumentException::class.java) { FilmCaptions(List(1001) { FilmCaption("文字",0,1) }) }
        assertThrows(IllegalArgumentException::class.java) { FilmCaptionStyle(size=Float.NaN) }
    }
    @Test fun overlapAndDisabledTrackUseHalfOpenTimesWithoutDiscardingCues() {
        val track=FilmCaptions(listOf(FilmCaption("A",137,239),FilmCaption("B",200,300)))
        assertEquals("",track.activeText(136));assertEquals("A",track.activeText(137))
        assertEquals("A\nB",track.activeText(200));assertEquals("B",track.activeText(239));assertEquals("",track.activeText(300))
        assertEquals("",track.copy(enabled=false).activeText(200))
        assertEquals(track.cues,track.copy(enabled=false).cues)
    }
    @Test fun subSecondAndLongHourTimesRoundTrip() {
        for(value in listOf(0L,137L,3723004L,360000000L))assertEquals(value,parseFilmCaptionTime(filmCaptionTime(value)))
        assertEquals("00:00:00,137",filmCaptionTime(137))
        val raw="<b>文字</b> & \"引用\""
        assertEquals(raw,parseFilmSrt(writeFilmSrt(listOf(FilmCaption(raw,0,1000)))).single().text)
    }
}
